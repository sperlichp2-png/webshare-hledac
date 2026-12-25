package cz.sperlich.webshare

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Stránky nastavení. group = nadpis skupiny v menu. */
enum class Page(val title: String, val group: String) {
    PROFILY("Profily", "Sledování"),
    PREHRAVANI("Přehrávání", "Sledování"),
    TITULKY("Titulky", "Sledování"),
    HISTORIE("Historie a viděné", "Sledování"),
    TELEVIZE("Televize", "Zařízení"),
    VZHLED("Vzhled", "Zařízení"),
    DOSPELI("Obsah 18+", "Zařízení"),
    ZEBRICKY("Žebříčky a plakáty", "Aplikace"),
    PRISTUP("Přístup do aplikace", "Aplikace"),
    AKTUALIZACE("Aktualizace", "Aplikace"),
    ZALOHA("Záloha", "Aplikace"),
    NAPOVEDA("Nápověda", "Aplikace"),
    UCET("Účet Webshare", ""),
}

@Composable
private fun Page.painter() = when (this) {
    Page.TITULKY -> painterResource(R.drawable.ic_titulky)
    Page.TELEVIZE -> painterResource(R.drawable.ic_tv)
    Page.VZHLED -> painterResource(R.drawable.ic_vzhled)
    Page.HISTORIE -> painterResource(R.drawable.ic_historie)
    else -> rememberVectorPainter(
        when (this) {
            Page.PREHRAVANI -> Icons.Filled.PlayArrow
            Page.PROFILY -> Icons.Filled.Person
            Page.DOSPELI -> Icons.Filled.Face
            Page.ZEBRICKY -> Icons.Filled.Star
            Page.PRISTUP -> Icons.Filled.Lock
            Page.AKTUALIZACE -> Icons.Filled.Refresh
            Page.ZALOHA -> Icons.Filled.Share
            else -> Icons.Filled.Info
        } as ImageVector
    )
}

private val THEMES = listOf("Podle systému", "Světlý", "Tmavý")
private fun isAdmin(ctx: Context) = Access.server.isNotEmpty() && (Access.myName == "správce" || Storage(ctx).adminKey.isNotEmpty())

/** Krátký stav pod názvem položky, ať je vidět bez otevírání. */
private fun summary(p: Page, vm: MainViewModel, ctx: Context, tv: Boolean): String = when (p) {
    Page.PROFILY -> if (Profile.kidsUsed(ctx)) "Dospělí a Děti" else "Vlastní obrazovka pro děti"
    Page.PREHRAVANI -> NextMode.get(ctx).note
    Page.TITULKY -> if (vm.store.osKey.isNotEmpty()) "Velikost, pozadí, OpenSubtitles zapnuté" else "Velikost, pozadí, hledání titulků"
    Page.HISTORIE -> "Hledání: ${vm.history.size}, sledování: ${WatchHistory.list(ctx).size}"
    Page.TELEVIZE -> when {
        tv -> Pairing.phones(ctx).size.let { if (it == 0) "Žádný spárovaný telefon" else "Spárované telefony: $it" }
        Pairing.paired(ctx) -> "Spárováno" + TvDiscovery.savedName(ctx).let { if (it.isEmpty()) "" else ": $it" }
        else -> "Zatím nespárováno"
    }
    Page.VZHLED -> if (vm.dynamicColor && canUseDynamicColor) "${THEMES[vm.themeMode]}, barvy podle tapety" else THEMES[vm.themeMode]
    Page.DOSPELI -> if (vm.showAdult) "Odemčeno" else if (vm.store.pinHash.isNotEmpty()) "Zamčeno PINem" else "Skryto"
    Page.ZEBRICKY -> if (vm.tmdbKey.isBlank()) "Chybí klíč TMDB" else "Klíč TMDB uložený"
    Page.PRISTUP -> when {
        Access.pendingCount > 0 -> "Čekající žádosti: ${Access.pendingCount}"
        isAdmin(ctx) -> "Žádosti a povolená zařízení"
        else -> "Kód tohoto zařízení"
    }
    Page.AKTUALIZACE -> Updater.newVersion?.let { "Je tu nová verze $it" } ?: "Verze ${BuildConfig.VERSION_NAME}"
    Page.ZALOHA -> "Oblíbené, historie a nastavení do souboru"
    Page.NAPOVEDA -> "Ovládání přehrávače a zvuk"
    Page.UCET -> ""
}

private fun needsAttention(p: Page, vm: MainViewModel) = when (p) {
    Page.PRISTUP -> Access.pendingCount > 0
    Page.AKTUALIZACE -> Updater.newVersion != null
    Page.ZEBRICKY -> vm.tmdbKey.isBlank()
    else -> false
}

@Composable
fun AccountScreen(vm: MainViewModel) {
    val conf = LocalConfiguration.current
    val wide = conf.screenWidthDp >= 840
    val page = vm.accountPage
    if (wide) {
        // Televize a tablet: vlevo menu, vpravo rovnou otevřená stránka.
        Row(Modifier.fillMaxSize()) {
            AccountMenu(vm, page ?: Page.PREHRAVANI, Modifier.width(320.dp))
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            AccountPage(vm, page ?: Page.PREHRAVANI, null, Modifier.weight(1f))
        }
    } else if (page == null) AccountMenu(vm, null, Modifier.fillMaxWidth())
    else {
        BackHandler { vm.accountPage = null }
        AccountPage(vm, page, { vm.accountPage = null }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun AccountMenu(vm: MainViewModel, selected: Page?, modifier: Modifier) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val tv = remember { isTvDevice(ctx) }
    val u = vm.user
    val name = u?.username?.ifEmpty { null } ?: vm.store.username
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            onClick = { vm.accountPage = Page.UCET }, shape = RoundedCornerShape(14.dp),
            color = if (selected == Page.UCET) cs.surfaceContainerHighest else cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).clip(CircleShape).background(cs.primary), contentAlignment = Alignment.Center) {
                    Text(name.take(1).uppercase().ifEmpty { "?" }, style = MaterialTheme.typography.titleLarge, color = cs.onPrimary, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(name.ifEmpty { "Webshare" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(vipText(vm), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        Page.entries.filter { it.group.isNotEmpty() }.groupBy { it.group }.forEach { (group, pages) ->
            Text(
                group, style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 2.dp),
            )
            Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerLow) {
                Column {
                    pages.forEach { p ->
                        Surface(
                            onClick = { vm.accountPage = p }, shape = RoundedCornerShape(14.dp),
                            color = if (p == selected) cs.surfaceContainerHighest else cs.surfaceContainerLow,
                        ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(p.painter(), null, Modifier.size(24.dp), tint = cs.primary)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        summary(p, vm, ctx, tv), style = MaterialTheme.typography.bodySmall,
                                        color = if (needsAttention(p, vm)) cs.primary else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (needsAttention(p, vm)) Box(Modifier.size(9.dp).clip(CircleShape).background(cs.primary))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun vipText(vm: MainViewModel): String {
    val u = vm.user
    return when {
        u == null && vm.userError == null -> "Načítám stav účtu…"
        u == null -> vm.userError ?: ""
        u.vip -> "VIP: zbývá ${u.daysLeft} ${daysWord(u.daysLeft)}" + czDate(u.vipUntil).let { if (it.isNotEmpty()) " (do $it)" else "" }
        else -> "Bez VIP může být přehrávání pomalé"
    }
}

@Composable
private fun AccountPage(vm: MainViewModel, page: Page, onBack: (() -> Unit)?, modifier: Modifier) = key(page) {
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zpět do nastavení") }
            Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        }
        Column(Modifier.widthIn(max = 640.dp).padding(top = 8.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (page) {
                Page.PROFILY -> {
                    Note("Děti mají vlastní obrazovku s pohádkami, vlastní rozkoukané, historii i oblíbené. Přepíná se jedním klepnutím tam i zpět. Obsah 18+ zůstává zamčený svým PINem.")
                    AmberButton("Přepnout na děti", false, Modifier.fillMaxWidth(), icon = false) { vm.switchProfile(Profile.DETI) }
                    Heading("Co děti uvidí")
                    Note("České pohádky, dětské seriály a animované filmy vhodné pro děti podle databáze TMDB. Ta se může splést, proto si výběr občas projdi.")
                    Note("Cokoli dalšího jim přidáš u filmu nebo seriálu tlačítkem „Přidat dětem“. Rozkoukané jim přesuneš na domovské obrazovce přes „Upravit“.")
                }
                Page.PREHRAVANI -> PlaybackPage()
                Page.TITULKY -> {
                    SubtitleSettings()
                    Heading("Hledání titulků")
                    OpenSubtitlesSettings()
                }
                Page.HISTORIE -> HistoryPage(vm)
                Page.TELEVIZE -> TvPage(vm)
                Page.VZHLED -> LookPage(vm)
                Page.DOSPELI -> {
                    AdultSwitch(vm)
                    Note("Nic z 18+ se nezapisuje do historie, rozkoukaných ani viděných. Neuloží se ani běžný film, který pustíš při odemčeném 18+.")
                }
                Page.ZEBRICKY -> {
                    Note(
                        if (vm.tmdbKey.isBlank()) "Žebříčky, plakáty a obrázky dílů potřebují klíč TMDB. Vložíš ho v záložce Žebříčky."
                        else "Klíč TMDB je uložený (končí na ${vm.tmdbKey.takeLast(4)})."
                    )
                    if (vm.tmdbKey.isBlank()) PlainButton("Otevřít Žebříčky", Modifier.fillMaxWidth()) { vm.tab = TAB_CHARTS }
                    else ConfirmButton("Odebrat klíč", "Odebrat klíč TMDB?", "Zmizí plakáty, žebříčky i obrázky dílů, dokud nevložíš jiný.") { vm.saveTmdbKey("") }
                }
                Page.PRISTUP -> AccessPage()
                Page.AKTUALIZACE -> UpdatePage()
                Page.ZALOHA -> BackupPage()
                Page.NAPOVEDA -> {
                    Heading("V telefonu")
                    Note("Táhni prstem nahoru a dolů: vlevo měníš jas, vpravo hlasitost.")
                    Heading("Na televizi")
                    Note("Šipky vlevo a vpravo přetáčejí, víc stisků za sebou skáče rychleji. OK ukáže ovládání, Zpět ho schová.")
                    Heading("Video nemá zvuk")
                    Note("V přehrávači otevři Zvuk a vyber jinou stopu. Když to nepomůže, v detailu souboru zvol „Jiný přehrávač“.")
                    Heading("Hledání z jiné aplikace")
                    Note("Název filmu můžeš do PvS Cinema sdílet, třeba z ČSFD. Rovnou se vyhledá.")
                }
                Page.UCET -> {
                    Note("Přihlášeno jako ${vm.store.username}\n${vipText(vm)}")
                    PlainButton("Obnovit stav účtu", Modifier.fillMaxWidth()) { vm.refreshUser() }
                    ConfirmButton("Odhlásit", "Odhlásit z Webshare?", "Oblíbené a historie v zařízení zůstanou.") {
                        vm.accountPage = null
                        vm.logout()
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Mazání vždy s potvrzením. */
@Composable
private fun ConfirmButton(label: String, question: String, detail: String, onYes: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    PlainButton(label, Modifier.fillMaxWidth()) { ask = true }
    val safe = remember { FocusRequester() }
    if (ask) FocusFirst(safe, Unit)
    if (ask) AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = { ask = false },
        title = { Text(question) }, text = { Text(detail) },
        confirmButton = { TextButton(onClick = { ask = false; onYes() }) { Text(label, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { ask = false }, modifier = Modifier.focusRequester(safe)) { Text("Zrušit") } },
    )
}

@Composable
private fun PlaybackPage() {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(NextMode.get(ctx)) }
    Heading("Po skončení dílu")
    NextMode.entries.forEach { m ->
        Surface(
            onClick = { mode = m; NextMode.set(ctx, m) }, shape = RoundedCornerShape(12.dp),
            color = if (m == mode) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(selected = m == mode, onClick = null)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(m.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(m.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    Note("Jde přepnout i přímo v přehrávači tlačítkem „Další“.")
    Note("Zvuk, jas, otáčení a vyplnění obrazu nastavíš přímo při sledování tlačítky dole v přehrávači.")
}

@Composable
private fun HistoryPage(vm: MainViewModel) {
    val ctx = LocalContext.current
    PlainButton("Otevřít historii sledování", Modifier.fillMaxWidth()) { vm.tab = TAB_HISTORY }
    Heading("Smazat")
    ConfirmButton("Smazat historii sledování", "Smazat historii sledování?", "Rozkoukané a označení „Viděno“ zůstanou.") { WatchHistory.clear(ctx) }
    ConfirmButton("Smazat historii hledání", "Smazat historii hledání?", "Všechna uložená hledání se odstraní.") { vm.clearHistory() }
    ConfirmButton("Vynulovat viděné", "Vynulovat všechny viděné filmy a díly?", "Zmizí všechny štítky „Viděno“. Jednu sérii vynuluješ přímo u seriálu.") { Watched.clear(ctx) }
}

@Composable
private fun LookPage(vm: MainViewModel) {
    val labels = listOf("Systém", "Světlý", "Tmavý")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = vm.themeMode == i, onClick = { vm.setTheme(i) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = labels.size),
            ) { Text(label, maxLines = 1) }
        }
    }
    if (canUseDynamicColor) SettingSwitch("Barvy podle tapety", "Aplikace převezme barvy z tapety telefonu", vm.dynamicColor) { vm.setDynamic(it) }
}

@Composable
private fun TvPage(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
    if (isTvDevice(ctx)) {
        val phones = Pairing.phones(ctx)
        Heading(tvName(ctx))
        localIps().takeIf { it.isNotEmpty() }?.let { Note("IP adresa: ${it.joinToString(", ")}") }
        Heading("Spárované telefony")
        if (phones.isEmpty()) Note("Zatím žádný. V telefonu otevři Účet, Televize a zvol „Spárovat s televizí“.")
        else {
            Note(phones.joinToString("\n"))
            ConfirmButton("Zrušit všechna spárování", "Zrušit všechna spárování?", "Telefony pak musí znovu opsat kód.") { Pairing.forgetAll(ctx) }
        }
        ShareSwitch(ctx)
        if (WatchNext.supported(ctx)) {
            var home by remember { mutableStateOf(WatchNext.enabled(ctx)) }
            SettingSwitch("Pokračovat z plochy televize", "Rozkoukané se ukážou v řadě „Pokračovat ve sledování“ na hlavní obrazovce televize", home) { home = it; WatchNext.setEnabled(ctx, it) }
        }
        return
    }
    var text by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf("") }
    val paired = Pairing.paired(ctx)
    val pair: () -> Unit = {
        busy = "par"
        scope.launch {
            val t = TvLink.target(ctx)
            if (t == null) toast("Televizi s PvS Cinema jsem v síti nenašel. Je zapnutá?")
            else if (TvLink.call(t, "/status", ask = true)?.optBoolean("ok") == true) {
                Pairing.setPaired(ctx)
                Sync.withTv(ctx, t)
                toast("S televizí ${t.name} je telefon spárovaný")
            }
            busy = ""
        }
    }
    if (!paired) {
        Note("Spárování stačí udělat jednou. Televize ukáže kód a ty ho opíšeš do telefonu.")
        AmberButton("Spárovat s televizí", busy == "par", Modifier.fillMaxWidth(), icon = false, onClick = pair)
    } else Note("Spárováno" + TvDiscovery.savedName(ctx).let { if (it.isEmpty()) "." else " s televizí $it." })
    ShareSwitch(ctx)
    Heading("Poslat do televize")
    PlainButton("Napsat text", Modifier.fillMaxWidth()) { text = true }
    PlainButton(if (busy == "nast") "Posílám…" else "Přihlášení a nastavení", Modifier.fillMaxWidth()) {
        if (busy.isEmpty()) {
            busy = "nast"
            scope.launch {
                toast(syncSettingsToTv(ctx, vm))
                busy = ""
            }
        }
    }
    Note("Pošle přihlášení k Webshare, klíče, vzhled, titulky a PIN pro 18+. Na televizi pak nic nevyplňuješ.")
    if (paired) PlainButton("Zkontrolovat spárování", Modifier.fillMaxWidth(), onClick = pair)
    if (text) SendTextDialog { text = false }
}

@Composable
private fun ShareSwitch(ctx: Context) {
    var share by remember { mutableStateOf(Sync.enabled(ctx)) }
    SettingSwitch(
        "Společné seznamy", "Oblíbené, rozkoukané, viděné a historie budou stejné v telefonu i na televizi, i v dalších telefonech se zapnutým sdílením.", share,
    ) { share = it; Sync.setEnabled(ctx, it) }
}

@Composable
private fun AccessPage() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val code = remember { Access.deviceCode(ctx) }
    Note("Kód tohoto zařízení")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(code, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = cs.primary, modifier = Modifier.weight(1f))
        TextButton(onClick = {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("kód", code))
            Toast.makeText(ctx, "Kód $code zkopírován", Toast.LENGTH_SHORT).show()
        }) { Text("Kopírovat") }
    }
    Note(
        when {
            !Access.enabled -> "Kontrola přístupu je vypnutá, aplikace funguje všude."
            Access.myName != null -> "Povoleno jako „${Access.myName}“"
            else -> "Toto zařízení není v seznamu povolených."
        }
    )
    if (isAdmin(ctx)) {
        Heading("Správa zařízení")
        AdminRequests()
    }
}

@Composable
private fun UpdatePage() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tvBusy by remember { mutableStateOf(false) }
    Note("Nainstalovaná verze: ${BuildConfig.VERSION_NAME}" + (Updater.newVersion?.let { "\nNová verze: $it" } ?: ""))
    val update: () -> Unit = {
        if (!Updater.checking && !Updater.downloading) scope.launch {
            if (Updater.check()) Updater.downloadAndInstall(ctx)
            else Toast.makeText(ctx, "Máš nejnovější verzi ${BuildConfig.VERSION_NAME}", Toast.LENGTH_SHORT).show()
        }
    }
    val label = if (Updater.checking) "Kontroluji…" else if (Updater.downloading) "Stahuji…" else if (Updater.newVersion != null) "Aktualizovat" else "Zkontrolovat aktualizaci"
    if (Updater.newVersion != null) AmberButton(label, Updater.downloading, Modifier.fillMaxWidth(), icon = false, onClick = update)
    else PlainButton(label, Modifier.fillMaxWidth(), onClick = update)
    if (!isTvDevice(ctx)) PlainButton(if (tvBusy) "Posílám…" else "Aktualizovat i televizi", Modifier.fillMaxWidth()) {
        if (!tvBusy) {
            tvBusy = true
            scope.launch {
                val t = TvLink.target(ctx)
                val ok = t != null && TvLink.post(t, "/update", org.json.JSONObject())
                tvBusy = false
                Toast.makeText(
                    ctx,
                    if (ok) "Televize ${t?.name ?: ""} stahuje novou verzi, potvrď na ní ovladačem Instalovat."
                    else if (t == null) "Televizi s PvS Cinema jsem v síti nenašel." else "Televize neodpověděla.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}
