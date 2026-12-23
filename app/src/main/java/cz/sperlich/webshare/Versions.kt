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
private val LANG_GROUPS = listOf("CZ dabing", "CZ titulky", "SK", "EN", "Ostatní")
private val GROUP_COLORS = mapOf(
    "CZ dabing" to Color(0xFFD32F2F), "CZ titulky" to Color(0xFFAD1457), "SK" to Color(0xFF00897B),
    "EN" to Color(0xFF1E88E5), "Ostatní" to Color(0xFF757575),
)

/** Zvukový kodek, který Chromecast / TV přes Google Cast umí přehrát. */
fun tvAudioOk(format: String): Boolean {
    val f = format.uppercase()
    return listOf("AAC", "MPEG", "MP3", "OPUS", "VORBIS", "FLAC").any { f.contains(it) } && !f.contains("AC-3") && !f.contains("AC3")
}

data class Version(val item: Item, val info: FileInfo?) {
    val audioLangs: List<String> = info?.audio?.map { langName(it.lang) }?.filter { it != "?" }?.distinct().orEmpty()
    val group: String = when {
        "CZ" in audioLangs -> "CZ dabing"
        item.lang == "CZ" -> "CZ dabing"
        item.lang == "CZ tit" -> "CZ titulky"
        item.lang == "SK" || "SK" in audioLangs -> "SK"
        "EN" in audioLangs || item.lang == "EN" -> "EN"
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
)

private val versionOrder = compareBy<Version>(
    { LANG_GROUPS.indexOf(it.group) },
    { it.item.episode?.first ?: 0 },
    { it.item.episode?.second ?: 0 },
    { if (Cast.connected && !Cast.onTvApp && it.tvAudio == false) 1 else 0 },
    { QUALITY_RANK.indexOf(it.quality).let { r -> if (r < 0) 9 else r } },
    { -it.item.f.size },
)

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

    // 1) Když přicházíme ze žebříčku, nejdřív vyhledat soubory na Webshare.
    LaunchedEffect(req) {
        if (items == null && req.query != null && req.tmdbId != null && !req.series) {
            // Film ze žebříčku: hledat český i původní název a nechat jen soubory, které k filmu opravdu patří.
            try {
                items = withContext(Dispatchers.IO) {
                    val queries = (listOf(req.query) + req.titles).filter { it.isNotBlank() }.distinct()
                    queries.flatMapIndexed { i, q ->
                        val a = vm.api.search(q, "video", "", 100, 0).files
                        a + if (i == 0 && a.size >= 100) vm.api.search(q, "video", "", 100, 100).files else emptyList()
                    }.distinctBy { it.ident }
                        .filter { SeriesFinder.movieMatches(it.name, queries, req.year) }
                        .map { Item.of(it) }
                        .filter { it.isVideo && !NameParser.isTrailer(it.f.name, it.f.size) }
                        .filter { vm.showAdult || !NameParser.looksAdult(it.f.name) }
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
    LaunchedEffect(list) {
        if (list.isNullOrEmpty()) return@LaunchedEffect
        val todo = list.take(60).filter { vm.infoCache[it.f.ident] == null }
        done = list.size - todo.size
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

    fun act(item: Item, tv: Boolean) {
        if (busyIdent != null) return
        scope.launch {
            busyIdent = item.f.ident
            try {
                val link = withContext(Dispatchers.IO) { vm.api.fileLink(item.f.ident, "video_stream") }
                val ep = item.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""
                if (tv) {
                    val start = ctx.getSharedPreferences("pozice", Context.MODE_PRIVATE).getLong(item.f.ident, 0L)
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
                        playerIntent(ctx, item, link, item.title + ep, false)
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
    LaunchedEffect(list, done) {
        val l = list ?: return@LaunchedEffect
        if (req.autoPlay == null || autoDone || l.isEmpty()) return@LaunchedEffect
        if (done < minOf(l.size, 60)) return@LaunchedEffect
        autoDone = true
        val best = l.map { Version(it, vm.infoCache[it.f.ident]) }.sortedWith(versionOrder).first()
        Toast.makeText(ctx, "Pouštím: ${best.item.title} · ${best.group} · ${best.quality}", Toast.LENGTH_SHORT).show()
        act(best.item, req.autoPlay == "tv")
    }

    ModalBottomSheet(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(req.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "Vyber verzi · seřazeno podle jazyka a kvality" + if (Cast.connected && !Cast.onTvApp) " · nahoře verze se zvukem pro Chromecast" else "",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            WatchedToggle(list.orEmpty())
            if (!req.series && !list.isNullOrEmpty() && list.all { it.episode == null }) {
                val name = req.title.removeSuffix(" (${req.year})")
                FavTitleButton(
                    FavTitle(
                        series = false, title = name, query = req.query ?: name, tmdbId = req.tmdbId,
                        poster = list.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty(), year = req.year,
                        original = req.titles.getOrNull(1).orEmpty(),
                        adult = list.any { NameParser.looksAdult(it.f.name) },
                    )
                )
            }
            Spacer(Modifier.height(8.dp))
            val total = list?.size ?: 0
            when {
                list == null -> Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Hledám na Webshare…")
                }
                error != null -> Text(error ?: "", color = cs.error, modifier = Modifier.padding(vertical = 16.dp))
                list.isEmpty() -> EmptyState("🤷", "Na Webshare nic", "Zkus hledat podle původního názvu.")
                else -> {
                    val loading = done < minOf(total, 60)
                    if (loading) {
                        Text(
                            "Zjišťuji jazyk a kvalitu… $done / ${minOf(total, 60)}",
                            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                        )
                        LinearProgressIndicator(
                            progress = { done.toFloat() / minOf(total, 60).coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        )
                    }
                    val versions = list.map { Version(it, vm.infoCache[it.f.ident]) }
                    val sorted = versions.sortedWith(versionOrder)
                    val maxH = (LocalConfiguration.current.screenHeightDp * 0.78f).dp
                    LazyColumn(Modifier.heightIn(max = maxH), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        var lastGroup = ""
                        sorted.forEach { v ->
                            if (v.group != lastGroup) {
                                lastGroup = v.group
                                val count = sorted.count { it.group == v.group }
                                item(key = "h_" + v.group) {
                                    Row(Modifier.padding(top = 10.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Tag(v.group, GROUP_COLORS[v.group] ?: cs.secondary)
                                        Spacer(Modifier.width(8.dp))
                                        Text("$count", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                    }
                                }
                            }
                            item(key = v.item.f.ident) {
                                VersionRow(
                                    v,
                                    busy = busyIdent == v.item.f.ident,
                                    onOpen = { onOpenDetail(v.item) },
                                    onPlay = { act(v.item, false) },
                                    onCast = if (isTvDevice(ctx)) null else ({ act(v.item, true) }),
                                )
                            }
                        }
                        item(key = "konec") { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }
    castMedia?.let { m -> CastPicker(m) { castMedia = null } }
}

@Composable
fun VersionRow(v: Version, busy: Boolean, onOpen: () -> Unit, onPlay: () -> Unit, onCast: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().focusRing(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen).padding(horizontal = 10.dp, vertical = 8.dp),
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
            if (v.tvAudio == false && !Cast.onTvApp) {
                Text("⚠ přes Chromecast bez zvuku (v TV appce hraje)", style = MaterialTheme.typography.labelSmall, color = cs.error)
            }
        }
        if (busy) {
            CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
        } else {
            if (onCast != null) {
                FilledTonalIconButton(onClick = onCast, modifier = Modifier.size(42.dp)) { Text("📺", fontSize = 17.sp) }
                Spacer(Modifier.width(4.dp))
            }
            FilledIconButton(onClick = onPlay, modifier = Modifier.size(42.dp)) { Icon(Icons.Filled.PlayArrow, "Přehrát") }
        }
    }
}


// ======================= seriál: série → díly → verze =======================
data class SeriesRequest(val title: String, val items: List<Item>?, val query: String?, val tmdbId: Int? = null)

@Composable
fun SeriesSheet(vm: MainViewModel, req: SeriesRequest, onPickEpisode: (VersionsRequest) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var items by remember(req) { mutableStateOf(if (vm.tmdbKey.isBlank()) req.items else null) }
    var error by remember { mutableStateOf<String?>(null) }
    var show by remember(req) { mutableStateOf<SeriesFinder.Show?>(null) }
    LaunchedEffect(req) {
        val found = SeriesFinder.load(vm, req.tmdbId, req.query ?: req.title)
        if (found != null) {
            show = found
            items = found.items
        } else if (req.items != null) {
            items = req.items
        } else if (req.query != null) {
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
    val current = season?.takeIf { bySeason?.containsKey(it) == true } ?: bySeason?.keys?.firstOrNull()
    val episodesBySeason = remember(bySeason) {
        bySeason?.mapValues { (_, files) ->
            Triple(
                files.filter { it.episode == null },
                files.filter { it.episode != null }.groupBy { it.episode!!.second }.toSortedMap(),
                files.mapNotNull { it.episode?.second }.toSet().size,
            )
        }.orEmpty()
    }

    var epInfo by remember(req) { mutableStateOf<Map<Int, Pair<String, String>>>(emptyMap()) }
    LaunchedEffect(show, current) {
        epInfo = emptyMap()
        val sh = show ?: return@LaunchedEffect
        val sn = current?.takeIf { it > 0 } ?: return@LaunchedEffect
        epInfo = withContext(Dispatchers.IO) {
            try { Tmdb(vm.tmdbKey).episodes(sh.id, sn) } catch (e: TmdbException) { emptyMap() }
        }
    }

    // Doplní díly, které obecné hledání série minulo.
    var filling by remember(req) { mutableStateOf(false) }
    LaunchedEffect(epInfo) {
        val sh = show ?: return@LaunchedEffect
        val sn = current?.takeIf { it > 0 } ?: return@LaunchedEffect
        if (epInfo.isEmpty()) return@LaunchedEffect
        filling = true
        try {
            items = SeriesFinder.fillEpisodes(vm, sh, sn, epInfo.keys.sorted()).items
        } finally {
            filling = false
        }
    }

    // Celá stránka místo spodního okna: nahoře návrat a název, pod tím série, zbytek displeje jsou díly.
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize().tvFocusFrame(), color = cs.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    androidx.compose.material3.IconButton(
                        onClick = onClose,
                        modifier = Modifier.focusRing(RoundedCornerShape(50)),
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zpět") }
                    Text(
                        "📺 " + (if (chooseTitle) titleGroups.first { it.first == activeKey }.second.first().title else show?.title ?: req.title),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                if (!list.isNullOrEmpty()) {
                    val name = if (chooseTitle) titleGroups.first { it.first == activeKey }.second.first().title else show?.title ?: req.title
                    FavTitleButton(
                        FavTitle(
                            series = true, title = name,
                            query = if (chooseTitle) name else req.query ?: req.title,
                            tmdbId = show?.id ?: req.tmdbId,
                            poster = show?.poster.orEmpty().ifEmpty { shownItems?.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty() },
                            adult = shownItems.orEmpty().any { NameParser.looksAdult(it.f.name) },
                        )
                    )
                }
                when {
                    list == null -> Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Hledám všechny série na Webshare…")
                    }
                    error != null -> Text(error ?: "", color = cs.error)
                    list.isEmpty() || bySeason == null -> EmptyState("🤷", "Žádné díly", "Zkus hledat podle původního názvu.")
                    else -> {
                        if (chooseTitle) {
                            Text("Které to je?", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                            androidx.compose.foundation.lazy.LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(vertical = 6.dp),
                            ) {
                                items(titleGroups.take(15), key = { it.first }) { (key, files) ->
                                    androidx.compose.material3.FilterChip(
                                        selected = key == activeKey,
                                        onClick = { pickedKey = key; season = null },
                                        label = { Text("${files.first().title} · ${files.size}", maxLines = 1) },
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.focusRing(RoundedCornerShape(50)),
                                    )
                                }
                            }
                        }
                        Text("Série", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        androidx.compose.foundation.lazy.LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 6.dp),
                        ) {
                            items(bySeason.keys.toList(), key = { it }) { sn ->
                                val n = episodesBySeason[sn]?.third ?: 0
                                androidx.compose.material3.FilterChip(
                                    selected = sn == current,
                                    onClick = { season = sn },
                                    label = {
                                        val eps = episodesBySeason[sn]?.second?.values.orEmpty()
                                        val done = eps.isNotEmpty() && eps.all { Watched.has(ctx, it) }
                                        Text((if (done) "✓ " else "") + if (sn == 0) "Ostatní" else "$sn. série" + if (n > 0) " · $n" else "")
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.focusRing(RoundedCornerShape(50)),
                                )
                            }
                        }
                        val (packs, episodes, _) = episodesBySeason[current] ?: Triple(emptyList(), java.util.TreeMap<Int, List<Item>>(), 0)
                        if (filling) Text("Dohledávám další díly…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        val seasonFiles = episodes.values.flatten() + packs
                        if (Watched.has(ctx, seasonFiles)) {
                            androidx.compose.material3.TextButton(
                                onClick = { Watched.set(ctx, seasonFiles, false) },
                                modifier = Modifier.focusRing(RoundedCornerShape(50)),
                            ) { Text("↺ Vynulovat viděné v této sérii") }
                        }
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 6.dp, bottom = 24.dp),
                        ) {
                            if (packs.isNotEmpty()) {
                                item(key = "pack") {
                                    EpisodeRow("📦", "Celá série v jednom", packs) {
                                        onPickEpisode(VersionsRequest("${req.title} – ${current}. série", packs, null, true))
                                    }
                                }
                            }
                            episodes.forEach { (ep, files) ->
                                item(key = "e$ep") {
                                    EpisodeRow("S%02dE%02d".format(current ?: 0, ep), epInfo[ep]?.first?.ifEmpty { null } ?: "Díl $ep", files, epInfo[ep]?.second.orEmpty()) {
                                        onPickEpisode(
                                            VersionsRequest("${req.title} S%02dE%02d".format(current ?: 0, ep), files, null, true)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(badge: String, title: String, files: List<Item>, still: String = "", onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().focusRing(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Obrázek dílu (z TMDB, jinak náhled z Webshare), aby si šlo vybrat i podle obrázku.
        val picture = still.ifEmpty { files.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty() }
        Box(
            Modifier.width(128.dp).height(72.dp).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest),
        ) {
            if (picture.isNotEmpty()) {
                coil.compose.AsyncImage(
                    model = picture, contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            if (Watched.has(LocalContext.current, files)) WatchedBadge(Modifier.align(Alignment.TopEnd))
            Text(
                badge, color = cs.onTertiary, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .background(cs.tertiary, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                NameParser.QUALITIES.filter { q -> files.any { it.quality == q } }.forEach { Tag(it, qualityColor(it)) }
                NameParser.LANGS.filter { l -> files.any { it.lang == l } }.forEach { Tag(it, langColor(it)) }
            }
        }
        Text("${files.size} ${versionsWord(files.size)}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Text("  ›", fontSize = 24.sp, color = cs.onSurfaceVariant)
    }
}
