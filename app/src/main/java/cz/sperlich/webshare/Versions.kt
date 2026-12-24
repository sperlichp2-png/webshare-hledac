@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package cz.sperlich.webshare

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// ======================= seskupení výsledků podle titulu =======================
data class TitleGroup(
    val key: String,
    val title: String,
    val year: Int?,
    val episode: Pair<Int, Int>?,
    val items: List<Item>,
) {
    val qualities get() = NameParser.QUALITIES.filter { q -> items.any { it.quality == q } }
    val langs get() = NameParser.LANGS.filter { l -> items.any { it.lang == l } }
    val isSeries get() = episode == null && items.any { it.isSeries }
    val seasons get() = items.mapNotNull { seasonOf(it) }.toSet().size
    /** Např. „3. série“, „1.–3. série“, „série 1, 3“. */
    val seasonLabel: String get() {
        val nums = items.mapNotNull { seasonOf(it) }.toSortedSet().toList()
        return when {
            nums.isEmpty() -> "seriál"
            nums.size == 1 -> "${nums[0]}. série"
            nums.last() - nums.first() == nums.size - 1 -> "${nums.first()}.–${nums.last()}. série"
            else -> "série " + nums.joinToString(", ")
        }
    }
    val episodes get() = items.mapNotNull { i -> i.episode }.toSet().size
    val best get() = items.maxByOrNull { (4 - QUALITY_RANK.indexOf(it.quality).let { r -> if (r < 0) 4 else r }) * 1_000_000L + it.f.size / 1_000_000 } ?: items.first()
}

val QUALITY_RANK = listOf("4K", "1080p", "720p", "SD", "")

private val NORM_RX = Regex("[^a-z0-9]+")
fun normTitle(s: String) =
    NameParser.stripDiacritics(s).lowercase().replace(NORM_RX, " ").trim()

private val SEASON_RX = Regex("(?i)\\bs(\\d{1,2})\\b|\\bseason\\s?(\\d{1,2})\\b|\\b(\\d{1,2})\\s?\\.?\\s?(serie|série|rada|řada)\\b")

/** Číslo série souboru (z S01E02, „S01“, „1. série“…), nebo null. */
fun seasonOf(i: Item): Int? = i.episode?.first ?: SEASON_RX.find(i.f.name.replace('.', ' ').replace('_', ' '))
    ?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()

fun groupItems(items: List<Item>, query: String = "", bySize: Boolean = false): List<TitleGroup> {
    val map = LinkedHashMap<String, MutableList<Item>>()
    items.forEach { i ->
        // Seriály: jedna skupina za celý seriál (série a díly se vyberou až uvnitř).
        val key = if (i.isSeries) normTitle(i.title) + "|serial"
        else normTitle(i.title) + "|" + (i.year ?: "")
        map.getOrPut(key) { mutableListOf() }.add(i)
    }
    val groups = map.map { (k, list) ->
        val series = list.any { it.isSeries }
        TitleGroup(k, list.first().title, if (series) null else list.first().year, null, list)
    }
    val q = normTitle(query)
    if (q.isEmpty()) return groups
    // Nejdřív přesná shoda názvu, pak začátek názvu, pak obsahuje; u seriálů navíc větší seriály (víc dílů) nahoru.
    fun rank(g: TitleGroup): Int {
        val t = normTitle(g.title)
        return when {
            t == q -> 0
            t.startsWith(q) -> 1
            t.contains(q) -> 2
            else -> 3
        }
    }
    return groups.sortedWith(
        compareBy<TitleGroup> { rank(it) }.thenBy { if (bySize) -it.items.size else 0 }
    )
}

@Composable
fun GroupCard(g: TitleGroup, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().focusRing(MaterialTheme.shapes.medium),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(g.best, Modifier.width(132.dp).height(74.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    g.title + (g.year?.let { " ($it)" } ?: ""),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (g.isSeries) {
                        Tag("📺 " + g.seasonLabel, cs.tertiary)
                        if (g.episodes > 0) Tag("${g.episodes} " + (if (g.episodes == 1) "díl" else if (g.episodes in 2..4) "díly" else "dílů"), cs.secondary)
                    }
                    g.episode?.let { Tag("S%02d E%02d".format(it.first, it.second), cs.tertiary) }
                    g.qualities.forEach { Tag(it, qualityColor(it)) }
                    g.langs.forEach { Tag(it, langColor(it)) }
                }
                Text(
                    "${g.items.size} ${versionsWord(g.items.size)}  ·  ${humanSize(g.items.minOf { it.f.size })} – ${humanSize(g.items.maxOf { it.f.size })}",
                    style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                )
            }
            Text("›", fontSize = 28.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

fun seasonsWord(n: Int) = if (n == 1) "série" else if (n in 2..4) "série" else "sérií"

fun versionsWord(n: Int) = if (n == 1) "verze" else if (n in 2..4) "verze" else "verzí"

// ======================= nabídka verzí (jako v Kodi) =======================
private val LANG_GROUPS = listOf("CZ dabing", "Nejspíš CZ", "CZ titulky", "SK", "EN", "Ostatní")
/** Děti titulky nečtou, slovenský dabing je pro ně lepší. */
private val KIDS_GROUPS = listOf("CZ dabing", "Nejspíš CZ", "SK", "CZ titulky", "EN", "Ostatní")
fun groupRank(group: String, kids: Boolean) = (if (kids) KIDS_GROUPS else LANG_GROUPS).indexOf(group)
private val GROUP_COLORS = mapOf(
    "CZ dabing" to Color(0xFFD32F2F), "Nejspíš CZ" to Color(0xFFC2553A), "CZ titulky" to Color(0xFFAD1457), "SK" to Color(0xFF00897B),
    "EN" to Color(0xFF1E88E5), "Ostatní" to Color(0xFF757575),
)

/** Zvukový kodek, který Chromecast / TV přes Google Cast umí přehrát. */
fun tvAudioOk(format: String): Boolean {
    val f = format.uppercase()
    return listOf("AAC", "MPEG", "MP3", "OPUS", "VORBIS", "FLAC").any { f.contains(it) } && !f.contains("AC-3") && !f.contains("AC3")
}

/** Český název titulu, když se liší od původního. Soubor pojmenovaný česky bývá česky i namluvený. */
fun czechTitle(titles: List<String>): String? {
    val t = normTitle(titles.firstOrNull().orEmpty())
    return t.takeIf { it.length >= 3 && titles.drop(1).any { o -> normTitle(o).let { n -> n.length >= 2 && n != t } } }
}

/** Jazyk stopy není vyplněný. */
private val UNKNOWN_LANG = setOf("?", "UND", "MIS", "MUL", "ZXX", "UNK")

/** cz = český název podle czechTitle. */
data class Version(val item: Item, val info: FileInfo?, val cz: String? = null) {
    val audioLangs: List<String> = info?.audio?.map { langName(it.lang) }?.filter { it !in UNKNOWN_LANG }?.distinct().orEmpty()
    val group: String = when {
        "CZ" in audioLangs -> "CZ dabing"
        item.lang == "CZ" -> "CZ dabing"
        item.lang == "CZ tit" -> "CZ titulky"
        item.lang == "SK" || "SK" in audioLangs -> "SK"
        "EN" in audioLangs || NameParser.saysEn(item.f.name) -> "EN"
        cz != null && audioLangs.isEmpty() && " $cz " in " ${normTitle(item.f.name)} " -> "Nejspíš CZ"
        item.lang == "EN" -> "EN"
        else -> "Ostatní"
    }
    val quality: String = info?.let { fi ->
        val w = fi.width
        val h = fi.height
        when {
            w == 0 && h == 0 -> null
            h >= 1600 || w >= 3200 -> "4K"
            h >= 900 || w >= 1800 -> "1080p"
            h >= 650 || w >= 1200 -> "720p"
            else -> "SD"
        }
    } ?: item.quality
    /** true = zvuk půjde i na TV, false = na TV nejspíš bez zvuku, null = nevíme */
    val tvAudio: Boolean? = info?.audio?.takeIf { it.isNotEmpty() }?.any { tvAudioOk(it.format) }
    val audioText: String = info?.audio?.joinToString(", ") { a ->
        listOf(langName(a.lang), channelsText(a.channels), a.format).filter { it.isNotEmpty() && it != "?" }.joinToString(" ")
    }.orEmpty()
}

/** autoPlay: "tv" / "phone" = po načtení rovnou pustit nejlepší verzi (hlasový příkaz „pusť … na televizi“). */
data class VersionsRequest(
    val title: String,
    val items: List<Item>?,
    val query: String?,
    val series: Boolean,
    val autoPlay: String? = null,
    val tmdbId: Int? = null,
    val titles: List<String> = emptyList(),
    val year: String = "",
    val info: TmdbItem? = null,
    /** Konkrétní díl, který se má dohledat (série, díl). */
    val episode: Pair<Int, Int>? = null,
    /** Rozkoukaný čas – nová verze může začít tam, kde se skončilo. */
    val resumeAt: Long = 0L,
    /** Naposledy puštěný soubor. */
    val last: Watch? = null,
)

fun versionGroupColor(group: String): Color = GROUP_COLORS[group] ?: Color(0xFF757575)

private fun versionOrder(kids: Boolean) = compareBy<Version>(
    { groupRank(it.group, kids) },
    { it.item.episode?.first ?: 0 },
    { it.item.episode?.second ?: 0 },
    { if (Cast.connected && !Cast.onTvApp && it.tvAudio == false) 1 else 0 },
    { QUALITY_RANK.indexOf(it.quality).let { r -> if (r < 0) 9 else r } },
    { -it.item.f.size },
)

/** Naposledy puštěný soubor musí být ve výběru vždy. */
private fun withLast(list: List<Item>, w: Watch?): List<Item> =
    if (w == null || list.any { it.f.ident == w.ident }) list else list + Item.of(w.toWsFile())

@Composable
fun VersionsSheet(vm: MainViewModel, req: VersionsRequest, onOpenDetail: (Item) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf(req.items) }
    var error by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableIntStateOf(0) }
    var busyIdent by remember { mutableStateOf<String?>(null) }
    var castMedia by remember { mutableStateOf<CastMedia?>(null) }
    val kids = Profile.kids(ctx)
    val order = remember(kids) { versionOrder(kids) }
    val cz = remember(req) { czechTitle(req.titles.ifEmpty { listOf(req.query ?: req.title) } + listOfNotNull(req.query)) }
    // Díl ze seznamu série, u kterého není žádná česká verze: dohledat ho ještě cíleně, i pod druhým názvem.
    var deeper by remember(req) { mutableStateOf(req.items != null && req.episode != null && req.titles.isNotEmpty() && req.items.none { it.lang == "CZ" }) }

    // 1) Když přicházíme ze žebříčku, nejdřív vyhledat soubory na Webshare.
    LaunchedEffect(req) {
        if (deeper) {
            try {
                val more = SeriesFinder.episodeFiles(vm, req.titles, req.episode!!.first, req.episode.second)
                items = (items.orEmpty() + more).distinctBy { it.f.ident }
            } catch (e: WebshareException) {
                // zůstane, co už je v seznamu
            }
            deeper = false
        } else if (items == null && req.episode != null) {
            try {
                val found = SeriesFinder.episodeFiles(vm, listOf(req.query ?: req.title) + req.titles, req.episode.first, req.episode.second)
                items = withLast(found, req.last)
            } catch (e: WebshareException) {
                error = e.message
                items = withLast(emptyList(), req.last)
            }
        } else if (items == null && req.query != null && req.tmdbId != null && !req.series) {
            // Film ze žebříčku: hledat český i původní název a nechat jen soubory, které k filmu opravdu patří.
            try {
                items = withContext(Dispatchers.IO) {
                    SeriesFinder.movieFiles({ q, n, o -> vm.api.search(q, "video", "", n, o) }, listOf(req.query) + req.titles, req.year, deep = true)
                        .filter { vm.showAdult || !NameParser.looksAdult(it.f.name) }
                        .let { withLast(it, req.last) }
                }
            } catch (e: WebshareException) {
                error = e.message
                items = emptyList()
            }
        } else if (items == null && req.query != null) {
            try {
                val found = withContext(Dispatchers.IO) {
                    val a = vm.api.search(req.query, "video", "", 100, 0).files
                    val b = if (a.size >= 100) vm.api.search(req.query, "video", "", 100, 100).files else emptyList()
                    (a + b).distinctBy { it.ident }
                }.map { Item.of(it) }.filter { it.isVideo && !NameParser.isTrailer(it.f.name, it.f.size) }
                val q = normTitle(req.query)
                val matching = found.filter { normTitle(it.title).let { t -> t.contains(q) || q.contains(t) && t.length > 2 } }
                items = (matching.ifEmpty { found }).let { list ->
                    if (req.series) list.filter { it.isSeries }.ifEmpty { list } else list.filter { !it.isSeries }.ifEmpty { list }
                }
            } catch (e: WebshareException) {
                error = e.message
                items = emptyList()
            }
        }
    }
    // 2) Zjistit jazyk zvuku, rozlišení a kodeky (jako Kodi) – paralelně, max. 60 souborů.
    val list = items
    val check = if (req.autoPlay != null) 12 else 60
    LaunchedEffect(list) {
        if (list.isNullOrEmpty()) return@LaunchedEffect
        // Nejdřív nadějné verze podle názvu; při rovnou spuštěném přehrávání stačí ověřit dvanáct nejlepších.
        val pick = list.map { Version(it, vm.infoCache[it.f.ident], cz) }.sortedWith(order).take(check).map { it.item }
        val todo = pick.filter { vm.infoCache[it.f.ident] == null }
        done = pick.size - todo.size
        val sem = Semaphore(8)
        withContext(Dispatchers.IO) {
            coroutineScope {
                todo.map { it ->
                    async {
                        sem.withPermit {
                            try {
                                val fi = vm.api.fileInfo(it.f.ident)
                                withContext(Dispatchers.Main) { vm.infoCache[it.f.ident] = fi }
                            } catch (e: Exception) {
                                // bez informací – použije se název souboru
                            }
                            withContext(Dispatchers.Main) { done++ }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    var fromTime by remember(req) { mutableStateOf(req.resumeAt > 0) }

    fun act(picked: Item, tv: Boolean) {
        if (busyIdent != null) return
        scope.launch {
            busyIdent = picked.f.ident
            try {
                // Ručně vybranou verzi nenahrazovat, u automatického spuštění při chybě vzít další.
                val (item, link) = withContext(Dispatchers.IO) {
                    if (req.autoPlay != null) Rescue.link(vm.api, picked, vm.showAdult) else picked to vm.api.fileLink(picked.f.ident, "video_stream")
                }
                val ep = item.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""
                // Jiná verze se může jmenovat jinak (česky místo anglicky), v Rozkoukaných má zůstat jen jedna karta.
                req.last?.let { if (it.key != watchKey(item)) WatchStore.removeKey(ctx, it.key) }
                if (tv) {
                    val start = if (req.resumeAt > 0) (if (fromTime) req.resumeAt else 0L)
                    else Profile.positions(ctx).getLong(item.f.ident, 0L)
                    val media = CastMedia(
                        link, item.title + ep, item.f.img, Cast.mimeFor(item.f.type, item.isAudio), start, item.isAudio, item.f.ident,
                        name = item.f.name, type = item.f.type, size = item.f.size, adult = NameParser.looksAdult(item.f.name),
                    )
                    if (Cast.playOnConnected(media)) {
                        onClose()
                    } else {
                        // Zkusit naposledy použitou televizi s PvS Cinema, jinak nabídnout výběr.
                        val host = TvDiscovery.savedHost(ctx)
                        val name = if (host.isNotEmpty()) withContext(Dispatchers.IO) { TvDiscovery.probe(host) } else null
                        if (name != null) {
                            Cast.playOnTvApp(TvTarget(TvDiscovery.savedName(ctx).ifEmpty { name }, host, TvReceiverService.PORT), media)
                            onClose()
                        } else {
                            castMedia = media
                        }
                    }
                } else {
                    ctx.startActivity(
                        playerIntent(ctx, item, link, item.title + ep, false).apply {
                            if (req.resumeAt > 0) putExtra(PlayerActivity.EXTRA_START, if (fromTime) req.resumeAt else 0L)
                        }
                    )
                    onClose()
                }
            } catch (e: WebshareException) {
                Toast.makeText(ctx, e.message, Toast.LENGTH_LONG).show()
            } finally {
                busyIdent = null
            }
        }
    }

    // 3) Hlasový příkaz „pusť …“: po zjištění údajů rovnou pustit nejlepší verzi.
    var autoDone by remember { mutableStateOf(false) }
    LaunchedEffect(list, done, deeper) {
        val l = list ?: return@LaunchedEffect
        if (req.autoPlay == null || autoDone || deeper || l.isEmpty()) return@LaunchedEffect
        if (done < minOf(l.size, check)) return@LaunchedEffect
        autoDone = true
        val best = l.map { Version(it, vm.infoCache[it.f.ident], cz) }.sortedWith(order).first()
        // Dětem se samo pouští jen česky nebo slovensky; jinak zůstane stránka, kde je vidět, co je k dispozici.
        if (kids && best.group !in setOf("CZ dabing", "Nejspíš CZ", "SK")) return@LaunchedEffect
        Toast.makeText(ctx, "Pouštím: ${best.item.title} · ${best.group} · ${best.quality}", Toast.LENGTH_SHORT).show()
        act(best.item, req.autoPlay == "tv")
    }

    // Popis a obrázek filmu, i když se přišlo z hledání.
    var info by remember(req) { mutableStateOf(req.info) }
    LaunchedEffect(req) { if (info == null && !req.series) info = vm.findMovie(req) }

    val sorted = remember(list, done, vm.infoCache.size) { list?.map { Version(it, vm.infoCache[it.f.ident], cz) }?.sortedWith(order) }
    val adult = list.orEmpty().any { it.f.adult || NameParser.looksAdult(it.f.name) }
    val name = req.title.removeSuffix(" (${req.year})")
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize().tvFocusFrame(), color = cs.background) {
            MoviePage(
                vm, name, info, req.series, if (req.series || adult) null else info?.title ?: req.query ?: name,
                sorted, error, done, minOf(list?.size ?: 0, check) + (if (deeper) 1 else 0), busyIdent,
                fav = if (req.series || list == null || (list.isEmpty() && info == null) || list.any { it.episode != null }) null else FavTitle(
                    series = false, title = info?.title ?: name, query = req.query ?: name, tmdbId = req.tmdbId ?: info?.id,
                    poster = info?.poster.orEmpty().ifEmpty { list.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty() },
                    year = req.year.ifEmpty { info?.year.orEmpty() }, original = req.titles.getOrNull(1) ?: info?.original.orEmpty(), adult = adult,
                ),
                onClose = onClose, onPlay = { i, tv -> act(i, tv) }, onDetail = onOpenDetail,
                resumeAt = req.resumeAt, fromTime = fromTime, onFromTime = { fromTime = it }, lastIdent = req.last?.ident,
            )
        }
    }
    castMedia?.let { m -> CastPicker(m) { castMedia = null } }
}

@Composable
fun VersionRow(v: Version, busy: Boolean, last: Boolean = false, onOpen: (() -> Unit)?, onPlay: () -> Unit, onCast: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Row(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHigh)
            .clickable(onClick = onPlay).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(58.dp).background(qualityColor(v.quality), RoundedCornerShape(10.dp)).padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(v.quality.ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val ep = v.item.episode?.let { "S%02dE%02d · ".format(it.first, it.second) } ?: ""
            val res = v.info?.takeIf { it.width > 0 }?.let { " · ${it.width}×${it.height}" } ?: ""
            val len = v.info?.takeIf { it.length > 0 }?.let { " · ${hms(it.length.toLong())}" } ?: ""
            Text(
                ep + humanSize(v.item.f.size) + " · " + v.item.f.type.uppercase() + res + len,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (v.audioText.isNotEmpty()) "Zvuk: ${v.audioText}" else v.item.f.name,
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (last) Text("Naposledy puštěno", style = MaterialTheme.typography.labelSmall, color = cs.primary)
            if (v.tvAudio == false && !Cast.onTvApp) {
                Text("⚠ přes Chromecast bez zvuku (v TV appce hraje)", style = MaterialTheme.typography.labelSmall, color = cs.error)
            }
        }
        if (busy) CircularProgressIndicator(Modifier.padding(start = 10.dp).size(24.dp), strokeWidth = 2.dp)
        else Icon(Icons.Filled.PlayArrow, "Pustit", tint = cs.primary, modifier = Modifier.padding(start = 8.dp))
    }
    if (onCast != null) androidx.compose.material3.IconButton(onClick = onCast) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_tv), "Pustit na televizi")
    }
    if (onOpen != null) androidx.compose.material3.IconButton(onClick = onOpen) { Icon(Icons.Filled.MoreVert, "Podrobnosti a stažení") }
    }
}

// ======================= seriál: série → díly → verze =======================
data class SeriesRequest(val title: String, val items: List<Item>?, val query: String?, val tmdbId: Int? = null, val info: TmdbItem? = null)

@Composable
fun SeriesSheet(vm: MainViewModel, req: SeriesRequest, onPickEpisode: (VersionsRequest) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var items by remember(req) { mutableStateOf(if (vm.tmdbKey.isBlank()) req.items else null) }
    var error by remember { mutableStateOf<String?>(null) }
    var show by remember(req) { mutableStateOf<SeriesFinder.Show?>(null) }
    var opened by remember(req) { mutableStateOf(false) }
    var again by remember(req) { mutableIntStateOf(0) }
    LaunchedEffect(req, again) {
        opened = false
        val found = SeriesFinder.open(vm, req.tmdbId, req.query ?: req.title) { show = it }
        found?.let { if (it.items.isEmpty() && it.complete && !it.partial) vm.showMissing(it.id) }
        if (found != null && (found.items.isNotEmpty() || req.items.isNullOrEmpty())) {
            show = found
            items = found.items
        } else if (req.items != null) {
            show = null
            items = req.items
        } else if (req.query != null) {
            show = null
            try {
                val files = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val a = async { vm.api.search(req.query, "video", "", 100, 0).files }
                        val b = async { try { vm.api.search(req.query, "video", "", 100, 100).files } catch (e: WebshareException) { emptyList() } }
                        (a.await() + b.await()).distinctBy { it.ident }
                    }
                }.map { Item.of(it) }.filter { it.isVideo && it.isSeries && !NameParser.isTrailer(it.f.name, it.f.size) }
                val q = normTitle(req.query)
                items = files.filter { normTitle(it.title).let { t -> t.contains(q) || q.contains(t) && t.length > 2 } }.ifEmpty { files }
            } catch (e: WebshareException) {
                error = e.message
                items = emptyList()
            }
        }
        opened = true
    }
    val list = items
    // Těžké výpočty jen jednou pro dané soubory (dřív se opakovaly při každém překreslení).
    val qNorm = remember(req) { normTitle(req.query ?: req.title) }
    val titleGroups = remember(list) {
        list?.groupBy { normTitle(it.title) }?.entries
            ?.sortedWith(compareBy<Map.Entry<String, List<Item>>> { if (it.key == qNorm) 0 else 1 }.thenByDescending { it.value.size })
            ?.map { it.key to it.value }.orEmpty()
    }
    var pickedKey by remember(req) { mutableStateOf<String?>(null) }
    val chooseTitle = show == null && req.query != null && titleGroups.size > 1
    val activeKey = if (chooseTitle) (pickedKey?.takeIf { k -> titleGroups.any { it.first == k } } ?: titleGroups.first().first) else null
    val shownItems = if (chooseTitle) titleGroups.first { it.first == activeKey }.second else list
    val bySeason = remember(shownItems) {
        shownItems?.groupBy { seasonOf(it) ?: 0 }?.toSortedMap(compareBy { if (it == 0) 999 else it })
    }
    var season by androidx.compose.runtime.saveable.rememberSaveable(req.title, req.tmdbId) { mutableStateOf<Int?>(null) }
    val episodesBySeason = remember(bySeason) {
        bySeason?.mapValues { (_, files) ->
            Triple(
                files.filter { it.episode == null },
                files.filter { it.episode != null }.groupBy { it.episode!!.second }.toSortedMap(),
                files.mapNotNull { it.episode?.second }.toSet().size,
            )
        }.orEmpty()
    }

    val showKeys = remember(show?.id, req) { (show?.titles ?: listOf(req.title, req.query ?: req.title)).map { normTitle(it) }.toSet() }
    val watch = vm.watching.firstOrNull { it.episode != null && normTitle(it.showTitle) in showKeys }
    // Nabízejí se jen série, které na Webshare opravdu jsou. Výjimka: ta, kterou se začíná, dokud není ověřená.
    val startSeason = watch?.episode?.first ?: show?.seasons?.firstOrNull()
    val seasonList = remember(show?.id, bySeason, startSeason, show?.checked) {
        val known = bySeason?.keys.orEmpty()
        val start = startSeason?.takeIf { show != null && it > 0 && it !in show!!.checked }
        (known.filter { it > 0 } + listOfNotNull(start)).distinct().sorted() + if (0 in known) listOf(0) else emptyList()
    }
    // Začátek: rozkoukaná série, jinak první, kde něco je. Vybraná série se pak nemění, i když se nahoře objeví další.
    var auto by remember(req) { mutableStateOf<Int?>(null) }
    val current = season?.takeIf { it in seasonList } ?: auto?.takeIf { it in seasonList }
        ?: watch?.episode?.first?.takeIf { it in seasonList } ?: seasonList.firstOrNull()

    var epInfo by remember(req) { mutableStateOf<Map<Int, Pair<String, String>>>(emptyMap()) }
    var filling by remember(req) { mutableStateOf(false) }
    LaunchedEffect(show?.id, current, opened) {
        epInfo = emptyMap()
        val sh = show ?: return@LaunchedEffect
        val sn = current?.takeIf { it > 0 } ?: return@LaunchedEffect
        // Názvy dílů z TMDB a soubory z Webshare se načítají zároveň.
        val names = async(Dispatchers.IO) { try { Tmdb(vm.tmdbKey).episodes(sh.id, sn) } catch (e: TmdbException) { emptyMap() } }
        launch { epInfo = names.await() }
        if (!opened) return@LaunchedEffect
        filling = true
        try {
            val r = SeriesFinder.loadSeason(vm, sh, sn, { names.await().keys.sorted() }) { part ->
                show = part
                items = part.items
            }
            show = r
            items = r.items
            if (season == null && r.items.any { it.episode?.first == sn }) auto = sn
            if (season == null) {
                val eps = r.items.mapNotNull { it.episode }
                val w = watch?.episode
                if (watch?.done == true && w != null && w.first == sn && eps.none { it.first == sn && it.second > w.second }) {
                    seasonList.firstOrNull { it > sn }?.let { auto = it }
                } else if (watch == null && eps.none { it.first == sn }) eps.minOfOrNull { it.first }?.let { auto = it }
            }
        } finally {
            filling = false
        }
    }
    var scanning by remember(req) { mutableStateOf(false) }
    LaunchedEffect(show?.id, opened, filling) {
        val sh = show ?: return@LaunchedEffect
        // Nejdřív zobrazená série, teprve potom na pozadí ty ostatní.
        if (!opened || filling || sh.complete || sh.partial) return@LaunchedEffect
        kotlinx.coroutines.delay(150)
        scanning = true
        try {
            SeriesFinder.checkRest(vm, sh) { part ->
                show = part
                items = part.items
            }
            show?.let { if (it.items.isEmpty() && it.complete && !it.partial) vm.showMissing(it.id) }
        } finally {
            scanning = false
        }
    }
    val searching = !opened || filling || show?.let { s ->
        !s.partial && ((!s.complete && list.isNullOrEmpty()) || ((current ?: 0) > 0 && current !in s.loaded))
    } == true
    val nowEps = episodesBySeason[current]?.second.orEmpty()
    // Tlačítko nahoře: rozkoukaný díl, po dokoukaném následující, jinak první neviděný v této sérii.
    val target: Pair<Int, List<Item>>? = when {
        watch != null && !watch.done -> watch.episode!!.second to emptyList()
        watch != null && watch.episode!!.first == current -> nowEps.entries.firstOrNull { it.key > watch.episode!!.second }?.toPair()
        else -> (nowEps.entries.firstOrNull { !Watched.has(ctx, it.value) } ?: nowEps.entries.firstOrNull())?.toPair()
    }
    val resuming = watch != null && !watch.done

    val names = show?.titles ?: listOf(req.query ?: req.title)

    fun goOn() {
        val t = target ?: return
        if (resuming) vm.askResume(watch!!, Cast.connected)
        else onPickEpisode(
            VersionsRequest(
                "${req.title} S%02dE%02d".format(current ?: 0, t.first), t.second, null, true,
                autoPlay = if (Cast.connected) "tv" else "phone", titles = names, episode = current?.takeIf { it > 0 }?.let { it to t.first },
            )
        )
    }

    // Celá stránka místo spodního okna.
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize().tvFocusFrame(), color = cs.background) {
            SeriesPage(
                name = if (chooseTitle) titleGroups.first { it.first == activeKey }.second.first().title else show?.title ?: req.title,
                show = show, loading = searching, error = error,
                titleChoices = if (chooseTitle) titleGroups.take(15).map { Triple(it.first, "${it.second.first().title} · ${it.second.size}", it.first == activeKey) } else emptyList(),
                onTitleChoice = { pickedKey = it; season = null },
                fav = if (list.isNullOrEmpty() && show == null) null else {
                    val name = if (chooseTitle) titleGroups.first { it.first == activeKey }.second.first().title else show?.title ?: req.title
                    FavTitle(
                        series = true, title = name, query = if (chooseTitle) name else req.query ?: req.title, tmdbId = show?.id ?: req.tmdbId,
                        poster = show?.poster.orEmpty().ifEmpty { shownItems?.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty() },
                        adult = shownItems.orEmpty().any { NameParser.looksAdult(it.f.name) },
                    )
                },
                goOnLabel = when {
                    target == null -> if (searching) "Hledám díly…" else null
                    resuming && watch!!.episode!!.first != current -> "Pokračovat: ${watch.episode!!.first}. série, ${target.first}. díl"
                    watch != null && (resuming || watch.episode!!.first == current) -> "Pokračovat ${target.first}. dílem"
                    else -> "Přehrát ${target.first}. díl"
                },
                starting = target == null, onGoOn = { goOn() },
                seasonList = seasonList, seasons = episodesBySeason, current = current, onSeason = { season = it }, epInfo = epInfo, scanning = scanning,
                watch = watch, onClose = onClose, vm = vm, info = req.info,
                onRetry = if (show?.partial == true && !searching) ({ SeriesFinder.forget(show!!.id); again++ }) else null,
                onPack = { onPickEpisode(VersionsRequest("${req.title} – $current. série", it, null, true)) },
                onEpisode = { ep, files -> onPickEpisode(VersionsRequest("${req.title} S%02dE%02d".format(current ?: 0, ep), files, null, true, titles = names, episode = current?.takeIf { it > 0 }?.let { it to ep })) },
            )
        }
    }
}
