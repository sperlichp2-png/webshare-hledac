package cz.sperlich.webshare

import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Celoobrazovkový přehrávač (ExoPlayer). Pamatuje si, kde se skončilo, a příště pokračuje. */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_IDENT = "ident"
        const val EXTRA_AUDIO = "audio"
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private var ident = ""
    private val positions by lazy { getSharedPreferences("pozice", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrEmpty()) {
            finish()
            return
        }
        ident = intent.getStringExtra(EXTRA_IDENT) ?: ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        if (!intent.getBooleanExtra(EXTRA_AUDIO, false)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 3500
        }
        setContentView(playerView)
        hideBars()

        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(this, renderers)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        // Upřednostnit českou (pak slovenskou) zvukovou stopu, když jich je v souboru víc.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages("cs", "sk")
            .build()
        p.setMediaItem(
            MediaItem.Builder().setUri(url)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                .build()
        )

        val saved = savedInstanceState?.getLong("pos") ?: if (ident.isNotEmpty()) positions.getLong(ident, 0L) else 0L
        if (saved > 0) p.seekTo(saved)

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isFinishing) return
                AlertDialog.Builder(this@PlayerActivity)
                    .setTitle("Přehrávání selhalo")
                    .setMessage(
                        "${error.errorCodeName}\n\nZkus soubor otevřít tlačítkem „Jiný přehrávač“ v detailu, " +
                            "třeba ve VLC. Může jít i o vypršený odkaz, pak stačí dát Přehrát znovu."
                    )
                    .setPositiveButton("Zavřít") { _, _ -> finish() }
                    .setCancelable(false)
                    .show()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && ident.isNotEmpty()) {
                    positions.edit().remove(ident).apply()
                }
            }
        })
        p.prepare()
        p.playWhenReady = true
        playerView.player = p
        player = p

        if (savedInstanceState == null && saved > 0) {
            Toast.makeText(this, "Pokračuji od ${hms(saved / 1000)}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun hideBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    private fun savePosition() {
        val p = player ?: return
        if (ident.isEmpty()) return
        val pos = p.currentPosition
        val dur = p.duration
        val edit = positions.edit()
        if (pos > 30_000 && (dur <= 0 || pos < dur - 120_000)) edit.putLong(ident, pos) else edit.remove(ident)
        edit.apply()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong("pos", it.currentPosition) }
    }

    override fun onStop() {
        super.onStop()
        savePosition()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}
