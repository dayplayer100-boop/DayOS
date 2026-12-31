package com.dayplayer.dayos

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Anker (VWAPs ab wichtigen Punkten, EMAs, Zonen), Liquidation Levels, Wellenanker und Volumen-Deckkraft.
 * Gleiche Rechnung wie am PC (web/index.html, Block NEU-IND); LevelsTest vergleicht beide. Ohne Android-Klassen.
 */
object Levels {
    const val DAY = 86_400_000L
    const val WEEK = 7 * DAY
    private const val HOUR = 3_600_000L
    private const val NaN = Double.NaN

    /** Schalter des Ankers; Schlüssel wie im Sync (trading:ak_…). */
    val AK_KEYS = listOf("d", "w", "m", "ath", "atl", "sw", "open", "e50", "e21", "tri", "zones", "vec", "eng", "cvd")
    class AkOpt(val on: Set<String> = AK_KEYS.toSet() - setOf("eng", "cvd"), val c1: Int = 0, val c2: Int = 0) { operator fun contains(k: String) = k in on }
    /** Gröbere Kerzen: Stunde, Tag, Woche. Leer = (noch) nicht geladen. */
    class Src(val h: List<Candle> = emptyList(), val d: List<Candle> = emptyList(), val w: List<Candle> = emptyList())
    class Line(val v: DoubleArray, val brk: BooleanArray)
    class Zone(val i: Int, val a: Double, val b: Double, val up: Boolean)
    class Anker(val vw: Map<String, Line>, val ema: Map<String, DoubleArray>, val hi: List<Int>, val lo: List<Int>, val openI: Int, val openP: Double, val zones: List<Zone>, val eng: List<Pair<Int, Int>>, val cvd: DoubleArray?)

    fun dayS(t: Long) = t - Math.floorMod(t, DAY)
    fun weekS(t: Long): Long { val d = dayS(t); return d - Math.floorMod(d / DAY + 3, 7L) * DAY }
    fun monS(t: Long): Long = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply { timeInMillis = dayS(t); set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis

    /** Umsatz und Preis×Umsatz von a bis zur ersten Chart-Kerze t0 aus gröberen Kerzen (feinste zuerst). null = Verlauf reicht nicht. */
    private fun seed(a: Long, t0: Long, src: List<Pair<List<Candle>, Long>>): DoubleArray? {
        for ((c, iv) in src) {
            if (c.isEmpty() || c[0].t > a) continue
            var p = 0.0; var v = 0.0
            for (k in c) { if (k.t < a || k.t >= t0) continue; val q = k.v * min(1.0, (t0 - k.t).toDouble() / iv); p += (k.h + k.l + k.c) / 3 * q; v += q }
            return doubleArrayOf(p, v)
        }
        return null
    }
    private fun per(K: List<Candle>, st: (Long) -> Long, src: List<Pair<List<Candle>, Long>>): Line {
        val v = DoubleArray(K.size) { NaN }; val b = BooleanArray(K.size); var cur = Long.MIN_VALUE; var p = 0.0; var q = 0.0; var ok = true
        for (i in K.indices) {
            val k = K[i]; val a = st(k.t)
            if (a != cur) { cur = a; p = 0.0; q = 0.0; ok = true; b[i] = true; if (i == 0 && a < k.t) { val s = seed(a, k.t, src); if (s != null) { p = s[0]; q = s[1] } else ok = false } }
            p += (k.h + k.l + k.c) / 3 * k.v; q += k.v; if (ok && q > 0) v[i] = p / q
        }
        return Line(v, b)
    }
    private fun from(K: List<Candle>, a: Long?, src: List<Pair<List<Candle>, Long>>): Line? {
        if (a == null) return null
        val v = DoubleArray(K.size) { NaN }; var p = 0.0; var q = 0.0
        if (a < K[0].t) { val s = seed(a, K[0].t, src) ?: return null; p = s[0]; q = s[1] }
        for (i in K.indices) { val k = K[i]; if (k.t < a) continue; p += (k.h + k.l + k.c) / 3 * k.v; q += k.v; if (q > 0) v[i] = p / q }
        return Line(v, BooleanArray(K.size))
    }
    /** Zeitpunkt des Allzeithochs / -tiefs der Börse: Woche → Tag → Kerze im Chart. */
    private fun ext(K: List<Candle>, A: Src, hi: Boolean): Long? {
        if (A.w.isEmpty()) return null
        fun g(k: Candle) = if (hi) k.h else -k.l
        var t = 0L; var p = -1e300; for (k in A.w) if (g(k) > p) { p = g(k); t = k.t }
        var m = -1e300; var u = 0L; for (k in K) if (g(k) > m) { m = g(k); u = k.t }
        if (m >= p - abs(p) * 1e-9) return u
        var d: Long? = null; var dp = -1e300; for (k in A.d) if (k.t >= t && k.t < t + WEEK && g(k) > dp) { dp = g(k); d = k.t }
        return d ?: t
    }
    /** Swing-Hochs/-Tiefs: höchste/tiefste Kerze mit len Kerzen links und rechts, nur abgeschlossene Kerzen. */
    fun piv(K: List<Candle>, len: Int): Pair<List<Int>, List<Int>> {
        val hi = ArrayList<Int>(); val lo = ArrayList<Int>(); val e = K.size - 1
        for (i in len until e - len) {
            var h = true; var l = true; var j = i - len
            while (j <= i + len && (h || l)) { if (j != i) { if (K[j].h > K[i].h || K[j].h == K[i].h && j < i) h = false; if (K[j].l < K[i].l || K[j].l == K[i].l && j < i) l = false }; j++ }
            if (h) hi.add(i); if (l) lo.add(i)
        }
        return hi to lo
    }
    fun atr(K: List<Candle>): DoubleArray {
        val at = DoubleArray(K.size)
        for (i in K.indices) { val k = K[i]; val tr = if (i > 0) maxOf(k.h - k.l, abs(k.h - K[i - 1].c), abs(k.l - K[i - 1].c)) else k.h - k.l; at[i] = if (i > 0) (at[i - 1] * 13 + tr) / 14 else tr }
        return at
    }
    private fun zones(K: List<Candle>, hi: List<Int>, lo: List<Int>, at: DoubleArray): List<Zone> {
        val out = ArrayList<Zone>()
        for (up in booleanArrayOf(false, true)) {
            var c = 0; val L = if (up) lo else hi; var q = L.size - 1
            while (q >= 0 && c < 3) {
                val i = L[q--]; val k = K[i]; val a: Double; val b: Double
                if (up) { a = k.l; b = max(min(k.o, k.c), k.l + .25 * at[i]) } else { b = k.h; a = min(max(k.o, k.c), k.h - .25 * at[i]) }
                var ok = true; var j = i + 1
                while (j < K.size - 1 && ok) { if (if (up) K[j].c < a else K[j].c > b) ok = false; j++ }
                if (!ok || out.any { it.up == up && it.a < b && it.b > a }) continue
                out.add(Zone(i, a, b, up)); c++
            }
        }
        return out
    }
    fun anker(K: List<Candle>, ms: Long, A: Src, o: AkOpt): Anker? {
        val n = K.size; if (n < 30) return null
        val c = DoubleArray(n) { K[it].c }; val h1 = A.h to HOUR; val d1 = A.d to DAY; val src = listOf(h1, d1, A.w to WEEK); val e = n - 1
        val vw = LinkedHashMap<String, Line>(); val em = LinkedHashMap<String, DoubleArray>()
        if ("d" in o && ms < DAY) vw["d"] = per(K, ::dayS, listOf(h1))
        if ("w" in o && ms < WEEK) vw["w"] = per(K, ::weekS, listOf(h1, d1))
        if ("m" in o && ms < WEEK) vw["m"] = per(K, ::monS, src)
        if ("ath" in o) from(K, ext(K, A, true), src)?.let { vw["ath"] = it }
        if ("atl" in o) from(K, ext(K, A, false), src)?.let { vw["atl"] = it }
        val at = atr(K); val (hi, lo) = piv(K, 10)
        if ("sw" in o) { if (hi.isNotEmpty()) from(K, K[hi.last()].t, src)?.let { vw["sh"] = it }; if (lo.isNotEmpty()) from(K, K[lo.last()].t, src)?.let { vw["sl"] = it } }
        var oi = -1; var op = 0.0
        if ("open" in o && ms < DAY) { val d = dayS(K[e].t); val i = K.indexOfFirst { it.t >= d }; val x = if (K[i].t == d || i > 0) K[i] else A.h.firstOrNull { it.t == d }; if (x != null) { oi = i; op = x.o } }
        if ("e50" in o) em["e50"] = Ind.ema(c, 50); if ("e21" in o && ms <= HOUR) em["e21"] = Ind.ema(c, 21); if (o.c1 > 1) em["c1"] = Ind.ema(c, o.c1); if (o.c2 > 1) em["c2"] = Ind.ema(c, o.c2)
        val eng = ArrayList<Pair<Int, Int>>()
        if ("eng" in o) for (i in 1 until e) { val x = K[i - 1]; val y = K[i]; if (abs(y.c - y.o) < .8 * at[i]) continue
            if (x.c < x.o && y.c > y.o && y.c >= x.o && y.o <= x.c) eng.add(i to 1) else if (x.c > x.o && y.c < y.o && y.c <= x.o && y.o >= x.c) eng.add(i to -1) }
        val cvd = if ("cvd" in o) { var s = 0.0; DoubleArray(n) { val k = K[it]; val r = k.h - k.l; if (r > 0) s += k.v * ((k.c - k.l) - (k.h - k.c)) / r; s } } else null
        return Anker(vw, em, hi, lo, oi, op, if ("zones" in o) zones(K, hi, lo, at) else emptyList(), eng, cvd)
    }

    // ---------- Liquidation Levels ----------
    /** Hebelstufe: Name, Farbe Short-Liq. (über dem Kurs), Farbe Long-Liq. (darunter). */
    class Lev(val id: String, val x: Int, val name: String, val short: Int, val long: Int)
    val LEV = listOf(Lev("h", 100, "Hoch", 0xFFFF3B5C.toInt(), 0xFF00E6A0.toInt()), Lev("m", 50, "Mittel", 0xFFFF8AB5.toInt(), 0xFF7CF5C8.toInt()), Lev("l", 25, "Niedrig", 0xFFF4E4EC.toInt(), 0xFFE6FFF4.toInt()))
    class Liq(val p: Double, val s: Int, var e: Int, val long: Boolean, val t: Int, val a: Double)
    class LiqRes(val all: List<Liq>, val est: Boolean)
    /** Liquidations-Preise nach großen Positions-Zuwächsen (Open Interest; ohne: Kerzen mit sehr viel Volumen). Modell, keine Börsendaten. */
    fun liq(K: List<Candle>, oi: List<Pair<Long, Double>>, on: Set<String>): LiqRes? {
        val n = K.size; if (n < 30) return null
        val iv = K[1].t - K[0].t; val ev = DoubleArray(n); val est = oi.size < 2
        if (est) for (i in 0 until n - 1) ev[i] = K[i].v
        else for (j in 1 until oi.size) { val i = floor((oi[j].first - K[0].t).toDouble() / iv).toInt(); if (i in 0 until n) ev[i] += oi[j].second - oi[j - 1].second }
        val ps = ev.filter { it > 0 }.sorted(); if (ps.isEmpty()) return null
        val thr = ps[min(ps.size - 1, floor(ps.size * .9).toInt())]; val top = ps.last(); val at = atr(K); val all = ArrayList<Liq>(); var act = ArrayList<Liq>()
        for (i in 0 until n) {
            val k = K[i]; val rest = ArrayList<Liq>()
            for (L in act) if (if (L.long) k.l <= L.p else k.h >= L.p) L.e = i else rest.add(L)
            act = rest; if (!(ev[i] > 0 && ev[i] >= thr)) continue
            val tp = (k.h + k.l + k.c) / 3
            LEV.forEachIndexed { t, z -> if (z.id in on) for (long in booleanArrayOf(true, false)) {
                val p = if (long) tp * (1 - 1.0 / z.x + .004) else tp * (1 + 1.0 / z.x - .004)
                if (act.any { it.t == t && it.long == long && abs(it.p - p) < .15 * at[i] }) continue
                val L = Liq(p, i, -1, long, t, ev[i] / top); act.add(L); all.add(L)
            } }
        }
        return LiqRes(all, est)
    }

    // ---------- Wellenanker ----------
    class Dot(val i: Int, val up: Boolean, val big: Boolean)
    class Div(val a: Int, val b: Int, val up: Boolean)
    class Wave(val w1: DoubleArray, val w2: DoubleArray, val mf: DoubleArray, val up: BooleanArray, val dots: List<Dot>, val div: List<Div>)
    /** Punkte: schnelle Welle kreuzt die langsame, während die langsame im Extrem steht (≥ [min] rot, ≤ −[min] grün); groß ab ±70. Chart = 53, Bots wählen 40–100. */
    fun dots(w1: DoubleArray, w2: DoubleArray, min: Double = 53.0): List<Dot> {
        val out = ArrayList<Dot>()
        for (i in 20 until w1.size) { val d = Math.signum(w1[i] - w2[i]); if (d != 0.0 && d != Math.signum(w1[i - 1] - w2[i - 1]) && -d * w2[i] >= min) out.add(Dot(i, d > 0, -d * w2[i] >= 70)) }
        return out
    }
    /** Geldfluss: MFI 14 mit Volumen, um 0 gelegt und mit EMA 5 geglättet; ohne Volumen 0. */
    private fun flow(K: List<Candle>, h: DoubleArray): DoubleArray {
        val f = DoubleArray(K.size) { if (it > 0) Math.signum(h[it] - h[it - 1]) * h[it] * K[it].v else 0.0 }
        return Ind.ema(DoubleArray(K.size) { i -> var u = 0.0; var d = 0.0; for (j in max(0, i - 13)..i) if (f[j] > 0) u += f[j] else d -= f[j]; if (u + d > 0) 160 * (u / (u + d) - .5) else 0.0 }, 5)
    }
    /** Schnelle und langsame Welle (WaveTrend 9/12/3); jeder Wert nutzt nur Kerzen bis zu seiner eigenen. */
    fun waves(K: List<Candle>): Pair<DoubleArray, DoubleArray> {
        val n = K.size
        val h = DoubleArray(n) { (K[it].h + K[it].l + K[it].c) / 3 }; val es = Ind.ema(h, 9); val de = Ind.ema(DoubleArray(n) { abs(h[it] - es[it]) }, 9)
        val w1 = Ind.ema(DoubleArray(n) { if (de[it] > 0) (h[it] - es[it]) / (.015 * de[it]) else 0.0 }, 12)
        return w1 to Ind.sma(w1, 3)
    }
    fun wave(K: List<Candle>): Wave? {
        val n = K.size; if (n < 30) return null
        val h = DoubleArray(n) { (K[it].h + K[it].l + K[it].c) / 3 }; val (w1, w2) = waves(K)
        val mf = flow(K, h)
        val e50 = Ind.ema(DoubleArray(n) { K[it].c }, 50); val dots = dots(w1, w2); val div = ArrayList<Div>()
        var ph = -1; var pl = -1
        for (i in 5 until n - 6) {
            var a = true; var b = true; for (j in i - 5..i + 5) { if (w2[j] > w2[i]) a = false; if (w2[j] < w2[i]) b = false }
            if (a && w2[i] > 0) { if (ph >= 0 && i - ph <= 60 && w2[i] < w2[ph] && K[i].h > K[ph].h) div.add(Div(ph, i, false)); ph = i }
            if (b && w2[i] < 0) { if (pl >= 0 && i - pl <= 60 && w2[i] > w2[pl] && K[i].l < K[pl].l) div.add(Div(pl, i, true)); pl = i }
        }
        return Wave(w1, w2, mf, BooleanArray(n) { K[it].c >= e50[it] }, dots, div)
    }
    /** Richtung aus geschlossenen Kerzen: Welle und EMA 50 einig → 1 Long, −1 Short, 0 offen; null = zu wenig Verlauf. */
    fun waveDir(K: List<Candle>): Int? { val w = (if (K.size >= 60) wave(K) else null) ?: return null; val i = K.size - 1; return if (w.w1[i] > w.w2[i] && w.up[i]) 1 else if (w.w1[i] < w.w2[i] && !w.up[i]) -1 else 0 }
    /** Zeiteinheiten der Ampel: DayOS-Name → Länge in ms. */
    val MTF = linkedMapOf("5m" to 300_000L, "15m" to 900_000L, "1h" to HOUR, "4h" to 4 * HOUR, "1T" to DAY, "1W" to WEEK)
    fun waveSay(m: Map<String, Int?>): Pair<String, Int> {
        val l = MTF.keys.count { m[it] == 1 }; val s = MTF.keys.count { m[it] == -1 }
        return if (MTF.keys.all { m[it] == null }) "lädt …" to 0xFF7F8C9B.toInt() else if (l >= 4) "Long suchen" to 0xFF22C55E.toInt() else if (s >= 4) "Short suchen" to 0xFFFF4D6D.toInt() else "Abwarten" to 0xFFFACC15.toInt()
    }

    /** Deckkraft je Kerze: Volumen gegen den Schnitt der 20 davor. 20 % = sehr wenig, 100 % = sehr viel. Die laufende Kerze wird auf ihre volle Zeit hochgerechnet. */
    fun volA(K: List<Candle>, ms: Long, now: Long): FloatArray {
        val n = K.size; val o = FloatArray(n); var s = 0.0
        for (i in 0 until n) {
            val m = min(i, 20); val av = if (m > 0) s / m else 0.0; var v = K[i].v
            if (i == n - 1) v /= min(1.0, max(.1, (now - K[i].t).toDouble() / ms))
            o[i] = if (m < 5 || av <= 0) 1f else min(1.0, max(.2, .2 + .8 * (v / av - .4) / 1.6)).toFloat()
            s += K[i].v; if (i >= 20) s -= K[i - 20].v
        }
        return o
    }
    /** Vector Candles: Volumen ≥ 150 % (1) / 200 % (2) des Schnitts der letzten 10. */
    fun vecs(K: List<Candle>): IntArray { val v = IntArray(K.size); for (i in 10 until K.size) { var s = 0.0; for (j in i - 10 until i) s += K[j].v; val a = s / 10; v[i] = if (K[i].v >= 2 * a) 2 else if (K[i].v >= 1.5 * a) 1 else 0 }; return v }
}
