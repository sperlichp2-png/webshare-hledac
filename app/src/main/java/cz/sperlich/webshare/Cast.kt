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
)

/** Přehrávání na televizi (Chromecast / Android TV) a ovládání z telefonu. */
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

    fun init(ctx: Context) {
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
        message = null
        pending = media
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
        if (!connected) return false
        play(null, media)
        return true
    }

    private fun load() {
        val m = pending ?: return
        val c = client ?: return
        pending = null
        val meta = MediaMetadata(if (m.isAudio) MediaMetadata.MEDIA_TYPE_MUSIC_TRACK else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, m.title)
            putString(MediaMetadata.KEY_SUBTITLE, "Webshare hledač")
            if (m.img.isNotEmpty()) addImage(WebImage(Uri.parse(m.img)))
        }
        val info = MediaInfo.Builder(m.url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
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
                    message = "Televize video nespustila. Zkus jinou verzi souboru (nejlépe MP4 nebo MKV s H.264)."
                }
            }
        } catch (e: Exception) {
            buffering = false
            message = "Nepodařilo se poslat video do televize."
        }
    }

    // ---------- ovládání ----------
    fun togglePlay() {
        try {
            client?.togglePlayback()
        } catch (e: Exception) {
            // ignorovat
        }
    }

    fun seekTo(ms: Long) {
        try {
            client?.seek(MediaSeekOptions.Builder().setPosition(ms.coerceAtLeast(0L)).build())
            position = ms
        } catch (e: Exception) {
            // ignorovat
        }
    }

    fun seekBy(deltaMs: Long) = seekTo(position + deltaMs)

    fun changeVolume(delta: Double) {
        val s = castContext?.sessionManager?.currentCastSession ?: return
        try {
            s.volume = (s.volume + delta).coerceIn(0.0, 1.0)
        } catch (e: Exception) {
            // ignorovat
        }
    }

    fun stop() {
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

        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)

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
