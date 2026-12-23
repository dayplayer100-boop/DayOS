package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Rechnung der Bot-Konten – identisch mit web/index.html (btRun, botBook, btStats), damit Handy, Tablet und PC dasselbe Ergebnis zeigen.
 * Bewusst ohne Android-Klassen, damit es als normaler JVM-Test läuft. Nur Simulation, keine echten Orders.
 */
object BotEngine {
    class Opt(val crv: Double, val minSc: Int, val be: Boolean, val tp1: Boolean, val maker: Double, val taker: Double, val per: Long,
        val sigs: List<String> = BotSig.DEFAULT, val win: Int = 3, val side: String = "both", val stop: String = "auto", val slX: Double = 1.5, val flow: BotSig.Flows? = null, val tp1R: Double = 0.0)
    class Trade(val long: Boolean, val e: Double, val sl: Double, val tp: Double, val t0: Long, val t: Long, val exit: Double, val reason: String, val r: Double, val key: String = "", val sc: Int = 0) {
        var risk = 0.0; var pnl = 0.0; var bal = 0.0; var x: BotEval.Ctx? = null; var t1 = 0.0; var pt = 0L
    }
    class Open(val long: Boolean, val e: Double, val t0: Long, val key: String, val sl: Double, val tp: Double, val sc: Int, val beOn: Boolean, val t1: Double = 0.0, val pt: Long = 0L)
    class Run(val trades: List<Trade>, val open: Open?)

    private class Ps(val p: Plan.Res, val fx: Double, val i0: Int, val fe: Double, val t1: Double) { var sl = p.sl; var part = false; var beOn = false; var pt = 0L }

    /** Markt-Signale: Richtung und Stop je Kerze; Einstieg zum Eröffnungskurs der nächsten. Gleiche Lage zählt einmal, bis sie neu entsteht oder ein Auslöser neu feuert. */
    private class Mk(val long: Boolean, val sl: Double)
    private fun markets(k: List<Candle>, o: Opt, g: BotSig.Res): Array<Mk?> {
        val out = arrayOfNulls<Mk>(k.size); var at = 0.0
        for (i in k.indices) {
            val c = k[i]; val tr = if (i == 0) c.h - c.l else maxOf(c.h - c.l, abs(c.h - k[i - 1].c), abs(c.l - k[i - 1].c)); at = if (i == 0) tr else (at * 13 + tr) / 14
            if (i < 29) continue
            for (d in 1..2) {
                if (g.ok[i] and d == 0 || g.ok[i - 1] and d != 0 && g.ev[i] and d == 0 || o.side == (if (d == 1) "short" else "long")) continue
                val l = d == 1; val z = g.sk
                out[i] = Mk(l, if (o.stop == "auto" && z != null) z[i] else if (o.stop == "swing") { var x = if (l) c.l else c.h; for (j in i - 9..i) x = if (l) min(x, k[j].l) else max(x, k[j].h); if (l) x - .25 * at else x + .25 * at }
                    else if (l) c.c - o.slX * at else c.c + o.slX * at)
            }
        }
        return out
    }

    /**
     * Mit „zone“: Limit-Order am Plan-Einstieg, weitere Signale filtern. Ohne: Markt-Einstieg, sobald alle Signale passen ([markets]).
     * Limit-Order am Plan-Einstieg ab der Kerze nach dem Signal; Stop, Breakeven, TP1 und Ziel wie im Demo-Konto.
     * Stop und Ziel in derselben Kerze → Stop zählt. Dieselbe Zone wird nicht zweimal gehandelt. Ergebnis in R inkl. Gebühren.
     */
    fun run(k: List<Candle>, o: Opt, key: String = ""): Run {
        val zone = "zone" in o.sigs; val plans = if (zone) Plan.series(k, o.crv, o.minSc, o.per) else null
        val g = if (o.sigs.any { it != "zone" }) BotSig.calc(k, o.sigs, o.win, o.per, o.flow) else null
        val mk = if (!zone && g != null) markets(k, o, g) else null
        fun fits(p: Plan.Res, i: Int) = o.side != (if (p.long) "short" else "long") && (g == null || g.ok[i] and (if (p.long) 1 else 2) != 0)
        val out = ArrayList<Trade>(); val used = HashSet<Pair<Double, Double>>()
        val fm = o.maker / 100; val ft = o.taker / 100
        // Teilgewinn bei fester R-Zahl; mit be geht der Stop dann (statt ab ⅓ des Ziels) auf Einstieg
        val fr = if (o.tp1 && o.tp1R > 0) min(o.tp1R, o.crv) else 0.0; fun t1(p: Plan.Res) = if (fr > 0) p.e + (if (p.long) 1 else -1) * p.r * fr else p.t1
        var pend: Plan.Res? = null; var ps: Ps? = null
        fun close(s: Ps, i: Int, x: Double, why: String, fee: Double) {
            val d = if (s.p.long) 1 else -1; val rem = if (s.part) .5 else 1.0; val r1 = s.p.r
            var r = rem * (x - s.fx) * d / r1 + (if (s.part) .5 * (s.t1 - s.fx) * d / r1 else 0.0)
            r -= (s.fx * s.fe + (if (s.part) .5 * s.t1 * fm else 0.0) + rem * x * fee) / r1
            out.add(Trade(s.p.long, s.fx, s.p.sl, s.p.tp, k[s.i0].t, k[i].t, x, why, r, key, s.p.sc).also { it.t1 = s.t1; it.pt = s.pt }); ps = null
        }
        for (i in 1 until k.size) {
            val c = k[i]; val q = pend; val m = mk?.get(i - 1)
            if (ps == null && m != null) {
                val d = if (m.long) 1 else -1; val fx = c.o; val r = (fx - m.sl) * d
                if (r >= fx * .0005) ps = Plan.Res(m.long, fx, m.sl, r, 0, fx + d * r * o.crv / 3, fx + d * r * o.crv * 2 / 3, fx + d * r * o.crv, i).let { Ps(it, fx, i, ft, t1(it)) }
            }
            val s = ps
            if (s != null) {
                val l = s.p.long
                if (if (l) c.l <= s.sl else c.h >= s.sl) close(s, i, if (l) min(s.sl, c.o) else max(s.sl, c.o), if (s.beOn) (if (s.part) "Teilgewinn" else "Breakeven") else "Stop-Loss", ft)
                else {
                    if (o.tp1 && !s.part && (if (l) c.h >= s.t1 else c.l <= s.t1)) { s.part = true; s.pt = c.t }
                    if (if (l) c.h >= s.p.tp else c.l <= s.p.tp) close(s, i, s.p.tp, "Ziel", fm)
                    else if (o.be && !s.beOn && (if (fr > 0) s.part else if (l) c.h >= s.p.be else c.l <= s.p.be)) { s.beOn = true; s.sl = s.fx }
                }
            } else if (q != null) {
                val l = q.long
                if (if (l) c.l <= q.e else c.h >= q.e) {
                    val n = Ps(q, if (l) min(c.o, q.e) else max(c.o, q.e), i, fm, t1(q)); ps = n; used.add(q.e to q.sl); pend = null
                    if (if (l) c.l <= n.sl else c.h >= n.sl) close(n, i, if (l) min(n.sl, n.fx) else max(n.sl, n.fx), "Stop-Loss", ft)
                }
            }
            if (ps == null) pend = plans?.get(i)?.takeIf { (it.e to it.sl) !in used && fits(it, i) }
        }
        return Run(out, ps?.let { Open(it.p.long, it.fx, k[it.i0].t, key, it.p.sl, it.p.tp, it.p.sc, it.beOn, it.t1, it.pt) })
    }

    class Size(val rule: String, val riskP: Double, val riskUsd: Double, val margin: Double, val lev: Double)
    class Book(val trades: List<Trade>, val bal: Double, val dd: Double, val stopT: Long, val stopDd: Double)

    /** Trades (in R) → Kontoverlauf in $ nach Größen-Regel, mit Notbremse (brake % Rückgang, 0 = aus). */
    fun book(start: Double, z: Size, brake: Double, trades: List<Trade>): Book {
        var bal = start; var pk = bal; var dd = 0.0; val out = ArrayList<Trade>()
        for (t in trades.sortedBy { it.t }) {
            t.risk = when (z.rule) {
                "risk$" -> z.riskUsd
                "margin" -> z.margin * (if (z.lev > 0) z.lev else 1.0) * abs(t.e - t.sl) / t.e
                "auto" -> bal * .01
                else -> bal * (if (z.riskP != 0.0) z.riskP else 1.0) / 100
            }
            t.pnl = t.r * t.risk; bal += t.pnl; t.bal = bal; out.add(t)
            pk = max(pk, bal); val d = (pk - bal) / pk * 100; dd = max(dd, d)
            if (brake > 0 && d >= brake) return Book(out, bal, dd, t.t, d)
        }
        return Book(out, bal, dd, 0L, 0.0)
    }

    class Stats(val n: Int, val wr: Double, val avg: Double, val pf: Double)
    fun stats(t: List<Trade>): Stats {
        val w = t.filter { it.r > .05 }; val gp = w.sumOf { it.r }; val gl = -t.filter { it.r < -.05 }.sumOf { it.r }; val n = t.size
        return Stats(n, if (n > 0) w.size * 100.0 / n else 0.0, if (n > 0) t.sumOf { it.r } / n else 0.0,
            if (gl > 0) gp / gl else if (gp > 0) Double.POSITIVE_INFINITY else 0.0)
    }
}
