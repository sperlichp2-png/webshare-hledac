package cz.sperlich.webshare

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Aktualizace appky přímo z vydání na GitHubu (telefon i televize). */
object Updater {
    private const val API = "https://api.github.com/repos/sperlichp2-png/webshare-hledac/releases/latest"
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** Číslo novější verze, nebo null, když je appka aktuální. */
    var newVersion by mutableStateOf<String?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var message by mutableStateOf<String?>(null)
    private var apkUrl: String? = null
    private var checkedOnce = false

    /** a > b ? (porovnání čísel verzí 1.10.0 vs 1.9.0) */
    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    suspend fun checkOnce() {
        if (checkedOnce) return
        checkedOnce = true
        check()
    }

    /** Zjistí poslední vydání na GitHubu. Vrátí true, když je k dispozici novější verze. */
    suspend fun check(): Boolean {
        checking = true
        try {
            val (ver, url) = withContext(Dispatchers.IO) {
                val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                    val j = JSONObject(r.body?.string() ?: "{}")
                    val tag = j.optString("tag_name").removePrefix("v")
                    val assets = j.optJSONArray("assets")
                    var u: String? = null
                    if (assets != null) for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk")) u = a.optString("browser_download_url")
                    }
                    tag to u
                }
            }
            apkUrl = url
            newVersion = if (url != null && ver.isNotEmpty() && isNewer(ver, BuildConfig.VERSION_NAME)) ver else null
            return newVersion != null
        } catch (e: Exception) {
            return false
        } finally {
            checking = false
        }
    }

    /** Stáhne novou verzi a otevře instalaci (stačí potvrdit „Instalovat“). */
    suspend fun downloadAndInstall(ctx: Context) {
        if (downloading) return
        message = null
        if (apkUrl == null && !check()) {
            message = "Máš nejnovější verzi ${BuildConfig.VERSION_NAME}."
            return
        }
        // Android 8+: appka potřebuje jednou povolit „Instalovat neznámé aplikace“.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            message = "Povol appce instalaci aktualizací (otevřelo se nastavení) a pak klepni na Aktualizovat znovu."
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: ActivityNotFoundException) {
                // nastavení neexistuje – zkusit rovnou instalaci
            }
            return
        }
        val url = apkUrl ?: return
        downloading = true
        progress = 0f
        try {
            val file = withContext(Dispatchers.IO) {
                val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val f = File(dir, "WebshareHledac-${newVersion ?: "nova"}.apk")
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                    val body = r.body ?: throw Exception("prázdná odpověď")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        f.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                read += n
                                if (total > 0) {
                                    val pr = read.toFloat() / total
                                    withContext(Dispatchers.Main) { progress = pr }
                                }
                            }
                        }
                    }
                }
                f
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            message = "Stažení aktualizace se nepovedlo. Zkus to znovu."
        } finally {
            downloading = false
        }
    }
}

/** Lišta nahoře, když je na GitHubu novější verze. */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ver = Updater.newVersion
    val msg = Updater.message
    if (Move.oldIsUseless(ctx)) Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Data jsou převzatá, starou appku už nepotřebuješ.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            PlainButton("Odinstalovat starou") { Move.uninstall(ctx, Move.OLD) }
        }
    }
    if (ver == null && msg == null) return
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ver != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "🆕 Nová verze $ver (máš ${BuildConfig.VERSION_NAME})",
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !Updater.downloading,
                        onClick = { scope.launch { Updater.downloadAndInstall(ctx) } },
                        modifier = Modifier.focusRing(MaterialTheme.shapes.extraLarge),
                    ) { Text(if (Updater.downloading) "Stahuji…" else "Aktualizovat") }
                }
                if (Updater.downloading) {
                    LinearProgressIndicator(progress = { Updater.progress }, modifier = Modifier.fillMaxWidth())
                }
            }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
