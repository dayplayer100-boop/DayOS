package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Indikator-Berechnungen (eigene Nachbauten in Kotlin).
 * QQE-Signale nach colinmck (MPL-2.0), Lorentzian Classification nach jdehorty (MPL-2.0),
 * VWAP-Abweichungsbänder nach dem Prinzip von [Hoss] VWAP AD (kiyan111).
 */
object Ind {
    fun ema(src: DoubleArray, p: Int): DoubleArray {
        val out = DoubleArray(src.size)
        if (src.isEmpty()) return out
        val k = 2.0 / (p + 1)
        out[0] = src[0]
        for (i in 1 until src.size) out[i] = src[i] * k + out[i - 1] * (1 - k)
        return out
    }

    fun sma(src: DoubleArray, p: Int): DoubleArray {
        val out = DoubleArray(src.size)
        var s = 0.0
        for (i in src.indices) {
            s += src[i]; if (i >= p) s -= src[i - p]
            out[i] = s / min(i + 1, p)
        }
        return out
    }

    /** Bollinger-Bänder: (Mitte, Oben, Unten). */
    fun bollinger(c: DoubleArray, p: Int = 20, k: Double = 2.0): Array<DoubleArray> {
        val mid = sma(c, p); val up = DoubleArray(c.size); val lo = DoubleArray(c.size)
        var s2 = 0.0
        for (i in c.indices) {
            s2 += c[i] * c[i]; if (i >= p) s2 -= c[i - p] * c[i - p]
            val n = min(i + 1, p); val sd = Math.sqrt(maxOf(0.0, s2 / n - mid[i] * mid[i]))
            up[i] = mid[i] + k * sd; lo[i] = mid[i] - k * sd
        }
        return arrayOf(mid, up, lo)
    }

    /** MACD 12/26/9: (Linie, Signal, Histogramm). */
    fun macd(c: DoubleArray, f: Int = 12, s: Int = 26, sig: Int = 9): Array<DoubleArray> {
        val a = ema(c, f); val b = ema(c, s)
        val m = DoubleArray(c.size) { a[it] - b[it] }; val sg = ema(m, sig)
        return arrayOf(m, sg, DoubleArray(c.size) { m[it] - sg[it] })
    }

    /** Stochastik %K 14 (geglättet 3) und %D 3. */
    fun stoch(h: DoubleArray, l: DoubleArray, c: DoubleArray, p: Int = 14): Array<DoubleArray> {
        val raw = DoubleArray(c.size)
        for (i in c.indices) {
            var hi = -Double.MAX_VALUE; var lo = Double.MAX_VALUE
            for (j in maxOf(0, i - p + 1)..i) { if (h[j] > hi) hi = h[j]; if (l[j] < lo) lo = l[j] }
            raw[i] = if (hi > lo) (c[i] - lo) / (hi - lo) * 100 else 50.0
        }
        val k = sma(raw, 3); return arrayOf(k, sma(k, 3))
    }

    /** RSI nach Wilder. */
    fun rsi(c: DoubleArray, p: Int): DoubleArray {
        val n = c.size
        val out = DoubleArray(n) { 50.0 }
        if (n < 2) return out
        var up = 0.0; var dn = 0.0
        for (i in 1 until n) {
            val d = c[i] - c[i - 1]
            val u = max(d, 0.0); val l = max(-d, 0.0)
            if (i <= p) { up += u / p; dn += l / p } else { up = (up * (p - 1) + u) / p; dn = (dn * (p - 1) + l) / p }
            out[i] = if (dn == 0.0) 100.0 else 100 - 100 / (1 + up / dn)
        }
        return out
    }

    class Qqe(val rsiMa: DoubleArray, val trail: DoubleArray, val signal: IntArray)

    /** QQE: geglätteter RSI mit dynamischem Band (Faktor 4.238). Signal +1 = Long, −1 = Short. */
    fun qqe(c: DoubleArray, rsiLen: Int = 14, smooth: Int = 5, factor: Double = 4.238): Qqe {
        val n = c.size
        val rsiMa = ema(rsi(c, rsiLen), smooth)
        val atrRsi = DoubleArray(n)
        for (i in 1 until n) atrRsi[i] = abs(rsiMa[i - 1] - rsiMa[i])
        val wilders = rsiLen * 2 - 1
        val dar = ema(ema(atrRsi, wilders), wilders).map { it * factor }.toDoubleArray()
        val longB = DoubleArray(n); val shortB = DoubleArray(n); val trend = IntArray(n); val trail = DoubleArray(n)
        val sig = IntArray(n)
        fun cross(a0: Double, a1: Double, b0: Double, b1: Double) = (a0 > b0 && a1 <= b1) || (a0 < b0 && a1 >= b1)
        var xl = 0; var xs = 0
        trend[0] = 1
        for (i in 1 until n) {
            val r = rsiMa[i]; val rp = rsiMa[i - 1]
            val nl = r - dar[i]; val ns = r + dar[i]
            longB[i] = if (rp > longB[i - 1] && r > longB[i - 1]) max(longB[i - 1], nl) else nl
            shortB[i] = if (rp < shortB[i - 1] && r < shortB[i - 1]) min(shortB[i - 1], ns) else ns
            val sb1 = shortB[i - 1]; val sb2 = if (i >= 2) shortB[i - 2] else sb1
            val lb1 = longB[i - 1]; val lb2 = if (i >= 2) longB[i - 2] else lb1
            trend[i] = when {
                cross(r, rp, sb1, sb2) -> 1
                cross(lb1, lb2, r, rp) -> -1
                else -> trend[i - 1]
            }
            trail[i] = if (trend[i] == 1) longB[i] else shortB[i]
            xl = if (trail[i] < r) xl + 1 else 0
            xs = if (trail[i] > r) xs + 1 else 0
            if (i > rsiLen * 3) { if (xl == 1) sig[i] = 1 else if (xs == 1) sig[i] = -1 }
        }
        return Qqe(rsiMa, trail, sig)
    }

    class Vwap(val mid: DoubleArray, val dev: DoubleArray, val start: BooleanArray)

    /** VWAP je Tag (bei 1T/1W je Woche) mit mittlerer Abweichung (Average Deviation) für die Bänder. */
    fun vwapDev(cs: List<Candle>, weekly: Boolean): Vwap {
        val n = cs.size
        val mid = DoubleArray(n); val dev = DoubleArray(n); val st = BooleanArray(n)
        val per = if (weekly) 7L * 86_400_000L else 86_400_000L
        var pv = 0.0; var vv = 0.0; var adSum = 0.0; var cnt = 0; var cur = -1L
        for (i in 0 until n) {
            val k = cs[i]
            val d = (k.t + 4L * 86_400_000L) / per
            if (d != cur) { cur = d; pv = 0.0; vv = 0.0; adSum = 0.0; cnt = 0; st[i] = true }
            val tp = (k.h + k.l + k.c) / 3
            pv += tp * k.v; vv += k.v
            val m = if (vv > 0) pv / vv else tp
            adSum += abs(tp - m); cnt++
            mid[i] = m; dev[i] = adSum / cnt
        }
        return Vwap(mid, dev, st)
    }

    // ---------- Lorentzian Classification (vereinfachter Nachbau) ----------

    private fun cci(cs: List<Candle>, p: Int): DoubleArray {
        val n = cs.size
        val tp = DoubleArray(n) { (cs[it].h + cs[it].l + cs[it].c) / 3 }
        val ma = sma(tp, p)
        val out = DoubleArray(n)
        for (i in 0 until n) {
            var md = 0.0; val a = max(0, i - p + 1)
            for (j in a..i) md += abs(tp[j] - ma[i])
            md /= (i - a + 1)
            out[i] = if (md == 0.0) 0.0 else (tp[i] - ma[i]) / (0.015 * md)
        }
        return out
    }

    private fun wt(cs: List<Candle>, n1: Int, n2: Int): DoubleArray {
        val n = cs.size
        val hlc3 = DoubleArray(n) { (cs[it].h + cs[it].l + cs[it].c) / 3 }
        val esa = ema(hlc3, n1)
        val d = ema(DoubleArray(n) { abs(hlc3[it] - esa[it]) }, n1)
        val ci = DoubleArray(n) { if (d[it] == 0.0) 0.0 else (hlc3[it] - esa[it]) / (0.015 * d[it]) }
        val wt1 = ema(ci, n2)
        val wt2 = sma(wt1, 4)
        return DoubleArray(n) { wt1[it] - wt2[it] }
    }

    private fun adx(cs: List<Candle>, p: Int): DoubleArray {
        val n = cs.size
        val out = DoubleArray(n)
        var tr = 0.0; var pdm = 0.0; var mdm = 0.0; var adx = 0.0
        for (i in 1 until n) {
            val k = cs[i]; val q = cs[i - 1]
            val t = maxOf(k.h - k.l, abs(k.h - q.c), abs(k.l - q.c))
            val up = k.h - q.h; val dn = q.l - k.l
            tr = tr - tr / p + t
            pdm = pdm - pdm / p + (if (up > dn && up > 0) up else 0.0)
            mdm = mdm - mdm / p + (if (dn > up && dn > 0) dn else 0.0)
            val pdi = if (tr == 0.0) 0.0 else 100 * pdm / tr
            val mdi = if (tr == 0.0) 0.0 else 100 * mdm / tr
            val dx = if (pdi + mdi == 0.0) 0.0 else 100 * abs(pdi - mdi) / (pdi + mdi)
            adx = adx + (dx - adx) / p
            out[i] = adx
        }
        return out
    }

    private fun norm(a: DoubleArray): DoubleArray {
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (v in a) { lo = min(lo, v); hi = max(hi, v) }
        val r = if (hi - lo == 0.0) 1.0 else hi - lo
        return DoubleArray(a.size) { (a[it] - lo) / r }
    }

    class Lorentz(val signal: IntArray, val kernel: DoubleArray, val kernelUp: BooleanArray)

    /**
     * k-nächste-Nachbarn mit Lorentz-Abstand über 5 Merkmale (RSI 14, WaveTrend, CCI 20, ADX 20, RSI 9).
     * Lernziel: Richtung des Kurses 4 Kerzen später. Signal bei Richtungswechsel der Vorhersage.
     * Dazu Kernel-Regression (Rational Quadratic, h = 8, r = 8) als Trendlinie.
     */
    fun lorentzian(cs: List<Candle>, k: Int = 8): Lorentz {
        val n = cs.size
        val c = DoubleArray(n) { cs[it].c }
        val sig = IntArray(n)
        val ker = DoubleArray(n); val kerUp = BooleanArray(n)
        if (n < 60) return Lorentz(sig, ker, kerUp)
        val f = arrayOf(norm(rsi(c, 14)), norm(wt(cs, 10, 11)), norm(cci(cs, 20)), norm(adx(cs, 20)), norm(rsi(c, 9)))
        val label = IntArray(n) { if (it + 4 < n) (if (c[it + 4] > c[it]) 1 else if (c[it + 4] < c[it]) -1 else 0) else 0 }
        var lastDir = 0
        val dists = ArrayList<Double>(); val preds = ArrayList<Int>()
        for (i in 50 until n) {
            dists.clear(); preds.clear()
            var lastD = -1.0
            val from = max(0, i - 2000)
            var j = from
            while (j < i - 4) {
                if (j % 4 == 0) {
                    var d = 0.0
                    for (fe in f) d += ln(1 + abs(fe[i] - fe[j]))
                    if (d >= lastD) {
                        lastD = d
                        dists.add(d); preds.add(label[j])
                        if (preds.size > k) {
                            lastD = dists[(k * 3) / 4]
                            dists.removeAt(0); preds.removeAt(0)
                        }
                    }
                }
                j++
            }
            val p = preds.sum()
            val dir = if (p > 0) 1 else if (p < 0) -1 else lastDir
            if (dir != lastDir && lastDir != 0) sig[i] = dir
            lastDir = dir
        }
        // Kernel-Regression
        val h = 8.0; val r = 8.0; val look = 60
        for (i in 0 until n) {
            var cw = 0.0; var ws = 0.0
            for (q in 0..min(i, look)) {
                val w = (1 + (q * q) / (h * h * 2 * r)).pow(-r)
                cw += c[i - q] * w; ws += w
            }
            ker[i] = cw / ws
            kerUp[i] = i > 0 && ker[i] >= ker[i - 1]
        }
        return Lorentz(sig, ker, kerUp)
    }

    fun stdev(a: DoubleArray): Double {
        if (a.isEmpty()) return 0.0
        val m = a.average()
        return sqrt(a.sumOf { (it - m) * (it - m) } / a.size)
    }
}
