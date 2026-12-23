package cz.sperlich.webshare

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Hledání seriálu stejně jako v Kodi doplňku: seriál se určí podle TMDB (český i původní název, seznam sérií),
 * na Webshare se cíleně hledá každá série („Název S01“) a zůstanou jen soubory, které tím názvem začínají.
 */
object SeriesFinder {
    class Show(
        val id: Int,
        val title: String,
        val titles: List<String>,
        val seasons: List<Int>,
        val items: List<Item>,
        val poster: String = "",
        val backdrop: String = "",
        val rating: Double = 0.0,
        val overview: String = "",
        /** Série, které už jsou na Webshare dohledané. */
        val loaded: Set<Int> = emptySet(),
        /** Část dotazů selhala – seznam nemusí být úplný. */
        val partial: Boolean = false,
    ) {
        fun plus(more: List<Item>, season: Int? = null, failed: Boolean = false) = Show(
            id, title, titles, seasons, (items + more).distinctBy { it.f.ident }, poster, backdrop, rating, overview,
            if (season != null && !failed) loaded + season else loaded, failed,
        )
    }

    private val cache = ConcurrentHashMap<Int, Pair<Long, Show>>()
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")
    private const val TTL = 6 * 3600 * 1000L

    /** Soubor patří k seriálu, když jeho název začíná některým z názvů seriálu. */
    fun matches(fileName: String, titles: List<String>): Boolean {
        val base = fileName.substringBeforeLast('.').replace(GROUP_PREFIX, "")
        val f = " " + normTitle(base) + " "
        return titles.any { val t = normTitle(it); t.length >= 2 && f.startsWith(" $t ") }
    }

    private val ROMAN = setOf("ii", "iii", "iv", "v", "vi", "vii", "viii", "ix")
    private val YEARS = Regex("(?<![0-9])(19[0-9]{2}|20[0-9]{2})(?![0-9])")

    /** Film jako v Kodi: celý název musí být v souboru, nejde o pokračování ani díl a sedí rok (±2). */
    fun movieMatches(fileName: String, titles: List<String>, year: String): Boolean {
        if (NameParser.episode(fileName) != null) return false
        val f = " " + normTitle(fileName.substringBeforeLast('.')) + " "
        return titles.any { title ->
            val t = normTitle(title)
            val at = if (t.length < 2) -1 else f.indexOf(" $t ")
            if (at < 0) return@any false
            val rest = f.substring(at + t.length + 2)
            val next = rest.substringBefore(' ')
            val sequel = !t.last().isDigit() && (next in ROMAN || (next.length == 1 && next[0] in '2'..'9'))
            val y = year.toIntOrNull()
            // Rok se hledá mimo samotný název („2012“, „1917“).
            val years = YEARS.findAll(f.substring(0, at) + " " + rest).map { it.value.toInt() }.toList()
            !sequel && (y == null || years.isEmpty() || years.any { kotlin.math.abs(it - y) <= 2 })
        }
    }

    private fun usable(vm: MainViewModel, files: List<WsFile>, titles: List<String>) = files.distinctBy { it.ident }
        .filter { matches(it.name, titles) }.map { Item.of(it) }
        .filter { it.isVideo && it.isSeries && !NameParser.isTrailer(it.f.name, it.f.size) }
        .filter { vm.showAdult || !NameParser.looksAdult(it.f.name) }

    /** Dotazy souběžně, každý s jedním opakováním. null = nepovedlo se. */
    private suspend fun ask(vm: MainViewModel, queries: List<Pair<String, Int>>): List<SearchResult?> {
        val gate = Semaphore(8)
        return coroutineScope {
            queries.map { (q, offset) ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        var r: SearchResult? = null
                        for (attempt in 0..1) {
                            try {
                                r = vm.api.search(NameParser.stripDiacritics(q), "video", "", 100, offset)
                                break
                            } catch (e: WebshareException) {
                                if (attempt == 0) kotlinx.coroutines.delay(700)
                            }
                        }
                        r
                    }
                }
            }.awaitAll()
        }
    }

    private fun remember(show: Show): Show {
        cache[show.id] = (cache[show.id]?.first ?: System.currentTimeMillis()) to show
        return show
    }

    /** Dotazy na sérii: „Název S01“ pro oba názvy; samostatně kvůli testu. */
    fun seasonQueries(titles: List<String>, season: Int) = titles.take(2).map { "$it S%02d".format(season) }

    /**
     * Načte jednu sérii. Nejdřív „Název S01“ (hned se ukáže přes onPart), pak se cíleně dohledají chybějící díly
     * („Název S01E09“) – obecné hledání vrací jen omezený počet souborů.
     */
    suspend fun loadSeason(vm: MainViewModel, show0: Show, season: Int, episodes: Collection<Int>, onPart: (Show) -> Unit): Show {
        fun latest() = cache[show0.id]?.second ?: show0
        if (season in latest().loaded) return latest()
        val titles = show0.titles
        val base = seasonQueries(titles, season)
        val firstRound = ask(vm, base.map { it to 0 } + ("${titles.first()} %dx01".format(season) to 0))
        val nextPage = base.filterIndexed { i, _ -> (firstRound[i]?.total ?: 0) > 100 }.map { it to 100 }
        val secondRound = if (nextPage.isEmpty()) emptyList() else ask(vm, nextPage)
        var failed = (firstRound + secondRound).any { it == null }
        var found = usable(vm, (firstRound + secondRound).filterNotNull().flatMap { it.files }, titles)
        fun mine(l: List<Item>) = l.filter { it.episode?.first == season }
        onPart(remember(latest().plus(found, failed = failed)))
        val have = mine(latest().items).map { it.episode!!.second }.toSet()
        // Když k sérii není vůbec nic, nemá smysl ptát se na každý díl zvlášť.
        val missing = if (have.isEmpty()) emptyList() else episodes.filter { it !in have }.take(60)
        if (missing.isNotEmpty()) {
            val r = ask(vm, missing.flatMap { e -> titles.take(2).map { "$it S%02dE%02d".format(season, e) to 0 } + ("${titles.first()} %dx%02d".format(season, e) to 0) })
            failed = failed || r.any { it == null }
            found = usable(vm, r.filterNotNull().flatMap { it.files }, titles)
        }
        return remember(latest().plus(found, season, failed))
    }

    /** Všechny verze jednoho dílu. */
    suspend fun episodeFiles(vm: MainViewModel, titles: List<String>, season: Int, episode: Int): List<Item> {
        val names = titles.filter { it.isNotBlank() }.distinctBy { normTitle(it) }.take(3)
        val r = ask(vm, names.flatMap { listOf("$it S%02dE%02d".format(season, episode) to 0, "$it %dx%02d".format(season, episode) to 0) } + ("${names.first()} S%02d".format(season) to 0))
        if (r.all { it == null }) throw WebshareException("Webshare teď neodpovídá, zkus to znovu.")
        return usable(vm, r.filterNotNull().flatMap { it.files }, names).filter { it.episode == season to episode }
    }

    /**
     * Soubory jednoho filmu. Stejný název má často víc filmů (Zlatovláska 1955, 1973 a 2025) a ten nejnovější
     * zaplní první výsledky, proto se hledá i „Název rok“ – jako v Kodi. deep = všechny verze, jinak stačí zjistit, že nějaká je.
     * Když Webshare na samotný název nevrátí vůbec nic, jeho varianty se už nezkoušejí.
     */
    fun movieFiles(search: (String, Int, Int) -> SearchResult, titles: List<String>, year: String, deep: Boolean): List<Item> {
        val names = titles.filter { it.isNotBlank() }.distinctBy { normTitle(it).ifEmpty { it } }.take(3)
        val out = LinkedHashMap<String, Item>()
        fun add(r: SearchResult) = r.files.forEach { f ->
            if (f.ident !in out && movieMatches(f.name, names, year)) {
                val i = Item.of(f)
                if (i.isVideo && !NameParser.isTrailer(f.name, f.size)) out[f.ident] = i
            }
        }
        for (n in names) {
            val r = search(n, if (deep) 100 else 40, 0)
            add(r)
            if (r.total == 0 || (!deep && out.isNotEmpty())) continue
            if (year.isNotEmpty()) add(search("$n $year", if (deep) 100 else 40, 0))
            val plain = NameParser.stripDiacritics(n)
            if (plain != n && (deep || out.isEmpty())) add(search(if (year.isEmpty()) plain else "$plain $year", if (deep) 100 else 40, 0))
            if (deep && r.total > 100) add(search(n, 100, 100))
        }
        return out.values.toList()
    }

    /**
     * Otevře seriál. Údaje z TMDB (název, série) předá hned přes onInfo, pak udělá jen obecné hledání názvu.
     * Jednotlivé série se dohledávají až po otevření – dřív se čekalo na všechny (u Simpsonových přes sto dotazů).
     * null = TMDB seriál nezná (použije se obyčejné hledání).
     */
    suspend fun open(vm: MainViewModel, tmdbId: Int?, name: String, onInfo: (Show) -> Unit): Show? {
        if (vm.tmdbKey.isBlank()) return null
        val tmdb = Tmdb(vm.tmdbKey)
        return try {
            val id = tmdbId ?: withContext(Dispatchers.IO) {
                val q = normTitle(name)
                tmdb.findTv(name).firstOrNull { normTitle(it.title) == q || normTitle(it.original) == q }?.id
            } ?: return null
            cache[id]?.let { (ts, s) -> if (System.currentTimeMillis() - ts < TTL) return s else cache.remove(id) }
            val info = withContext(Dispatchers.IO) { tmdb.tvInfo(id) }
            val show = Show(id, info.title, info.titles, info.seasons, emptyList(), info.poster, info.backdrop, info.rating, info.overview)
            onInfo(show)
            val names = info.titles.take(2)
            val first = ask(vm, names.map { it to 0 })
            val more = if ((first.first()?.total ?: 0) > 100) ask(vm, listOf(names[0] to 100, names[0] to 200)) else emptyList()
            val all = first + more
            remember(show.plus(usable(vm, all.filterNotNull().flatMap { it.files }, info.titles), failed = all.any { it == null }))
        } catch (e: TmdbException) {
            null
        }
    }

    /** Znovu načíst (tlačítko po výpadku). */
    fun forget(id: Int) = cache.remove(id)
}
