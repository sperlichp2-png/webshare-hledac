package cz.sperlich.webshare

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Televize: výběr ovladače rovnou na hlavním kroku obrazovky (Pustit, Pokračovat…).
 * Prvek se může objevit až po chvíli, proto několik pokusů.
 */
@Composable
fun FocusFirst(target: FocusRequester, vararg keys: Any?) {
    val ctx = LocalContext.current
    val tv = remember { isTvDevice(ctx) }
    LaunchedEffect(*keys) {
        if (!tv) return@LaunchedEffect
        repeat(20) {
            delay(60)
            try {
                target.requestFocus()
                return@LaunchedEffect
            } catch (e: IllegalStateException) {
                // ještě není na obrazovce
            }
        }
    }
}

/** Zkrácený popis; když se nevejde, klepnutí (OK na ovladači) ukáže celý. */
@Composable
fun Overview(text: String, lines: Int = 3) {
    if (text.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    var full by remember { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    Column(Modifier.clip(RoundedCornerShape(6.dp)).then(if (cut) Modifier.clickable { full = true } else Modifier)) {
        Text(
            text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.hasVisualOverflow) cut = true },
        )
        if (cut) Text("Celý popis", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = cs.primary, modifier = Modifier.padding(top = 2.dp))
    }
    if (full) OverviewDialog("Popis", text) { full = false }
}

/** Celý popis v okně. Dlouhý text se na televizi posouvá šipkami, zavře se OK nebo Zpět. */
@Composable
fun OverviewDialog(title: String, text: String, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scroll = androidx.compose.foundation.rememberScrollState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val first = remember { FocusRequester() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerHigh,
            modifier = Modifier.padding(24.dp).widthIn(max = 680.dp).onPreviewKeyEvent { e ->
                val down = e.key == Key.DirectionDown
                if (e.type != KeyEventType.KeyDown || (!down && e.key != Key.DirectionUp)) false
                else { scope.launch { scroll.animateScrollBy(if (down) 260f else -260f) }; true }
            },
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(title, fontFamily = Wide, fontSize = 24.sp, lineHeight = 28.sp)
                Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false).verticalScroll(scroll))
                PlainButton("Zavřít", Modifier.focusRequester(first), onClick = onClose)
            }
        }
        FocusFirst(first, Unit)
    }
}

/** Další možnosti titulu: hledání mimo tuto stránku. */
@Composable
fun SearchLinks(vm: MainViewModel, title: String, original: String, series: Boolean) {
    TextButton(onClick = { vm.searchFor(title, series) }) { Text("Všechny výsledky v Hledání") }
    if (original.isNotEmpty() && normTitle(original) != normTitle(title)) {
        TextButton(onClick = { vm.searchFor(original, series) }) { Text("Hledat jako „$original“", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

fun metaLine(i: TmdbItem): String = listOfNotNull(
    i.year.ifEmpty { null }, i.rating.takeIf { it > 0 }?.let { "hodnocení %.1f".format(it) }, i.genres.take(3).joinToString(", ").ifEmpty { null },
).joinToString(" · ")

/** Stránka filmu nebo dílu: hledání běží hned, hlavní tlačítko pustí nejlepší verzi, ostatní možnosti jsou stranou. */
@Composable
fun MoviePage(
    vm: MainViewModel, title: String, info: TmdbItem?, series: Boolean, searchTitle: String?,
    ready: List<Version>?, error: String?, checked: Int, total: Int, busyIdent: String?, fav: FavTitle?,
    onClose: () -> Unit, onPlay: (Item, Boolean) -> Unit, onDetail: (Item) -> Unit,
    resumeAt: Long = 0L, fromTime: Boolean = false, onFromTime: (Boolean) -> Unit = {}, lastIdent: String? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val conf = LocalConfiguration.current
    val tv = remember { isTvDevice(ctx) }
    val kids = Profile.kids(ctx)
    val wide = conf.screenWidthDp >= 840 && conf.screenHeightDp >= 440
    val best = ready?.firstOrNull()
    // U dětí tlačítko počká, než je jasné, jestli některá verze není česky.
    val waiting = kids && best != null && best.group != "CZ dabing" && checked < total
    val first = remember { FocusRequester() }
    FocusFirst(first, Unit)

    val main: @Composable () -> Unit = {
        if (ready == null || best != null) AmberButton(
            when {
                best == null -> "Hledám na Webshare…"
                waiting -> "Hledám češtinu…"
                resumeAt > 0 && fromTime -> "Pokračovat od ${hms(resumeAt / 1000)}"
                Cast.connected -> "Pustit na televizi"
                else -> "Pustit"
            },
            best == null || waiting || busyIdent == best.item.f.ident, Modifier.fillMaxWidth().focusRequester(first),
        ) { if (!waiting) best?.let { onPlay(it.item, Cast.connected) } }
        if (best != null) Text(
            listOf("Nejlepší verze: ${best.group}", best.quality, humanSize(best.item.f.size)).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
        if (ready != null && checked >= total) czechNote(ready.map { it.group })?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.primary) }
        if (resumeAt > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SeasonButton("Od ${hms(resumeAt / 1000)}", "", fromTime, Modifier.weight(1f)) { onFromTime(true) }
            SeasonButton("Od začátku", "", !fromTime, Modifier.weight(1f)) { onFromTime(false) }
        }
    }
    val side: @Composable () -> Unit = {
        if (best != null && !tv && !Cast.connected) PlainButton("Pustit na televizi", Modifier.fillMaxWidth()) { onPlay(best.item, true) }
        fav?.let { FavTitleButton(it, Modifier.fillMaxWidth()); AddToKidsButton(it, Modifier.fillMaxWidth()) }
        if (!kids) WatchedToggle(ready.orEmpty().map { it.item }, Modifier.fillMaxWidth())
    }
    val links: @Composable () -> Unit = { if (searchTitle != null && !kids) SearchLinks(vm, searchTitle, info?.original.orEmpty(), series) }
    val rows: LazyListScope.() -> Unit = {
        when {
            error != null -> item(key = "chyba") { Text(error, color = cs.error) }
            ready == null -> Unit
            ready.isEmpty() -> item(key = "nic") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    EmptyState("🤷", "Na Webshare to teď není", if (kids) "Vyber si něco jiného." else "Můžu to pohlídat a dát vědět, až se to objeví.")
                    if (!kids && !series) (fav ?: info?.asFav())?.takeIf { !it.adult }?.let { WatchForButton(it) }
                }
            }
            else -> {
                item(key = "nadpis") {
                    Column {
                        Text("Vybrat verzi (${ready.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (checked < total) {
                            Text("Zjišťuji jazyk a kvalitu… $checked z $total", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            LinearProgressIndicator(progress = { checked.toFloat() / total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        }
                    }
                }
                ready.groupBy { it.group }.forEach { (group, list) ->
                    item(key = "h_$group") { VersionGroupTitle(group, list.size) }
                    list.forEach { v ->
                        item(key = v.item.f.ident) {
                            VersionRow(v, busyIdent == v.item.f.ident, v.item.f.ident == lastIdent, onOpen = if (kids) null else ({ onDetail(v.item) }), onPlay = { onPlay(v.item, Cast.connected) }, onCast = if (tv) null else ({ onPlay(v.item, true) }))
                        }
                    }
                }
            }
        }
    }
    val back: @Composable (Modifier) -> Unit = { m ->
        Surface(onClick = onClose, shape = RoundedCornerShape(50), color = cs.background.copy(alpha = 0.7f), modifier = m) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zpět", Modifier.padding(11.dp))
        }
    }
    val meta = info?.let { metaLine(it) }.orEmpty()

    if (wide) Box(Modifier.fillMaxSize()) {
        if (info?.backdrop?.isNotEmpty() == true) Backdrop(info.backdrop, true, Modifier.fillMaxWidth().height(260.dp))
        Row(Modifier.fillMaxSize().systemBarsPadding().padding(start = 36.dp, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            LazyColumn(Modifier.width(290.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(6.dp)) {
                if (!tv) item { back(Modifier) }
                item {
                    Text(title, fontFamily = Wide, fontSize = 28.sp, lineHeight = 32.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                item(key = "hlavni") { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { main() } }
                item(key = "popis") { Overview(info?.overview.orEmpty(), 4) }
                item(key = "stranou") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { side() } }
                item(key = "odkazy") { Column { links() } }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(start = 6.dp, end = 36.dp, top = 6.dp, bottom = 32.dp), content = rows,
            )
        }
    } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "obrazek") {
            Box(Modifier.fillMaxWidth().height(if (info?.backdrop?.isNotEmpty() == true) 230.dp else 150.dp)) {
                Backdrop(info?.backdrop.orEmpty(), false, Modifier.matchParentSize())
                back(Modifier.statusBarsPadding().padding(12.dp))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp)) {
                    Text(title, fontFamily = Wide, fontSize = 26.sp, lineHeight = 30.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
        }
        item(key = "hlavni") { Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { main(); Overview(info?.overview.orEmpty()) } }
        item(key = "stranou") {
            var more by remember { mutableStateOf(false) }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { more = !more }) { Text(if (more) "Skrýt další možnosti" else "Oblíbené, viděno a další možnosti") }
                if (more) {
                    side()
                    links()
                }
            }
        }
        PaddedList(this, rows)
    }
}

/** Odpověď na otázku „je to česky?“, když u žádné verze není český dabing. */
fun czechNote(groups: List<String>): String? = when {
    groups.isEmpty() || "CZ dabing" in groups -> null
    "Nejspíš CZ" in groups -> "Jazyk u souborů uvedený není, podle českého názvu to ale nejspíš česky je."
    "Ostatní" in groups -> "U žádné verze není čeština uvedená. Zkus ty ve skupině Ostatní."
    else -> "Český dabing jsem nenašel, je to jen " + listOfNotNull(
        "s českými titulky".takeIf { "CZ titulky" in groups }, "slovensky".takeIf { "SK" in groups }, "anglicky".takeIf { "EN" in groups },
    ).let { if (it.size < 2) it.joinToString("") else it.dropLast(1).joinToString(", ") + " a " + it.last() } + "."
}

/** Seznam verzí s okraji (telefon). */
@Suppress("FunctionName")
private fun PaddedList(scope: LazyListScope, rows: LazyListScope.() -> Unit) = object : LazyListScope by scope {
    override fun item(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) =
        scope.item(key, contentType) { val s = this; Box(Modifier.padding(horizontal = 16.dp)) { s.content() } }
}.rows()

@Composable
private fun VersionGroupTitle(group: String, count: Int) = Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Tag(group, versionGroupColor(group))
    Spacer(Modifier.width(8.dp))
    Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
