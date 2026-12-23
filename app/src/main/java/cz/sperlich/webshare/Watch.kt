@file:OptIn(ExperimentalMaterial3Api::class)

package cz.sperlich.webshare

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// ======================= rozkoukané (pokračovat v přehrávání) =======================
data class Watch(
    val ident: String,
    val name: String,
    val title: String,
    val img: String,
    val type: String,
    val size: Long,
    val pos: Long,
    val dur: Long,
    val time: Long,
) {
    fun toWsFile() = WsFile(ident = ident, name = name, type = type, size = size, img = img)
    val progress: Float get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
}

/** Za rozkoukané se počítá od ~30 s a končí těsně před koncem (u krátkých videí jen pár sekund, u filmů max. 2 min). */
fun watchUnfinished(pos: Long, dur: Long): Boolean {
    val start = if (dur > 0) minOf(30_000L, dur / 10) else 30_000L
    if (pos <= start) return false
    if (dur <= 0) return true
    val tail = (dur / 20).coerceIn(10_000L, 120_000L)
    return pos < dur - tail
}

object WatchStore {
    private const val KEY = "rozkoukane"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Watch> {
        val arr = try {
            JSONArray(prefs(ctx).getString(KEY, "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Watch(
                o.optString("ident"), o.optString("name"), o.optString("title"), o.optString("img"),
                o.optString("type"), o.optLong("size"), o.optLong("pos"), o.optLong("dur"), o.optLong("t"),
            )
        }.filter { it.ident.isNotEmpty() }.sortedByDescending { it.time }
    }

    private fun save(ctx: Context, list: List<Watch>) {
        val arr = JSONArray()
        list.take(40).forEach { w ->
            arr.put(
                JSONObject().put("ident", w.ident).put("name", w.name).put("title", w.title).put("img", w.img)
                    .put("type", w.type).put("size", w.size).put("pos", w.pos).put("dur", w.dur).put("t", w.time)
            )
        }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
    }

    fun upsert(ctx: Context, w: Watch) = save(ctx, listOf(w) + list(ctx).filter { it.ident != w.ident })
    fun remove(ctx: Context, ident: String) = save(ctx, list(ctx).filter { it.ident != ident })
    fun clear(ctx: Context) = prefs(ctx).edit().remove(KEY).apply()
}

/** Intent pro přehrávač se vším, co je potřeba pro „Pokračovat v přehrávání“. */
fun playerIntent(ctx: Context, item: Item, link: String, title: String, adult: Boolean = false): Intent =
    Intent(ctx, PlayerActivity::class.java)
        .putExtra(PlayerActivity.EXTRA_URL, link)
        .putExtra(PlayerActivity.EXTRA_TITLE, title)
        .putExtra(PlayerActivity.EXTRA_QUERY, title)
        .putExtra(PlayerActivity.EXTRA_IDENT, item.f.ident)
        .putExtra(PlayerActivity.EXTRA_AUDIO, item.isAudio)
        .putExtra(PlayerActivity.EXTRA_NAME, item.f.name)
        .putExtra(PlayerActivity.EXTRA_IMG, item.f.img)
        .putExtra(PlayerActivity.EXTRA_TYPE, item.f.type)
        .putExtra(PlayerActivity.EXTRA_SIZE, item.f.size)
        .putExtra(PlayerActivity.EXTRA_ADULT, adult || NameParser.looksAdult(item.f.name))

@Composable
fun ContinueCard(vm: MainViewModel, w: Watch, onOpen: (Item) -> Unit, onRemove: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var castMedia by remember { mutableStateOf<CastMedia?>(null) }
    val item = remember(w.ident) { Item.of(w.toWsFile()) }

    fun play(tv: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val link = withContext(Dispatchers.IO) { vm.api.fileLink(w.ident, "video_stream") }
                if (tv) {
                    val media = CastMedia(
                        link, w.title, w.img, Cast.mimeFor(w.type, item.isAudio), w.pos, item.isAudio, w.ident,
                        name = w.name, type = w.type, size = w.size,
                    )
                    if (!Cast.playOnConnected(media)) {
                        val host = TvDiscovery.savedHost(ctx)
                        val name = if (host.isNotEmpty()) withContext(Dispatchers.IO) { TvDiscovery.probe(host) } else null
                        if (name != null) Cast.playOnTvApp(TvTarget(TvDiscovery.savedName(ctx).ifEmpty { name }, host, TvReceiverService.PORT), media)
                        else castMedia = media
                    }
                } else {
                    ctx.startActivity(playerIntent(ctx, item, link, w.title))
                }
            } catch (e: WebshareException) {
                Toast.makeText(ctx, e.message, Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    Card(
        onClick = { onOpen(item) },
        modifier = Modifier.fillMaxWidth().focusRing(MaterialTheme.shapes.medium),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(item, Modifier.width(112.dp).height(63.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(w.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { w.progress }, modifier = Modifier.fillMaxWidth().height(5.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    if (w.dur > 0) "Zbývá ${hms((w.dur - w.pos).coerceAtLeast(0) / 1000)} · viděno ${hms(w.pos / 1000)}"
                    else "Viděno ${hms(w.pos / 1000)}",
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(6.dp))
            when {
                onRemove != null -> IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Odebrat", tint = cs.error) }
                busy -> CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp), strokeWidth = 2.dp)
                else -> {
                    if (!isTvDevice(ctx)) {
                        FilledTonalIconButton(onClick = { play(true) }, modifier = Modifier.size(40.dp)) { Text("📺", fontSize = 16.sp) }
                        Spacer(Modifier.width(4.dp))
                    }
                    FilledIconButton(onClick = { play(false) }, modifier = Modifier.size(44.dp)) { Icon(Icons.Filled.PlayArrow, "Pokračovat") }
                }
            }
        }
    }
    castMedia?.let { m -> CastPicker(m) { castMedia = null } }
}

@Composable
fun ContinueSheet(vm: MainViewModel, onOpen: (Item) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var edit by remember { mutableStateOf(false) }
    ModalBottomSheet(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("▶️ Pokračovat v přehrávání", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { edit = !edit }) { Text(if (edit) "Hotovo" else "Upravit") }
            }
            val maxH = (LocalConfiguration.current.screenHeightDp * 0.8f).dp
            LazyColumn(Modifier.heightIn(max = maxH), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.watching, key = { it.ident }) { w ->
                    ContinueCard(
                        vm, w,
                        onOpen = { onClose(); onOpen(it) },
                        onRemove = if (edit) ({ WatchStore.remove(ctx, w.ident); vm.reloadWatching() }) else null,
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

// ======================= historie hledání =======================
@Composable
fun HistorySheet(vm: MainViewModel, onClose: () -> Unit) {
    var edit by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🕘 Historie hledání", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (vm.history.isNotEmpty()) TextButton(onClick = { edit = !edit }) { Text(if (edit) "Hotovo" else "Upravit") }
            }
            if (vm.history.isEmpty()) {
                EmptyState("🕘", "Zatím nic", "Tady se objeví tvoje hledání.")
            } else {
                val maxH = (LocalConfiguration.current.screenHeightDp * 0.75f).dp
                LazyColumn(Modifier.heightIn(max = maxH)) {
                    items(vm.history, key = { it }) { h ->
                        ListItem(
                            headlineContent = { Text(h) },
                            leadingContent = { Icon(Icons.Filled.Search, null) },
                            trailingContent = {
                                if (edit) IconButton(onClick = { vm.removeHistory(h) }) { Icon(Icons.Filled.Close, "Odebrat", tint = cs.error) }
                            },
                            colors = ListItemDefaults.colors(containerColor = cs.surfaceContainerLow),
                            modifier = Modifier.focusRing(RoundedCornerShape(12.dp)).clickable(enabled = !edit) {
                                onClose()
                                vm.search(h)
                            },
                        )
                    }
                    if (edit) item {
                        TextButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Smazat celou historii", color = cs.error)
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            modifier = Modifier.tvFocusFrame(),
            onDismissRequest = { confirm = false },
            title = { Text("Smazat celou historii?") },
            text = { Text("Všechna uložená hledání se odstraní.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    confirm = false
                    edit = false
                }) { Text("Smazat", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Zrušit") } },
        )
    }
}

// ======================= hlavní stránka (před hledáním) =======================
@Composable
fun MenuTile(emoji: String, title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        modifier = modifier.height(84.dp).focusRing(RoundedCornerShape(18.dp)),
    ) {
        Column(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(emoji, fontSize = 24.sp)
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
fun HomeScreen(vm: MainViewModel, onOpen: (Item) -> Unit) {
    var showHistory by remember { mutableStateOf(false) }
    var showContinue by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MenuTile("🕘", "Historie", "${vm.history.size} hledání", Modifier.weight(1f)) { showHistory = true }
            MenuTile("🏆", "Žebříčky", "filmy a seriály", Modifier.weight(1f)) { vm.tab = 1 }
            MenuTile("❤️", "Oblíbené", "${vm.favorites.count { !vm.isAdultFavorite(it) }} položek", Modifier.weight(1f)) { vm.tab = 2 }
        }
        if (vm.watching.isNotEmpty()) {
            val series = vm.watching.filter { NameParser.episode(it.name) != null || NameParser.seasonPack(it.name) }
            val movies = vm.watching.filter { it !in series }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Pokračovat ve sledování", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showContinue = true }) {
                    Text(if (vm.watching.size > 6) "Vše (${vm.watching.size})" else "Upravit")
                }
            }
            if (movies.isNotEmpty()) {
                SectionTitle("🎬 Filmy")
                movies.take(3).forEach { w -> ContinueCard(vm, w, onOpen) }
            }
            if (series.isNotEmpty()) {
                SectionTitle("📺 Seriály")
                series.take(3).forEach { w -> ContinueCard(vm, w, onOpen) }
            }
        } else {
            Spacer(Modifier.height(8.dp))
            EmptyState(
                "🔎", "Co si pustíme?",
                "Napiš název nebo klepni na 🎤. Rozkoukané filmy se tu pak objeví v sekci Pokračovat v přehrávání.",
            )
        }
    }
    if (showHistory) HistorySheet(vm) { showHistory = false }
    if (showContinue) ContinueSheet(vm, onOpen) { showContinue = false }
}
