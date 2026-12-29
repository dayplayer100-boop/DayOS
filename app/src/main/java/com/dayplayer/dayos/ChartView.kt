package com.dayplayer.dayos

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

/** [d] = Käufe − Verkäufe (Taker), nur bei Binance-Kerzen der Bots gefüllt. */
data class Candle(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Double, val d: Double = 0.0)

/**
 * Chart im TradingView-Stil: Kerzen, Zoom/Verschieben, Achsen ziehen, Zeichenwerkzeuge mit Bearbeiten,
 * Magnet, Indikatoren (EMA, Volumen, VWAP-Abweichung, RSI, Lorentzian ML), Zonen-Score, Liq-Heatmap.
 */
class ChartView(ctx: Context) : View(ctx) {
    var candles: List<Candle> = emptyList(); private set
    private var daily = false
    var drawings: MutableList<Drawing> = mutableListOf()
        set(v) { field = v; selected = null; undoStack.clear(); redoStack.clear(); onHistory?.invoke(false, false); invalidate() }

    // ---------- Optionen ----------
    var compact = false
    var magnet = true
    var showEma = true
        set(v) { field = v; invalidate() }
    var showVol = true
        set(v) { field = v; invalidate() }
    var showVwap = false
        set(v) { if (field == v) return; field = v; recalc(false); invalidate() }
    var showRsi = false
        set(v) { if (field == v) return; field = v; recalc(false); invalidate() }
    var showBb = false
        set(v) { if (field == v) return; field = v; recalc(false); invalidate() }
    var showSma = false
        set(v) { if (field == v) return; field = v; recalc(false); invalidate() }
    var showMacd = false
        set(v) { if (field == v) return; field = v; recalc(false); invalidate() }
    var showStoch = false
        set(v) { if (field == v) return; field = v; recalc(false); invalidate() }
    /** Bearbeiten-Modus (✎): Rahmen um den Chart, Elemente werden im Blatt angepasst. */
    var editLayout = false
        set(v) { field = v; invalidate() }
    var showLor = false
        set(v) { if (field == v) return; field = v; if (!v) lor = null; requestHeavy(); invalidate() }
    var zones = false
        set(v) { if (field == v) return; field = v; requestHeavy(); invalidate() }
    var liqOn = false
        set(v) { if (field == v) return; field = v; if (!v) heatBmp = null; requestHeavy(); invalidate() }
    var showLux = false
        set(v) { if (field == v) return; field = v; if (!v) lux = null; requestHeavy(); invalidate() }
    var showAio = false
        set(v) { field = v; invalidate() }
    var showDash = true
        set(v) { field = v; invalidate() }
    /** AIO-Ergebnis (wird von außen berechnet, braucht Zusatzdaten). */
    var aio: Aio.Result? = null
        set(v) { field = v; invalidate() }
    private var lux: Lux.Result? = null

    // Live: echte Liquidationen
    var showLiqLive = false
        set(v) { field = v; invalidate() }
    var liqEvents: List<Live.LiqEvent> = emptyList()
        set(v) { field = v; invalidate() }

    fun clearLive() { liqEvents = emptyList() }

    // ---------- Anker, Liquidation Levels, Wellenanker (Rechnung in Levels.kt) ----------
    var showAnker = false
        set(v) { field = v; recalc(false); invalidate() }
    var akOpt = Levels.AkOpt()
        set(v) { field = v; recalc(false); invalidate() }
    /** Stunden-, Tages- und Wochenkerzen für die Anker (lädt TradingActivity). */
    var lvl = Levels.Src()
        set(v) { field = v; if (showAnker) recalc(false); invalidate() }
    private var ak: Levels.Anker? = null
    var showLiqLv = false
        set(v) { if (field == v) return; field = v; requestHeavy(); invalidate() }
    var llOn: Set<String> = setOf("h", "m", "l")
        set(v) { field = v; requestHeavy() }
    var llOld = true
        set(v) { field = v; invalidate() }
    private var llRes: Levels.LiqRes? = null
    var showWave = false
        set(v) { field = v; recalc(false); invalidate() }
    /** Teile der Welle: area, dots, div, strip. */
    var wvOn: Set<String> = setOf("area", "dots", "div", "strip")
        set(v) { field = v; invalidate() }
    private var wave: Levels.Wave? = null
    var mtf: Map<String, Int?> = emptyMap()
        set(v) { field = v; invalidate() }
    private var volOpOn = true
    private var volOp: FloatArray? = null
    private val small get() = resources.configuration.smallestScreenWidthDp < 600
    private fun al(c: Int, a: Float) = ((a * 255).toInt().coerceIn(0, 255) shl 24) or (c and 0xFFFFFF)
    private class VwDef(val k: String, val name: String, val short: String, val col: Int, val w: Float)
    private val vwDefs = listOf(VwDef("m", "VWAP Monat", "Monat", 0xFFF472B6.toInt(), 1.6f), VwDef("ath", "VWAP Allzeithoch", "ATH", 0xFFFB923C.toInt(), 1.4f), VwDef("atl", "VWAP Allzeittief", "ATL", 0xFFA3E635.toInt(), 1.4f),
        VwDef("sh", "VWAP Swing ▼", "Swing ▼", 0xFFFF5370.toInt(), 1.4f), VwDef("sl", "VWAP Swing ▲", "Swing ▲", 0xFF22D3EE.toInt(), 1.4f), VwDef("w", "VWAP Woche", "Woche", 0xFF38BDF8.toInt(), 1.6f), VwDef("d", "VWAP Tag", "Tag", 0xFFFFD54F.toInt(), 1.8f))
    private fun emaDefs() = listOf(VwDef("e50", "EMA 50", "EMA 50", 0xFFB388FF.toInt(), 1.2f), VwDef("e21", "EMA 21", "EMA 21", 0xFF4ADE80.toInt(), 1.2f), VwDef("c1", "EMA ${akOpt.c1}", "EMA ${akOpt.c1}", 0xFFFF9800.toInt(), 1.2f), VwDef("c2", "EMA ${akOpt.c2}", "EMA ${akOpt.c2}", 0xFF90A4AE.toInt(), 1.2f)).filter { !(it.k == "e50" && showEma) }
    private val lnP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val dotLn = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; pathEffect = DashPathEffect(floatArrayOf(0.1f, ctx.dpf(5f)), 0f) }
    private val chipP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }

    private fun drawAnker(cv: Canvas, i0: Int, i1: Int) {
        val r = ak ?: return
        for (z in r.zones) {
            val x0 = max(0f, xOfIdx(z.i.toFloat()) - cw / 2); val a = yOf(z.b); val b = yOf(z.a); if (b < 0 || a > priceH || x0 >= plotW) continue
            val c = if (z.up) 0xFF22C55E.toInt() else 0xFFFF4D6D.toInt()
            fillP.color = Ui.INK; fillP.shader = LinearGradient(x0, 0f, plotW, 0f, al(c, .3f), al(c, .1f), Shader.TileMode.CLAMP); cv.drawRect(x0, a, plotW, max(b, a + dp(2f)), fillP); fillP.shader = null
            lnP.color = al(c, .55f); lnP.strokeWidth = dp(1f); val yy = if (z.up) b else a; cv.drawLine(x0, yy, plotW, yy, lnP)
            zoneTxt.color = c; zoneTxt.textAlign = Paint.Align.LEFT; if (x0 < plotW - dp(70f)) cv.drawText(if (z.up) "Nachfrage" else "Angebot", x0 + dp(7f), if (b - a >= dp(14f)) a + dp(11f) else (a + b) / 2 + dp(4f), zoneTxt)
        }
        fun ln(v: DoubleArray, brk: BooleanArray?, c: Int, w: Float) {
            if (v.size != candles.size) return; path.reset(); var on = false
            for (i in i0..i1) { if (v[i].isNaN()) { on = false; continue }; val x = xOfIdx(i.toFloat()); val y = yOf(v[i]).coerceIn(-4 * priceH, 5 * priceH); if (!on || brk != null && brk[i]) path.moveTo(x, y) else path.lineTo(x, y); on = true }
            lnP.color = c; lnP.strokeWidth = dp(w); cv.drawPath(path, lnP)
        }
        for (d in emaDefs()) r.ema[d.k]?.let { ln(it, null, al(d.col, .85f), d.w) }
        for (d in vwDefs) r.vw[d.k]?.let { ln(it.v, it.brk, d.col, d.w) }
        if (r.openI >= 0) { val y = yOf(r.openP); dashP.color = 0xBFE8EEF4.toInt(); path.reset(); path.moveTo(max(0f, xOfIdx(r.openI.toFloat())), y); path.lineTo(plotW, y); cv.drawPath(path, dashP) }
    }

    /** Dreiecke an Swings und Engulfing-Marken, über den Kerzen. */
    private fun drawAnkerTop(cv: Canvas, i0: Int, i1: Int) {
        val r = ak ?: return; val s = (cw * .55f).coerceIn(dp(3f), dp(6f))
        if ("tri" in akOpt && cw > 1.2f) for ((l, up) in listOf(r.hi to false, r.lo to true)) for (i in l) {
            if (i < i0 || i > i1) continue; val x = xOfIdx(i.toFloat()); val d = if (up) 1 else -1; val y = yOf(if (up) candles[i].l else candles[i].h) + d * dp(6f)
            path.reset(); path.moveTo(x, y); path.lineTo(x - s, y + d * s * 1.4f); path.lineTo(x + s, y + d * s * 1.4f); path.close(); dotP.color = if (up) 0xFF22D3EE.toInt() else 0xFFFF5370.toInt(); cv.drawPath(path, dotP)
        }
        zoneTxt.textAlign = Paint.Align.CENTER
        for ((i, d) in r.eng) { if (i < i0 || i > i1) continue; zoneTxt.color = if (d > 0) 0xFF4ADE80.toInt() else 0xFFFF8AB5.toInt(); cv.drawText("E", xOfIdx(i.toFloat()), if (d > 0) yOf(candles[i].l) + dp(26f) else yOf(candles[i].h) - dp(18f), zoneTxt) }
        zoneTxt.textAlign = Paint.Align.LEFT
    }

    private fun drawLl(cv: Canvas, i0: Int, i1: Int) {
        val h = llRes ?: return
        for (L in h.all) {
            val y = yOf(L.p); val done = L.e >= 0
            if (y < -3 || y > priceH + 3 || done && (!llOld || L.e < i0) || L.s > i1) continue
            val t = Levels.LEV[L.t]; val a = L.a.toFloat()
            dotLn.color = al(if (L.long) t.long else t.short, if (done) .28f else .55f + .45f * a); dotLn.strokeWidth = if (done) dp(1f) else dp(1.6f + a * 1.2f)
            path.reset(); path.moveTo(max(0f, xOfIdx(L.s.toFloat())), y); path.lineTo(if (done) xOfIdx(L.e.toFloat()) else plotW, y); cv.drawPath(path, dotLn)
        }
    }

    /** Schilder am rechten Rand, ohne Überlappung. */
    private fun drawTags(cv: Canvas) {
        class T(var y: Float, val t: String, val c: Int) { val y0 = y }
        val L = ArrayList<T>(); val e = candles.size - 1
        fun add(p: Double, t: String, c: Int) { val y = yOf(p); if (y > dp(2f) && y < priceH - dp(2f)) L.add(T(y, if (small) t else t + "  " + Ui.price(p), c)) }
        if (showAnker) ak?.let { r ->
            for (d in vwDefs) r.vw[d.k]?.let { if (it.v.size > e && !it.v[e].isNaN()) add(it.v[e], if (small) d.short else d.name, d.col) }
            for (d in emaDefs()) r.ema[d.k]?.let { if (it.size > e) add(it[e], d.name, d.col) }
            if (r.openI >= 0) add(r.openP, if (small) "Open" else "Tages-Eröffnung", 0xFFE8EEF4.toInt())
        }
        if (showLiqLv) llRes?.let { h -> val last = candles[e].c
            h.all.filter { it.e < 0 && if (it.long) it.p < last else it.p > last }.groupBy { it.t to it.long }.values.mapNotNull { g -> g.minByOrNull { abs(it.p - last) } }.forEach { q -> val z = Levels.LEV[q.t]; add(q.p, (if (small) "Liq " else if (q.long) "Long-Liq. " else "Short-Liq. ") + (if (small) "${z.x}x" else z.name), if (q.long) z.long else z.short) } }
        if (L.isEmpty()) return
        val h = dp(14.5f); L.sortBy { it.y }
        repeat(30) { for (i in 1 until L.size) { val d = L[i - 1].y + h - L[i].y; if (d > .1f) { L[i - 1].y -= d / 2; L[i].y += d / 2 } } }
        val over = L.last().y - priceH + dp(8f); if (over > 0) L.forEach { it.y -= over }; val un = dp(9f) - L[0].y; if (un > 0 && L.size * h < priceH) L.forEach { it.y += un }
        chipP.textSize = sp(if (small) 9f else 10.5f)
        val xr = plotW - dp(4f) - if (liqOn && heatBmp != null) (if (small) 0f else dp(48f)) + (if (heatSide && !heatLeft) plotW * (if (small) .22f else .17f) else 0f) else 0f
        for (q in L) {
            val w = chipP.measureText(q.t) + dp(14f); lnP.color = al(q.c, .5f); lnP.strokeWidth = dp(1f); cv.drawLine(xr - w - dp(12f), q.y0, xr - w, q.y, lnP)
            fillP.color = 0xDB0A0816.toInt(); cv.drawRoundRect(xr - w, q.y - dp(6.8f), xr, q.y + dp(6.8f), dp(4f), dp(4f), fillP); fillP.color = q.c; cv.drawRect(xr - w, q.y - dp(6.8f), xr - w + dp(3f), q.y + dp(6.8f), fillP)
            chipP.color = q.c; cv.drawText(q.t, xr - w + dp(8f), q.y + chipP.textSize * .36f, chipP)
        }
    }

    /** Farbskala der Heatmap am rechten Rand: Farbe → geschätzte Summe je Preisstufe. */
    private fun drawHeatScale(cv: Canvas) {
        val w = dp(9f); val xr = plotW - dp(10f) - w - if (heatSide && !heatLeft) plotW * (if (small) .22f else .17f) else 0f; val y0 = dp(62f); val hh = min(dp(210f), priceH * .4f); if (hh < dp(50f)) return
        fillP.color = Ui.INK; fillP.shader = LinearGradient(0f, y0 + hh, 0f, y0, IntArray(7) { heat(it / 6.0) }, null, Shader.TileMode.CLAMP); cv.drawRoundRect(xr, y0, xr + w, y0 + hh, dp(4f), dp(4f), fillP); fillP.shader = null
        lblP.textAlign = Paint.Align.RIGHT; lblP.color = 0xFFC9D4E0.toInt(); cv.drawText(Ui.vol(heatMax) + " $", xr + w, y0 - dp(5f), lblP); cv.drawText("0", xr + w, y0 + hh + dp(12f), lblP); lblP.textAlign = Paint.Align.LEFT
    }

    private fun drawWave(cv: Canvas, i0: Int, i1: Int, W: Float, top: Float, bot: Float) {
        val w = wave ?: return; if (w.w1.size != candles.size || bot - top < dp(30f)) return
        val y0 = (top + bot) / 2; val k = (bot - top) / 216f
        fun y(v: Double) = y0 - v.coerceIn(-108.0, 108.0).toFloat() * k
        fun x(i: Int) = xOfIdx(i.toFloat())
        cv.drawLine(0f, top, W, top, gridP); txtP.textAlign = Paint.Align.LEFT; for (v in listOf(100, 0, -100)) cv.drawText("$v", plotW + 6f, y(v.toDouble()) + txtP.textSize / 3, txtP)
        cv.save(); cv.clipRect(0f, top, plotW, bot)
        for ((v, a) in listOf(100.0 to .18f, 53.0 to .32f, -53.0 to .32f, -100.0 to .18f)) { dashP.color = al(0xBEB4E6, a); path.reset(); path.moveTo(0f, y(v)); path.lineTo(plotW, y(v)); cv.drawPath(path, dashP) }
        lnP.color = al(0xBEB4E6, .4f); lnP.strokeWidth = dp(1f); cv.drawLine(0f, y0, plotW, y0, lnP)
        fun area(m: Double, a: DoubleArray, vararg c: Int, pos: FloatArray? = null) {
            path.reset(); path.moveTo(x(i0), y0); for (i in i0..i1) path.lineTo(x(i), y(a[i] * m)); path.lineTo(x(i1), y0); path.close()
            fillP.color = Ui.INK; fillP.shader = LinearGradient(0f, top, 0f, bot, c, pos, Shader.TileMode.CLAMP); cv.drawPath(path, fillP); fillP.shader = null
        }
        area(1.0, w.w1, 0xD93884FF.toInt(), 0x4D3884FF, 0xD93884FF.toInt()); area(1.0, w.w2, 0xCCD6E8FF.toInt(), 0x4DAACDFF, 0xCCD6E8FF.toInt())
        if ("area" in wvOn) area(2.0, w.mf, 0xBF22E582.toInt(), 0x7322E582, 0x73FF3B5C, 0xBFFF3B5C.toInt(), pos = floatArrayOf(0f, .499f, .501f, 1f))
        path.reset(); for (i in i0..i1) if (i == i0) path.moveTo(x(i), y(w.w1[i])) else path.lineTo(x(i), y(w.w1[i])); lnP.color = 0xF278AFFF.toInt(); lnP.strokeWidth = dp(1.2f); cv.drawPath(path, lnP)
        if ("div" in wvOn) for (d in w.div) { if (d.b < i0 || d.a > i1) continue; lnP.color = if (d.up) 0xFF4ADE80.toInt() else 0xFFFF5370.toInt(); lnP.strokeWidth = dp(2f); cv.drawLine(x(d.a), y(w.w2[d.a]), x(d.b), y(w.w2[d.b]), lnP) }
        if ("dots" in wvOn) for (d in w.dots) { if (d.i < i0 || d.i > i1) continue; val r = dp(if (d.big) 5f else 2.8f); dotP.color = 0xFF0A0518.toInt(); cv.drawCircle(x(d.i), y(w.w2[d.i]), r + dp(1f), dotP); dotP.color = if (d.up) 0xFF22E582.toInt() else 0xFFFF3B5C.toInt(); cv.drawCircle(x(d.i), y(w.w2[d.i]), r, dotP) }
        if ("strip" in wvOn) for (i in i0..i1) { fillP.color = if (w.up[i]) 0xD922E582.toInt() else 0xD9FF3B5C.toInt(); cv.drawRect(x(i) - cw / 2, bot - dp(4f), x(i) + cw / 2 + .5f, bot, fillP) }
        // Kopf: Richtung je Zeiteinheit
        val (say, sc) = Levels.waveSay(mtf); chipP.textSize = sp(if (small) 9f else 11f); val nm = if (small) "Welle" else "Wellenanker"; val cwd = dp(if (small) 25f else 32f); val y1 = top + dp(5f); val y2 = y1 + dp(15f); val ty = y2 - dp(4.5f)
        fillP.color = 0xCC0A0816.toInt(); cv.drawRoundRect(dp(4f), y1 - dp(2f), dp(28f) + chipP.measureText(nm + say) + Levels.MTF.size * (cwd + dp(3f)), y2 + dp(2f), dp(6f), dp(6f), fillP)
        var px = dp(9f); chipP.color = 0xFFE8EEF4.toInt(); cv.drawText(nm, px, ty, chipP); px += chipP.measureText(nm) + dp(7f); chipP.textAlign = Paint.Align.CENTER
        for (t in Levels.MTF.keys) { val v = mtf[t]; val q = if (v == 1) 0xFF22C55E.toInt() else if (v == -1) 0xFFFF4D6D.toInt() else 0xFF64748B.toInt(); fillP.color = al(q, .3f); cv.drawRoundRect(px, y1, px + cwd, y2, dp(4f), dp(4f), fillP); chipP.color = if (v == 1 || v == -1) q else 0xFFA9B4C0.toInt(); cv.drawText(t, px + cwd / 2, ty, chipP); px += cwd + dp(3f) }
        chipP.textAlign = Paint.Align.LEFT; chipP.color = sc; cv.drawText(say, px + dp(4f), ty, chipP)
        cv.restore()
    }

    private fun drawCvd(cv: Canvas, i0: Int, i1: Int, W: Float, top: Float, bot: Float) {
        val a = ak?.cvd ?: return; if (a.size != candles.size) return
        var lo = 1e300; var hi = -1e300; for (i in i0..i1) { lo = min(lo, a[i]); hi = max(hi, a[i]) }; val pad = dp(6f); val d = max(1e-9, hi - lo)
        cv.drawLine(0f, top, W, top, gridP); path.reset(); for (i in i0..i1) { val x = xOfIdx(i.toFloat()); val y = (bot - pad - (a[i] - lo) / d * (bot - top - 2 * pad)).toFloat(); if (i == i0) path.moveTo(x, y) else path.lineTo(x, y) }
        val f = Path(path); f.lineTo(xOfIdx(i1.toFloat()), bot); f.lineTo(xOfIdx(i0.toFloat()), bot); f.close()
        cv.save(); cv.clipRect(0f, top, plotW, bot); fillP.color = Ui.INK; fillP.shader = LinearGradient(0f, top, 0f, bot, 0x5922D3EE, 0x0022D3EE, Shader.TileMode.CLAMP); cv.drawPath(f, fillP); fillP.shader = null
        lnP.color = 0xFF22D3EE.toInt(); lnP.strokeWidth = dp(1.5f); cv.drawPath(path, lnP); lblP.color = 0xFF22D3EE.toInt(); lblP.textAlign = Paint.Align.LEFT; cv.drawText("CVD geschätzt", dp(6f), top + dp(13f), lblP); cv.restore()
    }

    // ---------- Spot- gegen Futures-CVD ----------
    var showSf = false
        set(v) { field = v; invalidate() }
    private var sfSpot: Map<Long, Double> = emptyMap()
    private var sfFut: Map<Long, Double> = emptyMap()
    fun setSf(spot: List<Flow.Bar>, fut: List<Flow.Bar>) { sfSpot = spot.associate { it.t to it.delta }; sfFut = fut.associate { it.t to it.delta }; invalidate() }

    private fun drawSf(cv: Canvas, i0: Int, i1: Int) {
        if (sfSpot.isEmpty() && sfFut.isEmpty()) return
        val yb = (if (showVol) mainH * 0.87f else mainH) - dp(4f); val yt = yb - dp(48f)
        fillP.color = 0x99000000.toInt(); cv.drawRect(0f, yt, plotW, yb, fillP)
        val cs = DoubleArray(i1 - i0 + 1); val cf = DoubleArray(i1 - i0 + 1)
        var a = 0.0; var b = 0.0
        for (i in i0..i1) { a += sfSpot[candles[i].t] ?: 0.0; b += sfFut[candles[i].t] ?: 0.0; cs[i - i0] = a; cf[i - i0] = b }
        var m = 1e-9
        for (j in cs.indices) m = max(m, max(abs(cs[j]), abs(cf[j])))
        val mid = (yt + yb) / 2
        gridP.let { cv.drawLine(0f, mid, plotW, mid, it) }
        fun line(arr: DoubleArray, col: Int) {
            path.reset()
            for (j in arr.indices) { val x = xOfIdx((i0 + j).toFloat()); val y = (mid - arr[j] / m * (yb - yt) / 2 * 0.9).toFloat(); if (j == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            emaP.color = col; cv.drawPath(path, emaP)
        }
        line(cs, 0xFF38BDF8.toInt()); line(cf, 0xFFF59E0B.toInt())
        fun dir(arr: DoubleArray): String { val n = arr.size; if (n < 11) return "■"; val d = arr[n - 1] - arr[n - 11]; return if (d > 0) "▲ kauft" else "▼ verkauft" }
        lblP.textAlign = Paint.Align.LEFT
        lblP.color = 0xFF38BDF8.toInt(); cv.drawText("Spot " + dir(cs), dp(6f), yt + dp(12f), lblP)
        lblP.color = 0xFFF59E0B.toInt(); cv.drawText("Futures " + dir(cf), dp(6f), yb - dp(4f), lblP)
    }

    private fun drawLiqEvents(cv: Canvas) {
        if (liqEvents.isEmpty() || candles.size < 2) return
        val mxU = liqEvents.maxOf { it.usd }
        for (e in liqEvents) {
            val x = xOfT(e.t); val y = yOf(e.price)
            if (x < 0 || x > plotW || y < 0 || y > priceH) continue
            val r = dp(3f) + (kotlin.math.sqrt(e.usd / max(1.0, mxU)) * dp(16f)).toFloat()
            fillP.color = if (e.longLiq) 0x88EF4444.toInt() else 0x8822C55E.toInt()
            cv.drawCircle(x, y, r, fillP)
            if (e.usd >= 100_000) {
                lblP.textAlign = Paint.Align.CENTER; lblP.color = Ui.INK
                cv.drawText(Ui.vol(e.usd) + " $", x, y - r - dp(2f), lblP)
            }
        }
    }

    // Heatmap-Einstellungen (wie CoinGlass): Farben, Schwelle, Stärke, Hebelstufen
    private var heatPal = 0
    private var heatMin = 0.04f
    private var heatGain = 1f
    private var heatLev = booleanArrayOf(true, true, true, true)
    fun setHeat(pal: Int, minV: Float, gain: Float, lev: BooleanArray) {
        heatPal = pal; heatMin = minV; heatGain = gain; heatLev = lev
        requestHeavy(); invalidate()
    }

    var tool: String? = null
        set(v) { field = v; pending.clear(); selected = null; invalidate() }
    var onDrawingsChanged: (() -> Unit)? = null
    var onToolDone: (() -> Unit)? = null

    private val pending = mutableListOf<Pair<Long, Double>>()
    private var selected: Drawing? = null

    // ---------- Indikator-Daten ----------
    private var ema20 = DoubleArray(0)
    private var ema50 = DoubleArray(0)
    private var rsiA = DoubleArray(0)
    private var bbA: Array<DoubleArray>? = null
    private var sma50 = DoubleArray(0)
    private var sma200 = DoubleArray(0)
    private var macdA: Array<DoubleArray>? = null
    private var stochA: Array<DoubleArray>? = null
    private var haCache: List<Candle>? = null
    private var vw: Ind.Vwap? = null
    private var lor: Ind.Lorentz? = null

    // ---------- Ansicht ----------
    private var visible = 80f
    private var offset = -6f
    private var cross: PointF? = null
    private var crossDrag = false
    private var yAuto = true
    private var yCenter = 0.0
    private var yRange = 1.0
    private var axisDrag = false
    private var axisLastY = 0f
    private var axisLastX = 0f
    private var twoFinger = false
    private var downOnAxis = 0          // 0 = Chart, 1 = Preisachse rechts, 2 = Zeitachse unten

    // Bearbeiten von Zeichnungen
    private var editMode = -1           // -1 nichts, -2 ganze Zeichnung, ≥0 Ankerpunkt
    private var editDrag = false
    private var editStartX = 0f
    private var editStartY = 0f
    private var editOrig: List<Pair<Long, Double>> = emptyList()
    private val tbRects = ArrayList<Pair<RectF, String>>()

    // Werte aus dem letzten Zeichnen
    private var plotW = 1f
    private var plotH = 1f
    private var mainH = 1f
    private var priceH = 1f
    private var oscTop = 0f
    private var oscH = 0f
    private var sepDrag = false
    private var first = 0f
    private var cw = 1f
    private var mn = 0.0
    private var mx = 1.0

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private fun dp(v: Float) = context.dpf(v)

    private val gridP = Paint().apply { color = Ui.LINE; strokeWidth = 1f }
    private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.MUT; textSize = sp(11f) }
    private val lblP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(10f) }
    private val wickP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = max(1f, ctx.dpf(1f)) }
    private val bodyP = Paint()
    private val volP = Paint()
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2f) }
    private val emaP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1.4f) }
    private val lvlP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ctx.dpf(1f) }
    private val drP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1.6f) }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1f)
        pathEffect = DashPathEffect(floatArrayOf(ctx.dpf(4f), ctx.dpf(4f)), 0f)
    }
    private val tagP = Paint()
    private val tagTxtP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BG; textSize = sp(11f); typeface = Typeface.DEFAULT_BOLD }
    private val boxP = Paint().apply { color = 0xE6121922.toInt() }
    private val infoP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.INK; textSize = sp(12f) }
    private val dotP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    // ---------- Daten ----------

    fun set(list: List<Candle>, daily: Boolean, reset: Boolean) {
        candles = list; this.daily = daily
        recalc(true)
        if (reset) resetView()
        invalidate()
    }

    /** Neue/aktualisierte letzte Kerzen einmischen, Ansicht bleibt stehen. */
    fun merge(upd: List<Candle>) {
        if (candles.isEmpty() || upd.isEmpty()) return
        val l = candles.toMutableList()
        var added = 0
        for (c in upd) {
            val last = l[l.size - 1]
            when {
                c.t == last.t -> l[l.size - 1] = c
                c.t > last.t -> { l.add(c); added++ }
                else -> { val i = l.indexOfLast { it.t == c.t }; if (i >= 0) l[i] = c }
            }
        }
        while (l.size > 1500) { val x = l.removeAt(0); if (sigPre.isNotEmpty() && x.t > sigPre.last().t) sigPre = sigPre + x }
        // Chart läuft mit der Zeit nach rechts weiter (gleiche Lage auf dem Bildschirm);
        // nur wer weit in die Vergangenheit gescrollt hat, bleibt dort stehen
        if (added > 0 && offset > visible * 0.9f) offset += added
        // Preisskala von Hand eingestellt: mit dem Kurs mitwandern statt neu auszurichten
        if (!yAuto && candles.isNotEmpty()) yCenter += l.last().c - candles.last().c
        candles = l
        autoFollow()
        recalc(added > 0)
        invalidate()
    }

    /** Nach einer Weile ohne Berührung: zurück zur aktuellen Kerze und Preisskala automatisch. */
    private fun autoFollow() {
        if (followSec <= 0 || compact) return
        if (System.currentTimeMillis() - lastUser < followSec * 1000L) return
        if (tool != null || selected != null || cross != null || pending.isNotEmpty()) return
        if (offset > 3f) jumpToNow()
    }

    fun clear() {
        candles = emptyList(); oiPts = emptyList(); heatBmp = null; cross = null; selected = null
        liqEvents = emptyList(); llRes = null; ak = null; wave = null; vec = IntArray(0); volOp = null; lvl = Levels.Src(); mtf = emptyMap()
        invalidate()
    }

    fun resetView() {
        yAuto = true
        visible = min(80f, max(15f, candles.size.toFloat()))
        offset = -visible * 0.08f
        cross = null
        invalidate()
    }

    /** Indikatoren neu rechnen. heavy = auch die aufwendigen (Lorentzian, Heatmap, Zonen). */
    private fun recalc(heavy: Boolean) {
        val n = candles.size
        val c = DoubleArray(n) { candles[it].c }
        ema20 = Ind.ema(c, 20); ema50 = Ind.ema(c, 50)
        rsiA = if (showRsi) Ind.rsi(c, 14) else DoubleArray(0)
        vw = if (showVwap && n > 2) Ind.vwapDev(candles, daily) else null
        bbA = if (showBb) Ind.bollinger(c) else null
        sma50 = if (showSma) Ind.sma(c, 50) else DoubleArray(0)
        sma200 = if (showSma) Ind.sma(c, 200) else DoubleArray(0)
        macdA = if (showMacd) Ind.macd(c) else null
        stochA = if (showStoch) Ind.stoch(DoubleArray(n) { candles[it].h }, DoubleArray(n) { candles[it].l }, c) else null
        haCache = null
        val ms = interval(); val rich = n > 0 && !compact
        volOp = if (volOpOn && n > 0) Levels.volA(candles, ms, System.currentTimeMillis()) else null
        vec = if (zones || showAnker && "vec" in akOpt) Levels.vecs(candles) else IntArray(0)
        ak = if (showAnker && rich) Levels.anker(candles, ms, lvl, akOpt) else null
        wave = if (showWave && rich) Levels.wave(candles) else null
        if (heavy) requestHeavy()
    }

    // Aufwendige Berechnungen (Lorentzian, LuxAlgo, Heatmap) laufen gebündelt im Hintergrund,
    // damit Schalter und Gesten flüssig bleiben.
    private val bg = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var heavyGen = 0
    private val heavyRun = Runnable { runHeavy() }
    private fun requestHeavy() { removeCallbacks(heavyRun); postDelayed(heavyRun, 140) }

    class Cluster(val price: Double, val strength: Float, val usd: Double)
    class Seg(val price: Double, val start: Int, val end: Int, val v: Float)
    private class HeatRes(val bmp: Bitmap, val lo: Double, val hi: Double, val prof: FloatArray, val clusters: List<Cluster>, val open: DoubleArray, val segs: List<Seg>, val max: Double)

    private fun runHeavy() {
        calcZones()
        val gen = ++heavyGen
        val cs = candles; val oi = oiPts
        val wLor = showLor; val wLux = showLux; val wLiq = liqOn; val wLl = showLiqLv; val llO = llOn
        val wSig = sigs; val sPre = sigPre; val wSk = showSk; val sLen = skLen; val sTgt = skTgt; val sGood = skOnlyGood
        val pal = heatPal; val mnV = heatMin; val gain = heatGain; val lev = heatLev.copyOf()
        bg.execute {
            val l = if (wLor && cs.size > 60) try { Ind.lorentzian(cs) } catch (e: Exception) { null } else null
            val x = if (wLux && cs.size > 20) try { Lux.compute(cs) } catch (e: Exception) { null } else null
            val skr = if (wSk) try { Sk.compute(cs, sLen, 0.4, sTgt, sGood) } catch (e: Exception) { null } else null
            val br = LinkedHashMap<String, Breakout.Res>(); for (d in wSig) try { Breakout.calc(sigCandles(d, cs, sPre), d, Ui::price)?.let { br[d.id] = it } } catch (e: Exception) { }
            val ll = if (wLl) try { Levels.liq(cs, oi, llO) } catch (e: Exception) { null } else null
            val h = if (wLiq) try { buildLiq(cs, oi, lev, pal, mnV, gain) } catch (e: Exception) { null } else null
            post {
                if (gen != heavyGen) return@post
                lor = l; lux = x; sk = skr; sigRes = br; llRes = ll
                checkSignals(cs)
                if (h != null) { heatBmp = h.bmp; heatLo = h.lo; heatHi = h.hi; heatProf = h.prof; heatClusters = h.clusters; heatOpen = h.open; heatSegs = h.segs; heatMax = h.max } else heatBmp = null
                invalidate()
            }
        }
    }

    private fun interval(): Long = if (candles.size >= 2) candles[1].t - candles[0].t else 60_000L
    private fun idxOfTime(t: Long): Float = ((t - candles[0].t).toDouble() / interval()).toFloat()
    private fun timeOfIdx(i: Int): Long = candles[0].t + i * interval()
    private fun xOfIdx(i: Float) = (i - first + 0.5f) * cw
    private fun xOfT(t: Long) = xOfIdx(idxOfTime(t))
    private fun yOf(v: Double) = ((mx - v) / (mx - mn) * priceH).toFloat()
    private fun priceOfY(y: Float) = mx - y / priceH * (mx - mn)
    private fun idxAtX(x: Float) = (first + x / cw - 0.5f).roundToInt()

    private fun clampView() {
        val n = candles.size.toFloat()
        visible = visible.coerceIn(15f, max(15f, n))
        offset = offset.coerceIn(-visible * 0.6f, max(0f, n - 10f))
    }

    // ---------- Liq-Heatmap (geschätzt) ----------

    class LiqLevel(val price: Double, var amt: Double, val start: Int, var end: Int, val long: Boolean)
    private var oiPts: List<Pair<Long, Double>> = emptyList()
    private var heatBmp: Bitmap? = null
    private var heatLo = 0.0
    private var heatHi = 1.0
    private val heatRows = 900
    private var heatOpen = DoubleArray(0)
    private var heatMax = 0.0
    private var heatSegs: List<Seg> = emptyList()
    private val segP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.BUTT }
    var heatWinH = 72
        set(v) { field = v; requestHeavy() }
    private val heatBmpP = Paint()     // ohne Filter: scharfe Balken
    private var heatProf = FloatArray(0)
    private var heatClusters: List<Cluster> = emptyList()
    var heatBg = true
        set(v) { field = v; invalidate() }
    var heatSide = true
        set(v) { field = v; invalidate() }
    var heatLabels = true
        set(v) { field = v; invalidate() }
    var heatLeft = true
        set(v) { field = v; invalidate() }

    /** Open-Interest-Verlauf (Zeit, USD) für die Liq-Heatmap setzen. */
    fun setOi(l: List<Pair<Long, Double>>) { oiPts = l; requestHeavy() }

    /**
     * Prinzip wie bei CoinGlass: steigt das Open Interest, wurden Positionen eröffnet (je halb Long/Short,
     * verteilt auf 10x/25x/50x/100x). Daraus ergeben sich Liquidationspreise; erreicht der Kurs ein Level,
     * ist es verbraucht. Ergebnis wird als weiches Farbbild (Bitmap) gerendert.
     */
    private fun buildLiq(candles: List<Candle>, oiPts: List<Pair<Long, Double>>, heatLev: BooleanArray,
                         pal: Int, heatMin: Float, heatGain: Float): HeatRes? {
        val n = candles.size
        if (oiPts.size < 2 || n < 2) return null
        val iv = candles[1].t - candles[0].t; val t0 = candles[0].t
        val winStart = if (heatWinH > 0) candles[n - 1].t - heatWinH * 3_600_000L else Long.MIN_VALUE
        val dOi = DoubleArray(n)
        for (j in 1 until oiPts.size) {
            val idx = ((oiPts[j].first - t0) / iv).toInt()
            if (idx in 0 until n) dOi[idx] += oiPts[j].second - oiPts[j - 1].second
        }
        val lev = doubleArrayOf(10.0, 25.0, 50.0, 100.0)
        val w = doubleArrayOf(0.3, 0.3, 0.25, 0.15)
        val act = ArrayList<LiqLevel>(); val all = ArrayList<LiqLevel>()
        for (i in 0 until n) {
            val k = candles[i]
            val iter = act.iterator()
            while (iter.hasNext()) {
                val L = iter.next()
                if ((L.long && k.l <= L.price) || (!L.long && k.h >= L.price)) { L.end = i; iter.remove() }
            }
            val d = dOi[i]
            if (d > 0 && k.t >= winStart) {
                val tp = (k.h + k.l + k.c) / 3
                for (t in lev.indices) {
                    if (!heatLev[t]) continue
                    val a = d * 0.5 * w[t]
                    val lo = LiqLevel(tp * (1 - 1 / lev[t] + 0.004), a, i, -1, true)
                    val sh = LiqLevel(tp * (1 + 1 / lev[t] - 0.004), a, i, -1, false)
                    act.add(lo); act.add(sh); all.add(lo); all.add(sh)
                }
            } else if (d < 0 && act.isNotEmpty()) {
                val tot = act.sumOf { it.amt }
                val f = max(0.0, 1 + d / max(tot, 1.0))
                for (L in act) L.amt *= f
            }
        }
        if (all.isEmpty()) return null
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (k in candles) { lo = min(lo, k.l); hi = max(hi, k.h) }
        val heatLo = lo * 0.9; val heatHi = hi * 1.1
        val R = heatRows
        // scharfe waagerechte Balken wie bei CoinGlass: jedes Level eine Zeile, kein Weichzeichnen
        val rowOpen = DoubleArray(R)
        for (L in all) {
            if (L.amt <= 0 || L.end >= 0) continue
            val r = ((heatHi - L.price) / (heatHi - heatLo) * R).toInt()
            if (r in 0 until R) rowOpen[r] += L.amt
        }
        val bmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        // klare Striche: Level je Preiszeile und Startkerze zusammenfassen
        val segMap = HashMap<Long, DoubleArray>()      // Schlüssel (Zeile, Start) → [Betrag, Ende]
        for (L in all) {
            if (L.amt <= 0) continue
            val r = ((heatHi - L.price) / (heatHi - heatLo) * R).toInt()
            if (r !in 0 until R) continue
            val key = r.toLong() * 100000L + L.start
            val e = (if (L.end < 0) -1 else L.end).toDouble()
            val cur = segMap[key]
            if (cur == null) segMap[key] = doubleArrayOf(L.amt, e)
            else { cur[0] += L.amt; if (e < 0 || (cur[1] >= 0 && e > cur[1])) cur[1] = e }
        }
        val amts = segMap.values.map { it[0] }.sorted()
        val sref = if (amts.isEmpty()) 1.0 else amts[min(amts.size - 1, (amts.size * 0.995).toInt())]
        val segs = ArrayList<Seg>()
        for ((key, v) in segMap) {
            val f = min(1.0, Math.pow(v[0] / sref, 0.7) * heatGain)
            if (f < heatMin) continue
            val r = (key / 100000L).toInt(); val st = (key % 100000L).toInt()
            segs.add(Seg(heatHi - (r + 0.5) * (heatHi - heatLo) / R, st, v[1].toInt(), f.toFloat()))
        }
        segs.sortBy { it.v }
        // Profil (offene Liquidität je Zeile) + größte Liquidation über/unter dem Kurs
        val maxRow = rowOpen.maxOrNull() ?: 0.0
        val prof = FloatArray(R) { r -> if (maxRow > 0) (rowOpen[r] / maxRow).toFloat() else 0f }
        val last = candles[n - 1].c
        fun rowPrice(r: Int) = heatHi - (r + 0.5) * (heatHi - heatLo) / R
        var bu = -1; var bd = -1; var vu = 0.0; var vd = 0.0
        for (r in 0 until R) {
            var s = 0.0
            for (q in max(0, r - 2)..min(R - 1, r + 2)) s += rowOpen[q]
            if (rowPrice(r) > last && s > vu) { vu = s; bu = r }
            if (rowPrice(r) < last && s > vd) { vd = s; bd = r }
        }
        val cl = ArrayList<Cluster>()
        if (bu >= 0) cl.add(Cluster(rowPrice(bu), 1f, vu))
        if (bd >= 0) cl.add(Cluster(rowPrice(bd), 1f, vd))
        return HeatRes(bmp, heatLo, heatHi, prof, cl, rowOpen, segs, sref * Math.pow(1.0 / max(.1f, heatGain), 1 / .7))
    }

    /** Farbschemen: erste Farbe = Hintergrund, letzte = stärkste Liquidation. */
    fun heatStops(pal: Int): IntArray = when (pal) {
        1 -> intArrayOf(0x12020A, 0x4A0B12, 0xA3161A, 0xE8501A, 0xFFA21F, 0xFFF4C2)   // Glut
        2 -> intArrayOf(0x050A1F, 0x0B2A6B, 0x1450C8, 0x1F9BFF, 0x7FE0FF, 0xF2FFFF)   // Blau
        3 -> intArrayOf(0x0B1A12, 0x14532D, 0x16A34A, 0x84CC16, 0xFACC15, 0xFEF9C3)   // Grün-Gelb
        else -> intArrayOf(0x140A2A, 0x4A1F8C, 0x3A5BC7, 0x1FA3A8, 0x2EE59D, 0xE8FF8A) // CoinGlass
    }

    private fun heat(f: Double, pal: Int = heatPal): Int {
        val stops = heatStops(pal)
        val pos = 1 + f.coerceIn(0.0, 1.0) * (stops.size - 2)
        val i = min(stops.size - 2, floor(pos).toInt())
        val c = mix(stops[i], stops[i + 1], pos - i)
        return (0xF0 shl 24) or c
    }

    /** Rechts: Profil + Summenkurve wie bei CoinGlass (oben Shorts rot, unten Longs grün) und Max-Liquidationen beschriftet. */
    private fun drawHeatSide(cv: Canvas) {
        val R = heatProf.size
        if (R == 0 || candles.isEmpty()) return
        val last = candles.last().c
        val ly = yOf(last)
        fun yr(r: Int) = yOf(heatHi - r * (heatHi - heatLo) / R)
        if (heatSide) {
            val pw = plotW * if (resources.configuration.smallestScreenWidthDp < 600) 0.22f else 0.17f
            // links (Standard), damit rechts das Volumenprofil vom Zonen-Score frei bleibt
            val x0 = if (heatLeft) 0f else plotW - pw
            fillP.color = 0xCC12081F.toInt(); cv.drawRect(x0, 0f, x0 + pw, priceH, fillP)
            // Balken je Preis
            for (r in 0 until R) {
                val v = heatProf[r]
                if (v < 0.02f) continue
                val y1 = yr(r); val y2 = yr(r + 1)
                if (y2 < 0 || y1 > priceH) continue
                fillP.color = heat(min(1.0, Math.pow(v.toDouble(), 0.6) * heatGain))
                cv.drawRect(x0, y1, x0 + v * pw * 0.85f, max(y2, y1 + 1.5f), fillP)
            }
            // Summenkurven vom Kurs nach außen
            val open = heatOpen
            if (open.size == R) {
                val pr = { r: Int -> heatHi - (r + 0.5) * (heatHi - heatLo) / R }
                var sumU = 0.0; var sumD = 0.0
                for (r in 0 until R) if (pr(r) > last) sumU += open[r] else sumD += open[r]
                val mxS = max(sumU, sumD).coerceAtLeast(1.0)
                val pu = Path(); val pd = Path()
                var acc = 0.0
                pu.moveTo(x0, ly)
                for (r in R - 1 downTo 0) { if (pr(r) <= last) continue; acc += open[r]; pu.lineTo(x0 + (acc / mxS * pw).toFloat(), yr(r)) }
                pu.lineTo(x0, yr(0)); pu.close()
                acc = 0.0; pd.moveTo(x0, ly)
                for (r in 0 until R) { if (pr(r) >= last) continue; acc += open[r]; pd.lineTo(x0 + (acc / mxS * pw).toFloat(), yr(r + 1)) }
                pd.lineTo(x0, yr(R)); pd.close()
                fillP.color = 0x44EF4444; cv.drawPath(pu, fillP)
                fillP.color = 0x4422C55E; cv.drawPath(pd, fillP)
                loupeRing.color = 0xFFF87171.toInt(); loupeRing.strokeWidth = dp(1.5f); cv.drawPath(pu, loupeRing)
                loupeRing.color = 0xFF4ADE80.toInt(); cv.drawPath(pd, loupeRing)
            }
            dashP.color = 0x88FFFFFF.toInt(); path.reset(); path.moveTo(x0, ly); path.lineTo(x0 + pw, ly); cv.drawPath(path, dashP)
        }
        if (heatLabels) for ((j, c) in heatClusters.withIndex()) {
            val y = yOf(c.price)
            if (y < dp(10f) || y > priceH - dp(6f)) continue
            val short = c.price > last
            val col = if (short) 0xFFEF4444.toInt() else 0xFF22C55E.toInt()
            dashP.color = col; path.reset(); path.moveTo(0f, y); path.lineTo(plotW, y); cv.drawPath(path, dashP)
            val t = (if (short) "Max. Short-Liq. " else "Max. Long-Liq. ") + Ui.vol(c.usd) + " $  ·  " + Ui.price(c.price)
            lblP.textAlign = Paint.Align.LEFT
            val tw = lblP.measureText(t)
            val bx = if (heatSide && heatLeft) plotW * (if (resources.configuration.smallestScreenWidthDp < 600) 0.22f else 0.17f) + dp(8f) else dp(8f)
            fillP.color = col; cv.drawRoundRect(bx, y - dp(10f), bx + tw + dp(12f), y + dp(6f), dp(6f), dp(6f), fillP)
            lblP.color = 0xFFFFFFFF.toInt(); cv.drawText(t, bx + dp(6f), y + dp(2f), lblP)
        }
    }

    private fun mix(a: Int, b: Int, t: Double): Int {
        val r = ((a shr 16 and 255) + ((b shr 16 and 255) - (a shr 16 and 255)) * t).toInt()
        val g = ((a shr 8 and 255) + ((b shr 8 and 255) - (a shr 8 and 255)) * t).toInt()
        val bl = ((a and 255) + ((b and 255) - (a and 255)) * t).toInt()
        return (r shl 16) or (g shl 8) or bl
    }

    // ---------- Aussehen (Design) ----------

    var theme = 0
    var candleStyle = 0          // 0 Kerzen · 1 hohl · 2 Heikin-Ashi · 3 Fläche
    var watermark = ""
    var showWatermark = true
    var showCountdown = true
    var showGrid = true
    var showOhlc = true
    var showSession = true
    var sessionBg = true
    var sessionLbl = true
    var followSec = 30
    var wmSize = 0          // Wasserzeichen-Größe (0 = automatisch)
    var wmPos = 0           // 0 Mitte · 1 oben-links · 2 oben-rechts · 3 unten-links · 4 unten-rechts
    var wmAlpha = 14        // Wasserzeichen-Deckkraft 0–255
    var gridW = 1           // Gitter-Linienbreite
    var gridColorOv = 0     // Gitter-Farbe (0 = Theme)
    private var layout = JSONObject()   // frei verschieb-/skalierbare Elemente (vom PC-Terminal)
    var hi24 = 0.0
        set(v) { field = v; invalidate() }
    var lo24 = 0.0
        set(v) { field = v; invalidate() }
    private var plusRect: RectF? = null
    private var lastUser = 0L
    private var upC = Ui.UP
    private var dnC = Ui.DN
    private var bgTop = Ui.BG
    private var bgBot = Ui.BG
    private val hollowP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1.2f) }
    private val wmP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val bgP = Paint()
    private var bgShaderH = -1f
    private val scroller = android.widget.OverScroller(ctx)
    private var flingLast = 0
    private var nowRect: RectF? = null

    override fun onAttachedToWindow() { super.onAttachedToWindow(); loadLook() }

    /** Maus: Rad = zoomen, Rad seitlich = in der Zeit scrollen. */
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER) && e.actionMasked == MotionEvent.ACTION_SCROLL && candles.size > 1) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL); val h = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if (v != 0f) visible = (visible * (if (v > 0) 0.85f else 1.18f)).coerceIn(15f, max(15f, candles.size.toFloat()))
            if (h != 0f) offset += h * visible * 0.1f
            lastUser = System.currentTimeMillis(); invalidate(); return true
        }
        return super.onGenericMotionEvent(e)
    }

    /** Chart-Maße fürs PC-Terminal merken (pixelgenaue Vorschau); nur Vollchart, nicht synchronisiert. */
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (compact || w <= 0 || h <= 0) return
        val dm = resources.displayMetrics
        val g = JSONObject().put("w", w).put("h", h).put("d", dm.density.toDouble())
            .put("fs", resources.configuration.fontScale.toDouble()).put("sw", resources.configuration.smallestScreenWidthDp)
        context.getSharedPreferences("dev", Context.MODE_PRIVATE).edit().putString("geom", g.toString()).apply()
    }

    // ---- Drag-Engine: Element-Layout vom PC-Terminal {id:{on,x,y,s}} ----
    // x/y = Anteil der Bezugsfläche (linke obere Ecke), s = Größe in % (0 = normal; beim Wasserzeichen sp)
    private fun el(id: String): JSONObject? = layout.optJSONObject(id)
    private fun elOn(id: String) = el(id)?.optBoolean("on", true) ?: true
    private fun elS(id: String): Float { val v = el(id)?.optDouble("s", 0.0) ?: 0.0; return if (v > 0) (v / 100.0).toFloat().coerceIn(0.3f, 4f) else 1f }
    private fun elX(id: String, rw: Float, def: Float): Float = el(id)?.takeIf { it.has("x") }?.let { (it.optDouble("x") * rw).toFloat() } ?: def
    private fun elY(id: String, rh: Float, def: Float): Float = el(id)?.takeIf { it.has("y") }?.let { (it.optDouble("y") * rh).toFloat() } ?: def
    /** Element zeichnen: Standard-Ecke (dx,dy) → hingezogene Position (Anteil von rw×rh), skaliert um die Ecke. */
    private inline fun placed(cv: Canvas, id: String, dx: Float, dy: Float, rw: Float, rh: Float, draw: () -> Unit) {
        val s = elS(id)
        cv.save()
        cv.translate(elX(id, rw, dx) - dx, elY(id, rh, dy) - dy)
        if (s != 1f) cv.scale(s, s, dx, dy)
        draw()
        cv.restore()
    }

    /** Design aus den Einstellungen laden (gilt für alle Charts in DayOS). */
    fun loadLook() {
        val p = context.getSharedPreferences("trading", Context.MODE_PRIVATE)
        theme = p.getInt("chTheme", 4); candleStyle = p.getInt("chStyle", 0)
        showWatermark = p.getBoolean("chWm", true); showCountdown = p.getBoolean("chCd", true)
        showGrid = p.getBoolean("chGrid", true); showOhlc = p.getBoolean("chOhlc", true)
        volOpOn = p.getBoolean("chVolOp", true)
        showSession = false;   // Sitzung steht jetzt oben in der Leiste neben den Zeiteinheiten
        sessionBg = p.getBoolean("chSessBg", true)
        sessionLbl = p.getBoolean("chSessLbl", true); followSec = p.getInt("chFollow", 0)
        when (theme) {
            1 -> { bgTop = 0xFF000000.toInt(); bgBot = 0xFF000000.toInt(); upC = 0xFF00E676.toInt(); dnC = 0xFFFF1744.toInt(); gridP.color = 0x12FFFFFF }
            2 -> { bgTop = 0xFF0D0726.toInt(); bgBot = 0xFF020108.toInt(); upC = 0xFF00F0FF.toInt(); dnC = 0xFFFF2BD6.toInt(); gridP.color = 0x1CB388FF }
            4 -> { bgTop = 0xFF150B2E.toInt(); bgBot = 0xFF0A0518.toInt(); upC = 0xFF2EE59D.toInt(); dnC = 0xFFFF4D8D.toInt(); gridP.color = 0x179678FF }
            3 -> { bgTop = Ui.BG; bgBot = Ui.BG; upC = Ui.UP; dnC = Ui.DN; gridP.color = Ui.LINE }
            else -> { bgTop = 0xFF0B111B.toInt(); bgBot = 0xFF020306.toInt(); upC = 0xFF26D9A3.toInt(); dnC = 0xFFFF4D6D.toInt(); gridP.color = 0x14FFFFFF }
        }
        gridP.pathEffect = if (theme == 3) null else DashPathEffect(floatArrayOf(dp(2f), dp(5f)), 0f)
        // Feineinstellungen (vom PC-Terminal steuerbar)
        gridW = p.getInt("gridW", 1); gridP.strokeWidth = max(1f, dp(gridW.toFloat()))
        gridColorOv = p.getInt("gridColor", 0); if (gridColorOv != 0) gridP.color = gridColorOv
        wmSize = p.getInt("wmSize", 0); wmPos = p.getInt("wmPos", 0); wmAlpha = p.getInt("wmAlpha", 14)
        layout = try { JSONObject(p.getString("layout", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        // Liq-Heatmap-Look überall gleich (Farben, Schwelle, Leuchtkraft, Hebel)
        heatPal = p.getInt("hpal", 0); heatMin = p.getInt("hmin", 15) / 100f; heatGain = p.getInt("hgain", 15) / 10f
        heatLev = booleanArrayOf(p.getBoolean("hl10", true), p.getBoolean("hl25", true), p.getBoolean("hl50", true), p.getBoolean("hl100", true))
        bgShaderH = -1f
        if (candles.isNotEmpty()) recalc(false)
        invalidate()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val x = scroller.currX
            offset += (x - flingLast) / cw
            flingLast = x
            clampView(); postInvalidateOnAnimation()
        }
    }

    /** Zurück zur aktuellen Kerze (weich). */
    fun jumpToNow() {
        scroller.forceFinished(true)
        val start = offset
        android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 350
            addUpdateListener { offset = start * (it.animatedValue as Float); invalidate() }
            start()
        }
    }

    private fun heikin(): List<Candle> {
        haCache?.let { if (it.size == candles.size) return it }
        val out = ArrayList<Candle>(candles.size)
        var po = 0.0; var pc = 0.0
        for ((i, k) in candles.withIndex()) {
            val c = (k.o + k.h + k.l + k.c) / 4
            val o = if (i == 0) (k.o + k.c) / 2 else (po + pc) / 2
            out.add(Candle(k.t, o, max(k.h, max(o, c)), min(k.l, min(o, c)), c, k.v)); po = o; pc = c
        }
        haCache = out
        return out
    }

    private fun countdown(): String? {
        if (candles.size < 2) return null
        val left = candles.last().t + interval() - System.currentTimeMillis()
        if (left <= 0 || left > 8 * 86_400_000L) return null
        val s = left / 1000
        return if (s >= 3600) String.format(Locale.GERMANY, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
        else String.format(Locale.GERMANY, "%02d:%02d", s / 60, s % 60)
    }

    /** Signale für Alarme: (Art, Schlüssel, Text). Art = "sk" oder "zone". */
    var onSignal: ((String, String, String) -> Unit)? = null

    private fun checkSignals(cs: List<Candle>) {
        val n = cs.size
        if (n < 30 || onSignal == null) return
        sk?.trades?.lastOrNull()?.let { t ->
            if (t.iTrig >= n - 2 && t.ok) onSignal?.invoke("sk", "sk${cs[t.iTrig].t}",
                "SK ${if (t.long) "LONG" else "SHORT"} ✓ an GKL 50 · Einstieg ${Ui.price(t.entry)} · SL ${Ui.price(t.sl)} · Ziel ${Ui.price(t.tp)}")
        }
        for (d in sigs) sigRes[d.id]?.let { b ->
            val z = cs[n - 1].t; val o = b.open; val id = "${d.id}${cs[1].t - cs[0].t}"
            if (o != null && o.t0 == z) onSignal?.invoke("brk", "$id${o.t0}", "${d.name} ${if (o.long) "LONG" else "SHORT"} · Einstieg ${Ui.price(o.e)} · Stop ${Ui.price(o.sl)} · ½ raus ${Ui.price(o.t1)} · Ziel ${Ui.price(o.tp)}")
            if (o != null && o.pt == z) onSignal?.invoke("brk", "${id}p${o.t0}", "${d.name}: Hälfte raus bei ${Ui.price(o.t1)}, Stop auf Einstieg ${Ui.price(o.e)}")
            b.trades.lastOrNull()?.let { t -> if (t.t == z) onSignal?.invoke("brk", "${id}x${t.t0}", "${d.name}: Ausstieg ${Ui.price(t.exit)} · ${t.reason} ${rTxt(t.r)}") }
        }
        if (zones) {
            val k = cs[n - 1]
            for (o in obs) {
                val sc = score(o.lo, o.hi, emptyList(), n - 1)
                if (sc < 3) continue
                if (k.l <= o.hi && k.h >= o.lo) onSignal?.invoke("zone", "zone${o.idx}${o.lo}",
                    "Kurs in Zone ${stars(sc)} (${if (o.bull) "Unterstützung" else "Widerstand"}) ${Ui.price(o.lo)} – ${Ui.price(o.hi)}")
            }
        }
    }

    // ---------- SK-System + Trade-Plan (aus dem AIO) ----------

    var showSk = false
        set(v) { if (field == v) return; field = v; if (!v) sk = null; requestHeavy(); invalidate() }
    /** Signal-Indikatoren (Breakout.kt): Einstieg, Stop, Teilgewinn und Ausstieg wie der Bot. Welche hier passen, entscheidet TradingActivity.applySig. */
    var sigs: List<Breakout.Def> = emptyList()
        set(v) { if (field == v) return; field = v; sigRes = emptyMap(); requestHeavy(); invalidate() }
    /** Hinweis in der Legende, wenn ein Indikator an ist, aber nicht zu Coin oder Zeiteinheit passt. */
    var sigNote = ""
        set(v) { if (field == v) return; field = v; invalidate() }
    /** Ältere Kerzen vor dem Chart, nur für die Indikatoren mit fester Zeiteinheit. */
    var sigPre: List<Candle> = emptyList()
        set(v) { field = v; if (sigs.isNotEmpty()) requestHeavy() }
    private var sigRes: Map<String, Breakout.Res> = emptyMap()
    private fun sigCandles(d: Breakout.Def, cs: List<Candle>, pre: List<Candle>): List<Candle> {
        if (d.coin.isEmpty() || pre.isEmpty() || cs.size < 2) return cs
        val p = pre.filter { it.t < cs[0].t }; return if (p.isNotEmpty() && cs[0].t - p.last().t <= 2 * (cs[1].t - cs[0].t)) p + cs else cs
    }
    private fun rTxt(r: Double) = String.format(java.util.Locale.GERMANY, "%+.2f R", r)

    private fun drawBrk(cv: Canvas, i0: Int, i1: Int, d: Breakout.Def) {
        val n = candles.size; if (n < 60) return
        if (Breakout.hit((sigRes[d.id] ?: return).open, candles[n - 1])) { val cs = candles; (try { Breakout.calc(sigCandles(d, cs, sigPre), d, Ui::price) } catch (e: Exception) { null })?.let { sigRes = sigRes + (d.id to it) }; post { checkSignals(cs) } }
        val r = sigRes[d.id] ?: return; val c0 = candles[0].t
        val green = 0xFF22C55E.toInt(); val red = 0xFFEF4444.toInt(); val blue = 0xFF2E9BFF.toInt(); val orange = 0xFFF7931A.toInt()
        fun x(i: Int) = xOfIdx(i.toFloat())
        fun at(t: Long): Int { var i = idxOfTime(t).toInt().coerceIn(0, n - 1); while (i > 0 && candles[i].t > t) i--; while (i < n - 1 && candles[i].t < t) i++; return i }
        fun line(a: Float, b: Float, p: Double, col: Int) { dashP.color = col; path.reset(); path.moveTo(a, yOf(p)); path.lineTo(b, yOf(p)); cv.drawPath(path, dashP) }
        fun tag(t: String, xx: Float, yy: Float, col: Int) {
            lblP.textAlign = Paint.Align.CENTER; val tw = lblP.measureText(t) + dp(8f)
            fillP.color = col; cv.drawRoundRect(xx - tw / 2, yy - dp(9f), xx + tw / 2, yy + dp(4f), dp(4f), dp(4f), fillP)
            lblP.color = 0xFFFFFFFF.toInt(); cv.drawText(t, xx, yy + dp(1f), lblP); lblP.textAlign = Paint.Align.LEFT
        }
        fun note(t: String, p: Double, col: Int, dy: Float = -dp(3f)) { zoneTxt.color = col; zoneTxt.textAlign = Paint.Align.RIGHT; cv.drawText(t, plotW - dp(4f), yOf(p) + dy, zoneTxt); zoneTxt.textAlign = Paint.Align.LEFT }
        /** Ein Trade; t = null: läuft noch. */
        fun trade(t: BotEngine.Trade?, l: Boolean, t0: Long, e: Double, sl: Double, tp: Double, t1: Double, pt: Long) {
            if (t != null && t.t < c0) return; val up = if (l) -dp(6f) else dp(16f); val dn = if (l) dp(16f) else -dp(6f)
            val a = at(t0); val b = if (t == null) n - 1 else at(t.t); if (b < i0 - 2 || a > i1 + 2) return
            val xs = x(a); val xe = if (t == null) plotW else max(x(b), xs + cw); val p = if (pt > 0) x(at(pt)) else xe
            zoneP.color = 0x1722C55E; cv.drawRect(xs, yOf(max(tp, e)), xe, yOf(min(tp, e)), zoneP); zoneP.color = 0x21EF4444; cv.drawRect(xs, yOf(max(e, sl)), p, yOf(min(e, sl)), zoneP)
            line(xs, p, sl, red); line(xs, xe, tp, green); line(xs, p, t1, blue); line(xs, xe, e, 0xB3FFFFFF.toInt())
            if (t0 >= c0) tag(if (l) "▲ Long" else "▼ Short", xs, yOf(if (l) candles[a].l else candles[a].h) + dn, if (l) green else 0xFFE879F9.toInt())
            if (pt >= c0) tag("½ raus", p, yOf(t1) + up, blue)
            if (t != null) tag((if (t.reason == "Ziel") "✓ Ziel " else if (t.reason == "Stop-Loss") "✗ Stop " else "● Rest raus ") + rTxt(t.r), xe, if (t.reason == "Ziel") yOf(tp) + up else yOf(t.exit) + dn, if (t.r > .05) green else red)
            else { note("Ziel ${Ui.price(tp)}", tp, green); if (pt == 0L) { note("½ raus ${Ui.price(t1)}", t1, blue); note("Stop ${Ui.price(sl)}", sl, red) }; note((if (pt > 0) "Einstieg = Stop " else "Einstieg ") + Ui.price(e), e, 0xFFFFFFFF.toInt(), if (l) -dp(3f) else dp(13f)) }
        }
        for (t in r.trades) trade(t, t.long, t.t0, t.e, t.sl, t.tp, t.t1, t.pt)
        val o = r.open
        if (o != null) trade(null, o.long, o.t0, o.e, o.sl, o.tp, o.t1, o.pt)
        else {
            line(x(max(0, n - 1 - d.n)), plotW, r.hi, orange)
            zoneTxt.color = orange; zoneTxt.textAlign = Paint.Align.RIGHT; cv.drawText(r.wait, plotW - dp(4f), (yOf(r.hi).let { if (it < dp(62f)) it + dp(14f) else it - dp(3f) }).coerceIn(dp(48f), priceH - dp(8f)), zoneTxt); zoneTxt.textAlign = Paint.Align.LEFT
        }
    }

    /** SK-Sequenzen auch im kompakten Chart zeichnen (z. B. Bildschirmschoner). */
    var skCompact = false
    var skLen = 10
    var skTgt = 0.618
    var skOnlyGood = true
    private var sk: Sk.Res? = null
    fun setSk(len: Int, tgt: Double, onlyGood: Boolean) { skLen = len; skTgt = tgt; skOnlyGood = onlyGood; requestHeavy() }

    var showPlan = false
        set(v) { field = v; invalidate() }
    var planCrv = 3.0
    var planTp1 = false
    var planMinScore = 3
    var showStars = true

    private fun stars(sc: Int) = if (sc >= 4) "★★★" else if (sc == 3) "★★☆" else "★☆☆"

    private fun atrLast(): Double {
        val n = candles.size
        if (n < 2) return 0.0
        var a = candles[0].h - candles[0].l
        for (i in 1 until n) {
            val k = candles[i]; val pc = candles[i - 1].c
            val tr = max(k.h - k.l, max(abs(k.h - pc), abs(k.l - pc)))
            a = (a * 13 + tr) / 14
        }
        return a
    }

    private fun drawSk(cv: Canvas, i0: Int, i1: Int) {
        val r = sk ?: return
        val n = candles.size
        val green = 0xFF22C55E.toInt(); val red = 0xFFEF4444.toInt(); val gray = 0xFF64748B.toInt()
        fun x(i: Int) = xOfIdx(i.toFloat())
        fun tag(t: String, xx: Float, yy: Float, col: Int) {
            lblP.textAlign = Paint.Align.CENTER
            val tw = lblP.measureText(t) + dp(8f)
            fillP.color = col; cv.drawRoundRect(xx - tw / 2, yy - dp(9f), xx + tw / 2, yy + dp(4f), dp(4f), dp(4f), fillP)
            lblP.color = 0xFFFFFFFF.toInt(); cv.drawText(t, xx, yy + dp(1f), lblP)
            lblP.textAlign = Paint.Align.LEFT
        }
        // wartende Sequenzen: 0→A + GKL-Zone 50–66,7
        for (a in listOfNotNull(r.armedL, r.armedS)) {
            val x0 = x(a.i0); val xA = x(a.iA)
            val col = if (a.long) green else red
            emaP.color = (0xAA shl 24) or (col and 0xFFFFFF); emaP.strokeWidth = dp(1.5f)
            cv.drawLine(x0, yOf(a.p0), xA, yOf(a.pA), emaP)
            val d = a.pA - a.p0
            val g50 = a.pA - 0.5 * d; val g667 = a.pA - 0.667 * d
            zoneP.color = (0x33 shl 24) or (col and 0xFFFFFF)
            cv.drawRect(max(0f, xA), yOf(max(g50, g667)), plotW, yOf(min(g50, g667)), zoneP)
            zoneTxt.color = col; zoneTxt.textAlign = Paint.Align.LEFT
            val ok = a.cvdOk && a.impOk
            cv.drawText((if (a.long) "SK Long wartet" else "SK Short wartet") + " · GKL 50 " + Ui.price(g50) +
                " · CVD " + (if (a.cvdOk) "✓" else "✗") + (if (!a.impOk) " · zu langsam" else "") + (if (ok) "" else " (unbestätigt)"),
                max(0f, xA) + dp(4f), yOf(g50) - dp(3f), zoneTxt)
            tag("0", x0, yOf(a.p0) + if (a.long) dp(14f) else -dp(4f), gray)
            tag("A", xA, yOf(a.pA) + if (a.long) -dp(4f) else dp(14f), col)
        }
        // ausgelöste Trades
        for (t in r.trades) {
            val end = if (t.iEnd < 0) n - 1 else t.iEnd
            if (end < i0 - 2 || t.iTrig > i1 + 2) continue
            val col = if (!t.ok) gray else if (t.long) green else red
            val xs = x(t.iTrig); val xe = if (t.iEnd < 0) plotW else x(end)
            dashP.color = (0xCC shl 24) or (red and 0xFFFFFF); path.reset(); path.moveTo(xs, yOf(t.sl)); path.lineTo(xe, yOf(t.sl)); cv.drawPath(path, dashP)
            dashP.color = (0xCC shl 24) or (green and 0xFFFFFF); path.reset(); path.moveTo(xs, yOf(t.tp)); path.lineTo(xe, yOf(t.tp)); cv.drawPath(path, dashP)
            dashP.color = 0xAAFFFFFF.toInt(); path.reset(); path.moveTo(xs, yOf(t.entry)); path.lineTo(xe, yOf(t.entry)); cv.drawPath(path, dashP)
            val k = candles[t.iTrig]
            tag("SK", xs, if (t.long) yOf(k.l) + dp(16f) else yOf(k.h) - dp(8f), col)
            if (t.iEnd >= 0) tag(if (t.result == 1) "✓" else if (t.result == -1) "✗" else "⏱", xe, yOf(if (t.result == 1) t.tp else t.sl) - dp(6f),
                if (t.result == 1) green else if (t.result == -1) red else gray)
            else {
                zoneTxt.color = col; zoneTxt.textAlign = Paint.Align.RIGHT
                cv.drawText("SK ${if (t.long) "LONG" else "SHORT"} läuft · Ziel ${Ui.price(t.tp)} · SL ${Ui.price(t.sl)}", plotW - dp(4f), yOf(t.tp) - dp(3f), zoneTxt)
                zoneTxt.textAlign = Paint.Align.LEFT
            }
        }
    }

    /** Trade-Plan wie am PC (Plan.kt): nur abgeschlossene Kerzen, ohne Blick in die Zukunft; gecacht bis zur nächsten geschlossenen Kerze. */
    private var planKey = ""
    private var planRes: Plan.Res? = null
    private fun planNow(): Plan.Res? {
        val n = candles.size
        if (n < 31) return null
        val bar = candles[n - 1].t - candles[n - 2].t
        val key = "$n|${candles[n - 2].t}|${candles[0].t}|$planCrv|$planMinScore"
        if (key != planKey) {
            planKey = key
            planRes = try { Plan.last(candles.subList(0, n - 1), planCrv, planMinScore, if (bar >= 86_400_000L) 604_800_000L else 86_400_000L) } catch (e: Exception) { null }
        }
        return planRes
    }

    private fun drawPlan(cv: Canvas, @Suppress("UNUSED_PARAMETER") hvn: List<Double>) {
        val n = candles.size
        val p = planNow() ?: return
        val long = p.long; val entry = p.e; val sl = p.sl; val be = p.be; val tp1 = p.t1; val tp2 = p.tp; val bestSc = p.sc
        val x0 = xOfIdx((n - 1).toFloat()) + cw
        val x1 = min(plotW - dp(4f), x0 + max(dp(90f), cw * 15))
        if (x1 - x0 < dp(30f)) return
        fillP.color = 0x26EF4444; cv.drawRect(x0, yOf(max(entry, sl)), x1, yOf(min(entry, sl)), fillP)
        fillP.color = 0x2622C55E; cv.drawRect(x0, yOf(max(entry, tp2)), x1, yOf(min(entry, tp2)), fillP)
        fun ln(p: Double, col: Int, t: String) {
            val y = yOf(p)
            dashP.color = col; path.reset(); path.moveTo(x0, y); path.lineTo(x1, y); cv.drawPath(path, dashP)
            zoneTxt.color = col or 0xFF000000.toInt(); zoneTxt.textAlign = Paint.Align.LEFT
            val tw = zoneTxt.measureText(t); val ty = slotY(t, x0 + dp(4f), y - dp(1f), zoneTxt)
            fillP.color = 0xCC0B0F17.toInt(); cv.drawRect(x0 + dp(2f), ty - dp(10f), x0 + dp(6f) + tw, ty + dp(3f), fillP)
            cv.drawText(t, x0 + dp(4f), ty, zoneTxt)
        }
        ln(entry, 0xFFE8EEF4.toInt(), "${if (long) "LONG" else "SHORT"}-Plan ${stars(bestSc)} 1:${fmtCrv(planCrv)} · Einstieg ${Ui.price(entry)}")
        ln(sl, 0xFFEF4444.toInt(), "SL ${Ui.price(sl)} (Zone + ¼ ATR)")
        ln(be, 0xFF38BDF8.toInt(), "BE ab ${Ui.price(be)} → SL auf Einstieg")
        if (planTp1) ln(tp1, 0xFF86EFAC.toInt(), "TP1 ${Ui.price(tp1)} · 50 % raus")
        ln(tp2, 0xFF22C55E.toInt(), (if (planTp1) "TP2 " else "Ziel ") + Ui.price(tp2) + " · ${fmtCrv(planCrv)}R")
    }

    private fun fmtCrv(c: Double) = if (c == c.toLong().toDouble()) c.toLong().toString() else String.format(Locale.GERMANY, "%.1f", c)

    // ---------- Beschriftung, Text, Emoji, Stil ----------

    private fun removeDrawing(d: Drawing) { drawings.remove(d); if (selected === d) selected = null; onDrawingsChanged?.invoke(); invalidate() }

    /** Etikett an Linie/Box/Kreis usw. (Text eingeben über ⚙ → Beschriftung). */
    private fun drawLabel(cv: Canvas, d: Drawing, col: Int) {
        if (d.text.isEmpty() || d.type == "text" || d.type == "emoji" || d.pts.isEmpty()) return
        val p = when (d.type) {
            "rect", "circle", "measure" -> if (d.pts.size >= 2) PointF(min(xOfT(d.pts[0].first), xOfT(d.pts[1].first)) + dp(4f), min(yOf(d.pts[0].second), yOf(d.pts[1].second)) + dp(14f)) else null
            "hline", "alarm" -> PointF(dp(8f), yOf(d.pts[0].second) - dp(5f))
            "vline" -> PointF(xOfT(d.pts[0].first) + dp(4f), dp(46f))
            else -> if (d.pts.size >= 2) PointF((xOfT(d.pts[0].first) + xOfT(d.pts[1].first)) / 2, (yOf(d.pts[0].second) + yOf(d.pts[1].second)) / 2 - dp(6f))
                    else PointF(xOfT(d.pts[0].first), yOf(d.pts[0].second) - dp(6f))
        } ?: return
        textDrP.textSize = sp(12f); textDrP.color = col; textDrP.textAlign = Paint.Align.LEFT
        val w = textDrP.measureText(d.text)
        fillP.color = 0xB00B0F17.toInt(); cv.drawRoundRect(p.x - dp(3f), p.y - dp(12f), p.x + w + dp(3f), p.y + dp(3f), dp(4f), dp(4f), fillP)
        cv.drawText(d.text, p.x, p.y, textDrP)
    }

    private fun askText(d: Drawing, done: (String) -> Unit) {
        val ed = android.widget.EditText(context).apply {
            setText(d.text); setTextColor(Ui.INK); setHintTextColor(Ui.MUT); hint = "Text (mehrere Zeilen möglich)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(context, R.style.DayDialog).setTitle(if (d.type == "text") "Text" else "Beschriftung").setView(ed)
            .setPositiveButton("OK") { _, _ -> done(ed.text.toString()) }
            .setNegativeButton("Abbrechen") { _, _ -> if (d.type == "text" && d.text.isEmpty()) done("") }
            .setOnCancelListener { if (d.type == "text" && d.text.isEmpty()) done("") }
            .show()
    }

    private fun askEmoji(done: (String?) -> Unit) {
        var picked = false
        val grid = android.widget.GridLayout(context).apply { columnCount = 6; setPadding(dp(10f).toInt(), dp(8f).toInt(), dp(10f).toInt(), dp(8f).toInt()) }
        lateinit var dlg: AlertDialog
        for (em in Drawing.EMOJIS) grid.addView(android.widget.TextView(context).apply {
            text = em; textSize = 28f; gravity = android.view.Gravity.CENTER
            setPadding(dp(6f).toInt(), dp(6f).toInt(), dp(6f).toInt(), dp(6f).toInt())
            setOnClickListener { picked = true; done(em); dlg.dismiss() }
        })
        dlg = AlertDialog.Builder(context, R.style.DayDialog).setTitle("Emoji wählen").setView(grid)
            .setOnDismissListener { if (!picked) done(null) }.create()
        dlg.show()
    }

    // ---------- Zonen-Score ----------

    class Ob(val idx: Int, val lo: Double, val hi: Double, val bull: Boolean)
    class Liq(val idx: Int, val price: Double, val text: String, val short: Boolean)
    private var obs: List<Ob> = emptyList()
    private var liqs: List<Liq> = emptyList()
    private var vwap = DoubleArray(0)
    private var vsd = DoubleArray(0)
    private var vstart = BooleanArray(0)
    private var vec = IntArray(0)


    private fun calcZones() {
        val n = candles.size
        if (!zones || n < 30) { obs = emptyList(); liqs = emptyList(); vwap = DoubleArray(0); vec = if (showAnker && "vec" in akOpt) Levels.vecs(candles) else IntArray(0); return }
        // ATR 14
        val atr = DoubleArray(n)
        for (i in 0 until n) {
            val k = candles[i]
            val tr = if (i == 0) k.h - k.l else maxOf(k.h - k.l, abs(k.h - candles[i - 1].c), abs(k.l - candles[i - 1].c))
            atr[i] = if (i == 0) tr else (atr[i - 1] * 13 + tr) / 14
        }
        // Order Blocks: letzte Gegenkerze vor einem starken Impuls (> 1,5 ATR in 3 Kerzen), noch nicht durchbrochen
        val bull = ArrayList<Ob>(); val bear = ArrayList<Ob>()
        for (i in 14 until n - 3) {
            val k = candles[i]
            var hiC = -Double.MAX_VALUE; var loC = Double.MAX_VALUE
            for (j in i + 1..i + 3) { hiC = max(hiC, candles[j].c); loC = min(loC, candles[j].c) }
            if (k.c < k.o && hiC - k.h > 1.5 * atr[i]) {
                var hit = false
                for (j in i + 1 until n) if (candles[j].c < k.l) { hit = true; break }
                if (!hit) bull.add(Ob(i, k.l, k.h, true))
            } else if (k.c > k.o && k.l - loC > 1.5 * atr[i]) {
                var hit = false
                for (j in i + 1 until n) if (candles[j].c > k.h) { hit = true; break }
                if (!hit) bear.add(Ob(i, k.l, k.h, false))
            }
        }
        obs = bull.takeLast(3) + bear.takeLast(3)

        vec = Levels.vecs(candles)

        // VWAP mit Bändern, Neustart je Tag (bei 1T/1W je Woche)
        vwap = DoubleArray(n); vsd = DoubleArray(n); vstart = BooleanArray(n)
        val per = if (daily) 7L * 86_400_000L else 86_400_000L
        var pv = 0.0; var vv = 0.0; var pv2 = 0.0; var cur = -1L
        for (i in 0 until n) {
            val k = candles[i]
            val d = (k.t + 4L * 86_400_000L) / per   // Wochen beginnen montags
            if (d != cur) { cur = d; pv = 0.0; vv = 0.0; pv2 = 0.0; vstart[i] = true }
            val tp = (k.h + k.l + k.c) / 3
            pv += tp * k.v; vv += k.v; pv2 += tp * tp * k.v
            val m = if (vv > 0) pv / vv else tp
            vwap[i] = m
            vsd[i] = if (vv > 0) kotlin.math.sqrt(max(0.0, pv2 / vv - m * m)) else 0.0
        }

        // Liquidations-Level (geschätzt) aus den letzten Swing-Hochs/-Tiefs, 25x und 50x
        val ls = ArrayList<Liq>()
        val L = 5
        var ph = 0; var pl = 0
        for (i in n - 1 - L downTo L) {
            var isH = true; var isL = true
            for (j in i - L..i + L) {
                if (candles[j].h > candles[i].h) isH = false
                if (candles[j].l < candles[i].l) isL = false
            }
            if (isH && ph < 2) { ph++; ls.add(Liq(i, candles[i].h * (1 + 1.0 / 25), "Short-Liq 25x", true)); ls.add(Liq(i, candles[i].h * (1 + 1.0 / 50), "Short-Liq 50x", true)) }
            if (isL && pl < 2) { pl++; ls.add(Liq(i, candles[i].l * (1 - 1.0 / 25), "Long-Liq 25x", false)); ls.add(Liq(i, candles[i].l * (1 - 1.0 / 50), "Long-Liq 50x", false)) }
            if (ph >= 2 && pl >= 2) break
        }
        liqs = ls
    }

    /** Volumenprofil über den sichtbaren Bereich: Volumen je Preisstufe. */
    private fun profile(i0: Int, i1: Int, bins: Int): DoubleArray {
        val out = DoubleArray(bins)
        for (i in i0..i1) {
            val k = candles[i]
            val a = ((k.l - mn) / (mx - mn) * bins).toInt().coerceIn(0, bins - 1)
            val b = ((k.h - mn) / (mx - mn) * bins).toInt().coerceIn(0, bins - 1)
            val share = k.v / (b - a + 1)
            for (j in a..b) out[j] += share
        }
        return out
    }

    /** Konfluenz-Score einer Zone: OB + HVN + VWAP/Band + Fib-Level aus eigenen Zeichnungen + Liq-Level. */
    private fun score(lo: Double, hi: Double, hvn: List<Double>, last: Int): Int {
        var s = 1
        val padP = (hi - lo) * 0.25
        val a = lo - padP; val b = hi + padP
        if (hvn.any { it in a..b }) s++
        if (vwap.size == candles.size) {
            val m = vwap[last]; val d = vsd[last]
            if (listOf(m, m + d, m - d, m + 2 * d, m - 2 * d).any { it in a..b }) s++
        }
        val fibHit = drawings.any { dr ->
            dr.type == "fib" && dr.pts.size >= 2 && run {
                val p1 = dr.pts[0].second; val p2 = dr.pts[1].second
                Drawing.GKL.any { r -> (p2 + (p1 - p2) * r) in a..b }
            }
        }
        if (fibHit) s++
        if (liqs.any { it.price in a..b }) s++
        return s
    }

    // ---------- Gesten ----------

    private val scaleDet = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (candles.size < 2) return true
            // nur die waagerechte Fingerbewegung zählt – senkrecht wird nie gestreckt
            if (d.previousSpanX < dp(24f) || d.currentSpanX < dp(24f)) return true
            val f = d.currentSpanX / d.previousSpanX
            if (abs(f - 1f) < 0.002f) return true
            val anchor = first + d.focusX / cw
            visible = (visible / f).coerceIn(15f, max(15f, candles.size.toFloat()))
            val ncw = plotW / visible
            offset = candles.size - visible - (anchor - d.focusX / ncw)
            clampView(); invalidate()
            return true
        }
    })

    private val gest = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (candles.size < 2) return false
            flingLast = 0
            scroller.fling(0, 0, vx.toInt(), 0, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, 0, 0)
            postInvalidateOnAnimation()
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            offset -= dx / cw
            if (!yAuto) yCenter -= dy / priceH * yRange
            clampView(); invalidate()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (e.x > plotW) { yAuto = true; invalidate() } else resetView()
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            cross = PointF(e.x, e.y); crossDrag = true; invalidate()
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            // Mini-Werkzeugleiste der ausgewählten Zeichnung
            for ((r, act) in tbRects) if (r.contains(e.x, e.y)) { toolbarAction(act); return true }
            plusRect?.let { if (it.contains(e.x, e.y)) { showQuickAdd(); return true } }
            nowRect?.let { if (it.contains(e.x, e.y)) { jumpToNow(); return true } }
            if (e.x > plotW) { yAuto = true; invalidate(); return true }
            if (tool != null) { addPoint(e.x, e.y); return true }
            val hit = hitDrawing(e.x, e.y)
            if (hit != null) { selected = hit; invalidate(); return true }
            if (selected != null) { selected = null; invalidate(); return true }
            if (cross != null) { cross = null; invalidate() }
            return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        lastUser = System.currentTimeMillis()
        // 0a) Trennlinie Chart ↔ Oszillator ziehen = Höhe ändern (ohne Bearbeiten-Modus), wird gespeichert und synchronisiert
        if (oscH > 0f && tool == null && boxDrag == null) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (e.x < plotW && abs(e.y - mainH) < dp(14f)) {
                    sepDrag = true; parent?.requestDisallowInterceptTouchEvent(true); invalidate(); return true
                }
                MotionEvent.ACTION_MOVE -> if (sepDrag) {
                    val base = plotH * oscParts(showAio && aio?.wave?.size == candles.size, wave != null && !compact, ak?.cvd != null && !compact).sum().coerceAtLeast(.1f)
                    val want = (plotH - e.y).coerceIn(plotH * 0.1f, plotH * 0.7f)
                    val o = layout.optJSONObject("osc") ?: JSONObject().also { layout.put("osc", it) }
                    o.put("s", (want / base * 100f).toDouble().coerceIn(30.0, 400.0)); invalidate(); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (sepDrag) {
                    sepDrag = false
                    context.getSharedPreferences("trading", Context.MODE_PRIVATE).edit().putString("layout", layout.toString()).apply()
                    invalidate(); return true
                }
            }
            if (sepDrag) return true
        }
        // 0) Demo-Box: Stop (rot), Ziel (grün) oder Limit-Einstieg hoch/runter ziehen
        if (boxDrag == null && e.actionMasked == MotionEvent.ACTION_DOWN && tool == null && !crossDrag && e.x < plotW) {
            val tol = dp(16f)
            boxHandles.filter { e.x >= it.x0 - tol && e.x <= it.x1 + tol && abs(yOf(it.price) - e.y) < tol }
                .minByOrNull { abs(yOf(it.price) - e.y) }?.let { h ->
                    boxDrag = h; boxDragPrice = h.price; parent?.requestDisallowInterceptTouchEvent(true); invalidate(); return true
                }
        }
        boxDrag?.let { h ->
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> { boxDragPrice = priceOfY(e.y.coerceIn(0f, priceH)); invalidate() }
                MotionEvent.ACTION_UP -> { boxDrag = null; onDemoMove?.invoke(h.id, h.which, boxDragPrice); invalidate() }
                MotionEvent.ACTION_CANCEL -> { boxDrag = null; invalidate() }
            }
            return true
        }
        // 1) Fadenkreuz ziehen
        if (crossDrag) {
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> { cross = PointF(e.x, e.y); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> crossDrag = false
            }
            return true
        }
        // 1b) Zeichenwerkzeug aktiv: Finger aufsetzen, mit Lupe genau hinziehen, loslassen = Punkt setzen
        if (tool == "brush" && candles.size >= 2) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (e.x < plotW && e.y < priceH) {
                    toolTouch = true; pending.clear(); pending.add(timeOfX(e.x) to priceOfY(e.y)); invalidate(); return true
                }
                MotionEvent.ACTION_MOVE -> if (toolTouch && e.pointerCount == 1) {
                    val lp = pending.lastOrNull()
                    if (lp == null || hypot(xOfT(lp.first) - e.x, yOf(lp.second) - e.y) > dp(3f)) pending.add(timeOf(e.x) to priceOfY(e.y.coerceIn(0f, priceH)))
                    invalidate(); return true
                }
                MotionEvent.ACTION_UP -> if (toolTouch) {
                    toolTouch = false
                    if (pending.size >= 2) finishDrawing(Drawing("brush", pending.toMutableList(), Drawing.defColor("brush"))) else pending.clear()
                    invalidate(); return true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> if (toolTouch) { toolTouch = false; pending.clear(); invalidate() }
            }
            if (toolTouch) return true
        }
        if (tool != null && candles.size >= 2) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (e.x < plotW && e.y < priceH) {
                    toolTouch = true; loupe = PointF(e.x, e.y); invalidate(); return true
                }
                MotionEvent.ACTION_MOVE -> if (toolTouch && e.pointerCount == 1) {
                    loupe = PointF(e.x.coerceIn(0f, plotW - 1f), e.y.coerceIn(0f, priceH - 1f)); invalidate(); return true
                }
                MotionEvent.ACTION_UP -> if (toolTouch) {
                    toolTouch = false
                    val p = loupe; loupe = null
                    if (p != null) addPoint(p.x, p.y)
                    invalidate(); return true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> if (toolTouch) { toolTouch = false; loupe = null; invalidate() }
            }
            if (toolTouch) return true
        }
        // 2) Zeichnung verschieben / Ankerpunkt ziehen (wie TradingView)
        if (tool == null && candles.size >= 2) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    editMode = -1; editDrag = false
                    if (e.x < plotW && tbRects.none { it.first.contains(e.x, e.y) }) {
                        val sel = selected
                        val a = if (sel != null && !sel.lock) anchorAt(sel, e.x, e.y) else -1
                        if (sel != null && a >= 0) editMode = a
                        else {
                            val h = hitDrawing(e.x, e.y)
                            if (h != null) { selected = h; editMode = if (h.lock) -1 else -2; invalidate() }
                        }
                        if (editMode != -1) {
                            editStartX = e.x; editStartY = e.y
                            editOrig = selected!!.pts.toList()
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> editMode = -1
                MotionEvent.ACTION_MOVE -> if (editMode != -1 && e.pointerCount == 1) {
                    if (!editDrag && hypot(e.x - editStartX, e.y - editStartY) > dp(6f)) {
                        editDrag = true
                        // Zustand vor dem Ziehen merken (mit Originalpunkten)
                        selected?.let { sd -> val now = sd.pts.toList(); sd.pts.clear(); sd.pts.addAll(editOrig); snapshot(); sd.pts.clear(); sd.pts.addAll(now) }
                        val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; gest.onTouchEvent(c); c.recycle()
                    }
                    if (editDrag) { applyEdit(e.x, e.y); loupe = PointF(e.x, e.y); invalidate(); return true }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (editDrag) {
                    editDrag = false; editMode = -1; loupe = null
                    onDrawingsChanged?.invoke(); invalidate()
                    return true
                }
            }
            if (editDrag) return true
        }
        // 3) Achsen: rechts = Preis strecken/stauchen, unten = Zeit strecken/stauchen
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downOnAxis = when {
                    candles.size < 2 || editMode != -1 -> 0
                    e.x > plotW -> 1
                    e.y > plotH - dp(6f) -> 2
                    else -> 0
                }
                axisDrag = false; axisLastY = e.y; axisLastX = e.x
            }
            MotionEvent.ACTION_POINTER_DOWN -> { downOnAxis = 0; axisDrag = false }
            MotionEvent.ACTION_MOVE -> if (downOnAxis != 0 && e.pointerCount == 1 &&
                (axisDrag || abs(e.y - axisLastY) > dp(6f) || abs(e.x - axisLastX) > dp(6f))) {
                if (!axisDrag) {
                    axisDrag = true
                    if (downOnAxis == 1 && yAuto) { yAuto = false; yCenter = (mn + mx) / 2; yRange = mx - mn }
                    val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; gest.onTouchEvent(c); c.recycle()
                }
                if (downOnAxis == 1) {
                    val f = kotlin.math.exp(((e.y - axisLastY) / priceH * 2.5f).toDouble())
                    yRange = (yRange * f).coerceIn(1e-9, 1e12)
                } else {
                    val f = kotlin.math.exp((-(e.x - axisLastX) / plotW * 2.5f).toDouble()).toFloat()
                    val right = candles.size - offset
                    visible = (visible * f).coerceIn(15f, max(15f, candles.size.toFloat()))
                    offset = candles.size - right
                    clampView()
                }
                axisLastY = e.y; axisLastX = e.x
                invalidate()
                return true
            }
        }
        if (axisDrag) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) axisDrag = false
            return true
        }
        // 4) normal: ein Finger = verschieben/tippen, zwei Finger = nur Zeit strecken/stauchen
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> twoFinger = false
            MotionEvent.ACTION_POINTER_DOWN -> if (!twoFinger) {
                twoFinger = true
                val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; gest.onTouchEvent(c); c.recycle()
            }
        }
        scaleDet.onTouchEvent(e)
        if (!twoFinger) gest.onTouchEvent(e)
        return true
    }

    // ---------- Zeichenwerkzeuge ----------

    private fun need(t: String) = when (t) {
        "line", "rect", "fib", "arrow", "ray", "circle", "measure" -> 2
        "ext", "channel" -> 3
        "abc" -> 4
        else -> 1
    }

    /** Preis an Position y, mit Magnet auf Open/High/Low/Close der Kerze. */
    private fun snapPrice(idx: Int, y: Float): Double {
        val p = priceOfY(y)
        if (!magnet || idx !in candles.indices) return p
        val k = candles[idx]
        var best = p; var bd = dp(26f)
        for (v in doubleArrayOf(k.h, k.l, k.o, k.c)) {
            val d = abs(yOf(v) - y)
            if (d < bd) { bd = d; best = v }
        }
        return best
    }

    private fun addPoint(x: Float, y: Float) {
        val n = candles.size
        if (n < 2 || x > plotW || y > priceH) return
        val idx = idxAtX(x)
        val t = timeOfIdx(idx)
        val p = if (tool == "alarm") priceOfY(y) else snapPrice(idx, y)
        val tl = tool ?: return
        if (tl == "long" || tl == "short") {
            val risk = p * 0.01
            val sl = if (tl == "long") p - risk else p + risk
            val tp = if (tl == "long") p + 3 * risk else p - 3 * risk
            val d = Drawing(tl, mutableListOf(t to p, t to sl, t to tp, timeOfIdx(idx + 30) to p))
            finishDrawing(d); return
        }
        pending.add(t to p)
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        onHistory?.invoke(true, redoStack.isNotEmpty())
        if (pending.size >= need(tl)) finishDrawing(Drawing(tl, pending.toMutableList(), Drawing.defColor(tl)))
        invalidate()
    }

    private fun timeOfX(x: Float): Long = candles[0].t + ((first + x / cw - 0.5f) * interval()).toLong()
    private fun timeOf(x: Float) = timeOfX(x)

    private fun finishDrawing(d: Drawing) {
        DrawTpl.def(context, d.type)?.apply(d)
        if (d.color == 0) d.color = Drawing.defColor(d.type)
        if (d.type == "text" && d.text.isEmpty()) askText(d) { if (it.isBlank()) removeDrawing(d) else { d.text = it; onDrawingsChanged?.invoke(); invalidate() } }
        if (d.type == "emoji" && d.text.isEmpty()) askEmoji { e -> if (e == null) removeDrawing(d) else { d.text = e; onDrawingsChanged?.invoke(); invalidate() } }
        pending.clear()
        snapshot()
        drawings.add(d)
        tool = null
        selected = d
        onDrawingsChanged?.invoke()
        onToolDone?.invoke()
        invalidate()
    }

    // Verlauf für ↶ Zurück / ↷ Wiederholen (jede Änderung an Zeichnungen)
    private val undoStack = ArrayList<String>()
    private val redoStack = ArrayList<String>()
    var onHistory: ((Boolean, Boolean) -> Unit)? = null

    private fun snapshot() {
        undoStack.add(Drawing.listToJson(drawings))
        if (undoStack.size > 60) undoStack.removeAt(0)
        redoStack.clear()
        onHistory?.invoke(true, false)
    }

    fun selectedDrawing(): Drawing? = selected
    /** Zeichnung auswählen (z. B. aus der Alarm-Liste). */
    fun selectDrawing(d: Drawing?) { selected = d; invalidate() }

    /** Demo-Trading: Einstieg, Stop und Ziel der offenen Demo-Positionen (Preis, Farbe, Text). */
    var demoLines: List<Triple<Double, Int, String>> = emptyList(); set(v) { if (v != field) { field = v; invalidate() } }

    /** Demo-Trade als Box: grün = Einstieg→Ziel, rot = Einstieg→Stop. live = offen (läuft bis jetzt), sonst mit Ausstieg. */
    class DemoBox(val long: Boolean, val filled: Boolean, val entry: Double, val sl: Double, val tp: Double, val t0: Long,
                  val tEnd: Long, val exit: Double, val live: Boolean, val label: String, val result: Int,
                  val id: Long = 0, val mg: List<Triple<Double, String, Boolean>> = emptyList(), val rDist: Double = 0.0)
    var demoBoxes: List<DemoBox> = emptyList(); set(v) { if (boxDrag == null) { field = v; invalidate() } }
    /** Stop/Ziel/Limit einer offenen Demo-Box gezogen: (id, 0 Einstieg / 1 Stop / 2 Ziel, neuer Preis). */
    var onDemoMove: ((Long, Int, Double) -> Unit)? = null
    private class BoxHandle(val id: Long, val which: Int, val x0: Float, val x1: Float, val price: Double)
    private val boxHandles = ArrayList<BoxHandle>()
    private var boxDrag: BoxHandle? = null
    private var boxDragPrice = 0.0
    /** Demo-Order über das „+“ am Fadenkreuz: (long, Preis). */
    var onDemoTrade: ((Boolean, Double) -> Unit)? = null

    private val boxTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private fun drawDemoBoxes(cv: Canvas) {
        val n = candles.size
        if (!inLoupe) boxHandles.clear()
        if (n < 2 || demoBoxes.isEmpty()) return
        for (b in demoBoxes) {
            if (!b.live && b.tEnd < candles[0].t) continue
            val xa = xOfIdx(idxOfTime(b.t0).coerceIn(0f, n - 1f))
            val xb = if (b.live) min(plotW, xOfIdx(n - 1 + max(6f, visible * 0.12f))) else xOfIdx(idxOfTime(b.tEnd).coerceIn(0f, n - 1f))
            if (xb < 0 || xa > plotW) continue
            val x0 = max(xa, 0f); val x1 = max(xb, x0 + dp(24f))
            val dr = boxDrag?.takeIf { it.id == b.id && b.live }
            val pe = if (dr?.which == 0) boxDragPrice else b.entry
            val ps = if (dr?.which == 1) boxDragPrice else b.sl
            val pt = if (dr?.which == 2) boxDragPrice else b.tp
            val ye = yOf(pe); val ys = yOf(ps); val yt = yOf(pt)
            if (b.live && b.id != 0L && !inLoupe) {
                if (!b.filled) boxHandles.add(BoxHandle(b.id, 0, x0, x1, b.entry))
                boxHandles.add(BoxHandle(b.id, 1, x0, x1, b.sl)); boxHandles.add(BoxHandle(b.id, 2, x0, x1, b.tp))
            }
            val a = if (b.live) 0x40 else 0x1E
            fillP.color = (a shl 24) or 0x16C784; cv.drawRect(x0, min(ye, yt), x1, max(ye, yt), fillP)
            fillP.color = (a shl 24) or 0xEA3943; cv.drawRect(x0, min(ye, ys), x1, max(ye, ys), fillP)
            // Rahmen + Einstiegslinie
            if (b.live && !b.filled) { dashP.color = Ui.ACC; path.reset(); path.moveTo(x0, ye); path.lineTo(plotW, ye); cv.drawPath(path, dashP)
                boxTxt.textSize = sp(10f); boxTxt.color = Ui.ACC; boxTxt.textAlign = Paint.Align.RIGHT; cv.drawText("LIMIT " + Ui.price(pe), plotW - dp(4f), ye - dp(4f), boxTxt) }
            else { lvlP.color = if (b.live) Ui.INK else 0x99E8EEF4.toInt(); lvlP.strokeWidth = dp(if (b.live) 1.6f else 1f); cv.drawLine(x0, ye, x1, ye, lvlP) }
            lvlP.strokeWidth = dp(if (b.live) 2.5f else 1f)
            lvlP.color = 0xCC16C784.toInt(); cv.drawLine(x0, yt, x1, yt, lvlP)
            lvlP.color = 0xCCEA3943.toInt(); cv.drawLine(x0, ys, x1, ys, lvlP)
            lvlP.strokeWidth = dp(1f)
            if (b.live) {
                // Griffe zum Ziehen (Mitte der Kante)
                val gx = (x0 + x1) / 2
                for ((y, c) in listOf(yt to 0xFF16C784.toInt(), ys to 0xFFEA3943.toInt()) + if (!b.filled) listOf(ye to Ui.ACC) else emptyList()) {
                    fillP.color = c; cv.drawRoundRect(gx - dp(16f), y - dp(4f), gx + dp(16f), y + dp(4f), dp(4f), dp(4f), fillP)
                }
                // Management-Stufen (BE / Teil-TP / Full TP)
                val rd = if (!b.filled) abs(pe - ps) else b.rDist
                for ((r, t, done) in b.mg) {
                    val y = yOf(if (b.long) pe + r * rd else pe - r * rd)
                    dashP.color = if (done) 0x667F8C9B else 0xFFFFD54F.toInt(); path.reset(); path.moveTo(x0, y); path.lineTo(x1, y); cv.drawPath(path, dashP)
                    boxTxt.textSize = sp(9.5f); boxTxt.color = if (done) Ui.MUT else 0xFFFFD54F.toInt(); boxTxt.textAlign = Paint.Align.RIGHT
                    cv.drawText((if (done) "✓ " else "") + t, x1 - dp(4f), y - dp(3f), boxTxt)
                }
                boxTxt.textAlign = Paint.Align.LEFT
            }
            // Pfeil am Einstieg
            val s = dp(7f)
            path.reset()
            if (b.long) { path.moveTo(xa, ye + dp(3f)); path.lineTo(xa - s, ye + dp(3f) + s * 1.6f); path.lineTo(xa + s, ye + dp(3f) + s * 1.6f) }
            else { path.moveTo(xa, ye - dp(3f)); path.lineTo(xa - s, ye - dp(3f) - s * 1.6f); path.lineTo(xa + s, ye - dp(3f) - s * 1.6f) }
            path.close(); fillP.color = if (b.long) Ui.UP else Ui.DN
            if (b.filled) cv.drawPath(path, fillP)
            // Verlauf Einstieg → aktueller Kurs bzw. Ausstieg
            val endX = if (b.live) xOfIdx(n - 1f) else xb
            val endP = if (b.live) candles.last().c else b.exit
            if (b.filled && endP > 0) {
                val good = if (b.long) endP >= b.entry else endP <= b.entry
                dashP.color = if (good) Ui.UP else Ui.DN
                path.reset(); path.moveTo(xa, ye); path.lineTo(endX, yOf(endP)); cv.drawPath(path, dashP)
                if (!b.live) { dotP.color = when (b.result) { 1 -> Ui.UP; -1 -> Ui.DN; else -> Ui.MUT }; cv.drawCircle(xb, yOf(b.exit), dp(4.5f), dotP) }
            }
            // Beschriftung
            boxTxt.textSize = sp(if (b.live) 11f else 9.5f); boxTxt.textAlign = Paint.Align.LEFT
            val ly = (if (b.long) min(ye, yt) else max(ye, yt) + boxTxt.textSize) - dp(4f)
            boxTxt.color = when (b.result) { 1 -> Ui.UP; -1 -> Ui.DN; else -> Ui.INK }
            cv.drawText(b.label, x0 + dp(4f), ly.coerceIn(boxTxt.textSize, priceH - dp(2f)), boxTxt)
            if (b.live) {
                boxTxt.textSize = sp(9.5f); boxTxt.color = 0xFF16C784.toInt()
                cv.drawText("Ziel " + Ui.price(pt), x0 + dp(4f), yt + (if (b.long) boxTxt.textSize + dp(2f) else -dp(3f)), boxTxt)
                boxTxt.color = 0xFFEA3943.toInt()
                cv.drawText("Stop " + Ui.price(ps), x0 + dp(4f), ys + (if (b.long) -dp(3f) else boxTxt.textSize + dp(2f)), boxTxt)
            }
        }
    }

    fun canUndo() = pending.isNotEmpty() || undoStack.isNotEmpty()

    fun undo() {
        if (pending.isNotEmpty()) { pending.removeAt(pending.size - 1); invalidate(); onHistory?.invoke(canUndo(), redoStack.isNotEmpty()); return }
        if (undoStack.isEmpty()) return
        redoStack.add(Drawing.listToJson(drawings))
        drawingsRaw(Drawing.listFromJson(undoStack.removeAt(undoStack.size - 1)))
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(Drawing.listToJson(drawings))
        drawingsRaw(Drawing.listFromJson(redoStack.removeAt(redoStack.size - 1)))
    }

    private fun drawingsRaw(l: MutableList<Drawing>) {
        val keep = undoStack.toList(); val keepR = redoStack.toList()
        drawings = l
        undoStack.clear(); undoStack.addAll(keep); redoStack.clear(); redoStack.addAll(keepR)
        onDrawingsChanged?.invoke(); invalidate()
        onHistory?.invoke(canUndo(), redoStack.isNotEmpty())
    }

    fun clearDrawings() {
        if (drawings.isEmpty()) return
        snapshot(); drawings.clear(); selected = null; onDrawingsChanged?.invoke(); invalidate()
    }

    /** Schnell-Einfügen am Fadenkreuz: Linie / Long / Short / Alarm auf dem anvisierten Preis. */
    private fun showQuickAdd() {
        val c = cross ?: return
        if (candles.size < 2) return
        val idx = idxAtX(c.x.coerceIn(0f, plotW)).coerceIn(0, candles.size - 1)
        val price = priceOfY(c.y.coerceIn(0f, priceH))
        val t = timeOfIdx(idx)
        val demo = onDemoTrade
        val items = arrayOf("Horizontale Linie", "Long ab hier", "Short ab hier", "Alarm") + (if (demo != null) arrayOf("🎮 Demo-Long hier", "🎮 Demo-Short hier") else emptyArray())
        AlertDialog.Builder(context, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(Ui.price(price))
            .setItems(items) { _, w ->
                when (w) {
                    0 -> finishDrawing(Drawing("hline", mutableListOf(t to price), Drawing.defColor("hline")))
                    1 -> { val r = price * 0.01; finishDrawing(Drawing("long", mutableListOf(t to price, t to price - r, t to price + 3 * r, timeOfIdx(idx + 30) to price))) }
                    2 -> { val r = price * 0.01; finishDrawing(Drawing("short", mutableListOf(t to price, t to price + r, t to price - 3 * r, timeOfIdx(idx + 30) to price))) }
                    3 -> finishDrawing(Drawing("alarm", mutableListOf(t to price), Drawing.defColor("alarm")))
                    4, 5 -> demo?.invoke(w == 4, price)
                }
                cross = null; plusRect = null; invalidate()
            }.show()
    }

    /** Hoch/Tief des sichtbaren Bereichs markieren + 24h-Hoch/Tief als Linien. */
    private fun drawHiLo(cv: Canvas) {
        val n = candles.size
        if (n < 2) return
        val a0 = max(0, floor(first).toInt())
        val a1 = min(n - 1, ceil(first + visible).toInt())
        if (a0 > a1) return
        var hiI = a0; var loI = a0
        for (i in a0..a1) { if (candles[i].h > candles[hiI].h) hiI = i; if (candles[i].l < candles[loI].l) loI = i }
        val tri = if (showAnker && "tri" in akOpt) dp(11f) else 0f   // Platz für die Dreiecke
        lblP.textAlign = Paint.Align.CENTER
        val xh = xOfIdx(hiI.toFloat()).coerceIn(dp(34f), plotW - dp(34f))
        lblP.color = upC; cv.drawText("▲ " + Ui.price(candles[hiI].h), xh, max(dp(44f), yOf(candles[hiI].h) - dp(6f) - tri), lblP)
        val xl = xOfIdx(loI.toFloat()).coerceIn(dp(34f), plotW - dp(34f))
        lblP.color = dnC; cv.drawText("▼ " + Ui.price(candles[loI].l), xl, yOf(candles[loI].l) + dp(14f) + tri, lblP)
        for (pr in listOf(hi24 to "24h H", lo24 to "24h T")) {
            val price = pr.first
            if (price <= 0.0) continue
            val y = yOf(price)
            if (y < 0f || y > priceH) continue
            dashP.color = 0xFF60A5FA.toInt()
            path.reset(); path.moveTo(0f, y); path.lineTo(plotW, y); cv.drawPath(path, dashP)
            lblP.textAlign = Paint.Align.LEFT; lblP.color = 0xFF60A5FA.toInt()
            freeText(cv, "${pr.second} ${Ui.price(price)}", dp(4f), y - dp(3f), lblP)
        }
    }

    /** Bildschirmpunkte der Anker einer Zeichnung. */
    private fun anchors(d: Drawing): List<PointF> = when (d.type) {
        "hline", "alarm" -> listOf(PointF(xOfT(d.pts[0].first).coerceIn(dp(20f), max(dp(20f), plotW - dp(20f))), yOf(d.pts[0].second)))
        "long", "short" -> {
            val x0 = xOfT(d.pts[0].first); val x1 = xOfT(d.pts[3].first)
            listOf(PointF(x0, yOf(d.pts[0].second)), PointF((x0 + x1) / 2, yOf(d.pts[1].second)),
                PointF((x0 + x1) / 2, yOf(d.pts[2].second)), PointF(x1, yOf(d.pts[0].second)))
        }
        "brush" -> listOf(PointF(xOfT(d.pts[0].first), yOf(d.pts[0].second)))
        "vline" -> listOf(PointF(xOfT(d.pts[0].first), mainH / 2))
        else -> d.pts.map { PointF(xOfT(it.first), yOf(it.second)) }
    }

    private fun anchorAt(d: Drawing, x: Float, y: Float): Int {
        val a = anchors(d)
        for (i in a.indices) if (hypot(a[i].x - x, a[i].y - y) < dp(22f)) return i
        return -1
    }

    private fun distSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Oberste Zeichnung unter dem Finger; fixierte (🔒) nur, wenn keine bewegliche getroffen wird. */
    private fun hitDrawing(x: Float, y: Float): Drawing? {
        val tol = dp(14f)
        var locked: Drawing? = null
        for (d in drawings.asReversed()) {
            if (d.pts.isEmpty()) continue
            val hit = when (d.type) {
                "hline", "alarm" -> abs(y - yOf(d.pts[0].second)) < tol
                "vline" -> abs(x - xOfT(d.pts[0].first)) < tol
                "text", "emoji" -> hypot(x - xOfT(d.pts[0].first), y - yOf(d.pts[0].second)) < tol * 2
                "circle", "measure" -> if (d.pts.size < 2) false else {
                    val x0 = min(xOfT(d.pts[0].first), xOfT(d.pts[1].first)); val x1 = max(xOfT(d.pts[0].first), xOfT(d.pts[1].first))
                    val y0 = min(yOf(d.pts[0].second), yOf(d.pts[1].second)); val y1 = max(yOf(d.pts[0].second), yOf(d.pts[1].second))
                    x in (x0 - tol)..(x1 + tol) && y in (y0 - tol)..(y1 + tol)
                }
                "brush" -> (0 until d.pts.size - 1).any { distSeg(x, y, xOfT(d.pts[it].first), yOf(d.pts[it].second), xOfT(d.pts[it + 1].first), yOf(d.pts[it + 1].second)) < tol }
                "rect" -> {
                    val x0 = min(xOfT(d.pts[0].first), xOfT(d.pts[1].first)); val x1 = max(xOfT(d.pts[0].first), xOfT(d.pts[1].first))
                    val y0 = min(yOf(d.pts[0].second), yOf(d.pts[1].second)); val y1 = max(yOf(d.pts[0].second), yOf(d.pts[1].second))
                    x in (x0 - tol)..(x1 + tol) && y in (y0 - tol)..(y1 + tol)
                }
                "long", "short" -> {
                    val x0 = xOfT(d.pts[0].first); val x1 = xOfT(d.pts[3].first)
                    val ys = listOf(yOf(d.pts[1].second), yOf(d.pts[2].second))
                    x in min(x0, x1)..max(x0, x1) && y in (ys.minOrNull()!! - tol)..(ys.maxOrNull()!! + tol)
                }
                "fib", "ext" -> {
                    val xs = min(xOfT(d.pts[0].first), xOfT(d.pts.last().first))
                    x >= xs - tol && levelPrices(d).any { abs(y - yOf(it.second)) < tol }
                }
                "channel" -> {
                    if (d.pts.size < 3) false else {
                        val a = anchors(d); val off = channelOffset(d)
                        distSeg(x, y, a[0].x, a[0].y, a[1].x, a[1].y) < tol ||
                            distSeg(x, y, a[0].x, a[0].y + off, a[1].x, a[1].y + off) < tol
                    }
                }
                else -> {
                    val a = anchors(d)
                    (0 until a.size - 1).any { distSeg(x, y, a[it].x, a[it].y, a[it + 1].x, a[it + 1].y) < tol }
                }
            }
            if (hit) { if (!d.lock) return d; if (locked == null) locked = d }
        }
        return locked
    }

    /** Ankerpunkt oder ganze Zeichnung beim Ziehen verändern. */
    private fun applyEdit(x: Float, y: Float) {
        val d = selected ?: return
        if (candles.size < 2) return
        val iv = interval()
        if (d.type == "brush" && editMode >= 0) editMode = -2
        if (editMode == -2) {
            val di = ((x - editStartX) / cw).roundToInt()
            val dpz = priceOfY(y) - priceOfY(editStartY)
            for (i in d.pts.indices) d.pts[i] = (editOrig[i].first + di * iv) to (editOrig[i].second + dpz)
            return
        }
        val idx = idxAtX(x)
        val t = timeOfIdx(idx)
        val p = if (d.type == "alarm") priceOfY(y) else snapPrice(idx, y)
        when (d.type) {
            "long", "short" -> when (editMode) {
                0 -> d.pts[0] = t to p
                1 -> d.pts[1] = d.pts[1].first to p
                2 -> d.pts[2] = d.pts[2].first to p
                3 -> d.pts[3] = t to d.pts[3].second
            }
            "hline", "alarm" -> d.pts[0] = t to p
            else -> if (editMode in d.pts.indices) d.pts[editMode] = t to p
        }
    }

    private fun toolbarAction(a: String) {
        val d = selected ?: return
        when (a) {
            "del" -> if (d.lock) android.widget.Toast.makeText(context, "🔒 Fixiert – zuerst lösen", android.widget.Toast.LENGTH_SHORT).show()
                else { snapshot(); drawings.remove(d); selected = null; onDrawingsChanged?.invoke() }
            "lock" -> toggleLock(d)
            "x" -> selected = null
            "color" -> {
                val names = arrayOf("Blau", "Grün", "Rot", "Orange", "Gelb", "Lila", "Türkis", "Weiß")
                AlertDialog.Builder(context, R.style.DayDialog).setTitle("Farbe")
                    .setItems(names) { _, i -> snapshot(); d.color = Drawing.COLORS[i]; onDrawingsChanged?.invoke(); invalidate() }.show()
            }
            "set" -> settingsDialog(d)
            "copy" -> {
                val iv = interval()
                val c = Drawing(d.type, d.pts.map { (it.first + 5 * iv) to it.second }.toMutableList(), d.color, d.levels)
                snapshot(); drawings.add(c); selected = c; onDrawingsChanged?.invoke()
            }
        }
        invalidate()
    }

    /** Fixieren / Lösen (🔒). */
    fun toggleLock(d: Drawing) {
        snapshot(); d.lock = !d.lock; onDrawingsChanged?.invoke(); invalidate()
        android.widget.Toast.makeText(context, if (d.lock) "🔒 Fixiert – nicht mehr verschiebbar" else "🔓 Gelöst", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun settingsDialog(d: Drawing) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts.add((if (d.lock) "🔓 Lösen (wieder verschiebbar)" else "🔒 Fixieren (nicht verschiebbar)") to { toggleLock(d) })
        when (d.type) {
            "fib", "ext" -> opts.add((if (d.type == "fib") "Fibonacci-Stufen …" else "Extension-Stufen …") to { specialSettings(d) })
            "long", "short" -> opts.add("CRV …" to { specialSettings(d) })
            "text" -> opts.add("Text ändern …" to { askText(d) { snapshot(); d.text = it; onDrawingsChanged?.invoke(); invalidate() } })
            "emoji" -> opts.add("Emoji ändern …" to { askEmoji { e -> if (e != null) { snapshot(); d.text = e; onDrawingsChanged?.invoke(); invalidate() } } })
        }
        if (d.type != "text" && d.type != "emoji") opts.add((if (d.text.isEmpty()) "Beschriftung hinzufügen …" else "Beschriftung ändern …") to {
            askText(d) { snapshot(); d.text = it.trim(); onDrawingsChanged?.invoke(); invalidate() }
        })
        if (d.type == "text" || d.type == "emoji") opts.add("Größe …" to {
            val sz = floatArrayOf(0.7f, 1f, 1.4f, 2f)
            AlertDialog.Builder(context, R.style.DayDialog).setTitle("Größe").setItems(arrayOf("Klein", "Normal", "Groß", "Sehr groß")) { _, i ->
                snapshot(); d.width = sz[i]; onDrawingsChanged?.invoke(); invalidate() }.show(); Unit
        }) else {
            opts.add("Linienstärke …" to {
                val ws = floatArrayOf(1f, 1.6f, 2.5f, 4f)
                AlertDialog.Builder(context, R.style.DayDialog).setTitle("Linienstärke").setItems(arrayOf("Dünn", "Normal", "Mittel", "Dick")) { _, i ->
                    snapshot(); d.width = ws[i]; onDrawingsChanged?.invoke(); invalidate() }.show(); Unit
            })
            opts.add((if (d.dash) "Durchgezogen" else "Gestrichelt") to { snapshot(); d.dash = !d.dash; onDrawingsChanged?.invoke(); invalidate() })
        }
        val act = context as? android.app.Activity
        if (act != null && DrawTpl.can(d.type)) opts.add(0, "🧩 Vorlage …" to { DrawTpl.sheet(act, d) { snapshot(); onDrawingsChanged?.invoke(); invalidate() } })
        if (act == null) { AlertDialog.Builder(context, R.style.DayDialog).setTitle("Einstellungen").setItems(opts.map { it.first }.toTypedArray()) { _, i -> opts[i].second() }.show(); return }
        // als verschiebbares Fenster (Kopf ziehen = verschieben, ◢ = Größe)
        Sheet.open(act, "Einstellungen", side = false, widthDp = 340) { pnl, dlg ->
            for ((t, f) in opts) pnl.addView(android.widget.TextView(act).apply {
                text = t; textSize = 15f; setTextColor(Ui.INK); setPadding(act.dp(12), act.dp(11), act.dp(12), act.dp(11))
                background = Ui.bg(0x22000000, act.dpf(10f)); setOnClickListener { dlg.dismiss(); f() }
            }, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = act.dp(5) })
        }
    }

    private fun specialSettings(d: Drawing) {
        when (d.type) {
            "fib", "ext" -> {
                val cur = d.levelList(if (d.type == "fib") Drawing.FIB_DEF else Drawing.EXT_DEF)
                val all = ((if (d.type == "fib") Drawing.FIB_ALL else Drawing.EXT_ALL) + cur).distinct().sorted()
                val checked = BooleanArray(all.size) { i -> cur.any { abs(it - all[i]) < 1e-6 } }
                AlertDialog.Builder(context, R.style.DayDialog)
                    .setTitle(if (d.type == "fib") "Fibonacci-Stufen" else "Extension-Stufen")
                    .setMultiChoiceItems(all.map { fmtLvl(it) }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                    .setPositiveButton("OK") { _, _ ->
                        snapshot()
                        d.levels = all.filterIndexed { i, _ -> checked[i] }.joinToString(",")
                        onDrawingsChanged?.invoke(); invalidate()
                    }
                    .setNegativeButton("Abbrechen", null).show()
            }
            "long", "short" -> {
                val e = d.pts[0].second
                val inp = android.widget.EditText(context).apply {
                    setText(String.format(Locale.GERMANY, "%.1f", abs(d.pts[2].second - e) / max(1e-12, abs(e - d.pts[1].second))))
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setTextColor(Ui.INK)
                }
                AlertDialog.Builder(context, R.style.DayDialog)
                    .setTitle("CRV (Ziel = Risiko × CRV)").setView(inp)
                    .setPositiveButton("OK") { _, _ ->
                        val crv = inp.text.toString().replace(',', '.').toDoubleOrNull() ?: return@setPositiveButton
                        snapshot()
                        val risk = e - d.pts[1].second   // Long: positiv, Short: negativ
                        d.pts[2] = d.pts[2].first to (e + risk * crv)
                        onDrawingsChanged?.invoke(); invalidate()
                    }
                    .setNegativeButton("Abbrechen", null).show()
            }
            else -> {}
        }
    }

    private fun fmtLvl(r: Double) = String.format(Locale.GERMANY, "%.3f", r).trimEnd('0').trimEnd(',')

    /** Preis-Stufen einer Fib/Extension: (Bezeichnung, Preis). */
    private fun levelPrices(d: Drawing): List<Pair<Double, Double>> = when (d.type) {
        "fib" -> if (d.pts.size < 2) emptyList() else {
            val p1 = d.pts[0].second; val p2 = d.pts[1].second
            d.levelList(Drawing.FIB_DEF).map { it to (p2 + (p1 - p2) * it) }
        }
        "ext" -> if (d.pts.size < 3) emptyList() else {
            val pa = d.pts[0].second; val pb = d.pts[1].second; val pc = d.pts[2].second
            d.levelList(Drawing.EXT_DEF).map { it to (pc + (pb - pa) * it) }
        }
        else -> emptyList()
    }

    /** Senkrechter Abstand (px) der Parallelen beim Kanal. */
    private fun channelOffset(d: Drawing): Float {
        val a = anchors(d)
        if (a.size < 3) return 0f
        val dx = a[1].x - a[0].x
        val yOnLine = if (abs(dx) < 1f) a[0].y else a[0].y + (a[2].x - a[0].x) / dx * (a[1].y - a[0].y)
        return a[2].y - yOnLine
    }

    // ---------- Zeichnen ----------

    private val dfShort = SimpleDateFormat("HH:mm", Locale.GERMANY)
    private val dfDay = SimpleDateFormat("dd.MM", Locale.GERMANY)
    private val dfFull = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)

    // Lupe beim Zeichnen: zeigt die Stelle unter dem Finger vergrößert in der gegenüberliegenden Ecke
    private var loupe: PointF? = null
    private var inLoupe = false
    private var toolTouch = false
    var loupeOn = true
    var loupeZoom = 2.4f
    private val loupeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val loupePath = Path()

    private val editP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Ui.ACC; pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f) }
    override fun onDraw(cv: Canvas) {
        drawAll(cv)
        if (editLayout) { editP.color = Ui.ACC; editP.strokeWidth = dp(2f); cv.drawRect(dp(1f), dp(1f), width - dp(1f), height - dp(1f), editP) }
        val lp = loupe ?: return
        if (!loupeOn || candles.size < 2) return
        val r = dp(64f); val z = loupeZoom
        val cx = if (lp.x < plotW / 2f) plotW - r - dp(12f) else r + dp(12f)
        val cy = r + dp(40f)
        loupePath.reset(); loupePath.addCircle(cx, cy, r, Path.Direction.CW)
        cv.save(); cv.clipPath(loupePath)
        cv.drawColor(Ui.BG)
        cv.translate(cx, cy); cv.scale(z, z); cv.translate(-lp.x, -lp.y)
        inLoupe = true
        try { drawAll(cv) } finally { inLoupe = false }
        cv.restore()
        // Fadenkreuz + eingerasteter Punkt (Magnet)
        val idx = idxAtX(lp.x)
        val editing = selected?.type
        val price = if (tool == "alarm" || editing == "alarm") priceOfY(lp.y) else snapPrice(idx, lp.y)
        val sx = if (magnet) cx + (xOfIdx(idx.toFloat()) - lp.x) * z else cx
        val sy = cy + (yOf(price) - lp.y) * z
        loupeRing.color = 0x88FFFFFF.toInt(); loupeRing.strokeWidth = dp(1f)
        cv.drawLine(cx - r, cy, cx + r, cy, loupeRing); cv.drawLine(cx, cy - r, cx, cy + r, loupeRing)
        fillP.color = Ui.ACC; cv.drawCircle(sx.coerceIn(cx - r, cx + r), sy.coerceIn(cy - r, cy + r), dp(4f), fillP)
        loupeRing.color = Ui.ACC; loupeRing.strokeWidth = dp(2.5f)
        cv.drawCircle(cx, cy, r, loupeRing)
        val t = Ui.price(price) + if (magnet) "  🧲" else ""
        lblP.textAlign = Paint.Align.CENTER
        val tw = lblP.measureText(t)
        fillP.color = 0xE60B0F17.toInt()
        cv.drawRoundRect(cx - tw / 2 - dp(6f), cy + r + dp(4f), cx + tw / 2 + dp(6f), cy + r + dp(20f), dp(5f), dp(5f), fillP)
        lblP.color = Ui.INK; cv.drawText(t, cx, cy + r + dp(16f), lblP)
        lblP.textAlign = Paint.Align.LEFT
    }

    private fun drawAll(cv: Canvas) {
        lblBoxes.clear()
        val W = width.toFloat()
        val H = height.toFloat()
        val n = candles.size
        if (!inLoupe) tbRects.clear()
        plusRect = null
        if (n < 2) {
            cv.drawText("Lade Chart …", dp(10f), dp(24f), txtP)
            return
        }
        val rW = if (!elOn("axis") && !elOn("tag")) dp(4f) else dp(if (compact) 58f else if (resources.configuration.smallestScreenWidthDp < 600) 64f else 80f)
        val bH = dp(18f)
        plotW = W - rW
        plotH = H - bH
        val aioOk = showAio && aio != null && aio!!.wave.size == n
        val oscOn = showRsi || showMacd || showStoch || aioOk; val wvOk = wave != null && !compact; val cvdOk = ak?.cvd != null && !compact
        val osc = (oscOn || wvOk || cvdOk) && elOn("osc"); val part = oscParts(aioOk, wvOk, cvdOk)
        oscH = if (osc) min(plotH * 0.7f, plotH * part.sum() * elS("osc")) else 0f
        mainH = plotH - oscH
        oscTop = mainH + if (osc) dp(4f) else 0f
        priceH = mainH * (if (showVol) 0.84f else 0.97f)
        val volTop = mainH * 0.87f
        clampView()
        cw = plotW / visible
        first = n - offset - visible
        val i0 = max(0, floor(first).toInt())
        val i1 = min(n - 1, ceil(first + visible).toInt())
        if (i0 > i1) return

        mn = Double.MAX_VALUE; mx = -Double.MAX_VALUE
        var maxV = 0.0
        for (i in i0..i1) {
            val k = candles[i]
            if (k.l < mn) mn = k.l
            if (k.h > mx) mx = k.h
            if (k.v > maxV) maxV = k.v
        }
        val pad = if (mx > mn) (mx - mn) * 0.07 else 1.0
        mn -= pad; mx += pad
        if (!yAuto) { mn = yCenter - yRange / 2; mx = yCenter + yRange / 2 }

        // Hintergrund (Verlauf je nach Design) + Wasserzeichen
        if (bgShaderH != H) { bgP.shader = LinearGradient(0f, 0f, 0f, H, bgTop, bgBot, Shader.TileMode.CLAMP); bgShaderH = H }
        cv.drawRect(0f, 0f, W, H, bgP)
        run {
            val el = layout.optJSONObject("wm")
            val on = el?.optBoolean("on", true) ?: showWatermark
            if (on && watermark.isNotEmpty() && !compact) {
                val lsz = el?.optDouble("s", 0.0)?.toFloat() ?: wmSize.toFloat()
                wmP.textSize = if (lsz > 0) sp(lsz) else min(plotW / max(4, watermark.length) * 1.5f, sp(64f))
                wmP.color = (wmAlpha.coerceIn(0, 255) shl 24) or 0xFFFFFF
                val pad = dp(8f)
                if (el != null && el.has("x")) {   // frei positioniert (Drag-Engine)
                    wmP.textAlign = Paint.Align.LEFT
                    cv.drawText(watermark, (el.optDouble("x", 0.5) * plotW).toFloat(), (el.optDouble("y", 0.5) * mainH).toFloat() + wmP.textSize, wmP)
                } else when (wmPos) {
                    1 -> { wmP.textAlign = Paint.Align.LEFT; cv.drawText(watermark, pad, wmP.textSize, wmP) }
                    2 -> { wmP.textAlign = Paint.Align.RIGHT; cv.drawText(watermark, plotW - pad, wmP.textSize, wmP) }
                    3 -> { wmP.textAlign = Paint.Align.LEFT; cv.drawText(watermark, pad, priceH - pad, wmP) }
                    4 -> { wmP.textAlign = Paint.Align.RIGHT; cv.drawText(watermark, plotW - pad, priceH - pad, wmP) }
                    else -> { wmP.textAlign = Paint.Align.CENTER; cv.drawText(watermark, plotW / 2, priceH / 2 + wmP.textSize / 3, wmP) }
                }
            }
        }
        // Sitzungen als zarte Farbfelder (Asien blau, London grün, New York orange, Überschneidung lila)
        if (sessionBg && !compact && interval() <= 3_600_000L) {
            var prevC = -1; var lblEnd = -1e9f
            for (i in i0..i1) {
                val sc = Sessions.color(candles[i].t)
                if (sessionLbl && elOn("sess") && sc != prevC && sc != 0) {
                    val nm = Sessions.short(candles[i].t)
                    lblP.textSize = sp(9f) * elS("sess"); lblP.textAlign = Paint.Align.LEFT; lblP.color = (0xCC shl 24) or (sc and 0xFFFFFF)
                    val lx = xOfIdx(i.toFloat()) - cw / 2 + dp(2f)
                    // nur zeichnen, wenn Platz bis zur vorigen Beschriftung (sonst überlappen die Namen)
                    if (lx > lblEnd + dp(4f)) { cv.drawText(nm, lx, elY("sess", mainH, mainH - dp(6f) - lblP.textSize) + lblP.textSize, lblP); lblEnd = lx + lblP.measureText(nm) }
                    lblP.textSize = sp(10f)
                }
                prevC = sc
                if (sc == 0) continue
                val xx = xOfIdx(i.toFloat())
                fillP.color = (0x10 shl 24) or (sc and 0xFFFFFF)
                cv.drawRect(xx - cw / 2, 0f, xx + cw / 2, mainH, fillP)
                fillP.color = (0x99 shl 24) or (sc and 0xFFFFFF)
                cv.drawRect(xx - cw / 2, mainH - dp(3f), xx + cw / 2, mainH, fillP)
            }
        }
        // Raster + Preisachse
        txtP.textAlign = Paint.Align.LEFT
        val axOn = elOn("axis"); val axX = elX("axis", W, plotW) + 6f
        txtP.textSize = sp(11f) * elS("axis")
        // runde Preise in dichtem Abstand (ca. alle 30 dp) statt nur 6 Stufen
        val step = niceStep((mx - mn) / max(4f, priceH / dp(30f) * elS("axis").coerceAtLeast(0.6f)))
        if (step > 0 && step.isFinite()) {
            var v = ceil(mn / step) * step; var guard = 0
            while (v <= mx && guard++ < 200) {
                val yy = yOf(v)
                if (yy in 0f..priceH) {
                    if (showGrid) cv.drawLine(0f, yy, plotW, yy, gridP)
                    if (axOn && yy > txtP.textSize * 0.6f) cv.drawText(Ui.price(v), axX, yy + txtP.textSize / 3, txtP)
                }
                v += step
            }
        }
        txtP.textSize = sp(11f)
        // Zeitachse
        txtP.textAlign = Paint.Align.CENTER
        for (j in 0..4) {
            val idx = (i0 + (i1 - i0) * j / 4f).roundToInt().coerceIn(0, n - 1)
            val xx = xOfIdx(idx.toFloat()).coerceIn(24f, plotW - 24f)
            if (showGrid && j in 1..3) cv.drawLine(xx, 0f, xx, mainH, gridP)
            cv.drawText((if (daily) dfDay else dfShort).format(Date(candles[idx].t)), xx, H - 4f, txtP)
        }

        cv.save()
        cv.clipRect(0f, 0f, plotW, mainH)

        // Liq-Heatmap wie bei CoinGlass: dunkler Grund, leuchtende Bänder, nach rechts bis zum Rand verlängert
        val hb = heatBmp
        if (liqOn && hb != null) {
            if (heatBg) { fillP.color = (0xA0 shl 24) or heatStops(heatPal)[0]; cv.drawRect(0f, 0f, plotW, priceH, fillP) }
            // klare waagerechte Striche: je stärker, desto heller und etwas dicker; offene laufen bis zum rechten Rand
            for (sg in heatSegs) {
                if (sg.end in 0 until i0) continue
                if (sg.start > i1 + 1) continue
                val y = yOf(sg.price)
                if (y < -4 || y > priceH + 4) continue
                val x0 = max(0f, xOfIdx(sg.start.toFloat()) - cw / 2)
                val x1 = if (sg.end < 0) plotW else min(plotW, xOfIdx(sg.end.toFloat()))
                if (x1 <= x0) continue
                segP.strokeWidth = dp(1.2f) + sg.v * dp(2.3f)
                segP.color = heat(sg.v.toDouble()) and 0xD8FFFFFF.toInt()
                cv.drawLine(x0, y, x1, y, segP)
            }
        }

        // Volumen
        val bw = max(1f, cw * 0.65f)
        if (showVol && maxV > 0) for (i in i0..i1) {
            val k = candles[i]
            volP.color = (0x40 shl 24) or ((if (k.c >= k.o) upC else dnC) and 0xFFFFFF)
            val xx = xOfIdx(i.toFloat())
            val vh = (k.v / maxV * (mainH - volTop)).toFloat()
            cv.drawRect(xx - bw / 2, mainH - vh, xx + bw / 2, mainH, volP)
        }

        if (showAnker) drawAnker(cv, i0, i1)
        if (zones) drawZones(cv, i0, i1, mainH)
        lux?.let { drawLux(cv, it, n) }

        // VWAP-Abweichungsbänder (Hoss-Prinzip)
        vw?.let { v ->
            if (v.mid.size == n) for ((mul, col) in listOf(0.0 to 0xFFFFFFFF.toInt(), 1.0 to 0x99FFFFFF.toInt(), -1.0 to 0x99FFFFFF.toInt(),
                    2.0 to 0x66FFD54F, -2.0 to 0x66FFD54F, 3.0 to 0x55EA3943, -3.0 to 0x5516C784)) {
                path.reset()
                for (i in i0..i1) {
                    val xx = xOfIdx(i.toFloat()); val yy = yOf(v.mid[i] + mul * v.dev[i])
                    if (i == i0 || v.start[i]) path.moveTo(xx, yy) else path.lineTo(xx, yy)
                }
                emaP.color = col; cv.drawPath(path, emaP)
            }
        }

        // Kerzen (normal, hohl, Heikin-Ashi) oder Fläche
        val ha = if (candleStyle == 2) heikin() else null
        if (cw >= 3f && candleStyle != 3) {
            for (i in i0..i1) {
                val k = ha?.get(i) ?: candles[i]
                val g = k.c >= k.o
                val v = if (i < vec.size) vec[i] else 0; val a = volOp?.let { o -> if (i < o.size) o[i] else 1f } ?: 1f
                val c = when (v) {
                    2 -> if (g) 0xFF00FF66.toInt() else 0xFFFF2BD6.toInt()
                    1 -> if (g) 0xFF2E9BFF.toInt() else 0xFFB04CFF.toInt()
                    else -> if (g) upC else dnC
                }
                wickP.color = al(c, max(.45f, a)); bodyP.color = al(c, a)
                val xx = xOfIdx(i.toFloat())
                val y1 = yOf(max(k.o, k.c)); val y2 = yOf(min(k.o, k.c))
                if (candleStyle == 1 && g && bw >= 4f) {
                    cv.drawLine(xx, yOf(k.h), xx, y1, wickP); cv.drawLine(xx, max(y2, y1 + 1f), xx, yOf(k.l), wickP)
                    hollowP.color = al(c, max(.45f, a)); cv.drawRect(xx - bw / 2, y1, xx + bw / 2, max(y2, y1 + 1f), hollowP)
                } else {
                    // Docht nur außerhalb des Körpers, sonst scheint er bei blassen Kerzen durch
                    cv.drawLine(xx, yOf(k.h), xx, y1, wickP); cv.drawLine(xx, max(y2, y1 + 1f), xx, yOf(k.l), wickP)
                    cv.drawRect(xx - bw / 2, y1, xx + bw / 2, max(y2, y1 + 1f), bodyP)
                }
            }
        } else {
            path.reset()
            for (i in i0..i1) {
                val xx = xOfIdx(i.toFloat()); val yy = yOf(candles[i].c)
                if (i == i0) path.moveTo(xx, yy) else path.lineTo(xx, yy)
            }
            val up = candles[i1].c >= candles[i0].c
            val lc = if (candleStyle == 3) (if (up) upC else dnC) else Ui.ACC
            if (candleStyle == 3) {
                val fp = Path(path); fp.lineTo(xOfIdx(i1.toFloat()), priceH); fp.lineTo(xOfIdx(i0.toFloat()), priceH); fp.close()
                fillP.shader = LinearGradient(0f, 0f, 0f, priceH, (0x55 shl 24) or (lc and 0xFFFFFF), 0, Shader.TileMode.CLAMP)
                cv.drawPath(fp, fillP); fillP.shader = null
            }
            lineP.color = lc; cv.drawPath(path, lineP)
        }

        if (showEma) {
            drawSeries(cv, ema20, i0, i1, 0xFFFFD54F.toInt())
            drawSeries(cv, ema50, i0, i1, 0xFFB388FF.toInt())
        }
        if (showSma) { drawSeries(cv, sma50, i0, i1, 0xFF4FC3F7.toInt()); drawSeries(cv, sma200, i0, i1, 0xFFFF8A65.toInt()) }
        bbA?.let { b -> drawSeries(cv, b[1], i0, i1, 0x9990CAF9.toInt()); drawSeries(cv, b[0], i0, i1, 0x6690CAF9); drawSeries(cv, b[2], i0, i1, 0x9990CAF9.toInt()) }

        // Lorentzian: Kernel-Linie + Signale
        lor?.let { L ->
            if (L.kernel.size == n) {
                for (i in max(i0, 1)..i1) {
                    emaP.color = if (L.kernelUp[i]) 0xFF00E5A0.toInt() else 0xFFFF4D8D.toInt()
                    cv.drawLine(xOfIdx((i - 1).toFloat()), yOf(L.kernel[i - 1]), xOfIdx(i.toFloat()), yOf(L.kernel[i]), emaP)
                }
                for (i in i0..i1) if (L.signal[i] != 0) drawSignal(cv, i, L.signal[i] > 0, "ML", if (L.signal[i] > 0) 0xFF00E5A0.toInt() else 0xFFFF4D8D.toInt(), dp(16f))
            }
        }

        if (showLiqLv && !compact) drawLl(cv, i0, i1)
        if (showAnker) drawAnkerTop(cv, i0, i1)
        if (showLiqLive) drawLiqEvents(cv)
        if (showSf && !compact) drawSf(cv, i0, i1)
        if (showSk && (!compact || skCompact)) drawSk(cv, i0, i1)
        if (!compact) for (d in sigs) drawBrk(cv, i0, i1, d)
        if (liqOn && heatBmp != null && !compact) { drawHeatSide(cv); if (!small) drawHeatScale(cv) }

        // AIO Top/Bottom-Signale
        if (aioOk) aio?.let { a ->
            for (sg in a.signals) {
                if (sg.idx < i0 || sg.idx > i1) continue
                val stars = if (sg.score >= 5) "★★★" else if (sg.score >= 4) "★★☆" else "★☆☆"
                val t = (if (sg.top) "▼ TOP " else "▲ BOTTOM ") + stars
                val x = xOfIdx(sg.idx.toFloat())
                lblP.textAlign = Paint.Align.CENTER
                val tw = lblP.measureText(t) + dp(8f)
                val y = if (sg.top) yOf(sg.price) - dp(10f) else yOf(sg.price) + dp(20f)
                fillP.color = if (sg.top) 0xCCEF4444.toInt() else 0xCC22C55E.toInt()
                cv.drawRoundRect(RectF(x - tw / 2, y - lblP.textSize - dp(2f), x + tw / 2, y + dp(4f)), dp(4f), dp(4f), fillP)
                lblP.color = Ui.INK
                cv.drawText(t, x, y, lblP)
            }
        }

        // Zeichnungen
        for (d in drawings) drawDrawing(cv, d)
        for (p in pending) { dotP.color = Ui.ACC; cv.drawCircle(xOfT(p.first), yOf(p.second), dp(5f), dotP) }
        selected?.let { s ->
            if (s.lock) anchors(s).firstOrNull()?.let { a -> infoP.color = 0xFFFFD54F.toInt(); cv.drawText("🔒 fixiert", a.x + dp(8f), a.y - dp(8f), infoP); infoP.color = Ui.INK }
            else for (a in anchors(s)) {
                dotP.color = Ui.BG; cv.drawCircle(a.x, a.y, dp(7f), dotP)
                dotP.color = if (s.color != 0) s.color else Ui.ACC; cv.drawCircle(a.x, a.y, dp(4.5f), dotP)
            }
        }

        if (!compact) drawTags(cv)
        // Letzter Preis
        val last = candles[n - 1]
        val col = if (last.c >= last.o) upC else dnC
        val ly = yOf(last.c)
        dashP.color = col
        path.reset(); path.moveTo(0f, ly); path.lineTo(plotW, ly)
        cv.drawPath(path, dashP)
        val lx = xOfIdx((n - 1).toFloat())
        if (lx in 0f..plotW) {
            dotP.color = (0x33 shl 24) or (col and 0xFFFFFF); cv.drawCircle(lx, ly, dp(9f), dotP)
            dotP.color = (0x66 shl 24) or (col and 0xFFFFFF); cv.drawCircle(lx, ly, dp(5.5f), dotP)
            dotP.color = col; cv.drawCircle(lx, ly, dp(3f), dotP)
        }
        // „Jetzt“-Knopf, wenn in die Vergangenheit gescrollt
        nowRect = null
        if (offset > 3f && !compact && !inLoupe) {
            val bx = plotW - dp(28f); val by = priceH - dp(26f)
            fillP.color = 0xCC1A2230.toInt(); cv.drawCircle(bx, by, dp(18f), fillP)
            lblP.textAlign = Paint.Align.CENTER; lblP.color = Ui.INK
            cv.drawText("⇥", bx, by + dp(5f), lblP); lblP.textAlign = Paint.Align.LEFT
            nowRect = RectF(bx - dp(22f), by - dp(22f), bx + dp(22f), by + dp(22f))
        }
        drawDemoBoxes(cv)
        for ((p, c, t) in demoLines) level(cv, 0f, p, c, t)
        drawHiLo(cv)
        cv.restore()

        val tgOn = elOn("tag"); val tgX = elX("tag", W, plotW); val tgS = elS("tag")
        if (tgOn) drawTag(cv, ly, last.c, col, W, tgX, tgS)
        if (tgOn) for (b in demoBoxes) if (b.live) { drawTag(cv, yOf(b.tp), b.tp, 0xFF16C784.toInt(), W, tgX, tgS * 0.85f); drawTag(cv, yOf(b.sl), b.sl, 0xFFEA3943.toInt(), W, tgX, tgS * 0.85f) }
        if (tgOn && showCountdown) countdown()?.let { cd ->
            val th = dp(16f) * tgS
            val y0 = if (ly + dp(9f) * tgS + th < priceH) ly + dp(9f) * tgS else ly - dp(9f) * tgS - th
            if (y0 >= 0) {
                tagP.color = (0xCC shl 24) or (col and 0xFFFFFF)
                cv.drawRect(tgX + 2f, y0, tgX + (W - plotW), y0 + th, tagP)
                tagTxtP.textAlign = Paint.Align.LEFT; tagTxtP.textSize = sp(11f) * tgS
                cv.drawText(cd, tgX + 6f, y0 + th / 2 + tagTxtP.textSize / 3, tagTxtP)
                tagTxtP.textSize = sp(11f)
            }
            if (!inLoupe) postInvalidateDelayed(1000)
        }
        // aktuelle Sitzung oben rechts im Chart
        if (showSession && !compact && !inLoupe) {
            val (st, sc) = Sessions.badge()
            lblP.textAlign = Paint.Align.RIGHT
            val tw = lblP.measureText(st)
            fillP.color = 0xCC0B0F17.toInt()
            cv.drawRoundRect(plotW - tw - dp(14f), dp(3f), plotW - dp(4f), dp(19f), dp(6f), dp(6f), fillP)
            fillP.color = sc; cv.drawRoundRect(plotW - tw - dp(14f), dp(3f), plotW - tw - dp(11f), dp(19f), dp(2f), dp(2f), fillP)
            lblP.color = Ui.INK; cv.drawText(st, plotW - dp(8f), dp(15f), lblP)
            lblP.textAlign = Paint.Align.LEFT
        }
        // OHLC-Zeile der aktuellen Kerze (wie TradingView)
        if (showOhlc && elOn("ohlc") && !compact && cross == null && tool == null) placed(cv, "ohlc", dp(6f), dp(20f), plotW, mainH) {
            val ch = (last.c - last.o) / last.o * 100
            lblP.textAlign = Paint.Align.LEFT; lblP.color = Ui.MUT
            val t = "O ${Ui.price(last.o)}  H ${Ui.price(last.h)}  L ${Ui.price(last.l)}  C ${Ui.price(last.c)}  "
            cv.drawText(t, dp(6f), dp(30f), lblP)
            lblP.color = col; cv.drawText(Ui.pct(ch), dp(6f) + lblP.measureText(t), dp(30f), lblP)
        }
        if (!yAuto && !compact) {
            infoP.color = Ui.ACC; infoP.textAlign = Paint.Align.CENTER
            val aw = infoP.measureText("⟲ Auto"); val ax = plotW + (W - plotW) / 2
            fillP.color = Ui.BG; cv.drawRoundRect(RectF(ax - aw / 2 - dp(3f), priceH - dp(4f) - infoP.textSize - dp(2f), ax + aw / 2 + dp(3f), priceH), dp(4f), dp(4f), fillP)
            cv.drawText("⟲ Auto", ax, priceH - dp(4f), infoP)
            infoP.color = Ui.INK; infoP.textAlign = Paint.Align.LEFT
        }

        // Oszillator-Bereich unten (RSI / MACD / Stoch)
        if (osc) {
            var y = oscTop; val u = (plotH - oscTop) / part.sum()
            for ((i, f) in part.withIndex()) { if (f == 0f) continue; val b = y + f * u; when (i) { 0 -> drawOsc(cv, i0, i1, W, y, b - dp(2f)); 1 -> drawWave(cv, i0, i1, W, y, b - dp(2f)); else -> drawCvd(cv, i0, i1, W, y, b) }; y = b }
            // Griff: Trennlinie ziehen = Höhe ändern
            fillP.color = if (sepDrag) Ui.ACC else 0x667F8C9B; cv.drawRoundRect(plotW / 2 - dp(18f), oscTop - dp(4f), plotW / 2 + dp(18f), oscTop, dp(2f), dp(2f), fillP)
        }

        // Legende / Hinweise
        if (!compact && elOn("legend")) placed(cv, "legend", dp(6f), dp(4f), plotW, mainH) {
            lblP.textAlign = Paint.Align.LEFT
            var lx = dp(6f)
            fun leg(t: String, c: Int) { lblP.color = c; cv.drawText(t, lx, dp(14f), lblP); lx += lblP.measureText(t) + dp(10f) }
            if (showEma) { leg("EMA 20", 0xFFFFD54F.toInt()); leg("EMA 50", 0xFFB388FF.toInt()) }
            if (showSma) { leg("SMA 50", 0xFF4FC3F7.toInt()); leg("SMA 200", 0xFFFF8A65.toInt()) }
            if (showBb) leg("BB 20/2", 0xFF90CAF9.toInt())
            if (showVwap) leg("VWAP ±1/2/3", Ui.INK)
            if (showLor) leg("Lorentzian ML", 0xFF00E5A0.toInt())
            if (magnet) leg("🧲", Ui.MUT)
            if (liqOn) {
                leg("Liq-Heatmap  wenig", Ui.MUT); lx -= dp(6f)
                val gx = lx; val gy = dp(6f)
                val sh = LinearGradient(gx, 0f, gx + dp(70f), 0f, intArrayOf(heat(0.15), heat(0.55), heat(1.0)), null, Shader.TileMode.CLAMP)
                fillP.shader = sh; cv.drawRoundRect(gx, gy, gx + dp(70f), gy + dp(9f), dp(4f), dp(4f), fillP); fillP.shader = null
                lx += dp(76f); leg(if (small && heatMax > 0) "viel ~" + Ui.vol(heatMax) + " $" else "viel", Ui.MUT)
                if (heatBmp == null) leg(if (oiPts.size < 2) "(lädt Daten …)" else "(rechnet …)", Ui.ACC)
            }
            if (showLiqLv) leg("● Liq-Level " + (llRes?.let { l -> Levels.LEV.filter { it.id in llOn }.joinToString("/") { "${it.x}x" } + if (l.est) " geschätzt nach Volumen" else "" } ?: "lädt …"), 0xFFFF8AB5.toInt())
            if (showAnker && ak == null) leg("⚓ Anker lädt …", 0xFFFFD54F.toInt())
            for (d in sigs) sigRes[d.id]?.let { val s = BotEngine.stats(it.trades); val w = it.trades.count { t -> t.r > .05 }
                leg("${d.name} $w✓ ${s.n - w}✗" + (if (s.n > 0) String.format(java.util.Locale.GERMANY, " (%.0f %%) ", s.wr) + rTxt(it.trades.sumOf { t -> t.r }) else "") + (if (d.coin.isNotEmpty()) " · ${it.days} Tage" else if (interval() == 14_400_000L) "" else " · geprüft nur auf 4h"), 0xFFF7931A.toInt()) }
            if (sigNote.isNotEmpty()) leg(sigNote, Ui.MUT)
            sk?.let { if (showSk) leg("SK ${it.wins}✓ ${it.losses}✗" + if (it.wins + it.losses > 0) " (${it.wins * 100 / (it.wins + it.losses)} %)" else "", 0xFF22C55E.toInt()) }
            if (showLiqLive) { leg("● Long liq.", 0xFFEF4444.toInt()); leg("● Short liq.", 0xFF22C55E.toInt()) }
        }
        if (aioOk && showDash && elOn("dash") && !compact) drawDash(cv)
        tool?.let {
            val name = mapOf("line" to "Trendlinie", "hline" to "Horizontale", "rect" to "Box", "fib" to "Fibonacci",
                "ext" to "Fib-Extension", "channel" to "Kanal", "abc" to "0-A-B-C", "long" to "Long-Position",
                "short" to "Short-Position", "alarm" to "Alarm")[it] ?: it
            val hint = (if (need(it) == 1) "$name" else "$name: Punkt ${pending.size + 1} von ${need(it)}") + " – Finger aufsetzen, mit Lupe hinziehen, loslassen"
            infoP.color = Ui.ACC; cv.drawText(hint + if (magnet) "  (Magnet an)" else "", dp(6f), dp(32f), infoP); infoP.color = Ui.INK
        }

        // Mini-Werkzeugleiste der ausgewählten Zeichnung
        if (selected != null && !compact && !inLoupe) {
            val btns = listOf("🎨" to "color", "⚙" to "set", (if (selected!!.lock) "🔓" else "🔒") to "lock", "⧉" to "copy", "🗑" to "del", "✕" to "x")
            val bwid = dp(40f); val bh = dp(34f)
            var x = plotW / 2 - btns.size * bwid / 2
            val y = dp(40f)
            fillP.color = 0xF0121922.toInt()
            cv.drawRoundRect(RectF(x - dp(4f), y - dp(4f), x + btns.size * bwid + dp(4f), y + bh + dp(4f)), dp(10f), dp(10f), fillP)
            infoP.textAlign = Paint.Align.CENTER; infoP.textSize = sp(17f)
            for ((t, a) in btns) {
                val r = RectF(x, y, x + bwid, y + bh)
                tbRects.add(r to a)
                cv.drawText(t, r.centerX(), r.centerY() + infoP.textSize / 3, infoP)
                x += bwid
            }
            infoP.textAlign = Paint.Align.LEFT; infoP.textSize = sp(12f)
        }

        // Fadenkreuz
        cross?.let { c ->
            val x = c.x.coerceIn(0f, plotW)
            val y = c.y.coerceIn(0f, priceH)
            dashP.color = Ui.MUT
            path.reset(); path.moveTo(x, 0f); path.lineTo(x, plotH); path.moveTo(0f, y); path.lineTo(plotW, y)
            cv.drawPath(path, dashP)
            drawTag(cv, y, priceOfY(y), Ui.MUT, W)
            val pr = dp(14f); val pcx = plotW - dp(24f)
            fillP.color = Ui.ACC; cv.drawCircle(pcx, y, pr, fillP)
            infoP.color = Ui.BG; infoP.textAlign = Paint.Align.CENTER; infoP.textSize = sp(19f)
            cv.drawText("+", pcx, y + infoP.textSize / 3, infoP)
            infoP.textSize = sp(12f); infoP.textAlign = Paint.Align.LEFT; infoP.color = Ui.INK
            plusRect = RectF(pcx - pr, y - pr, pcx + pr, y + pr)
            val i = idxAtX(x).coerceIn(0, n - 1)
            val k = candles[i]
            val ch = (k.c - k.o) / k.o * 100
            val lines = listOf(dfFull.format(Date(k.t)), "O ${Ui.price(k.o)}   H ${Ui.price(k.h)}",
                "L ${Ui.price(k.l)}   C ${Ui.price(k.c)}", "${Ui.pct(ch)}   Vol ${Ui.vol(k.v)}")
            val lh = infoP.textSize * 1.35f
            var bw2 = 0f
            for (s in lines) bw2 = max(bw2, infoP.measureText(s))
            val bx = if (x < plotW / 2) plotW - bw2 - dp(18f) else dp(6f)
            val by = dp(22f)
            cv.drawRect(bx, by, bx + bw2 + dp(12f), by + lh * lines.size + dp(8f), boxP)
            infoP.textAlign = Paint.Align.LEFT
            lines.forEachIndexed { j, s -> cv.drawText(s, bx + dp(6f), by + lh * (j + 1), infoP) }
        }
    }

    private fun drawSignal(cv: Canvas, i: Int, up: Boolean, text: String, color: Int, gap: Float) {
        val k = candles[i]
        val x = xOfIdx(i.toFloat())
        val s = dp(6f)
        path.reset()
        if (up) {
            val y = yOf(k.l) + gap + dp(4f)
            path.moveTo(x, y); path.lineTo(x - s, y + s * 1.4f); path.lineTo(x + s, y + s * 1.4f); path.close()
            lblP.color = color; lblP.textAlign = Paint.Align.CENTER
            cv.drawText(text, x, y + s * 1.4f + lblP.textSize, lblP)
        } else {
            val y = yOf(k.h) - gap - dp(4f)
            path.moveTo(x, y); path.lineTo(x - s, y - s * 1.4f); path.lineTo(x + s, y - s * 1.4f); path.close()
            lblP.color = color; lblP.textAlign = Paint.Align.CENTER
            cv.drawText(text, x, y - s * 1.4f - dp(3f), lblP)
        }
        fillP.color = color
        cv.drawPath(path, fillP)
    }

    /** Anteile der Fenster unter dem Chart: Oszillatoren, Wellenanker, CVD. */
    private fun oscParts(aio: Boolean, wv: Boolean, cvd: Boolean): FloatArray {
        val a = floatArrayOf(if (aio) .32f else if (showRsi || showMacd || showStoch) .24f else 0f, if (wv) .24f else 0f, if (cvd) .13f else 0f)
        val s = a.sum(); if (s > .5f) for (i in a.indices) a[i] *= .5f / s; return a
    }

    private fun drawOsc(cv: Canvas, i0: Int, i1: Int, W: Float, top: Float, bot: Float) {
        val h = bot - top
        if (h < dp(20f)) return
        fun y(v: Double) = (top + (100 - v) / 100 * h).toFloat()
        cv.drawLine(0f, top - dp(2f), W, top - dp(2f), gridP)
        dashP.color = Ui.LINE
        for (lv in doubleArrayOf(30.0, 50.0, 70.0)) { path.reset(); path.moveTo(0f, y(lv)); path.lineTo(plotW, y(lv)); cv.drawPath(path, dashP) }
        txtP.textAlign = Paint.Align.LEFT
        cv.drawText("70", plotW + 6f, y(70.0) + txtP.textSize / 3, txtP)
        cv.drawText("30", plotW + 6f, y(30.0) + txtP.textSize / 3, txtP)
        cv.save(); cv.clipRect(0f, top, plotW, bot)
        fun series(a: DoubleArray, color: Int) {
            if (a.size != candles.size) return
            path.reset()
            for (i in i0..i1) { val xx = xOfIdx(i.toFloat()); val yy = y(a[i]); if (i == i0) path.moveTo(xx, yy) else path.lineTo(xx, yy) }
            emaP.color = color; cv.drawPath(path, emaP)
        }
        val a = aio
        if (showAio && a != null && a.wave.size == candles.size) {
            // Überkauft/Überverkauft-Flächen 65/35
            fillP.color = 0x14EF4444; cv.drawRect(0f, y(100.0), plotW, y(65.0), fillP)
            fillP.color = 0x1422C55E; cv.drawRect(0f, y(35.0), plotW, y(0.0), fillP)
            // Wellenanker-Säulen um 50 (Farbe = Positionen)
            val bw = max(1f, cw * 0.6f)
            for (i in i0..i1) {
                fillP.color = when (a.posCls[i]) {
                    1 -> 0x9922C55E.toInt(); 2 -> 0x99EF4444.toInt(); 3 -> 0x9986EFAC.toInt(); 4 -> 0x99FCA5A5.toInt()
                    else -> if (a.wave[i] >= 50) 0x6664748B else 0x66475569
                }
                val x = xOfIdx(i.toFloat())
                cv.drawRect(x - bw / 2, min(y(a.wave[i]), y(50.0)), x + bw / 2, max(y(a.wave[i]), y(50.0)), fillP)
            }
            dashP.color = 0x88EF4444.toInt(); path.reset(); path.moveTo(0f, y(50 + a.extLvl * 12.5)); path.lineTo(plotW, y(50 + a.extLvl * 12.5)); cv.drawPath(path, dashP)
            dashP.color = 0x8822C55E.toInt(); path.reset(); path.moveTo(0f, y(50 - a.extLvl * 12.5)); path.lineTo(plotW, y(50 - a.extLvl * 12.5)); cv.drawPath(path, dashP)
            series(a.wave, 0xFFE5E7EB.toInt())
            series(a.sig, 0xFFF59E0B.toInt())
            fun line(arr: DoubleArray, color: Int) {
                path.reset(); var started = false
                for (i in i0..i1) {
                    if (arr[i].isNaN()) { started = false; continue }
                    val xx = xOfIdx(i.toFloat()); val yy = y(arr[i])
                    if (!started) { path.moveTo(xx, yy); started = true } else path.lineTo(xx, yy)
                }
                lineP.color = color; cv.drawPath(path, lineP)
            }
            line(a.spot, 0xFF22C55E.toInt())
            line(a.fut, 0xFFFB923C.toInt())
            for (i in i0..i1) {
                val x = xOfIdx(i.toFloat())
                if (a.wvUp[i]) { dotP.color = 0xFF00E676.toInt(); cv.drawCircle(x, y(a.sig[i]), dp(3.5f), dotP) }
                if (a.wvDn[i]) { dotP.color = 0xFFFF1744.toInt(); cv.drawCircle(x, y(a.sig[i]), dp(3.5f), dotP) }
                if (a.divBear[i] || a.divBull[i]) {
                    lblP.textAlign = Paint.Align.CENTER; lblP.color = if (a.divBear[i]) 0xFFEF4444.toInt() else 0xFF22C55E.toInt()
                    cv.drawText("D", x, if (a.divBear[i]) top + lblP.textSize + dp(2f) else bot - dp(3f), lblP)
                }
            }
        }
        if (showRsi) series(rsiA, 0xFFB388FF.toInt())
        stochA?.let { series(it[0], 0xFF4FC3F7.toInt()); series(it[1], 0xFFFF8A65.toInt()) }
        macdA?.let { m ->
            // MACD um die 50er-Linie, auf den sichtbaren Bereich skaliert
            var mx = 1e-12
            for (i in i0..i1) mx = max(mx, max(Math.abs(m[0][i]), Math.abs(m[2][i])))
            val hy = { v: Double -> y(50 + v / mx * 45) }
            val bw = max(1f, cw * 0.6f)
            for (i in i0..i1) {
                fillP.color = if (m[2][i] >= 0) 0x8822C55E.toInt() else 0x88EF4444.toInt()
                val x = xOfIdx(i.toFloat()); cv.drawRect(x - bw / 2, min(hy(m[2][i]), y(50.0)), x + bw / 2, max(hy(m[2][i]), y(50.0)), fillP)
            }
            for ((arr, col) in arrayOf(m[0] to 0xFF2E9BFF.toInt(), m[1] to 0xFFFF9800.toInt())) {
                path.reset(); for (i in i0..i1) { val xx = xOfIdx(i.toFloat()); val yy = hy(arr[i]); if (i == i0) path.moveTo(xx, yy) else path.lineTo(xx, yy) }
                emaP.color = col; cv.drawPath(path, emaP)
            }
        }
        cv.restore()
        lblP.color = Ui.MUT; lblP.textAlign = Paint.Align.LEFT
        cv.drawText((if (showAio && aio != null) "Spot (grün) · Futures (orange) · Wellenanker (Säulen/weiß) · Signal (gelb)  " else "") +
            (if (showRsi) "RSI 14  " else "") + (if (showStoch) "Stoch 14 (blau/orange)  " else "") + (if (showMacd) "MACD 12/26/9  " else ""), dp(6f), top + lblP.textSize + dp(2f), lblP)
        val last = if (showRsi && rsiA.isNotEmpty()) rsiA.last() else null
        if (last != null) {
            tagP.color = 0xFFB388FF.toInt()
            val yy = y(last); val th = dp(16f)
            cv.drawRect(plotW + 2f, yy - th / 2, W, yy + th / 2, tagP)
            cv.drawText(String.format(Locale.GERMANY, "%.1f", last), plotW + 6f, yy + tagTxtP.textSize / 3, tagTxtP)
        }
    }

    private val zoneP = Paint()
    private val zoneTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(10f); typeface = Typeface.DEFAULT_BOLD }

    private fun drawZones(cv: Canvas, i0: Int, i1: Int, plotH: Float) {
        val n = candles.size
        // Volumenprofil rechts im Chart
        val bins = 40
        val prof = profile(i0, i1, bins)
        val maxB = prof.maxOrNull() ?: 0.0
        val mean = prof.average()
        val hvn = ArrayList<Double>()
        var poc = 0
        if (maxB > 0) {
            val pw = plotW * 0.18f
            val bh = priceH / bins
            for (j in 0 until bins) {
                if (prof[j] > prof[poc]) poc = j
                val isH = prof[j] > 1.3 * mean && (j == 0 || prof[j] >= prof[j - 1]) && (j == bins - 1 || prof[j] >= prof[j + 1])
                val price = mn + (j + 0.5) * (mx - mn) / bins
                if (isH) hvn.add(price)
                val isL = prof[j] < 0.35 * mean
                zoneP.color = when { isH -> 0x5500BCD4; isL -> 0x22FFFFFF; else -> 0x33FFFFFF }
                val w = (prof[j] / maxB * pw).toFloat()
                val y = yOf(price)
                cv.drawRect(plotW - w, y - bh / 2 + 1, plotW, y + bh / 2 - 1, zoneP)
            }
            val pocP = mn + (poc + 0.5) * (mx - mn) / bins
            lvlP.color = 0xFFFFD54F.toInt()
            cv.drawLine(plotW * 0.6f, yOf(pocP), plotW, yOf(pocP), lvlP)
            zoneTxt.color = 0xFFFFD54F.toInt(); zoneTxt.textAlign = Paint.Align.RIGHT
            freeText(cv, "POC", plotW - context.dpf(3f), yOf(pocP) - context.dpf(3f), zoneTxt)
        }

        // VWAP + Bänder
        if (vwap.size == n) {
            for ((mul, col) in listOf(0.0 to 0xFFFFFFFF.toInt(), 1.0 to 0x88FFFFFF.toInt(), -1.0 to 0x88FFFFFF.toInt(), 2.0 to 0x55FFFFFF, -2.0 to 0x55FFFFFF)) {
                path.reset()
                for (i in i0..i1) {
                    val xx = xOfIdx(i.toFloat()); val yy = yOf(vwap[i] + mul * vsd[i])
                    if (i == i0 || vstart[i]) path.moveTo(xx, yy) else path.lineTo(xx, yy)
                }
                emaP.color = col
                cv.drawPath(path, emaP)
            }
        }

        // Order Blocks mit Score
        for (o in obs) {
            val x0 = max(0f, xOfIdx(o.idx.toFloat()) - cw / 2)
            val y1 = yOf(o.hi); val y2 = yOf(o.lo)
            if (y2 < 0 || y1 > priceH) continue
            val sc = score(o.lo, o.hi, hvn, n - 1)
            val base = if (o.bull) 0x16C784 else 0xEA3943
            val alpha = (0x22 + sc * 0x12).coerceAtMost(0x88)
            zoneP.color = (alpha shl 24) or base
            cv.drawRect(x0, y1, plotW, y2, zoneP)
            zoneTxt.color = (0xFF shl 24) or base; zoneTxt.textAlign = Paint.Align.LEFT
            freeText(cv, (if (o.bull) "OB ▲ " else "OB ▼ ") + (if (showStars) stars(sc) + " " else "") + "($sc/5)", x0 + context.dpf(3f), y1 + zoneTxt.textSize, zoneTxt)
        }
        if (showPlan && !compact && !inLoupe) drawPlan(cv, hvn)

        // Liquidations-Level
        for (l in liqs) {
            val y = yOf(l.price)
            if (y < 0 || y > priceH) continue
            dashP.color = if (l.short) 0xAAFF5C8A.toInt() else 0xAA5C8DFF.toInt()
            path.reset(); path.moveTo(max(0f, xOfIdx(l.idx.toFloat())), y); path.lineTo(plotW, y)
            cv.drawPath(path, dashP)
            zoneTxt.color = dashP.color; zoneTxt.textAlign = Paint.Align.LEFT
            freeText(cv, l.text, max(0f, xOfIdx(l.idx.toFloat())) + context.dpf(3f), y - context.dpf(2f), zoneTxt)
        }
    }


    private val dashTxtP = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun drawDash(cv: Canvas) {
        val a = aio ?: return
        if (a.dash.isEmpty()) return
        val p = dashTxtP.apply { textSize = sp(10.5f); textAlign = Paint.Align.LEFT; color = Ui.INK }
        val lh = p.textSize * 1.4f
        var wK = 0f; var wV = 0f
        for ((k, v) in a.dash) { wK = max(wK, p.measureText(k)); wV = max(wV, p.measureText(v.first)) }
        val w = wK + wV + dp(22f); val h = lh * a.dash.size + dp(8f)
        val x0 = dp(6f); val y0 = mainH - h - dp(4f)
        cv.save()
        cv.translate(elX("dash", plotW, x0) - x0, elY("dash", mainH, y0) - y0)
        elS("dash").let { if (it != 1f) cv.scale(it, it, x0, y0) }
        fillP.color = 0xE60B0F17.toInt()
        cv.drawRoundRect(RectF(x0, y0, x0 + w, y0 + h), dp(6f), dp(6f), fillP)
        a.dash.forEachIndexed { i, (k, v) ->
            val yy = y0 + dp(4f) + lh * (i + 1) - dp(3f)
            p.color = 0xFF94A3B8.toInt(); p.textAlign = Paint.Align.LEFT
            cv.drawText(k, x0 + dp(6f), yy, p)
            p.color = if (v.second == Ui.MUT) Ui.INK else v.second; p.textAlign = Paint.Align.RIGHT
            cv.drawText(v.first, x0 + w - dp(6f), yy, p)
        }
        cv.restore()
    }

    private fun drawLux(cv: Canvas, r: Lux.Result, n: Int) {
        for (o in r.obs) {
            val x0 = max(0f, xOfIdx(o.idx.toFloat()) - cw / 2)
            val y1 = yOf(o.top); val y2 = yOf(o.btm)
            if (y2 < 0 || y1 > priceH) continue
            fillP.color = if (o.bull) 0x2E22C55E else 0x2EEF4444
            cv.drawRect(x0, y1, plotW, y2, fillP)
            drP.color = if (o.bull) 0x8C22C55E.toInt() else 0x8CEF4444.toInt()
            cv.drawRect(x0, y1, plotW, y2, drP)
            lblP.textAlign = Paint.Align.LEFT; lblP.color = if (o.bull) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
            cv.drawText(if (o.bull) "Bull OB" else "Bear OB", x0 + dp(3f), if (o.bull) y1 + lblP.textSize else y2 - dp(3f), lblP)
        }
        val pal = intArrayOf(0xFF3B82F6.toInt(), 0xFFF43F5E.toInt(), 0xFF22C55E.toInt())
        val sx = xOfIdx((n - 1 + 5).toFloat())
        val wMax = cw * 25
        for (c in r.clusters) {
            val mx = c.vols.maxOrNull() ?: continue
            if (mx <= 0) continue
            val col = pal[c.rank % pal.size]
            for (b in c.vols.indices) {
                val v = c.vols[b]; if (v <= 0) continue
                val yb = yOf(c.lo + b * c.bin); val yt = yOf(c.lo + (b + 0.85) * c.bin)
                val isPoc = abs((c.lo + (b + 0.5) * c.bin) - c.poc) < c.bin / 2
                fillP.color = (col and 0x00FFFFFF) or (if (isPoc) 0xCC000000.toInt() else 0x40000000)
                cv.drawRect(sx, yt, sx + (v / mx * wMax).toFloat(), yb, fillP)
            }
            lblP.textAlign = Paint.Align.LEFT; lblP.color = col
            cv.drawText("C${c.rank + 1}", sx + wMax.toFloat() + dp(3f), yOf(c.poc) + lblP.textSize / 3, lblP)
            dashP.color = (col and 0x00FFFFFF) or 0x88000000.toInt()
            path.reset(); path.moveTo(0f, yOf(c.poc)); path.lineTo(sx, yOf(c.poc)); cv.drawPath(path, dashP)
        }
    }

    private fun drawSeries(cv: Canvas, s: DoubleArray, i0: Int, i1: Int, color: Int) {
        if (s.size != candles.size) return
        path.reset()
        for (i in i0..i1) {
            val xx = xOfIdx(i.toFloat()); val yy = yOf(s[i])
            if (i == i0) path.moveTo(xx, yy) else path.lineTo(xx, yy)
        }
        emaP.color = color
        cv.drawPath(path, emaP)
    }

    private fun drawTag(cv: Canvas, y: Float, v: Double, color: Int, W: Float, x0: Float = plotW, s: Float = 1f) {
        if (y < 0 || y > priceH) return
        val th = dp(18f) * s
        tagP.color = color; tagP.isAntiAlias = true
        cv.drawRoundRect(x0 + 2f, y - th / 2, x0 + (W - plotW) - dp(2f), y + th / 2, dp(5f), dp(5f), tagP)
        tagTxtP.textAlign = Paint.Align.LEFT; tagTxtP.textSize = sp(11f) * s
        cv.drawText(Ui.price(v), x0 + 6f, y + tagTxtP.textSize / 3, tagTxtP)
        tagTxtP.textSize = sp(11f)
    }

    // Beschriftungen im Chart ohne Überlappung (pro Zeichnen neu)
    private val lblBoxes = ArrayList<RectF>()
    /** Freie Textzeile suchen: bei Überlappung bis zu 2 Zeilen nach oben/unten ausweichen. Gibt die y-Grundlinie zurück (reserviert den Platz). */
    private fun slotY(t: String, x: Float, y: Float, p: Paint): Float {
        val w = p.measureText(t); val h = p.textSize * 1.1f
        val l = when (p.textAlign) { Paint.Align.CENTER -> x - w / 2; Paint.Align.RIGHT -> x - w; else -> x }
        for (dy in floatArrayOf(0f, -h, h, -2 * h, 2 * h)) {
            val r = RectF(l - 2f, y + dy - p.textSize, l + w + 2f, y + dy + p.textSize * 0.25f)
            if (lblBoxes.none { RectF.intersects(it, r) }) { lblBoxes.add(r); return y + dy }
        }
        lblBoxes.add(RectF(l, y - p.textSize, l + w, y)); return y
    }
    private fun freeText(cv: Canvas, t: String, x: Float, y: Float, p: Paint) = cv.drawText(t, x, slotY(t, x, y, p), p)

    /** „Runde“ Schrittweite 1 / 2 / 2,5 / 5 × 10^k, mindestens raw. */
    private fun niceStep(raw: Double): Double {
        if (!(raw > 0) || !raw.isFinite()) return 0.0
        val p = Math.pow(10.0, floor(log10(raw)))
        for (m in doubleArrayOf(1.0, 2.0, 2.5, 5.0, 10.0)) if (m * p >= raw) return m * p
        return 10 * p
    }

    private fun level(cv: Canvas, x0: Float, price: Double, color: Int, label: String) {
        val y = yOf(price)
        if (y < -2 || y > priceH + 2) return
        lvlP.color = color
        cv.drawLine(max(0f, x0), y, plotW, y, lvlP)
        lblP.color = color
        lblP.textAlign = Paint.Align.RIGHT
        freeText(cv, "$label  ${Ui.price(price)}", plotW - dp(4f), y - dp(3f), lblP)
    }

    private val FIBC = mapOf(0.0 to 0xFF7F8C9B.toInt(), 0.236 to 0xFFEA3943.toInt(), 0.382 to 0xFFF7931A.toInt(), 0.5 to 0xFF16C784.toInt(),
        0.559 to 0xFF26A69A.toInt(), 0.618 to 0xFF00BCD4.toInt(), 0.65 to 0xFF00BCD4.toInt(), 0.667 to 0xFFFACC15.toInt(), 0.705 to 0xFF26A69A.toInt(), 0.786 to 0xFF5C8DFF.toInt(), 1.0 to 0xFF7F8C9B.toInt(),
        1.272 to 0xFFF7931A.toInt(), 1.618 to 0xFFB388FF.toInt(), 1.809 to 0xFFFF6B9A.toInt(), 2.0 to 0xFFEA3943.toInt(), 2.618 to 0xFFFF5C8A.toInt())

    private val textDrP = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val dashFx by lazy { DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f) }

    private fun drawDrawing(cv: Canvas, d: Drawing) {
        if (d.pts.isEmpty()) return
        val col = if (d.color != 0) d.color else Drawing.defColor(d.type)
        drP.color = col
        drP.strokeWidth = if (d.width > 0 && d.type != "text" && d.type != "emoji") dp(d.width) else dp(1.6f)
        drP.pathEffect = if (d.dash) dashFx else null
        drawLabel(cv, d, col)
        when (d.type) {
            "brush" -> if (d.pts.size >= 2) {
                path.reset()
                d.pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(xOfT(p.first), yOf(p.second)) else path.lineTo(xOfT(p.first), yOf(p.second)) }
                drP.strokeJoin = Paint.Join.ROUND; drP.strokeCap = Paint.Cap.ROUND
                cv.drawPath(path, drP)
                drP.strokeCap = Paint.Cap.BUTT
            }
            "arrow", "ray" -> if (d.pts.size >= 2) {
                val x0 = xOfT(d.pts[0].first); val y0 = yOf(d.pts[0].second)
                var x1 = xOfT(d.pts[1].first); var y1 = yOf(d.pts[1].second)
                if (d.type == "ray" && abs(x1 - x0) > 0.5f) { val k = (y1 - y0) / (x1 - x0); val xe = if (x1 >= x0) plotW else 0f; y1 += k * (xe - x1); x1 = xe }
                cv.drawLine(x0, y0, x1, y1, drP)
                if (d.type == "arrow") {
                    val ang = kotlin.math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                    val hl = dp(12f) + drP.strokeWidth * 2
                    path.reset(); path.moveTo(x1, y1)
                    path.lineTo((x1 - hl * kotlin.math.cos(ang - 0.45)).toFloat(), (y1 - hl * kotlin.math.sin(ang - 0.45)).toFloat())
                    path.lineTo((x1 - hl * kotlin.math.cos(ang + 0.45)).toFloat(), (y1 - hl * kotlin.math.sin(ang + 0.45)).toFloat())
                    path.close(); fillP.color = col; cv.drawPath(path, fillP)
                }
            }
            "vline" -> { val x = xOfT(d.pts[0].first); cv.drawLine(x, 0f, x, mainH, drP) }
            "circle" -> if (d.pts.size >= 2) {
                val r = RectF(min(xOfT(d.pts[0].first), xOfT(d.pts[1].first)), min(yOf(d.pts[0].second), yOf(d.pts[1].second)),
                    max(xOfT(d.pts[0].first), xOfT(d.pts[1].first)), max(yOf(d.pts[0].second), yOf(d.pts[1].second)))
                fillP.color = (col and 0x00FFFFFF) or 0x22000000
                cv.drawOval(r, fillP); cv.drawOval(r, drP)
            }
            "measure" -> if (d.pts.size >= 2) {
                val a = d.pts[0]; val b = d.pts[1]
                val up = b.second >= a.second
                val mc = if (up) 0xFF22C55E.toInt() else 0xFFEF4444.toInt()
                val r = RectF(min(xOfT(a.first), xOfT(b.first)), min(yOf(a.second), yOf(b.second)), max(xOfT(a.first), xOfT(b.first)), max(yOf(a.second), yOf(b.second)))
                fillP.color = (mc and 0x00FFFFFF) or 0x2E000000; cv.drawRect(r, fillP)
                drP.color = mc; cv.drawLine(xOfT(a.first), yOf(a.second), xOfT(b.first), yOf(b.second), drP)
                val dpz = b.second - a.second
                val bars = ((b.first - a.first) / interval()).toInt()
                val mins = abs(b.first - a.first) / 60_000
                val dur = if (mins >= 1440) "${mins / 1440} T ${mins % 1440 / 60} h" else if (mins >= 60) "${mins / 60} h ${mins % 60} m" else "$mins m"
                val t1 = (if (dpz >= 0) "+" else "") + Ui.price(dpz) + "  (" + Ui.pct(dpz / a.second * 100) + ")"
                val t2 = "$bars Kerzen · $dur"
                lblP.textAlign = Paint.Align.CENTER
                val w = max(lblP.measureText(t1), lblP.measureText(t2)) + dp(12f)
                val cx = r.centerX(); val cy = if (up) r.top - dp(26f) else r.bottom + dp(8f)
                fillP.color = mc; cv.drawRoundRect(cx - w / 2, cy, cx + w / 2, cy + dp(30f), dp(6f), dp(6f), fillP)
                lblP.color = 0xFFFFFFFF.toInt(); cv.drawText(t1, cx, cy + dp(13f), lblP); cv.drawText(t2, cx, cy + dp(26f), lblP)
                lblP.textAlign = Paint.Align.LEFT
            }
            "text", "emoji" -> {
                val x = xOfT(d.pts[0].first); val y = yOf(d.pts[0].second)
                val f = if (d.width > 0) d.width else 1f
                textDrP.textSize = sp(if (d.type == "emoji") 26f else 15f) * f
                textDrP.color = col; textDrP.textAlign = Paint.Align.CENTER
                val t = d.text.ifEmpty { if (d.type == "emoji") "🙂" else "Text" }
                if (d.type == "text") {
                    val lines = t.split("\n")
                    val lh = textDrP.textSize * 1.25f
                    val w = lines.maxOf { textDrP.measureText(it) } + dp(14f)
                    val h = lh * lines.size + dp(8f)
                    fillP.color = 0xC00B0F17.toInt(); cv.drawRoundRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, dp(6f), dp(6f), fillP)
                    drP.strokeWidth = dp(1f); cv.drawRoundRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2, dp(6f), dp(6f), drP)
                    lines.forEachIndexed { i, l -> cv.drawText(l, x, y - h / 2 + dp(4f) + lh * (i + 1) - lh * 0.25f, textDrP) }
                } else cv.drawText(t, x, y + textDrP.textSize / 3, textDrP)
            }

            "line" -> if (d.pts.size >= 2) cv.drawLine(xOfT(d.pts[0].first), yOf(d.pts[0].second), xOfT(d.pts[1].first), yOf(d.pts[1].second), drP)
            "hline" -> level(cv, 0f, d.pts[0].second, col, "")
            "alarm" -> level(cv, 0f, d.pts[0].second, if (d.off) Ui.MUT else col, if (d.off) "⏰ Alarm (aus)" else if (d.fired) "⏰ Alarm ✓" else "⏰ Alarm")
            "rect" -> if (d.pts.size >= 2) {
                val r = RectF(min(xOfT(d.pts[0].first), xOfT(d.pts[1].first)), min(yOf(d.pts[0].second), yOf(d.pts[1].second)),
                    max(xOfT(d.pts[0].first), xOfT(d.pts[1].first)), max(yOf(d.pts[0].second), yOf(d.pts[1].second)))
                fillP.color = (col and 0x00FFFFFF) or 0x26000000
                cv.drawRect(r, fillP); cv.drawRect(r, drP)
            }
            "fib", "ext" -> {
                val x0 = xOfT(if (d.type == "fib") min(d.pts[0].first, d.pts.last().first) else d.pts.last().first)
                val lv = levelPrices(d)
                if (d.type == "fib") {
                    val gp = lv.filter { abs(it.first - 0.5) < 1e-6 || abs(it.first - 0.667) < 1e-6 }
                    if (gp.size == 2) {
                        fillP.color = 0x3300BCD4
                        cv.drawRect(max(0f, x0), min(yOf(gp[0].second), yOf(gp[1].second)), plotW, max(yOf(gp[0].second), yOf(gp[1].second)), fillP)
                    }
                }
                for ((r, p) in lv) level(cv, x0, p, if (d.color != 0 && d.color != Drawing.defColor(d.type)) col else (FIBC[r] ?: col), fmtLvl(r))
                dashP.color = Ui.MUT
                path.reset()
                d.pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(xOfT(p.first), yOf(p.second)) else path.lineTo(xOfT(p.first), yOf(p.second)) }
                cv.drawPath(path, dashP)
            }
            "channel" -> if (d.pts.size >= 3) {
                val a = anchors(d); val off = channelOffset(d)
                path.reset()
                path.moveTo(a[0].x, a[0].y); path.lineTo(a[1].x, a[1].y); path.lineTo(a[1].x, a[1].y + off); path.lineTo(a[0].x, a[0].y + off); path.close()
                fillP.color = (col and 0x00FFFFFF) or 0x1E000000
                cv.drawPath(path, fillP)
                cv.drawLine(a[0].x, a[0].y, a[1].x, a[1].y, drP)
                cv.drawLine(a[0].x, a[0].y + off, a[1].x, a[1].y + off, drP)
                dashP.color = col
                path.reset(); path.moveTo(a[0].x, a[0].y + off / 2); path.lineTo(a[1].x, a[1].y + off / 2); cv.drawPath(path, dashP)
            }
            "abc" -> {
                val a = anchors(d)
                for (i in 0 until a.size - 1) cv.drawLine(a[i].x, a[i].y, a[i + 1].x, a[i + 1].y, drP)
                val names = listOf("0", "A", "B", "C")
                lblP.textAlign = Paint.Align.CENTER; lblP.color = col
                for (i in a.indices) {
                    val upPt = (i > 0 && a[i].y < a[i - 1].y) || (i == 0 && a.size > 1 && a[0].y < a[1].y)
                    val ty = if (upPt) a[i].y - dp(8f) else a[i].y + dp(16f)
                    fillP.color = 0xCC121922.toInt()
                    cv.drawCircle(a[i].x, ty - lblP.textSize / 3, dp(9f), fillP)
                    cv.drawText(names.getOrElse(i) { "" }, a[i].x, ty, lblP)
                }
            }
            "long", "short" -> if (d.pts.size >= 4) {
                val x0 = xOfT(d.pts[0].first); val x1 = xOfT(d.pts[3].first)
                val e = d.pts[0].second; val sl = d.pts[1].second; val tp = d.pts[2].second
                val l = min(x0, x1); val r = max(x0, x1)
                fillP.color = 0x3316C784
                cv.drawRect(l, min(yOf(e), yOf(tp)), r, max(yOf(e), yOf(tp)), fillP)
                fillP.color = 0x33EA3943
                cv.drawRect(l, min(yOf(e), yOf(sl)), r, max(yOf(e), yOf(sl)), fillP)
                lvlP.color = Ui.INK; cv.drawLine(l, yOf(e), r, yOf(e), lvlP)
                val crv = abs(tp - e) / max(1e-12, abs(e - sl))
                lblP.textAlign = Paint.Align.LEFT
                lblP.color = Ui.UP
                cv.drawText("Ziel ${Ui.price(tp)} (${Ui.pct((tp - e) / e * 100)})", l + dp(4f), yOf(tp) + (if (tp > e) lblP.textSize + dp(2f) else -dp(4f)), lblP)
                lblP.color = Ui.DN
                cv.drawText("Stop ${Ui.price(sl)} (${Ui.pct((sl - e) / e * 100)})", l + dp(4f), yOf(sl) + (if (sl > e) lblP.textSize + dp(2f) else -dp(4f)), lblP)
                lblP.color = Ui.INK
                cv.drawText((if (d.type == "long") "LONG" else "SHORT") + String.format(Locale.GERMANY, " · CRV %.1f", crv), l + dp(4f), yOf(e) - dp(4f), lblP)
            }
        }
    }
}
