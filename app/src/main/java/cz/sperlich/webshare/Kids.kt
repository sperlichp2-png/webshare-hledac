package cz.sperlich.webshare

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val KID_TABS = listOf(
    Triple(TAB_HOME, "Domů", Icons.Filled.Home), Triple(TAB_SEARCH, "Hledat", Icons.Filled.Search), Triple(TAB_MOJE, "Oblíbené", Icons.Filled.Favorite),
)

/** Celý dětský profil: domů, hledání, oblíbené a jedním tlačítkem zpět k dospělým. */
@Composable
fun KidsApp(vm: MainViewModel, onTitle: (FavTitle) -> Unit, onPlay: (Watch) -> Unit, onVoice: () -> Unit) {
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val open: (TmdbItem) -> Unit = { onTitle(it.asFav()) }
    val tab = if (KID_TABS.any { it.first == vm.tab }) vm.tab else TAB_HOME
    val content: @Composable () -> Unit = {
        when (tab) {
            TAB_SEARCH -> KidsSearch(vm, open, onVoice)
            TAB_MOJE -> KidsFavorites(onTitle)
            else -> KidsHome(vm, onTitle, open, onPlay)
        }
    }
    val leave = { vm.switchProfile(Profile.DOSPELI) }
    if (wide) Row(Modifier.fillMaxSize()) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.background) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                KID_TABS.forEach { (id, label, icon) -> NavigationRailItem(selected = tab == id, onClick = { vm.tab = id }, icon = { Icon(icon, null) }, label = { Text(label) }) }
                NavigationRailItem(selected = false, onClick = leave, icon = { Icon(Icons.Filled.Person, null) }, label = { Text("Dospělí") })
            }
        }
        Column(Modifier.weight(1f).systemBarsPadding()) { Box(Modifier.weight(1f)) { content() }; CastMiniBar() }
    } else Scaffold(bottomBar = {
        Column {
            CastMiniBar()
            NavigationBar {
                KID_TABS.forEach { (id, label, icon) -> NavigationBarItem(selected = tab == id, onClick = { vm.tab = id }, icon = { Icon(icon, null) }, label = { Text(label) }) }
                NavigationBarItem(selected = false, onClick = leave, icon = { Icon(Icons.Filled.Person, null) }, label = { Text("Dospělí") })
            }
        }
    }) { pad -> Box(Modifier.padding(pad).fillMaxSize()) { content() } }
}

/** Obrázek titulu, který jde přidat do oblíbených: v telefonu srdíčkem, na televizi podržením OK. */
@Composable
private fun KidTile(t: FavTitle, wide: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val tv = isTvDevice(ctx)
    val on = FavTitles.has(ctx, t)
    var held by remember { mutableStateOf(false) }
    val toggle = {
        FavTitles.toggle(ctx, t)
        Toast.makeText(ctx, if (on) "Odebráno z oblíbených" else "❤️ Přidáno do oblíbených", Toast.LENGTH_SHORT).show()
    }
    Box(Modifier.wrapContentWidth(Alignment.Start)) {
        PosterTile(
            t.poster, t.title, "🧸", false, wide, big = true,
            modifier = modifier.onPreviewKeyEvent { e ->
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0) {
                    if (!held) { held = true; toggle() }
                    true
                } else false
            },
        ) { if (held) held = false else onClick() }
        if (!tv) Surface(onClick = toggle, shape = RoundedCornerShape(50), color = Color.Black.copy(alpha = 0.55f), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
            Icon(if (on) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (on) "Odebrat z oblíbených" else "Přidat do oblíbených", tint = if (on) Color(0xFFFF5A6E) else Color.White, modifier = Modifier.padding(8.dp).size(22.dp))
        } else if (on) Icon(Icons.Filled.Favorite, "V oblíbených", tint = Color(0xFFFF5A6E), modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp))
    }
}

@Composable
private fun KidsSearch(vm: MainViewModel, onOpen: (TmdbItem) -> Unit, onVoice: () -> Unit) {
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val side = if (wide) 24.dp else 16.dp
    val q = vm.kidsQuery.trim()
    Column(Modifier.fillMaxSize().padding(top = 14.dp)) {
        Row(Modifier.padding(horizontal = side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvOutlinedTextField(
                value = vm.kidsQuery, onValueChange = { vm.searchKids(it, 500) }, singleLine = true, placeholder = { Text("Co hledáš?") },
                leadingIcon = { Icon(Icons.Filled.Search, null) }, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.searchKids(vm.kidsQuery) }),
            )
            PlainButton("🎤", onClick = onVoice)
        }
        LazyVerticalGrid(
            GridCells.Adaptive(if (wide) 150.dp else 138.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = side, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            gridItems(vm.kidsFound, key = { it.type + it.id }) { t -> KidTile(t.asFav(), wide) { onOpen(t) } }
            if (vm.kidsBusy) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            else if (vm.kidsFound.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                if (q.length < 2) EmptyState("🔍", "Co si pustíme?", "Napiš název pohádky, nebo ho řekni do mikrofonu.")
                else Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    EmptyState("🧸", "Nic pro děti jsem nenašel", "Hledám jen dětské a rodinné filmy a seriály.")
                    PlainButton("Hledat u dospělých") { vm.switchProfile(Profile.DOSPELI); vm.searchShared(q) }
                }
            }
        }
    }
}

@Composable
private fun KidsFavorites(onTitle: (FavTitle) -> Unit) {
    val ctx = LocalContext.current
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val favs = FavTitles.list(ctx).filter { !it.adult }
    val first = remember { FocusRequester() }
    FocusFirst(first, favs.isNotEmpty())
    val side = if (wide) 24.dp else 16.dp
    LazyVerticalGrid(
        GridCells.Adaptive(if (wide) 150.dp else 138.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = side, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { Text("Moje oblíbené", fontFamily = Wide, fontSize = if (wide) 28.sp else 22.sp) }
        if (favs.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState("❤️", "Zatím tu nic není", if (isTvDevice(ctx)) "Na obrázku pohádky podrž OK a přidá se sem." else "Klepni u pohádky na srdíčko a přidá se sem.")
        }
        gridItemsIndexed(favs, key = { _, t -> t.key }) { i, t -> KidTile(t, wide, if (i == 0) Modifier.focusRequester(first) else Modifier) { onTitle(t) } }
    }
}

/** Dětská domovská obrazovka: jen velké obrázky. */
@Composable
fun KidsHome(vm: MainViewModel, onTitle: (FavTitle) -> Unit, onChart: (TmdbItem) -> Unit, onPlay: (Watch) -> Unit) {
    val ctx = LocalContext.current
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val side = if (wide) 32.dp else 20.dp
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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 14.dp, bottom = 32.dp)) {
        item(key = "nahore") {
            Column(Modifier.fillMaxWidth().keepInView().padding(horizontal = side)) {
                Text("Na co se podíváme?", fontFamily = Wide, fontSize = if (wide) 30.sp else 22.sp)
                if (isTvDevice(ctx)) Text("Podržením OK na obrázku ho přidáš do oblíbených ❤️", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                itemsIndexed(favs, key = { _, t -> t.key }) { i, t -> KidTile(t, wide, start("f", i)) { onTitle(t) } }
            }
        }
        rows.forEach { (name, list) ->
            if (list.isNotEmpty()) item(key = name) {
                HomeRow(name, side) {
                    itemsIndexed(list, key = { _, t -> t.type + t.id }) { i, t -> KidTile(t.asFav(), wide, start(name, i)) { onChart(t) } }
                }
            }
        }
        if (!any) item(key = "nic") {
            Column(Modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (vm.tmdbKey.isBlank()) EmptyState("🧸", "Zatím prázdno", "Dospělý sem přidá pohádky tlačítkem „Přidat dětem“.") else CircularProgressIndicator()
            }
        }
    }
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
