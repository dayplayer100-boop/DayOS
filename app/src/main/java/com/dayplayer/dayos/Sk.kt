package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * SK-Sequenzen wie im AIO (Pine v5.6, Abschnitt ⑯):
 * Impulsive Bewegung 0→A (Swing-Pivots), Einstieg zum Schluss der Kerze, die GKL 50 berührt,
 * nur mit CVD in Trade-Richtung seit A. SL = Punkt 0, Ziel = GKL 50 + X × (A−0).
 * [all] = jede Sequenz melden, auch wenn eine frühere noch läuft (für die Bots).
 * CVD wird aus den Kerzen geschätzt (Schlusskurs-Lage × Volumen).
 */
object Sk {
    class Trade(val long: Boolean, val i0: Int, val p0: Double, val iA: Int, val pA: Double, val iTrig: Int,
                val entry: Double, val sl: Double, val tp: Double, val ok: Boolean) {
        var iEnd = -1; var result = 0   // 1 = Ziel, -1 = Stop, 2 = Zeit abgelaufen
    }
    class Armed(val long: Boolean, val i0: Int, val p0: Double, val iA: Int, val pA: Double, val cvdOk: Boolean, val impOk: Boolean)
    class Res(val trades: List<Trade>, val armedL: Armed?, val armedS: Armed?, val wins: Int, val losses: Int)

    fun compute(c: List<Candle>, len: Int, impMin: Double, tgtR: Double, onlyGood: Boolean, all: Boolean = false): Res {
        val n = c.size
        if (n < len * 2 + 20) return Res(emptyList(), null, null, 0, 0)
        val delta = DoubleArray(n) { i -> val k = c[i]; val r = k.h - k.l; if (r <= 0) 0.0 else k.v * ((k.c - k.l) - (k.h - k.c)) / r }
        val atr = DoubleArray(n)
        for (i in 0 until n) {
            val tr = if (i == 0) c[i].h - c[i].l else max(c[i].h - c[i].l, max(abs(c[i].h - c[i - 1].c), abs(c[i].l - c[i - 1].c)))
            atr[i] = if (i == 0) tr else (atr[i - 1] * 13 + tr) / 14
        }
        fun pivHigh(i: Int): Boolean {
            val p = i - len; if (p - len < 0) return false
            val v = c[p].h
            for (j in p - len until p) if (c[j].h > v) return false
            for (j in p + 1..i) if (c[j].h >= v) return false
            return true
        }
        fun pivLow(i: Int): Boolean {
            val p = i - len; if (p - len < 0) return false
            val v = c[p].l
            for (j in p - len until p) if (c[j].l < v) return false
            for (j in p + 1..i) if (c[j].l <= v) return false
            return true
        }
        fun impOk(p0: Double, pA: Double, bars: Int, i: Int) = bars > 0 && atr[i] > 0 && abs(pA - p0) / atr[i] / bars > impMin

        var skLo = Double.NaN; var skHi = Double.NaN; var skLoB = -1; var skHiB = -1
        var sL0 = 0.0; var sLA = 0.0; var sLAB = 0; var sLImp = 0; var sL0B = 0; var sLCvd = 0.0; var sLArm = false
        var sS0 = 0.0; var sSA = 0.0; var sSAB = 0; var sSImp = 0; var sS0B = 0; var sSCvd = 0.0; var sSArm = false
        var cur: Trade? = null
        val trades = ArrayList<Trade>()
        var wins = 0; var losses = 0

        for (i in 0 until n) {
            val k = c[i]
            if (sLArm) sLCvd += delta[i]
            if (sSArm) sSCvd += delta[i]
            var lowN = Double.MAX_VALUE; var hiN = -Double.MAX_VALUE; var cvdN = 0.0
            for (j in max(0, i - len + 1)..i) { lowN = min(lowN, c[j].l); hiN = max(hiN, c[j].h); cvdN += delta[j] }

            if (pivLow(i)) {
                skLo = c[i - len].l; skLoB = i - len
                if (skHiB in 0 until skLoB && skHi > skLo) {
                    sS0 = skHi; sSA = skLo; sSAB = skLoB; sSImp = skLoB - skHiB; sS0B = skHiB; sSCvd = cvdN
                    sSArm = hiN < sSA + 0.5 * (sS0 - sSA)
                }
            }
            if (pivHigh(i)) {
                skHi = c[i - len].h; skHiB = i - len
                if (skLoB in 0 until skHiB && skHi > skLo) {
                    sL0 = skLo; sLA = skHi; sLAB = skHiB; sLImp = skHiB - skLoB; sL0B = skLoB; sLCvd = cvdN
                    sLArm = lowN > sLA - 0.5 * (sLA - sL0)
                }
            }
            // laufenden Trade prüfen
            cur?.let { t ->
                if (i > t.iTrig) {
                    val hitSL = if (t.long) k.l <= t.sl else k.h >= t.sl
                    val hitTP = if (t.long) k.h >= t.tp else k.l <= t.tp
                    if (hitSL || hitTP || i - t.iTrig > 300) {
                        t.iEnd = i
                        t.result = if (hitTP && !hitSL) 1 else if (hitSL) -1 else 2
                        if (t.ok) { if (t.result == 1) wins++ else if (t.result == -1) losses++ }
                        cur = null
                    }
                }
            }
            // Long-Sequenz
            if (sLArm) {
                if (k.l < sL0) sLArm = false
                else if (k.h > sLA) { sLA = k.h; sLAB = i; sLImp = i - sL0B; sLCvd = 0.0 }
            }
            if (sLArm && sLAB != i) {
                val x = sLA - sL0; val el = sLA - 0.5 * x
                if (k.l <= el) {
                    sLArm = false
                    val q = impOk(sL0, sLA, sLImp, i) && sLCvd > 0
                    if ((all || cur == null) && (q || !onlyGood) && k.c < el + tgtR * x && k.c > sL0) {
                        val t = Trade(true, sL0B, sL0, sLAB, sLA, i, k.c, sL0, el + tgtR * x, q)
                        trades.add(t); cur = t
                    }
                }
            }
            // Short-Sequenz
            if (sSArm) {
                if (k.h > sS0) sSArm = false
                else if (k.l < sSA) { sSA = k.l; sSAB = i; sSImp = i - sS0B; sSCvd = 0.0 }
            }
            if (sSArm && sSAB != i) {
                val x = sS0 - sSA; val es = sSA + 0.5 * x
                if (k.h >= es) {
                    sSArm = false
                    val q = impOk(sS0, sSA, sSImp, i) && sSCvd < 0
                    if ((all || cur == null) && (q || !onlyGood) && k.c > es - tgtR * x && k.c < sS0) {
                        val t = Trade(false, sS0B, sS0, sSAB, sSA, i, k.c, sS0, es - tgtR * x, q)
                        trades.add(t); cur = t
                    }
                }
            }
        }
        val last = n - 1
        val aL = if (sLArm) Armed(true, sL0B, sL0, sLAB, sLA, sLCvd > 0, impOk(sL0, sLA, sLImp, last)) else null
        val aS = if (sSArm) Armed(false, sS0B, sS0, sSAB, sSA, sSCvd < 0, impOk(sS0, sSA, sSImp, last)) else null
        return Res(if (all) trades else trades.takeLast(25), aL, aS, wins, losses)
    }
}
