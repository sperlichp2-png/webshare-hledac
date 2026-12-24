package cz.sperlich.webshare

import android.widget.Toast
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

/** Obrázky k rozkoukanému titulu (z TMDB). */
data class Art(val poster: String = "", val backdrop: String = "", val overview: String = "", val tmdbId: Int? = null, val title: String = "")

fun minutesLeft(w: Watch): String {
    if (w.dur <= 0) return ""
    val m = ((w.dur - w.pos).coerceAtLeast(0) / 60_000).toInt()
    return if (m < 1) "zbývá méně než minuta" else "zbývá $m min"
}

fun watchLine(w: Watch): String {
    val ep = w.episode?.let { "${it.first}. série, ${it.second}. díl" }
    return listOfNotNull(ep, if (w.done) "viděno, pokračuj dalším" else minutesLeft(w).ifEmpty { null }).joinToString(" · ")
}

@Composable
fun HomeTab(
    vm: MainViewModel,
    onAccount: () -> Unit,
    onSeries: (SeriesRequest) -> Unit,
    onVersions: (VersionsRequest) -> Unit,
    onChart: (TmdbItem) -> Unit,
    onTitle: (FavTitle) -> Unit,
    onOpen: (Item) -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val conf = LocalConfiguration.current
    val isTv = remember { isTvDevice(ctx) }
    val wide = conf.screenWidthDp >= 600
    val side = if (wide) 28.dp else 20.dp
    var showAll by remember { mutableStateOf(false) }
    var focusedKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.tmdbKey) {
        vm.loadHome()
        vm.loadShelves()
        // Dětskou obrazovku připravit předem, ať je po přepnutí hned plná.
        if (Profile.kidsUsed(ctx)) { kotlinx.coroutines.delay(5000); vm.loadKids() }
    }
    var editRows by remember { mutableStateOf(false) }
    if (editRows) ShelvesDialog(vm) { editRows = false }
    LaunchedEffect(vm.watching.toList(), vm.tmdbKey) { vm.watching.take(12).forEach { vm.loadArt(it) } }

    fun play(w: Watch, tv: Boolean) = vm.askResume(w, tv)

    val hero = vm.watching.firstOrNull { it.key == focusedKey } ?: vm.watching.firstOrNull()
    val first = remember { FocusRequester() }
    FocusFirst(first, hero != null || vm.homePopular.isNotEmpty())

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item(key = "hero") {
            if (hero != null) {
                val art = vm.art[hero.key]
                Hero(
                    image = art?.backdrop.orEmpty().ifEmpty { hero.img },
                    title = art?.title.orEmpty().ifEmpty { hero.showTitle }, line = watchLine(hero), overview = art?.overview.orEmpty(),
                    progress = if (hero.done) null else hero.progress, wide = wide, side = side,
                    onAccount = if (wide) null else onAccount, onKids = { vm.switchProfile(Profile.DETI) },
                ) {
                    AmberButton(
                        if (hero.done) "Další díl" else "Pokračovat", false,
                        Modifier.then(if (wide) Modifier.width(210.dp) else Modifier.weight(1f)).focusRequester(first),
                    ) { play(hero, Cast.connected) }
                    PlainButton(if (hero.episode != null) "Díly" else "Verze") {
                        if (hero.episode != null) onSeries(SeriesRequest(hero.showTitle, null, hero.showTitle, art?.tmdbId))
                        else onVersions(VersionsRequest(hero.showTitle, null, hero.showTitle, series = false))
                    }
                    if (!isTv && !Cast.connected) PlainButton("Do TV") { play(hero, true) }
                }
            } else {
                val t = vm.homePopular.firstOrNull()
                if (t != null) Hero(
                    image = t.backdrop, title = t.title,
                    line = listOf(if (t.type == "tv") "Seriál" else "Film", t.year).filter { it.isNotEmpty() }.joinToString(" · "),
                    overview = t.overview, progress = null, wide = wide, side = side,
                    onAccount = if (wide) null else onAccount, onKids = { vm.switchProfile(Profile.DETI) },
                ) {
                    AmberButton("Otevřít", false, (if (wide) Modifier.width(210.dp) else Modifier.weight(1f)).focusRequester(first)) { onChart(t) }
                } else Row(Modifier.fillMaxWidth().padding(start = side, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("PvS Cinema", style = MaterialTheme.typography.titleLarge, fontFamily = Wide, modifier = Modifier.weight(1f))
                    if (!wide) TextButton(onClick = { vm.switchProfile(Profile.DETI) }) { Text("🧸 Děti") }
                    if (!wide) IconButton(onClick = onAccount) { Icon(Icons.Filled.Person, "Účet") }
                }
            }
        }
        if (vm.watching.isNotEmpty()) item(key = "rozkoukane") {
            HomeRow("Rozkoukané", side, above = if (wide) (conf.screenHeightDp * 0.53f).coerceIn(230f, 420f).dp else null, action = "Upravit", onAction = { showAll = true }, action2 = "Historie", onAction2 = { vm.tab = TAB_HISTORY }) {
                items(vm.watching.take(15), key = { it.key }) { w ->
                    WideCard(
                        image = vm.art[w.key]?.backdrop.orEmpty().ifEmpty { w.img }, title = vm.art[w.key]?.title.orEmpty().ifEmpty { w.showTitle }, sub = watchLine(w),
                        progress = if (w.done) null else w.progress, busy = false, width = if (wide) 220.dp else 168.dp,
                        onFocus = { focusedKey = w.key },
                    ) { play(w, Cast.connected) }
                }
            }
        }
        val news = Hlidac.news(ctx)
        if (news.isNotEmpty()) item(key = "nove") {
            HomeRow("Nové na Webshare", side, action = "Hlídané", onAction = { vm.tab = TAB_WATCHING }) {
                items(news, key = { it.title.key }) { n ->
                    PosterTile(n.title.poster, n.title.title, "🔔", false, wide, sub = n.text) { Hlidac.seen(ctx, n.title); onTitle(n.title) }
                }
            }
        }
        val favs = FavTitles.list(ctx).filter { vm.showAdult || !it.adult }
        if (favs.isNotEmpty()) item(key = "oblibene") {
            HomeRow("Moje filmy a seriály", side, action = "Vše", onAction = { vm.tab = TAB_MOJE }) {
                items(favs.take(20), key = { it.key }) { t -> PosterTile(t.poster, t.title, if (t.series) "📺" else "🎬", false, wide) { onTitle(t) } }
            }
        }
        if (vm.homeKids.isNotEmpty()) item(key = "deti") {
            HomeRow("Pro děti", side) {
                items(vm.homeKids, key = { it.type + it.id }) { t -> PosterTile(t.poster, t.title, "🧸", false, wide) { onChart(t) } }
            }
        }
        if (vm.homePopular.isNotEmpty()) item(key = "popularni") {
            HomeRow("Teď populární", side, action = "Žebříčky", onAction = { vm.tab = TAB_CHARTS }) {
                items(vm.homePopular, key = { it.type + it.id }) { t ->
                    val seen = t.type != "tv" && Watched.hasMovie(ctx, listOf(t.title, t.original), t.year)
                    PosterTile(t.poster, t.title, if (t.type == "tv") "📺" else "🎬", seen, wide) { onChart(t) }
                }
            }
        }
        vm.shelves.filter { vm.shelfVisible(it) }.forEach { s ->
            item(key = "rada_" + s.id) {
                LaunchedEffect(s) { vm.fill(s) }
                HomeRow(s.title, side) {
                    items(s.items, key = { it.type + it.id }) { t -> PosterTile(t.poster, t.title, if (t.type == "tv") "📺" else "🎬", false, wide) { onChart(t) } }
                    if (s.state < 2) items(if (s.items.isEmpty()) 6 else 1) { Placeholder(wide) }
                }
            }
        }
        if (vm.shelves.isNotEmpty()) item(key = "upravit_rady") {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { PlainButton("Upravit řady") { editRows = true } }
        }
        if (vm.tmdbKey.isBlank()) item(key = "klic") {
            EmptyState(
                "🎞️", "Plakáty a tipy čekají na klíč",
                "V Žebříčcích vlož klíč z TMDB a objeví se tu obrázky, řada pro děti a populární filmy.",
            )
        } else if (vm.watching.isEmpty() && vm.homePopular.isEmpty()) item(key = "nacitam") {
            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                if (vm.homeError == null) CircularProgressIndicator()
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(vm.homeError.orEmpty(), color = cs.error)
                    TextButton(onClick = { vm.loadHome(true) }) { Text("Zkusit znovu") }
                }
            }
        }
    }
    if (showAll) ContinueSheet(vm, onOpen) { showAll = false }
}

@Composable
private fun Hero(
    image: String, title: String, line: String, overview: String, progress: Float?, wide: Boolean, side: Dp,
    onAccount: (() -> Unit)?, onKids: (() -> Unit)? = null, buttons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val screenH = LocalConfiguration.current.screenHeightDp
    var full by remember(title) { mutableStateOf(false) }
    var cut by remember(overview) { mutableStateOf(false) }
    if (full) OverviewDialog(title, overview) { full = false }
    val h = if (wide) (screenH * 0.53f).coerceIn(230f, 420f).dp else 400.dp
    Box(Modifier.fillMaxWidth().height(h).then(if (wide) Modifier.keepInView() else Modifier)) {
        Backdrop(image, wide, Modifier.matchParentSize())
        if (onAccount != null) Row(
            Modifier.fillMaxWidth().padding(start = side, end = 8.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("PvS Cinema", style = MaterialTheme.typography.titleMedium, fontFamily = Wide, modifier = Modifier.weight(1f))
            if (onKids != null) TextButton(onClick = onKids) { Text("🧸 Děti") }
            IconButton(onClick = onAccount) { Icon(Icons.Filled.Person, "Účet") }
        }
        Column(
            Modifier.align(Alignment.BottomStart).padding(horizontal = side).padding(bottom = 6.dp)
                .then(if (wide) Modifier.widthIn(max = 640.dp) else Modifier.fillMaxWidth()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                title, fontFamily = Wide, fontSize = if (wide) 38.sp else 32.sp, lineHeight = if (wide) 42.sp else 36.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, color = cs.onBackground,
            )
            if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyMedium, color = cs.onBackground)
            if (overview.isNotEmpty() && screenH > 480) Text(
                overview, style = MaterialTheme.typography.bodyMedium, maxLines = if (wide) 3 else 2, overflow = TextOverflow.Ellipsis, color = cs.onSurfaceVariant,
                onTextLayout = { if (it.hasVisualOverflow) cut = true },
                modifier = if (wide) Modifier else Modifier.clip(RoundedCornerShape(6.dp)).clickable { full = true },
            )
            progress?.let { Progress(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                buttons()
                if (wide && cut) PlainButton("Celý popis") { full = true }
            }
        }
    }
}

/**
 * Při pohybu ovladačem se do obrazu dostane celý tento blok (a případně i to, co je nad ním), ne jen vybrané tlačítko.
 * Bez toho si televize odrolovala tak, že horní část s názvem filmu zmizela.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Modifier.keepInView(above: Dp = 0.dp): Modifier {
    val up = with(androidx.compose.ui.platform.LocalDensity.current) { above.toPx() }
    val size = remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    val responder = remember(up) {
        object : androidx.compose.foundation.relocation.BringIntoViewResponder {
            override fun calculateRectForParent(localRect: androidx.compose.ui.geometry.Rect) =
                androidx.compose.ui.geometry.Rect(0f, -up, size.value.width, size.value.height)
            override suspend fun bringChildIntoView(localRect: () -> androidx.compose.ui.geometry.Rect?) = Unit
        }
    }
    return this.onSizeChanged { size.value = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) }
        .bringIntoViewResponder(responder)
}

/** Velký obrázek, který dole (a na šířku vlevo) přechází do pozadí, aby byl text čitelný. */
@Composable
fun Backdrop(image: String, wide: Boolean, modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (image.isNotEmpty()) AsyncImage(
            model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to bg.copy(alpha = 0.55f), 0.25f to bg.copy(alpha = 0.05f), 0.5f to bg.copy(alpha = 0.35f), 1f to bg)))
        if (wide) Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to bg.copy(alpha = 0.92f), 0.65f to Color.Transparent)))
    }
}

@Composable
fun Progress(value: Float, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(4.dp).background(cs.outlineVariant, RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0.02f, 1f)).height(4.dp).background(cs.primary, RoundedCornerShape(2.dp)))
    }
}

@Composable
fun AmberButton(label: String, busy: Boolean, modifier: Modifier = Modifier, icon: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = modifier.height(50.dp),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
        else if (icon) Icon(Icons.Filled.PlayArrow, null)
        if (icon || busy) Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun PlainButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Button(
        onClick = onClick, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHighest, contentColor = cs.onSurface),
        modifier = modifier.height(50.dp),
    ) { Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

@Composable
fun HomeRow(
    title: String, side: Dp, above: Dp? = null, action: String? = null, onAction: () -> Unit = {}, action2: String? = null, onAction2: () -> Unit = {},
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Column(Modifier.keepInView(above ?: 0.dp).padding(top = if (above != null) 8.dp else 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = side, end = 8.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (action2 != null) TextButton(onClick = onAction2) { Text(action2) }
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = side, vertical = 4.dp), content = content)
    }
}

@Composable
fun WideCard(
    image: String, title: String, sub: String, progress: Float?, busy: Boolean, width: Dp, onFocus: () -> Unit, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.width(width).onFocusChanged { if (it.hasFocus) onFocus() }.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(width * 9 / 16).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, tint = cs.outline, modifier = Modifier.size(32.dp))
            if (image.isNotEmpty()) AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            if (busy) CircularProgressIndicator()
            if (progress != null) Progress(progress, Modifier.align(Alignment.BottomCenter))
        }
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Prázdné místo pro plakát, než se řada načte. */
@Composable
private fun Placeholder(wide: Boolean) {
    val w = if (wide) 116.dp else 108.dp
    Box(Modifier.width(w).height(w * 3 / 2).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp)))
}

@Composable
fun PosterTile(
    poster: String, title: String, emoji: String, seen: Boolean, wide: Boolean, big: Boolean = false, sub: String = "", modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val w = if (big) (if (wide) 150.dp else 138.dp) else if (wide) 116.dp else 108.dp
    Column(modifier.width(w).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(w * 3 / 2).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Text(emoji, fontSize = 30.sp)
            if (poster.isNotEmpty()) AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            if (seen) WatchedBadge(Modifier.align(Alignment.TopEnd))
        }
        Text(title, style = if (big) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
