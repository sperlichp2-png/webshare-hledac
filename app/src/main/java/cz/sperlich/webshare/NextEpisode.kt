package cz.sperlich.webshare

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

/** Dohledání dalšího dílu na Webshare (po skončení přehrávaného), ve stejném jazyce a kvalitě, když to jde. */
object NextEpisode {
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")
    private val names = ConcurrentHashMap<String, List<String>>()

    /** Blokující – volat mimo hlavní vlákno. kidsKey = klíč TMDB v dětském profilu (hledá se hlavně česky), jinak null. */
    fun find(api: WebshareApi, fileName: String, showAdult: Boolean, kidsKey: String? = null): Item? {
        val title = titleOf(fileName)
        if (title.length < 2) return null
        val titles = if (kidsKey.isNullOrBlank()) listOf(title) else allNames(kidsKey, title)
        return find({ q, offset ->
            try { api.search(q, "video", "", 100, offset).files } catch (ex: WebshareException) { emptyList() }
        }, titles, fileName, showAdult, kidsKey != null) { i -> try { api.fileInfo(i.f.ident) } catch (e: WebshareException) { null } }
    }

    private fun titleOf(fileName: String) = NameParser.cleanTitle(fileName.replace(GROUP_PREFIX, ""))

    /** Všechny názvy seriálu, český první: z „PAW Patrol“ se dá přejít na „Tlapkovou patrolu“. */
    private fun allNames(key: String, title: String): List<String> = names[normTitle(title)] ?: try {
        val tmdb = Tmdb(key)
        val q = normTitle(title)
        val id = tmdb.findTv(title).firstOrNull { normTitle(it.title) == q || normTitle(it.original) == q }?.id
        ((id?.let { tmdb.tvInfo(it).titles.take(2) }.orEmpty()) + title).distinctBy { normTitle(it) }.also { names[q] = it }
    } catch (e: TmdbException) {
        listOf(title)
    }

    internal fun find(search: (String, Int) -> List<WsFile>, titles: List<String>, fileName: String, showAdult: Boolean, kids: Boolean, info: (Item) -> FileInfo?): Item? {
        val (s, e) = NameParser.episode(fileName) ?: return null
        val current = Item.of(WsFile("", fileName, "", 0L, ""))
        val queries = titles.map { NameParser.stripDiacritics(it) }

        fun usable(files: List<WsFile>) = files.distinctBy { it.ident }
            .filter { SeriesFinder.matches(it.name, titles) }
            .map { Item.of(it) }
            .filter { it.isVideo && it.episode != null && !NameParser.isTrailer(it.f.name, it.f.size) }
            .filter { showAdult || !NameParser.looksAdult(it.f.name) }

        fun best(items: List<Item>) = if (kids) czechFirst(items, current.quality, czechTitle(titles), info) else items.sortedWith(
            compareByDescending<Item> { it.lang == current.lang }
                .thenByDescending { it.lang.startsWith("CZ") }
                .thenByDescending { it.quality == current.quality }
                .thenByDescending { it.f.size }
        ).firstOrNull()

        fun exact(season: Int, ep: Int) = best(
            usable(queries.flatMap { q -> search("$q S%02dE%02d".format(season, ep), 0) + search("$q %dx%02d".format(season, ep), 0) })
                .filter { it.episode == season to ep }
        )

        exact(s, e + 1)?.let { return it }
        // Chybí jen jeden díl uprostřed série? Vzít nejbližší další ze stejné série, ne skočit do následující.
        val rest = usable(queries.flatMap { q -> search("$q S%02d".format(s), 0) + search(q, 0) + search(q, 100) })
        val later = rest.filter { it.episode!!.first == s && it.episode.second > e }
        later.minOfOrNull { it.episode!!.second }?.let { n -> return best(later.filter { it.episode!!.second == n }) }
        return exact(s + 1, 1) ?: best(rest.filter { it.episode == s + 1 to 1 })
    }

    /** Pro děti: nejdřív česky, pak nejspíš česky, slovensky… Když to z názvů není jasné, zjistí se jazyk zvuku. */
    fun czechFirst(items: List<Item>, quality: String, cz: String?, info: (Item) -> FileInfo?): Item? {
        fun sorted(l: List<Version>) = l.sortedWith(
            compareBy<Version> { groupRank(it.group, true) }.thenByDescending { it.quality == quality }
                .thenBy { v -> QUALITY_RANK.indexOf(v.quality).let { if (it < 0) 9 else it } }.thenByDescending { it.item.f.size }
        )
        val byName = sorted(items.map { Version(it, null, cz) })
        if (byName.isEmpty() || byName.first().group == "CZ dabing") return byName.firstOrNull()?.item
        val checked = runBlocking { byName.take(10).map { v -> async(Dispatchers.IO) { Version(v.item, info(v.item), cz) } }.awaitAll() }
        return sorted(checked + byName.drop(10)).first().item
    }
}
