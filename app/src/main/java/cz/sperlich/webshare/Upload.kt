package cz.sperlich.webshare

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Jedno nahrávání. sent = kolik bajtů server potvrdil; od nich se po přerušení pokračuje. */
data class Upload(
    val id: String, val uri: String, val name: String, val folder: String, val private: Boolean, val size: Long,
    val sent: Long = 0, val state: State = State.WAITING, val msg: String = "",
) {
    enum class State { WAITING, RUNNING, FINISHING, DONE, FAILED }

    val active get() = state == State.WAITING || state == State.RUNNING || state == State.FINISHING
}

/** Fronta nahrávání. Je uložená, takže přežije zavření appky i restart telefonu. */
object Uploads {
    private val version = mutableIntStateOf(0)
    private var cache: List<Upload>? = null
    /** Průběžně odeslané bajty právě nahrávaného souboru a rychlost (B/s); na disk se nepíšou. */
    @Volatile var live: Triple<String, Long, Long>? = null
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("nahravani", Context.MODE_PRIVATE)
    private fun changed() = android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }

    @Synchronized
    fun read(ctx: Context): List<Upload> = cache ?: try {
        JSONArray(prefs(ctx).getString("fronta", "[]")).let { a ->
            List(a.length()) {
                a.getJSONObject(it).let { o ->
                    Upload(
                        o.getString("id"), o.getString("uri"), o.getString("name"), o.getString("folder"), o.getBoolean("private"), o.getLong("size"),
                        o.optLong("sent"), Upload.State.valueOf(o.getString("state")), o.optString("msg"),
                    )
                }
            }
        }
    } catch (e: Exception) { emptyList() }.also { cache = it }

    fun list(ctx: Context): List<Upload> { version.intValue; return read(ctx) }

    @Synchronized
    private fun save(ctx: Context, l: List<Upload>) {
        cache = l
        val a = JSONArray(l.map { u ->
            JSONObject().put("id", u.id).put("uri", u.uri).put("name", u.name).put("folder", u.folder).put("private", u.private)
                .put("size", u.size).put("sent", u.sent).put("state", u.state.name).put("msg", u.msg)
        })
        prefs(ctx).edit().putString("fronta", a.toString()).commit()
        changed()
    }

    @Synchronized
    fun update(ctx: Context, id: String, f: (Upload) -> Upload) = save(ctx, read(ctx).map { if (it.id == id) f(it) else it })

    fun progress(id: String, sent: Long, speed: Long) {
        live = Triple(id, sent, speed)
        changed()
    }

    fun add(ctx: Context, uri: Uri, name: String, folder: String, private: Boolean, size: Long) {
        // Právo číst soubor i po zavření appky nebo restartu.
        try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: SecurityException) { /* některé aplikace ho nedávají */ }
        synchronized(this) { save(ctx, read(ctx).filter { it.state != Upload.State.DONE } + Upload(UUID.randomUUID().toString(), uri.toString(), name, folder, private, size)) }
        start(ctx)
    }

    fun retry(ctx: Context, id: String) {
        update(ctx, id) { it.copy(state = Upload.State.WAITING, msg = "") }
        start(ctx)
    }

    /** Zruší nahrávání, nebo uklidí hotové. */
    fun remove(ctx: Context, id: String) {
        val u = read(ctx).firstOrNull { it.id == id } ?: return
        synchronized(this) { save(ctx, read(ctx).filter { it.id != id }) }
        if (u.active) { WorkManager.getInstance(ctx).cancelUniqueWork(WORK); if (read(ctx).any { it.active }) start(ctx, ExistingWorkPolicy.REPLACE) }
    }

    private const val WORK = "nahravani"

    /** Když se zrovna nahrává, další práce počká; jinak se začne hned a nečeká se na odložený pokus. */
    private fun policy(ctx: Context) = if (read(ctx).any { it.state == Upload.State.RUNNING || it.state == Upload.State.FINISHING }) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE

    /** Spustí (nebo po pádu obnoví) práci, když je ve frontě co dělat. */
    fun start(ctx: Context, policy: ExistingWorkPolicy = policy(ctx)) {
        if (read(ctx).none { it.active }) return
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, policy, req)
    }
}

/** Odeslání souboru po částech tak, jak to dělá web Webshare: každá část nese svou pozici (offset) a celkovou velikost. */
class Uploader(private val url: String, private val token: String, private val chunk: Long = CHUNK, private val pause: (Int) -> Long = { PAUSES[it] }) {
    /** Server odpověděl, že soubor nepřijme; opakovat nemá smysl. */
    class Refused(msg: String) : Exception(msg)

    /** Vrátí ident souboru; prázdný = server přijal všechno, ale ident neposlal (hledá se pak ve složce). */
    suspend fun send(u: Upload, open: (Long) -> InputStream, onBytes: (Long) -> Unit, onChunk: (Long) -> Unit): String {
        var offset = u.sent.coerceIn(0, u.size)
        if (offset >= u.size) offset = 0
        var fails = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val len = minOf(chunk, u.size - offset)
            val answer = try {
                post(u, offset, len, open, onBytes)
            } catch (e: EOFException) {
                throw e
            } catch (e: java.io.FileNotFoundException) {
                throw e
            } catch (e: IOException) {
                // Výpadek: počkat a poslat stejnou část znovu. Hotové části se neposílají.
                if (fails >= PAUSES.size) throw e
                onBytes(offset)
                delay(pause(fails++))
                continue
            }
            fails = 0
            offset += len
            onChunk(offset)
            if (offset >= u.size) return answer
        }
    }

    private suspend fun post(u: Upload, offset: Long, len: Long, open: (Long) -> InputStream, onBytes: (Long) -> Unit): String {
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("name", enc(u.name))
            .addFormDataPart("wst", token)
            .addFormDataPart("folder", enc(u.folder.trimEnd('/') + "/"))
            .addFormDataPart("private", if (u.private) "1" else "0")
            .addFormDataPart("adult", "0")
            .addFormDataPart("total", u.size.toString())
            .addFormDataPart("offset", offset.toString())
            .addFormDataPart("file", u.name, Part(open, offset, len, onBytes))
            .build()
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json, text/plain, */*").post(body).build())
        val (code, raw) = coroutineScope {
            // Zrušení práce musí přerušit i právě probíhající odesílání nebo čekání na odpověď.
            val killer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
            try {
                withContext(Dispatchers.IO) { call.execute().use { it.code to it.body?.string().orEmpty() } }
            } finally {
                killer.cancel()
            }
        }
        if (code >= 500 || code == 408 || code == 429) throw IOException("HTTP $code")
        if (code !in 200..299) throw Refused("Webshare nahrávání odmítl (HTTP $code)")
        error(raw)?.let { throw Refused(it) }
        return ident(raw)
    }

    private class Part(val open: (Long) -> InputStream, val offset: Long, val len: Long, val onBytes: (Long) -> Unit) : RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength() = len
        override fun isOneShot() = true
        override fun writeTo(sink: okio.BufferedSink) {
            open(offset).use { inp ->
                val buf = ByteArray(128 * 1024)
                var left = len
                while (left > 0) {
                    val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw EOFException("Soubor je kratší, než měl být")
                    sink.write(buf, 0, n)
                    left -= n
                    onBytes(offset + len - left)
                }
            }
        }
    }

    companion object {
        const val CHUNK = 64L * 1024 * 1024
        private val PAUSES = longArrayOf(3_000, 10_000, 30_000, 60_000, 60_000)

        // Bez tichého opakování uvnitř OkHttp: to by poslalo data znovu a ukazatel by stál.
        private val client by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.MINUTES).retryOnConnectionFailure(false).build()
        }

        fun ident(raw: String): String = Regex("<ident>([^<]+)</ident>").find(raw)?.groupValues?.get(1)
            ?: Regex("\"ident\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1).orEmpty()

        /** Chybová hláška serveru; null = v pořádku. */
        fun error(raw: String): String? {
            if (ident(raw).isNotEmpty()) return null
            val o = try { JSONObject(raw) } catch (e: Exception) { null }
            val err = o?.opt("error")?.takeIf { it != JSONObject.NULL && it != false && it != "" }
            if (err != null) return (err as? JSONObject)?.let { it.optString("message").ifEmpty { "chyba " + it.optString("code") } } ?: err.toString()
            if (Regex("<status>\\s*(FATAL|ERROR)").containsMatchIn(raw)) return Regex("<message>([^<]+)</message>").find(raw)?.groupValues?.get(1) ?: "Webshare nahrávání odmítl"
            return null
        }
    }
}

/** Nahrává na pozadí jako služba s oznámením, takže appku jde zavřít nebo zamknout telefon. */
class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app = applicationContext
    private val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Nahrávání na Webshare", NotificationManager.IMPORTANCE_LOW))
        while (true) {
            val u = Uploads.read(app).firstOrNull { it.active } ?: break
            try { setForeground(info(u, u.sent, 0)) } catch (e: IllegalStateException) { /* na pozadí službu nejde spustit, poběží bez ní */ }
            try {
                run(u)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Uploader.Refused) {
                // Navázání mohlo selhat proto, že server mezitím rozdělané nahrávání zahodil: jednou zkusit od začátku.
                if (u.sent > 0) Uploads.update(app, u.id) { it.copy(sent = 0, state = Upload.State.WAITING) }
                else fail(u, e.message.orEmpty())
            } catch (e: SecurityException) {
                fail(u, "Telefon už nedovolí soubor číst, vyber ho znovu.")
            } catch (e: java.io.FileNotFoundException) {
                fail(u, "Soubor v telefonu už není.")
            } catch (e: EOFException) {
                fail(u, "Soubor se během nahrávání změnil, vyber ho znovu.")
            } catch (e: Exception) {
                // Spojení je pryč delší dobu. Systém práci spustí znovu a naváže se na potvrzené části.
                if (runAttemptCount < 20) {
                    Uploads.update(app, u.id) { it.copy(state = Upload.State.WAITING, msg = "Čekám na připojení…") }
                    return@withContext Result.retry()
                }
                fail(u, "Spojení s Webshare se nedaří obnovit.")
            }
        }
        Result.success()
    }

    private suspend fun run(u: Upload) {
        val st = Storage(app)
        val api = WebshareApi(st.token, st.deviceUuid)
        Uploads.update(app, u.id) { it.copy(state = Upload.State.RUNNING, msg = "") }
        val url = try { api.uploadUrl() } catch (e: WebshareException) { if (Rescue.hopeless(e) && e.code.isEmpty()) throw IOException(e.message) else throw Uploader.Refused(e.message.orEmpty()) }
        var shown = 0L
        val began = System.currentTimeMillis()
        // Všechno už odesláno a appku mezitím systém ukončil: jen ověřit výsledek, neposílat znovu.
        val ident = if (u.sent >= u.size) "" else Uploader(url, st.token).send(
            u, open = { at -> stream(Uri.parse(u.uri), at) },
            onBytes = { sent ->
                val now = System.currentTimeMillis()
                if (now - shown > 700) {
                    shown = now
                    val speed = (sent - u.sent).coerceAtLeast(0) * 1000 / (now - began).coerceAtLeast(1)
                    Uploads.progress(u.id, sent, speed)
                    nm.notify(ID, info(u, sent, speed).notification)
                }
            },
            onChunk = { sent -> Uploads.update(app, u.id) { it.copy(sent = sent, state = if (sent >= u.size) Upload.State.FINISHING else Upload.State.RUNNING) } },
        )
        // Hotovo je, až když je soubor opravdu ve složce.
        Uploads.update(app, u.id) { it.copy(state = Upload.State.FINISHING) }
        val ok = try { settle(api, u, ident) } catch (e: WebshareException) { ident.isNotEmpty() }
        if (!ok && ident.isEmpty()) {
            Uploads.update(app, u.id) { it.copy(sent = 0) }
            return fail(u, "Webshare soubor přijal, ale nepotvrdil ho. Podívej se za chvíli do složky, jestli tam je.")
        }
        Uploads.update(app, u.id) { it.copy(sent = u.size, state = Upload.State.DONE, msg = if (ok) "" else "Ve složce se objeví, až ho Webshare zpracuje.") }
        note(u.name, "Nahráno na Webshare", u.id)
    }

    /** Najde nahraný soubor; když skončil jinde nebo pod jiným jménem, opraví to. */
    private suspend fun settle(api: WebshareApi, u: Upload, ident: String): Boolean {
        fun List<WsFile>.mine() = if (ident.isNotEmpty()) firstOrNull { it.ident == ident } else firstOrNull { it.size == u.size }
        for (wait in longArrayOf(0, 4_000, 10_000, 20_000, 30_000)) {
            delay(wait)
            api.myFiles(u.folder, u.private, "created", "desc").files.mine()?.let { f ->
                if (f.name != u.name) api.renameFile(f.ident, u.name)
                return true
            }
            if (ident.isNotEmpty() && WsPath.parts(u.folder).isNotEmpty()) api.myFiles("/", u.private, "created", "desc").files.mine()?.let { f ->
                api.moveFile(WsPath.join("/", f.name), u.private, u.folder, u.private)
                if (f.name != u.name) api.renameFile(f.ident, u.name)
                return true
            }
        }
        return false
    }

    private fun stream(uri: Uri, at: Long): InputStream {
        val fd = app.contentResolver.openFileDescriptor(uri, "r")
        if (fd != null) try {
            val s = android.os.ParcelFileDescriptor.AutoCloseInputStream(fd)
            s.channel.position(at)
            return s
        } catch (e: IOException) { fd.close() }
        // Zdroj, ve kterém nejde skočit na místo (cloud): přečíst a zahodit začátek.
        val s = app.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException()
        var left = at
        val buf = ByteArray(128 * 1024)
        while (left > 0) {
            val n = s.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
        }
        return s
    }

    private fun fail(u: Upload, why: String) {
        Uploads.update(app, u.id) { it.copy(state = Upload.State.FAILED, msg = why) }
        note(u.name, "Nahrání selhalo: $why", u.id)
    }

    private fun openApp() = PendingIntent.getActivity(
        app, 8, Intent(app, MainActivity::class.java).setAction(MainActivity.ACTION_FILES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun note(title: String, text: String, id: String) = nm.notify(
        id.hashCode(), NotificationCompat.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(openApp()).setAutoCancel(true).build()
    )

    override suspend fun getForegroundInfo(): ForegroundInfo = info(Uploads.read(app).firstOrNull { it.active }, 0, 0)

    private fun info(u: Upload?, sent: Long, speed: Long): ForegroundInfo {
        val size = u?.size?.coerceAtLeast(1) ?: 1
        val n = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(u?.name ?: "Nahrávání").setContentText(uploadLine(sent, size, speed))
            .setProgress(1000, (sent * 1000 / size).toInt(), false).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp()).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, n)
    }

    private companion object {
        const val CHANNEL = "nahravani"
        const val ID = 4720
    }
}

/** „37 % · 4,2 MB/s · zbývá 12 min“ */
fun uploadLine(sent: Long, size: Long, speed: Long): String {
    if (sent >= size) return "Odesláno, čekám na potvrzení od Webshare…"
    val left = if (speed > 0) (size - sent) / speed else -1
    return listOf(
        "${sent * 100 / size.coerceAtLeast(1)} %", if (speed > 0) humanSize(speed) + "/s" else "",
        if (left < 0) "" else if (left < 60) "zbývá chvilka" else if (left < 3600) "zbývá ${left / 60 + 1} min" else "zbývá ${left / 3600} h ${left % 3600 / 60} min",
    ).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Karta nahrávání ve správě souborů. */
@Composable
fun UploadCards(ctx: Context = LocalContext.current) {
    val cs = MaterialTheme.colorScheme
    val list = Uploads.list(ctx)
    if (list.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach { u ->
            Surface(shape = RoundedCornerShape(12.dp), color = if (u.state == Upload.State.FAILED) cs.errorContainer else cs.secondaryContainer) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(u.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (u.state == Upload.State.FAILED) TextButton(onClick = { Uploads.retry(ctx, u.id) }) { Text("Znovu") }
                        TextButton(onClick = { Uploads.remove(ctx, u.id) }) { Text(if (u.active) "Zrušit" else "Skrýt") }
                    }
                    val live = Uploads.live?.takeIf { it.first == u.id }
                    val sent = maxOf(u.sent, live?.second ?: 0L)
                    Text(
                        when (u.state) {
                            Upload.State.WAITING -> u.msg.ifEmpty { "Čeká ve frontě" }
                            Upload.State.RUNNING -> uploadLine(sent, u.size, live?.third ?: 0L)
                            Upload.State.FINISHING -> "Odesláno, čekám na potvrzení od Webshare…"
                            Upload.State.DONE -> "✔ Nahráno. ${u.msg}".trim()
                            Upload.State.FAILED -> u.msg
                        },
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp),
                    )
                    if (u.state == Upload.State.RUNNING) LinearProgressIndicator(progress = { sent.toFloat() / u.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp))
                    if (u.state == Upload.State.FINISHING) LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp))
                }
            }
        }
        if (list.any { it.active }) Text("Nahrává se na pozadí, appku můžeš zavřít.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}
