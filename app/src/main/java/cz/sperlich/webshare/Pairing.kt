package cz.sperlich.webshare

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Spárování telefonu s televizí. Televize ukáže šestimístný kód, telefon ho opíše a televize si zapamatuje
 * otisk jeho náhodného klíče. Bez klíče televize žádný příkaz neprovede.
 */
object Pairing {
    const val HEADER = "X-PvS-Klic"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("parovani", Context.MODE_PRIVATE)
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    // ---------- telefon ----------
    /** Televize, která chce spárovat (otevře dialog), a co po spárování zopakovat. */
    var asking by mutableStateOf<TvTarget?>(null)
    var retry: (() -> Unit)? = null

    @Synchronized
    fun key(ctx: Context): String {
        prefs(ctx).getString("klic", null)?.let { return it }
        val b = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val k = b.joinToString("") { "%02x".format(it) }
        prefs(ctx).edit().putString("klic", k).commit()
        return k
    }

    fun paired(ctx: Context) = prefs(ctx).getBoolean("hotovo", false)
    fun setPaired(ctx: Context) = prefs(ctx).edit().putBoolean("hotovo", true).apply()

    // ---------- televize ----------
    /** Kód právě ukázaný na televizi. */
    var tvCode by mutableStateOf<String?>(null)
    var tvVersion by mutableIntStateOf(0)
    private var codeUntil = 0L
    private var tries = 0
    private var blockedUntil = 0L

    private fun list(ctx: Context): JSONObject = try { JSONObject(prefs(ctx).getString("telefony", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    fun phones(ctx: Context): List<String> { tvVersion; return list(ctx).let { o -> o.keys().asSequence().map { o.optString(it) }.toList() } }

    fun allowed(ctx: Context, key: String?) = !key.isNullOrEmpty() && list(ctx).has(sha(key))

    fun forgetAll(ctx: Context) {
        prefs(ctx).edit().remove("telefony").apply()
        tvVersion++
    }

    /** Vrátí nový kód, nebo null, když je po několika špatných pokusech přestávka. */
    @Synchronized
    fun start(): String? {
        val now = System.currentTimeMillis()
        if (now < blockedUntil) return null
        tvCode?.let { if (now < codeUntil) return it }
        val c = "%06d".format(SecureRandom().nextInt(1_000_000))
        tvCode = c
        codeUntil = now + 180_000
        tries = 0
        return c
    }

    @Synchronized
    fun finish(ctx: Context, code: String, key: String, phone: String): Boolean {
        val now = System.currentTimeMillis()
        val good = tvCode
        if (good == null || now > codeUntil || key.length < 32) return false
        if (code != good) {
            if (++tries >= 5) {
                tvCode = null
                blockedUntil = now + 60_000
            }
            return false
        }
        prefs(ctx).edit().putString("telefony", list(ctx).put(sha(key), phone.take(40)).toString()).apply()
        tvCode = null
        tvVersion++
        return true
    }
}

/** Telefon: opsat kód z televize. */
@Composable
fun PairDialog() {
    val t = Pairing.asking ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember(t) { mutableStateOf("") }
    var busy by remember(t) { mutableStateOf(false) }
    var error by remember(t) { mutableStateOf<String?>(null) }
    val phone = remember { "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}" }
    LaunchedEffect(t) {
        val r = TvLink.call(t, "/pair/start", JSONObject().put("phone", phone))
        if (r?.optBoolean("ok") != true) error = r?.optString("error")?.ifEmpty { null } ?: "Televize neodpověděla."
    }
    fun close() {
        Pairing.asking = null
        Pairing.retry = null
    }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Spárovat s televizí") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Na televizi ${t.name} se ukázal kód. Opiš ho sem, stačí jednou.")
                TvOutlinedTextField(
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, singleLine = true,
                    label = { Text("Kód z televize") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = code.length == 6 && !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    val r = TvLink.call(t, "/pair", JSONObject().put("code", code).put("key", Pairing.key(ctx)).put("phone", phone))
                    busy = false
                    if (r?.optBoolean("ok") == true) {
                        Pairing.setPaired(ctx)
                        TvDiscovery.saveLast(ctx, t)
                        val again = Pairing.retry
                        close()
                        android.widget.Toast.makeText(ctx, "Spárováno s televizí ${t.name}", android.widget.Toast.LENGTH_SHORT).show()
                        again?.invoke()
                    } else error = if (r == null) "Televize neodpověděla." else "Kód nesedí nebo už vypršel."
                }
            }) { Text(if (busy) "Ověřuji…" else "Spárovat") }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text("Zrušit") } },
    )
}

/** Televize: ukázat kód (když je appka otevřená; jinak ho ukáže krátká zpráva přes obraz). */
@Composable
fun PairCodeDialog() {
    val code = Pairing.tvCode ?: return
    LaunchedEffect(code) {
        kotlinx.coroutines.delay(180_000)
        if (Pairing.tvCode == code) Pairing.tvCode = null
    }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = { Pairing.tvCode = null },
        title = { Text("Spárování telefonu") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Opiš kód do telefonu:")
                Text(code.chunked(3).joinToString(" "), fontFamily = Wide, fontSize = 48.sp, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = { TextButton(onClick = { Pairing.tvCode = null }) { Text("Zrušit") } },
    )
}
