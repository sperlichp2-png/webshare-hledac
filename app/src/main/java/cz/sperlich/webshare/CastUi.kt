@file:OptIn(ExperimentalMaterial3Api::class)

package cz.sperlich.webshare

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Výběr televize, na kterou se má video pustit. */
@Composable
fun CastPicker(media: CastMedia, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        Cast.startDiscovery()
        TvDiscovery.start(ctx)
        TvDiscovery.scan(ctx)
        onDispose {
            Cast.stopDiscovery()
            TvDiscovery.stop()
        }
    }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onDismiss,
        title = { Text("📺 Pustit na televizi") },
        text = {
            Column {
                Text(
                    media.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                TvDiscovery.targets.forEach { t ->
                    ListItem(
                        headlineContent = { Text(t.name, fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text("PvS Cinema v TV · plný zvuk ✔ (doporučeno)") },
                        leadingContent = { Text("📺", fontSize = 26.sp) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.padding(vertical = 3.dp).clip(MaterialTheme.shapes.medium).clickable {
                            Cast.playOnTvApp(t, media)
                            onDismiss()
                        },
                    )
                }
                if (TvDiscovery.scanning && TvDiscovery.targets.isEmpty()) {
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Hledám PvS Cinema v televizi…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                val chrome = !Disks.isDisk(media.url)
                if (!chrome) Text("Video z disku přehraje jen televize s PvS Cinema.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Cast.devices.isEmpty() && TvDiscovery.targets.isEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Televize musí být zapnutá a ve stejné Wi-Fi jako telefon.\n\n" +
                            "Nejlépe funguje PvS Cinema nainstalovaný i v televizi (Android TV): " +
                            "přehraje zvuk AC3/DTS i MKV. Stačí ho tam jednou otevřít.\n" +
                            "Jinak appka najde i TV s Chromecastem, ale tam bývá bez zvuku.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (chrome && Cast.devices.isNotEmpty()) {
                    if (TvDiscovery.targets.isNotEmpty()) {
                        Text(
                            "Záložně přes Chromecast:", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Cast.devices.forEach { route ->
                        ListItem(
                            headlineContent = { Text(route.name, fontWeight = FontWeight.SemiBold) },
                            supportingContent = { Text("Chromecast · když v TV běží PvS Cinema, převezme video on") },
                            leadingContent = { Text("📺", fontSize = 26.sp) },
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                            modifier = Modifier.padding(vertical = 3.dp).clip(MaterialTheme.shapes.medium).clickable {
                                Cast.play(route, media)
                                onDismiss()
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            var manual by remember { mutableStateOf(false) }
            var ip by remember { mutableStateOf(TvDiscovery.savedHost(ctx)) }
            var checking by remember { mutableStateOf(false) }
            var err by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            if (!manual) {
                TextButton(onClick = { manual = true }) { Text("Zadat IP televize") }
            } else {
                Column(horizontalAlignment = Alignment.End) {
                    TvOutlinedTextField(
                        value = ip, onValueChange = { ip = it }, singleLine = true,
                        label = { Text("IP adresa televize") },
                        placeholder = { Text("192.168.1.50") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    TextButton(
                        enabled = !checking && ip.isNotBlank(),
                        onClick = {
                            checking = true
                            err = null
                            scope.launch {
                                val host = ip.trim()
                                val name = withContext(Dispatchers.IO) { TvDiscovery.probe(host) }
                                checking = false
                                if (name != null) {
                                    TvDiscovery.saveManual(ctx, host)
                                    Cast.playOnTvApp(TvTarget(name, host, TvReceiverService.PORT), media)
                                    onDismiss()
                                } else {
                                    err = "Na téhle adrese PvS Cinema neodpovídá. Je v TV otevřený?"
                                }
                            }
                        },
                    ) { Text(if (checking) "Zkouším…" else "Pustit na této TV") }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zrušit") } },
    )
}

/** Lišta dole v appce, když se vysílá do TV. */
@Composable
fun CastMiniBar() {
    if (!Cast.connected && !Cast.connecting) return
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.primaryContainer,
        modifier = Modifier.fillMaxWidth().clickable { Cast.showRemote = true },
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("📺", fontSize = 22.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (Cast.connecting) "Připojuji se k televizi…" else Cast.title.ifEmpty { "Připojeno" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Na: ${Cast.deviceName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onPrimaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                )
            }
            if (Cast.connected && Cast.hasMedia) {
                FilledIconButton(onClick = { Cast.togglePlay() }) {
                    Text(if (Cast.playing) "⏸" else "▶", fontSize = 18.sp)
                }
            }
        }
    }
}

/** Ovladač přehrávání na televizi. */
@Composable
fun CastRemoteSheet(onVoice: () -> Unit) {
    var textDialog by remember { mutableStateOf(false) }
    if (textDialog) SendTextDialog { textDialog = false }
    if (!Cast.showRemote) return
    val cs = MaterialTheme.colorScheme
    var dragging by remember { mutableStateOf<Float?>(null) }
    ModalBottomSheet(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = { Cast.showRemote = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(cs.primaryContainer).align(Alignment.Center),
                    contentAlignment = Alignment.Center,
                ) { Text("📺", fontSize = 36.sp) }
                // Další možnosti schované v nabídce ⋮
                var menu by remember { mutableStateOf(false) }
                Box(Modifier.align(Alignment.TopEnd)) {
                    TextButton(onClick = { menu = true }) { Text("⋮", fontSize = 26.sp) }
                    androidx.compose.material3.DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = menu, onDismissRequest = { menu = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("🎤  Ovládat hlasem") },
                            onClick = { menu = false; onVoice() },
                        )
                        if (Cast.onTvApp) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("⌨️  Napsat text do TV") },
                                onClick = { menu = false; textDialog = true },
                            )
                        }
                    }
                }
            }
            Text(
                if (Cast.connecting) "Připojuji se…" else "Hraje na: ${Cast.deviceName}",
                style = MaterialTheme.typography.labelLarge, color = cs.primary,
            )
            Text(
                Cast.title.ifEmpty { "—" },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Cast.message?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodyMedium) }

            val dur = Cast.duration.coerceAtLeast(1L)
            val shown = dragging ?: (Cast.position.toFloat() / dur).coerceIn(0f, 1f)
            Slider(
                value = shown,
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { Cast.seekTo((it * dur).toLong()) }
                    dragging = null
                },
                enabled = Cast.connected && Cast.duration > 0,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(hms((shown * dur).toLong() / 1000), style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.weight(1f))
                Text(if (Cast.duration > 0) hms(Cast.duration / 1000) else "--:--", style = MaterialTheme.typography.labelMedium)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = { Cast.seekBy(-30_000) }, modifier = Modifier.size(52.dp)) { Text("−30", fontSize = 13.sp) }
                FilledTonalIconButton(onClick = { Cast.seekBy(-10_000) }, modifier = Modifier.size(52.dp)) { Text("−10", fontSize = 13.sp) }
                FilledIconButton(onClick = { Cast.togglePlay() }, modifier = Modifier.size(72.dp)) {
                    if (Cast.buffering && !Cast.playing) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = cs.onPrimary)
                    else Text(if (Cast.playing) "⏸" else "▶", fontSize = 28.sp)
                }
                FilledTonalIconButton(onClick = { Cast.seekBy(10_000) }, modifier = Modifier.size(52.dp)) { Text("+10", fontSize = 13.sp) }
                FilledTonalIconButton(onClick = { Cast.seekBy(30_000) }, modifier = Modifier.size(52.dp)) { Text("+30", fontSize = 13.sp) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = { Cast.changeVolume(-0.05) }) { Text("🔉 Tišeji") }
                FilledTonalButton(onClick = { Cast.changeVolume(0.05) }) { Text("🔊 Hlasitěji") }
            }
            OutlinedButton(onClick = { Cast.stop() }, modifier = Modifier.fillMaxWidth()) {
                Text("Ukončit přehrávání na televizi")
            }

        }
    }
}


/** Napíše text v telefonu a pošle ho do PvS Cinema v televizi (tam se rovnou vyhledá). */
@Composable
fun SendTextDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    fun send() {
        if (text.isBlank() || busy) return
        busy = true
        err = null
        scope.launch {
            val t = TvLink.target(ctx)
            val ok = t != null && TvLink.post(t, "/text", org.json.JSONObject().put("text", text.trim()))
            busy = false
            if (ok) {
                android.widget.Toast.makeText(ctx, "Posláno do televize ${t?.name ?: ""}", android.widget.Toast.LENGTH_SHORT).show()
                onDismiss()
            } else {
                err = if (t == null) "Televizi s PvS Cinema jsem v síti nenašel." else "Televize neodpověděla."
            }
        }
    }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onDismiss,
        title = { Text("⌨️ Napsat do televize") },
        text = {
            Column {
                Text(
                    "Text se v televizi rovnou vyhledá ve PvS Cinema.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TvOutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    label = { Text("Co hledat") },
                    keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send() }),
                )
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && text.isNotBlank(), onClick = { send() }) { Text(if (busy) "Posílám…" else "Poslat") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Zrušit") } },
    )
}

/** Pošle přihlášení k Webshare, klíč TMDB a vzhled do televize. */
suspend fun syncSettingsToTv(ctx: android.content.Context, vm: MainViewModel): String {
    val t = TvLink.target(ctx) ?: return "Televizi s PvS Cinema jsem v síti nenašel. Je zapnutá?"
    // Spojení s televizí není šifrované, proto jde přihlášení zabalené zvlášť. Starší verze v televizi to neumí.
    val tv = TvLink.call(t, "/info")?.optString("version").orEmpty()
    if (tv.isEmpty()) return "Televize neodpověděla."
    if (Updater.isNewer("1.42.0", tv)) return "Nejdřív aktualizuj PvS Cinema v televizi (Účet → Aktualizace → Aktualizovat i televizi), pak to pošli znovu."
    val login = org.json.JSONObject().put("wsToken", vm.store.token).put("wsUser", vm.store.username).put("tmdbKey", vm.tmdbKey).put("osKey", vm.store.osKey).put("pin18", vm.store.pinHash)
    val key = TvLink.call(t, "/disk/key", org.json.JSONObject(), ask = true)
    val seal = key?.optString("key").orEmpty()
    if (seal.isEmpty()) return if (key?.optBoolean("pair") == true) "Spáruj telefon s televizí a pošli to znovu." else "Televize neodpověděla."
    val body = org.json.JSONObject()
        .put("login", Disks.Seal.closeText(seal, login.toString()))
        .put("osLangs", vm.store.osLangs)
        .put("theme", vm.themeMode)
        .put("dynamic", vm.dynamicColor)
        .apply {
            val pp = ctx.getSharedPreferences("prehravac", android.content.Context.MODE_PRIVATE)
            put("subSize", pp.getFloat("velikost_titulku", 1.0f).toDouble())
            put("subBg", pp.getBoolean("pozadi_titulku", false))
        }
    val disks = Disks.read(ctx)
    if (disks.isNotEmpty()) body.put("disk", Disks.Seal.close(seal, disks))
    body.put("stations", Disks.Seal.closeText(seal, Stations.export(ctx)))
    return if (TvLink.post(t, "/sync", body)) "Nastavení posláno do televize ${t.name} ✔" else "Televize neodpověděla."
}
