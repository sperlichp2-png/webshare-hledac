package cz.sperlich.webshare

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Procházení disku; drží se ve ViewModelu, takže po návratu z přehrávače jsi ve stejné složce. */
class DiskBrowser(private val scope: CoroutineScope) {
    var disk by mutableStateOf<Disk?>(null)
        private set
    var dir by mutableStateOf("")
        private set
    var files by mutableStateOf<List<DiskFile>?>(null)
        private set
    var error by mutableStateOf<DiskException?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var sort by mutableStateOf("name")
    private var root = ""
    private var job: Job? = null

    fun open(ctx: Context, d: Disk) {
        disk = d
        dir = ""
        root = ""
        load(ctx) { Disks.home(ctx, d).also { root = it } }
    }

    fun go(ctx: Context, to: String) = load(ctx) { to }
    fun reload(ctx: Context) = disk?.let { d -> if (dir.isEmpty()) open(ctx, d) else go(ctx, dir) }

    /** O úroveň výš; z výchozí složky zpět na seznam disků. */
    fun up(ctx: Context) {
        if (dir.isEmpty() || dir == root || dir == "/") close() else go(ctx, WsPath.parent(dir))
    }

    fun close() {
        job?.cancel()
        disk = null
        files = null
        error = null
        busy = false
    }

    private fun load(ctx: Context, where: () -> String) {
        val d = disk ?: return
        job?.cancel()
        files = null
        error = null
        busy = true
        job = scope.launch {
            try {
                val (p, l) = withContext(Dispatchers.IO) { where().let { it to Disks.files(ctx, d, it) } }
                dir = p
                files = l
            } catch (e: DiskException) {
                error = e
            }
            busy = false
        }
    }

    fun act(ctx: Context, done: String, work: (Disk) -> Unit) {
        val d = disk ?: return
        scope.launch {
            val msg = try { withContext(Dispatchers.IO) { work(d) }; done } catch (e: DiskException) { e.message }
            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            reload(ctx)
        }
    }
}

/** Složky první; názvy tak, jak jdou čísla za sebou (2 před 10). */
fun sortDisk(l: List<DiskFile>, by: String): List<DiskFile> {
    fun key(s: String) = Regex("\\d+").replace(NameParser.stripDiacritics(s).lowercase()) { it.value.padStart(8, '0') }
    val c = compareBy<DiskFile> { !it.folder }
    return l.sortedWith(when (by) { "created" -> c.thenByDescending { it.time }; "size" -> c.thenByDescending { it.size }; else -> c.thenBy { key(it.name) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisksScreen(vm: MainViewModel, onPlace: (Int) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val b = vm.disks
    val disk = b.disk
    val tv = isTvDevice(ctx)
    var edit by remember { mutableStateOf<Disk?>(null) }
    var add by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Disk?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<DiskFile?>(null) }
    var delete by remember { mutableStateOf<DiskFile?>(null) }
    var find by remember(b.dir) { mutableStateOf("") }
    var cast by remember { mutableStateOf<CastMedia?>(null) }
    cast?.let { m -> CastPicker(m) { cast = null } }
    BackHandler(enabled = disk != null) { b.up(ctx) }

    fun play(f: DiskFile, onTv: Boolean) {
        val it = Disks.item(disk ?: return, f)
        if (!it.isVideo && !it.isAudio) {
            Toast.makeText(ctx, "Tenhle typ souboru appka neotevře.", Toast.LENGTH_SHORT).show()
            return
        }
        val ep = it.episode?.let { e -> " S%02dE%02d".format(e.first, e.second) } ?: ""
        val pos = Profile.positions(ctx).getLong(it.f.ident, 0L)
        val w = Watch(it.f.ident, it.f.name, it.title.ifBlank { f.name } + ep, "", it.f.type, it.f.size, pos, 0L, 0L)
        if (pos > 0) vm.askResume(w, onTv, exact = true) else scope.launch { cast = playWatch(ctx, vm, w, onTv) }
    }

    val list = Disks.list(ctx)
    val all = b.files.orEmpty()
    val q = normTitle(find)
    val shown = remember(all, b.sort, q) { sortDisk(if (q.isEmpty()) all else all.filter { q in normTitle(it.name) }, b.sort) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "hlavicka") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Moje soubory", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                PlaceSwitch(2, onPlace)
                if (disk == null) PlainButton("＋ Přidat disk") { add = true }
                else {
                    FlowRow(verticalArrangement = Arrangement.Center) {
                        TextButton(onClick = { b.close() }) { Text("Disky") }
                        Text("›", Modifier.align(Alignment.CenterVertically), color = cs.onSurfaceVariant)
                        val parts = WsPath.parts(b.dir)
                        TextButton(onClick = { b.open(ctx, disk) }) { Text(disk.label, fontWeight = FontWeight.Bold) }
                        parts.forEachIndexed { i, p ->
                            Text("›", Modifier.align(Alignment.CenterVertically), color = cs.onSurfaceVariant)
                            TextButton(onClick = { if (i < parts.size - 1) b.go(ctx, "/" + parts.take(i + 1).joinToString("/")) }) { Text(p, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    if (b.files != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val sorts = listOf("name" to "Název", "created" to "Nejnovější", "size" to "Největší")
                        PlainButton("Řadit: " + sorts.first { it.first == b.sort }.second) { b.sort = sorts[(sorts.indexOfFirst { it.first == b.sort } + 1) % 3].first }
                        PlainButton("＋ Nová složka") { newFolder = true }
                    }
                    if (all.size > 12 || find.isNotEmpty()) TvOutlinedTextField(
                        value = find, onValueChange = { find = it }, singleLine = true, label = { Text("Hledat v této složce") }, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        when {
            disk == null && list.isEmpty() -> item(key = "zadny") {
                EmptyState("🗄️", "Připoj si vlastní disk", if (tv) "Nejsnazší je přidat disk v telefonu a poslat ho sem: Účet, Televize, Poslat nastavení do televize." else "NAS nebo počítač v domácí síti přes SFTP. Filmy z něj pustíš rovnou, bez stahování.")
            }
            disk == null -> items(list, key = { it.id }) { d ->
                var open by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(onClick = { b.open(ctx, d) }, shape = RoundedCornerShape(12.dp), color = cs.surfaceContainerLow, modifier = Modifier.weight(1f)) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("🗄️", fontSize = 24.sp)
                            Column(Modifier.padding(start = 14.dp)) {
                                Text(d.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("${d.user}@${d.host}" + (if (d.port != 22) ":${d.port}" else "") + if (d.dir.isNotBlank()) " · ${d.dir}" else "", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Možnosti") }
                        DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = open, onDismissRequest = { open = false }) {
                            DropdownMenuItem(text = { Text("Upravit") }, onClick = { open = false; edit = d })
                            DropdownMenuItem(text = { Text("Odebrat", color = cs.error) }, onClick = { open = false; remove = d })
                        }
                    }
                }
            }
            b.error != null -> item(key = "chyba") {
                val e = b.error!!
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(e.message.orEmpty(), color = cs.error)
                    PlainButton("Zkusit znovu") { b.reload(ctx) }
                    if (e.changedKey) PlainButton("Disk jsem přeinstaloval, důvěřovat") { scope.launch { withContext(Dispatchers.IO) { Disks.trustAgain(ctx, disk!!) }; b.reload(ctx) } }
                }
            }
            b.files == null -> item(key = "nacitam") { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            all.isEmpty() -> item(key = "nic") { EmptyState("📂", "Prázdná složka", "") }
            shown.isEmpty() -> item(key = "nenalezeno") { Text("Nic takového v této složce není.", color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            else -> items(shown, key = { it.path }) { f ->
                val e = remember(f) { Entry(f.path, f.name, f.folder, if (f.folder) null else Disks.item(disk!!, f).f) }
                EntryRow(e, false, false, onClick = { if (f.folder) b.go(ctx, f.path) else play(f, false) }, onLong = {}) { close ->
                    val item = e.file?.let { Item.of(it) }
                    if (item != null && (item.isVideo || item.isAudio)) {
                        DropdownMenuItem(text = { Text("Přehrát") }, onClick = { close(); play(f, false) })
                        if (!tv) DropdownMenuItem(text = { Text("Pustit na televizi") }, onClick = { close(); play(f, true) })
                    }
                    DropdownMenuItem(text = { Text("Přejmenovat") }, onClick = { close(); rename = f })
                    DropdownMenuItem(text = { Text("Smazat", color = cs.error) }, onClick = { close(); delete = f })
                }
            }
        }
    }

    if (add) DiskDialog(null, { add = false }) { d -> Disks.save(ctx, d); add = false; b.open(ctx, d) }
    edit?.let { o -> DiskDialog(o, { edit = null }) { d -> Disks.save(ctx, d, o.id); edit = null } }
    remove?.let { d ->
        AlertDialog(
            modifier = Modifier.tvFocusFrame(), onDismissRequest = { remove = null }, title = { Text("Odebrat disk „${d.label}“?") },
            text = { Text("Odebere se jen z appky, soubory na disku zůstanou.") },
            confirmButton = { TextButton(onClick = { Disks.remove(ctx, d); remove = null }) { Text("Odebrat", color = cs.error) } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("Zrušit") } },
        )
    }
    if (newFolder) NameDialog("Nová složka", "", "Vytvořit", all.map { it.name }, null, { newFolder = false }) { n -> b.dir.let { dir -> b.act(ctx, "Složka „$n“ je vytvořená") { Disks.mkdir(ctx, it, dir, n) } } }
    rename?.let { f -> NameDialog("Přejmenovat", f.name, "Uložit", all.filter { it != f }.map { it.name }, null, { rename = null }) { n -> b.act(ctx, "Přejmenováno na „$n“") { Disks.rename(ctx, it, f, n) } } }
    delete?.let { f ->
        AlertDialog(
            modifier = Modifier.tvFocusFrame(), onDismissRequest = { delete = null }, title = { Text("Smazat „${f.name}“?") },
            text = { Text("Z disku to zmizí natrvalo.") },
            confirmButton = { TextButton(onClick = { delete = null; b.act(ctx, "Smazáno") { Disks.delete(ctx, it, f) } }) { Text("Smazat", color = cs.error) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Zrušit") } },
        )
    }
}

/** Přidání nebo úprava disku. Uloží se, až když se k němu opravdu podaří připojit. */
@Composable
private fun DiskDialog(old: Disk?, onClose: () -> Unit, onDone: (Disk) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var host by remember { mutableStateOf(old?.host.orEmpty()) }
    var port by remember { mutableStateOf((old?.port ?: 22).toString()) }
    var user by remember { mutableStateOf(old?.user.orEmpty()) }
    var pass by remember { mutableStateOf(old?.pass.orEmpty()) }
    var dir by remember { mutableStateOf(old?.dir.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<DiskException?>(null) }
    var found by remember { mutableStateOf<List<String>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val disk = Disk(name.trim(), host.trim().removePrefix("sftp://").trimEnd('/'), port.toIntOrNull() ?: 0, user.trim(), pass, dir.trim())
    val ok = disk.host.isNotEmpty() && disk.user.isNotEmpty() && disk.port in 1..65535

    fun save(trust: Boolean = false) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { if (trust) Disks.trustAgain(ctx, disk); Disks.disconnect(disk.id); Disks.home(ctx, disk) }
                onDone(disk)
            } catch (e: DiskException) { error = e }
            busy = false
        }
    }

    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text(if (old == null) "Přidat disk (SFTP)" else "Upravit disk") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvOutlinedTextField(value = host, onValueChange = { host = it }, singleLine = true, label = { Text("Adresa") }, placeholder = { Text("192.168.1.20") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                PlainButton(if (scanning) "Hledám v síti…" else "Najít v síti", Modifier.fillMaxWidth()) {
                    if (!scanning) scope.launch { scanning = true; found = withContext(Dispatchers.IO) { Disks.scan() }; scanning = false; found?.singleOrNull()?.let { host = it } }
                }
                found?.let { l ->
                    if (l.isEmpty()) Text("Nic jsem nenašel. Zadej adresu ručně; se zapnutou VPN hledání nemusí fungovat.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    else l.forEach { h -> TextButton(onClick = { host = h }) { Text(if (h == host) "✔ $h" else h) } }
                }
                TvOutlinedTextField(value = user, onValueChange = { user = it }, singleLine = true, label = { Text("Uživatel") }, keyboardOptions = KeyboardOptions(autoCorrect = false))
                TvOutlinedTextField(
                    value = pass, onValueChange = { pass = it }, singleLine = true, label = { Text("Heslo") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                )
                TvOutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Jak mu říkat (nepovinné)") })
                TvOutlinedTextField(value = dir, onValueChange = { dir = it }, singleLine = true, label = { Text("Složka s filmy (nepovinné)") }, placeholder = { Text("/srv/filmy") })
                TvOutlinedTextField(value = port, onValueChange = { v -> port = v.filter { it.isDigit() }.take(5) }, singleLine = true, label = { Text("Port") }, modifier = Modifier.width(120.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                error?.let { e ->
                    Text(e.message.orEmpty(), color = cs.error)
                    if (e.changedKey) PlainButton("Disk jsem přeinstaloval, důvěřovat") { save(trust = true) }
                }
            }
        },
        confirmButton = { TextButton(enabled = ok && !busy, onClick = { save() }) { Text(if (busy) "Připojuji…" else "Připojit") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}
