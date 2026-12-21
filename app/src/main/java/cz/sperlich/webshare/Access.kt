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
import okhttp3.OkHttpClient
import okhttp3.Request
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

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pristup", Context.MODE_PRIVATE)

    /** Kód zařízení, např. 7F3A-91C2 (stejný i po přeinstalování appky). */
    fun deviceCode(ctx: Context): String {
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
        myName = found
        if (!enabled || found != null) {
            prefs(ctx).edit().putLong("ok", System.currentTimeMillis()).apply()
            state = State.ALLOWED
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
                        OutlinedTextField(
                            value = name, onValueChange = { name = it.take(40) }, singleLine = true,
                            label = { Text("Přezdívka nebo jméno") },
                            placeholder = { Text("např. Zuzka") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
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
                        ) { Text("📨 Poslat zprávu autorovi") }
                        TextButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("kód", Access.requestText(ctx, name.ifBlank { "?" })))
                            Toast.makeText(ctx, "Žádost zkopírována", Toast.LENGTH_SHORT).show()
                        }, modifier = Modifier.fillMaxWidth()) { Text("Zkopírovat žádost") }
                    } else {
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
