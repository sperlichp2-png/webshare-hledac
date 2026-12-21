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
    )

    private val cache = ConcurrentHashMap<Int, Pair<Long, Show>>()
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")
    private const val TTL = 6 * 3600 * 1000L

    /** Soubor patří k seriálu, když jeho název začíná některým z názvů seriálu. */
    fun matches(fileName: String, titles: List<String>): Boolean {
        val base = fileName.substringBeforeLast('.').replace(GROUP_PREFIX, "")
        val f = " " + normTitle(base) + " "
        return titles.any { val t = normTitle(it); t.length >= 2 && f.startsWith(" $t ") }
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
            val show = Show(id, info.title, titles, info.seasons, items)
            if (!failed) cache[id] = System.currentTimeMillis() to show
            show
        } catch (e: TmdbException) {
            null
        }
    }
}
