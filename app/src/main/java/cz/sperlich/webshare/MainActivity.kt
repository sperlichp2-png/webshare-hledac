@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package cz.sperlich.webshare

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { App() } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun App(vm: MainViewModel = viewModel()) {
    if (!vm.loggedIn) {
        LoginScreen(vm)
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<Item?>(null) }
    LaunchedEffect(Unit) { vm.refreshUser() }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Search, null) }, label = { Text("Hledat") }
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.Favorite, null) }, label = { Text("Oblíbené") }
                )
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.Person, null) }, label = { Text("Účet") }
                )
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> SearchScreen(vm) { detail = it }
                1 -> FavoritesScreen(vm) { detail = it }
                else -> AccountScreen(vm)
            }
        }
    }
    detail?.let { DetailSheet(vm, it) { detail = null } }
}

// ======================= přihlášení =======================
@Composable
fun LoginScreen(vm: MainViewModel) {
    var user by rememberSaveable { mutableStateOf(vm.store.username) }
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun go() {
        focus.clearFocus()
        if (user.isNotBlank() && pass.isNotEmpty()) vm.login(user, pass)
    }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        Icon(Icons.Filled.Search, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("Webshare hledač", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Přihlas se svým účtem Webshare.cz",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = user, onValueChange = { user = it },
            label = { Text("Uživatel nebo e-mail") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = pass, onValueChange = { pass = it },
            label = { Text("Heslo") }, singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Skrýt" else "Ukázat") } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { go() }),
            modifier = Modifier.fillMaxWidth(),
        )
        vm.loginError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { go() },
            enabled = !vm.loginBusy && user.isNotBlank() && pass.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (vm.loginBusy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            else Text("Přihlásit")
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Heslo se neukládá. Appka si v telefonu drží jen přihlašovací token, šifrovaně.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ======================= hledání =======================
@Composable
fun SearchScreen(vm: MainViewModel, onOpen: (Item) -> Unit) {
    val focus = LocalFocusManager.current
    val visible = vm.visible()
    val listState = rememberLazyListState()

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            placeholder = { Text("Hledat film, seriál, hudbu…") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (vm.query.isNotEmpty()) {
                    IconButton(onClick = { vm.clearSearch() }) { Icon(Icons.Filled.Clear, "Smazat") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focus.clearFocus()
                vm.search()
            }),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(Cat.entries) { c ->
                FilterChip(selected = vm.cat == c, onClick = { vm.selectCat(c) }, label = { Text(c.label) })
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SortChip(vm) }
            if (vm.cat.video) {
                items(NameParser.QUALITIES) { q ->
                    FilterChip(selected = q in vm.qualities, onClick = { vm.toggleQuality(q) }, label = { Text(q) })
                }
                items(NameParser.LANGS) { l ->
                    FilterChip(selected = l in vm.langs, onClick = { vm.toggleLang(l) }, label = { Text(l) })
                }
            }
        }

        if (vm.searchedQuery.isEmpty()) {
            HistoryList(vm)
            return@Column
        }

        val status = buildString {
            if (vm.total > 0) append("Webshare našel ${vm.total} souborů")
            if (visible.size != vm.items.size && vm.items.isNotEmpty()) append(" · po filtru ${visible.size}")
        }
        if (status.isNotEmpty()) {
            Text(
                status, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        val nearEnd by remember {
            derivedStateOf {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                info.totalItemsCount > 0 && last >= info.totalItemsCount - 6
            }
        }
        LaunchedEffect(nearEnd, visible.size) { if (nearEnd) vm.loadMore() }

        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(visible, key = { it.f.ident }) { item ->
                ItemRow(item, vm.isFavorite(item.f.ident)) { onOpen(item) }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    when {
                        vm.loading -> CircularProgressIndicator()
                        vm.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(vm.error ?: "", color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { vm.retry() }) { Text("Zkusit znovu") }
                        }
                        visible.isEmpty() -> Text(
                            if (vm.items.isEmpty()) "Nic nenalezeno." else "Filtru nic neodpovídá. Zkus vypnout kvalitu nebo jazyk.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        !vm.endReached -> TextButton(onClick = { vm.loadMore() }) { Text("Načíst další") }
                    }
                }
            }
        }
    }
}

@Composable
fun SortChip(vm: MainViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(vm.sort.label) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Sort.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(s.label) },
                    onClick = {
                        open = false
                        vm.selectSort(s)
                    },
                    leadingIcon = { if (s == vm.sort) Icon(Icons.Filled.Check, null) },
                )
            }
        }
    }
}

@Composable
fun HistoryList(vm: MainViewModel) {
    if (vm.history.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "Napiš, co hledáš, a potvrď lupou na klávesnici.\nKategorie a filtry nahoře zúží výsledky.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Poslední hledání", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.clearHistory() }) { Text("Smazat vše") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(vm.history, key = { it }) { h ->
                ListItem(
                    headlineContent = { Text(h) },
                    leadingContent = { Icon(Icons.Filled.Search, null) },
                    trailingContent = {
                        IconButton(onClick = { vm.removeHistory(h) }) { Icon(Icons.Filled.Close, "Odebrat") }
                    },
                    modifier = Modifier.clickable { vm.search(h) },
                )
            }
        }
    }
}

// ======================= řádek s výsledkem =======================
@Composable
fun Tag(text: String, color: Color) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.background(color, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
fun ItemTags(item: Item) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        item.episode?.let { Tag("S%02dE%02d".format(it.first, it.second), MaterialTheme.colorScheme.tertiary) }
        if (item.episode == null && item.seasonPack && item.isVideo) Tag("Série", MaterialTheme.colorScheme.tertiary)
        if (item.isVideo && item.quality.isNotEmpty()) Tag(item.quality, qualityColor(item.quality))
        if (item.isVideo && item.lang.isNotEmpty()) Tag(item.lang, langColor(item.lang))
        item.year?.let { Tag(it.toString(), Color(0xFF546E7A)) }
        if (item.f.password) Tag("heslo", Color(0xFF424242))
    }
}

@Composable
fun Thumb(item: Item, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            item.f.type.uppercase().take(4),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (item.f.img.isNotEmpty()) {
            AsyncImage(
                model = item.f.img, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
fun ItemRow(item: Item, fav: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(item, Modifier.width(112.dp).height(63.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.f.name, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { ItemTags(item) }
                Text(
                    humanSize(item.f.size), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (fav) {
            Icon(
                Icons.Filled.Favorite, null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 6.dp).size(16.dp),
            )
        }
    }
}

// ======================= oblíbené =======================
@Composable
fun FavoritesScreen(vm: MainViewModel, onOpen: (Item) -> Unit) {
    if (vm.favorites.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "Zatím nic. Soubor přidáš v detailu tlačítkem „Do oblíbených“.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "Oblíbené", style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(16.dp),
            )
        }
        items(vm.favorites, key = { it.ident }) { f ->
            val item = remember(f.ident) { Item.of(f) }
            ItemRow(item, fav = false) { onOpen(item) }
        }
    }
}

// ======================= účet =======================
@Composable
fun AccountScreen(vm: MainViewModel) {
    val u = vm.user
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Účet", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    u?.username?.ifEmpty { null } ?: vm.store.username,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                )
                when {
                    u == null && vm.userError == null -> Text("Načítám stav účtu…")
                    u == null -> Text(vm.userError ?: "", color = MaterialTheme.colorScheme.error)
                    u.vip -> {
                        val until = czDate(u.vipUntil)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Star, null, tint = Color(0xFFFFB300), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "VIP: zbývá ${u.daysLeft} ${daysWord(u.daysLeft)}" + if (until.isNotEmpty()) " (do $until)" else "",
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    else -> Text(
                        "Bez VIP. Přehrávání může být pomalé a omezené.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        OutlinedButton(onClick = { vm.refreshUser() }, modifier = Modifier.fillMaxWidth()) { Text("Obnovit stav účtu") }
        OutlinedButton(onClick = { vm.clearHistory() }, modifier = Modifier.fillMaxWidth()) { Text("Smazat historii hledání") }
        Button(
            onClick = { vm.logout() },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Odhlásit") }
        HorizontalDivider()
        Text(
            "Webshare hledač ${BuildConfig.VERSION_NAME}\nVideo se přehrává ve vestavěném přehrávači. " +
                "Když nemá zvuk (DTS, některé AC3), použij v detailu „Jiný přehrávač“, třeba VLC.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ======================= detail souboru =======================
@Composable
fun DetailSheet(vm: MainViewModel, item: Item, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val fav = vm.isFavorite(item.f.ident)
    val info by produceState<FileInfo?>(null, item.f.ident) {
        if (item.isVideo || item.isAudio) {
            value = try {
                withContext(Dispatchers.IO) { vm.api.fileInfo(item.f.ident) }
            } catch (e: Exception) {
                null
            }
        }
    }

    fun act(kind: String) {
        if (busy) return
        scope.launch {
            busy = true
            msg = null
            try {
                val type = if (kind == "download") "file_download" else "video_stream"
                val link = withContext(Dispatchers.IO) { vm.api.fileLink(item.f.ident, type) }
                when (kind) {
                    "play" -> ctx.startActivity(
                        Intent(ctx, PlayerActivity::class.java)
                            .putExtra(PlayerActivity.EXTRA_URL, link)
                            .putExtra(PlayerActivity.EXTRA_TITLE, item.title)
                            .putExtra(PlayerActivity.EXTRA_IDENT, item.f.ident)
                            .putExtra(PlayerActivity.EXTRA_AUDIO, item.isAudio)
                    )
                    "other" -> {
                        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(link), mimeFor(item))
                            .putExtra("title", item.title)
                        ctx.startActivity(Intent.createChooser(view, "Otevřít v aplikaci"))
                    }
                    "download" -> {
                        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        val req = DownloadManager.Request(Uri.parse(link))
                            .setTitle(item.f.name)
                            .setDescription("Webshare hledač")
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeFileName(item.f.name))
                        dm.enqueue(req)
                        Toast.makeText(ctx, "Stahování začalo, soubor bude ve složce Stažené", Toast.LENGTH_LONG).show()
                    }
                    "copy" -> {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(item.title, link))
                        Toast.makeText(ctx, "Odkaz zkopírován (platí jen omezenou dobu)", Toast.LENGTH_SHORT).show()
                    }
                    "share" -> {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, item.title).putExtra(Intent.EXTRA_TEXT, link)
                        ctx.startActivity(Intent.createChooser(send, "Poslat odkaz"))
                    }
                }
            } catch (e: WebshareException) {
                msg = e.message
            } catch (e: ActivityNotFoundException) {
                msg = "V telefonu není aplikace, která by to otevřela."
            } catch (e: Exception) {
                msg = "Nepovedlo se: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.f.img.isNotEmpty()) {
                AsyncImage(
                    model = item.f.img, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                )
            }
            Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(item.f.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ItemTags(item)

            val lines = mutableListOf(
                "Velikost: ${humanSize(item.f.size)}  ·  Typ: ${item.f.type.uppercase()}",
                "Hodnocení: 👍 ${item.f.positive}   👎 ${item.f.negative}",
            )
            info?.let { fi ->
                if (fi.width > 0 && fi.height > 0) lines.add("Obraz: ${fi.width}×${fi.height} ${fi.videoFormat}".trim())
                if (fi.length > 0) lines.add("Délka: ${hms(fi.length.toLong())}")
                if (fi.audio.isNotEmpty()) {
                    lines.add("Zvuk: " + fi.audio.joinToString(", ") {
                        listOf(langName(it.lang), channelsText(it.channels), it.format).filter { s -> s.isNotEmpty() }.joinToString(" ")
                    })
                }
            }
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (info?.available == false) {
                Text("Webshare hlásí, že soubor teď není dostupný.", color = MaterialTheme.colorScheme.error)
            }
            if (item.f.password) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Soubor je zaheslovaný, appka ho otevřít neumí.", color = MaterialTheme.colorScheme.error)
                }
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            Spacer(Modifier.height(4.dp))
            val enabled = !busy && !item.f.password
            if (item.isVideo || item.isAudio) {
                Button(onClick = { act("play") }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Přehrát")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { act("other") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(if (item.isVideo || item.isAudio) "Jiný přehrávač" else "Otevřít")
                }
                OutlinedButton(onClick = { act("download") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("Stáhnout")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { act("copy") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text("Kopírovat odkaz")
                }
                OutlinedButton(onClick = { act("share") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Poslat")
                }
            }
            OutlinedButton(onClick = { vm.toggleFavorite(item.f) }, modifier = Modifier.fillMaxWidth()) {
                Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (fav) "Odebrat z oblíbených" else "Do oblíbených")
            }
        }
    }
}
