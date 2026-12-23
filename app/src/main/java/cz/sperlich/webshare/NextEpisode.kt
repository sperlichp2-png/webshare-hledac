package cz.sperlich.webshare

/** Dohledání dalšího dílu na Webshare (po skončení přehrávaného), ve stejném jazyce a kvalitě, když to jde. */
object NextEpisode {
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")

    /** Blokující – volat mimo hlavní vlákno. */
    fun find(api: WebshareApi, fileName: String, showAdult: Boolean): Item? {
        val (s, e) = NameParser.episode(fileName) ?: return null
        val title = NameParser.cleanTitle(fileName.replace(GROUP_PREFIX, ""))
        if (title.length < 2) return null
        val current = Item.of(WsFile("", fileName, "", 0L, ""))
        val q = NameParser.stripDiacritics(title)

        fun search(query: String, offset: Int = 0) = try {
            api.search(query, "video", "", 100, offset).files
        } catch (ex: WebshareException) {
            emptyList()
        }

        fun usable(files: List<WsFile>) = files.distinctBy { it.ident }
            .filter { SeriesFinder.matches(it.name, listOf(title)) }
            .map { Item.of(it) }
            .filter { it.isVideo && it.episode != null && !NameParser.isTrailer(it.f.name, it.f.size) }
            .filter { showAdult || !NameParser.looksAdult(it.f.name) }

        fun best(items: List<Item>) = items.sortedWith(
            compareByDescending<Item> { it.lang == current.lang }
                .thenByDescending { it.lang.startsWith("CZ") }
                .thenByDescending { it.quality == current.quality }
                .thenByDescending { it.f.size }
        ).firstOrNull()

        fun exact(season: Int, ep: Int) = best(
            usable(search("$q S%02dE%02d".format(season, ep)) + search("$q %dx%02d".format(season, ep)))
                .filter { it.episode == season to ep }
        )

        exact(s, e + 1)?.let { return it }
        // Chybí jen jeden díl uprostřed série? Vzít nejbližší další ze stejné série, ne skočit do následující.
        val rest = usable(search("$q S%02d".format(s)) + search(q) + search(q, 100))
        val later = rest.filter { it.episode!!.first == s && it.episode.second > e }
        later.minOfOrNull { it.episode!!.second }?.let { n -> return best(later.filter { it.episode!!.second == n }) }
        return exact(s + 1, 1) ?: best(rest.filter { it.episode == s + 1 to 1 })
    }
}
