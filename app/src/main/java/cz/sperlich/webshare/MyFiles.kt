package cz.sperlich.webshare

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Cesty ve složkách na Webshare. Soukromé a veřejné soubory jsou dva oddělené stromy, oba začínají „/“. */
object WsPath {
    fun join(dir: String, name: String) = dir.trimEnd('/') + "/" + name
    fun parent(path: String) = path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }
    fun parts(path: String) = path.trim('/').split('/').filter { it.isNotEmpty() }

    /** null = název je v pořádku. */
    fun nameProblem(name: String, taken: Collection<String>): String? = when {
        name.isBlank() -> "Zadej název"
        name.any { it in "/\\:*?\"<>|" } -> "Název nesmí obsahovat / \\ : * ? \" < > |"
        taken.any { it.equals(name.trim(), ignoreCase = true) } -> "Tady už něco se stejným názvem je"
        else -> null
    }

    /** Proč sem položku nejde přesunout; null = jde to. */
    fun moveProblem(path: String, isFolder: Boolean, private: Boolean, dest: String, destPrivate: Boolean): String? = when {
        private == destPrivate && parent(path) == dest.trimEnd('/').ifEmpty { "/" } -> "Tady už to je"
        isFolder && private == destPrivate && (dest.trimEnd('/') + "/").startsWith(path.trimEnd('/') + "/") -> "Složku nejde přesunout do ní samé"
        else -> null
    }
}

/** Položka ve výpisu: složka nebo soubor. */
data class Entry(val ident: String, val name: String, val folder: Boolean, val file: WsFile? = null)

private fun icon(e: Entry): String = if (e.folder) "📁" else when {
    NameParser.isVideo(e.file!!) -> "🎬"
    NameParser.isAudio(e.file) -> "🎵"
    NameParser.ext(e.file) in setOf("jpg", "jpeg", "png", "gif", "webp") -> "🖼️"
    NameParser.ext(e.file) in setOf("zip", "rar", "7z") -> "🗜️"
    else -> "📄"
}

/** Záložka Soubory: Webshare (soukromé, veřejné) a disky v domácí síti. */
@Composable
fun FilesTab(vm: MainViewModel, onOpen: (Item) -> Unit) {
    val place: (Int) -> Unit = { p ->
        vm.showDisks = p == 2
        if (p < 2) vm.openMyTree(p == 0)
    }
    if (vm.showDisks) DisksScreen(vm, place) else MyFilesScreen(vm, place, onOpen)
}

@Composable
fun PlaceSwitch(selected: Int, onChange: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("Soukromé", "Veřejné", "Disky v síti").forEachIndexed { i, label ->
            SegmentedButton(selected = selected == i, onClick = { onChange(i) }, icon = {}, shape = SegmentedButtonDefaults.itemShape(index = i, count = 3)) { Text(label, maxLines = 1) }
        }
    }
}

/** Moje soubory na Webshare: složky, výběr více položek, přejmenování, přesun, mazání a nahrávání. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyFilesScreen(vm: MainViewModel, onPlace: (Int) -> Unit = {}, onOpen: (Item) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val isTv = isTvDevice(ctx)
    var newFolder by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<Entry?>(null) }
    var delete by remember { mutableStateOf<List<Entry>?>(null) }
    var move by remember { mutableStateOf<List<Entry>?>(null) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var find by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.size == 1) pickedUri = uris[0]
        // Víc souborů najednou: rovnou do fronty pod vlastními jmény.
        else if (uris.isNotEmpty()) {
            val taken = vm.myListing?.files?.map { it.name.lowercase() }.orEmpty().toSet()
            val (ok, skip) = uris.map { it to fileInfo(ctx, it) }.partition { (_, i) -> i.second > 0 && i.first.lowercase() !in taken }
            ok.forEach { (u, i) -> Uploads.add(ctx, u, i.first, vm.myPath, vm.myPrivate, i.second) }
            if (skip.isNotEmpty()) Toast.makeText(ctx, "Přeskočeno (už tu je nebo nejde přečíst): " + skip.joinToString { it.second.first }, Toast.LENGTH_LONG).show()
        }
    }
    val ask = rememberNotifyAsk()
    val doneCount = Uploads.list(ctx).count { it.state == Upload.State.DONE }
    LaunchedEffect(doneCount) { if (doneCount > 0 && vm.myListing != null) { vm.loadMy(); vm.refreshUser() } }
    val stop = { selecting = false; selected = emptySet() }
    LaunchedEffect(Unit) { if (vm.myListing == null) vm.startMy() }
    LaunchedEffect(vm.myPath, vm.myPrivate) { stop(); find = "" }
    LaunchedEffect(vm.myMsg) { vm.myMsg?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.myMsg = null } }
    BackHandler(enabled = vm.myPath != "/") { vm.openMyFolder(WsPath.parent(vm.myPath)) }
    BackHandler(enabled = selecting) { stop() }

    val listing = vm.myListing
    val all = remember(listing) { listing?.let { l -> l.folders.map { Entry(it.ident, it.name, true) } + l.files.map { Entry(it.ident, it.name, false, it) } }.orEmpty() }
    val q = normTitle(find)
    val shown = if (q.isEmpty()) all else all.filter { q in normTitle(it.name) }
    val picked = all.filter { it.ident in selected }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "hlavicka") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Moje soubory", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    PlaceSwitch(if (vm.myPrivate) 0 else 1, onPlace)
                    vm.user?.takeIf { vm.myPrivate && it.privateSpace > 0 }?.let {
                        Text("Volné místo: ${humanSize((it.privateSpace - it.privateBytes).coerceAtLeast(0))} z ${humanSize(it.privateSpace)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    Crumbs(vm.myPrivate, vm.myPath) { vm.openMyFolder(it) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlainButton("＋ Nová složka") { newFolder = true }
                        if (!isTv) PlainButton("Nahrát soubory") { ask(); picker.launch(arrayOf("*/*")) }
                        if (all.isNotEmpty()) PlainButton(if (selecting) "Zrušit výběr" else "Vybrat") { if (selecting) stop() else selecting = true }
                        SortButton(vm)
                    }
                    if (all.size > 12 || find.isNotEmpty()) TvOutlinedTextField(
                        value = find, onValueChange = { find = it }, singleLine = true, label = { Text("Hledat v této složce") }, modifier = Modifier.fillMaxWidth(),
                    )
                    UploadCards()
                    if (vm.myBusy.isNotEmpty() || (vm.myLoading && listing != null)) {
                        if (vm.myBusy.isNotEmpty()) Text(vm.myBusy, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
            when {
                vm.myError != null -> item(key = "chyba") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(vm.myError ?: "", color = cs.error)
                        PlainButton("Zkusit znovu") { vm.loadMy() }
                    }
                }
                listing == null -> item(key = "nacitam") { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                all.isEmpty() -> item(key = "nic") {
                    EmptyState(
                        "📂", if (vm.myPath == "/") (if (vm.myPrivate) "Žádné soukromé soubory" else "Žádné veřejné soubory") else "Prázdná složka",
                        if (isTv) "Soubory nahraješ z telefonu." else "Nahraj sem soubor, nebo založ složku.",
                    )
                }
                shown.isEmpty() -> item(key = "nenalezeno") { Text("Nic takového v této složce není.", color = cs.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
                else -> items(shown, key = { (if (it.folder) "d" else "f") + it.ident }) { e ->
                    EntryRow(
                        e, selecting, e.ident in selected,
                        onClick = {
                            if (selecting) selected = if (e.ident in selected) selected - e.ident else selected + e.ident
                            else if (e.folder) vm.openMyFolder(WsPath.join(vm.myPath, e.name)) else onOpen(Item.of(e.file!!))
                        },
                        onLong = { selecting = true; selected = selected + e.ident },
                    ) { close ->
                        fun act(label: String, red: Boolean = false, f: () -> Unit): @Composable () -> Unit = {
                            DropdownMenuItem(text = { Text(label, color = if (red) cs.error else cs.onSurface) }, onClick = { close(); f() })
                        }
                        act("Přejmenovat") { rename = e }()
                        act("Přesunout") { move = listOf(e) }()
                        act(if (vm.myPrivate) "Zveřejnit" else "Nastavit jako soukromé") { vm.moveMy(listOf(e), "/", !vm.myPrivate) }()
                        if (!e.folder && !vm.myPrivate) act("Kopírovat odkaz") {
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Webshare", "https://webshare.cz/#/file/${e.ident}"))
                            Toast.makeText(ctx, "Odkaz zkopírován", Toast.LENGTH_SHORT).show()
                        }()
                        act("Smazat", red = true) { delete = listOf(e) }()
                    }
                }
            }
        }
        if (selecting) Surface(color = cs.surfaceContainerHigh) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = if (picked.size == shown.size) emptySet() else shown.map { it.ident }.toSet() }) { Text(if (picked.size == shown.size && shown.isNotEmpty()) "Nic" else "Vše") }
                Text("Vybráno ${picked.size}", modifier = Modifier.weight(1f), maxLines = 1)
                TextButton(enabled = picked.isNotEmpty(), onClick = { move = picked }) { Text("Přesunout") }
                TextButton(enabled = picked.isNotEmpty(), onClick = { delete = picked }) { Text("Smazat", color = if (picked.isNotEmpty()) cs.error else cs.outline) }
            }
        }
    }

    if (newFolder) NameDialog("Nová složka", "", "Vytvořit", all.map { it.name }, "Vznikne v: " + placeName(vm.myPrivate, vm.myPath), { newFolder = false }) { vm.createMyFolder(it) }
    rename?.let { e -> NameDialog("Přejmenovat", e.name, "Uložit", all.filter { it.ident != e.ident }.map { it.name }, null, { rename = null }) { vm.renameMy(e, it) } }
    move?.let { list -> MoveDialog(vm, list, { move = null }) { dir, private -> stop(); vm.moveMy(list, dir, private) } }
    delete?.let { list ->
        val folders = list.count { it.folder }
        AlertDialog(
            modifier = Modifier.tvFocusFrame(), onDismissRequest = { delete = null },
            title = { Text(if (list.size == 1) "Smazat „${list[0].name}“?" else "Smazat ${list.size} položek?") },
            text = { Text((if (folders > 0) "Smaže se i všechno uvnitř " + (if (folders == 1) "složky" else "složek") + ". " else "") + "Z Webshare to zmizí natrvalo.") },
            confirmButton = { TextButton(onClick = { delete = null; stop(); vm.removeMy(list) }) { Text("Smazat", color = cs.error) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Zrušit") } },
        )
    }
    pickedUri?.let { uri -> UploadDialog(vm, uri, all.map { it.name }) { pickedUri = null } }
}

private fun placeName(private: Boolean, path: String) = (listOf(if (private) "Soukromé" else "Veřejné") + WsPath.parts(path)).joinToString(" › ")

@Composable
private fun TreeSwitch(private: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(true to "Soukromé", false to "Veřejné").forEachIndexed { i, (v, label) ->
            SegmentedButton(selected = private == v, onClick = { onChange(v) }, icon = {}, shape = SegmentedButtonDefaults.itemShape(index = i, count = 2)) { Text(label) }
        }
    }
}

/** Cesta, kde jde klepnout na kteroukoli nadřazenou složku. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Crumbs(private: Boolean, path: String, onOpen: (String) -> Unit) {
    val parts = WsPath.parts(path)
    if (parts.isEmpty()) return
    FlowRow(verticalArrangement = Arrangement.Center) {
        TextButton(onClick = { onOpen("/") }) { Text(if (private) "Soukromé" else "Veřejné") }
        parts.forEachIndexed { i, p ->
            Text("›", Modifier.align(Alignment.CenterVertically), color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { if (i < parts.size - 1) onOpen("/" + parts.take(i + 1).joinToString("/")) }) {
                Text(p, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (i == parts.size - 1) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun SortButton(vm: MainViewModel) {
    val sorts = listOf("name" to "Název", "created" to "Nejnovější", "size" to "Největší")
    var open by remember { mutableStateOf(false) }
    Box {
        PlainButton("Řadit: " + (sorts.firstOrNull { it.first == vm.mySort }?.second ?: "Název")) { open = true }
        DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = open, onDismissRequest = { open = false }) {
            sorts.forEach { (k, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; vm.changeMySort(k) }, trailingIcon = { if (vm.mySort == k) Icon(Icons.Filled.Check, null) })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryRow(e: Entry, selecting: Boolean, on: Boolean, onClick: () -> Unit, onLong: () -> Unit, menu: @Composable (close: () -> Unit) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) cs.tertiaryContainer else cs.surfaceContainerLow)
                .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
            Text(icon(e), fontSize = 22.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.titleSmall, fontWeight = if (e.folder) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                e.file?.let { f -> Text(humanSize(f.size), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
        }
        if (!selecting) Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Možnosti") }
            DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = open, onDismissRequest = { open = false }) { menu { open = false } }
        }
    }
}

@Composable
fun NameDialog(title: String, start: String, ok: String, taken: List<String>, note: String?, onClose: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    val problem = WsPath.nameProblem(name, taken)
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvOutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Název") })
                if (name.isNotBlank() && name != start && problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(enabled = problem == null && name.trim() != start, onClick = { onClose(); onDone(name.trim()) }) { Text(ok) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}

/** Výběr cílové složky: prochází se stejně jako soubory, i mezi soukromými a veřejnými. */
@Composable
private fun MoveDialog(vm: MainViewModel, list: List<Entry>, onClose: () -> Unit, onMove: (String, Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var private by remember { mutableStateOf(vm.myPrivate) }
    var dir by remember { mutableStateOf("/") }
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableStateOf(0) }
    var create by remember { mutableStateOf(false) }
    LaunchedEffect(private, dir, again) {
        folders = null
        error = null
        try { folders = vm.foldersIn(dir, private) } catch (e: WebshareException) { error = e.message }
    }
    val problem = list.firstNotNullOfOrNull { WsPath.moveProblem(WsPath.join(vm.myPath, it.name), it.folder, vm.myPrivate, dir, private) }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text(if (list.size == 1) "Přesunout „${list[0].name}“" else "Přesunout ${list.size} položek") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TreeSwitch(private) { private = it; dir = "/" }
                Text(placeName(private, dir), fontWeight = FontWeight.Bold)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (dir != "/") item { FolderLine("‹ O úroveň výš") { dir = WsPath.parent(dir) } }
                    if (error != null) item { Text(error!!, color = cs.error) }
                    else if (folders == null) item { CircularProgressIndicator(Modifier.size(28.dp)) }
                    items(folders.orEmpty()) { f -> FolderLine("📁  $f") { dir = WsPath.join(dir, f) } }
                    if (folders != null) item { FolderLine("＋ Nová složka") { create = true } }
                }
                if (problem != null) Text(problem, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = problem == null && folders != null, onClick = { onClose(); onMove(dir, private) }) { Text("Přesunout sem") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
    if (create) NameDialog("Nová složka", "", "Vytvořit", folders.orEmpty(), "Vznikne v: " + placeName(private, dir), { create = false }) { n ->
        vm.createMyFolder(n, dir, private) { ok -> if (ok) dir = WsPath.join(dir, n) else again++ }
    }
}

@Composable
private fun FolderLine(text: String, onClick: () -> Unit) = Surface(
    onClick = onClick, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth(),
) { Text(text, Modifier.padding(horizontal = 12.dp, vertical = 11.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }

/** Jméno a velikost vybraného souboru. */
private fun fileInfo(ctx: Context, uri: Uri): Pair<String, Long> {
    var n = "soubor"
    var sz = -1L
    try {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst()) {
                if (ni >= 0) n = c.getString(ni) ?: n
                if (si >= 0 && !c.isNull(si)) sz = c.getLong(si)
            }
        }
        if (sz <= 0) ctx.contentResolver.openFileDescriptor(uri, "r")?.use { sz = it.statSize }
    } catch (e: Exception) { /* zůstane neznámá velikost */ }
    return n to sz
}

@Composable
private fun UploadDialog(vm: MainViewModel, uri: Uri, taken: List<String>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val (initialName, size) = remember(uri) { fileInfo(ctx, uri) }
    var name by remember(uri) { mutableStateOf(initialName) }
    val problem = WsPath.nameProblem(name, taken)
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text("Nahrát na Webshare") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvOutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Název souboru") })
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Text("Velikost: " + if (size > 0) humanSize(size) else "neznámá", style = MaterialTheme.typography.bodySmall)
                Text("Nahraje se do: " + placeName(vm.myPrivate, vm.myPath), style = MaterialTheme.typography.bodySmall)
                vm.user?.takeIf { vm.myPrivate && it.privateSpace > 0 && size > it.privateSpace - it.privateBytes }?.let {
                    Text("Nevejde se: v soukromém úložišti je volných ${humanSize((it.privateSpace - it.privateBytes).coerceAtLeast(0))}.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Text(if (vm.myPrivate) "Uvidíš ho jen ty." else "Najde ho kdokoli ve vyhledávání Webshare.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = problem == null && size > 0, onClick = { onClose(); Uploads.add(ctx, uri, name.trim(), vm.myPath, vm.myPrivate, size) }) { Text("Nahrát") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}
