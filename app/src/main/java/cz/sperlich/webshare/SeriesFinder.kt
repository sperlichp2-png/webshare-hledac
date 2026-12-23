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
    )

    private val filled = ConcurrentHashMap<String, Long>()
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

    /**
     * Cílené hledání každého dílu („Název S01E09“), stejně jako Kodi při spuštění dílu.
     * Obecné hledání série vrací jen omezený počet souborů a některé díly v něm chybí.
     * Vrací seriál doplněný o nově nalezené soubory.
     */
    suspend fun fillEpisodes(vm: MainViewModel, show: Show, season: Int, episodes: Collection<Int>): Show {
        val now = cache[show.id]?.second ?: show
        val key = "${show.id}|$season"
        filled[key]?.let { if (System.currentTimeMillis() - it < TTL) return now }
        // Jen díly, které ještě nemáme – jinak by šlo na Webshare přes sto dotazů při každém otevření série.
        val have = now.items.mapNotNull { it.episode }.filter { it.first == season }.map { it.second }.toSet()
        var failed = false
        val gate = Semaphore(8)
        val files = coroutineScope {
            episodes.filter { it !in have }.take(60).flatMap { e ->
                show.titles.take(2).map { "$it S%02dE%02d".format(season, e) } +
                    "${show.titles.first()} %dx%02d".format(season, e)
            }.map { q ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        try {
                            vm.api.search(NameParser.stripDiacritics(q), "video", "", 100, 0).files
                        } catch (ex: WebshareException) {
                            failed = true
                            emptyList()
                        }
                    }
                }
            }.awaitAll().flatten()
        }
        if (!failed) filled[key] = System.currentTimeMillis()
        val latest = cache[show.id]?.second ?: show
        val known = latest.items.map { it.f.ident }.toHashSet()
        val added = files.distinctBy { it.ident }
            .filter { it.ident !in known && matches(it.name, show.titles) && NameParser.episode(it.name)?.first == season }
            .map { Item.of(it) }
            .filter { it.isVideo && !NameParser.isTrailer(it.f.name, it.f.size) }
            .filter { vm.showAdult || !NameParser.looksAdult(it.f.name) }
        if (added.isEmpty()) return latest
        val out = Show(latest.id, latest.title, latest.titles, latest.seasons, latest.items + added, latest.poster, latest.backdrop, latest.rating, latest.overview)
        cache[latest.id]?.let { (ts, _) -> cache[latest.id] = ts to out }
        return out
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

    /** null = TMDB seriál nezná nebo na Webshare k němu nic není (použije se obyčejné hledání). */
    suspend fun load(vm: MainViewModel, tmdbId: Int?, name: String): Show? {
        if (vm.tmdbKey.isBlank()) return null
        val tmdb = Tmdb(vm.tmdbKey)
        return try {
            val id = tmdbId ?: withContext(Dispatchers.IO) {
                val q = normTitle(name)
                tmdb.findTv(name).firstOrNull { normTitle(it.title) == q || normTitle(it.original) == q }?.id
            } ?: return null
            cache[id]?.let { (ts, s) -> if (System.currentTimeMillis() - ts < TTL) return s }
            val info = withContext(Dispatchers.IO) { tmdb.tvInfo(id) }
            val titles = info.titles
            val queries = titles.take(2)
            val jobs = ArrayList<Pair<String, Int>>()
            for (p in 0..2) jobs.add(queries[0] to p * 100)
            queries.drop(1).forEach { jobs.add(it to 0) }
            for (n in info.seasons.take(30)) {
                for (t in queries) {
                    jobs.add("$t S%02d".format(n) to 0)
                    jobs.add("$t S%02d".format(n) to 100)
                }
            }
            val gate = Semaphore(8)
            var failed = false
            val files = coroutineScope {
                jobs.map { (q, offset) ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            try {
                                vm.api.search(NameParser.stripDiacritics(q), "video", "", 100, offset).files
                            } catch (e: WebshareException) {
                                failed = true
                                emptyList()
                            }
                        }
                    }
                }.awaitAll().flatten()
            }
            val items = files.distinctBy { it.ident }
                .filter { matches(it.name, titles) }
                .map { Item.of(it) }
                .filter { it.isVideo && it.isSeries && !NameParser.isTrailer(it.f.name, it.f.size) }
                .filter { vm.showAdult || !NameParser.looksAdult(it.f.name) }
            if (items.isEmpty()) return null
            val show = Show(id, info.title, titles, info.seasons, items, info.poster, info.backdrop, info.rating, info.overview)
            if (!failed) cache[id] = System.currentTimeMillis() to show
            show
        } catch (e: TmdbException) {
            null
        }
    }
}
