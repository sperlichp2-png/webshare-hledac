package cz.sperlich.webshare

/** Dohledání dalšího dílu na Webshare (po skončení přehrávaného), ve stejném jazyce a kvalitě, když to jde. */
object NextEpisode {
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")

    /** Blokující – volat mimo hlavní vlákno. */
    fun find(api: WebshareApi, fileName: String, showAdult: Boolean): Item? {
        val ep = NameParser.episode(fileName) ?: return null
        val title = NameParser.cleanTitle(fileName.replace(GROUP_PREFIX, ""))
        if (title.length < 2) return null
        val current = Item.of(WsFile("", fileName, "", 0L, ""))
        val q = NameParser.stripDiacritics(title)
        for ((s, e) in listOf(ep.first to ep.second + 1, ep.first + 1 to 1)) {
            fun search(query: String, offset: Int = 0) = try {
                api.search(query, "video", "", 100, offset).files
            } catch (ex: WebshareException) {
                emptyList()
            }
            fun pick(files: List<WsFile>) = files.distinctBy { it.ident }
                .filter { SeriesFinder.matches(it.name, listOf(title)) && NameParser.episode(it.name) == s to e }
                .map { Item.of(it) }
                .filter { it.isVideo && !NameParser.isTrailer(it.f.name, it.f.size) }
                .filter { showAdult || !NameParser.looksAdult(it.f.name) }
            var found = pick(search("$q S%02dE%02d".format(s, e)) + search("$q %dx%02d".format(s, e)))
            if (found.isEmpty()) found = pick(search("$q S%02d".format(s)) + search(q) + search(q, 100))
            val best = found.sortedWith(
                compareByDescending<Item> { it.lang == current.lang }
                    .thenByDescending { it.lang.startsWith("CZ") }
                    .thenByDescending { it.quality == current.quality }
                    .thenByDescending { it.f.size }
            ).firstOrNull()
            if (best != null) return best
        }
        return null
    }
}
