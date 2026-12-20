package cz.sperlich.webshare

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/** Svislý posuvník pro jas a hlasitost v přehrávači (jako ve VLC). */
class VSlider(ctx: Context, private val iconOn: String, private val iconOff: String) : View(ctx) {
    var onChange: ((Float) -> Unit)? = null
    var onTouchStart: (() -> Unit)? = null

    var value: Float = 0.5f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    private val d = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 13f * d
        isFakeBoldText = true
    }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 20f * d
    }
    private val r = RectF()

    private val trackTop get() = 40f * d
    private val trackBottom get() = height - 34f * d

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        r.set(0f, 0f, w, height.toFloat())
        canvas.drawRoundRect(r, w / 2, w / 2, bg)
        val tw = 8f * d
        val cx = w / 2
        r.set(cx - tw / 2, trackTop, cx + tw / 2, trackBottom)
        canvas.drawRoundRect(r, tw / 2, tw / 2, track)
        val top = trackBottom - (trackBottom - trackTop) * value
        r.set(cx - tw / 2, top, cx + tw / 2, trackBottom)
        canvas.drawRoundRect(r, tw / 2, tw / 2, fill)
        canvas.drawCircle(cx, top, 9f * d, fill)
        canvas.drawText(if (value <= 0.001f) iconOff else iconOn, cx, 28f * d, icon)
        canvas.drawText("${(value * 100).toInt()}", cx, height - 12f * d, text)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onTouchStart?.invoke()
                set(e.y)
            }
            MotionEvent.ACTION_MOVE -> set(e.y)
        }
        return true
    }

    private fun set(y: Float) {
        value = (trackBottom - y) / (trackBottom - trackTop)
        onChange?.invoke(value)
    }
}
