package cz.sperlich.webshare

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Co se stane po skončení dílu. */
enum class NextMode(val short: String, val title: String, val detail: String, val note: String) {
    AUTO("sám", "Pustit další díl sám", "Za 10 sekund se spustí následující", "Další díl se pustí sám"),
    ASK("zeptat se", "Zeptat se", "Nabídne další díl a počká na potvrzení", "Na další díl se zeptá"),
    OFF("ne", "Nepouštět", "Po skončení dílu se přehrávání zastaví", "Další díl se nepouští");

    companion object {
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("prehravac", Context.MODE_PRIVATE)
        fun get(ctx: Context): NextMode {
            val p = prefs(ctx)
            // Dřívější přepínač zapnuto/vypnuto se převezme.
            val i = p.getInt("dalsi_dil_rezim", if (p.getBoolean("dalsi_dil", true)) AUTO.ordinal else OFF.ordinal)
            return entries.getOrElse(i) { AUTO }
        }
        fun set(ctx: Context, m: NextMode) = prefs(ctx).edit().putInt("dalsi_dil_rezim", m.ordinal).apply()
    }
}

suspend fun playFromStart(ctx: Context, vm: MainViewModel, w: Watch, tv: Boolean): CastMedia? {
    Profile.positions(ctx).edit().remove(w.ident).commit()
    return playWatch(ctx, vm, w.copy(done = false, pos = 0L), tv)
}

/** Výběr jiné verze rozkoukaného titulu (nebo dílu e). */
fun versionsFor(vm: MainViewModel, w: Watch, next: Boolean): VersionsRequest {
    val art = vm.art[w.key]
    val name = art?.title.orEmpty().ifEmpty { w.showTitle }
    val ep = w.episode?.let { if (next) it.first to it.second + 1 else it }
    return if (ep != null) VersionsRequest(
        "$name S%02dE%02d".format(ep.first, ep.second), null, w.showTitle, series = true, titles = listOf(name),
        episode = ep, resumeAt = if (next || w.done) 0L else w.pos, last = if (next) null else w,
    ) else VersionsRequest(
        name, null, w.showTitle, series = false, tmdbId = art?.tmdbId, titles = listOf(name),
        year = NameParser.year(w.name)?.toString().orEmpty(), resumeAt = if (w.done) 0L else w.pos, last = w,
    )
}

/** Pokračovat od času, od začátku, nebo v jiné kvalitě. */
@Composable
fun ResumeDialog(vm: MainViewModel, onSeries: (SeriesRequest) -> Unit = {}, onVersions: (VersionsRequest) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var castMedia by remember { mutableStateOf<CastMedia?>(null) }
    castMedia?.let { m -> CastPicker(m) { castMedia = null } }
    val r = vm.resume ?: return
    val w = r.w
    val next = w.done && !r.exact && w.episode != null
    var busy by remember(r) { mutableStateOf("") }
    val first = remember { FocusRequester() }
    FocusFirst(first, r)

    fun go(kind: String) {
        if (busy.isNotEmpty()) return
        busy = kind
        scope.launch {
            castMedia = when (kind) {
                "start" -> playFromStart(ctx, vm, w, r.tv)
                else -> playWatch(ctx, vm, if (r.exact) w.copy(done = false) else w, r.tv)
            }
            vm.resume = null
        }
    }

    val item = remember(w.ident) { Item.of(w.toWsFile()) }
    val now = listOf(item.lang, item.quality).filter { it.isNotEmpty() }.joinToString(" · ")
    AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = { vm.resume = null },
        title = { Text(vm.art[w.key]?.title.orEmpty().ifEmpty { w.showTitle }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val ep = w.episode?.let { "${it.first}. série, ${it.second}. díl" + if (next) " je dokoukaný" else "" }
                Text(
                    listOfNotNull(ep, if (now.isNotEmpty() && !next) "naposledy $now" else null).joinToString("\n"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val main = Modifier.fillMaxWidth().focusRequester(first)
                when {
                    next -> {
                        AmberButton("Pustit další díl", busy == "main", main) { go("main") }
                        PlainButton("Znovu tento díl", Modifier.fillMaxWidth()) { go("start") }
                    }
                    w.done || w.pos <= 0 -> AmberButton("Pustit od začátku", busy == "start", main) { go("start") }
                    else -> {
                        AmberButton("Pokračovat od ${hms(w.pos / 1000)}", busy == "main", main) { go("main") }
                        PlainButton("Od začátku", Modifier.fillMaxWidth()) { go("start") }
                    }
                }
                if (!Disks.isDisk(w.ident) && w.episode != null) PlainButton("Vybrat jiný díl", Modifier.fillMaxWidth()) {
                    if (busy.isEmpty()) {
                        val art = vm.art[w.key]
                        val name = art?.title.orEmpty().ifEmpty { w.showTitle }
                        vm.resume = null
                        onSeries(SeriesRequest(name, null, name, art?.tmdbId))
                    }
                }
                if (!Disks.isDisk(w.ident)) PlainButton(if (next) "Jazyk a kvalita dalšího dílu" else "Jiný jazyk nebo kvalita", Modifier.fillMaxWidth()) {
                    if (busy.isEmpty()) {
                        vm.resume = null
                        onVersions(versionsFor(vm, w, next))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.resume = null }) { Text("Zavřít") } },
    )
}
