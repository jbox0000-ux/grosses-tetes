package fr.jbp.grossestetes

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Barres décoratives façon onde sonore : la partie écoutée est en blanc plein. */
class WaveformView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    var progress: Float = 0f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    private val on = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val off = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x45FFFFFF }
    private val rect = RectF()
    private val heights = FloatArray(BARS) { i ->
        0.18f + 0.40f * abs(sin(i * 1.7) * cos(i * 0.45)).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val gap = 3 * d
        val w = (width - gap * (BARS - 1)) / BARS
        if (w <= 0f) return
        val radius = 3 * d
        val played = (progress * BARS).toInt()
        for (i in 0 until BARS) {
            val h = heights[i] * height
            val left = i * (w + gap)
            val top = (height - h) / 2f
            rect.set(left, top, left + w, top + h)
            canvas.drawRoundRect(rect, radius, radius, if (i < played) on else off)
        }
    }

    companion object {
        private const val BARS = 48
    }
}
