package cz.sperlich.webshare

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Přístup jen pro povolená zařízení. Seznam je v souboru pristup.json v repozitáři na GitHubu:
 * {"enabled": true, "devices": [{"code": "7F3A-91C2", "name": "Zuzana – telefon"}]}
 * Smazáním řádku se zařízení zablokuje (při dalším spuštění appky).
 */
object Access {
    private const val LIST_URL = "https://raw.githubusercontent.com/sperlichp2-png/webshare-hledac/main/pristup.json"
    private const val OFFLINE_DAYS = 7
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    enum class State { CHECKING, ALLOWED, DENIED, OFFLINE }

    var state by mutableStateOf(State.CHECKING)
        private set
    var enabled by mutableStateOf(false)
        private set
    var myName by mutableStateOf<String?>(null)
        private set
    /** Adresa serveru se žádostmi (z pristup.json), prázdná = žádosti se posílají jen zprávou. */
    var server by mutableStateOf("")
        private set
    /** Stav žádosti tohoto zařízení na serveru: none / pending / approved / denied. */
    var requestStatus by mutableStateOf("none")
        private set
    /** Počet čekajících žádostí (jen pro správce s klíčem). */
    var pendingCount by mutableStateOf(0)

    /** Adresu serveru si pamatuje i na pozadí (kontrola žádostí běží bez spuštěné appky). */
    fun loadServer(ctx: Context) {
        if (server.isEmpty()) server = prefs(ctx).getString("server", "") ?: ""
    }

    private val JSON_T = "application/json; charset=utf-8".toMediaType()

    private suspend fun call(method: String, path: String, body: JSONObject? = null, key: String = ""): JSONObject? =
        withContext(Dispatchers.IO) {
            try {
                val b = Request.Builder().url(server + path)
                if (key.isNotEmpty()) b.header("x-klic", key)
                if (method == "POST") b.post((body ?: JSONObject()).toString().toRequestBody(JSON_T)) else b.get()
                http.newCall(b.build()).execute().use { r ->
                    val txt = r.body?.string() ?: "{}"
                    if (!r.isSuccessful) JSONObject().put("error", "http${r.code}") else JSONObject(txt)
                }
            } catch (e: Exception) {
                null
            }
        }

    /** Odeslání žádosti o přístup na server. */
    suspend fun sendRequest(ctx: Context, name: String): Boolean {
        if (server.isEmpty()) return false
        val dev = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}" + if (isTvDevice(ctx)) " (televize)" else ""
        val r = call(
            "POST", "/zadost",
            JSONObject().put("code", deviceCode(ctx)).put("name", name.trim()).put("device", dev),
        )
        val st = r?.optString("status", "") ?: ""
        if (st.isNotEmpty()) requestStatus = st
        return st.isNotEmpty()
    }

    /** Vlastní přezdívka, kterou si správce dal k zařízení (jen v telefonu správce). */
    fun alias(ctx: Context, code: String): String = prefs(ctx).getString("alias_$code", "") ?: ""

    fun setAlias(ctx: Context, code: String, value: String) {
        val v = value.trim().take(40)
        prefs(ctx).edit().apply { if (v.isEmpty()) remove("alias_$code") else putString("alias_$code", v) }.apply()
    }

    class Req(val code: String, val name: String, val device: String, val status: String, val ts: Long)

    /** Seznam žádostí (správce). null = chyba/špatný klíč. */
    suspend fun adminList(key: String): List<Req>? {
        val r = call("GET", "/seznam", key = key) ?: return null
        val arr = r.optJSONArray("items") ?: return null
        val out = ArrayList<Req>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Req(o.optString("code"), o.optString("name"), o.optString("device"), o.optString("status"), o.optLong("ts")))
        }
        pendingCount = out.count { it.status == "pending" }
        return out
    }

    suspend fun adminSet(key: String, code: String, status: String): Boolean {
        val r = call("POST", "/rozhodnout", JSONObject().put("code", code).put("status", status), key)
        return r?.optBoolean("ok", false) == true
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pristup", Context.MODE_PRIVATE)

    /** Kód zařízení, např. 7F3A-91C2 (stejný i po přeinstalování appky). */
    fun deviceCode(ctx: Context): String {
        // Po přechodu na nový podpis by Android dal zařízení jiné číslo; platí dál kód ze staré appky, i s jeho schválením.
        prefs(ctx).getString("kod", null)?.let { return it }
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "neznamy"
        val hex = MessageDigest.getInstance("SHA-256").digest("pvs-cinema:$id".toByteArray())
            .joinToString("") { "%02X".format(it) }
        return hex.substring(0, 4) + "-" + hex.substring(4, 8)
    }

    /** Rychlý start: když bylo zařízení nedávno ověřené, pustit hned a ověřit na pozadí. */
    fun quickStart(ctx: Context) {
        val last = prefs(ctx).getLong("ok", 0L)
        if (System.currentTimeMillis() - last < 24 * 3600 * 1000L) state = State.ALLOWED
    }

    /** Otisk uživatelského jména Webshare (do veřejného seznamu se nepíše čitelně). */
    fun ownerHash(username: String): String =
        MessageDigest.getInstance("SHA-256").digest("pvs-owner:${username.trim().lowercase()}".toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** Otisk podpisu nové appky z GitHubu. null = není zveřejněný nebo nejde internet. Blokující. */
    fun newSigner(): String? = try {
        http.newCall(Request.Builder().url("$LIST_URL?t=${System.currentTimeMillis() / 60000}").build()).execute().use { r ->
            if (!r.isSuccessful) null else JSONObject(r.body?.string() ?: "{}").optString("podpis").lowercase().takeIf { it.length == 64 }
        }
    } catch (e: Exception) { null }

    suspend fun check(ctx: Context) {
        val code = deviceCode(ctx)
        val user = Storage(ctx).username
        val result = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url("$LIST_URL?t=${System.currentTimeMillis() / 60000}").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) null else JSONObject(r.body?.string() ?: "{}")
                }
            } catch (e: Exception) {
                null
            }
        }
        if (result == null) {
            // Bez internetu: pustit, pokud bylo zařízení ověřené v posledních dnech.
            val last = prefs(ctx).getLong("ok", 0L)
            state = if (System.currentTimeMillis() - last < OFFLINE_DAYS * 24 * 3600 * 1000L) State.ALLOWED else State.OFFLINE
            return
        }
        enabled = result.optBoolean("enabled", false)
        val devices = result.optJSONArray("devices")
        var found: String? = null
        if (devices != null) for (i in 0 until devices.length()) {
            val d = devices.optJSONObject(i) ?: continue
            if (d.optString("code").equals(code, ignoreCase = true) && !d.optBoolean("blocked", false)) {
                found = d.optString("name").ifEmpty { "povoleno" }
            }
        }
        // Zařízení přihlášená účtem správce (Webshare) mají přístup vždy.
        val owners = result.optJSONArray("owners")
        if (found == null && owners != null && user.isNotBlank()) {
            val h = ownerHash(user)
            for (i in 0 until owners.length()) if (owners.optString(i).equals(h, ignoreCase = true)) found = "správce"
        }
        server = result.optString("server", "").trim().trimEnd('/')
        prefs(ctx).edit().putString("server", server).apply()
        if (found == null && enabled && server.isNotEmpty()) {
            val st = call("GET", "/stav?code=$code")
            requestStatus = st?.optString("status", "none") ?: "none"
            if (requestStatus == "approved") found = st?.optString("name").orEmpty().ifEmpty { "povoleno" }
        }
        myName = found
        if (!enabled || found != null) {
            prefs(ctx).edit().putLong("ok", System.currentTimeMillis()).apply()
            state = State.ALLOWED
            val key = Storage(ctx).adminKey
            if (key.isNotEmpty() && server.isNotEmpty()) {
                adminList(key)
                AccessWatcher.schedule(ctx)
            }
        } else {
            prefs(ctx).edit().remove("ok").apply()
            state = State.DENIED
        }
    }

    fun requestText(ctx: Context, name: String) =
        "Ahoj, prosím o přístup do PvS Cinema.\nJméno: ${name.trim()}\nKód zařízení: ${deviceCode(ctx)}\n" +
            "Zařízení: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}" +
            if (isTvDevice(ctx)) " (televize)" else ""
}

/** Obrazovka pro zařízení, které zatím nemá přístup: formulář žádosti. */
@Composable
fun AccessScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val code = remember { Access.deviceCode(ctx) }
    var name by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val isTv = isTvDevice(ctx)

    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(cs.primaryContainer, cs.background))),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().systemBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (Access.state == Access.State.CHECKING) {
                CircularProgressIndicator()
                Text("Ověřuji přístup…")
                return@Column
            }
            Image(
                painterResource(R.drawable.logo), null,
                Modifier.size(112.dp).clip(RoundedCornerShape(24.dp)),
            )
            Text("PvS Cinema", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                if (Access.state == Access.State.OFFLINE)
                    "📶 Přístup teď nejde ověřit – připoj se k internetu a zkus to znovu."
                else if (Access.requestStatus == "pending")
                    "⏳ Žádost je odeslaná. Schválení může trvat až 20 minut – pak klepni na Zkontrolovat znovu."
                else if (Access.requestStatus == "denied")
                    "⛔ Žádost byla zamítnuta."
                else if (Access.server.isNotEmpty())
                    "🔒 Tohle zařízení zatím nemá přístup.\nNapiš své jméno a odešli žádost. Schválení může trvat až 20 minut."
                else "🔒 Tohle zařízení zatím nemá přístup.\nNapiš své jméno a pošli zprávu autorovi appky.",
                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Kód tohoto zařízení", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    Text(
                        code, fontSize = 34.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace,
                        color = cs.primary, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    )
                    if (!isTv) {
                        TvOutlinedTextField(
                            value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                            label = { Text("Přezdívka nebo jméno") },
                            placeholder = { Text("např. Zuzka") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (Access.server.isNotEmpty() && Access.requestStatus != "denied") {
                            Button(
                                enabled = name.isNotBlank() && !sending,
                                onClick = {
                                    sending = true
                                    scope.launch {
                                        val ok = Access.sendRequest(ctx, name)
                                        sending = false
                                        Toast.makeText(
                                            ctx, if (ok) "Žádost odeslána" else "Žádost se nepodařilo odeslat",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                            ) { Text(if (sending) "Odesílám…" else if (Access.requestStatus == "pending") "📨 Odeslat znovu" else "📨 Odeslat žádost") }
                        }
                        OutlinedButton(
                            enabled = name.isNotBlank(),
                            onClick = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_SUBJECT, "PvS Cinema – žádost o přístup")
                                    .putExtra(Intent.EXTRA_TEXT, Access.requestText(ctx, name))
                                try {
                                    ctx.startActivity(Intent.createChooser(send, "Poslat zprávu autorovi přes…"))
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "Není čím poslat zprávu", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("✉️ Poslat zprávu autorovi") }
                        TextButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("kód", Access.requestText(ctx, name.ifBlank { "?" })))
                            Toast.makeText(ctx, "Žádost zkopírována", Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Zkopírovat žádost") }
                    } else {
                        if (Access.server.isNotEmpty() && Access.requestStatus != "denied") {
                            Button(
                                enabled = !sending,
                                onClick = {
                                    sending = true
                                    scope.launch {
                                        val ok = Access.sendRequest(ctx, "Televize ${android.os.Build.MODEL}")
                                        sending = false
                                        Toast.makeText(
                                            ctx, if (ok) "Žádost odeslána" else "Žádost se nepodařilo odeslat",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp).focusRing(MaterialTheme.shapes.extraLarge),
                            ) { Text(if (sending) "Odesílám…" else "📨 Odeslat žádost") }
                        }
                        Text(
                            "Pošli autorovi appky tenhle kód a jméno televize (např. „TV obývák“). " +
                                "Po povolení zvol Zkontrolovat znovu.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            OutlinedButton(
                enabled = !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        Access.check(ctx)
                        checking = false
                        if (Access.state != Access.State.ALLOWED) {
                            Toast.makeText(ctx, "Zatím nepovoleno", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().focusRing(MaterialTheme.shapes.extraLarge),
            ) { Text(if (checking) "Kontroluji…" else "🔄 Zkontrolovat znovu") }
            Spacer(Modifier.height(8.dp))
        }
    }
}


/** Správa žádostí o přístup (jen pro správce, který zadal klíč k serveru). */
@Composable
fun AdminRequests() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val st = remember { Storage(ctx) }
    var key by remember { mutableStateOf(st.adminKey) }
    val notifPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }
    var keyField by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<Access.Req>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Access.Req?>(null) }
    var aliasField by remember { mutableStateOf("") }
    var aliasVersion by remember { mutableStateOf(0) }

    editing?.let { r ->
        androidx.compose.material3.AlertDialog(
            modifier = Modifier.tvFocusFrame(),
            onDismissRequest = { editing = null },
            title = { Text("Moje přezdívka") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${r.code} · uvedeno: ${r.name.ifEmpty { "(bez jména)" }}", style = MaterialTheme.typography.bodySmall)
                    TvOutlinedTextField(
                        value = aliasField, onValueChange = { aliasField = it.take(40) }, singleLine = true,
                        label = { Text("Kdo to je") }, modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.focusRing(RoundedCornerShape(50)),
                    onClick = { Access.setAlias(ctx, r.code, aliasField); aliasVersion++; editing = null },
                ) { Text("Uložit") }
            },
            dismissButton = {
                TextButton(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = { editing = null }) { Text("Zrušit") }
            },
        )
    }

    fun load() {
        if (key.isEmpty()) return
        busy = true
        scope.launch {
            val r = Access.adminList(key)
            busy = false
            if (r == null) error = "Nepodařilo se načíst – zkontroluj klíč a internet." else { error = null; items = r }
        }
    }
    LaunchedEffect(key) { load() }
    LaunchedEffect(Unit) {
        if (key.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 33) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    fun decide(code: String, status: String) {
        scope.launch {
            val ok = Access.adminSet(key, code, status)
            if (!ok) Toast.makeText(ctx, "Nepodařilo se uložit", Toast.LENGTH_SHORT).show()
            load()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Žádosti o přístup", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (key.isEmpty()) {
            Text(
                "Zadej klíč správce (ten, který sis nastavil v Cloudflare jako KLIC). Zůstane jen v tomto zařízení.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            TvOutlinedTextField(
                value = keyField, onValueChange = { keyField = it.trim() }, singleLine = true,
                label = { Text("Klíč správce") }, modifier = Modifier.fillMaxWidth(),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
            Button(enabled = keyField.isNotEmpty(), onClick = {
                st.adminKey = keyField; key = keyField; keyField = ""
                AccessWatcher.schedule(ctx)
                if (android.os.Build.VERSION.SDK_INT >= 33) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }) { Text("Uložit klíč") }
            Text(
                "Po uložení klíče ti appka bude oznamovat nové žádosti (kontroluje zhruba co 15 minut).",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            )
            return@Column
        }
        error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(modifier = Modifier.focusRing(RoundedCornerShape(50)), enabled = !busy, onClick = { load() }) { Text(if (busy) "Načítám…" else "🔄 Obnovit") }
            TextButton(onClick = { st.adminKey = ""; key = ""; items = null; AccessWatcher.cancel(ctx) }) { Text("Odhlásit klíč") }
        }
        val list = items ?: emptyList()
        if (items != null && list.isEmpty()) {
            Text("Žádné žádosti.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        for (r in list) {
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val alias = remember(r.code, aliasVersion) { Access.alias(ctx, r.code) }
                    Text(alias.ifEmpty { r.name.ifEmpty { "(bez jména)" } }, fontWeight = FontWeight.Bold)
                    if (alias.isNotEmpty()) {
                        Text(
                            "Uvedeno v žádosti: ${r.name.ifEmpty { "(bez jména)" }}",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        modifier = Modifier.focusRing(RoundedCornerShape(50)),
                        onClick = { aliasField = alias; editing = r },
                    ) { Text(if (alias.isEmpty()) "✏️ Přidat přezdívku" else "✏️ Upravit přezdívku") }
                    Text(
                        "${r.code} · ${r.device}",
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        when (r.status) {
                            "pending" -> "⏳ Čeká na schválení"
                            "approved" -> "✔ Schváleno"
                            else -> "⛔ Zamítnuto"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (r.status != "approved") Button(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = { decide(r.code, "approved") }) { Text("Schválit") }
                        if (r.status == "pending") OutlinedButton(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = { decide(r.code, "denied") }) { Text("Zamítnout") }
                        if (r.status == "approved") OutlinedButton(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = { decide(r.code, "denied") }) { Text("Odebrat přístup") }
                        if (r.status != "pending") TextButton(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = { decide(r.code, "delete") }) { Text("Smazat") }
                    }
                }
            }
        }
    }
}
