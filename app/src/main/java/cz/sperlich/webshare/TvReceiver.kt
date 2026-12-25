package cz.sperlich.webshare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Televize, na které běží PvS Cinema jako přijímač. */
data class TvTarget(val name: String, val host: String, val port: Int)

/** Spojení mezi malým serverem a právě otevřeným přehrávačem (stejný proces). */
object TvBridge {
    @Volatile
    var player: PlayerActivity? = null

    /** Televize čeká na hlas z telefonu (čas požadavku). */
    @Volatile
    var voicePending = 0L

    /** Kdy se naposledy ozval telefon s otevřenou appkou. */
    @Volatile
    var lastPhonePoll = 0L

    val phoneReady: Boolean get() = System.currentTimeMillis() - lastPhonePoll < 6000

    /** Požádá telefon o hlasový vstup. Vrátí false, když žádný telefon s appkou není připojený. */
    fun requestPhoneVoice(): Boolean {
        if (!phoneReady) return false
        voicePending = System.currentTimeMillis()
        return true
    }
}

/** Provede v televizi hlasový příkaz, který nadiktoval telefon. */
fun handleTvVoice(ctx: Context, text: String) {
    when (val cmd = Voice.parse(text)) {
        null -> Unit
        is VoiceCmd.Search -> ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .setAction(if (cmd.play) MainActivity.ACTION_VOICE_PLAY else Intent.ACTION_SEND)
                .putExtra(Intent.EXTRA_TEXT, cmd.query)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        is VoiceCmd.Volume -> {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            repeat(2) {
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (cmd.up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI,
                )
            }
        }
        VoiceCmd.Pause -> TvBridge.player?.remote("pause", JSONObject())
        VoiceCmd.Resume -> TvBridge.player?.remote("play", JSONObject())
        is VoiceCmd.Seek -> TvBridge.player?.remote("seekby", JSONObject().put("value", cmd.deltaMs))
        VoiceCmd.Stop -> TvBridge.player?.remote("stop", JSONObject())
    }
}

fun isTvDevice(ctx: Context): Boolean =
    (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

fun tvName(ctx: Context): String {
    val n = try {
        Settings.Global.getString(ctx.contentResolver, "device_name")
    } catch (e: Exception) {
        null
    }
    return n?.takeIf { it.isNotBlank() } ?: Build.MODEL
}

fun localIps(): List<String> = try {
    NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && !it.isLoopbackAddress }.mapNotNull { it.hostAddress }
} catch (e: Exception) {
    emptyList()
}

/**
 * Přijímač na televizi: malý HTTP server v místní síti. Telefon pošle odkaz na video (/play),
 * ovládá přehrávání (/cmd) a čte stav (/status). Televize se ohlašuje přes mDNS (_wshledac._tcp).
 */
class TvReceiverService : Service() {
    companion object {
        const val PORT = 8765
        /** Bez spárování jen zjištění jména a samotné spárování. */
        private val OPEN = setOf("/info", "/pair/start", "/pair")
        const val SERVICE_TYPE = "_wshledac._tcp."

        @Volatile
        var running = false

        fun start(ctx: Context) {
            // Port televize patří appce, která má data.
            if (Move.left(ctx) || Move.waiting(ctx)) return
            val i = Intent(ctx, TvReceiverService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                // ignorovat
            }
        }
    }

    private var server: ServerSocket? = null
    private var nsd: NsdManager? = null
    private var reg: NsdManager.RegistrationListener? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startInForeground()
        if (!running) {
            running = true
            startServer()
            register()
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("tv", "Přijímač z telefonu", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "tv")
            .setContentTitle("PvS Cinema")
            .setContentText("Čeká na video z telefonu")
            .setSmallIcon(R.drawable.ic_sc_search)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun startServer() {
        Thread {
            try {
                val ss = ServerSocket(PORT)
                ss.reuseAddress = true
                server = ss
                while (running) {
                    val s = ss.accept()
                    Thread { handle(s) }.start()
                }
            } catch (e: Exception) {
                running = false
            }
        }.start()
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val c = input.read()
            if (c < 0) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (c == '\n'.code) return buf.toString("ISO-8859-1").trimEnd('\r')
            buf.write(c)
            if (buf.size() > 8192) return null
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 8000
                val input = BufferedInputStream(s.getInputStream())
                val reqLine = readLine(input) ?: return
                var len = 0
                var key: String? = null
                while (true) {
                    val l = readLine(input) ?: break
                    if (l.isEmpty()) break
                    if (l.lowercase().startsWith(Pairing.HEADER.lowercase() + ":")) key = l.substringAfter(':').trim()
                    if (l.lowercase().startsWith("content-length:")) len = l.substringAfter(':').trim().toIntOrNull() ?: 0
                }
                val body = if (len in 1..8_000_000) {
                    val b = ByteArray(len)
                    var r = 0
                    while (r < len) {
                        val n = input.read(b, r, len - r)
                        if (n < 0) break
                        r += n
                    }
                    String(b, 0, r, Charsets.UTF_8)
                } else ""
                val path = reqLine.split(" ").getOrNull(1)?.substringBefore('?') ?: "/"
                val resp = try {
                    if (path !in OPEN && !Pairing.allowed(this, key)) JSONObject().put("ok", false).put("pair", true).put("error", "Telefon není spárovaný")
                    else route(path, if (body.isNotBlank()) JSONObject(body) else JSONObject())
                } catch (e: Exception) {
                    JSONObject().put("ok", false).put("error", e.message ?: "chyba")
                }
                val bytes = resp.toString().toByteArray(Charsets.UTF_8)
                val out = s.getOutputStream()
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
                )
                out.write(bytes)
                out.flush()
            }
        } catch (e: Exception) {
            // spojení spadlo
        }
    }

    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(java.util.concurrent.Callable { block() })
        main.post(task)
        return task.get(3, TimeUnit.SECONDS)
    }

    private fun route(path: String, j: JSONObject): JSONObject = when (path) {
        "/info" -> JSONObject().put("ok", true).put("name", tvName(this)).put("version", BuildConfig.VERSION_NAME)
        "/pair/start" -> {
            val code = Pairing.start()
            if (code == null) JSONObject().put("ok", false).put("error", "Moc špatných pokusů, zkus to za minutu.")
            else {
                showCode(code, 8)
                JSONObject().put("ok", true)
            }
        }
        "/pair" -> JSONObject().put("ok", Pairing.finish(this, j.optString("code"), j.optString("key"), j.optString("phone")))
        "/state" -> {
            val s = Sync.merge(this, j.optJSONObject("state") ?: JSONObject())
            JSONObject().put("ok", true).put("state", s)
        }
        "/disk/key" -> JSONObject().put("ok", true).put("key", Disks.Seal.key())
        "/play" -> {
            val live = j.optJSONObject("live")?.let { JSONObject(Disks.Seal.openText(it)) }
            val url = (live ?: j).getString("url")
            // Disk, na kterém video leží, pošle telefon s sebou (zašifrovaný).
            j.optJSONObject("disk")?.let { d -> Disks.Seal.open(d).forEach { Disks.save(this, it) } }
            onMain {
                startActivity(
                    Intent(this, PlayerActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(PlayerActivity.EXTRA_URL, url)
                        .putExtra(PlayerActivity.EXTRA_TITLE, j.optString("title"))
                        .putExtra(PlayerActivity.EXTRA_QUERY, j.optString("title"))
                        .putExtra(PlayerActivity.EXTRA_IDENT, j.optString("ident"))
                        .putExtra(PlayerActivity.EXTRA_START, j.optLong("start", 0L))
                        .putExtra(PlayerActivity.EXTRA_NAME, j.optString("name").ifEmpty { j.optString("title") })
                        .putExtra(PlayerActivity.EXTRA_IMG, j.optString("img"))
                        .putExtra(PlayerActivity.EXTRA_TYPE, j.optString("type"))
                        .putExtra(PlayerActivity.EXTRA_SIZE, j.optLong("size"))
                        .putExtra(PlayerActivity.EXTRA_ADULT, j.optBoolean("adult"))
                        .putExtra(PlayerActivity.EXTRA_TV, true)
                        .putExtra(PlayerActivity.EXTRA_STATION, live?.optString("station").orEmpty())
                        .apply { if (j.has("profile")) putExtra(PlayerActivity.EXTRA_PROFILE, j.optString("profile")) }
                )
            }
            JSONObject().put("ok", true)
        }
        "/cmd" -> {
            val cmd = j.optString("cmd")
            if (cmd == "vol") {
                val am = getSystemService(AUDIO_SERVICE) as AudioManager
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val step = if (j.optDouble("value", 0.0) > 0) 1 else -1
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (cur + step).coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
            } else {
                onMain { TvBridge.player?.remote(cmd, j) }
            }
            JSONObject().put("ok", true)
        }
        "/text" -> {
            val text = j.optString("text").trim()
            if (text.isNotEmpty()) onMain {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .setAction(Intent.ACTION_SEND)
                        .putExtra(Intent.EXTRA_TEXT, text)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
            JSONObject().put("ok", true)
        }
        "/sync" -> {
            val st = Storage(this)
            // Přihlášení chodí zašifrované; starší telefony ho posílají ještě přímo.
            j.optJSONObject("login")?.let { b -> JSONObject(Disks.Seal.openText(b)).let { o -> o.keys().forEach { k -> j.put(k, o.get(k)) } } }
            val token = j.optString("wsToken")
            if (token.isNotEmpty()) st.saveLogin(j.optString("wsUser"), token)
            j.optString("tmdbKey").takeIf { it.isNotEmpty() }?.let { st.tmdbKey = it }
            j.optString("osKey").takeIf { it.isNotEmpty() }?.let { st.osKey = it }
            j.optString("osLangs").takeIf { it.isNotEmpty() }?.let { st.osLangs = it }
            j.optJSONObject("disk")?.let { d -> Disks.Seal.open(d).forEach { Disks.save(this, it) } }
            j.optJSONObject("stations")?.let { Stations.import(this, Disks.Seal.openText(it)) }
            if (j.has("theme")) st.themeMode = j.optInt("theme")
            if (j.has("dynamic")) st.dynamicColor = j.optBoolean("dynamic")
            j.optString("pin18").takeIf { it.isNotEmpty() }?.let { st.pinHash = it }
            getSharedPreferences("prehravac", Context.MODE_PRIVATE).edit().apply {
                if (j.has("subSize")) putFloat("velikost_titulku", j.optDouble("subSize", 1.0).toFloat())
                if (j.has("subBg")) putBoolean("pozadi_titulku", j.optBoolean("subBg"))
            }.apply()
            // Appku v TV znovu spustit, ať načte nové přihlášení a klíč.
            onMain {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
            JSONObject().put("ok", true)
        }
        "/update" -> {
            // Telefon požádal o aktualizaci: otevřít appku, ta stáhne novou verzi a nabídne Instalovat.
            onMain {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .setAction(MainActivity.ACTION_UPDATE)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
            }
            JSONObject().put("ok", true).put("version", BuildConfig.VERSION_NAME)
        }
        "/voicewait" -> {
            TvBridge.lastPhonePoll = System.currentTimeMillis()
            val p = TvBridge.voicePending
            if (p > 0 && System.currentTimeMillis() - p < 20_000) {
                TvBridge.voicePending = 0L
                JSONObject().put("ok", true).put("pending", true)
            } else JSONObject().put("ok", true).put("pending", false)
        }
        "/voice" -> {
            val text = j.optString("text")
            if (text.isNotBlank()) onMain { handleTvVoice(this, text) }
            JSONObject().put("ok", true)
        }
        "/status" -> onMain {
            TvBridge.player?.status() ?: JSONObject().put("ok", true).put("active", false)
        }
        else -> JSONObject().put("ok", false).put("error", "neznámý příkaz")
    }

    /** Kód ukáže i přes puštěný film nebo jinou appku. */
    private fun showCode(code: String, times: Int) {
        main.post {
            if (Pairing.tvCode != code || times <= 0) return@post
            android.widget.Toast.makeText(this, "PvS Cinema – kód pro telefon: ${code.chunked(3).joinToString(" ")}", android.widget.Toast.LENGTH_LONG).show()
            main.postDelayed({ showCode(code, times - 1) }, 3600)
        }
    }

    private fun register() {
        try {
            val info = NsdServiceInfo().apply {
                serviceName = tvName(this@TvReceiverService)
                serviceType = SERVICE_TYPE
                port = PORT
            }
            val l = object : NsdManager.RegistrationListener {
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            }
            val m = getSystemService(Context.NSD_SERVICE) as NsdManager
            m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = m
            reg = l
        } catch (e: Exception) {
            // ohlášení v síti se nepovedlo – telefon televizi nenajde automaticky
        }
    }

    override fun onDestroy() {
        running = false
        try {
            server?.close()
        } catch (e: Exception) {
            // ignorovat
        }
        try {
            reg?.let { nsd?.unregisterService(it) }
        } catch (e: Exception) {
            // ignorovat
        }
        super.onDestroy()
    }
}

/** Po zapnutí televize i po instalaci nové verze rovnou spustí přijímač – bez otevírání appky. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val a = intent.action
        if ((a == Intent.ACTION_BOOT_COMPLETED || a == Intent.ACTION_MY_PACKAGE_REPLACED) && isTvDevice(context)) {
            TvReceiverService.start(context)
        }
    }
}

/** Obrazovka appky na televizi. */
class TvActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvReceiverService.start(this)
        // V televizi se otevře celá appka (hledání, žebříčky, oblíbené) – přijímač běží na pozadí.
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}

@Composable
private fun TvScreen(name: String, ips: List<String>) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(cs.primaryContainer, cs.background))),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 760.dp).padding(48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(
                painterResource(R.drawable.logo), null,
                Modifier.size(160.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(32.dp)),
            )
            Text("PvS Cinema", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = cs.onBackground)
            Text("verze ${BuildConfig.VERSION_NAME}", fontSize = 18.sp, color = cs.onSurfaceVariant)
            Text("✅ Televize je připravená", fontSize = 26.sp, color = cs.primary, fontWeight = FontWeight.SemiBold)
            if (ips.isNotEmpty()) {
                Text("IP adresa televize: ${ips.joinToString(", ")}", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = cs.onBackground)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "V telefonu otevři film a zvol 📺 Pustit na televizi → „$name“.\n" +
                    "Televize přehraje i zvuk AC3 a DTS. Ovládat to můžeš z telefonu nebo dálkovým ovladačem.",
                fontSize = 20.sp, textAlign = TextAlign.Center, color = cs.onBackground,
            )
            Text(
                "Přijímač se spouští sám po zapnutí televize, appku tu nemusíš nechávat otevřenou.",
                fontSize = 16.sp, textAlign = TextAlign.Center, color = cs.onSurfaceVariant,
            )
        }
    }
}

/** Hledání televizí s PvS Cinema v místní síti (na telefonu). */
object TvDiscovery {
    val targets = mutableStateListOf<TvTarget>()
    var scanning by androidx.compose.runtime.mutableStateOf(false)
        private set
    private val probeHttp = okhttp3.OkHttpClient.Builder()
        .connectTimeout(700, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()

    /** Zeptá se adresy, jestli na ní běží PvS Cinema v TV. Vrátí jeho jméno, nebo null. */
    fun probe(host: String, port: Int = TvReceiverService.PORT): String? = try {
        val req = okhttp3.Request.Builder().url("http://$host:$port/info").build()
        probeHttp.newCall(req).execute().use { r ->
            val j = JSONObject(r.body?.string() ?: "{}")
            if (j.optBoolean("ok")) j.optString("name").ifEmpty { host } else null
        }
    } catch (e: Exception) {
        null
    }

    private fun add(t: TvTarget) {
        main.post {
            if (targets.none { it.host == t.host }) {
                targets.removeAll { it.name == t.name }
                targets.add(t)
            }
        }
    }

    fun saveManual(ctx: Context, host: String) {
        ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE).edit().putString("tv_ip", host.trim()).apply()
    }

    fun saveLast(ctx: Context, t: TvTarget) {
        ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE).edit()
            .putString("tv_ip", t.host).putString("tv_name", t.name).apply()
    }

    fun savedName(ctx: Context): String =
        ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE).getString("tv_name", "") ?: ""

    fun savedHost(ctx: Context): String =
        ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE).getString("tv_ip", "") ?: ""

    /**
     * Projde domácí síť (stejný rozsah adres jako telefon) a najde televize s appkou.
     * Funguje i tam, kde router blokuje automatické ohlášení (mDNS).
     */
    fun scan(ctx: Context) {
        if (scanning) return
        scanning = true
        val app = ctx.applicationContext
        Thread {
            try {
                val saved = savedHost(app)
                if (saved.isNotEmpty()) probe(saved)?.let { add(TvTarget(it, saved, TvReceiverService.PORT)) }
                val prefixes = localIps().filter { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
                    .map { it.substringBeforeLast('.') }.distinct()
                val pool = java.util.concurrent.Executors.newFixedThreadPool(48)
                prefixes.forEach { pre ->
                    for (i in 1..254) {
                        val host = "$pre.$i"
                        pool.execute { probe(host)?.let { add(TvTarget(it, host, TvReceiverService.PORT)) } }
                    }
                }
                pool.shutdown()
                pool.awaitTermination(25, java.util.concurrent.TimeUnit.SECONDS)
            } catch (e: Exception) {
                // ignorovat
            } finally {
                main.post { scanning = false }
            }
        }.start()
    }
    private var nsd: NsdManager? = null
    private var listener: NsdManager.DiscoveryListener? = null
    private val queue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val main = Handler(Looper.getMainLooper())

    fun start(ctx: Context) {
        if (listener != null) return
        val m = ctx.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsd = m
        val l = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                main.post { listener = null }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                main.post {
                    queue.addLast(serviceInfo)
                    next()
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                main.post { targets.removeAll { it.name == serviceInfo.serviceName } }
            }
        }
        listener = l
        try {
            m.discoverServices(TvReceiverService.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (e: Exception) {
            listener = null
        }
    }

    fun stop() {
        val l = listener ?: return
        try {
            nsd?.stopServiceDiscovery(l)
        } catch (e: Exception) {
            // ignorovat
        }
        listener = null
    }

    @Suppress("DEPRECATION")
    private fun next() {
        if (resolving) return
        val info = queue.removeFirstOrNull() ?: return
        val m = nsd ?: return
        resolving = true
        try {
            m.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    main.post {
                        resolving = false
                        next()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    main.post {
                        val host = serviceInfo.host?.hostAddress
                        if (host != null) {
                            targets.removeAll { it.name == serviceInfo.serviceName }
                            targets.add(TvTarget(serviceInfo.serviceName, host, serviceInfo.port))
                        }
                        resolving = false
                        next()
                    }
                }
            })
        } catch (e: Exception) {
            resolving = false
        }
    }
}


/** Spojení telefon → televize: najde TV s PvS Cinema a pošle jí text nebo nastavení. */
object TvLink {
    private val http = okhttp3.OkHttpClient.Builder()
        .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    suspend fun target(ctx: Context): TvTarget? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        Cast.currentTv?.let { return@withContext it }
        val host = TvDiscovery.savedHost(ctx)
        if (host.isNotEmpty()) {
            TvDiscovery.probe(host)?.let { n -> return@withContext TvTarget(TvDiscovery.savedName(ctx).ifEmpty { n }, host, TvReceiverService.PORT) }
        }
        TvDiscovery.targets.firstOrNull()?.let { return@withContext it }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { TvDiscovery.scan(ctx) }
        repeat(20) {
            kotlinx.coroutines.delay(500)
            TvDiscovery.targets.firstOrNull()?.let { return@withContext it }
        }
        null
    }

    /** Volání televize s klíčem telefonu. Když televize telefon nezná a ask = true, otevře se spárování. */
    suspend fun call(t: TvTarget, path: String, body: JSONObject? = null, ask: Boolean = false, retry: (() -> Unit)? = null): JSONObject? {
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val req = okhttp3.Request.Builder().url("http://${t.host}:${t.port}$path").apply {
                    if (body == null || !path.startsWith("/pair")) App.ctx?.let { header(Pairing.HEADER, Pairing.key(it)) }
                    if (body != null) post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                }.build()
                http.newCall(req).execute().use { r -> JSONObject(r.body?.string() ?: "{}") }
            } catch (e: Exception) {
                null
            }
        }
        if (ask && r?.optBoolean("pair") == true) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            Pairing.retry = retry
            Pairing.asking = t
        }
        return r
    }

    suspend fun get(t: TvTarget, path: String): JSONObject? = call(t, path)

    suspend fun post(t: TvTarget, path: String, body: JSONObject): Boolean = call(t, path, body, ask = true)?.optBoolean("ok") == true
}

/** Kontext appky pro volání na televizi. */
object App {
    @Volatile
    var ctx: Context? = null
}
