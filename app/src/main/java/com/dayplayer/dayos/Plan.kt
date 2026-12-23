package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Trade-Plan wie am PC (web planSeries): ohne Blick in die Zukunft, nur abgeschlossene Kerzen.
 * Order-Block erst nach 3 Folgekerzen bestätigt, entwertet durch Schlusskurs; Swings nach 5 Kerzen;
 * Volumenprofil der letzten 150 Kerzen (40 Stufen); VWAP ±1/2σ mit Tages- (bzw. Wochen-)Reset; Liq-Level an Swings.
 * Score 1–4: Zone + HVN + VWAP-Band + Liq-Level.
 */
object Plan {
    class Res(val long: Boolean, val e: Double, val sl: Double, val r: Double, val sc: Int, val be: Double, val t1: Double, val tp: Double, val zi: Int)
    private class Z(val idx: Int, val lo: Double, val hi: Double, val bull: Boolean)

    /** Plan zur letzten Kerze von [k] (Aufrufer gibt nur abgeschlossene Kerzen). per = Reset-Periode des VWAP in ms. */
    fun last(k: List<Candle>, crv: Double, minSc: Int, per: Long): Res? = series(k, crv, minSc, per, k.size - 1).lastOrNull()

    /** Plan zu jeder Kerze ab Index [from] (davor null). Für Kerze i zählen nur Kerzen bis i – Grundlage für den Bot-Backtest. */
    fun series(k: List<Candle>, crv: Double, minSc: Int, per: Long, from: Int = 0): Array<Res?> {
        val n = k.size
        val out = arrayOfNulls<Res>(n)
        if (n < 30) return out
        val at = DoubleArray(n)
        for (i in 0 until n) {
            val c = k[i]
            val tr = if (i == 0) c.h - c.l else maxOf(c.h - c.l, abs(c.h - k[i - 1].c), abs(c.l - k[i - 1].c))
            at[i] = if (i == 0) tr else (at[i - 1] * 13 + tr) / 14
        }
        var bu = ArrayList<Z>(); var be = ArrayList<Z>()
        val sh = ArrayList<Double>(); val sl_ = ArrayList<Double>()
        var pv = 0.0; var vv = 0.0; var p2 = 0.0; var cur = Long.MIN_VALUE
        var m = 0.0; var sd = 0.0
        for (i in 0 until n) {
            val c = k[i]
            val d = Math.floorDiv(c.t + 4 * 86_400_000L, per)
            if (d != cur) { cur = d; pv = 0.0; vv = 0.0; p2 = 0.0 }
            val tp = (c.h + c.l + c.c) / 3
            pv += tp * c.v; vv += c.v; p2 += tp * tp * c.v
            m = if (vv > 0) pv / vv else tp
            sd = if (vv > 0) sqrt(max(0.0, p2 / vv - m * m)) else 0.0
            bu = bu.filterTo(ArrayList()) { c.c >= it.lo }
            be = be.filterTo(ArrayList()) { c.c <= it.hi }
            val j = i - 3
            if (j >= 14) {
                val q = k[j]
                var hc = -Double.MAX_VALUE; var lc = Double.MAX_VALUE
                for (u in j + 1..i) { hc = max(hc, k[u].c); lc = min(lc, k[u].c) }
                if (q.c < q.o && hc - q.h > 1.5 * at[j] && lc >= q.l) bu.add(Z(j, q.l, q.h, true))
                else if (q.c > q.o && q.l - lc > 1.5 * at[j] && hc <= q.h) be.add(Z(j, q.l, q.h, false))
            }
            val w = i - 5
            if (w >= 5) {
                var hi = true; var lo = true
                for (u in w - 5..w + 5) { if (k[u].h > k[w].h) hi = false; if (k[u].l < k[w].l) lo = false }
                if (hi) sh.add(k[w].h); if (lo) sl_.add(k[w].l)
            }
            if (i >= from && i >= 29 && (bu.isNotEmpty() || be.isNotEmpty())) out[i] = at(k, i, at[i], m, sd, bu, be, sh, sl_, crv, minSc)
        }
        return out
    }

    private fun at(k: List<Candle>, i: Int, atr: Double, m: Double, sd: Double, bu: List<Z>, be: List<Z>, sh: List<Double>, sl_: List<Double>, crv: Double, minSc: Int): Res? {
        val a = max(0, i - 150 + 1)
        var mn = Double.MAX_VALUE; var mx = -Double.MAX_VALUE
        for (u in a..i) { mn = min(mn, k[u].l); mx = max(mx, k[u].h) }
        val hvn = ArrayList<Double>(); val bn = 40
        if (mx > mn) {
            val pr = DoubleArray(bn)
            for (u in a..i) {
                val c = k[u]
                val b0 = floor((c.l - mn) / (mx - mn) * bn).toInt().coerceIn(0, bn - 1)
                val b1 = floor((c.h - mn) / (mx - mn) * bn).toInt().coerceIn(0, bn - 1)
                val v = c.v / (b1 - b0 + 1)
                for (b in b0..b1) pr[b] += v
            }
            val mean = pr.sum() / bn
            for (b in 0 until bn) if (pr[b] > 1.3 * mean && (b == 0 || pr[b] >= pr[b - 1]) && (b == bn - 1 || pr[b] >= pr[b + 1])) hvn.add(mn + (b + .5) * (mx - mn) / bn)
        }
        val liq = sh.takeLast(2).flatMap { listOf(it * 1.04, it * 1.02) } + sl_.takeLast(2).flatMap { listOf(it * .96, it * .98) }
        val bands = listOf(m, m + sd, m - sd, m + 2 * sd, m - 2 * sd)
        fun score(z: Z): Int {
            val pd = (z.hi - z.lo) * .25; val lo = z.lo - pd; val hi = z.hi + pd
            fun inZ(v: Double) = v in lo..hi
            return 1 + (if (hvn.any(::inZ)) 1 else 0) + (if (bands.any(::inZ)) 1 else 0) + (if (liq.any(::inZ)) 1 else 0)
        }
        val last = k[i].c
        var best: Z? = null; var bd = Double.MAX_VALUE; var bs = 0
        for (z in bu.takeLast(3) + be.takeLast(3)) {
            val dd = if (z.bull && z.hi < last) last - z.hi else if (!z.bull && z.lo > last) z.lo - last else continue
            if (dd >= bd) continue
            val sc = score(z); if (sc < minSc) continue
            bd = dd; best = z; bs = sc
        }
        val z = best ?: return null
        val long = z.bull
        val e = if (long) z.hi else z.lo
        val sl = if (long) z.lo - .25 * atr else z.hi + .25 * atr
        val r = abs(e - sl)
        if (!(r > 0)) return null
        val dr = if (long) 1 else -1
        return Res(long, e, sl, r, bs, e + dr * r * crv / 3, e + dr * r * crv * 2 / 3, e + dr * r * crv, z.idx)
    }
}
