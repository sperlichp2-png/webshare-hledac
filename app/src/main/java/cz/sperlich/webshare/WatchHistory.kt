package cz.sperlich.webshare

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Historie sledování: každý film a díl jednou, s časem posledního sledování. Bez 18+ a bez hudby. */
object WatchHistory {
    private const val KEY = "seznam"
    private const val MAX = 300
    private val version = mutableIntStateOf(0)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("historie_sledovani", Context.MODE_PRIVATE)

    /** Pro obrazovky – po změně se samy překreslí. */
    fun list(ctx: Context): List<Watch> {
        version.intValue
        return read(ctx)
    }

    @Synchronized
    fun read(ctx: Context): List<Watch> {
        val arr = try { JSONArray(prefs(ctx).getString(KEY, "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
        return List(arr.length()) { WatchStore.of(arr.getJSONObject(it)) }.filter { it.ident.isNotEmpty() }
    }

    @Synchronized
    fun save(ctx: Context, list: List<Watch>) {
        val arr = JSONArray()
        list.sortedByDescending { it.time }.distinctBy { it.ident }.take(MAX).forEach { arr.put(WatchStore.json(it)) }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    @Synchronized
    fun add(ctx: Context, w: Watch) {
        if (w.ident.isEmpty() || Private.noTrace(w.name)) return
        save(ctx, listOf(w) + read(ctx).filter { it.ident != w.ident })
    }

    fun remove(ctx: Context, ident: String) = save(ctx, read(ctx).filter { it.ident != ident })
    fun clear(ctx: Context) = save(ctx, emptyList())
}

private val DAYS = listOf("Pondělí", "Úterý", "Středa", "Čtvrtek", "Pátek", "Sobota", "Neděle")

fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Dnes"
    today.minusDays(1) -> "Včera"
    else -> "${DAYS[day.dayOfWeek.value - 1]} ${day.dayOfMonth}. ${day.monthValue}." + if (day.year != today.year) " ${day.year}" else ""
}

@Composable
fun WatchHistoryScreen(vm: MainViewModel, onSeries: (SeriesRequest) -> Unit, onVersions: (VersionsRequest) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = WatchHistory.list(ctx)
    var busy by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var castMedia by remember { mutableStateOf<CastMedia?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now()
    val days = remember(list, today) { list.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() } }
    LaunchedEffect(list.size, vm.tmdbKey) { list.distinctBy { it.key }.take(40).forEach { vm.loadArt(it) } }

    fun play(w: Watch, fromStart: Boolean) {
        if (busy != null) return
        busy = w.ident
        if (fromStart) ctx.getSharedPreferences("pozice", Context.MODE_PRIVATE).edit().remove(w.ident).commit()
        scope.launch {
            // Tady se pouští přesně to, na co se klepne – ne další díl.
            castMedia = playWatch(ctx, vm, w.copy(done = false, pos = if (fromStart || w.done) 0L else w.pos), Cast.connected)
            busy = null
        }
    }

    if (list.isEmpty()) {
        EmptyState("🕘", "Zatím nic", "Tady se samo objeví všechno, co si pustíš, seřazené podle dnů.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        days.entries.forEachIndexed { i, (day, items) ->
            item(key = "d$day") {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(dayLabel(day, today), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (i == 0) TextButton(onClick = { confirm = true }) { Text("Smazat historii") }
                }
            }
            items(items, key = { it.ident }) { w ->
                HistoryRow(
                    vm, w, busy == w.ident, onPlay = { play(w, false) }, onStart = { play(w, true) },
                    onMore = {
                        val art = vm.art[w.key]
                        val name = art?.title.orEmpty().ifEmpty { w.showTitle }
                        if (w.episode != null) onSeries(SeriesRequest(name, null, name, art?.tmdbId))
                        else onVersions(VersionsRequest(name, null, w.showTitle, series = false))
                    },
                    onRemove = { WatchHistory.remove(ctx, w.ident) },
                )
            }
        }
    }
    if (confirm) AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = { confirm = false },
        title = { Text("Smazat celou historii sledování?") },
        text = { Text("Rozkoukané a označení „Viděno“ zůstanou.") },
        confirmButton = { TextButton(onClick = { WatchHistory.clear(ctx); confirm = false }) { Text("Smazat", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Zrušit") } },
    )
    castMedia?.let { m -> CastPicker(m) { castMedia = null } }
}

@Composable
private fun HistoryRow(
    vm: MainViewModel, w: Watch, busy: Boolean, onPlay: () -> Unit, onStart: () -> Unit, onMore: () -> Unit, onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val art = vm.art[w.key]
    val image = art?.backdrop.orEmpty().ifEmpty { w.img }
    var menu by remember { mutableStateOf(false) }
    val time = remember(w.time) { Instant.ofEpochMilli(w.time).atZone(ZoneId.systemDefault()).let { "%d:%02d".format(it.hour, it.minute) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClick = onPlay).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(120.dp).height(68.dp).clip(RoundedCornerShape(8.dp)).background(cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, null, tint = cs.outline)
                if (image.isNotEmpty()) AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                if (busy) CircularProgressIndicator()
                if (!w.done) Progress(w.progress, Modifier.align(Alignment.BottomCenter))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    art?.title.orEmpty().ifEmpty { w.showTitle }, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                w.episode?.let { Text("${it.first}. série, ${it.second}. díl", style = MaterialTheme.typography.bodyMedium, maxLines = 1) }
                Text(
                    "$time · " + if (w.done) "dokoukáno" else minutesLeft(w).ifEmpty { "rozkoukáno" },
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1,
                )
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Možnosti") }
            DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Pustit od začátku") }, onClick = { menu = false; onStart() })
                DropdownMenuItem(text = { Text(if (w.episode != null) "Všechny díly" else "Vybrat jinou verzi") }, onClick = { menu = false; onMore() })
                DropdownMenuItem(text = { Text("Odebrat z historie", color = cs.error) }, onClick = { menu = false; onRemove() })
            }
        }
    }
}
