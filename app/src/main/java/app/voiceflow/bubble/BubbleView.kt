package app.voiceflow.bubble

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/** The floating mic bubble. Drawn by hand so it needs no image assets. */
class BubbleView(context: Context) : View(context) {

    enum class Phase { IDLE, LISTENING, WORKING }

    private val d = resources.displayMetrics.density

    /** Window size. Leaves room around the circle for the pulse ring. */
    val sizePx: Int = (72 * d).toInt()
    private val radius = 24 * d

    var phase: Phase = Phase.IDLE
        set(value) {
            field = value
            if (value == Phase.WORKING) spinner.start() else spinner.cancel()
            if (value != Phase.LISTENING) level = 0f
            contentDescription = when (value) {
                Phase.IDLE -> "Voice Flow. Tap to dictate."
                Phase.LISTENING -> "Voice Flow is listening. Tap to stop."
                Phase.WORKING -> "Voice Flow is cleaning up your text."
            }
            invalidate()
        }

    private var level = 0f
    private var spinAngle = 0f

    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            spinAngle = it.animatedValue as Float
            invalidate()
        }
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        color = Color.argb(90, 255, 255, 255)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()

    init {
        phase = Phase.IDLE
    }

    fun setLevel(newLevel: Float) {
        // Smooth it so the ring breathes instead of flickering.
        level = level * 0.6f + newLevel * 0.4f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(sizePx, sizePx)
    }

    override fun onDetachedFromWindow() {
        spinner.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f

        val base = when (phase) {
            Phase.IDLE -> Color.rgb(30, 58, 95)
            Phase.LISTENING -> Color.rgb(211, 47, 47)
            Phase.WORKING -> Color.rgb(217, 119, 6)
        }

        if (phase == Phase.LISTENING) {
            ring.color = base
            ring.alpha = 70
            canvas.drawCircle(cx, cy, radius + (3f + level * 9f) * d, ring)
        }

        fill.color = base
        fill.alpha = if (phase == Phase.IDLE) 215 else 255
        canvas.drawCircle(cx, cy, radius, fill)
        canvas.drawCircle(cx, cy, radius, outline)

        if (phase == Phase.WORKING) {
            val r = radius - 4f * d
            rect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(rect, spinAngle, 100f, false, arc)
        }

        // Mic glyph: capsule, cradle, stem, base.
        rect.set(cx - 5f * d, cy - 11f * d, cx + 5f * d, cy + 3f * d)
        canvas.drawRoundRect(rect, 5f * d, 5f * d, glyphFill)
        rect.set(cx - 9f * d, cy - 6f * d, cx + 9f * d, cy + 8f * d)
        canvas.drawArc(rect, 0f, 180f, false, glyphStroke)
        canvas.drawLine(cx, cy + 8f * d, cx, cy + 12f * d, glyphStroke)
        canvas.drawLine(cx - 4f * d, cy + 12f * d, cx + 4f * d, cy + 12f * d, glyphStroke)
    }
}
