package cz.sperlich.webshare

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun SeasonButton(label: String, note: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, shape = RoundedCornerShape(10.dp),
        color = if (selected) cs.onBackground else cs.surfaceContainerHigh,
        contentColor = if (selected) cs.background else cs.onSurface,
        modifier = modifier.height(46.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
            if (note.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(note, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EpisodePicture(picture: String, badge: String, seen: Boolean, progress: Float?, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.PlayArrow, null, tint = cs.outline)
        if (picture.isNotEmpty()) AsyncImage(model = picture, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        if (badge.isNotEmpty()) Text(badge, fontSize = 28.sp)
        if (seen) WatchedBadge(Modifier.align(Alignment.TopEnd))
        if (progress != null) Progress(progress, Modifier.align(Alignment.BottomCenter))
    }
}

private val PLAIN_NAME = Regex("(?i)^(\\d+\\.\\s*(epizoda|díl|část)|(epizoda|díl|část|episode)\\s*\\d+)$")

/** „1. Odjezd“; když díl nemá vlastní název, jen „1. díl“ (dřív „1. 1. epizoda“). */
fun episodeName(number: Int, title: String?): String =
    if (number == 0) (if (title.isNullOrBlank()) "Speciál" else "Speciál: $title")
    else if (title.isNullOrBlank() || PLAIN_NAME.matches(title.trim())) "$number. díl" else "$number. $title"

/** Výběr série. Do osmi sérií tlačítka s názvem, u dlouhých seriálů mřížka čísel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeasonNumbers(list: List<Int>, current: Int?, state: (Int) -> Int, onSeason: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (current != null && current > 0) "Série $current" else "Série", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            list.forEach { sn ->
                val on = sn == current
                val st = state(sn) // 0 nic nenalezeno, 1 zatím nevíme, 2 je k dispozici, 3 celá viděná
                Surface(
                    onClick = { onSeason(sn) }, shape = RoundedCornerShape(9.dp),
                    color = if (on) cs.onBackground else if (st == 3) cs.tertiaryContainer else cs.surfaceContainerHigh,
                    contentColor = if (on) cs.background else if (st == 0) cs.outline else cs.onSurface,
                    modifier = Modifier.height(44.dp).width(if (sn == 0) 95.dp else 44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(if (sn == 0) "Ostatní" else "$sn", style = MaterialTheme.typography.titleSmall, fontWeight = if (on || st >= 2) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

/** Díl v seznamu (telefon: řádek) nebo v mřížce (televize, tablet: karta). Klepnutí otevře výběr verzí. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpisodeCard(
    number: Int?, title: String, files: List<Item>, still: String, progress: Float?, tile: Boolean, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val picture = still.ifEmpty { files.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty() }
    val seen = Watched.has(LocalContext.current, files)
    val name = if (number != null) episodeName(number, title) else title
    val badge = if (number == null) "📦" else ""
    val there = files.isNotEmpty()
    val info = if (there) "${files.size} ${versionsWord(files.size)}" else "Na Webshare není"
    val dim = if (there) 1f else 0.45f
    if (tile) {
        Column(Modifier.alpha(dim).clip(RoundedCornerShape(10.dp)).clickable(enabled = there, onClick = onClick).padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            EpisodePicture(picture, badge, seen, progress, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val langs = NameParser.LANGS.filter { l -> files.any { it.lang == l } }.joinToString(", ")
            Text(if (langs.isEmpty()) info else "$info · $langs", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Row(
            Modifier.fillMaxWidth().alpha(dim).clip(RoundedCornerShape(10.dp)).clickable(enabled = there, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EpisodePicture(picture, badge, seen, progress, Modifier.width(136.dp).height(77.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NameParser.LANGS.filter { l -> files.any { it.lang == l } }.forEach { Tag(it, langColor(it)) }
                }
                Text(info, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SeriesPage(
    name: String, show: SeriesFinder.Show?, loading: Boolean, error: String?,
    titleChoices: List<Triple<String, String, Boolean>>, onTitleChoice: (String) -> Unit,
    fav: FavTitle?, goOnLabel: String?, starting: Boolean, onGoOn: () -> Unit,
    seasonList: List<Int>, seasons: Map<Int, Triple<List<Item>, java.util.SortedMap<Int, List<Item>>, Int>>, current: Int?, onSeason: (Int) -> Unit,
    vm: MainViewModel? = null, info: TmdbItem? = null, onRetry: (() -> Unit)? = null, epInfo: Map<Int, Pair<String, String>>, scanning: Boolean = false, watch: Watch?, onClose: () -> Unit,
    onPack: (List<Item>) -> Unit, onEpisode: (Int, List<Item>) -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val conf = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = conf.screenWidthDp >= 840 && conf.screenHeightDp >= 440
    val isTv = androidx.compose.runtime.remember { isTvDevice(ctx) }
    val data = seasons[current]
    val packs = data?.first.orEmpty()
    val found: Map<Int, List<Item>> = data?.second.orEmpty()
    // Co na Webshare není, se nenabízí; jen se řekne, kolik dílů ze série tu je.
    val episodes: Map<Int, List<Item>> = found
    val gone = if (loading || found.isEmpty()) 0 else epInfo.keys.count { it !in found }
    fun state(sn: Int): Int {
        val eps = seasons[sn]?.second?.values.orEmpty()
        return when {
            eps.isNotEmpty() && show != null && sn in show.loaded && eps.all { Watched.has(ctx, it) } -> 3
            eps.isNotEmpty() || seasons[sn]?.first?.isNotEmpty() == true -> 2
            show != null && sn in show.loaded -> 0
            else -> 1
        }
    }
    val first = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    FocusFirst(first, goOnLabel != null)
    val more: @Composable () -> Unit = {
        Column {
            Overview(info?.overview.orEmpty().ifEmpty { show?.overview.orEmpty() })
            if (vm != null && !Profile.kids(ctx)) SearchLinks(vm, name, info?.original.orEmpty(), true)
        }
    }
    val meta = listOfNotNull(
        show?.seasons?.size?.takeIf { it > 0 }?.let { all ->
            val here = seasonList.count { it > 0 && it in seasons }
            if (show.complete && here in 1 until all) "na Webshare $here z $all sérií" else "$all ${seasonsWord(all)}"
        },
        show?.rating?.takeIf { it > 0 }?.let { "hodnocení %.1f".format(it) },
    ).joinToString(" · ")

    val back: @Composable (Modifier) -> Unit = { m ->
        Surface(onClick = onClose, shape = RoundedCornerShape(50), color = cs.background.copy(alpha = 0.7f), modifier = m) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zpět", Modifier.padding(11.dp))
        }
    }
    val goOn: @Composable () -> Unit = {
        if (goOnLabel != null) AmberButton(goOnLabel, starting, Modifier.fillMaxWidth().focusRequester(first), onClick = onGoOn)
    }
    fun note(sn: Int): String {
        val eps = seasons[sn]?.second?.values.orEmpty()
        if (eps.isEmpty()) return ""
        val seen = eps.count { Watched.has(ctx, it) }
        return if (seen == eps.size) "viděno" else "$seen z ${eps.size}"
    }
    val reset: @Composable () -> Unit = {
        val files = found.values.flatten() + packs
        if (Watched.has(ctx, files)) androidx.compose.material3.TextButton(onClick = { Watched.set(ctx, files, false) }) { Text("Vynulovat viděné v této sérii") }
    }
    fun progressOf(ep: Int) = watch?.takeIf { !it.done && it.episode == (current ?: 0) to ep }?.progress
    val state: @Composable () -> Unit = {
        when {
            loading -> Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(if ((current ?: 0) > 0) "Hledám $current. sérii na Webshare…" else "Hledám na Webshare…")
            }
            error != null -> Text(error, color = cs.error, modifier = Modifier.padding(24.dp))
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                EmptyState("🤷", "Díly tohoto seriálu na Webshare teď nejsou", if (Profile.kids(ctx)) "Vyber si něco jiného." else "Můžu to pohlídat a dát vědět, až se objeví.")
                if (!Profile.kids(ctx)) fav?.takeIf { !it.adult }?.let { WatchForButton(it) }
            }
        }
    }
    val status: @Composable () -> Unit = {
        if (loading && (found.isNotEmpty() || packs.isNotEmpty())) {
            Text("Dohledávám další díly…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        } else if (gone > 0 || scanning) {
            Text(
                listOfNotNull(if (gone > 0) "Na Webshare je ${epInfo.size - gone} z ${epInfo.size} dílů této série" else null, if (scanning) "ověřuji další série…" else null).joinToString(" · ").replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (onRetry != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text("Webshare neodpověděl na všechno, něco může chybět.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
            androidx.compose.material3.TextButton(onClick = onRetry) { Text("Zkusit znovu") }
        }
    }
    val nothing = found.isEmpty() && packs.isEmpty()
    val choices: @Composable () -> Unit = {
        if (titleChoices.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(titleChoices, key = { it.first }) { (k, label, on) -> SeasonButton(label, "", on) { onTitleChoice(k) } }
        }
    }

    if (wide) Row(Modifier.fillMaxSize().systemBarsPadding().padding(start = 36.dp, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        LazyColumn(Modifier.width(270.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp, top = 4.dp, start = 6.dp, end = 6.dp)) {
            item { if (!isTv) back(Modifier) }
            item {
                Text(name, fontFamily = Wide, fontSize = 30.sp, lineHeight = 34.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            item { goOn() }
            fav?.let { f -> item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { FavTitleButton(f, Modifier.fillMaxWidth()); AddToKidsButton(f, Modifier.fillMaxWidth()) } } }
            if (seasonList.size > 8) item(key = "serie") { SeasonNumbers(seasonList, current, ::state, onSeason) }
            else items(seasonList, key = { "s$it" }) { sn ->
                SeasonButton(if (sn == 0) "Ostatní" else "$sn. série", note(sn), sn == current, Modifier.fillMaxWidth()) { onSeason(sn) }
            }
            item { reset() }
            item { more() }
        }
        Column(Modifier.weight(1f)) {
            choices()
            status()
            if (nothing) state() else LazyVerticalGrid(
                GridCells.Adaptive(170.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 6.dp, end = 36.dp, top = 6.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (packs.isNotEmpty()) item(key = "pack") { EpisodeCard(null, "Celá série v jednom", packs, "", null, true) { onPack(packs) } }
                items(episodes.entries.toList(), key = { it.key }) { (ep, files) ->
                    EpisodeCard(ep, epInfo[ep]?.first.orEmpty(), files, epInfo[ep]?.second.orEmpty(), progressOf(ep), true) { onEpisode(ep, files) }
                }
            }
        }
    } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "obrazek") {
            Box(Modifier.fillMaxWidth().height(210.dp)) {
                Backdrop(show?.backdrop.orEmpty(), false, Modifier.matchParentSize())
                back(Modifier.statusBarsPadding().padding(12.dp))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp)) {
                    Text(name, fontFamily = Wide, fontSize = 28.sp, lineHeight = 32.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        item(key = "tlacitka") {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                goOn()
                fav?.let { FavTitleButton(it); AddToKidsButton(it) }
                more()
                choices()
            }
        }
        run {
            item(key = "serie") {
                val row = androidx.compose.foundation.lazy.rememberLazyListState(maxOf(0, seasonList.indexOf(current)))
                androidx.compose.runtime.LaunchedEffect(current, seasonList.size) { seasonList.indexOf(current).takeIf { it >= 0 }?.let { row.animateScrollToItem(it) } }
                LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
                    items(seasonList, key = { it }) { sn ->
                        SeasonButton(if (sn == 0) "Ostatní" else "$sn. série", note(sn), sn == current) { onSeason(sn) }
                    }
                }
            }
            item(key = "info") {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    status()
                    reset()
                }
            }
            if (nothing) item(key = "stav") { state() }
            if (packs.isNotEmpty()) item(key = "pack") {
                Box(Modifier.padding(horizontal = 20.dp)) { EpisodeCard(null, "Celá série v jednom", packs, "", null, false) { onPack(packs) } }
            }
            items(episodes.entries.toList(), key = { "e" + it.key }) { (ep, files) ->
                Box(Modifier.padding(horizontal = 20.dp)) {
                    EpisodeCard(ep, epInfo[ep]?.first.orEmpty(), files, epInfo[ep]?.second.orEmpty(), progressOf(ep), false) { onEpisode(ep, files) }
                }
            }
        }
    }
}
