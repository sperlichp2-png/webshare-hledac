@file:OptIn(ExperimentalMaterial3Api::class)

package cz.sperlich.webshare

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Moje soubory na Webshare: procházení složek, přehrávání, nová složka, mazání a nahrávání. */
@Composable
fun MyFilesScreen(vm: MainViewModel, onOpen: (Item) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var newFolder by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Pair<String, String>?>(null) } // ident, název
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    val isTv = isTvDevice(ctx)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pickedUri = uri
    }
    LaunchedEffect(Unit) { if (vm.myListing == null) vm.loadMy() }
    androidx.activity.compose.BackHandler(enabled = vm.myPath != "/") { vm.openMyFolder(vm.myPath.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("📁 Moje soubory", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                // Cesta (drobečková navigace)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (vm.myPath != "/") {
                        TextButton(onClick = {
                            vm.openMyFolder(vm.myPath.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" })
                        }) { Text("‹ Zpět") }
                    }
                    Text(
                        "Webshare" + vm.myPath.trimEnd('/').replace("/", " › ").let { if (it.isEmpty()) "" else it },
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!isTv) {
                        FilledTonalButton(
                            enabled = !vm.uploading,
                            onClick = { picker.launch(arrayOf("*/*")) },
                            modifier = Modifier.focusRing(MaterialTheme.shapes.extraLarge),
                        ) { Text("⬆️ Nahrát") }
                    }
                    FilledTonalButton(
                        onClick = { newFolder = true },
                        modifier = Modifier.focusRing(MaterialTheme.shapes.extraLarge),
                    ) { Text("＋ Složka") }
                    val sorts = listOf("created" to "Nejnovější", "name" to "Název", "size" to "Velikost", "downloads" to "Stahování")
                    DropChip(
                        "↕ " + (sorts.firstOrNull { it.first == vm.mySort }?.second ?: "Řazení"),
                        active = false,
                        modifier = Modifier.weight(1f),
                    ) { close ->
                        sorts.forEach { (k, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { close(); vm.changeMySort(k) },
                                trailingIcon = { if (vm.mySort == k) Icon(Icons.Filled.Check, null) },
                            )
                        }
                    }
                }
                if (vm.uploading || vm.uploadMsg != null) {
                    Card(colors = CardDefaults.cardColors(containerColor = cs.secondaryContainer)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (vm.uploading) {
                                Text("⬆️ Nahrávám: ${vm.uploadName}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                LinearProgressIndicator(progress = { vm.uploadProgress }, modifier = Modifier.fillMaxWidth())
                                Text(
                                    "${(vm.uploadProgress * 100).toInt()} % – nech appku otevřenou, dokud nahrávání neskončí.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            vm.uploadMsg?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }
        }
        val listing = vm.myListing
        when {
            vm.myLoading && listing == null -> item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            vm.myError != null -> item {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(vm.myError ?: "", color = cs.error)
                    TextButton(onClick = { vm.loadMy() }) { Text("Zkusit znovu") }
                }
            }
            listing != null && listing.folders.isEmpty() && listing.files.isEmpty() -> item {
                EmptyState("📂", "Prázdná složka", if (isTv) "Soubory nahraješ z telefonu." else "Klepni na ⬆️ Nahrát a vyber soubor z telefonu.")
            }
            listing != null -> {
                items(listing.folders, key = { "d_" + it.ident }) { f ->
                    Row(
                        Modifier.fillMaxWidth().focusRing(RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainerLow, RoundedCornerShape(14.dp))
                            .clickable { vm.openMyFolder(f.path.ifEmpty { vm.myPath.trimEnd('/') + "/" + f.name }) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("📁", fontSize = 24.sp)
                        Spacer(Modifier.width(12.dp))
                        Text(f.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { toDelete = f.ident to f.name }) { Icon(Icons.Filled.Delete, "Smazat", tint = cs.onSurfaceVariant) }
                        Text("›", fontSize = 24.sp, color = cs.onSurfaceVariant)
                    }
                }
                items(listing.files, key = { it.ident }) { f ->
                    val item = remember(f.ident) { Item.of(f) }
                    Box {
                        ResultCard(item, vm.isFavorite(f.ident)) { onOpen(item) }
                        IconButton(
                            onClick = { toDelete = f.ident to f.name },
                            modifier = Modifier.align(Alignment.TopEnd).size(36.dp),
                        ) { Icon(Icons.Filled.Delete, "Smazat", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    // ---- nová složka ----
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        var private by remember { mutableStateOf(true) }
        AlertDialog(
            modifier = Modifier.tvFocusFrame(),
            onDismissRequest = { newFolder = false },
            title = { Text("📁 Nová složka na Webshare") },
            text = {
                Column {
                    TvOutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Název složky") })
                    SettingSwitch("Soukromá", "Uvidíš ji jen ty", private) { private = it }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    vm.createMyFolder(name.trim(), private)
                    newFolder = false
                }) { Text("Vytvořit") }
            },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Zrušit") } },
        )
    }

    // ---- smazání ----
    toDelete?.let { (ident, name) ->
        AlertDialog(
            modifier = Modifier.tvFocusFrame(),
            onDismissRequest = { toDelete = null },
            title = { Text("Smazat z Webshare?") },
            text = { Text("„$name“ se smaže z tvého účtu na Webshare.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeMy(ident)
                    toDelete = null
                }) { Text("Smazat", color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Zrušit") } },
        )
    }

    // ---- nahrání vybraného souboru ----
    pickedUri?.let { uri ->
        val (initialName, size) = remember(uri) {
            var n = "soubor"
            var sz = -1L
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (c.moveToFirst()) {
                    if (ni >= 0) n = c.getString(ni) ?: n
                    if (si >= 0 && !c.isNull(si)) sz = c.getLong(si)
                }
            }
            n to sz
        }
        var name by remember(uri) { mutableStateOf(initialName) }
        var private by remember(uri) { mutableStateOf(true) }
        AlertDialog(
            modifier = Modifier.tvFocusFrame(),
            onDismissRequest = { pickedUri = null },
            title = { Text("⬆️ Nahrát na Webshare") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvOutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Název souboru") })
                    Text(
                        "Velikost: " + (if (size > 0) humanSize(size) else "neznámá") + " · složka: Webshare${vm.myPath.trimEnd('/')}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    SettingSwitch("Soukromý soubor", "Nebude ve vyhledávání Webshare, uvidíš ho jen ty", private) { private = it }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && size > 0, onClick = {
                    vm.uploadMy(uri, name.trim(), size, private)
                    pickedUri = null
                }) { Text("Nahrát") }
            },
            dismissButton = { TextButton(onClick = { pickedUri = null }) { Text("Zrušit") } },
        )
    }
}
