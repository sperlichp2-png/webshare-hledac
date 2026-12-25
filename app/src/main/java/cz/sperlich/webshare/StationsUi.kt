package cz.sperlich.webshare

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val FAV = "Oblíbené"
private const val MINE = "Moje stanice"

/** Stanice rozdělené do skupin: oblíbené, vestavěné a vlastní. */
fun stationGroups(list: List<Station>, fav: List<String>): List<Pair<String, List<Station>>> {
    val rest = list.filter { it.id !in fav }
    val mine = rest.filter { it.own }
    return (listOf(FAV to fav.mapNotNull { f -> list.firstOrNull { it.id == f } }) + Stations.GROUPS.map { g -> g to rest.filter { !it.own && it.group == g } } +
        mine.groupBy { it.group.ifEmpty { MINE } }.toList()).filter { it.second.isNotEmpty() }
}

/** onAir = pevný program jen pro náhled v testech. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StationsScreen(onAir: Map<String, OnAir>? = null) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val tv = remember { isTvDevice(ctx) }
    var air by remember { mutableStateOf(onAir.orEmpty()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var busy by remember { mutableStateOf("") }
    var cast by remember { mutableStateOf<CastMedia?>(null) }
    var add by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Station?>(null) }
    var find by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    FocusFirst(first, Unit)
    cast?.let { m -> CastPicker(m) { cast = null } }
    if (onAir == null) LaunchedEffect(Unit) {
        while (true) {
            withContext(Dispatchers.IO) { Stations.onAir() }.takeIf { it.isNotEmpty() }?.let { air = it }
            now = System.currentTimeMillis()
            delay(60_000)
        }
    }

    fun play(s: Station, onTv: Boolean) {
        if (busy.isNotEmpty()) return
        busy = s.id
        scope.launch {
            try { cast = Stations.play(ctx, s, onTv) } catch (e: StationException) { Toast.makeText(ctx, e.message, Toast.LENGTH_LONG).show() }
            busy = ""
        }
    }

    val list = Stations.list(ctx)
    val fav = Stations.favorites(ctx)
    val hidden = Stations.hidden(ctx).size
    val q = normTitle(find)
    val groups = remember(list, fav, q) { stationGroups(if (q.isEmpty()) list else list.filter { q in normTitle(it.name) }, fav) }

    LazyVerticalGrid(
        GridCells.Adaptive(290.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "nahore", span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Televize", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    PlainButton("＋ Přidat stanici / IPTV") { add = true }
                }
                if (list.size > 30 || find.isNotEmpty()) TvOutlinedTextField(value = find, onValueChange = { find = it }, singleLine = true, label = { Text("Hledat stanici") }, modifier = Modifier.fillMaxWidth())
            }
        }
        groups.forEachIndexed { g, (name, items) ->
            item(key = "s$name", span = { GridItemSpan(maxLineSpan) }) { Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, start = 2.dp)) }
            itemsIndexed(items, key = { _, s -> "$name/${s.id}" }) { i, s ->
                StationCard(
                    s, air[s.url], now, busy == s.id, s.id in fav, if (g == 0 && i == 0) Modifier.focusRequester(first) else Modifier,
                    onPlay = { play(s, Cast.connected) }, onTv = if (tv || Cast.connected) null else ({ play(s, true) }), onEdit = if (s.own) ({ edit = s }) else null,
                )
            }
        }
        if (groups.isEmpty()) item(key = "nic", span = { GridItemSpan(maxLineSpan) }) { EmptyState("📺", if (q.isEmpty()) "Žádná stanice" else "Takovou stanici tu nemáš", if (q.isEmpty()) "Přidej si ji tlačítkem nahoře." else "") }
        if (hidden > 0) item(key = "skryte", span = { GridItemSpan(maxLineSpan) }) { PlainButton("Vrátit skryté stanice ($hidden)") { Stations.showHidden(ctx) } }
    }
    if (add) AddStationDialog(null) { add = false }
    edit?.let { s -> AddStationDialog(s) { edit = null } }
}

@Composable
private fun StationCard(
    s: Station, on: OnAir?, now: Long, busy: Boolean, fav: Boolean, modifier: Modifier, onPlay: () -> Unit, onTv: (() -> Unit)?, onEdit: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = onPlay, shape = RoundedCornerShape(12.dp), color = cs.surfaceContainerLow, modifier = modifier.weight(1f)) {
            Row(Modifier.padding(8.dp).heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(104.dp, 58.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    Surface(color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxSize()) {}
                    val picture = on?.image.orEmpty().ifEmpty { s.logo }
                    Text(s.name, fontWeight = FontWeight.Black, fontSize = if (s.name.length < 8) 17.sp else 12.sp, lineHeight = 14.sp, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(4.dp))
                    if (picture.isNotEmpty()) AsyncImage(picture, null, Modifier.fillMaxSize(), contentScale = if (on != null) ContentScale.Crop else ContentScale.Fit)
                    if (busy) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
                }
                Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (on != null && on.end > now) {
                        Text(on.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { ((now - on.start).toFloat() / (on.end - on.start).coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(3.dp))
                        if (on.next.isNotEmpty()) Text("Potom: ${on.next}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Možnosti stanice ${s.name}") }
            DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(if (fav) "Odebrat z oblíbených" else "Přidat do oblíbených") }, onClick = { menu = false; Stations.toggleFavorite(ctx, s) })
                if (onTv != null) DropdownMenuItem(text = { Text("Pustit na televizi") }, onClick = { menu = false; onTv() })
                if (onEdit != null) DropdownMenuItem(text = { Text("Upravit") }, onClick = { menu = false; onEdit() })
                DropdownMenuItem(text = { Text(if (s.own) "Smazat" else "Skrýt", color = cs.error) }, onClick = { menu = false; Stations.remove(ctx, s) })
            }
        }
    }
}

/** Přidání jedné stanice nebo výběr ze seznamu M3U; old = úprava vlastní stanice. bare = jen formulář bez okna, pro náhled v testech. */
@Composable
internal fun AddStationDialog(old: Station?, bare: Boolean = false, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val tv = remember { isTvDevice(ctx) }
    var url by remember { mutableStateOf(old?.url.orEmpty()) }
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var login by remember { mutableStateOf(false) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var choose by remember { mutableStateOf<List<Station>?>(null) }

    fun work(get: () -> List<Station>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val l = withContext(Dispatchers.IO) { get() }
                if (old == null && l.size > 1) choose = l
                else {
                    if (old != null) Stations.replace(ctx, old, l.first().copy(name = name.trim().ifEmpty { old.name }, group = old.group, logo = old.logo, ua = old.ua, ref = old.ref)) else Stations.add(ctx, l)
                    onClose()
                }
            } catch (e: StationException) { error = e.message }
            busy = false
        }
    }
    choose?.let { l -> return ChooseStations(l, onClose) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) work {
            val text = try {
                ctx.contentResolver.openInputStream(uri)?.use { s -> s.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            } catch (e: java.io.IOException) { throw StationException("Soubor nejde přečíst.") }
            Stations.parse(text).ifEmpty { throw StationException("V souboru není žádná stanice, kterou umím přehrát.") }
        }
    }
    val form: @Composable () -> Unit = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (old == null) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Adresa nebo M3U", "Účet IPTV").forEachIndexed { i, label ->
                    SegmentedButton(selected = login == (i == 1), onClick = { login = i == 1; error = null }, icon = {}, shape = SegmentedButtonDefaults.itemShape(index = i, count = 2)) { Text(label, maxLines = 1) }
                }
            }
            if (old == null) Text(
                (if (login) "Server, jméno a heslo najdeš u svého poskytovatele IPTV." else "Vlož adresu jedné stanice, nebo celého seznamu M3U od svého poskytovatele.") + " Stanice si pak vybereš." + if (tv) " Pohodlnější je přidat stanice v telefonu a poslat je sem: Účet, Televize, Poslat nastavení." else "",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            )
            TvOutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true, label = { Text(if (login) "Server" else "Adresa") }, placeholder = { Text(if (login) "http://server.cz:8080" else "https://…/playlist.m3u8") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrect = false))
            if (login) {
                TvOutlinedTextField(value = user, onValueChange = { user = it }, singleLine = true, label = { Text("Jméno") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(autoCorrect = false))
                TvOutlinedTextField(value = pass, onValueChange = { pass = it }, singleLine = true, label = { Text("Heslo") }, modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false))
            } else TvOutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(if (old == null) "Název (u jedné stanice)" else "Název") }, modifier = Modifier.fillMaxWidth())
            if (old == null && !tv && !login) PlainButton("Vybrat soubor .m3u", Modifier.fillMaxWidth()) { try { file.launch("*/*") } catch (e: android.content.ActivityNotFoundException) { error = "V telefonu není aplikace na výběr souborů." } }
            error?.let { Text(it, color = cs.error) }
        }
    }
    if (bare) return form()
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose, title = { Text(if (old == null) "Přidat stanici" else "Upravit stanici") },
        text = form,
        confirmButton = {
            TextButton(enabled = !busy && url.isNotBlank() && (!login || (user.isNotBlank() && pass.isNotEmpty())), onClick = { work { if (login) Stations.iptv(url, user.trim(), pass) else if (old != null && url.trim() == old.url) listOf(old) else Stations.load(url, name) } }) { Text(if (busy) "Zkouším…" else if (old == null) "Přidat" else "Uložit") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}

@Composable
private fun ChooseStations(all: List<Station>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var find by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val q = normTitle(find)
    val shown = remember(q) { if (q.isEmpty()) all else all.filter { q in normTitle(it.name) || q in normTitle(it.group) } }
    val allOn = shown.isNotEmpty() && shown.all { it.id in picked }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose, title = { Text("Vyber stanice (${all.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TvOutlinedTextField(value = find, onValueChange = { find = it }, singleLine = true, label = { Text("Hledat podle názvu nebo skupiny") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { val ids = shown.map { it.id }.toSet(); picked = if (allOn) picked - ids else picked + ids }) { Text(if (allOn) "Zrušit výběr" else "Vybrat vše (${shown.size})") }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown, key = { it.id }) { s ->
                        val on = s.id in picked
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { picked = if (on) picked - s.id else picked + s.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(10.dp))
                            Column {
                                Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (s.group.isNotEmpty()) Text(s.group, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = picked.isNotEmpty(), onClick = { Stations.add(ctx, all.filter { it.id in picked }); onClose() }) { Text("Přidat (${picked.size})") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}
