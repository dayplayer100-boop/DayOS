package com.dayplayer.dayos

import kotlin.math.max
import kotlin.math.min

/**
 * Signale für die Bots, frei kombinierbar („sk“, „macd“, „rsi:14,30“ …). Gleiche Liste und Rechnung wie am PC (web SIGS, sigCalc).
 * Jede Kerze nutzt nur Daten bis zu ihrem Schluss. Auslöser = Ereignis (gilt [win] Kerzen lang), Filter = Zustand.
 */
object BotSig {
    class P(val def: Double, val min: Double, val max: Double, val int: Boolean = true)
    /** [kind]: 0 = Auslöser, 1 = Filter mit Richtung, 2 = Filter ohne Richtung. [up] = erster Wert muss kleiner als der zweite sein. */
    class Def(val id: String, val name: String, val info: String, val kind: Int, val ps: List<P> = emptyList(), val up: Boolean = false)
    private fun p(d: Number, a: Number, z: Number, int: Boolean = true) = P(d.toDouble(), a.toDouble(), z.toDouble(), int)

    val ALL = listOf(
        Def("zone", "Zone", "Limit-Order an Order-Block-Zone", 0),
        Def("sk", "SK", "SK-Sequenz berührt GKL 50 (geprüft: Impuls und Volumen passen)", 0, listOf(p(10, 3, 50), p(1, 0, 1))),
        Def("macd", "MACD-Kreuz", "MACD kreuzt Signallinie", 0, listOf(p(12, 2, 200), p(26, 3, 400), p(9, 2, 100)), true),
        Def("rsi", "RSI-Umkehr", "RSI verlässt überverkauft / überkauft", 0, listOf(p(14, 2, 100), p(30, 5, 45))),
        Def("div", "RSI-Divergenz", "Kurs tieferes Tief, RSI höheres Tief (Short umgekehrt)", 0, listOf(p(14, 2, 100))),
        Def("stoch", "Stoch-Kreuz", "Stochastik kreuzt im Extrembereich", 0, listOf(p(14, 2, 100), p(20, 5, 45))),
        Def("ema", "EMA-Kreuz", "schnelle EMA kreuzt langsame", 0, listOf(p(20, 2, 400), p(50, 3, 400)), true),
        Def("st", "Supertrend", "Supertrend dreht", 0, listOf(p(10, 2, 100), p(3, .5, 10, false))),
        Def("bb", "Bollinger-Rücklauf", "Schluss zurück im Band", 0, listOf(p(20, 5, 200), p(2, .5, 5, false))),
        Def("bbout", "Bollinger-Ausbruch", "Schluss außerhalb des Bands", 0, listOf(p(20, 5, 200), p(2, .5, 5, false))),
        Def("break", "Ausbruch", "Schluss über Hoch / unter Tief der letzten Kerzen", 0, listOf(p(20, 3, 300))),
        Def("vwap", "VWAP-Kreuz", "Schluss kreuzt VWAP", 0),
        Def("aio", "AIO Top/Bottom", "AIO-Signal mit mindestens so vielen von 6 Punkten", 0, listOf(p(3, 3, 6))),
        Def("aiow", "AIO-Welle", "AIO-Welle kreuzt ihre Signallinie", 0),
        Def("welle", "Wellenanker", "grüner Punkt = Long, roter = Short; Wert = Mindest-Extrem: 53 = alle Punkte im Chart, 70 = nur große", 0, listOf(p(53, 40, 100))),
        Def("engulf", "Engulfing", "Kerze umschließt die vorige", 0),
        Def("trend", "Trend-EMA", "nur auf der richtigen Seite der EMA", 1, listOf(p(200, 5, 400))),
        Def("emaup", "EMA-Lage", "schnelle EMA über / unter langsamer", 1, listOf(p(20, 2, 400), p(50, 3, 400)), true),
        Def("macdup", "MACD-Lage", "MACD über / unter Signallinie", 1, listOf(p(12, 2, 200), p(26, 3, 400), p(9, 2, 100)), true),
        Def("rsiup", "RSI-Lage", "RSI über / unter 50", 1, listOf(p(14, 2, 100))),
        Def("stup", "Supertrend-Lage", "Supertrend grün / rot", 1, listOf(p(10, 2, 100), p(3, .5, 10, false))),
        Def("vwapup", "VWAP-Lage", "Schluss über / unter VWAP", 1),
        Def("cvd", "CVD", "Kauf- / Verkaufsdruck der letzten Kerzen (geschätzt)", 1, listOf(p(20, 3, 300))),
        Def("obv", "OBV", "OBV über / unter seiner EMA", 1, listOf(p(20, 3, 300))),
        Def("aioup", "AIO-Lage", "AIO-Welle über / unter ihrer Signallinie", 1),
        Def("welleup", "Wellen-Lage", "schnelle Welle über / unter langsamer (Wellenanker)", 1),
        Def("vol", "Volumen", "Volumen über dem Schnitt der letzten 20", 2, listOf(p(1.5, .5, 10, false))),
        Def("adx", "ADX", "Trendstärke über dem Wert", 2, listOf(p(20, 5, 60))))
    private val BY = ALL.associateBy { it.id }
    val DEFAULT = listOf("zone")

    fun def(s: String) = BY[s.substringBefore(':')]
    /** Werte zum Signal, fehlende = Standard; null = ungültig. */
    fun args(s: String): DoubleArray? {
        val d = def(s) ?: return null; val t = if (':' in s) s.substringAfter(':').split(",") else emptyList()
        if (t.size > d.ps.size || ':' in s && t.isEmpty()) return null
        val a = DoubleArray(d.ps.size) { i -> if (i < t.size) { if (!Regex("\\d{1,4}(\\.\\d{1,3})?").matches(t[i])) return null; t[i].toDouble() } else d.ps[i].def }
        for ((i, q) in d.ps.withIndex()) if (!(a[i] >= q.min && a[i] <= q.max) || q.int && a[i] != Math.rint(a[i])) return null
        return if (d.up && a[0] >= a[1]) null else a
    }
    /** Fehlertext oder null. */
    fun check(l: List<String>): String? {
        if (l.isEmpty() || l.size > 6) return "Bitte 1 bis 6 Signale angeben"
        for (s in l) { val d = def(s) ?: return "Unbekanntes Signal: $s"; if (args(s) == null) return "Ungültige Werte bei ${d.id}: $s" }
        if (l.map { it.substringBefore(':') }.toSet().size != l.size) return "Ein Signal ist doppelt"
        return if (l.all { def(it)!!.kind == 2 }) "Nur ${l.joinToString(" + ") { def(it)!!.name }} gibt keine Richtung vor – bitte ein weiteres Signal dazu" else null
    }
    fun name(s: String): String { val d = def(s) ?: return s
        if (d.id == "sk") args(s)?.let { return "SK" + (if (it[0] != 10.0) " ${it[0].toInt()}" else "") + (if (it[1] == 0.0) " alle" else "") }
        return d.name + if (':' in s) " " + s.substringAfter(':').replace(',', '/').replace('.', ',') else "" }
    fun label(l: List<String>) = l.joinToString(" + ") { name(it) }

    /** Kerzen mit Kauf-/Verkaufs-Differenz ([Candle.d]) beider Märkte, für die AIO-Signale. */
    class Flows(val spot: List<Candle>, val fut: List<Candle>)
    private fun bars(x: List<Candle>?): List<Flow.Bar> = x.orEmpty().map { Flow.Bar(it.t, it.c, 0.0, it.d / 2) }
    fun needsFlow(l: List<String>) = l.any { it.startsWith("aio") }

    /** Je Kerze: erlaubte Richtung [ok] (1 = Long, 2 = Short, 3 = beide), frischer Auslöser [ev], bei SK der Stop [sk] (Punkt 0). */
    class Res(val ok: IntArray, val ev: IntArray, val sk: DoubleArray?)

    /** Alle Signale aus [l] zusammen (UND). „zone“ wird hier übersprungen, das macht [Plan]. */
    fun calc(k: List<Candle>, l: List<String>, win: Int, per: Long, flow: Flows? = null): Res {
        val aio: Aio.Result by lazy { Aio.compute(k, bars(flow?.spot), bars(flow?.fut), emptyList(), null, null, null, null) }
        val n = k.size; val ok = IntArray(n) { 3 }; val ev = IntArray(n); var sk: DoubleArray? = null
        val c = DoubleArray(n) { k[it].c }
        for (s in l) {
            val d = def(s) ?: continue; if (d.id == "zone") continue
            val a = args(s) ?: DoubleArray(d.ps.size) { d.ps[it].def }; val m = IntArray(n)
            fun cross(x: DoubleArray, y: DoubleArray) { for (i in 1 until n) m[i] = if (x[i] > y[i] && x[i - 1] <= y[i - 1]) 1 else if (x[i] < y[i] && x[i - 1] >= y[i - 1]) 2 else 0 }
            fun side(x: DoubleArray, y: DoubleArray) { for (i in 0 until n) m[i] = if (x[i] > y[i]) 1 else if (x[i] < y[i]) 2 else 0 }
            when (d.id) {
                "sk" -> { val z = DoubleArray(n); for (t in Sk.compute(k, a[0].toInt(), .4, .618, a[1] == 1.0, true).trades) { m[t.iTrig] = if (t.long) 1 else 2; z[t.iTrig] = t.sl }
                    for (i in 1 until n) if (m[i] == 0) z[i] = z[i - 1]; sk = z }
                "macd" -> Ind.macd(c, a[0].toInt(), a[1].toInt(), a[2].toInt()).let { cross(it[0], it[1]) }
                "macdup" -> Ind.macd(c, a[0].toInt(), a[1].toInt(), a[2].toInt()).let { side(it[0], it[1]) }
                "rsi" -> { val r = Ind.rsi(c, a[0].toInt()); val lo = a[1]; val hi = 100 - lo; for (i in 1 until n) m[i] = if (r[i] > lo && r[i - 1] <= lo) 1 else if (r[i] < hi && r[i - 1] >= hi) 2 else 0 }
                "rsiup" -> side(Ind.rsi(c, a[0].toInt()), DoubleArray(n) { 50.0 })
                "div" -> { val r = Ind.rsi(c, a[0].toInt()); var pl = -1; var ph = -1
                    for (i in 10 until n) { val w = i - 5; var hi = true; var lo = true
                        for (u in w - 5..w + 5) { if (k[u].h > k[w].h) hi = false; if (k[u].l < k[w].l) lo = false }
                        if (lo) { if (pl >= 0 && w - pl <= 60 && k[w].l < k[pl].l && r[w] > r[pl]) m[i] = 1; pl = w }
                        if (hi) { if (ph >= 0 && w - ph <= 60 && k[w].h > k[ph].h && r[w] < r[ph]) m[i] = 2; ph = w } } }
                "stoch" -> { val (x, y) = Ind.stoch(DoubleArray(n) { k[it].h }, DoubleArray(n) { k[it].l }, c, a[0].toInt()); cross(x, y)
                    for (i in 1 until n) if (m[i] == 1 && min(x[i - 1], y[i - 1]) >= a[1] || m[i] == 2 && max(x[i - 1], y[i - 1]) <= 100 - a[1]) m[i] = 0 }
                "ema" -> cross(Ind.ema(c, a[0].toInt()), Ind.ema(c, a[1].toInt()))
                "emaup" -> side(Ind.ema(c, a[0].toInt()), Ind.ema(c, a[1].toInt()))
                "trend" -> side(c, Ind.ema(c, a[0].toInt()))
                "st", "stup" -> { val t = superTrend(k, a[0].toInt(), a[1]); for (i in 1 until n) m[i] = if (d.id == "stup" || t[i] != t[i - 1]) t[i] else 0 }
                "bb", "bbout" -> { val (_, u, o) = Ind.bollinger(c, a[0].toInt(), a[1]); val out = d.id == "bbout"
                    for (i in 1 until n) m[i] = if (out) { if (c[i] > u[i] && c[i - 1] <= u[i - 1]) 1 else if (c[i] < o[i] && c[i - 1] >= o[i - 1]) 2 else 0 }
                        else { if (c[i] > o[i] && c[i - 1] <= o[i - 1]) 1 else if (c[i] < u[i] && c[i - 1] >= u[i - 1]) 2 else 0 } }
                "break" -> { val q = a[0].toInt(); var old = 0
                    for (i in q until n) { var hi = -Double.MAX_VALUE; var lo = Double.MAX_VALUE; for (j in i - q until i) { hi = max(hi, k[j].h); lo = min(lo, k[j].l) }
                        val now = if (c[i] > hi) 1 else if (c[i] < lo) 2 else 0; if (now != old) m[i] = now; old = now } }
                "vwap" -> cross(c, Ind.vwapDev(k, per > 86_400_000L).mid)
                "vwapup" -> side(c, Ind.vwapDev(k, per > 86_400_000L).mid)
                "engulf" -> for (i in 1 until n) { val x = k[i - 1]; val y = k[i]; m[i] = if (x.c < x.o && y.c > y.o && y.c >= x.o && y.o <= x.c) 1 else if (x.c > x.o && y.c < y.o && y.c <= x.o && y.o >= x.c) 2 else 0 }
                "aio" -> for (g in aio.signals) if (g.score >= a[0]) m[g.idx + 3] = if (g.top) 2 else 1
                "aiow" -> for (i in 0 until n) m[i] = if (aio.wvUp[i]) 1 else if (aio.wvDn[i]) 2 else 0
                "aioup" -> side(aio.wave, aio.sig)
                "welle" -> { val (x, y) = Levels.waves(k); for (t in Levels.dots(x, y, a[0])) m[t.i] = if (t.up) 1 else 2 }
                "welleup" -> { val (x, y) = Levels.waves(k); side(x, y) }
                "cvd" -> { val q = a[0].toInt(); val de = DoubleArray(n) { val x = k[it]; val r = x.h - x.l; if (r <= 0) 0.0 else x.v * ((x.c - x.l) - (x.h - x.c)) / r }
                    for (i in 0 until n) { var t = 0.0; for (j in max(0, i - q + 1)..i) t += de[j]; m[i] = if (t > 0) 1 else if (t < 0) 2 else 0 } }
                "obv" -> { val o = DoubleArray(n); for (i in 1 until n) o[i] = o[i - 1] + (if (c[i] > c[i - 1]) k[i].v else if (c[i] < c[i - 1]) -k[i].v else 0.0); side(o, Ind.ema(o, a[0].toInt())) }
                "vol" -> for (i in 20 until n) { var t = 0.0; for (j in i - 20 until i) t += k[j].v; if (k[i].v >= a[0] * t / 20) m[i] = 3 }
                "adx" -> { val x = Ind.adx(k, 14); for (i in 0 until n) if (x[i] >= a[0]) m[i] = 3 }
            }
            if (d.kind == 0) { var dir = 0; var at = 0; for (i in 0 until n) { if (m[i] != 0) { dir = m[i]; at = i; ev[i] = ev[i] or dir }; ok[i] = ok[i] and (if (dir != 0 && i - at < win) dir else 0) } }
            else for (i in 0 until n) ok[i] = ok[i] and m[i]
        }
        return Res(ok, ev, sk)
    }

    /** Richtung je Kerze: 1 = grün, 2 = rot. */
    private fun superTrend(k: List<Candle>, p: Int, f: Double): IntArray {
        val o = IntArray(k.size); var at = 0.0; var lo = 0.0; var hi = 0.0; var d = 1
        for (i in k.indices) {
            val x = k[i]; val tr = if (i == 0) x.h - x.l else maxOf(x.h - x.l, Math.abs(x.h - k[i - 1].c), Math.abs(x.l - k[i - 1].c)); at = if (i == 0) tr else (at * (p - 1) + tr) / p
            val m = (x.h + x.l) / 2; var a = m - f * at; var b = m + f * at
            if (i > 0) { if (k[i - 1].c > lo) a = max(a, lo); if (k[i - 1].c < hi) b = min(b, hi); d = if (d == 2 && x.c > hi) 1 else if (d == 1 && x.c < lo) 2 else d }
            lo = a; hi = b; o[i] = d
        }
        return o
    }
}
