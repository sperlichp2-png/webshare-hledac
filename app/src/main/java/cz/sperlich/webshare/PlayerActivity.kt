package cz.sperlich.webshare

import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import coil.load
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Celoobrazovkový přehrávač: jas a hlasitost (posuvníky i gesta), výběr zvukové stopy a titulků,
 * hledání titulků na Webshare, vyplnění displeje, obraz v obraze, pokračování od místa, kde se skončilo.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_QUERY = "query"
        const val EXTRA_IDENT = "ident"
        const val EXTRA_AUDIO = "audio"
        const val EXTRA_START = "start"
        const val EXTRA_TV = "tv"
        const val EXTRA_NAME = "name"
        const val EXTRA_IMG = "img"
        const val EXTRA_TYPE = "type"
        const val EXTRA_SIZE = "size"
        const val EXTRA_ADULT = "adult"
        const val EXTRA_PROFILE = "profil"
        /** Živá stanice (Station jako JSON); bez pozice, historie a dalšího dílu. */
        const val EXTRA_STATION = "stanice"
        private val SUB_EXT = setOf("srt", "ass", "ssa", "vtt")
        val SUB_SIZES = listOf("Malé" to 0.8f, "Střední" to 1.0f, "Velké" to 1.3f, "Obří" to 1.65f, "Extra" to 2.0f)
        private val ROTATIONS = listOf(
            "Na šířku" to "Na šířku (otáčí se jen mezi oběma stranami)",
            "Na výšku" to "Na výšku",
            "Otáčení auto" to "Otáčí se podle toho, jak držíš telefon",
        )
        /** Zesílení středového kanálu (dialogy) při smíchání 5.1/7.1 do stereo – jako v Kodi. */
        private val CENTER_LEVELS = listOf(
            "Vypnuto" to 0f,
            "Mírné (+3 dB)" to 1.0f,
            "Střední (+6 dB)" to 1.41f,
            "Silné (+9 dB)" to 2.0f,
        )
        private val BOOSTS = listOf("Vypnuto" to 0, "+4 dB" to 400, "+8 dB" to 800, "+12 dB" to 1200)
    }

    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private lateinit var playerView: PlayerView
    private lateinit var topBar: LinearLayout
    private lateinit var brightSlider: VSlider
    private lateinit var volumeSlider: VSlider
    private lateinit var hint: TextView

    private var ident = ""
    private val adultPlay get() = intent.getBooleanExtra(EXTRA_ADULT, false)
    /** Živá stanice, nebo null u filmu. */
    private var station: Station? = null
    private var titleView: TextView? = null
    private var nextDialog: AlertDialog? = null
    private var nextTicker: Runnable? = null
    private var title = ""
    private var query = ""
    private var isAudio = false
    private var inPip = false
    private var isTv = false
    private var retries = 0
    private var everReady = false
    private var errorShown = false
    private var pendingStart: Long? = null
    private var topSuppressed = false
    private var lastBack = 0L
    private var seekTotal = 0L
    private lateinit var seekPanel: LinearLayout
    private lateinit var seekText: TextView
    private lateinit var seekProgress: android.widget.ProgressBar
    private val hideSeek = Runnable { if (::seekPanel.isInitialized) seekPanel.visibility = View.GONE }
    private var lastSeek = 0L
    private var seekStreak = 0
    private val SEEK_STEPS = longArrayOf(10, 10, 30, 30, 60, 60, 120, 180, 300, 600).map { it * 1000 }

    /** Šipky na ovladači: čím víc stisků za sebou, tím delší skok (jako v Kodi). */
    private fun seekStep(forward: Boolean) {
        val now = System.currentTimeMillis()
        val sameDir = (seekTotal >= 0) == forward
        seekStreak = if (now - lastSeek < 1800 && sameDir) seekStreak + 1 else 0
        val step = SEEK_STEPS[minOf(seekStreak, SEEK_STEPS.size - 1)]
        seekBy(if (forward) step else -step)
    }
    private var zoomed = false
    private var enhancer: LoudnessEnhancer? = null
    private var boost = 0
    private val extraSubs = mutableListOf<MediaItem.SubtitleConfiguration>()
    private var mediaUrl = ""

    private val prefs by lazy { getSharedPreferences("prehravac", MODE_PRIVATE) }
    /** Zapisuje se do profilu, který video pustil, i kdyby se mezitím přepnul. */
    private val own by lazy { Profile.fix(this, if (intent.hasExtra(EXTRA_PROFILE)) Profile.of(intent.getStringExtra(EXTRA_PROFILE)) else Profile.current(this)) }
    private val positions by lazy { Profile.positions(own) }
    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val ui = Handler(Looper.getMainLooper())
    private val hideSliders = Runnable {
        brightSlider.visibility = View.GONE
        volumeSlider.visibility = View.GONE
        hint.visibility = View.GONE
    }

    private val syncTopBar: Runnable = object : Runnable {
        override fun run() {
            if (!::topBar.isInitialized || !::playerView.isInitialized) return
            val controller = playerView.isControllerFullyVisible
            if (!controller) topSuppressed = false
            val show = !inPip && controller && !topSuppressed
            val want = if (show) View.VISIBLE else View.GONE
            if (topBar.visibility != want) topBar.visibility = want
            ui.removeCallbacks(this)
            if (!isFinishing) ui.postDelayed(this, 300)
        }
    }

    /** Průběžné ukládání pozice (Pokračovat ve sledování) – i když se appka zavře nečekaně. */
    private val autoSave: Runnable = object : Runnable {
        override fun run() {
            if (player?.isPlaying == true) { savePosition(); lookAhead() }
            if (!isFinishing) ui.postDelayed(this, 15_000)
        }
    }

    /**
     * Zpět: 1) schová horní menu (zůstane posuvník s časem a pauza), 2) schová i ovládání,
     * 3) film se vypne až po dvojím stisku Zpět.
     */
    private fun setupBack() {
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (inPip) {
                    finish()
                    return
                }
                when {
                    topBar.visibility == View.VISIBLE || playerView.isControllerFullyVisible -> {
                        topSuppressed = true
                        topBar.visibility = View.GONE
                        hideSliders.run()
                        playerView.hideController()
                    }
                    System.currentTimeMillis() - lastBack < 2500 -> finish()
                    else -> {
                        lastBack = System.currentTimeMillis()
                        flash("Pro ukončení stiskni Zpět ještě jednou")
                    }
                }
            }
        })
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrEmpty()) {
            finish()
            return
        }
        mediaUrl = url
        ident = intent.getStringExtra(EXTRA_IDENT) ?: ""
        title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        query = intent.getStringExtra(EXTRA_QUERY) ?: title
        station = Station.of(intent.getStringExtra(EXTRA_STATION))
        isAudio = intent.getBooleanExtra(EXTRA_AUDIO, false)
        isTv = intent.getBooleanExtra(EXTRA_TV, false) || isTvDevice(this)
        if (!isAudio && !isTv) applyOrientation(prefs.getInt("otoceni", 0))
        TvBridge.player = this

        // Opravdu celá obrazovka: i oblast výřezu kamery, bez lišt.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        buildViews()
        hideBars()
        createPlayer(savedInstanceState)
        if (savedInstanceState == null) diskSubtitles()
        setupBack()
        ui.postDelayed(autoSave, 15_000)
    }

    // ---------------- rozhraní ----------------
    private fun pill(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(
            android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(Color.BLACK, Color.WHITE),
            )
        )
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        textSize = 13f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(6), dp(11), dp(6), dp(11))
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.rgb(255, 194, 75))
                setStroke(dp(3), Color.WHITE)
            })
            addState(intArrayOf(), GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(90, 60, 74, 82))
            })
        }
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private val pills = mutableListOf<TextView>()
    private lateinit var buttonBox: LinearLayout

    /** Na šířku všechna tlačítka v jednom řádku, na výšku ve dvou řádcích po třech – vše na displeji. */
    private fun layoutPills() {
        buttonBox.removeAllViews()
        pills.forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        val perRow = if (resources.configuration.screenWidthDp >= 600) pills.size else 3
        pills.chunked(perRow).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { p ->
                row.addView(p, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                    topMargin = dp(6)
                })
            }
            repeat(perRow - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            buttonBox.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::buttonBox.isInitialized) layoutPills()
    }

    private fun buildViews() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 4000
            // Při přepínání stanic by se ovládání samo ukazovalo a spolklo další stisk šipky.
            controllerAutoShow = station == null
            setControllerAnimationEnabled(false)
            resizeMode = if (prefs.getBoolean("vyplnit", false)) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        zoomed = prefs.getBoolean("vyplnit", false)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        applySubtitleStyle()

        // Horní lišta: název a pod ním vodorovně posuvná tlačítka (vejdou se i na výšku).
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(200, 0, 0, 0), Color.argb(0, 0, 0, 0)),
            )
            setPadding(dp(16), dp(12), dp(16), dp(32))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 34f
            setTextColor(Color.WHITE)
            setPadding(dp(4), 0, dp(14), dp(6))
            setOnClickListener { finish() }
        }
        val titleView = TextView(this).apply {
            this@PlayerActivity.titleView = this
            text = title
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleRow.addView(back)
        titleRow.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(titleRow)

        // Tlačítka jsou dole pod časovou osou, schovávají se spolu s ovládáním.
        buttonBox = playerView.findViewById<LinearLayout>(R.id.pvs_actions) ?: LinearLayout(this).also { topBar.addView(it) }
        buttonBox.orientation = LinearLayout.VERTICAL

        if (station != null) {
            pills.add(pill("Stanice") { stationDialog() })
            pills.add(pill("Předchozí") { zap(-1) })
            pills.add(pill("Další") { zap(1) })
        }
        pills.add(pill("Zvuk") { audioDialog() })
        if (!isAudio) pills.add(pill("Titulky") { subtitleDialog() })
        if (!isTv) {
            pills.add(pill("Jas") { showSlider(brightSlider) })
            pills.add(pill("Hlasitost") { showSlider(volumeSlider) })
        } else pills.add(pill("Hlas") { phoneVoice() })
        val zoomPill = pill(if (zoomed) "Celé video" else "Vyplnit") {}
        zoomPill.setOnClickListener {
            zoomed = !zoomed
            prefs.edit().putBoolean("vyplnit", zoomed).apply()
            playerView.resizeMode = if (zoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            zoomPill.text = if (zoomed) "Celé video" else "Vyplnit"
            flash(if (zoomed) "Obraz vyplňuje celý displej (okraje se oříznou)" else "Celé video bez ořezu")
        }
        pills.add(zoomPill)
        if (!isAudio && !isTv) {
            val rotatePill = pill(ROTATIONS[prefs.getInt("otoceni", 0)].first) {}
            rotatePill.setOnClickListener {
                val next = (prefs.getInt("otoceni", 0) + 1) % ROTATIONS.size
                prefs.edit().putInt("otoceni", next).apply()
                applyOrientation(next)
                rotatePill.text = ROTATIONS[next].first
                flash(ROTATIONS[next].second)
            }
            pills.add(rotatePill)
        }
        if (NameParser.episode(intent.getStringExtra(EXTRA_NAME) ?: "") != null) {
            pills.add(pill("Další díl") { playNextNow() })
            fun label() = "Další: " + NextMode.get(this).short
            val auto = pill(label()) {}
            auto.setOnClickListener {
                val m = NextMode.get(this).let { NextMode.entries[(it.ordinal + 1) % NextMode.entries.size] }
                NextMode.set(this, m)
                auto.text = label()
                flash(m.note)
            }
            pills.add(auto)
        }
        layoutPills()
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        ViewCompat.setOnApplyWindowInsetsListener(topBar) { v, insets ->
            val c = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(16) + c.left, dp(12) + c.top, dp(16) + c.right, dp(32))
            insets
        }

        // Posuvníky po stranách: vlevo jas, vpravo hlasitost.
        brightSlider = VSlider(this, "☀️", "🌑").apply {
            visibility = View.GONE
            value = currentBrightness()
            onTouchStart = { keepSliders() }
            onChange = {
                setBrightness(it)
                keepSliders()
            }
        }
        volumeSlider = VSlider(this, "🔊", "🔇").apply {
            visibility = View.GONE
            value = currentVolume()
            onTouchStart = { keepSliders() }
            onChange = {
                setVolume(it)
                keepSliders()
            }
        }
        root.addView(brightSlider, FrameLayout.LayoutParams(dp(56), dp(240), Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(36)
        })
        root.addView(volumeSlider, FrameLayout.LayoutParams(dp(56), dp(240), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(36)
        })

        hint = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.argb(170, 0, 0, 0))
            }
            visibility = View.GONE
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
            topMargin = dp(90)
        })

        // Časová osa při přetáčení šipkami: kde ve filmu jsem a jak je dlouhý.
        seekPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(220, 0, 0, 0), Color.argb(0, 0, 0, 0)),
            )
            setPadding(dp(32), dp(40), dp(32), dp(22))
        }
        seekText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        seekProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(255, 194, 75))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(110, 255, 255, 255))
        }
        seekPanel.addView(seekText)
        seekPanel.addView(seekProgress, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(8) })
        root.addView(seekPanel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        hookSubtitleButton()
        if (isTv) playerView.requestFocus()
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            if (vis == View.VISIBLE) {
                hideBars()
                hookSubtitleButton()
            }
            syncTopBar.run()
        })
        // Horní lišta je vidět jen spolu s ovládáním přehrávače – kontrola každých 300 ms,
        // aby nikdy nezůstala viset přes video.
        topBar.visibility = View.GONE
        ui.post(syncTopBar)
        setContentView(root)
    }

    private fun applyOrientation(mode: Int) {
        requestedOrientation = when (mode) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    /** Ikona titulků ve spodní liště přehrávače otevře všechna nastavení titulků (i když video titulky nemá). */
    private fun hookSubtitleButton() {
        val b = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_subtitle) ?: return
        b.setOnClickListener { subtitleDialog() }
        b.isEnabled = true
        b.alpha = 1f
        b.visibility = View.VISIBLE
    }

    /** Přetočí o delta a ukáže součet opakovaných stisků (např. ⏩ +40 s). */
    private fun seekBy(delta: Long) {
        val p = player ?: return
        val now = System.currentTimeMillis()
        seekTotal = if (now - lastSeek < 1800 && (seekTotal >= 0) == (delta >= 0)) seekTotal + delta else delta
        lastSeek = now
        val dur = if (p.duration > 0) p.duration else 0L
        val target = (p.currentPosition + delta).coerceAtLeast(0L).let { if (dur > 0) it.coerceAtMost(dur - 1000) else it }
        p.seekTo(target)
        val secs = kotlin.math.abs(seekTotal) / 1000
        val txt = if (secs >= 60) hms(secs) else "$secs s"
        val stepSec = kotlin.math.abs(delta) / 1000
        val stepTxt = if (stepSec >= 60) "${stepSec / 60} min" else "$stepSec s"
        val step = (if (seekTotal >= 0) "⏩ +$txt" else "⏪ −$txt") + "  (krok $stepTxt)"
        if (playerView.isControllerFullyVisible) {
            flash(step) // ovládání s časovou osou už je vidět
        } else {
            seekText.text = if (dur > 0) "${hms(target / 1000)} / ${hms(dur / 1000)}   ·   $step   ·   zbývá ${hms((dur - target) / 1000)}"
            else "${hms(target / 1000)}   ·   $step"
            seekProgress.progress = if (dur > 0) (target * 1000 / dur).toInt() else 0
            seekPanel.visibility = View.VISIBLE
            ui.removeCallbacks(hideSeek)
            ui.postDelayed(hideSeek, 2500)
        }
    }

    /** V TV: požádat telefon s otevřenou appkou o hlasový příkaz. */
    private fun phoneVoice() {
        if (TvBridge.requestPhoneVoice()) flash("🎤 Mluv do telefonu…")
        else flash("Telefon nenalezen – otevři v něm PvS Cinema (stejná Wi-Fi) a zkus to znovu")
    }

    private fun flash(text: String) {
        hint.text = text
        hint.visibility = View.VISIBLE
        ui.removeCallbacks(hideSliders)
        ui.postDelayed(hideSliders, 2200)
    }

    private fun showSlider(s: VSlider) {
        if (s === brightSlider) brightSlider.value = currentBrightness() else volumeSlider.value = currentVolume()
        s.visibility = View.VISIBLE
        keepSliders()
    }

    private fun keepSliders() {
        ui.removeCallbacks(hideSliders)
        ui.postDelayed(hideSliders, 3000)
    }

    private fun hideBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    // ---------------- jas a hlasitost ----------------
    private fun currentBrightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0f) return b
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) {
            0.5f
        }
    }

    private fun setBrightness(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) }
    }

    private fun currentVolume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    private fun setVolume(v: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).roundToInt().coerceIn(0, max), 0)
    }

    /**
     * Dálkový ovladač TV: když je ovládání schované, OK/šipka nahoru/dolů ho ukáže,
     * šipka vlevo/vpravo přetočí o 10 s, tlačítka přehrávání fungují vždy.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Stop na ovladači: film úplně vypnout a vrátit se do menu (pozice se uloží).
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (event.action == KeyEvent.ACTION_UP) {
                savePosition()
                finish()
            }
            return true
        }
        // Tlačítko mikrofonu na ovladači: poslouchat přes telefon s otevřenou appkou.
        if (isTv && event.keyCode in setOf(KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_ASSIST)) {
            if (event.action == KeyEvent.ACTION_DOWN) phoneVoice()
            return true
        }
        if (station != null) {
            val step = when (event.keyCode) { KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> 1; KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> -1; else -> 0 }
            // Šipky nahoru a dolů přepínají stanice, dokud není vidět ovládání.
            val arrow = if (!isTv || !::playerView.isInitialized || playerView.isControllerFullyVisible) 0 else when (event.keyCode) { KeyEvent.KEYCODE_DPAD_UP -> 1; KeyEvent.KEYCODE_DPAD_DOWN -> -1; else -> 0 }
            if (step + arrow != 0) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) zap(step + arrow)
                return true
            }
        }
        if (isTv && ::playerView.isInitialized) {
            val p = player
            if (p != null && playerView.dispatchMediaKeyEvent(event)) return true
            if (!playerView.isControllerFullyVisible && event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        seekStep(false)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        seekStep(true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        playerView.showController()
                        syncTopBar.run()
                        return true
                    }
                }
            }
            if (!playerView.isControllerFullyVisible && event.action == KeyEvent.ACTION_UP &&
                event.keyCode in setOf(
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                )
            ) return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isTv && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                0,
            )
            volumeSlider.value = currentVolume()
            volumeSlider.visibility = View.VISIBLE
            keepSliders()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // Gesta: tažení nahoru/dolů na levé polovině = jas, na pravé = hlasitost.
    private var gesture = 0
    private var downX = 0f
    private var downY = 0f
    private var startValue = 0f
    private var gestureAllowed = false
    private val slop by lazy { ViewConfiguration.get(this).scaledTouchSlop * 2 }

    private fun hits(v: View, x: Float, y: Float): Boolean {
        if (v.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (inPip || isAudio || isTv) return super.dispatchTouchEvent(ev)
        val h = window.decorView.height.toFloat().coerceAtLeast(1f)
        val w = window.decorView.width.toFloat().coerceAtLeast(1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                gesture = 0
                gestureAllowed = downY > h * 0.15f && downY < h * 0.80f &&
                    !hits(brightSlider, ev.rawX, ev.rawY) && !hits(volumeSlider, ev.rawX, ev.rawY)
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesture == 0 && gestureAllowed) {
                    val dy = ev.rawY - downY
                    val dx = ev.rawX - downX
                    if (abs(dy) > slop && abs(dy) > abs(dx) * 1.5f) {
                        gesture = if (downX < w / 2) 1 else 2
                        startValue = if (gesture == 1) currentBrightness() else currentVolume()
                        downY = ev.rawY
                        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                }
                if (gesture != 0) {
                    val v = (startValue - (ev.rawY - downY) / (h * 0.6f)).coerceIn(0f, 1f)
                    if (gesture == 1) {
                        setBrightness(v)
                        brightSlider.value = v
                        brightSlider.visibility = View.VISIBLE
                    } else {
                        setVolume(v)
                        volumeSlider.value = v
                        volumeSlider.visibility = View.VISIBLE
                    }
                    keepSliders()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gesture != 0) {
                    gesture = 0
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    // ---------------- přehrávač ----------------
    private val http = DefaultHttpDataSource.Factory()

    /** Některé stanice chtějí vlastní označení prohlížeče nebo odkazující stránku. */
    private fun stationHeaders(s: Station) {
        http.setUserAgent(s.ua.ifEmpty { "WebshareHledac/${BuildConfig.VERSION_NAME}" })
        http.setDefaultRequestProperties(if (s.ref.isEmpty()) emptyMap() else mapOf("Referer" to s.ref))
    }

    private fun createPlayer(savedInstanceState: Bundle?) {
        // FFmpeg dekodér: zvuk AC3, E-AC3, DTS, TrueHD hraje i tam, kde to telefon/TV sám neumí.
        val centerGain = prefs.getFloat("stred", 0f)
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink? {
                val b = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                if (centerGain > 0f) b.setAudioProcessors(arrayOf(buildMixer(centerGain)))
                return b.build()
            }
        }
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        // Větší vyrovnávací paměť a delší časové limity – spolehlivější načítání z Webshare.
        http
            .setUserAgent("WebshareHledac/${BuildConfig.VERSION_NAME}")
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
        station?.let { stationHeaders(it) }
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 150_000, 3_000, 6_000)
            .build()
        val p = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, MediaSources(applicationContext, http))))
            .setLoadControl(load)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        // Upřednostnit českou (pak slovenskou) zvukovou stopu.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages("cs", "sk")
            .setPreferredTextLanguages("cs", "sk")
            // Živé stanice posílají titulky pro neslyšící; zapnou se jen tlačítkem Titulky.
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, station != null)
            .build()
        p.setMediaItem(buildMediaItem())

        val startExtra = intent.getLongExtra(EXTRA_START, -1L)
        val recreated = pendingStart != null
        val saved = (if (station != null) 0L else pendingStart ?: savedInstanceState?.getLong("pos"))
            ?: if (station != null) 0L else if (startExtra >= 0) startExtra else if (ident.isNotEmpty() && !adultPlay) positions.getLong(ident, 0L) else 0L
        pendingStart = null
        if (saved > 0) p.seekTo(saved)

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (!isFinishing) station?.let { rescueStation(it, error) } ?: rescue(error)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    retries = 0
                    rescuing = false
                    everReady = true
                }
                // Stop z oznámení / sluchátek / telefonu: zavřít přehrávač.
                if (state == Player.STATE_IDLE && everReady && !errorShown && !rescuing && player?.playerError == null && retries == 0 && !isFinishing) {
                    savePosition()
                    finish()
                }
                // Stanice nekončí; konec znamená, že odkaz přestal platit.
                if (state == Player.STATE_ENDED) station?.let { return restartStation(it) }
                if (state == Player.STATE_ENDED && ident.isNotEmpty()) {
                    positions.edit().remove(ident).apply()
                    finishWatch()
                    markWatched()
                }
                if (state == Player.STATE_ENDED) offerNextEpisode()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) = updatePip()
            override fun onIsPlayingChanged(isPlaying: Boolean) = updatePip()

            override fun onTracksChanged(tracks: Tracks) {
                ui.post { hookSubtitleButton() }
                // Upozornit, když vybraná zvuková stopa nejde v telefonu přehrát (typicky DTS).
                val groups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                czechByLabel(groups)
                if (groups.isNotEmpty() && groups.none { g -> (0 until g.length).any { g.isTrackSupported(it) } }) {
                    flash("Zvuk tohoto videa telefon neumí přehrát. Zkus „Jiný přehrávač“ (VLC).")
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) = applyBoost()
        })
        p.prepare()
        p.playWhenReady = true
        playerView.player = p
        player = p
        session = try {
            MediaSession.Builder(this, p).setId("prehravac-${System.currentTimeMillis()}").build()
        } catch (e: Exception) {
            null
        }

        if (!recreated && savedInstanceState == null && saved > 0) {
            Toast.makeText(this, "Pokračuji od ${hms(saved / 1000)}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------- živé stanice ----------------
    private fun rescueStation(s: Station, error: PlaybackException) {
        val p = player ?: return
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            // Po delší pauze už ta část vysílání není k dispozici: skočit na živě.
            p.seekToDefaultPosition()
            p.prepare()
            return
        }
        restartStation(s, error)
    }

    /** Nový odkaz na tutéž stanici, nejvýš třikrát po sobě. */
    private fun restartStation(s: Station, error: PlaybackException? = null) {
        rescuing = true
        if (retries >= 3) return stationFailed(
            if (error?.errorCode in 4000..5999) "Obraz nebo zvuk téhle stanice zařízení neumí přehrát." else "Stanice teď nevysílá nebo neodpovídá.",
        )
        retries++
        if (retries > 1) flash("Obnovuji vysílání…")
        ui.postDelayed({ if (station?.id == s.id && !isFinishing) openStation(s) }, 1000L * (retries - 1))
    }

    private fun openStation(s: Station) {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { try { Result.success(Stations.resolve(s)) } catch (e: StationException) { Result.failure(e) } }
            if (isFinishing || station?.id != s.id) return@launch
            val stream = r.getOrNull() ?: return@launch stationFailed(r.exceptionOrNull()?.message.orEmpty())
            val wasTv = intent.getBooleanExtra(EXTRA_TV, false)
            setIntent(Stations.intent(own, s, stream).putExtra(EXTRA_TV, wasTv))
            mediaUrl = stream.url
            stationHeaders(s)
            player?.let { it.setMediaItem(buildMediaItem()); it.prepare(); it.play() }
        }
    }

    private fun stationFailed(message: String) {
        val s = station ?: return
        errorShown = true
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(s.name).setMessage(message)
            .setPositiveButton("Jiná stanice") { _, _ -> errorShown = false; stationDialog() }
            .setNeutralButton("Zkusit znovu") { _, _ -> errorShown = false; retries = 0; openStation(s) }
            .setNegativeButton("Zavřít") { _, _ -> finish() }
            .setCancelable(false).show()
    }

    private fun zap(step: Int) {
        val l = Stations.list(this)
        if (l.isEmpty()) return
        val i = l.indexOfFirst { it.id == station?.id }
        tune(l[if (i < 0) 0 else Math.floorMod(i + step, l.size)])
    }

    private val openTuned = Runnable { station?.let { openStation(it) } }

    /** Přepne stanici. Při rychlém proklikávání se načte až ta, u které se zastavíš. */
    private fun tune(s: Station) {
        rescuing = true
        station = s
        ident = s.ident
        title = s.name
        query = title
        titleView?.text = title
        retries = 0
        labelChecked = ""
        extraSubs.clear()
        flash(s.name)
        player?.let { p ->
            p.stop()
            // Zapnuté nebo vypnuté titulky platí i pro další stanici.
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverrides().build()
        }
        ui.removeCallbacks(openTuned)
        ui.postDelayed(openTuned, 350)
    }

    private fun stationDialog() {
        val l = Stations.list(this)
        dialog().setTitle("Stanice")
            .setSingleChoiceItems(l.map { it.name }.toTypedArray(), l.indexOfFirst { it.id == station?.id }) { d, i -> d.dismiss(); tune(l[i]) }
            .setNegativeButton("Zavřít") { _, _ -> if (player?.playerError != null) finish() }
            .show()
    }

    // ---------------- záchrana při chybě ----------------
    private var rescuing = false
    private val failed = HashSet<String>()
    private var freshIdent = ""
    private var freshAt = 0L

    private fun nowPlaying() = Item.of(
        WsFile(
            ident, intent.getStringExtra(EXTRA_NAME) ?: title, intent.getStringExtra(EXTRA_TYPE) ?: "",
            intent.getLongExtra(EXTRA_SIZE, 0L), intent.getStringExtra(EXTRA_IMG) ?: "",
        )
    )

    /** Chyba přehrávání: nejdřív totéž znovu, pak nový odkaz, nakonec jiná verze ve stejném jazyce – vždy od stejného místa. */
    private fun rescue(error: PlaybackException) {
        val p = player ?: return
        val pos = p.currentPosition
        // Nový odkaz pro stejný soubor znovu až po deseti minutách, jinak je chyba v souboru.
        val freshTried = freshIdent == ident && System.currentTimeMillis() - freshAt < 600_000
        rescuing = true
        when (Rescue.next(error.errorCode, retries, freshTried)) {
            Rescue.Step.RETRY -> {
                retries++
                flash("Výpadek spojení, zkouším znovu…")
                ui.postDelayed({
                    player?.let { it.seekTo(pos); it.prepare(); it.play() }
                }, 1500L * retries)
            }
            Rescue.Step.FRESH -> {
                freshIdent = ident
                freshAt = System.currentTimeMillis()
                if (ident.isEmpty()) return rescueFailed(error, pos)
                flash("Obnovuji odkaz…")
                rescueWork(error, pos) { api, _ ->
                    try { nowPlaying() to api.fileLink(ident, "video_stream") } catch (e: WebshareException) {
                        if (Rescue.hopeless(e)) null else other(api, false)
                    }
                }
            }
            Rescue.Step.OTHER -> {
                if (Disks.isDisk(ident)) return rescueFailed(error, pos)
                flash("Tahle verze nejde přehrát, hledám jinou…")
                rescueWork(error, pos) { api, _ -> other(api, error.errorCode in 4000..5999) }
            }
        }
    }

    /** Další nejlepší verze i s odkazem. Blokující. U 18+ se nic nehledá. */
    private fun other(api: WebshareApi, easier: Boolean): Pair<Item, String>? {
        failed += ident
        if (adultPlay || isAudio || failed.size > 4) return null
        val list = Rescue.others({ q, n, o -> api.search(q, "video", "", n, o) }, nowPlaying(), failed, Storage(this).showAdult, easier)
        for (i in list.take(3)) try { return i to api.fileLink(i.f.ident, "video_stream") } catch (e: WebshareException) { if (Rescue.hopeless(e)) return null; failed += i.f.ident }
        return null
    }

    private fun rescueWork(error: PlaybackException, pos: Long, find: suspend (WebshareApi, Long) -> Pair<Item, String>?) {
        val from = ident
        lifecycleScope.launch {
            val store = Storage(this@PlayerActivity)
            val r = withContext(Dispatchers.IO) {
                try { find(WebshareApi(store.token, store.deviceUuid), pos) } catch (e: WebshareException) { null }
            }
            if (isFinishing || ident != from) return@launch
            if (r == null) return@launch rescueFailed(error, pos)
            val (item, link) = r
            if (item.f.ident != from) {
                WatchStore.remove(own, from)
                switchTo(item, link, title, pos)
                flash("Pouštím jinou verzi: " + listOf(item.lang, item.quality).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { item.title })
            } else {
                mediaUrl = link
                player?.let { it.setMediaItem(buildMediaItem(), pos); it.prepare(); it.play() }
            }
        }
    }

    private fun rescueFailed(error: PlaybackException, pos: Long) {
        errorShown = true
        savePosition()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Přehrávání selhalo")
            .setMessage(
                if (Disks.isDisk(ident)) (if (error.errorCode in 2000..2008) "Disk v síti neodpovídá, nebo na něm soubor už není. Je zapnutý a jsi ve stejné síti?" else "Tenhle soubor nejde přehrát. (${error.errorCodeName})")
                else if (error.errorCode in 2000..2003) "Spojení s Webshare se přerušilo. Zkontroluj internet a zkus to znovu."
                else "Tenhle soubor nejde přehrát a jinou verzi jsem nenašel. (${error.errorCodeName})"
            )
            .setPositiveButton("Zkusit znovu") { _, _ ->
                errorShown = false
                retries = 0
                freshIdent = ""
                failed.clear()
                player?.let { it.seekTo(pos); it.prepare(); it.play() }
            }
            .setNegativeButton("Zavřít") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    /** Přehrávač převezme jiný soubor (další díl, náhradní verze) od daného místa. */
    private fun switchTo(item: Item, link: String, newTitle: String, pos: Long) {
        val p = player ?: return
        val wasTv = intent.getBooleanExtra(EXTRA_TV, false)
        setIntent(playerIntent(own, item, link, newTitle, adultPlay).putExtra(EXTRA_TV, wasTv))
        mediaUrl = link
        ident = item.f.ident
        title = newTitle
        query = title
        titleView?.text = title
        retries = 0
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        p.setMediaItem(buildMediaItem(), pos)
        p.prepare()
        p.play()
    }

    // ---------------- automatické pokračování na další díl ----------------
    private fun offerNextEpisode() {
        if (isAudio || inPip || NextMode.get(this) == NextMode.OFF) return
        val name = intent.getStringExtra(EXTRA_NAME) ?: return
        if (NameParser.episode(name) == null && !(Disks.isDisk(ident) && Disks.hasNext(name))) return
        val endedIdent = ident
        val store = Storage(this)
        val api = WebshareApi(store.token, store.deviceUuid)
        flash("Hledám další díl…")
        lifecycleScope.launch {
            val next = findNext(api, name, store.showAdult)
            if (isFinishing || ident != endedIdent || player?.playbackState != Player.STATE_ENDED) return@launch
            if (next == null) {
                flash(if (Disks.isDisk(ident)) "Další díl ve složce není" else "Další díl jsem na Webshare nenašel")
                return@launch
            }
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@launch
            showNextDialog(api, next)
        }
    }

    /** Další díl vyhledaný předem (jméno přehrávaného souboru → výsledek), aby na konci dílu nebylo čekání. */
    private var ahead: Pair<String, kotlinx.coroutines.Deferred<Item?>>? = null

    /** V dětském profilu se další díl hledá hlavně česky, i pod českým názvem seriálu. */
    private val kidsKey get() = if (Profile.kids(own)) Storage(this).tmdbKey else null

    private suspend fun findNext(api: WebshareApi, name: String, adult: Boolean): Item? {
        ahead?.takeIf { it.first == name }?.let { (_, d) ->
            ahead = null
            d.await()?.let { return it }
        }
        val from = ident
        return withContext(Dispatchers.IO) { if (Disks.isDisk(from)) Disks.next(applicationContext, from) else NextEpisode.find(api, name, adult, kidsKey) }
    }

    /** Dvě minuty před koncem dílu. */
    private fun lookAhead() {
        val p = player ?: return
        val name = intent.getStringExtra(EXTRA_NAME) ?: return
        val from = ident
        val disk = Disks.isDisk(from)
        if (ahead?.first == name || isAudio || NextMode.get(this) == NextMode.OFF || !(NameParser.episode(name) != null || (disk && Disks.hasNext(name)))) return
        if (p.duration <= 0 || p.duration - p.currentPosition > 120_000) return
        val store = Storage(this)
        val api = WebshareApi(store.token, store.deviceUuid)
        ahead = name to lifecycleScope.async(Dispatchers.IO) { try { if (disk) Disks.next(applicationContext, from) else NextEpisode.find(api, name, store.showAdult, kidsKey) } catch (e: WebshareException) { null } }
    }

    /** Tlačítko „Další díl“: přejde hned, bez čekání na konec. */
    private fun playNextNow() {
        val name = intent.getStringExtra(EXTRA_NAME) ?: return
        val from = ident
        val store = Storage(this)
        val api = WebshareApi(store.token, store.deviceUuid)
        flash("Hledám další díl…")
        lifecycleScope.launch {
            val next = findNext(api, name, store.showAdult)
            if (isFinishing || ident != from) return@launch
            if (next == null) flash(if (Disks.isDisk(ident)) "Další díl ve složce není" else "Další díl jsem na Webshare nenašel")
            else {
                savePosition()
                cancelNext()
                playNext(api, next)
            }
        }
    }

    private fun cancelNext() {
        nextTicker?.let { ui.removeCallbacks(it) }
        nextTicker = null
        nextDialog?.dismiss()
        nextDialog = null
    }

    private fun showNextDialog(api: WebshareApi, next: Item) {
        cancelNext()
        var left = 10
        val ask = NextMode.get(this) == NextMode.ASK
        val ep = next.episode?.let { "S%02dE%02d".format(it.first, it.second) } ?: ""
        val count = TextView(this).apply {
            setTextColor(Color.rgb(180, 190, 189))
            textSize = 15f
            text = if (ask) "Pustit další díl?" else "Další díl za $left s"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(8))
            if (next.f.img.isNotEmpty()) addView(
                android.widget.ImageView(this@PlayerActivity).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    load(next.f.img)
                },
                LinearLayout.LayoutParams(dp(150), dp(84)).apply { marginEnd = dp(16) },
            )
            addView(LinearLayout(this@PlayerActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(count)
                addView(TextView(this@PlayerActivity).apply {
                    setTextColor(Color.WHITE)
                    textSize = 20f
                    typeface = Typeface.DEFAULT_BOLD
                    text = "${next.title} $ep".trim()
                    maxLines = 2
                })
                addView(TextView(this@PlayerActivity).apply {
                    setTextColor(Color.rgb(205, 213, 211))
                    textSize = 14f
                    text = listOf(next.lang, next.quality).filter { it.isNotEmpty() }.joinToString(" · ")
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val d = dialog().setView(box)
            .setPositiveButton(if (ask) "Ano, pustit" else "Přehrát hned") { _, _ -> cancelNext(); playNext(api, next) }
            .setNegativeButton(if (ask) "Ne, zpět na díly" else "Zpět na díly") { _, _ -> cancelNext(); finish() }
            .setOnCancelListener { cancelNext() }
            .show()
        d.window?.apply {
            setGravity(Gravity.BOTTOM or Gravity.END)
            setLayout(minOf(dp(480), resources.displayMetrics.widthPixels), -2)
            setDimAmount(0.25f)
        }
        nextDialog = d
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        if (ask) return // čeká na potvrzení, samo se nic nepustí
        val tick = object : Runnable {
            override fun run() {
                left--
                if (left <= 0) {
                    cancelNext()
                    playNext(api, next)
                } else {
                    count.text = "Další díl za $left s"
                    ui.postDelayed(this, 1000)
                }
            }
        }
        nextTicker = tick
        ui.postDelayed(tick, 1000)
    }

    private fun playNext(api: WebshareApi, next: Item) {
        flash("Načítám další díl…")
        lifecycleScope.launch {
            try {
                val adult = Storage(this@PlayerActivity).showAdult
                val (item, link) = withContext(Dispatchers.IO) { Rescue.link(api, next, adult) }
                val ep = item.episode?.let { " S%02dE%02d".format(it.first, it.second) } ?: ""
                extraSubs.clear()
                failed.clear()
                val before = watchKey(nowPlaying())
                switchTo(item, link, item.title + ep, positions.getLong(item.f.ident, 0L))
                if (before != watchKey(item)) WatchStore.removeKey(own, before)
                diskSubtitles()
                flash(title)
            } catch (e: WebshareException) {
                flash(e.message ?: "Další díl se nepodařilo načíst")
            }
        }
    }

    private fun buildMediaItem(): MediaItem = MediaItem.Builder()
        .setUri(mediaUrl)
        .apply { if (station != null) setMimeType(Stations.mime(intent.getStringExtra(EXTRA_TYPE).orEmpty())) }
        .setMediaMetadata(MediaMetadata.Builder().setTitle(if (adultPlay) "PvS Cinema" else title).build())
        .setSubtitleConfigurations(extraSubs.toList())
        .build()

    // ---------------- ovládání z telefonu (přijímač v TV) ----------------
    fun status(): org.json.JSONObject {
        val p = player ?: return org.json.JSONObject().put("ok", true).put("active", false)
        return org.json.JSONObject()
            .put("ok", true)
            .put("active", true)
            .put("title", title).put("ident", ident).put("name", intent.getStringExtra(EXTRA_NAME) ?: title)
            .put("img", intent.getStringExtra(EXTRA_IMG) ?: "").put("type", intent.getStringExtra(EXTRA_TYPE) ?: "")
            .put("size", intent.getLongExtra(EXTRA_SIZE, 0L))
            .put("playing", p.isPlaying)
            .put("buffering", p.playbackState == Player.STATE_BUFFERING)
            .put("pos", p.currentPosition)
            .put("dur", if (p.duration > 0) p.duration else 0L)
    }

    fun remote(cmd: String, j: org.json.JSONObject) {
        val p = player ?: return
        when (cmd) {
            "toggle" -> {
                if (p.playbackState == Player.STATE_ENDED) {
                    cancelNext()
                    p.seekTo(0)
                    p.playWhenReady = true
                } else p.playWhenReady = !p.playWhenReady
            }
            "seek" -> seekBy(j.optLong("value").coerceAtLeast(0L) - p.currentPosition)
            "seekby" -> seekBy(j.optLong("value"))
            "pause" -> p.playWhenReady = false
            "play" -> p.playWhenReady = true
            "stop" -> finish()
        }
    }

    // ---------------- zvýraznění dialogů (středový kanál) ----------------
    /**
     * Smíchá 5.1 / 7.1 do stereo se zesíleným středem (dialogy). Ostatní počty kanálů nechá beze změny.
     * Pořadí kanálů: FL, FR, FC, LFE, BL, BR (+ SL, SR u 7.1).
     */
    private fun buildMixer(g: Float): ChannelMixingAudioProcessor {
        val m = ChannelMixingAudioProcessor()
        val s = 0.707f
        for (n in 1..8) {
            when (n) {
                6 -> {
                    val div = maxOf(1f, (1f + g + s) / 1.5f)
                    m.putChannelMixingMatrix(
                        ChannelMixingMatrix(
                            6, 2,
                            floatArrayOf(
                                1f / div, 0f,      // FL
                                0f, 1f / div,      // FR
                                g / div, g / div,  // FC – dialogy
                                0f, 0f,            // LFE
                                s / div, 0f,       // BL
                                0f, s / div,       // BR
                            ),
                        )
                    )
                }
                8 -> {
                    val div = maxOf(1f, (1f + g + 2 * s) / 1.5f)
                    m.putChannelMixingMatrix(
                        ChannelMixingMatrix(
                            8, 2,
                            floatArrayOf(
                                1f / div, 0f,
                                0f, 1f / div,
                                g / div, g / div,
                                0f, 0f,
                                s / div, 0f,
                                0f, s / div,
                                s / div, 0f,
                                0f, s / div,
                            ),
                        )
                    )
                }
                else -> m.putChannelMixingMatrix(ChannelMixingMatrix.create(n, n))
            }
        }
        return m
    }

    /** Znovu vytvoří přehrávač (např. po změně zvýraznění dialogů) a pokračuje na stejném místě. */
    private fun recreatePlayer() {
        val p = player ?: return
        val playing = p.playWhenReady
        pendingStart = p.currentPosition
        try {
            enhancer?.release()
        } catch (e: Exception) {
            // ignorovat
        }
        enhancer = null
        session?.release()
        session = null
        playerView.player = null
        p.release()
        player = null
        createPlayer(null)
        player?.playWhenReady = playing
    }

    private fun centerDialog() {
        val cur = prefs.getFloat("stred", 0f)
        dialog()
            .setTitle("Zvýraznit dialogy (středový kanál)")
            .setSingleChoiceItems(
                CENTER_LEVELS.map { it.first }.toTypedArray(),
                CENTER_LEVELS.indexOfFirst { it.second == cur }.coerceAtLeast(0),
            ) { d, which ->
                d.dismiss()
                val v = CENTER_LEVELS[which].second
                if (v == cur) return@setSingleChoiceItems
                prefs.edit().putFloat("stred", v).apply()
                recreatePlayer()
                flash(
                    if (v > 0f) "Dialogy zvýrazněny: ${CENTER_LEVELS[which].first} (platí pro zvuk 5.1 a 7.1)"
                    else "Zvýraznění dialogů vypnuto"
                )
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    // ---------------- zvuk ----------------
    private fun trackName(f: Format, i: Int, audioTrack: Boolean): String {
        val lang = f.language?.let { l ->
            val loc = Locale.forLanguageTag(l)
            loc.getDisplayLanguage(Locale("cs")).takeIf { it.isNotBlank() && it != l }
                ?.replaceFirstChar { it.uppercase() } ?: l.uppercase()
        }
        val parts = mutableListOf<String>()
        parts.add(lang ?: "Stopa ${i + 1}")
        f.label?.takeIf { it.isNotBlank() && it != lang }?.let { parts.add(it) }
        if (audioTrack) {
            channelsText(f.channelCount.coerceAtLeast(0)).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            codecName(f.sampleMimeType)?.let { parts.add(it) }
        }
        return parts.joinToString(" · ")
    }

    private fun codecName(mime: String?): String? = when (mime) {
        MimeTypes.AUDIO_AC3 -> "AC3"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "E-AC3"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MP3"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        null -> null
        else -> mime.substringAfter('/').uppercase()
    }

    private data class TrackRef(val group: Tracks.Group, val index: Int)

    private fun tracksOf(type: Int): List<TrackRef> {
        val p = player ?: return emptyList()
        return p.currentTracks.groups.filter { it.type == type }
            .flatMap { g -> (0 until g.length).map { TrackRef(g, it) } }
    }

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private var labelChecked = ""

    /** Česká stopa bez vyplněného jazyka, jen s popiskem („CZ dabing“): přepnout na ni. Jednou na soubor, ruční volba zůstane. */
    private fun czechByLabel(groups: List<Tracks.Group>) {
        if (groups.isEmpty() || labelChecked == ident) return
        labelChecked = ident
        val now = groups.firstOrNull { it.isSelected }?.getTrackFormat(0)?.language.orEmpty()
        if (now.startsWith("cs") || now.startsWith("sk")) return
        val g = groups.firstOrNull { g -> !g.isSelected && g.isTrackSupported(0) && NameParser.saysCz(g.getTrackFormat(0).label.orEmpty()) } ?: return
        ui.post {
            player?.let { p -> p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build() }
        }
    }

    private fun audioDialog() {
        val tracks = tracksOf(C.TRACK_TYPE_AUDIO)
        val names = tracks.mapIndexed { i, t ->
            trackName(t.group.getTrackFormat(t.index), i, true) +
                if (!t.group.isTrackSupported(t.index)) "  (telefon neumí – zkus VLC)" else ""
        }.toMutableList()
        val selected = tracks.indexOfFirst { it.group.isTrackSelected(it.index) }
        val centerLabel = CENTER_LEVELS.firstOrNull { it.second == prefs.getFloat("stred", 0f) }?.first ?: "Vypnuto"
        names.add("🗣 Zvýraznit dialogy: $centerLabel")
        names.add("🔈 Zesílení zvuku: ${BOOSTS.first { it.second == boost }.first}")
        dialog()
            .setTitle(if (tracks.isEmpty()) "Zvuk (stopy se ještě načítají)" else "Zvuková stopa")
            .setSingleChoiceItems(names.toTypedArray(), selected) { d, which ->
                d.dismiss()
                if (which < tracks.size) {
                    val t = tracks[which]
                    val p = player ?: return@setSingleChoiceItems
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index))
                        .build()
                    flash("Zvuk: ${trackName(t.group.getTrackFormat(t.index), which, true)}")
                } else if (which == tracks.size) {
                    centerDialog()
                } else {
                    boostDialog()
                }
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    private fun boostDialog() {
        dialog()
            .setTitle("Zesílení tichého zvuku")
            .setSingleChoiceItems(BOOSTS.map { it.first }.toTypedArray(), BOOSTS.indexOfFirst { it.second == boost }) { d, which ->
                d.dismiss()
                boost = BOOSTS[which].second
                applyBoost()
                flash("Zesílení: ${BOOSTS[which].first}")
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    private fun applyBoost() {
        try {
            enhancer?.release()
            enhancer = null
            val sid = player?.audioSessionId ?: return
            if (boost > 0 && sid != C.AUDIO_SESSION_ID_UNSET) {
                enhancer = LoudnessEnhancer(sid).apply {
                    setTargetGain(boost)
                    setEnabled(true)
                }
            }
        } catch (e: Exception) {
            enhancer = null
        }
    }

    // ---------------- titulky ----------------
    private fun applySubtitleStyle() {
        val sv: SubtitleView = playerView.subtitleView ?: return
        val bg = prefs.getBoolean("pozadi_titulku", false)
        sv.setStyle(
            CaptionStyleCompat(
                Color.WHITE,
                if (bg) Color.argb(170, 0, 0, 0) else Color.TRANSPARENT,
                Color.TRANSPARENT,
                if (bg) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                Color.BLACK,
                Typeface.DEFAULT_BOLD,
            )
        )
        sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * prefs.getFloat("velikost_titulku", 1.0f))
        sv.setBottomPaddingFraction(0.06f)
    }

    private fun subtitleDialog() {
        val p = player ?: return
        val tracks = tracksOf(C.TRACK_TYPE_TEXT)
        val off = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) ||
            tracks.none { it.group.isTrackSelected(it.index) }
        val names = mutableListOf("Vypnuto")
        names.addAll(tracks.mapIndexed { i, t -> trackName(t.group.getTrackFormat(t.index), i, false) })
        names.add("🔎 Hledat české titulky na Webshare…")
        names.add("🌐 Hledat na OpenSubtitles…")
        names.add("🔠 Velikost titulků…")
        names.add("🌓 Tmavé pozadí pod titulky: " + if (prefs.getBoolean("pozadi_titulku", false)) "zapnuto" else "vypnuto")
        val selected = if (off) 0 else 1 + tracks.indexOfFirst { it.group.isTrackSelected(it.index) }
        dialog()
            .setTitle("Titulky")
            .setSingleChoiceItems(names.toTypedArray(), selected) { d, which ->
                d.dismiss()
                when {
                    which == 0 -> {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                        flash("Titulky vypnuty")
                    }
                    which <= tracks.size -> {
                        val t = tracks[which - 1]
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index))
                            .build()
                        flash("Titulky: ${names[which]}")
                    }
                    which == tracks.size + 1 -> searchSubtitles()
                    which == tracks.size + 2 -> searchOpenSubtitles()
                    which == tracks.size + 3 -> sizeDialog()
                    else -> {
                        val on = !prefs.getBoolean("pozadi_titulku", false)
                        prefs.edit().putBoolean("pozadi_titulku", on).apply()
                        applySubtitleStyle()
                        flash(if (on) "Tmavé pozadí pod titulky zapnuto" else "Tmavé pozadí pod titulky vypnuto")
                    }
                }
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    private fun sizeDialog() {
        val cur = prefs.getFloat("velikost_titulku", 1.0f)
        dialog()
            .setTitle("Velikost titulků")
            .setSingleChoiceItems(SUB_SIZES.map { it.first }.toTypedArray(), SUB_SIZES.indexOfFirst { it.second == cur }) { d, which ->
                d.dismiss()
                prefs.edit().putFloat("velikost_titulku", SUB_SIZES[which].second).apply()
                applySubtitleStyle()
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    private fun searchSubtitles() {
        val store = Storage(this)
        val api = WebshareApi(store.token, store.deviceUuid)
        flash("Hledám titulky „$query“…")
        lifecycleScope.launch {
            try {
                val found = withContext(Dispatchers.IO) {
                    val a = api.search(query, "video", "", 100, 0).files
                    val b = if (a.none { NameParser.ext(it) in SUB_EXT }) api.search(query, "", "", 100, 0).files else emptyList()
                    (a + b).filter { NameParser.ext(it) in SUB_EXT }.distinctBy { it.ident }
                        .sortedByDescending { NameParser.lang(it.name).startsWith("CZ") }
                }
                if (found.isEmpty()) {
                    flash("Na Webshare jsem titulky nenašel")
                    return@launch
                }
                dialog()
                    .setTitle("Titulky na Webshare")
                    .setItems(found.map { "${it.name}  (${humanSize(it.size)})" }.toTypedArray()) { _, which ->
                        loadSubtitle(api, found[which])
                    }
                    .setNegativeButton("Zavřít", null)
                    .show()
            } catch (e: WebshareException) {
                flash(e.message ?: "Hledání selhalo")
            }
        }
    }

    private fun searchOpenSubtitles() {
        val videoName = intent.getStringExtra(EXTRA_NAME) ?: title
        flash("Hledám na OpenSubtitles…")
        lifecycleScope.launch {
            try {
                val found = OpenSubtitles.search(this@PlayerActivity, videoName, query)
                if (found.isEmpty()) {
                    flash("Na OpenSubtitles jsem titulky nenašel")
                    return@launch
                }
                dialog()
                    .setTitle("Titulky z OpenSubtitles.org")
                    .setItems(found.map { "[${it.lang.uppercase()}] ${it.name}  (shoda ${it.score} %)" }.toTypedArray()) { _, which ->
                        loadOpenSubtitle(found[which])
                    }
                    .setNegativeButton("Zavřít", null)
                    .show()
            } catch (e: OpenSubtitles.OsException) {
                flash(e.message ?: "OpenSubtitles: hledání selhalo")
            } catch (e: Exception) {
                flash("OpenSubtitles: hledání selhalo")
            }
        }
    }

    private fun loadOpenSubtitle(sub: OpenSubtitles.Sub) {
        flash("Stahuji titulky…")
        lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val text = decodeSubs(OpenSubtitles.download(this@PlayerActivity, sub.fileId))
                    File(cacheDir, "titulky_os_${sub.fileId}.srt").apply { writeText(text, Charsets.UTF_8) }
                }
                extraSubs.add(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                        .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                        .setLanguage(sub.lang.ifEmpty { "cs" })
                        .setLabel("OpenSubtitles ${sub.lang.uppercase()}".trim())
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
                val p = player ?: return@launch
                val pos = p.currentPosition
                val playing = p.playWhenReady
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setPreferredTextLanguage(sub.lang.ifEmpty { "cs" })
                    .build()
                p.setMediaItem(buildMediaItem(), pos)
                p.prepare()
                p.playWhenReady = playing
                flash("Titulky načteny ✔ (OpenSubtitles.org)")
            } catch (e: OpenSubtitles.OsException) {
                flash(e.message ?: "Titulky se nepodařilo stáhnout")
            } catch (e: Exception) {
                flash("Titulky se nepodařilo načíst")
            }
        }
    }

    private fun decodeSubs(bytes: ByteArray): String {
        // České titulky bývají v UTF-8 nebo ve Windows-1250 – zkusit UTF-8 a jinak 1250.
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1250"))
        }.removePrefix("\uFEFF")
    }

    /** Titulky ležící na disku vedle filmu se přidají samy; u českého dabingu se jen nabídnou. */
    private fun diskSubtitles() {
        val from = ident
        if (isAudio || !Disks.isDisk(from)) return
        lifecycleScope.launch {
            val subs = withContext(Dispatchers.IO) {
                try {
                    val (id, path) = Disks.parse(from)
                    val d = Disks.find(applicationContext, id) ?: return@withContext emptyList()
                    Disks.subtitles(Disks.files(applicationContext, d, WsPath.parent(path)), path.substringAfterLast('/')).mapIndexed { i, f ->
                        val ext = f.name.substringAfterLast('.').lowercase()
                        File(cacheDir, "titulky_disk_$i.$ext").apply { writeText(decodeSubs(Disks.bytes(applicationContext, d, f.path)), Charsets.UTF_8) } to f.name
                    }
                } catch (e: DiskException) { emptyList() } catch (e: java.io.IOException) { emptyList() }
            }
            if (subs.isEmpty() || ident != from) return@launch
            val dubbed = NameParser.lang(intent.getStringExtra(EXTRA_NAME).orEmpty()) == "CZ"
            subs.forEachIndexed { i, (file, name) ->
                val foreign = Regex("\\.(en|eng|de|pl|sk)\\.").find(name.lowercase())?.groupValues?.get(1)
                extraSubs.add(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                        .setMimeType(when (file.extension) { "ass", "ssa" -> MimeTypes.TEXT_SSA; "vtt" -> MimeTypes.TEXT_VTT; else -> MimeTypes.APPLICATION_SUBRIP })
                        .setLanguage(foreign ?: if (dubbed) "und" else "cs").setLabel(name.take(40))
                        .setSelectionFlags(if (i == 0 && !dubbed && foreign == null) C.SELECTION_FLAG_DEFAULT else 0).build()
                )
            }
            player?.let { p -> val pos = p.currentPosition; val on = p.playWhenReady; p.setMediaItem(buildMediaItem(), pos); p.prepare(); p.playWhenReady = on }
        }
    }

    private fun loadSubtitle(api: WebshareApi, f: WsFile) {
        flash("Stahuji titulky…")
        lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val link = api.fileLink(f.ident, "file_download")
                    val text = decodeSubs(api.downloadBytes(link))
                    val ext = NameParser.ext(f)
                    File(cacheDir, "titulky_${f.ident}.$ext").apply { writeText(text, Charsets.UTF_8) }
                }
                val mime = when (NameParser.ext(f)) {
                    "ass", "ssa" -> MimeTypes.TEXT_SSA
                    "vtt" -> MimeTypes.TEXT_VTT
                    else -> MimeTypes.APPLICATION_SUBRIP
                }
                extraSubs.add(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
                        .setMimeType(mime)
                        .setLanguage("cs")
                        .setLabel(f.name.take(40))
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
                val p = player ?: return@launch
                val pos = p.currentPosition
                val playing = p.playWhenReady
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setPreferredTextLanguage("cs")
                    .build()
                p.setMediaItem(buildMediaItem(), pos)
                p.prepare()
                p.playWhenReady = playing
                flash("Titulky načteny ✔")
            } catch (e: WebshareException) {
                flash(e.message ?: "Titulky se nepodařilo stáhnout")
            } catch (e: Exception) {
                flash("Titulky se nepodařilo načíst")
            }
        }
    }

    // ---------------- obraz v obraze ----------------
    private fun pipSupported() = !isAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        val vs = player?.videoSize
        if (vs != null && vs.width > 0 && vs.height > 0) {
            val ratio = vs.width.toFloat() / vs.height
            b.setAspectRatio(
                when {
                    ratio > 2.39f -> Rational(239, 100)
                    ratio < 0.42f -> Rational(100, 239)
                    else -> Rational(vs.width, vs.height)
                }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(player?.isPlaying == true)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun updatePip() {
        if (!pipSupported()) return
        try {
            setPictureInPictureParams(pipParams())
        } catch (e: Exception) {
            // některé telefony PiP nepodporují
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipSupported() && Build.VERSION.SDK_INT < Build.VERSION_CODES.S && player?.isPlaying == true) {
            try {
                enterPictureInPictureMode(pipParams())
            } catch (e: Exception) {
                // ignorovat
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        playerView.useController = !inPip
        if (inPip) {
            topBar.visibility = View.GONE
            hideSliders.run()
        }
    }

    // ---------------- životní cyklus ----------------
    private fun markWatched() {
        if (isAudio || intent.getBooleanExtra(EXTRA_ADULT, false)) return
        Watched.mark(own, ident, intent.getStringExtra(EXTRA_NAME) ?: title)
    }

    private fun currentWatch(pos: Long, dur: Long) = Watch(
        ident = ident, name = intent.getStringExtra(EXTRA_NAME) ?: title, title = title,
        img = intent.getStringExtra(EXTRA_IMG) ?: "", type = intent.getStringExtra(EXTRA_TYPE) ?: "",
        size = intent.getLongExtra(EXTRA_SIZE, 0L), pos = pos, dur = dur, time = System.currentTimeMillis(),
    )

    private fun finishWatch() {
        if (isAudio || intent.getBooleanExtra(EXTRA_ADULT, false)) WatchStore.remove(own, ident)
        else WatchStore.finish(own, currentWatch(0L, 0L))
    }

    private fun savePosition() {
        val p = player ?: return
        if (ident.isEmpty() || adultPlay || station != null) return // živě a 18+: žádná pozice, nic v rozkoukaných ani viděných
        val pos = p.currentPosition
        val dur = p.duration
        val edit = positions.edit()
        val unfinished = watchUnfinished(pos, dur)
        if (dur > 0 && pos >= dur / 10 * 9) markWatched()
        if (unfinished) edit.putLong(ident, pos) else edit.remove(ident)
        edit.apply()
        // Pokračovat v přehrávání (bez obsahu pro dospělé a bez hudby).
        val adult = intent.getBooleanExtra(EXTRA_ADULT, false)
        if (unfinished && !adult && !isAudio) {
            WatchStore.upsert(own, currentWatch(pos, if (dur > 0) dur else 0L))
        } else if (watchFinished(pos, dur)) {
            finishWatch()
        } else if (!unfinished) {
            WatchStore.remove(own, ident)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong("pos", it.currentPosition) }
    }

    override fun onStop() {
        super.onStop()
        cancelNext()
        savePosition()
        player?.pause()
        if (inPip) finish() // okno obrazu v obraze bylo zavřeno
    }

    override fun onDestroy() {
        super.onDestroy()
        if (TvBridge.player === this) TvBridge.player = null
        ui.removeCallbacksAndMessages(null)
        try {
            enhancer?.release()
        } catch (e: Exception) {
            // ignorovat
        }
        session?.release()
        session = null
        player?.release()
        player = null
    }
}
