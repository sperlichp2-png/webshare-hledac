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
    /** Díl je dokoukaný – karta seriálu nabídne další díl. */
    val done: Boolean = false,
) {
    private val cleanName get() = name.replace(PREFIX, "")
    val episode: Pair<Int, Int>? get() = NameParser.episode(name)
    val showTitle: String get() = NameParser.cleanTitle(cleanName).ifEmpty { title }
    /** Jeden záznam na seriál, u filmu na soubor. */
    val key: String get() = if (episode != null) "s:" + normTitle(showTitle) else "f:$ident"

    fun toWsFile() = WsFile(ident = ident, name = name, type = type, size = size, img = img)
    val progress: Float get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f

    companion object {
        private val PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")
    }
}

/** Za rozkoukané se počítá od ~30 s a končí těsně před koncem (u krátkých videí jen pár sekund, u filmů max. 2 min). */
fun watchUnfinished(pos: Long, dur: Long): Boolean {
    val start = if (dur > 0) minOf(30_000L, dur / 10) else 30_000L
    if (pos <= start) return false
    if (dur <= 0) return true
    val tail = (dur / 20).coerceIn(10_000L, 120_000L)
    return pos < dur - tail
}

/**
 * Obsah pro dospělé se nikam nezapisuje: ani do rozkoukaných, viděných, pozic, historie, ani do televize.
 * Protože název souboru nemusí nic prozradit, neukládá se nic, co se pustí při odemčeném 18+.
 */
object Private {
    fun looksPrivate(w: Watch) = NameParser.looksAdult(w.name) || NameParser.looksAdult(w.title)
    fun noTrace(name: String, adult: Boolean = false) = adult || Storage.adultUnlocked || NameParser.looksAdult(name)

    /** Odstraní, co se dřív zapsalo a podle názvu je pro dospělé. */
    fun clean(ctx: Context) {
        val past = WatchHistory.read(ctx)
        past.filterNot { NameParser.looksAdult(it.name) }.let { if (it.size != past.size) WatchHistory.save(ctx, it) }
        val list = WatchStore.list(ctx)
        val bad = list.filter { NameParser.looksAdult(it.name) || NameParser.looksAdult(it.title) }
        if (bad.isEmpty()) return
        WatchStore.save(ctx, list - bad.toSet())
        val pos = Profile.positions(ctx).edit()
        bad.forEach { pos.remove(it.ident) }
        pos.apply()
    }
}

object WatchStore {
    private const val KEY = "rozkoukane"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Watch> {
        val arr = try {
            JSONArray(prefs(ctx).getString(Profile.key(ctx, KEY), "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }
        return List(arr.length()) { i ->
            of(arr.getJSONObject(i))
        }.filter { it.ident.isNotEmpty() }.sortedByDescending { it.time }.distinctBy { it.key }
    }

    fun of(o: JSONObject) = Watch(
        o.optString("ident"), o.optString("name"), o.optString("title"), o.optString("img"), o.optString("type"),
        o.optLong("size"), o.optLong("pos"), o.optLong("dur"), o.optLong("t"), o.optBoolean("done"),
    )

    fun json(w: Watch): JSONObject = JSONObject().put("ident", w.ident).put("name", w.name).put("title", w.title).put("img", w.img)
        .put("type", w.type).put("size", w.size).put("pos", w.pos).put("dur", w.dur).put("t", w.time).put("done", w.done)

    fun save(ctx: Context, list: List<Watch>) {
        val arr = JSONArray()
        list.take(40).forEach { w ->
            arr.put(json(w))
        }
        prefs(ctx).edit().putString(Profile.key(ctx, KEY), arr.toString()).apply()
        // Plocha televize ukazuje jen zapnutý profil.
        WatchNext.update(ctx)
    }

    fun upsert(ctx: Context, w: Watch) {
        if (NameParser.looksAdult(w.name)) return
        WatchHistory.add(ctx, w)
        save(ctx, listOf(w) + list(ctx).filter { it.key != w.key })
    }
    fun remove(ctx: Context, ident: String) = save(ctx, list(ctx).filter { it.ident != ident })
    fun removeKey(ctx: Context, key: String) = save(ctx, list(ctx).filter { it.key != key })

    /** Dokoukáno: film zmizí, u seriálu zůstane karta s nabídkou dalšího dílu. */
    fun finish(ctx: Context, w: Watch) {
        val end = w.copy(pos = 0L, done = true, time = System.currentTimeMillis())
        if (w.episode != null) upsert(ctx, end) else {
            WatchHistory.add(ctx, end)
            remove(ctx, w.ident)
        }
    }

    /** Přesune rozkoukané i s pozicí do dětského profilu. */
    fun giveToKids(ctx: Context, w: Watch) {
        val kids = Profile.fix(ctx, Profile.DETI)
        upsert(kids, w)
        if (w.pos > 0) Profile.positions(kids).edit().putLong(w.ident, w.pos).apply()
        removeKey(ctx, w.key)
    }

    fun clear(ctx: Context) = save(ctx, emptyList())
}

/** Klíč karty v Rozkoukaných, pod kterým se soubor uloží. */
fun watchKey(i: Item) = Watch(i.f.ident, i.f.name, i.title, "", i.f.type, i.f.size, 0L, 0L, 0L).key

/** true = díl nebo film je dokoukaný (ne jen sotva puštěný). */
fun watchFinished(pos: Long, dur: Long) = dur > 0 && pos > dur / 2 && !watchUnfinished(pos, dur)

/**
 * Pustí rozkoukaný titul (nebo další díl, když je poslední dokoukaný).
 * Vrací médium, když se má teprve vybrat televize.
 */
suspend fun playWatch(ctx: Context, vm: MainViewModel, w0: Watch, tv: Boolean): CastMedia? {
    var w = w0
    try {
        if (w.done) {
            val next = withContext(Dispatchers.IO) { if (Disks.isDisk(w0.ident)) Disks.next(ctx.applicationContext, w0.ident) else NextEpisode.find(vm.api, w0.name, vm.showAdult, if (Profile.kids(ctx)) vm.tmdbKey else null) }
            if (next == null) {
                Toast.makeText(ctx, if (Disks.isDisk(w0.ident)) "Další díl ve složce není, nebo disk neodpovídá." else "Další díl jsem na Webshare nenašel.", Toast.LENGTH_LONG).show()
                return null
            }
            val ep = next.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""
            val pos = Profile.positions(ctx).getLong(next.f.ident, 0L)
            w = Watch(next.f.ident, next.f.name, next.title + ep, next.f.img, next.f.type, next.f.size, pos, 0L, 0L)
            if (w.key != w0.key) WatchStore.removeKey(ctx, w0.key)
        }
        val wanted = Item.of(w.toWsFile())
        val (item, link) = withContext(Dispatchers.IO) { Rescue.link(vm.api, wanted, vm.showAdult) }
        if (item.f.ident != w.ident) {
            // Soubor z Webshare zmizel: jiná verze téhož od stejného místa.
            Toast.makeText(ctx, "Původní soubor už na Webshare není, pouštím jinou verzi.", Toast.LENGTH_LONG).show()
            WatchStore.remove(ctx, w.ident)
            Profile.positions(ctx).edit().putLong(item.f.ident, w.pos).commit()
            w = w.copy(ident = item.f.ident, name = item.f.name, img = item.f.img.ifEmpty { w.img }, type = item.f.type, size = item.f.size)
        }
        if (!tv) {
            ctx.startActivity(playerIntent(ctx, item, link, w.title))
            return null
        }
        val media = CastMedia(
            link, w.title, w.img, Cast.mimeFor(w.type, item.isAudio), w.pos, item.isAudio, w.ident,
            name = w.name, type = w.type, size = w.size,
        )
        if (Cast.playOnConnected(media)) return null
        val host = TvDiscovery.savedHost(ctx)
        val name = if (host.isNotEmpty()) withContext(Dispatchers.IO) { TvDiscovery.probe(host) } else null
        if (name != null) {
            Cast.playOnTvApp(TvTarget(TvDiscovery.savedName(ctx).ifEmpty { name }, host, TvReceiverService.PORT), media)
            return null
        }
        return media
    } catch (e: WebshareException) {
        Toast.makeText(ctx, e.message, Toast.LENGTH_LONG).show()
        return null
    }
}

/** Intent pro přehrávač se vším, co je potřeba pro „Pokračovat v přehrávání“. */
fun playerIntent(ctx: Context, item: Item, link: String, title: String, adult: Boolean = false): Intent =
    Intent(ctx, PlayerActivity::class.java)
        .putExtra(PlayerActivity.EXTRA_URL, link)
        .putExtra(PlayerActivity.EXTRA_TITLE, title)
        .putExtra(PlayerActivity.EXTRA_QUERY, title)
        .putExtra(PlayerActivity.EXTRA_IDENT, item.f.ident)
        .putExtra(PlayerActivity.EXTRA_AUDIO, item.isAudio)
        .putExtra(PlayerActivity.EXTRA_PROFILE, Profile.current(ctx).id)
        .putExtra(PlayerActivity.EXTRA_NAME, item.f.name)
        .putExtra(PlayerActivity.EXTRA_IMG, item.f.img)
        .putExtra(PlayerActivity.EXTRA_TYPE, item.f.type)
        .putExtra(PlayerActivity.EXTRA_SIZE, item.f.size)
        .putExtra(PlayerActivity.EXTRA_ADULT, Private.noTrace(item.f.name, adult || item.f.adult))

@Composable
fun ContinueCard(vm: MainViewModel, w: Watch, onOpen: (Item) -> Unit, onRemove: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val item = remember(w.ident) { Item.of(w.toWsFile()) }

    fun play(tv: Boolean) = vm.askResume(w, tv)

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
                    if (w.done) "Viděno, pokračuj dalším dílem"
                    else if (w.dur > 0) "Zbývá ${hms((w.dur - w.pos).coerceAtLeast(0) / 1000)} · viděno ${hms(w.pos / 1000)}"
                    else "Viděno ${hms(w.pos / 1000)}",
                    style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(6.dp))
            when {
                onRemove != null -> {
                    if (Profile.kidsUsed(ctx) && !Profile.kids(ctx)) TextButton(onClick = { WatchStore.giveToKids(ctx, w); vm.reloadWatching() }) { Text("Dětem") }
                    IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "Odebrat", tint = cs.error) }
                }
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
                items(vm.watching, key = { it.key }) { w ->
                    ContinueCard(
                        vm, w,
                        onOpen = { onClose(); onOpen(it) },
                        onRemove = if (edit) ({ WatchStore.removeKey(ctx, w.key); vm.reloadWatching() }) else null,
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}
