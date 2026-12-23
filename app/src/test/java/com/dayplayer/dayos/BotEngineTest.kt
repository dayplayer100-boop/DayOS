package com.dayplayer.dayos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sollwerte stammen aus web/index.html (btRun, botBook, btStats) mit denselben Zufallskerzen: Handy und PC müssen gleich rechnen. */
class BotEngineTest {
    private fun candles(seed: Long, n: Int): List<Candle> {
        var x = seed; fun r(): Double { x = x * 48271 % 2147483647; return x / 2147483647.0 }
        var c = 50000.0
        return (0 until n).map { i ->
            val o = c
            c = o * (1 + (r() - .5) * .012 + (if (r() < .06) (r() - .5) * .05 else 0.0))
            Candle(1760000400000L + i * 900000L, o, maxOf(o, c) * (1 + r() * .003), minOf(o, c) * (1 - r() * .003), c, 1e6 * (1 + r() * 4))
        }
    }

    private fun check(seed: Long, o: BotEngine.Opt, start: Double, z: BotEngine.Size, brake: Double, soll: List<Double>) {
        val r = BotEngine.run(candles(seed, 4000), o); val b = BotEngine.book(start, z, brake, r.trades); val s = BotEngine.stats(b.trades)
        val ist = listOf(r.trades.size.toDouble(), b.trades.size.toDouble(), b.bal, b.dd, b.stopT.toDouble(), s.wr, s.avg, s.pf, r.trades.sumOf { it.r },
            (r.open?.t0 ?: 0L).toDouble(), r.trades.count { it.reason == "Breakeven" || it.reason == "Teilgewinn" }.toDouble(), r.trades.count { it.reason == "Ziel" }.toDouble())
        soll.forEachIndexed { i, v -> assertEquals("Wert $i, Lauf $seed", v, ist[i], 1e-6) }
    }

    @Test fun risikoProzentMitBreakeven() = check(7, BotEngine.Opt(3.0, 2, true, false, .02, .05, 86_400_000L), 1000.0, BotEngine.Size("risk%", 1.0, 0.0, 0.0, 0.0), 0.0,
        listOf(137.0, 137.0, 956.6818956466514, 18.967283510905254, 0.0, 20.437956204379564, -0.020297140289476254, 0.9673661991988085, -2.780708219658247, 0.0, 35.0, 28.0))

    @Test fun festerMarginMitTeilgewinn() = check(11, BotEngine.Opt(2.0, 1, false, true, .02, .05, 86_400_000L), 500.0, BotEngine.Size("margin", 0.0, 0.0, 100.0, 10.0), 0.0,
        listOf(174.0, 174.0, 94.43358021306818, 81.88254956864621, 0.0, 29.310344827586203, -0.3495861590912468, 0.5389129677593152, -60.827991681876945, 1763599500000.0, 0.0, 44.0))

    @Test fun festerVerlustMitNotbremse() = check(23, BotEngine.Opt(4.0, 1, true, true, 0.0, .1, 604_800_000L), 1000.0, BotEngine.Size("risk$", 0.0, 40.0, 0.0, 0.0), 15.0,
        listOf(141.0, 8.0, 843.2359728433618, 15.676402715663823, 1760310900000.0, 12.5, -0.48988758486449463, 0.22616013809250468, -27.894100330294233, 0.0, 40.0, 17.0))

    @Test fun planZurLetztenKerzeWieInDerSerie() {
        val k = candles(7, 1200)
        for (n in 900..1200 step 7) {
            val a = Plan.last(k.subList(0, n), 3.0, 2, 86_400_000L); val b = Plan.series(k, 3.0, 2, 86_400_000L)[n - 1]
            assertTrue((a == null) == (b == null)); if (a != null) { assertEquals(b!!.e, a.e, 0.0); assertEquals(b.sl, a.sl, 0.0); assertEquals(b.sc, a.sc) }
        }
    }
}
