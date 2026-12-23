package cz.sperlich.webshare

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Dětská domovská obrazovka: jen velké obrázky, žádné hledání ani nastavení. Ven se jde přes PIN. */
@Composable
fun KidsHome(vm: MainViewModel, onTitle: (FavTitle) -> Unit, onChart: (TmdbItem) -> Unit, onPlay: (Watch) -> Unit) {
    val ctx = LocalContext.current
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val side = if (wide) 32.dp else 20.dp
    var leave by remember { mutableStateOf(false) }
    val favs = FavTitles.list(ctx).filter { !it.adult }
    val news = Hlidac.news(ctx)
    val rows = listOf("Pohádky" to vm.kidTales, "Seriály" to vm.kidShows, "Filmy" to vm.kidMovies)
    val first = remember { FocusRequester() }
    val any = vm.watching.isNotEmpty() || favs.isNotEmpty() || rows.any { it.second.isNotEmpty() }
    FocusFirst(first, any)
    LaunchedEffect(vm.tmdbKey) { vm.loadKids() }
    LaunchedEffect(vm.watching.toList(), vm.tmdbKey) { vm.watching.take(12).forEach { vm.loadArt(it) } }
    val firstRow = if (vm.watching.isNotEmpty()) "w" else if (news.isNotEmpty()) "n" else if (favs.isNotEmpty()) "f" else rows.firstOrNull { it.second.isNotEmpty() }?.first
    fun start(row: String, i: Int) = if (row == firstRow && i == 0) Modifier.focusRequester(first) else Modifier

    LazyColumn(Modifier.fillMaxSize().systemBarsPadding(), contentPadding = PaddingValues(top = 14.dp, bottom = 32.dp)) {
        item(key = "nahore") {
            Row(Modifier.fillMaxWidth().keepInView().padding(horizontal = side), verticalAlignment = Alignment.CenterVertically) {
                Text("Na co se podíváme?", fontFamily = Wide, fontSize = if (wide) 30.sp else 22.sp, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { leave = true }) { Icon(Icons.Filled.Lock, null); Text("  Dospělí") }
            }
        }
        if (vm.watching.isNotEmpty()) item(key = "rozkoukane") {
            HomeRow("Pokračovat", side) {
                itemsIndexed(vm.watching.take(12), key = { _, w -> w.key }) { i, w ->
                    WideCard(
                        image = vm.art[w.key]?.backdrop.orEmpty().ifEmpty { w.img }, title = vm.art[w.key]?.title.orEmpty().ifEmpty { w.showTitle },
                        sub = w.episode?.let { if (w.done) "Další díl" else "${it.second}. díl" }.orEmpty(), progress = if (w.done) null else w.progress,
                        busy = false, width = if (wide) 260.dp else 220.dp, onFocus = {}, modifier = start("w", i),
                    ) { onPlay(w) }
                }
            }
        }
        if (news.isNotEmpty()) item(key = "nove") {
            HomeRow("Nové díly", side) {
                itemsIndexed(news, key = { _, n -> n.title.key }) { i, n ->
                    PosterTile(n.title.poster, n.title.title, "🎁", false, wide, big = true, modifier = start("n", i)) { Hlidac.seen(ctx, n.title); onTitle(n.title) }
                }
            }
        }
        if (favs.isNotEmpty()) item(key = "moje") {
            HomeRow("Moje oblíbené", side) {
                itemsIndexed(favs, key = { _, t -> t.key }) { i, t -> PosterTile(t.poster, t.title, "🧸", false, wide, big = true, modifier = start("f", i)) { onTitle(t) } }
            }
        }
        rows.forEach { (name, list) ->
            if (list.isNotEmpty()) item(key = name) {
                HomeRow(name, side) {
                    itemsIndexed(list, key = { _, t -> t.type + t.id }) { i, t -> PosterTile(t.poster, t.title, "🧸", false, wide, big = true, modifier = start(name, i)) { onChart(t) } }
                }
            }
        }
        if (!any) item(key = "nic") {
            Column(Modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (vm.tmdbKey.isBlank()) EmptyState("🧸", "Zatím prázdno", "Dospělý sem přidá pohádky tlačítkem „Přidat dětem“.") else CircularProgressIndicator()
            }
        }
    }
    if (leave) PinDialog("zadat", vm.store, onClose = { leave = false }, title = "Přepnout na dospělé") {
        leave = false
        vm.switchProfile(Profile.DOSPELI)
    }
}

/** Zapnutí dětského profilu. Poprvé je potřeba PIN, jinak by z něj děti samy odešly. */
@Composable
fun KidsStart(vm: MainViewModel, onClose: () -> Unit) {
    val ready = vm.store.pinHash.isNotEmpty()
    var pin by remember { mutableStateOf(false) }
    if (pin) PinDialog("nastavit", vm.store, onClose = onClose, title = "Zvol PIN rodiče") { onClose(); vm.switchProfile(Profile.DETI) }
    else AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text("Přepnout na děti?") },
        text = {
            Text(
                "Uvidí jen pohádky, dětské filmy a seriály. Rozkoukané, historie a oblíbené mají vlastní.\n\n" +
                    if (ready) "Zpátky se dostaneš PINem, stejným jako pro obsah 18+." else "Zpátky se jde jen s PINem, který si teď zvolíš. Stejný PIN platí i pro obsah 18+."
            )
        },
        confirmButton = { TextButton(onClick = { if (ready) { onClose(); vm.switchProfile(Profile.DETI) } else pin = true }) { Text(if (ready) "Přepnout" else "Zvolit PIN") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}

/** Přidá film nebo seriál do oblíbených dětského profilu. Ukazuje se, až když se dětský profil používá. */
@Composable
fun AddToKidsButton(t: FavTitle, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    if (t.adult || Profile.kids(ctx) || !Profile.kidsUsed(ctx)) return
    val kids = remember { Profile.fix(ctx, Profile.DETI) }
    val on = FavTitles.has(kids, t)
    OutlinedButton(onClick = { FavTitles.toggle(kids, t) }, modifier = modifier.focusRing(RoundedCornerShape(50))) {
        Text(if (on) "🧸 Děti to mají" else "🧸 Přidat dětem", color = MaterialTheme.colorScheme.primary)
    }
}
