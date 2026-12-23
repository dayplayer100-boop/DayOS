package com.dayplayer.dayos

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Kerzen-Chart zu den Bot-Trades: Einstieg ▲▼, Ausstieg ●, beim gewählten Trade Stop- und Zielbereich. Ziehen = schieben, zwei Finger = zoomen. */
@SuppressLint("ViewConstructor")
class BotChart(ctx: Context) : View(ctx) {
    /** Trade oder offene Position (dann [t1] = 0). */
    class Mark(val long: Boolean, val e: Double, val sl: Double, val tp: Double, val t0: Long, val t1: Long, val exit: Double, val win: Boolean)
    private var k: List<Candle> = emptyList(); private var marks: List<Mark> = emptyList(); private var sel: Mark? = null
    var msg: String? = null; set(v) { field = v; invalidate() }
    private var bw = dp(6).toFloat(); private var left = 0f          // Kerzenbreite px, erste sichtbare Kerze
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(10.5f) }
    private val dash = DashPathEffect(floatArrayOf(ctx.dpf(4f), ctx.dpf(3f)), 0f)
    private val df = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)
    private var fit = false
    private fun dp(v: Int) = context.dp(v)
    private val axis get() = context.dpf(58f)

    fun show(c: List<Candle>, m: List<Mark>, s: Mark?) { k = c; marks = m; sel = s; msg = null; fit = true; invalidate() }

    private fun idx(t: Long): Int { val i = k.binarySearch { it.t.compareTo(t) }; return if (i >= 0) i else max(0, -i - 2) }

    /** Gewählten Trade ins Bild holen: ganz sichtbar, mit etwas Vorlauf. */
    private fun fitSel() {
        fit = false; val w = width - axis; val s = sel
        if (s == null) { bw = w / 90; left = k.size - 84f; return }
        val a = idx(s.t0); val b = if (s.t1 > 0) idx(s.t1) else k.size - 1; val n = max(50f, (b - a) * 1.7f)
        bw = w / n; left = (a + b) / 2f - n / 2
    }

    override fun onDraw(c: Canvas) {
        val W = width - axis; val H = height - context.dpf(18f)
        txt.color = Ui.MUT; txt.textAlign = Paint.Align.CENTER
        msg?.let { c.drawText(it, width / 2f, height / 2f, txt) }
        if (k.isEmpty() || msg != null || W <= 0) return
        if (fit) fitSel()
        left = left.coerceIn(min(-5f, k.size - W / bw), max(0f, k.size - 5f))
        val a = max(0, left.toInt()); val b = min(k.size - 1, (left + W / bw).toInt() + 1); if (b < a) return
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (i in a..b) { lo = min(lo, k[i].l); hi = max(hi, k[i].h) }
        sel?.let { if (idx(it.t0) <= b && (if (it.t1 > 0) idx(it.t1) else k.size) >= a) { lo = min(lo, min(it.sl, it.tp)); hi = max(hi, max(it.sl, it.tp)) } }
        val pad = max((hi - lo) * .06, hi * 1e-6); lo -= pad; hi += pad
        fun x(i: Int) = (i - left + .5f) * bw
        fun y(v: Double) = ((hi - v) / (hi - lo) * H).toFloat()
        // Raster und Beschriftung
        p.style = Paint.Style.FILL; p.strokeWidth = 1f; p.color = 0x18FFFFFF; txt.textAlign = Paint.Align.LEFT
        for (g in 1..4) { val yy = H * g / 5; c.drawLine(0f, yy, W, yy, p); c.drawText(Ui.price(hi - (hi - lo) * g / 5), W + dp(4), yy + dp(4), txt) }
        txt.textAlign = Paint.Align.CENTER
        for (g in 1..3) { val i = (left + W / bw * g / 4).toInt(); if (i in k.indices) c.drawText(df.format(Date(k[i].t)), W * g / 4, height - context.dpf(4f), txt) }
        c.save(); c.clipRect(0f, 0f, W, H)
        // gewählter Trade: Risiko rot, Ziel grün
        sel?.let { s ->
            val x0 = x(idx(s.t0)) - bw / 2; val x1 = max(x0 + dp(6), if (s.t1 > 0) x(idx(s.t1)) + bw / 2 else x(k.size - 1) + bw / 2)
            fun box(v: Double, col: Int) { p.color = (0x33 shl 24) or (col and 0xFFFFFF); c.drawRect(x0, min(y(s.e), y(v)), x1, max(y(s.e), y(v)), p) }
            box(s.sl, Ui.DN); box(s.tp, Ui.UP)
        }
        for (i in a..b) {
            val q = k[i]; p.color = if (q.c >= q.o) Ui.UP else Ui.DN; val xx = x(i)
            p.strokeWidth = max(1f, bw * .12f); c.drawLine(xx, y(q.h), xx, y(q.l), p)
            val h = max(.5f, bw * .36f); val t = y(max(q.o, q.c)); c.drawRect(xx - h, t, xx + h, max(t + 1f, y(min(q.o, q.c))), p)
        }
        for (m in marks) {
            val i0 = idx(m.t0); val i1 = if (m.t1 > 0) idx(m.t1) else k.size - 1
            if (i1 < a || i0 > b || m.t0 < k[0].t) continue
            val on = m === sel; val col = if (m.t1 == 0L) Ui.ACC else if (m.win) Ui.UP else Ui.DN; val x0 = x(i0); val ye = y(m.e); val s = context.dpf(if (on) 7f else 5f)
            p.color = col; p.alpha = if (on) 255 else 170; p.strokeWidth = context.dpf(if (on) 2f else 1.2f); p.pathEffect = dash; p.style = Paint.Style.STROKE
            val ln = Path(); ln.moveTo(x0, ye); ln.lineTo(x(i1), y(if (m.t1 > 0) m.exit else k.last().c)); c.drawPath(ln, p); p.pathEffect = null; p.style = Paint.Style.FILL
            if (m.t1 > 0) { c.drawCircle(x(i1), y(m.exit), s * .7f, p) }
            // Pfeil: Long von unten, Short von oben
            p.color = if (m.long) 0xFF2E9BFF.toInt() else 0xFFE879F9.toInt(); p.alpha = if (on) 255 else 190
            val d = if (m.long) 1 else -1; val ar = Path(); ar.moveTo(x0, ye); ar.lineTo(x0 - s, ye + d * s * 1.7f); ar.lineTo(x0 + s, ye + d * s * 1.7f); ar.close(); c.drawPath(ar, p)
        }
        c.restore()
        sel?.let { s -> for ((v, col, n) in listOf(Triple(s.tp, Ui.UP, "Ziel"), Triple(s.e, 0xFF2E9BFF.toInt(), "Einstieg"), Triple(s.sl, Ui.DN, "Stop"))) {
            val yy = y(v); if (yy < 0 || yy > H) continue
            p.color = col; p.alpha = 150; p.strokeWidth = 1f; c.drawLine(0f, yy, W, yy, p); p.alpha = 255; c.drawRect(W, yy - dp(8), width.toFloat(), yy + dp(8), p)
            txt.color = Ui.BG; txt.textAlign = Paint.Align.LEFT; c.drawText(Ui.price(v), W + dp(4), yy + dp(4), txt); txt.color = col; c.drawText(n, dp(4).toFloat(), yy - dp(3), txt) } }
    }

    private val zoom = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { val at = left + d.focusX / bw; bw = (bw * d.scaleFactor).coerceIn(context.dpf(.6f), context.dpf(40f)); left = at - d.focusX / bw; invalidate(); return true }
    })
    private var lx = 0f; private var ly = 0f; private var drag = false
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        zoom.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; drag = false }
            MotionEvent.ACTION_POINTER_DOWN -> { drag = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_POINTER_UP -> { val i = if (e.actionIndex == 0) 1 else 0; lx = e.getX(i) }
            MotionEvent.ACTION_MOVE -> {
                // seitlich = Chart schieben, senkrecht = Fenster scrollen
                if (!drag && abs(e.x - lx) > dp(6) && abs(e.x - lx) > abs(e.y - ly)) { drag = true; lx = e.x; parent?.requestDisallowInterceptTouchEvent(true) }
                if (drag && e.pointerCount == 1) { left -= (e.x - lx) / bw; lx = e.x; invalidate() } else if (drag) lx = e.x
            }
        }
        return true
    }
}
