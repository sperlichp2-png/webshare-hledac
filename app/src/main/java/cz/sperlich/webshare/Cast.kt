package cz.sperlich.webshare

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.NotificationOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Nastavení Google Cast: výchozí přehrávač Google (umí ho každá TV s Chromecastem). */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setStopReceiverApplicationWhenEndingSession(true)
        .setCastMediaOptions(
            CastMediaOptions.Builder()
                .setMediaSessionEnabled(true)
                .setNotificationOptions(
                    NotificationOptions.Builder()
                        .setTargetActivityClassName(MainActivity::class.java.name)
                        .build()
                )
                .build()
        )
        .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

data class CastMedia(
    val url: String,
    val title: String,
    val img: String,
    val mime: String,
    val startMs: Long,
    val isAudio: Boolean,
    val ident: String = "",
    val name: String = "",
    val type: String = "",
    val size: Long = 0L,
    val adult: Boolean = false,
    /** Živá stanice (Station jako JSON). */
    val station: String = "",
)

/**
 * Přehrávání na televizi a ovládání z telefonu. Dvě cesty:
 *  - PvS Cinema nainstalovaný v televizi (doporučeno: vlastní přehrávač s FFmpeg – zvuk AC3/DTS, MKV),
 *  - Google Cast / Chromecast (výchozí přehrávač Google – omezené kodeky).
 */
object Cast {
    var available by mutableStateOf(false)
        private set
    val devices = mutableStateListOf<MediaRouter.RouteInfo>()
    var connected by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    var deviceName by mutableStateOf("")
        private set
    var title by mutableStateOf("")
        private set
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var hasMedia by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var message by mutableStateOf<String?>(null)
    var showRemote by mutableStateOf(false)

    private var tv: TvTarget? = null
    private var currentMedia: CastMedia? = null
    private var lastRecord = 0L

    /** Telefon si pamatuje průběh i u videa puštěného do televize (Pokračovat v přehrávání). */
    private fun recordWatch(pos: Long, dur: Long) {
        val m = currentMedia ?: return
        // Živé vysílání se do rozkoukaných ani historie nepíše.
        if (m.ident.startsWith(Stations.PREFIX)) return
        val ctx = appCtx ?: return
        if (m.ident.isEmpty() || m.adult || m.isAudio) return
        val now = System.currentTimeMillis()
        val unfinished = watchUnfinished(pos, dur)
        val nearEnd = dur > 0 && pos > 0 && !unfinished && pos > dur / 2
        if (!nearEnd && now - lastRecord < 10_000) return
        lastRecord = now
        val pozice = Profile.positions(ctx).edit()
        if (unfinished) {
            pozice.putLong(m.ident, pos).apply()
            WatchStore.upsert(
                ctx,
                Watch(m.ident, m.name.ifEmpty { m.title }, m.title, m.img, m.type, m.size, pos, if (dur > 0) dur else 0L, now),
            )
        } else if (nearEnd) {
            pozice.remove(m.ident).apply()
            WatchStore.finish(ctx, Watch(m.ident, m.name.ifEmpty { m.title }, m.title, m.img, m.type, m.size, 0L, dur, now))
            Watched.mark(ctx, m.ident, m.name.ifEmpty { m.title })
        }
    }
    val onTvApp: Boolean get() = tv != null
    val currentTv: TvTarget? get() = if (connected) tv else null
    private val scope = MainScope()
    private var pollJob: Job? = null
    private suspend fun tvCall(path: String, body: JSONObject?): JSONObject? {
        val t = tv ?: return null
        return TvLink.call(t, path, body)
    }

    private fun tvCmd(cmd: String, value: Any? = null) {
        scope.launch { tvCall("/cmd", JSONObject().put("cmd", cmd).put("value", value ?: 0)) }
    }

    /** Pustí video ve PvS Cinema na televizi. */
    fun playOnTvApp(t: TvTarget, media: CastMedia) {
        val m = media.copy(adult = Private.noTrace(media.name.ifEmpty { media.title }, media.adult))
        // Případné vysílání přes Chromecast ukončit.
        if (client != null) {
            try {
                castContext?.sessionManager?.endCurrentSession(true)
            } catch (e: Exception) {
                // ignorovat
            }
        }
        tv = t
        currentMedia = m
        lastRecord = 0L
        deviceName = t.name
        title = m.title
        message = null
        connecting = true
        showRemote = true
        scope.launch {
            var disk: JSONObject? = null
            var live: JSONObject? = null
            if (Disks.isDisk(m.url) || m.station.isNotEmpty()) {
                val k = TvLink.call(t, "/disk/key", JSONObject(), ask = true, retry = { playOnTvApp(t, m) })
                val key = k?.optString("key").orEmpty()
                if (key.isEmpty()) {
                    connecting = false
                    tv = null
                    connected = false
                    showRemote = k?.optBoolean("pair") != true
                    message = if (k?.optBoolean("pair") == true) null else if (k == null) "Televize neodpovídá. Je na ní otevřený PvS Cinema?" else "Televize tohle ještě neumí. Aktualizuj na ní PvS Cinema."
                    return@launch
                }
                val c = appCtx!!
                // Adresa IPTV v sobě mívá jméno a heslo, proto jde do televize zašifrovaně.
                if (m.station.isNotEmpty()) live = Disks.Seal.closeText(key, JSONObject().put("station", m.station).put("url", m.url).toString())
                else disk = Disks.find(c, Disks.parse(m.url).first)?.let { Disks.Seal.close(key, listOf(it)) }
            }
            val r = TvLink.call(
                t, "/play", ask = true, retry = { playOnTvApp(t, m) }, body = JSONObject().put("url", if (live != null) Stations.PREFIX else m.url).put("title", m.title).put("start", m.startMs)
                    .put("img", m.img).put("ident", m.ident).put("name", m.name).put("type", m.type)
                    .put("size", m.size).put("adult", m.adult).put("profile", Profile.current(App.ctx ?: appCtx!!).id).put("disk", disk).put("live", live),
            )
            connecting = false
            if (r?.optBoolean("ok") == true) {
                appCtx?.let { TvDiscovery.saveLast(it, t) }
                connected = true
                buffering = true
                startPolling()
            } else {
                tv = null
                connected = false
                showRemote = r?.optBoolean("pair") != true
                message = if (r?.optBoolean("pair") == true) null else "Televize neodpovídá. Je zapnutá a je na ní nainstalovaný PvS Cinema?"
            }
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var fails = 0
            while (tv != null) {
                val s = tvCall("/status", null)
                if (s == null) {
                    fails++
                    if (fails >= 6) {
                        detachTv("Spojení s televizí se přerušilo.")
                        break
                    }
                } else {
                    fails = 0
                    if (s.optBoolean("active")) {
                        hasMedia = true
                        s.optString("title").takeIf { it.isNotEmpty() }?.let { title = it }
                        playing = s.optBoolean("playing")
                        buffering = s.optBoolean("buffering")
                        position = s.optLong("pos")
                        s.optLong("dur").takeIf { it > 0 }?.let { duration = it }
                        // Televize mohla sama přejít na další díl – průběh patří jemu.
                        val id = s.optString("ident")
                        val cur = currentMedia
                        if (id.isNotEmpty() && cur != null && id != cur.ident) {
                            currentMedia = cur.copy(
                                ident = id, title = s.optString("title"), name = s.optString("name"), img = s.optString("img"),
                                type = s.optString("type"), size = s.optLong("size"),
                            )
                            duration = s.optLong("dur")
                        }
                        recordWatch(position, duration)
                    } else {
                        hasMedia = false
                        playing = false
                    }
                }
                delay(1000)
            }
        }
    }

    private fun detachTv(msg: String?) {
        pollJob?.cancel()
        tv = null
        connected = false
        connecting = false
        playing = false
        hasMedia = false
        position = 0L
        duration = 0L
        showRemote = false
        message = msg
    }

    private var castContext: CastContext? = null
    private var router: MediaRouter? = null
    private var pending: CastMedia? = null
    private var client: RemoteMediaClient? = null
    private val selector: MediaRouteSelector = MediaRouteSelector.Builder()
        .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
        .build()

    fun mimeFor(type: String, audio: Boolean): String = when (type.lowercase()) {
        "webm" -> "video/webm"
        "ts", "m2ts" -> "video/mp2t"
        "avi" -> "video/x-msvideo"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        // MKV, MP4, MOV… Chromecast spolehlivěji spustí jako video/mp4
        else -> if (audio) "audio/mpeg" else "video/mp4"
    }

    private var appCtx: Context? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (castContext != null) return
        try {
            val cc = CastContext.getSharedInstance(ctx.applicationContext)
            castContext = cc
            router = MediaRouter.getInstance(ctx.applicationContext)
            cc.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            cc.sessionManager.currentCastSession?.let { if (it.isConnected) attach(it) }
            available = true
        } catch (e: Exception) {
            // Telefon bez služeb Google Play – vysílání není k dispozici.
            available = false
        }
    }

    // ---------- hledání televizí ----------
    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = updateRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = updateRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = updateRoutes()
    }

    fun startDiscovery() {
        val r = router ?: return
        r.addCallback(selector, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
        updateRoutes()
    }

    fun stopDiscovery() {
        router?.removeCallback(routerCallback)
    }

    private fun updateRoutes() {
        val r = router ?: return
        val list = r.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(selector) }
        devices.clear()
        devices.addAll(list)
    }

    // ---------- přehrání ----------
    fun play(route: MediaRouter.RouteInfo?, media: CastMedia) {
        // Když v téhle televizi běží PvS Cinema, převezme video on (umí zvuk AC3/DTS i MKV).
        val ip = route?.let {
            try {
                CastDevice.getFromBundle(it.extras)?.inetAddress?.hostAddress
            } catch (e: Exception) {
                null
            }
        }
        if (route != null && ip != null) {
            connecting = true
            deviceName = route.name
            scope.launch {
                val name = withContext(Dispatchers.IO) { TvDiscovery.probe(ip) }
                connecting = false
                if (name != null) {
                    playOnTvApp(TvTarget(route.name, ip, TvReceiverService.PORT), media)
                } else {
                    playChromecast(route, media)
                    message = "PvS Cinema v televizi neběží, video jde přes Chromecast a zvuk AC3/DTS nepůjde. " +
                        "Otevři PvS Cinema v televizi a pusť video znovu."
                }
            }
            return
        }
        playChromecast(route, media)
    }

    private fun playChromecast(route: MediaRouter.RouteInfo?, media: CastMedia) {
        message = null
        pending = media.copy(adult = Private.noTrace(media.name.ifEmpty { media.title }, media.adult))
        val session = castContext?.sessionManager?.currentCastSession
        if (session != null && session.isConnected && (route == null || route.isSelected)) {
            load()
        } else if (route != null) {
            connecting = true
            router?.selectRoute(route)
        }
    }

    /** Pokud už se na TV vysílá, pošle tam nové video rovnou. */
    fun playOnConnected(media: CastMedia): Boolean {
        tv?.let { t ->
            if (connected) {
                playOnTvApp(t, media)
                return true
            }
        }
        if (!connected) return false
        // Chromecast na disk v síti nedosáhne.
        if (Disks.isDisk(media.url)) return false
        play(null, media)
        return true
    }

    private fun load() {
        val m = pending ?: return
        val c = client ?: return
        pending = null
        currentMedia = m
        lastRecord = 0L
        val meta = MediaMetadata(if (m.isAudio) MediaMetadata.MEDIA_TYPE_MUSIC_TRACK else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, m.title)
            putString(MediaMetadata.KEY_SUBTITLE, "PvS Cinema")
            if (m.img.isNotEmpty()) addImage(WebImage(Uri.parse(m.img)))
        }
        val info = MediaInfo.Builder(m.url)
            .setStreamType(if (m.station.isEmpty()) MediaInfo.STREAM_TYPE_BUFFERED else MediaInfo.STREAM_TYPE_LIVE)
            .setContentType(m.mime)
            .setMetadata(meta)
            .build()
        val req = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(m.startMs)
            .build()
        title = m.title
        buffering = true
        showRemote = true
        try {
            c.load(req).setResultCallback { result ->
                buffering = false
                if (!result.status.isSuccess) {
                    message = if (m.station.isNotEmpty()) "Chromecast tuhle stanici neumí. V televizi s PvS Cinema půjde." else "Televize video nespustila. Zkus jinou verzi souboru (nejlépe MP4 nebo MKV s H.264)."
                }
            }
        } catch (e: Exception) {
            buffering = false
            message = "Nepodařilo se poslat video do televize."
        }
    }

    // ---------- ovládání ----------
    fun togglePlay() {
        if (tv != null) {
            playing = !playing
            tvCmd("toggle")
            return
        }
        try {
            client?.togglePlayback()
        } catch (e: Exception) {
            // ignorovat
        }
    }

    fun seekTo(ms: Long) {
        if (tv != null) {
            position = ms.coerceAtLeast(0L)
            tvCmd("seek", position)
            return
        }
        try {
            client?.seek(MediaSeekOptions.Builder().setPosition(ms.coerceAtLeast(0L)).build())
            position = ms
        } catch (e: Exception) {
            // ignorovat
        }
    }

    fun seekBy(deltaMs: Long) = seekTo(position + deltaMs)

    fun changeVolume(delta: Double) {
        if (tv != null) {
            tvCmd("vol", delta)
            return
        }
        val s = castContext?.sessionManager?.currentCastSession ?: return
        try {
            s.volume = (s.volume + delta).coerceIn(0.0, 1.0)
        } catch (e: Exception) {
            // ignorovat
        }
    }

    /** Hlasový příkaz pro přehrávání na TV. Vrátí false, když se na TV nic nepřehrává. */
    fun voice(cmd: VoiceCmd): Boolean {
        if (!connected) return false
        when (cmd) {
            VoiceCmd.Pause -> if (playing) togglePlay()
            VoiceCmd.Resume -> if (!playing) togglePlay()
            is VoiceCmd.Seek -> seekBy(cmd.deltaMs)
            is VoiceCmd.Volume -> repeat(3) { changeVolume(if (cmd.up) 0.05 else -0.05) }
            VoiceCmd.Stop -> stop()
            is VoiceCmd.Search -> return false
        }
        return true
    }

    fun stop() {
        if (tv != null) {
            tvCmd("stop")
            detachTv(null)
            return
        }
        try {
            castContext?.sessionManager?.endCurrentSession(true)
        } catch (e: Exception) {
            // ignorovat
        }
        showRemote = false
    }

    // ---------- stav relace ----------
    private val clientCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val c = client ?: return
            playing = c.isPlaying
            buffering = c.isBuffering
            hasMedia = c.hasMediaSession()
            if (c.streamDuration > 0) duration = c.streamDuration
            c.mediaInfo?.metadata?.getString(MediaMetadata.KEY_TITLE)?.let { title = it }
        }
    }

    private val progress = RemoteMediaClient.ProgressListener { pos, dur ->
        position = pos
        if (dur > 0) duration = dur
        if (pos > 0) recordWatch(pos, dur)
    }

    private fun attach(s: CastSession) {
        client?.unregisterCallback(clientCallback)
        client?.removeProgressListener(progress)
        connected = true
        connecting = false
        deviceName = s.castDevice?.friendlyName ?: "Televize"
        client = s.remoteMediaClient?.also {
            it.registerCallback(clientCallback)
            it.addProgressListener(progress, 1000)
            clientCallback.onStatusUpdated()
        }
        load()
    }

    private fun detach() {
        client?.unregisterCallback(clientCallback)
        client?.removeProgressListener(progress)
        client = null
        if (tv != null) return // právě se přepnulo na PvS Cinema v televizi
        connected = false
        connecting = false
        playing = false
        hasMedia = false
        position = 0L
        duration = 0L
        showRemote = false
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            connecting = true
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            if (tv != null) detachTv(null)
            attach(session)
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            if (tv == null) attach(session)
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            detach()
            pending = null
            message = "Připojení k televizi se nepovedlo."
        }

        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) = detach()
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(session: CastSession, error: Int) = detach()
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }
}
