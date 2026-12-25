package cz.sperlich.webshare

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class BackupException(message: String) : Exception(message)

/** Data appky jako JSON: záloha do souboru (bez hesel) a převzetí všeho novou appkou s novým podpisem. */
object Backup {
    private val SEEN = listOf("nastaveni", "prehravac", "stanice", "disky", "profil", "oblibene_tituly", "historie_sledovani", "hlidani", "videne", "rady", "pozice")
    /** Patří k tomuhle zařízení, do souboru nesmí. */
    private val DEVICE = listOf("parovani", "pristup", "synchronizace")
    private val SECRET_KEYS = setOf("pin18", "device_uuid")
    private const val APP = "PvS Cinema"

    private fun files(all: Boolean) = SEEN.flatMap { n -> Profile.entries.map { n + it.suffix } }.distinct() + if (all) DEVICE else emptyList()

    fun pack(p: SharedPreferences, skip: Set<String> = emptySet()): JSONObject = JSONObject().also { o ->
        p.all.forEach { (k, v) ->
            if (k !in skip) when (v) {
                is Boolean -> o.put(k, JSONArray().put("b").put(v))
                is Int -> o.put(k, JSONArray().put("i").put(v))
                is Long -> o.put(k, JSONArray().put("l").put(v.toString()))
                is Float -> o.put(k, JSONArray().put("f").put(v.toString()))
                is String -> o.put(k, JSONArray().put("s").put(v))
                is Set<*> -> o.put(k, JSONArray().put("n").put(JSONArray(v)))
            }
        }
    }

    fun unpack(o: JSONObject, e: SharedPreferences.Editor) {
        o.keys().forEach { k ->
            val a = o.getJSONArray(k)
            when (a.getString(0)) {
                "b" -> e.putBoolean(k, a.getBoolean(1))
                "i" -> e.putInt(k, a.getInt(1))
                "l" -> e.putLong(k, a.getString(1).toLong())
                "f" -> e.putFloat(k, a.getString(1).toFloat())
                "s" -> e.putString(k, a.getString(1))
                "n" -> e.putStringSet(k, a.getJSONArray(1).let { s -> List(s.length()) { s.getString(it) }.toSet() })
            }
        }
        e.commit()
    }

    /** Bez položek 18+: soubor zálohy si může otevřít kdokoli. */
    private fun clean(text: String): String = try {
        val a = JSONArray(text)
        JSONArray((0 until a.length()).map { a.get(it) }.filter { o -> o !is JSONObject || !(o.optBoolean("adult") || NameParser.looksAdult(o.optString("name") + " " + o.optString("title"))) }).toString()
    } catch (e: JSONException) { text }

    /** Adresa, ve které je jméno a heslo k IPTV. */
    fun hasLogin(url: String) = Regex("(?i)://[^/@]+@|/live/[^/]+/[^/]+/|[?&](user|username|pass|password|token|auth)=").containsMatchIn(url)

    /** secrets = všechno včetně přihlášení a hesel; jen pro převzetí novou appkou, nikdy do souboru. */
    fun dump(ctx: Context, secrets: Boolean): JSONObject {
        val app = ctx.applicationContext ?: ctx
        val prefs = JSONObject()
        files(secrets).forEach { n ->
            val o = pack(app.getSharedPreferences(n, Context.MODE_PRIVATE), if (secrets) emptySet() else SECRET_KEYS)
            if (!secrets) o.keys().asSequence().toList().filter { it.startsWith("oblibene") || it == "tituly" }.forEach { k -> o.getJSONArray(k).let { if (it.getString(0) == "s") it.put(1, clean(it.getString(1))) } }
            if (o.length() > 0) prefs.put(n, o)
        }
        val out = JSONObject().put("app", APP).put("format", 1).put("cas", System.currentTimeMillis()).put("prefs", prefs)
        if (secrets) {
            out.put("ucet", Storage(app).pack()).put("kod", Access.deviceCode(app))
            File(app.filesDir, "disky_klice").let { if (it.exists()) out.put("disky_klice", it.readText()) }
        } else out.put("stanice", JSONArray(Stations.own(app).filter { !hasLogin(it.url) && !hasLogin(it.ref) }.map { it.json() }))
        return out
    }

    fun restore(ctx: Context, text: String, secrets: Boolean) {
        val app = ctx.applicationContext ?: ctx
        try {
            val o = JSONObject(text)
            if (o.optString("app") != APP) throw BackupException("Tohle není záloha PvS Cinema.")
            if (o.optInt("format") != 1) throw BackupException("Záloha je z novější verze. Nejdřív aktualizuj appku.")
            val prefs = o.getJSONObject("prefs")
            val known = files(secrets)
            prefs.keys().asSequence().filter { it in known }.forEach { n -> unpack(prefs.getJSONObject(n), app.getSharedPreferences(n, Context.MODE_PRIVATE).edit()) }
            if (secrets) {
                Storage(app).unpack(o.getJSONObject("ucet"))
                app.getSharedPreferences("pristup", Context.MODE_PRIVATE).edit().putString("kod", o.getString("kod")).commit()
                o.optString("disky_klice").takeIf { it.isNotEmpty() }?.let { File(app.filesDir, "disky_klice").writeText(it) }
            } else o.optJSONArray("stanice")?.let { a -> Stations.add(app, List(a.length()) { Station.of(a.getJSONObject(it)) }) }
        } catch (e: JSONException) {
            throw BackupException("Soubor zálohy je poškozený nebo to není záloha.")
        } catch (e: NumberFormatException) {
            throw BackupException("Soubor zálohy je poškozený.")
        }
    }

    /** Čistý start, ať se všude načtou nová data. */
    fun restart(ctx: Context) {
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Runtime.getRuntime().exit(0)
    }
}

/**
 * Přechod na nový podpis. Nová appka má jiný název balíčku, nainstaluje se vedle staré a data si z ní převezme.
 * Stará je vydá jen balíčku NEW podepsanému klíčem, jehož otisk je v pristup.json na GitHubu.
 */
object Move {
    const val OLD = "cz.sperlich.webshare"
    const val NEW = "cz.sperlich.webshare.cinema"
    private val data: Uri = Uri.parse("content://$OLD.prevod/data")
    private val version = mutableIntStateOf(0)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("prevod", Context.MODE_PRIVATE)
    private fun mark(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("hotovo", on).commit(); android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ } }
    private fun done(ctx: Context): Boolean { version.intValue; return prefs(ctx).getBoolean("hotovo", false) }

    fun installed(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (e: PackageManager.NameNotFoundException) { false }

    /** Nová appka, která ještě nepřevzala data ze staré. */
    fun waiting(ctx: Context) = ctx.packageName == NEW && !done(ctx) && installed(ctx, OLD)
    /** Stará appka, jejíž data už má nová. */
    fun left(ctx: Context) = ctx.packageName == OLD && done(ctx) && installed(ctx, NEW)
    /** Nová appka je hotová a stará je tu zbytečně. */
    fun oldIsUseless(ctx: Context) = ctx.packageName == NEW && done(ctx) && installed(ctx, OLD)

    fun skip(ctx: Context) = mark(ctx, true)
    fun stay(ctx: Context) { mark(ctx, false); if (isTvDevice(ctx)) TvReceiverService.start(ctx) }

    /** Stará appka končí: přijímač v televizi i práce na pozadí patří nové. */
    fun leave(ctx: Context) {
        mark(ctx, true)
        ctx.stopService(Intent(ctx, TvReceiverService::class.java))
        try { androidx.work.WorkManager.getInstance(ctx).cancelAllWork() } catch (e: IllegalStateException) { /* nic nečeká */ }
    }

    /** Převezme data. Blokující; null = hotovo, jinak co se nepovedlo. */
    fun pull(ctx: Context): String? = try {
        val text = ctx.contentResolver.openInputStream(data)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        if (text.isEmpty()) "Stará appka data nevydala. Funguje internet? Zkus to znovu."
        else {
            Backup.restore(ctx, text, secrets = true)
            try { ctx.contentResolver.call(data, "hotovo", null, null) } catch (e: Exception) { /* stará appka jen zůstane zapnutá */ }
            mark(ctx, true)
            null
        }
    } catch (e: SecurityException) {
        "Stará appka data nevydala: ${e.message}"
    } catch (e: IOException) {
        // Stará verze, která předávání ještě neumí.
        "Nejdřív otevři starou appku PvS Cinema a aktualizuj ji na verzi 1.42.0 nebo novější."
    } catch (e: IllegalArgumentException) {
        "Nejdřív otevři starou appku PvS Cinema a aktualizuj ji na verzi 1.42.0 nebo novější."
    } catch (e: BackupException) { e.message }

    fun open(ctx: Context, pkg: String) {
        val pm = ctx.packageManager
        (pm.getLaunchIntentForPackage(pkg) ?: pm.getLeanbackLaunchIntentForPackage(pkg))?.let { ctx.startActivity(it) }
    }

    fun uninstall(ctx: Context, pkg: String) = try {
        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: android.content.ActivityNotFoundException) {
        Toast.makeText(ctx, "Odinstaluj ji v nastavení zařízení, v části Aplikace.", Toast.LENGTH_LONG).show()
    }

    /** Otisk jediného podpisu balíčku, nebo null. */
    @Suppress("DEPRECATION")
    fun signer(ctx: Context, pkg: String): String? {
        val pm = ctx.packageManager
        val s = if (Build.VERSION.SDK_INT >= 28) pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.takeIf { !it.hasMultipleSigners() }?.apkContentsSigners
        else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        return s?.singleOrNull()?.let { c -> MessageDigest.getInstance("SHA-256").digest(c.toByteArray()).joinToString("") { "%02x".format(it) } }
    }
}

/** Vydává data nové appce. Před každým vydáním ověří, že si o ně říká opravdu ona. */
class MoveProvider : ContentProvider() {
    private fun check(): Context {
        val ctx = context!!.applicationContext
        val caller = ctx.packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        if (ctx.packageName != Move.OLD || caller.toList() != listOf(Move.NEW)) throw SecurityException("cizí aplikace")
        val expected = Access.newSigner() ?: throw SecurityException("nepodařilo se ověřit novou appku na internetu")
        if (Move.signer(ctx, Move.NEW) != expected) throw SecurityException("nová appka má neznámý podpis")
        return ctx
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = check()
        val bytes = Backup.dump(ctx, secrets = true).toString().toByteArray()
        val (read, write) = ParcelFileDescriptor.createPipe()
        kotlin.concurrent.thread { try { ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(bytes) } } catch (e: IOException) { /* druhá strana skončila */ } }
        return read
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == "hotovo") Move.leave(check())
        return null
    }

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

@Composable
private fun Centered(title: String, text: String, content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().systemBarsPadding(), contentAlignment = Alignment.Center) {
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        content()
    }
}

/** Nová appka při prvním spuštění: převezme data ze staré. */
@Composable
fun MoveInScreen() {
    val ctx = LocalContext.current
    var again by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(again) {
        problem = null
        val r = withContext(Dispatchers.IO) { Move.pull(ctx.applicationContext) }
        if (r == null) Backup.restart(ctx.applicationContext) else problem = r
    }
    val p = problem
    if (p == null) Centered("Stěhuji tvoje data", "Přebírám přihlášení, oblíbené, historii a nastavení ze staré appky.") { CircularProgressIndicator() }
    else Centered("Stěhování se nepovedlo", p) {
        FocusFirst(first, Unit)
        AmberButton("Zkusit znovu", false, Modifier.fillMaxWidth().focusRequester(first), icon = false) { again++ }
        PlainButton("Otevřít starou appku", Modifier.fillMaxWidth()) { Move.open(ctx, Move.OLD) }
        TextButton(onClick = { Move.skip(ctx) }) { Text("Začít bez dat") }
    }
}

/** Stará appka po předání dat. */
@Composable
fun MovedScreen() {
    val ctx = LocalContext.current
    val first = remember { FocusRequester() }
    FocusFirst(first, Unit)
    Centered("Appka se přestěhovala", "Nová PvS Cinema už má všechna tvoje data. Tuhle starou můžeš odinstalovat.") {
        AmberButton("Otevřít novou", false, Modifier.fillMaxWidth().focusRequester(first), icon = false) { Move.open(ctx, Move.NEW) }
        PlainButton("Odinstalovat tuhle starou", Modifier.fillMaxWidth()) { Move.uninstall(ctx, Move.OLD) }
        TextButton(onClick = { Move.stay(ctx) }) { Text("Zůstat u staré") }
    }
}

/** Účet → Záloha. */
@Composable
fun BackupPage() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Uri?>(null) }
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            toast(
                withContext(Dispatchers.IO) {
                    try {
                        val text = Backup.dump(ctx, secrets = false).toString()
                        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IOException()
                        "Záloha je uložená ✔"
                    } catch (e: IOException) { "Zálohu se nepodařilo uložit." }
                }
            )
            busy = false
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { ask = it }
    fun launch(f: () -> Unit) = try { f() } catch (e: android.content.ActivityNotFoundException) { toast("Na tomhle zařízení není aplikace na práci se soubory.") }

    Text("Záloha obsahuje oblíbené, rozkoukané, historii, viděné, stanice a nastavení obou profilů.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    Text("Nejsou v ní hesla, přihlášení k Webshare, stanice z placeného IPTV ani nic z 18+. To po obnovení zadáš znovu.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    if (isTvDevice(ctx)) Text("V televizi většinou není kam soubor uložit. Zálohuj v telefonu, televize si data po spárování srovná s ním.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    AmberButton(if (busy) "Ukládám…" else "Uložit zálohu", busy, Modifier.fillMaxWidth(), icon = false) { launch { save.launch("PvS-Cinema-zaloha.json") } }
    PlainButton("Obnovit ze zálohy", Modifier.fillMaxWidth()) { launch { load.launch("*/*") } }
    ask?.let { uri ->
        AlertDialog(
            modifier = Modifier.tvFocusFrame(), onDismissRequest = { ask = null }, title = { Text("Obnovit data ze zálohy?") },
            text = { Text("Seznamy a nastavení v appce se přepíšou tím, co je v záloze. Appka se pak sama spustí znovu.") },
            confirmButton = {
                TextButton(onClick = {
                    ask = null
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) {
                            try {
                                val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                                Backup.restore(ctx, text, secrets = false)
                                null
                            } catch (e: IOException) { "Soubor nejde přečíst." } catch (e: BackupException) { e.message }
                        }
                        if (problem == null) Backup.restart(ctx.applicationContext) else toast(problem)
                    }
                }) { Text("Obnovit") }
            },
            dismissButton = { TextButton(onClick = { ask = null }) { Text("Zrušit") } },
        )
    }
}
