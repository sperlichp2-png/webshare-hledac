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
 * na Webshare se hledá nejdřív název a jen u velkých seriálů i jednotlivé série („Název S01“); zůstanou jen soubory, které tím názvem začínají.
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
        /** Série dohledané úplně (i díly psané jako 1x05). */
        val loaded: Set<Int> = emptySet(),
        /** Část dotazů selhala – seznam nemusí být úplný. */
        val partial: Boolean = false,
        /** Série, o kterých už víme, jestli na Webshare něco mají. */
        val checked: Set<Int> = emptySet(),
        /** Série s tolika soubory, že se do dotazu nevešly všechny. */
        val crowded: Set<Int> = emptySet(),
    ) {
        fun plus(
            more: List<Item>, failed: Boolean = false, loaded: Collection<Int> = emptyList(), checked: Collection<Int> = emptyList(), crowded: Collection<Int> = emptyList(),
        ) = Show(
            id, title, titles, seasons, (items + more).distinctBy { it.f.ident }, poster, backdrop, rating, overview,
            this.loaded + loaded, partial || failed, this.checked + checked + loaded, this.crowded + crowded,
        )

        /** Všechny série jsou ověřené – co není v items, na Webshare není. */
        val complete get() = checked.containsAll(seasons)
    }

    private val cache = ConcurrentHashMap<Int, Pair<Long, Show>>()
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")
    private const val TTL = 6 * 3600 * 1000L

    private val EP_PREFIX = Regex("^\\s*\\d{1,2}x\\d{2,3}\\b", RegexOption.IGNORE_CASE)

    /**
     * Vrátil dotaz už všechno, co se hodí? Webshare po vyčerpání shod doplňuje cizí soubory, kterým některé slovo
     * z dotazu chybí (na „Simpsonovi S01“ hlásí 1000 souborů jiných seriálů), takže samotné total nic neříká.
     */
    fun exhausted(query: String, r: SearchResult, end: Int): Boolean {
        if (r.total <= end || r.files.isEmpty()) return true
        val words = normTitle(query).split(' ').filter { it.isNotEmpty() }
        return r.files.takeLast(3).all { f -> val n = normTitle(f.name); words.any { it !in n } }
    }

    /** Soubor patří k seriálu, když jeho název začíná některým z názvů seriálu (nebo číslem dílu: „33x23 Název dílu – Seriál“). */
    fun matches(fileName: String, titles: List<String>): Boolean {
        val base = fileName.substringBeforeLast('.').replace(GROUP_PREFIX, "")
        val f = " " + normTitle(base) + " "
        val numbered = EP_PREFIX.containsMatchIn(base)
        return titles.any { val t = normTitle(it); t.length >= 2 && (f.startsWith(" $t ") || (numbered && t.length >= 6 && " $t " in f)) }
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

    private val gate = Semaphore(8)

    /** Jen pro testy: odpovědi místo Webshare. */
    internal var testSearch: ((String, Int) -> SearchResult)? = null

    /** Dotazy souběžně, každý s jedním opakováním. null = nepovedlo se. */
    private suspend fun ask(vm: MainViewModel, queries: List<Pair<String, Int>>): List<SearchResult?> {
        return coroutineScope {
            queries.map { (q, offset) ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        var r: SearchResult? = null
                        for (attempt in 0..1) {
                            try {
                                r = testSearch?.invoke(q, offset) ?: vm.api.search(NameParser.stripDiacritics(q), "video", "", 100, offset)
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

    private class Round(val files: List<WsFile>, val failed: Boolean, val crowded: Boolean)

    /** Dotazy včetně dalších stránek (nejvýš 300 souborů na dotaz) – stránkuje se, jen dokud chodí odpovídající soubory. */
    private suspend fun round(vm: MainViewModel, queries: List<String>): Round {
        val files = ArrayList<WsFile>()
        var failed = false
        var open = queries
        for (offset in listOf(0, 100, 200)) {
            if (open.isEmpty()) break
            val r = ask(vm, open.map { it to offset })
            open = open.filterIndexed { i, q ->
                val x = r[i]
                if (x == null) { failed = true; false } else { files += x.files; !exhausted(NameParser.stripDiacritics(q), x, offset + 100) }
            }
        }
        return Round(files, failed, open.isNotEmpty())
    }

    /** Zjistí, co je na Webshare k jedné sérii („Název S01“; když nic, ještě „Název 1x01“). */
    private suspend fun check(vm: MainViewModel, id: Int, show0: Show, season: Int): Show {
        fun latest() = cache[id]?.second ?: show0
        val titles = show0.titles
        val a = round(vm, seasonQueries(titles, season))
        var found = usable(vm, a.files, titles)
        var failed = a.failed
        if ((latest().items + found).none { it.episode?.first == season }) {
            val b = ask(vm, listOf("${titles.first()} %dx01".format(season) to 0))
            failed = failed || b[0] == null
            found = found + usable(vm, b.filterNotNull().flatMap { it.files }, titles)
        }
        return remember(latest().plus(found, failed, checked = if (failed) emptyList() else listOf(season), crowded = if (a.crowded) listOf(season) else emptyList()))
    }

    private val CROSS = Regex("(?<!\\d)\\d{1,2}[xX]\\d{2,3}(?!\\d)")

    /**
     * Načte jednu sérii. Většinou stačí dva dotazy; po jednotlivých dílech se hledá jen tehdy, když jsou soubory
     * značené „1x05“ (ty dotaz „S01“ nenajde) nebo jich je tolik, že se nevešly do výsledků.
     */
    suspend fun loadSeason(vm: MainViewModel, show0: Show, season: Int, episodes: suspend () -> Collection<Int>, onPart: (Show) -> Unit): Show {
        fun latest() = cache[show0.id]?.second ?: show0
        if (season in latest().loaded) return latest()
        if (season !in latest().checked) {
            onPart(check(vm, show0.id, show0, season))
            if (season !in latest().checked) return latest()
        }
        val titles = show0.titles
        val mine = latest().items.filter { it.episode?.first == season }
        val have = mine.map { it.episode!!.second }.toSet()
        // Když k sérii není vůbec nic, nemá smysl ptát se na každý díl zvlášť.
        val missing = if (have.isEmpty()) emptyList() else episodes().filter { it !in have }.take(40)
        val queries = missing.flatMap { e ->
            listOfNotNull(
                "${titles.first()} %dx%02d".format(season, e).takeIf { mine.any { i -> CROSS.containsMatchIn(i.f.name) } },
            ) + if (season in latest().crowded) titles.take(2).map { "$it S%02dE%02d".format(season, e) } else emptyList()
        }
        if (queries.isEmpty()) return remember(latest().plus(emptyList(), loaded = listOf(season)))
        val r = ask(vm, queries.map { it to 0 })
        val failed = r.any { it == null }
        return remember(latest().plus(usable(vm, r.filterNotNull().flatMap { it.files }, titles), failed, loaded = if (failed) emptyList() else listOf(season)))
    }

    /** Na pozadí ověří zbylé série, aby se nabízely jen ty, které na Webshare opravdu jsou. */
    suspend fun checkRest(vm: MainViewModel, show0: Show, onPart: (Show) -> Unit) {
        val todo = show0.seasons.filter { it !in (cache[show0.id]?.second ?: show0).checked }
        for (two in todo.chunked(2)) coroutineScope {
            two.map { sn -> async { check(vm, show0.id, show0, sn) } }.awaitAll()
            onPart(cache[show0.id]?.second ?: show0)
        }
    }

    /** Je seriál na Webshare? Počítají se jen díly, jejichž název seriálem opravdu začíná. */
    fun showFiles(search: (String, Int, Int) -> SearchResult, titles: List<String>): Int {
        val names = titles.filter { it.isNotBlank() }.distinctBy { normTitle(it).ifEmpty { it } }.take(2)
        fun count(r: SearchResult) = r.files.count { f ->
            matches(f.name, names) && NameParser.isVideo(f) && NameParser.episode(f.name) != null && !NameParser.isTrailer(f.name, f.size)
        }
        for (n in names) {
            val r = search(n, 100, 0)
            count(r).takeIf { it > 0 }?.let { return it }
            // Krátké názvy („Dark“) zaplní filmy, proto ještě cíleně první série.
            if (!exhausted(n, r, 100)) count(search("$n S01", 100, 0)).takeIf { it > 0 }?.let { return it }
        }
        return 0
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
            val limit = if (deep) 100 else 40
            val r = search(n, limit, 0)
            add(r)
            if (!deep && out.isNotEmpty()) break
            // Všechno už máme – další varianty by vrátily totéž (diakritiku Webshare nerozlišuje).
            if (exhausted(n, r, limit)) continue
            if (year.isNotEmpty()) add(search("$n $year", limit, 0))
            if (deep) add(search(n, 100, 100))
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
            // Obecné hledání názvu. Když se do něj vejde všechno, žádné další dotazy na série nejsou potřeba.
            val names = info.titles.take(2)
            val r = round(vm, names)
            val all = !r.failed && !r.crowded
            remember(show.plus(usable(vm, r.files, info.titles), r.failed, loaded = if (all) info.seasons else emptyList()))
        } catch (e: TmdbException) {
            null
        }
    }

    /** Znovu načíst (tlačítko po výpadku). */
    fun forget(id: Int) = cache.remove(id)
}
