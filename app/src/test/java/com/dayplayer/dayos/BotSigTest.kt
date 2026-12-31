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
    /** Wellenanker: 53 = genau die Punkte im Chart, kleinere Werte nur zusätzliche; spätere Kerzen ändern alte Punkte nicht; Einstieg erst zur Kerze danach. */
    @Test fun wellenanker() {
        fun ev(n: Int, s: String) = BotSig.calc(k.subList(0, n), listOf(s), 1, 86_400_000L).ev.toList()
        val chart = Levels.wave(k)!!.dots; assertEquals(chart.map { it.i to it.up }, ev(4000, "welle").withIndex().filter { it.value != 0 }.map { it.index to (it.value == 1) })
        assertEquals(chart.filter { it.big }.map { it.i }, ev(4000, "welle:70").withIndex().filter { it.value != 0 }.map { it.index })
        val low = ev(4000, "welle:40"); assertTrue(chart.all { low[it.i] == (if (it.up) 1 else 2) } && low.count { it != 0 } > chart.size)
        for (n in listOf(700, 1501, 2500, 3999)) for (s in listOf("welle:40", "welle:53", "welle:70")) assertEquals(ev(4000, s).take(n), ev(n, s))
        val t = BotEngine.run(k, BotEngine.Opt(2.0, 1, true, false, .02, .05, 86_400_000L, listOf("welle:53"), 1)).trades; val at = k.withIndex().associate { it.value.t to it.index }; val e = ev(4000, "welle:53")
        assertTrue(t.size > 50); for (x in t) { val i = at.getValue(x.t0); assertEquals(if (x.long) 1 else 2, e[i - 1]); assertEquals(k[i].o, x.e, 0.0) }
        assertNull(BotSig.check(listOf("welle:40", "welleup"))); for (s in listOf("welle:39", "welle:101", "welle:53.5", "welleup:5")) assertNotNull(s, BotSig.check(listOf(s)))
    }
    @Test fun pruefung() {
        assertNull(BotSig.check(listOf("sk", "macd:5,35,5", "vol:1.5"))); assertEquals("SK + RSI-Umkehr 7/25 + Volumen 1,5", BotSig.label(listOf("sk", "rsi:7,25", "vol:1.5")))
        for (s in listOf(listOf(), listOf("vol"), listOf("vol", "adx"), listOf("xyz"), listOf("rsi:1"), listOf("rsi:14,30,5"), listOf("rsi:"), listOf("ema:50,20"), listOf("ema", "ema:9,21"), listOf("macd:12.5"), listOf("rsi:-3"))) assertNotNull("$s", BotSig.check(s))
    }
}
