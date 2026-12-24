package cz.sperlich.webshare

import java.text.Normalizer

/** Rozpoznání kvality, jazyka, epizody a čistého názvu z názvu souboru (pravidla z Kodi doplňku). */
object NameParser {
    val QUALITIES = listOf("4K", "1080p", "720p", "SD")
    val LANGS = listOf("CZ", "CZ tit", "SK", "EN")

    private val VIDEO_EXT = setOf(
        "mkv", "mp4", "avi", "m4v", "ts", "wmv", "mov", "mpg", "mpeg", "webm", "m2ts", "vob", "flv", "3gp"
    )
    private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "aac", "ogg", "wav", "opus", "wma", "ape")

    private val EP = listOf(
        Regex("[Ss](\\d{1,2})\\s?[._-]?\\s?[Ee](\\d{1,3})"),
        Regex("(?<!\\d)(\\d{1,2})[xX](\\d{2,3})(?!\\d)"),
        // „Název 1-11“ (série 1, díl 11) – jen na konci názvu nebo před značkou jazyka/kvality, ať se nepletou čísla z názvů filmů.
        Regex(
            "(?i)(?<=\\s)(\\d{1,2})\\s?-\\s?(\\d{1,3})(?=\\s*$|\\s+(?:cz|sk|en|eng|cze|dab|dabing|titulky|tit|hd|web|dvdrip|bdrip|webrip|x264|x265|1080p|720p|480p)\\b)"
        ),
    )
    private val SEASON = Regex(
        "(?i)(\\bs\\d{1,2}\\b|\\bseason\\s?\\d{1,2}\\b|\\b\\d{1,2}\\s?\\.?\\s?(serie|série|rada|řada)\\b|\\bcela serie\\b)"
    )
    private val YEAR = Regex("(?<!\\d)(19[2-9]\\d|20[0-4]\\d)(?!\\d)")

    private val Q = listOf(
        "4K" to Regex("2160p|\\b4k\\b|\\buhd\\b", RegexOption.IGNORE_CASE),
        "1080p" to Regex("1080[pi]|full\\s?hd|\\bfhd\\b", RegexOption.IGNORE_CASE),
        "720p" to Regex("720p|\\bhd\\s?rip\\b|\\bhdtv\\b", RegexOption.IGNORE_CASE),
        "SD" to Regex(
            "480p|576p|360p|dvd\\s?rip|\\bdvd\\b|xvid|divx|\\bsd\\b|\\bvhs\\b|\\btvrip\\b|\\bcam\\b",
            RegexOption.IGNORE_CASE
        ),
    )
    private val CUT = Regex(
        "(?i)\\b(cz|sk|en|eng|cze|czech|dabing|dab|titulky|tit|bluray|blu ray|bdrip|brrip|webrip|web dl|webdl|web|" +
            "hdtv|dvdrip|hdrip|x264|x265|h264|h265|hevc|2160p|1080p|1080i|720p|480p|4k|uhd|remux|hdr|dts|ac3|aac)\\b"
    )

    private val CZ_T = setOf("cz", "cze", "czech", "cesky", "cestina", "czdab", "czdabing", "czsk", "dabcz", "dabingcz", "czdub")
    private val DUB_T = setOf("dabing", "dab", "dabingem", "dub", "dubbing", "czdab", "czdabing", "dabcz", "dabingcz", "czdub")
    private val TIT_T = setOf("tit", "titulky", "titulkama", "cztit", "cztitulky", "sub", "subs", "subtitles")
    private val SK_T = setOf("sk", "slovak", "slovensky", "skdab", "skdabing")
    private val EN_T = setOf("en", "eng", "english")
    private val SCENE_T = setOf(
        "bluray", "bdrip", "brrip", "web", "webrip", "webdl", "dl", "x264", "x265", "h264", "h265", "hevc",
        "amzn", "nf", "dsnp", "hmax", "atvp", "yify", "yts", "rarbg", "proper", "repack", "ddp5", "aac"
    )

    private val ADULT_T = setOf(
        "xxx", "porn", "porno", "pornhub", "erotika", "erotic", "eroticky", "erotik", "hentai", "milf", "nsfw", "18plus",
    )

    private val TRAILER_T = setOf("trailer", "teaser", "upoutavka", "ukazka", "sample", "preview", "promo", "making", "featurette")

    /** Trailer, ukázka nebo moc malé video. Díly seriálů bývají malé (Krteček, Peppa), tam stačí 15 MB. */
    fun isTrailer(name: String, size: Long): Boolean =
        tokens(name).any { it in TRAILER_T } || (size in 1 until (if (episode(name) != null) 15L else 120L) * 1024 * 1024)

    /** Soubor podle názvu vypadá jako obsah pro dospělé. */
    fun looksAdult(name: String): Boolean = tokens(name).any { it in ADULT_T }

    fun ext(f: WsFile): String = f.type.ifEmpty { f.name.substringAfterLast('.', "").lowercase() }
    fun isVideo(f: WsFile) = ext(f) in VIDEO_EXT
    fun isAudio(f: WsFile) = ext(f) in AUDIO_EXT

    private val MARKS = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[\\W_]+")
    private val SPACES = Regex("\\s+")
    private val BRACKET = Regex("[\\[(]")

    fun stripDiacritics(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "")

    fun tokens(s: String): Set<String> =
        stripDiacritics(s).lowercase().split(NON_WORD).filter { it.isNotEmpty() }.toSet()

    private fun spaced(name: String) = name.replace('.', ' ').replace('_', ' ')

    fun quality(name: String): String {
        val n = spaced(name)
        return Q.firstOrNull { it.second.containsMatchIn(n) }?.first ?: ""
    }

    /** "CZ", "CZ tit", "SK", "EN" nebo "" (neznámý). */
    fun lang(name: String): String {
        val t = tokens(name)
        fun any(set: Set<String>) = t.any { it in set }
        return when {
            any(SK_T) && !any(CZ_T) -> "SK"
            any(CZ_T) || any(DUB_T) -> if (any(TIT_T) && !any(DUB_T)) "CZ tit" else "CZ"
            any(TIT_T) -> "CZ tit"
            any(EN_T) || any(SCENE_T) -> "EN"
            else -> ""
        }
    }

    /** Angličtina přímo napsaná v názvu (ne jen odhad podle „WEB-DL“ a podobných značek). */
    fun saysEn(name: String) = tokens(name).any { it in EN_T }

    /** Popisek zvukové stopy („CZ dabing“, „Český 5.1“, „Czech“). */
    fun saysCz(label: String) = tokens(label).any { it in CZ_T || it == "ces" || it.startsWith("cesk") || it.startsWith("cestin") }

    fun episode(rawName: String): Pair<Int, Int>? {
        // Bez přípony a s mezerami místo teček (kvůli zápisu „Název 1-11“).
        val dot = rawName.lastIndexOf('.')
        val base = if (dot > 0 && rawName.length - dot <= 5) rawName.substring(0, dot) else rawName
        val name = spaced(base)
        for ((i, rx) in EP.withIndex()) {
            val m = rx.find(name) ?: continue
            val s = m.groupValues[1].toIntOrNull() ?: continue
            val e = m.groupValues[2].toIntOrNull() ?: continue
            // Díl 0 („S34E00“) je speciál; jen u jednoznačného zápisu.
            if (s !in 0..60 || (e < 1 && (i > 1 || s == 0))) continue
            return s to e
        }
        return null
    }

    fun seasonPack(name: String): Boolean = SEASON.containsMatchIn(spaced(name))

    fun year(name: String): Int? = YEAR.find(name)?.value?.toIntOrNull()

    fun cleanTitle(name: String): String {
        var s = name
        val dot = s.lastIndexOf('.')
        if (dot > 0 && s.length - dot <= 5) s = s.substring(0, dot)
        s = spaced(s).replace(SPACES, " ").trim()
        val cuts = mutableListOf<Int>()
        YEAR.find(s)?.let { if (it.range.first > 0) cuts.add(it.range.first) }
        EP.forEach { rx -> rx.find(s)?.let { if (it.range.first > 0) cuts.add(it.range.first) } }
        SEASON.find(s)?.let { if (it.range.first > 0) cuts.add(it.range.first) }
        CUT.find(s)?.let { if (it.range.first > 0) cuts.add(it.range.first) }
        BRACKET.find(s)?.let { if (it.range.first > 0) cuts.add(it.range.first) }
        val cut = cuts.minOrNull()
        val title = (if (cut != null) s.substring(0, cut) else s).trim(' ', '-', '–', '(', '[', ',')
        return title.ifEmpty { s }
    }
}

/** Soubor z Webshare s předpočítanými údaji pro zobrazení. */
data class Item(
    val f: WsFile,
    val title: String,
    val quality: String,
    val lang: String,
    val episode: Pair<Int, Int>?,
    val seasonPack: Boolean,
    val year: Int?,
    val isVideo: Boolean,
    val isAudio: Boolean,
) {
    val isSeries get() = episode != null || seasonPack

    companion object {
        fun of(f: WsFile) = Item(
            f = f,
            title = NameParser.cleanTitle(f.name),
            quality = NameParser.quality(f.name),
            lang = NameParser.lang(f.name),
            episode = NameParser.episode(f.name),
            seasonPack = NameParser.seasonPack(f.name),
            year = NameParser.year(f.name),
            isVideo = NameParser.isVideo(f),
            isAudio = NameParser.isAudio(f),
        )
    }
}
