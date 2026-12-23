package com.dayplayer.dayos

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Auswertung eines Bots: welches Ziel wie oft klappt und in welcher Lage er gewinnt oder verliert. Gleiche Rechnung wie am PC (web botCtx, botEval). */
object BotEval {
    /** Lage beim Signal (nur Daten bis zum Schluss der Signalkerze); [m] = bestes Zwischenergebnis in R, bevor der ursprüngliche Stop fiel. */
    class Ctx(val m: Double, val trend: Boolean, val adx: Double, val rsi: Double, val vol: Double)
    class Goal(val r: Double, val hit: Double, val need: Double)
    class Row(val name: String, val st: BotEngine.Stats)
    class Res(val fee: Double, val goal: List<Goal>, val sec: List<Pair<String, List<Row>>>)
    private val GOALS = listOf(.35, .5, .75, 1.0, 1.5, 2.0, 3.0, 4.0, 5.0)

    fun context(k: List<Candle>, ts: List<BotEngine.Trade>) {
        if (ts.isEmpty()) return
        val c = DoubleArray(k.size) { k[it].c }; val e = Ind.ema(c, 200); val ax = Ind.adx(k, 14); val rs = Ind.rsi(c, 14); val ix = HashMap<Long, Int>(); k.forEachIndexed { i, x -> ix[x.t] = i }
        for (t in ts) {
            val i = ix[t.t0] ?: continue; val s = max(0, i - 1); val r = abs(t.e - t.sl); var m = 0.0; var v = 0.0; var n = 0
            for (j in (if (t.sc != 0) i + 1 else i) until min(k.size, i + 3000)) { val x = k[j]; if (if (t.long) x.l <= t.sl else x.h >= t.sl) break; m = max(m, (if (t.long) x.h - t.e else t.e - x.l) / r) }
            for (j in max(0, s - 20) until s) { v += k[j].v; n++ }
            t.x = Ctx(m, (c[s] - e[s]) * (if (t.long) 1 else -1) > 0, ax[s], if (t.long) rs[s] else 100 - rs[s], if (v > 0) k[s].v / (v / n) else 1.0)
        }
    }

    /** [fees] = Summe aus Markt- und Limit-Gebühr in %. */
    fun of(fees: Double, all: List<BotEngine.Trade>, from: Long, to: Long): Res? {
        val ts = all.filter { it.x != null }; if (ts.isEmpty()) return null
        val fee = ts.sumOf { fees / 100 * it.e / abs(it.e - it.sl) } / ts.size
        fun s(t: String, vararg l: Pair<String, (BotEngine.Trade, Ctx) -> Boolean>) = t to l.map { (n, f) -> Row(n, BotEngine.stats(ts.filter { f(it, it.x!!) })) }.filter { it.st.n > 0 }
        fun h(t: BotEngine.Trade) = (t.t0 / 3_600_000 % 24).toInt()
        fun end(t: BotEngine.Trade) = (t.t0 / 86_400_000 % 7).toInt() in 2..3          // 1.1.1970 war ein Donnerstag
        val p = (to - from) / 3.0; fun part(i: Int): (BotEngine.Trade, Ctx) -> Boolean = { t, _ -> Math.floor((t.t0 - from) / p).toInt().coerceIn(0, 2) == i }
        return Res(fee, GOALS.map { g -> Goal(g, ts.count { it.x!!.m >= g } * 100.0 / ts.size, min(100.0, (1 + fee) / (1 + g) * 100)) }, listOf(
            s("Richtung", "Long" to { t, _ -> t.long }, "Short" to { t, _ -> !t.long }),
            s("Coin", *ts.map { it.key }.distinct().sorted().map { k -> k.substringAfter(':') to { t: BotEngine.Trade, _: Ctx -> t.key == k } }.toTypedArray()),
            s("Trend (EMA 200)", "mit Trend" to { _, x -> x.trend }, "gegen Trend" to { _, x -> !x.trend }),
            s("Trendstärke (ADX)", "unter 20" to { _, x -> x.adx < 20 }, "20–30" to { _, x -> x.adx >= 20 && x.adx < 30 }, "über 30" to { _, x -> x.adx >= 30 }),
            s("Volumen der Signalkerze", "unter Schnitt" to { _, x -> x.vol < 1 }, "1–2 × Schnitt" to { _, x -> x.vol >= 1 && x.vol < 2 }, "über 2 ×" to { _, x -> x.vol >= 2 }),
            s("RSI in Trade-Richtung", "unter 40" to { _, x -> x.rsi < 40 }, "40–60" to { _, x -> x.rsi >= 40 && x.rsi < 60 }, "über 60" to { _, x -> x.rsi >= 60 }),
            s("Einstieg (UTC)", "0–8 Uhr" to { t, _ -> h(t) < 8 }, "8–16 Uhr" to { t, _ -> h(t) in 8..15 }, "16–24 Uhr" to { t, _ -> h(t) >= 16 }, "Wochenende" to { t, _ -> end(t) }),
            s("Zeitraum", "1. Drittel" to part(0), "2. Drittel" to part(1), "3. Drittel" to part(2)),
            s("Ausgang", *listOf("Ziel", "Teilgewinn", "Breakeven", "Stop-Loss").map { r -> r to { t: BotEngine.Trade, _: Ctx -> t.reason == r } }.toTypedArray())))
    }

    fun Res.text(): String = String.format(Locale.US, "Auswertung (Gebühren Ø %.2fR je Trade)\nZielkurve: ", fee) + goal.joinToString(" · ") { String.format(Locale.US, "%sR %.0f%% (nötig %.0f%%)", BotCmd.show(it.r).replace(',', '.'), it.hit, it.need) } + "\n" +
        sec.joinToString("\n") { (t, l) -> "$t: " + l.joinToString(" | ") { String.format(Locale.US, "%s %d Trades %.0f%% Ø %+.2fR PF %s", it.name, it.st.n, it.st.wr, it.st.avg, if (it.st.pf.isInfinite()) "∞" else String.format(Locale.US, "%.2f", it.st.pf)) } }
}
