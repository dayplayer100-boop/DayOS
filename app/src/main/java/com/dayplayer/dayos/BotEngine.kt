package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Rechnung der Bot-Konten – identisch mit web/index.html (btRun, botBook, btStats), damit Handy, Tablet und PC dasselbe Ergebnis zeigen.
 * Bewusst ohne Android-Klassen, damit es als normaler JVM-Test läuft. Nur Simulation, keine echten Orders.
 */
object BotEngine {
    class Opt(val crv: Double, val minSc: Int, val be: Boolean, val tp1: Boolean, val maker: Double, val taker: Double, val per: Long)
    class Trade(val long: Boolean, val e: Double, val sl: Double, val tp: Double, val t0: Long, val t: Long, val exit: Double, val reason: String, val r: Double, val key: String = "", val sc: Int = 0) {
        var risk = 0.0; var pnl = 0.0; var bal = 0.0
    }
    class Open(val long: Boolean, val e: Double, val t0: Long, val key: String, val sl: Double, val tp: Double, val sc: Int, val beOn: Boolean)
    class Run(val trades: List<Trade>, val open: Open?)

    private class Ps(val p: Plan.Res, val fx: Double, val i0: Int) { var sl = p.sl; var part = false; var beOn = false }

    /**
     * Limit-Order am Plan-Einstieg ab der Kerze nach dem Signal; Stop, Breakeven, TP1 und Ziel wie im Demo-Konto.
     * Stop und Ziel in derselben Kerze → Stop zählt. Dieselbe Zone wird nicht zweimal gehandelt. Ergebnis in R inkl. Gebühren.
     */
    fun run(k: List<Candle>, o: Opt, key: String = ""): Run {
        val plans = Plan.series(k, o.crv, o.minSc, o.per)
        val out = ArrayList<Trade>(); val used = HashSet<Pair<Double, Double>>()
        val fm = o.maker / 100; val ft = o.taker / 100
        var pend: Plan.Res? = null; var ps: Ps? = null
        fun close(s: Ps, i: Int, x: Double, why: String, fee: Double) {
            val d = if (s.p.long) 1 else -1; val rem = if (s.part) .5 else 1.0; val r1 = s.p.r
            var r = rem * (x - s.fx) * d / r1 + (if (s.part) .5 * (s.p.t1 - s.fx) * d / r1 else 0.0)
            r -= (s.fx * fm + (if (s.part) .5 * s.p.t1 * fm else 0.0) + rem * x * fee) / r1
            out.add(Trade(s.p.long, s.fx, s.p.sl, s.p.tp, k[s.i0].t, k[i].t, x, why, r, key, s.p.sc)); ps = null
        }
        for (i in 1 until k.size) {
            val c = k[i]; val s = ps; val q = pend
            if (s != null) {
                val l = s.p.long
                if (if (l) c.l <= s.sl else c.h >= s.sl) close(s, i, if (l) min(s.sl, c.o) else max(s.sl, c.o), if (s.beOn) "Breakeven" else "Stop-Loss", ft)
                else {
                    if (o.tp1 && !s.part && (if (l) c.h >= s.p.t1 else c.l <= s.p.t1)) s.part = true
                    if (if (l) c.h >= s.p.tp else c.l <= s.p.tp) close(s, i, s.p.tp, "Ziel", fm)
                    else if (o.be && !s.beOn && (if (l) c.h >= s.p.be else c.l <= s.p.be)) { s.beOn = true; s.sl = s.fx }
                }
            } else if (q != null) {
                val l = q.long
                if (if (l) c.l <= q.e else c.h >= q.e) {
                    val n = Ps(q, if (l) min(c.o, q.e) else max(c.o, q.e), i); ps = n; used.add(q.e to q.sl); pend = null
                    if (if (l) c.l <= n.sl else c.h >= n.sl) close(n, i, if (l) min(n.sl, n.fx) else max(n.sl, n.fx), "Stop-Loss", ft)
                }
            }
            if (ps == null) pend = plans[i]?.takeIf { (it.e to it.sl) !in used }
        }
        return Run(out, ps?.let { Open(it.p.long, it.fx, k[it.i0].t, key, it.p.sl, it.p.tp, it.p.sc, it.beOn) })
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
