package com.dayplayer.dayos

import org.junit.Assert.*
import org.junit.Test

/** Sollwerte aus web/index.html (btRun mit sigs): jedes Signal und typische Kombinationen müssen auf Handy und PC gleich handeln. */
class BotSigTest {
    private val k = run {
        var x = 7L; fun r(): Double { x = x * 48271 % 2147483647; return x / 2147483647.0 }
        var c = 50000.0
        (0 until 4000).map { i -> val o = c; c = o * (1 + (r() - .5) * .012 + (if (r() < .06) (r() - .5) * .05 else 0.0)); Candle(1760000400000L + i * 900000L, o, maxOf(o, c) * (1 + r() * .003), minOf(o, c) * (1 - r() * .003), c, 1e6 * (1 + r() * 4)) }
    }
    private fun flow(s: Long): List<Candle> { var x = s; return k.map { x = x * 48271 % 2147483647; it.copy(d = (x / 2147483647.0 - .5) * 1000) } }
    @Test fun gleichWieAmPc() {
        val fl = BotSig.Flows(flow(5), flow(9))
        val l = javaClass.getResource("/botsig.txt")!!.readText().trim().lines(); assertTrue(l.size > 30)
        for (z in l) { val f = z.split("|")
            val r = BotEngine.run(k, BotEngine.Opt(f[5].toDouble(), 1, true, f[6] == "true", .02, .05, 86_400_000L, f[0].split(" "), f[1].toInt(), f[2], f[3], f[4].toDouble(), fl, f[11].toDouble()), "Binance:BTC")
            assertEquals(z, f[7].toInt(), r.trades.size); assertEquals(z, f[8].toDouble(), r.trades.sumOf { it.r }, 1e-6); assertEquals(z, f[9].toInt(), r.trades.count { it.long }); assertEquals(z, f[10].toLong(), r.open?.t0 ?: 0L)
            BotEval.context(k, r.trades); fun sum(n: Int, g: (BotEval.Ctx) -> Double) = assertEquals(z, f[n].toDouble(), r.trades.sumOf { g(it.x!!) }, 1e-5)
            assertEquals(z, f[19].toDouble(), r.trades.sumOf { it.pt / 1e9 }, 1e-3)
            sum(12) { it.m }; sum(13) { if (it.trend) 1.0 else 0.0 }; sum(14) { it.adx }; sum(15) { it.rsi }; sum(16) { it.vol }
            val v = BotEval.of(.07, r.trades, k[0].t, k.last().t); assertEquals(z, f[17].toDouble(), v?.fee ?: 0.0, 1e-9); assertEquals(z, f[18], v?.sec?.joinToString(";") { s -> s.second.joinToString(",") { "${it.st.n}" } } ?: "")
        }
    }
    @Test fun pruefung() {
        assertNull(BotSig.check(listOf("sk", "macd:5,35,5", "vol:1.5"))); assertEquals("SK + RSI-Umkehr 7/25 + Volumen 1,5", BotSig.label(listOf("sk", "rsi:7,25", "vol:1.5")))
        for (s in listOf(listOf(), listOf("vol"), listOf("vol", "adx"), listOf("xyz"), listOf("rsi:1"), listOf("rsi:14,30,5"), listOf("rsi:"), listOf("ema:50,20"), listOf("ema", "ema:9,21"), listOf("macd:12.5"), listOf("rsi:-3"))) assertNotNull("$s", BotSig.check(s))
    }
}
