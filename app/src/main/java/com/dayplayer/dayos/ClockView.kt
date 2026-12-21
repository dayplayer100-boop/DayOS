package com.dayplayer.dayos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Runde Analoguhr (Stunden, Minuten, Sekunden) – gleicher Stil wie auf der PC-Startseite. */
class ClockView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 1000L - System.currentTimeMillis() % 1000L) } }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = min(cx, cy) - 2f
        if (r <= 4f) return
        p.style = Paint.Style.FILL; p.color = 0xFF0B1016.toInt(); cv.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.03f; p.color = 0xFF2A3644.toInt(); cv.drawCircle(cx, cy, r, p)
        for (i in 0 until 60) {
            val a = Math.toRadians(i * 6.0); val r0 = if (i % 5 == 0) r * 0.80f else r * 0.89f
            p.color = if (i % 5 == 0) 0xFF9AA8B6.toInt() else 0xFF3A4654.toInt()
            p.strokeWidth = r * (if (i % 15 == 0) 0.045f else if (i % 5 == 0) 0.028f else 0.013f)
            cv.drawLine(cx + r0 * sin(a).toFloat(), cy - r0 * cos(a).toFloat(), cx + r * 0.95f * sin(a).toFloat(), cy - r * 0.95f * cos(a).toFloat(), p)
        }
        val k = Calendar.getInstance()
        val s = k.get(Calendar.SECOND); val m = k.get(Calendar.MINUTE) + s / 60.0; val h = k.get(Calendar.HOUR) + m / 60.0
        fun hand(deg: Double, len: Float, w: Float, col: Int) {
            val a = Math.toRadians(deg); p.color = col; p.strokeWidth = w
            cv.drawLine(cx, cy, cx + len * sin(a).toFloat(), cy - len * cos(a).toFloat(), p)
        }
        hand(h * 30, r * 0.50f, r * 0.068f, Ui.INK)
        hand(m * 6, r * 0.72f, r * 0.042f, Ui.INK)
        hand(s * 6.0, r * 0.80f, r * 0.019f, Ui.ACC)
        p.style = Paint.Style.FILL; p.color = Ui.ACC; cv.drawCircle(cx, cy, r * 0.05f, p)
    }
}
