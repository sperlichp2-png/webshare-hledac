@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package cz.sperlich.webshare

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_SEARCH = "cz.sperlich.webshare.HLEDAT"
        const val ACTION_FAVORITES = "cz.sperlich.webshare.OBLIBENE"
        const val ACTION_UPDATE = "cz.sperlich.webshare.AKTUALIZOVAT"
        const val ACTION_VOICE_PLAY = "cz.sperlich.webshare.HLAS_PUSTIT"
    }

    private val vm: MainViewModel by viewModels()

    // ---- Telefon: poslouchá požadavky „mikrofon“ z televize a nadiktovaný text jí pošle zpět ----
    private var voiceTv: TvTarget? = null
    private var pollJob: kotlinx.coroutines.Job? = null
    private val tvVoiceLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { r ->
        val text = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        val t = voiceTv
        if (r.resultCode == RESULT_OK && text != null && t != null) {
            lifecycleScope.launch {
                val ok = TvLink.post(t, "/voice", org.json.JSONObject().put("text", text))
                Toast.makeText(this@MainActivity, if (ok) "📺 „$text“" else "Televize neodpověděla", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startTvVoicePolling() {
        if (isTvDevice(this)) return
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            var round = 0
            while (true) {
                val t = Cast.currentTv ?: TvDiscovery.savedHost(this@MainActivity).takeIf { it.isNotEmpty() }?.let {
                    TvTarget(TvDiscovery.savedName(this@MainActivity), it, TvReceiverService.PORT)
                } ?: TvDiscovery.targets.firstOrNull()
                if (t != null) {
                    // Hned po otevření a pak každou minutu: společné viděné, oblíbené a rozkoukané.
                    if (round++ % 40 == 0) Sync.withTv(this@MainActivity, t)
                    val r = TvLink.get(t, "/voicewait")
                    if (r?.optBoolean("pending") == true) {
                        voiceTv = t
                        try {
                            tvVoiceLauncher.launch(
                                Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "cs-CZ")
                                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "📺 Mluv pro televizi")
                            )
                        } catch (e: Exception) {
                            Toast.makeText(this@MainActivity, "Hlasové zadávání v telefonu chybí.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                kotlinx.coroutines.delay(1500)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        pollJob?.cancel()
    }

    /** Televize: tlačítko mikrofonu na ovladači → mluvit do telefonu. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (isTvDevice(this) && event.keyCode in setOf(
                android.view.KeyEvent.KEYCODE_SEARCH, android.view.KeyEvent.KEYCODE_VOICE_ASSIST, android.view.KeyEvent.KEYCODE_ASSIST,
            )
        ) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) vm.voiceRequest++
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        App.ctx = applicationContext
        Access.quickStart(this)
        lifecycleScope.launch {
            Access.check(this@MainActivity)
            if (Access.pendingCount > 0) {
                android.widget.Toast.makeText(
                    this@MainActivity, "Čekající žádosti o přístup: ${Access.pendingCount} (Účet → Přístup)",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
        Cast.init(this)
        if (isTvDevice(this)) TvReceiverService.start(this)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            AppTheme(vm.themeMode, vm.dynamicColor) {
                Surface(Modifier.fillMaxSize().tvFocusFrame(), color = MaterialTheme.colorScheme.background) {
                    App(vm)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.recheckAdult()
        vm.reloadWatching()
        startTvVoicePolling()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        when (i?.action) {
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.searchShared(it) }
            ACTION_FAVORITES -> vm.tab = 2
            ACTION_VOICE_PLAY -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.voicePlay = it }
            ACTION_UPDATE -> lifecycleScope.launch {
                Updater.check()
                Updater.downloadAndInstall(this@MainActivity)
            }
            ACTION_SEARCH -> {
                vm.tab = 0
                vm.focusSearch = true
            }
        }
    }
}

private data class Tab(val id: Int, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(TAB_HOME, "Domů", Icons.Filled.Home),
    Tab(TAB_SEARCH, "Hledat", Icons.Filled.Search),
    Tab(TAB_CHARTS, "Žebříčky", Icons.Filled.Star),
    Tab(TAB_MOJE, "Moje", Icons.Filled.Favorite),
)
private val ACCOUNT_TAB = Tab(TAB_ACCOUNT, "Účet", Icons.Filled.Settings)
private fun Tab.on(tab: Int) = id == tab || (id == TAB_MOJE && (tab == TAB_FILES || tab == TAB_HISTORY))

@Composable
fun App(vm: MainViewModel) {
    if (Access.state != Access.State.ALLOWED) {
        AccessScreen()
        return
    }
    if (!vm.loggedIn) {
        LoginScreen(vm)
        return
    }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var detail by vm::detail
    var chartDetail by vm::chartDetail
    var versions by vm::versionsReq
    var seriesReq by vm::seriesReq
    val tabStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val ctx = LocalContext.current
    fun handleVoice(text: String) {
        when (val cmd = Voice.parse(text)) {
            null -> Unit
            is VoiceCmd.Search -> {
                if (cmd.play) {
                    val target = when (cmd.tv) {
                        true -> "tv"
                        false -> "phone"
                        null -> if (Cast.connected) "tv" else "phone"
                    }
                    detail = null
                    versions = VersionsRequest(cmd.query, null, cmd.query, series = false, autoPlay = target)
                } else {
                    vm.tab = 0
                    vm.search(cmd.query)
                }
            }
            else -> if (!Cast.voice(cmd)) {
                Toast.makeText(ctx, "Hlasové ovládání přehrávání funguje, když něco hraje na televizi.", Toast.LENGTH_LONG).show()
            }
        }
    }
    val voiceScope = rememberCoroutineScope()
    val isTv = isTvDevice(ctx)
    // 🎤 pro telefon: hledá a ovládá přímo v telefonu (nebo to, co hraje přes Chromecast).
    val phoneVoice = rememberVoiceInput("Řekni název, nebo třeba „pusť Pelíšky na televizi“") { handleVoice(it) }
    // 🎤 pro televizi: poslouchá telefon, výsledek se pošle do PvS Cinema v televizi.
    val tvVoice = rememberVoiceInput("📺 Mluv pro televizi – název, „pusť Matrix“, „pauza“…") { text ->
        voiceScope.launch {
            val t = TvLink.target(ctx)
            val ok = t != null && TvLink.post(t, "/voice", org.json.JSONObject().put("text", text))
            Toast.makeText(
                ctx,
                when {
                    ok -> "📺 ${t?.name}: „$text“"
                    t == null -> "Televizi s PvS Cinema jsem v síti nenašel. Je zapnutá?"
                    else -> "Televize neodpověděla."
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val voice: () -> Unit = phoneVoice
    LaunchedEffect(vm.voiceRequest) { if (vm.voiceRequest > 0) voice() }
    LaunchedEffect(vm.voicePlay) {
        vm.voicePlay?.let { q ->
            detail = null
            versions = VersionsRequest(q, null, q, series = false, autoPlay = "phone")
            vm.voicePlay = null
        }
    }
    LaunchedEffect(Unit) {
        vm.refreshUser()
        Updater.checkOnce()
    }
    BackHandler(enabled = vm.tab != TAB_HOME) { vm.tab = TAB_HOME }

    val openTitle: (FavTitle) -> Unit = { t ->
        if (t.series) seriesReq = SeriesRequest(t.title, null, t.query, t.tmdbId)
        else versions = VersionsRequest(
            t.title + if (t.year.isNotEmpty()) " (${t.year})" else "", null, t.query, series = false,
            tmdbId = t.tmdbId, titles = listOf(t.title, t.original), year = t.year,
        )
    }
    val content: @Composable () -> Unit = {
        // Každá záložka si pamatuje posunutí a stav i po přepnutí jinam.
        tabStates.SaveableStateProvider(vm.tab) { when (vm.tab) {
            0 -> SearchScreen(vm, onVoice = phoneVoice, onVoiceTv = if (isTv) null else tvVoice, onOpen = { detail = it }) { g ->
                if (g.isSeries) seriesReq = SeriesRequest(g.title, g.items, null)
                else versions = VersionsRequest(
                    g.title + (g.year?.let { " ($it)" } ?: "") +
                        (g.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""),
                    g.items, null, g.items.any { it.isSeries },
                )
            }
            1 -> ChartsScreen(vm) { chartDetail = it }
            TAB_HOME -> HomeTab(
                vm, onAccount = { vm.tab = TAB_ACCOUNT }, onSeries = { seriesReq = it }, onVersions = { versions = it },
                onChart = { chartDetail = it }, onTitle = openTitle, onOpen = { detail = it },
            )
            TAB_MOJE -> Column { MojeSwitch(vm); FavoritesScreen(vm, onTitle = openTitle) { detail = it } }
            TAB_HISTORY -> Column { MojeSwitch(vm); WatchHistoryScreen(vm, onSeries = { seriesReq = it }, onVersions = { versions = it }) }
            TAB_FILES -> Column { MojeSwitch(vm); MyFilesScreen(vm) { detail = it } }
            else -> AccountScreen(vm)
        } }
    }

    if (wide) {
        // Na šířku a na tabletu: boční navigace, výsledky ve více sloupcích.
        Row(Modifier.fillMaxSize()) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.background,
                header = {
                    Image(
                        painterResource(R.drawable.logo), null,
                        Modifier.padding(vertical = 8.dp).size(52.dp).clip(RoundedCornerShape(12.dp)),
                    )
                }
            ) {
                Spacer(Modifier.height(8.dp))
                (TABS + ACCOUNT_TAB).forEach { t ->
                    NavigationRailItem(
                        selected = t.on(vm.tab), onClick = { vm.tab = t.id },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                    )
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
            ) {
                UpdateBanner()
                Box(Modifier.weight(1f)) { content() }
                CastMiniBar()
            }
        }
    } else {
        Scaffold(
            bottomBar = {
                Column {
                CastMiniBar()
                NavigationBar {
                    TABS.forEach { t ->
                        NavigationBarItem(
                            selected = t.on(vm.tab), onClick = { vm.tab = t.id },
                            icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                        )
                    }
                }
                }
            }
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                UpdateBanner()
                Box(Modifier.weight(1f)) { content() }
            }
        }
    }
    chartDetail?.let {
        ChartDetailSheet(vm, it, onFind = { r ->
            if (r.series && r.query != null) seriesReq = SeriesRequest(r.title, null, r.query, r.tmdbId) else versions = r
        }) { chartDetail = null }
    }
    LaunchedEffect(Sync.version) { if (Sync.version > 0) vm.reloadLists() }
    if (isTv) PairCodeDialog() else PairDialog()
    LaunchedEffect(vm.openShow) { vm.openShow?.let { seriesReq = it; vm.openShow = null } }
    seriesReq?.let { SeriesSheet(vm, it, onPickEpisode = { r -> versions = r }) { seriesReq = null } }
    versions?.let { VersionsSheet(vm, it, onOpenDetail = { i -> detail = i }) { versions = null } }
    detail?.let { DetailSheet(vm, it, onPlayed = { versions = null; detail = null }) { detail = null } }
    CastRemoteSheet(onVoice = { if (Cast.onTvApp) tvVoice() else phoneVoice() })
    val castMsg = Cast.message
    LaunchedEffect(castMsg) {
        if (castMsg != null && !Cast.showRemote) Toast.makeText(ctx, castMsg, Toast.LENGTH_LONG).show()
    }
}

// ======================= přihlášení =======================
@Composable
fun LoginScreen(vm: MainViewModel) {
    var user by rememberSaveable { mutableStateOf(vm.store.username) }
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme
    fun go() {
        focus.clearFocus()
        if (user.isNotBlank() && pass.isNotEmpty()) vm.login(user, pass)
    }
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(cs.primaryContainer, cs.background))),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().systemBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painterResource(R.drawable.logo), null,
                Modifier.size(132.dp).shadow(10.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)),
            )
            Spacer(Modifier.height(16.dp))
            Text("PvS Cinema", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Filmy, seriály a hudba z Webshare.cz", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(28.dp))
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvOutlinedTextField(
                        value = user, onValueChange = { user = it },
                        label = { Text("Uživatel nebo e-mail") }, singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TvOutlinedTextField(
                        value = pass, onValueChange = { pass = it },
                        label = { Text("Heslo") }, singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Skrýt" else "Ukázat") } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { go() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    vm.loginError?.let { Text(it, color = cs.error) }
                    Button(
                        onClick = { go() },
                        enabled = !vm.loginBusy && user.isNotBlank() && pass.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        if (vm.loginBusy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else Text("Přihlásit", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (isTvDevice(LocalContext.current)) {
                Text(
                    "📱 Tip: nemusíš psát ovladačem. V telefonu otevři Účet → Televize → Poslat nastavení do TV " +
                        "a televize se přihlásí sama (i s klíčem pro žebříčky).",
                    style = MaterialTheme.typography.bodyMedium, color = cs.primary, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(
                "🔒 Heslo se neukládá. Appka si drží jen přihlašovací token, šifrovaně v telefonu.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
    }
}

// ======================= hledání =======================
@Composable
fun SearchScreen(
    vm: MainViewModel,
    onVoice: () -> Unit,
    onVoiceTv: (() -> Unit)?,
    onOpen: (Item) -> Unit,
    onOpenGroup: (TitleGroup) -> Unit,
) {
    BackHandler(enabled = vm.searchedQuery.isNotEmpty()) { vm.clearSearch() }
    Column(Modifier.fillMaxSize()) {
        SearchHeader(vm, onVoice, onVoiceTv)
        if (vm.searchedQuery.isEmpty()) {
            HistoryList(vm)
        } else Results(vm, onOpen, onOpenGroup)
    }
}

@Composable
fun SearchHeader(vm: MainViewModel, onVoice: () -> Unit, onVoiceTv: (() -> Unit)? = null) {
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme
    val requester = remember { FocusRequester() }
    LaunchedEffect(vm.focusSearch) {
        if (vm.focusSearch) {
            requester.requestFocus()
            vm.focusSearch = false
        }
    }
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TvTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            modifier = Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(28.dp)).focusRequester(requester),
            placeholder = { Text("Hledat film, seriál, hudbu…") },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = cs.primary) },
            trailingIcon = {
                if (vm.query.isNotEmpty()) {
                    IconButton(onClick = { vm.clearSearch() }) { Icon(Icons.Filled.Clear, "Smazat") }
                } else if (onVoiceTv == null) {
                    IconButton(onClick = onVoice) { Text("🎤", fontSize = 20.sp) }
                } else {
                    // Mikrofon: pro telefon, nebo pro televizi
                    var micMenu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { micMenu = true }) { Text("🎤", fontSize = 20.sp) }
                        DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = micMenu, onDismissRequest = { micMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("📱  Hlasem v telefonu") },
                                onClick = { micMenu = false; onVoice() },
                            )
                            DropdownMenuItem(
                                text = { Text("📺  Hlasem pro televizi") },
                                onClick = { micMenu = false; onVoiceTv() },
                            )
                        }
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerHighest,
                unfocusedContainerColor = cs.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focus.clearFocus()
                vm.search()
            }),
        )
        if (vm.searchedQuery.isEmpty()) {
            // Před hledáním: všechny kategorie jako dlaždice, celé na displeji.
            val cats = vm.categories()
            TileGrid(
                items = cats,
                columns = if (cats.size > 8) 5 else 4,
                selected = { it == vm.cat },
                emoji = { it.emoji },
                label = { it.label },
                onClick = { vm.selectCat(it) },
            )
        } else {
            FilterBar(vm)
        }
    }
}

/** Po vyhledání: kategorie, řazení, kvalita a jazyk v jednom řádku rozbalovacích tlačítek. */
@Composable
fun FilterBar(vm: MainViewModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DropChip("${vm.cat.emoji} ${vm.cat.label}", active = true, modifier = Modifier.weight(1.15f)) { close ->
            vm.categories().forEach { c ->
                DropdownMenuItem(
                    text = { Text("${c.emoji}  ${c.label}") },
                    onClick = {
                        close()
                        vm.selectCat(c)
                    },
                    trailingIcon = { if (c == vm.cat) Icon(Icons.Filled.Check, null) },
                )
            }
        }
        DropChip(
            "↕ " + vm.sort.label.substringBefore(' ').let { if (vm.sort == Sort.REL) "Shoda" else it },
            active = vm.sort != Sort.REL,
            modifier = Modifier.weight(1f),
        ) { close ->
            Sort.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(s.label) },
                    onClick = {
                        close()
                        vm.selectSort(s)
                    },
                    trailingIcon = { if (s == vm.sort) Icon(Icons.Filled.Check, null) },
                )
            }
        }
        if (vm.cat.video) {
            DropChip(
                if (vm.qualities.isEmpty()) "Kvalita" else vm.qualities.joinToString(","),
                active = vm.qualities.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { _ ->
                NameParser.QUALITIES.forEach { q ->
                    DropdownMenuItem(
                        text = { Text(q) },
                        onClick = { vm.toggleQuality(q) },
                        leadingIcon = { Checkbox(checked = q in vm.qualities, onCheckedChange = null) },
                    )
                }
                if (vm.qualities.isNotEmpty()) {
                    DropdownMenuItem(text = { Text("Zrušit filtr") }, onClick = { vm.qualities.toList().forEach { vm.toggleQuality(it) } })
                }
            }
            DropChip(
                if (vm.langs.isEmpty()) "Jazyk" else vm.langs.joinToString(","),
                active = vm.langs.isNotEmpty(),
                modifier = Modifier.weight(0.9f),
            ) { _ ->
                NameParser.LANGS.forEach { l ->
                    DropdownMenuItem(
                        text = { Text(l) },
                        onClick = { vm.toggleLang(l) },
                        leadingIcon = { Checkbox(checked = l in vm.langs, onCheckedChange = null) },
                    )
                }
                if (vm.langs.isNotEmpty()) {
                    DropdownMenuItem(text = { Text("Zrušit filtr") }, onClick = { vm.langs.toList().forEach { vm.toggleLang(it) } })
                }
            }
        }
    }
}

@Composable
fun Results(vm: MainViewModel, onOpen: (Item) -> Unit, onOpenGroup: (TitleGroup) -> Unit) {
    // Výpočty se drží v paměti a přepočítají se jen při změně dat (dřív se opakovaly při každém překreslení).
    val visible by remember(vm) { derivedStateOf { vm.visible() } }
    // Video se seskupí podle titulu – klepnutím nabídka verzí (jazyk, kvalita) jako v Kodi.
    val groups by remember(vm) {
        derivedStateOf {
            if (vm.cat.video && vm.grouped) groupItems(visible, vm.searchedQuery, bySize = vm.cat == Cat.SERIALY) else null
        }
    }
    val groupList = groups
    val grid = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, visible.size) { if (nearEnd) vm.loadMore() }

    if (vm.items.isEmpty() && vm.loading) {
        SkeletonList()
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 340.dp),
        state = grid,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (vm.cat.video && vm.cat != Cat.EROTIKA) {
            items(vm.tvMatches.take(3), key = { "tv_${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { t ->
                FilledTonalButton(
                    onClick = { vm.openShow = SeriesRequest(t.title, null, t.title, t.id) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(16.dp)),
                ) {
                    Text(
                        "📺 Seriál: ${t.title}" + (if (t.year.isNotEmpty()) " (${t.year})" else "") + " – série a díly ›",
                        maxLines = 2,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
        }
        if (vm.total > 0) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val filtered = visible.size != vm.items.size
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Nalezeno ${vm.total} souborů" +
                            (if (filtered) " · po filtru ${visible.size}" else "") +
                            (groupList?.let { " · ${it.size} titulů" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    )
                    if (vm.cat.video) {
                        TextButton(onClick = { vm.grouped = !vm.grouped }) {
                            Text(if (vm.grouped) "Všechny soubory" else "Seskupit tituly")
                        }
                    }
                }
            }
        }
        if (groupList != null) {
            items(groupList, key = { "g_" + it.key }) { g ->
                Box(Modifier.animateItem()) { GroupCard(g) { onOpenGroup(g) } }
            }
        } else {
            items(visible, key = { it.f.ident }) { item ->
                ResultCard(item, vm.isFavorite(item.f.ident), Modifier.animateItem()) { onOpen(item) }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                when {
                    vm.loading -> CircularProgressIndicator()
                    vm.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(vm.error ?: "", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                        FilledTonalButton(onClick = { vm.retry() }) { Text("Zkusit znovu") }
                    }
                    visible.isEmpty() && vm.items.isEmpty() ->
                        EmptyState("🤷", "Nic nenalezeno", "Zkus jiný název nebo jinou kategorii.")
                    visible.isEmpty() ->
                        EmptyState("🧹", "Filtru nic neodpovídá", "Vypni kvalitu nebo jazyk, nebo načti další výsledky.")
                    !vm.endReached -> TextButton(onClick = { vm.loadMore() }) { Text("Načíst další") }
                }
            }
        }
    }
}

@Composable
fun HistoryList(vm: MainViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (vm.history.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionTitle("Poslední hledání", Modifier.weight(1f))
                TextButton(onClick = { vm.clearHistory() }) { Text("Smazat vše") }
            }
            FlowRow(
                Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                vm.history.forEach { h ->
                    AssistChip(
                        onClick = { vm.search(h) },
                        label = { Text(h) },
                        shape = RoundedCornerShape(50),
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Close, "Odebrat",
                                Modifier.size(18.dp).clip(CircleShape).clickable { vm.removeHistory(h) },
                            )
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        EmptyState(
            "🔎",
            if (vm.history.isEmpty()) "Co si pustíme?" else "Hledej dál",
            "Napiš název a potvrď lupou na klávesnici. Kategorie a filtry nahoře výsledky zúží. " +
                "Název můžeš do appky i sdílet z jiné aplikace, třeba z ČSFD.",
        )
    }
}

// ======================= oblíbené =======================
@Composable
private fun MojeSwitch(vm: MainViewModel) {
    val tabs = listOf(TAB_MOJE to "Oblíbené", TAB_HISTORY to "Historie", TAB_FILES to "Soubory")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 10.dp)) {
        tabs.forEachIndexed { i, (id, label) ->
            SegmentedButton(
                selected = vm.tab == id, onClick = { vm.tab = id }, icon = {},
                shape = SegmentedButtonDefaults.itemShape(index = i, count = tabs.size),
            ) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
fun FavoritesScreen(vm: MainViewModel, onTitle: (FavTitle) -> Unit, onOpen: (Item) -> Unit) {
    val titles = FavTitles.list(LocalContext.current).filter { vm.showAdult || !it.adult }
    // Složky: "" = všechny bez složky, vlastní složky podle názvu, ADULT = 🔞 pro dospělé.
    val ADULT = "\u0000adult"
    var folder by rememberSaveable { mutableStateOf("") }
    var newFolder by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (!vm.showAdult && folder == ADULT) folder = ""
    if (folder != "" && folder != ADULT && folder !in vm.folders) folder = ""
    val normal = vm.favorites.filter { !vm.isAdultFavorite(it) }
    val adult = if (vm.showAdult) vm.favorites.filter { vm.isAdultFavorite(it) } else emptyList()
    val list = when (folder) {
        ADULT -> adult
        "" -> normal.filter { it.folder.isEmpty() || it.folder !in vm.folders }
        else -> normal.filter { it.folder == folder }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 340.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Oblíbené", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val chip: @Composable (String, String) -> Unit = { key, label ->
                        FilterChip(
                            selected = folder == key, onClick = { folder = key }, label = { Text(label) },
                            shape = RoundedCornerShape(50), modifier = Modifier.focusRing(RoundedCornerShape(50)),
                        )
                    }
                    chip("", "❤️ Oblíbené (${normal.count { it.folder.isEmpty() || it.folder !in vm.folders }})")
                    vm.folders.forEach { f -> chip(f, "📁 $f (${normal.count { it.folder == f }})") }
                    if (vm.showAdult) chip(ADULT, "🔞 Pro dospělé (${adult.size})")
                    AssistChip(
                        onClick = { newFolder = true }, label = { Text("＋ Nová složka") },
                        shape = RoundedCornerShape(50), modifier = Modifier.focusRing(RoundedCornerShape(50)),
                    )
                }
                if (folder == "" && titles.isNotEmpty()) FavTitlesRow(titles, onTitle)
                if (folder != "" && folder != ADULT) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Smazat složku „$folder“", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if (list.isEmpty() && (folder != "" || titles.isEmpty())) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                when (folder) {
                    ADULT -> EmptyState("🔞", "Složka je prázdná", "Sem se samy řadí oblíbené z kategorie Erotika.")
                    "" -> EmptyState("❤️", "Zatím žádné oblíbené", "V detailu souboru klepni na „Do oblíbených“ a vyber složku.")
                    else -> EmptyState("📁", "Složka je prázdná", "V detailu souboru zvol „Do oblíbených“ a tuhle složku.")
                }
            }
        }
        items(list, key = { it.ident }) { f ->
            val item = remember(f.ident) { Item.of(f) }
            ResultCard(item, fav = false, modifier = Modifier.animateItem()) { onOpen(item) }
        }
    }
    if (newFolder) NewFolderDialog(vm, onDone = { name -> if (name != null) folder = name; newFolder = false })
    if (confirmDelete) {
        AlertDialog(
            modifier = Modifier.tvFocusFrame(),
            onDismissRequest = { confirmDelete = false },
            title = { Text("Smazat složku „$folder“?") },
            text = { Text("Položky ze složky se nesmažou, přesunou se do Oblíbených bez složky.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteFolder(folder)
                    folder = ""
                    confirmDelete = false
                }) { Text("Smazat", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Zrušit") } },
        )
    }
}

@Composable
fun NewFolderDialog(vm: MainViewModel, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = { onDone(null) },
        title = { Text("📁 Nová složka") },
        text = {
            TvOutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text("Název (např. Pohádky, Na víkend)") },
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onDone(vm.addFolder(name)) }) { Text("Vytvořit") }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Zrušit") } },
    )
}

/** Tlačítko oblíbených v detailu: výběr složky při přidání, přesun nebo odebrání. */
@Composable
fun FavoriteButton(vm: MainViewModel, f: WsFile) {
    val current = vm.favoriteFolder(f.ident)
    var newFolder by remember { mutableStateOf(false) }
    val adult = vm.cat == Cat.EROTIKA || NameParser.looksAdult(f.name)
    Box(Modifier.fillMaxWidth()) {
        DropChip(
            if (current == null) "🤍  Do oblíbených" else "❤️  V oblíbených" + if (current.isNotEmpty()) " · 📁 $current" else "",
            active = current != null,
            modifier = Modifier.fillMaxWidth(),
        ) { close ->
            if (adult) {
                DropdownMenuItem(text = { Text("🔞 Pro dospělé") }, onClick = { close(); vm.setFavorite(f, "") })
            } else {
                DropdownMenuItem(
                    text = { Text("❤️ Oblíbené (bez složky)") },
                    onClick = { close(); vm.setFavorite(f, "") },
                    trailingIcon = { if (current == "") Icon(Icons.Filled.Check, null) },
                )
                vm.folders.forEach { name ->
                    DropdownMenuItem(
                        text = { Text("📁 $name") },
                        onClick = { close(); vm.setFavorite(f, name) },
                        trailingIcon = { if (current == name) Icon(Icons.Filled.Check, null) },
                    )
                }
                DropdownMenuItem(text = { Text("＋ Nová složka…") }, onClick = { close(); newFolder = true })
            }
            if (current != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Odebrat z oblíbených", color = MaterialTheme.colorScheme.error) },
                    onClick = { close(); vm.removeFavorite(f.ident) },
                )
            }
        }
    }
    if (newFolder) NewFolderDialog(vm, onDone = { name ->
        if (name != null) vm.setFavorite(f, name)
        newFolder = false
    })
}

// ======================= účet a nastavení =======================
@Composable
fun AccountScreen(vm: MainViewModel) {
    val u = vm.user
    val cs = MaterialTheme.colorScheme
    val name = u?.username?.ifEmpty { null } ?: vm.store.username
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
                .background(cs.surfaceContainerHigh)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(cs.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name.take(1).uppercase().ifEmpty { "?" },
                        style = MaterialTheme.typography.headlineSmall, color = cs.onPrimary, fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(name, style = MaterialTheme.typography.titleLarge, color = cs.onSurface, fontWeight = FontWeight.Bold)
                    val status = when {
                        u == null && vm.userError == null -> "Načítám stav účtu…"
                        u == null -> vm.userError ?: ""
                        u.vip -> {
                            val until = czDate(u.vipUntil)
                            "⭐ VIP: zbývá ${u.daysLeft} ${daysWord(u.daysLeft)}" + if (until.isNotEmpty()) " (do $until)" else ""
                        }
                        else -> "Bez VIP: přehrávání může být pomalé"
                    }
                    Text(status, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        SectionTitle("Vzhled")
        Text("Motiv", style = MaterialTheme.typography.bodyLarge)
        val modes = listOf("Systém", "Světlý", "Tmavý")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            modes.forEachIndexed { i, label ->
                SegmentedButton(
                    selected = vm.themeMode == i,
                    onClick = { vm.setTheme(i) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = modes.size),
                    modifier = Modifier.focusRing(RoundedCornerShape(12.dp)),
                ) { Text(label, maxLines = 1) }
            }
        }
        if (canUseDynamicColor) {
            SettingSwitch("Barvy podle tapety", "Material You: appka převezme barvy z tvé tapety", vm.dynamicColor) {
                vm.setDynamic(it)
            }
        }

        HorizontalDivider()
        SectionTitle("Přehrávání")
        val playerPrefs = LocalContext.current.getSharedPreferences("prehravac", Context.MODE_PRIVATE)
        var autoNext by remember { mutableStateOf(playerPrefs.getBoolean("dalsi_dil", true)) }
        SettingSwitch("Automaticky pouštět další díl", "Po skončení dílu se za 10 sekund spustí následující. Jde přepnout i přímo v přehrávači", autoNext) {
            autoNext = it
            playerPrefs.edit().putBoolean("dalsi_dil", it).apply()
        }
        var confirmSeen by remember { mutableStateOf(false) }
        val seenCtx = LocalContext.current
        OutlinedButton(
            onClick = { if (confirmSeen) Watched.clear(seenCtx); confirmSeen = !confirmSeen },
            modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
        ) { Text(if (confirmSeen) "Opravdu? Stiskni znovu a smaže se vše" else "Vynulovat všechny viděné filmy a díly") }

        HorizontalDivider()
        SectionTitle("Titulky")
        SubtitleSettings()

        HorizontalDivider()
        SectionTitle("Hledání")
        AdultSwitch(vm)
        OutlinedButton(onClick = { vm.clearHistory() }, modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50))) { Text("Smazat historii hledání") }

        HorizontalDivider()
        SectionTitle("Žebříčky (TMDB)")
        Text(
            if (vm.tmdbKey.isBlank()) "API klíč není nastavený, vložíš ho v záložce Žebříčky."
            else "API klíč je uložený ✔ (…${vm.tmdbKey.takeLast(4)})",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (vm.tmdbKey.isNotBlank()) {
            OutlinedButton(onClick = { vm.saveTmdbKey("") }, modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50))) { Text("Změnit nebo odebrat klíč") }
        }

        HorizontalDivider()
        SectionTitle("Titulky (OpenSubtitles)")
        OpenSubtitlesSettings()

        HorizontalDivider()
        SectionTitle("Televize")
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        if (isTvDevice(ctx)) {
            Text(
                "Přijímač pro telefon běží. V telefonu zvol u filmu 📺 a vyber „${tvName(ctx)}“." +
                    localIps().takeIf { it.isNotEmpty() }?.let { "\nIP adresa: ${it.joinToString(", ")}" }.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
            )
            val phones = Pairing.phones(ctx)
            Text(
                if (phones.isEmpty()) "Zatím žádný spárovaný telefon. V telefonu otevři Účet a zvol Spárovat s televizí."
                else "Spárované telefony: ${phones.joinToString(", ")}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (phones.isNotEmpty()) OutlinedButton(onClick = { Pairing.forgetAll(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Zrušit všechna spárování") }
        } else {
            var textDialog by remember { mutableStateOf(false) }
            var syncing by remember { mutableStateOf(false) }
            val saved = TvDiscovery.savedName(ctx)
            Text(
                if (saved.isNotEmpty()) "Naposledy použitá: $saved" else "Zatím žádná. Appka televizi najde sama v domácí síti.",
                style = MaterialTheme.typography.bodyMedium,
            )
            FilledTonalButton(onClick = {
                scope.launch {
                    val t = TvLink.target(ctx)
                    if (t == null) Toast.makeText(ctx, "Televizi s PvS Cinema jsem v síti nenašel. Je zapnutá?", Toast.LENGTH_LONG).show()
                    else if (TvLink.call(t, "/status", ask = true)?.optBoolean("ok") == true) {
                        Pairing.setPaired(ctx)
                        Sync.withTv(ctx, t)
                        Toast.makeText(ctx, "S televizí ${t.name} je telefon spárovaný ✔", Toast.LENGTH_SHORT).show()
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("🔗 Spárovat s televizí") }
            var share by remember { mutableStateOf(Sync.enabled(ctx)) }
            SettingSwitch(
                "Společné s televizí", "Viděné, oblíbené a rozkoukané budou stejné tady i v televizi. Každý další telefon se zapnutým sdílením je uvidí taky.", share,
            ) { share = it; Sync.setEnabled(ctx, it) }
            FilledTonalButton(onClick = { textDialog = true }, modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50))) {
                Text("⌨️ Napsat text do televize")
            }
            FilledTonalButton(
                enabled = !syncing,
                onClick = {
                    syncing = true
                    scope.launch {
                        val msg = syncSettingsToTv(ctx, vm)
                        syncing = false
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
            ) { Text(if (syncing) "Posílám…" else "🔄 Poslat nastavení do televize") }
            Text(
                "Pošle přihlášení k Webshare, klíč pro žebříčky, vzhled a nastavení titulků – v televizi pak nic nevyplňuješ.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            if (textDialog) SendTextDialog { textDialog = false }
        }

        HorizontalDivider()
        SectionTitle("Přístup do appky")
        val code = remember { Access.deviceCode(ctx) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Kód tohoto zařízení", style = MaterialTheme.typography.bodyMedium)
                Text(
                    code, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = cs.primary,
                )
            }
            TextButton(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("kód", code))
                Toast.makeText(ctx, "Kód $code zkopírován", Toast.LENGTH_SHORT).show()
            }) { Text("Kopírovat") }
        }
        Text(
            when {
                !Access.enabled -> "Kontrola přístupu je zatím vypnutá – appka funguje všude."
                Access.myName != null -> "✔ Povoleno jako „${Access.myName}“"
                else -> "Toto zařízení není v seznamu povolených."
            },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
        if (Access.server.isNotEmpty() && (Access.myName == "správce" || Storage(ctx).adminKey.isNotEmpty())) {
            AdminRequests()
        }

        HorizontalDivider()
        SectionTitle("Aktualizace")
        Text("Nainstalovaná verze: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        FilledTonalButton(
            enabled = !Updater.checking && !Updater.downloading,
            onClick = {
                scope.launch {
                    if (Updater.check()) Updater.downloadAndInstall(ctx)
                    else Toast.makeText(ctx, "Máš nejnovější verzi ${BuildConfig.VERSION_NAME} ✔", Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
        ) { Text(if (Updater.checking) "Kontroluji…" else if (Updater.downloading) "Stahuji…" else "⬇️ Zkontrolovat a aktualizovat") }
        if (!isTvDevice(ctx)) {
            var tvUpdating by remember { mutableStateOf(false) }
            FilledTonalButton(
                enabled = !tvUpdating,
                onClick = {
                    tvUpdating = true
                    scope.launch {
                        val t = TvLink.target(ctx)
                        val ok = t != null && TvLink.post(t, "/update", org.json.JSONObject())
                        tvUpdating = false
                        Toast.makeText(
                            ctx,
                            if (ok) "Televize ${t?.name ?: ""} stahuje novou verzi – potvrď na ní ovladačem Instalovat."
                            else if (t == null) "Televizi s PvS Cinema jsem v síti nenašel."
                            else "Televize neodpověděla.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
            ) { Text(if (tvUpdating) "Posílám…" else "📺 Aktualizovat i televizi") }
        }

        HorizontalDivider()
        SectionTitle("Účet")
        FilledTonalButton(onClick = { vm.refreshUser() }, modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50))) { Text("Obnovit stav účtu") }
        Button(
            onClick = { vm.logout() },
            colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError),
            modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
        ) { Text("Odhlásit") }

        Text(
            "PvS Cinema ${BuildConfig.VERSION_NAME}\n" +
                "Tip: v přehrávači táhni prstem nahoru a dolů vlevo pro jas, vpravo pro hlasitost. " +
                "Když video nemá zvuk (DTS), vyber jinou stopu v „Zvuk“, nebo použij „Jiný přehrávač“.",
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
    }
}

@Composable
fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).focusRing(MaterialTheme.shapes.small).clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ======================= detail souboru =======================
@Composable
fun DetailSheet(vm: MainViewModel, item: Item, onPlayed: () -> Unit = {}, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var castMedia by remember { mutableStateOf<CastMedia?>(null) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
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
                    "tv" -> {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        val start = ctx.getSharedPreferences("pozice", Context.MODE_PRIVATE).getLong(item.f.ident, 0L)
                        val ep = item.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""
                        val media = CastMedia(
                            url = link, title = item.title + ep, img = item.f.img,
                            mime = Cast.mimeFor(item.f.type, item.isAudio), startMs = start, isAudio = item.isAudio,
                            ident = item.f.ident, name = item.f.name, type = item.f.type, size = item.f.size,
                            adult = vm.cat == Cat.EROTIKA || item.f.adult || NameParser.looksAdult(item.f.name),
                        )
                        if (!Cast.playOnConnected(media)) castMedia = media
                    }
                    "play" -> {
                        val ep = item.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""
                        ctx.startActivity(
                            playerIntent(ctx, item, link, item.title + ep, vm.cat == Cat.EROTIKA || item.f.adult)
                        )
                        onPlayed()
                    }
                    "other" -> {
                        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(link), mimeFor(item))
                            .putExtra("title", item.title)
                        ctx.startActivity(Intent.createChooser(view, "Otevřít v aplikaci"))
                    }
                    "download" -> {
                        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        val req = DownloadManager.Request(Uri.parse(link))
                            .setTitle(item.f.name)
                            .setDescription("PvS Cinema")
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
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item.f.img.isNotEmpty()) {
                AsyncImage(
                    model = item.f.img, contentDescription = null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp))
                        .background(Color.Black),
                )
            } else {
                Thumb(item, Modifier.fillMaxWidth().aspectRatio(16f / 7f), big = true)
            }
            Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(item.f.name, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            ItemTags(item, showQuality = true)
            if (item.isVideo) WatchedToggle(listOf(item))

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoTile("Velikost", humanSize(item.f.size))
                InfoTile("Formát", item.f.type.uppercase().ifEmpty { "?" })
                info?.let { fi ->
                    if (fi.width > 0 && fi.height > 0) InfoTile("Obraz", "${fi.width}×${fi.height}")
                    if (fi.length > 0) InfoTile("Délka", hms(fi.length.toLong()))
                }
                ratingPct(item.f)?.let { InfoTile("Hodnocení", "★ $it %  (${item.f.positive + item.f.negative})") }
            }
            info?.audio?.takeIf { it.isNotEmpty() }?.let { tracks ->
                SectionTitle("Zvukové stopy")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tracks.forEach { a ->
                        val l = langName(a.lang)
                        Tag(
                            listOf(l, channelsText(a.channels), a.format).filter { it.isNotEmpty() }.joinToString(" · "),
                            langColor(l),
                        )
                    }
                }
            }
            if (info?.available == false) {
                Text("⚠️ Webshare hlásí, že soubor teď není dostupný.", color = cs.error)
            }
            if (item.f.password) {
                Text("🔒 Soubor je zaheslovaný, appka ho otevřít neumí.", color = cs.error)
            }
            msg?.let { Text(it, color = cs.error) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            val enabled = !busy && !item.f.password
            if (item.isVideo || item.isAudio) {
                Button(
                    onClick = { act("play") }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Přehrát", style = MaterialTheme.typography.titleMedium)
                }
            }
            if ((item.isVideo || item.isAudio) && !isTvDevice(ctx)) {
                FilledTonalButton(
                    onClick = { act("tv") }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(if (Cast.connected) "📺  Pustit na ${Cast.deviceName}" else "📺  Pustit na televizi")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { act("other") }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(if (item.isVideo || item.isAudio) "Jiný přehrávač" else "Otevřít")
                }
                FilledTonalButton(onClick = { act("download") }, enabled = enabled, modifier = Modifier.weight(1f)) {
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
            FavoriteButton(vm, item.f)
        }
    }
    castMedia?.let { m -> CastPicker(m) { castMedia = null } }
}


/** Velikost a pozadí titulků (platí pro přehrávač v telefonu i v televizi). */
@Composable
fun SubtitleSettings() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("prehravac", Context.MODE_PRIVATE) }
    var size by remember { mutableStateOf(prefs.getFloat("velikost_titulku", 1.0f)) }
    var bg by remember { mutableStateOf(prefs.getBoolean("pozadi_titulku", false)) }
    Text("Velikost titulků", style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PlayerActivity.SUB_SIZES.forEach { (label, v) ->
            FilterChip(
                selected = size == v,
                onClick = {
                    size = v
                    prefs.edit().putFloat("velikost_titulku", v).apply()
                },
                label = { Text(label) },
                shape = RoundedCornerShape(50),
                modifier = Modifier.focusRing(RoundedCornerShape(50)),
            )
        }
    }
    // Náhled
    Box(
        Modifier.fillMaxWidth().height(96.dp).clip(MaterialTheme.shapes.medium)
            .background(Brush.verticalGradient(listOf(Color(0xFF2B3A55), Color(0xFF0B0F1A)))),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            "Ukázka titulků – takhle budou vypadat",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (15 * size).sp,
            textAlign = TextAlign.Center,
            style = if (bg) MaterialTheme.typography.bodyLarge
            else MaterialTheme.typography.bodyLarge.copy(
                shadow = androidx.compose.ui.graphics.Shadow(Color.Black, blurRadius = 6f)
            ),
            modifier = Modifier.padding(10.dp)
                .then(if (bg) Modifier.background(Color.Black.copy(alpha = 0.66f)).padding(horizontal = 6.dp) else Modifier),
        )
    }
    SettingSwitch("Tmavé pozadí pod titulky", "Lépe čitelné na světlém obraze", bg) {
        bg = it
        prefs.edit().putBoolean("pozadi_titulku", it).apply()
    }
    Text(
        "Změna se projeví při dalším spuštění videa. Do televize ji dostaneš tlačítkem Poslat nastavení do televize.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
