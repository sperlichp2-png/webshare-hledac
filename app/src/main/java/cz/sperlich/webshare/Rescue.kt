package cz.sperlich.webshare

/** Záchrana přehrávání: nový odkaz na stejný soubor, a když nejde, jiná verze téhož filmu nebo dílu. */
object Rescue {
    enum class Step { RETRY, FRESH, OTHER }

    /**
     * Co udělat po chybě přehrávače. code = PlaybackException.errorCode.
     * Výpadek sítě → zkusit znovu, odmítnutý odkaz → nový odkaz, poškozený nebo nepodporovaný soubor → jiná verze.
     */
    fun next(code: Int, retries: Int, freshTried: Boolean): Step = when {
        code in 4000..5999 -> Step.OTHER // obraz nebo zvuk tohoto souboru zařízení neumí
        code == 2004 || code == 2005 || code in 3000..3999 -> if (freshTried) Step.OTHER else Step.FRESH
        retries < 2 -> Step.RETRY
        !freshTried -> Step.FRESH
        else -> Step.OTHER
    }

    /** Seřadí náhradní verze: stejný jazyk, pak čeština, pak podobná kvalita. easier = vynechat náročné (chyba dekodéru). */
    fun order(from: Item, list: List<Item>, easier: Boolean): List<Item> {
        val rank = NameParser.QUALITIES
        fun q(i: Item) = rank.indexOf(i.quality).let { if (it < 0) rank.size - 1 else it }
        fun heavy(i: Item) = Regex("(?i)hevc|x265|h\\W?265|av1|10.?bit|2160p|\\b4k\\b|remux").containsMatchIn(i.f.name)
        return list.sortedWith(
            compareByDescending<Item> { it.lang == from.lang }
                .thenByDescending { it.lang.startsWith("CZ") }
                .thenBy { if (easier && heavy(it)) 1 else 0 }
                .thenBy { if (easier && q(it) < q(from)) 1 else 0 }
                .thenBy { kotlin.math.abs(q(it) - q(from)) }
                .thenByDescending { it.f.size }
        )
    }

    /** Další verze téhož filmu nebo dílu. Blokující. */
    fun others(search: (String, Int, Int) -> SearchResult, from: Item, failed: Set<String>, adult: Boolean, easier: Boolean = false): List<Item> {
        val name = from.f.name.replace(Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*"), "")
        val title = NameParser.cleanTitle(name)
        if (title.length < 2) return emptyList()
        val ep = from.episode
        val found = if (ep != null) listOf("$title S%02dE%02d".format(ep.first, ep.second), "$title %dx%02d".format(ep.first, ep.second))
            .flatMap { search(it, 100, 0).files }.distinctBy { it.ident }
            .filter { SeriesFinder.matches(it.name, listOf(title)) }.map { Item.of(it) }
            .filter { it.isVideo && it.episode == ep && !NameParser.isTrailer(it.f.name, it.f.size) }
        else SeriesFinder.movieFiles(search, listOf(title), from.year?.toString().orEmpty(), deep = true)
        return order(from, found.filter { it.f.ident !in failed && !it.f.password && (adult || !NameParser.looksAdult(it.f.name)) }, easier)
    }

    /** Výpadek spojení nebo odhlášení – hledat jinou verzi nemá smysl. */
    fun hopeless(e: WebshareException) = e.message.orEmpty().let { it.startsWith("Nepodařilo se spojit") || it.startsWith("Webshare odpověděl chybou HTTP") } ||
        e.code.startsWith("LOGIN") || e.code.contains("ACCESS")

    /** Odkaz na soubor; když soubor z Webshare zmizel, nejbližší jiná verze. Blokující. */
    fun link(api: WebshareApi, item: Item, adult: Boolean): Pair<Item, String> {
        try {
            return item to api.fileLink(item.f.ident, "video_stream")
        } catch (e: WebshareException) {
            if (hopeless(e) || item.isAudio) throw e
            val other = try {
                others({ q, n, o -> api.search(q, "video", "", n, o) }, item, setOf(item.f.ident), adult).take(3)
            } catch (x: WebshareException) { emptyList() }
            for (o in other) try { return o to api.fileLink(o.f.ident, "video_stream") } catch (x: WebshareException) { /* zkusit další */ }
            throw e
        }
    }
}
