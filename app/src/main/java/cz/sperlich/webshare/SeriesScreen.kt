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

/** Díl v seznamu (telefon: řádek) nebo v mřížce (televize, tablet: karta). Klepnutí otevře výběr verzí. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpisodeCard(
    number: Int?, title: String, files: List<Item>, still: String, progress: Float?, tile: Boolean, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val picture = still.ifEmpty { files.firstOrNull { it.f.img.isNotEmpty() }?.f?.img.orEmpty() }
    val seen = Watched.has(LocalContext.current, files)
    val name = if (number != null) "$number. $title" else title
    val badge = if (number == null) "📦" else ""
    val info = "${files.size} ${versionsWord(files.size)}"
    if (tile) {
        Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            EpisodePicture(picture, badge, seen, progress, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(info, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    } else {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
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
    seasons: Map<Int, Triple<List<Item>, java.util.SortedMap<Int, List<Item>>, Int>>, current: Int?, onSeason: (Int) -> Unit,
    vm: MainViewModel? = null, info: TmdbItem? = null, filling: Boolean, epInfo: Map<Int, Pair<String, String>>, watch: Watch?, onClose: () -> Unit,
    onPack: (List<Item>) -> Unit, onEpisode: (Int, List<Item>) -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val conf = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = conf.screenWidthDp >= 840 && conf.screenHeightDp >= 440
    val isTv = androidx.compose.runtime.remember { isTvDevice(ctx) }
    val data = seasons[current]
    val packs = data?.first.orEmpty()
    val episodes: Map<Int, List<Item>> = data?.second.orEmpty()
    val first = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    FocusFirst(first, goOnLabel != null)
    val more: @Composable () -> Unit = {
        Column {
            Overview(info?.overview.orEmpty().ifEmpty { show?.overview.orEmpty() })
            if (vm != null) SearchLinks(vm, name, info?.original.orEmpty(), true)
        }
    }
    val meta = listOfNotNull(
        show?.seasons?.size?.takeIf { it > 0 }?.let { "$it ${seasonsWord(it)}" },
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
        val files = episodes.values.flatten() + packs
        if (Watched.has(ctx, files)) androidx.compose.material3.TextButton(onClick = { Watched.set(ctx, files, false) }) { Text("Vynulovat viděné v této sérii") }
    }
    fun progressOf(ep: Int) = watch?.takeIf { !it.done && it.episode == (current ?: 0) to ep }?.progress
    val state: @Composable () -> Unit = {
        when {
            loading -> Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Hledám všechny série na Webshare…")
            }
            error != null -> Text(error, color = cs.error, modifier = Modifier.padding(24.dp))
            else -> EmptyState("🤷", "Žádné díly", "Zkus hledat podle původního názvu.")
        }
    }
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
            fav?.let { f -> item { FavTitleButton(f, Modifier.fillMaxWidth()) } }
            items(seasons.keys.toList(), key = { "s$it" }) { sn ->
                SeasonButton(if (sn == 0) "Ostatní" else "$sn. série", note(sn), sn == current, Modifier.fillMaxWidth()) { onSeason(sn) }
            }
            item { reset() }
            item { more() }
        }
        Column(Modifier.weight(1f)) {
            choices()
            if (filling) Text("Dohledávám další díly…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            if (data == null) state() else LazyVerticalGrid(
                GridCells.Adaptive(170.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 6.dp, end = 36.dp, top = 6.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (packs.isNotEmpty()) item(key = "pack") { EpisodeCard(null, "Celá série v jednom", packs, "", null, true) { onPack(packs) } }
                items(episodes.entries.toList(), key = { it.key }) { (ep, files) ->
                    EpisodeCard(ep, epInfo[ep]?.first?.ifEmpty { null } ?: "Díl $ep", files, epInfo[ep]?.second.orEmpty(), progressOf(ep), true) { onEpisode(ep, files) }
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
                fav?.let { FavTitleButton(it) }
                more()
                choices()
            }
        }
        if (data == null) item(key = "stav") { state() } else {
            item(key = "serie") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
                    items(seasons.keys.toList(), key = { it }) { sn ->
                        SeasonButton(if (sn == 0) "Ostatní" else "$sn. série", note(sn), sn == current) { onSeason(sn) }
                    }
                }
            }
            item(key = "info") {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    if (filling) Text("Dohledávám další díly…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                    reset()
                }
            }
            if (packs.isNotEmpty()) item(key = "pack") {
                Box(Modifier.padding(horizontal = 20.dp)) { EpisodeCard(null, "Celá série v jednom", packs, "", null, false) { onPack(packs) } }
            }
            items(episodes.entries.toList(), key = { "e" + it.key }) { (ep, files) ->
                Box(Modifier.padding(horizontal = 20.dp)) {
                    EpisodeCard(ep, epInfo[ep]?.first?.ifEmpty { null } ?: "Díl $ep", files, epInfo[ep]?.second.orEmpty(), progressOf(ep), false) { onEpisode(ep, files) }
                }
            }
        }
    }
}
