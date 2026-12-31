package com.dayplayer.dayos

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ChartCacheTest {
    private fun k(i: Int, c: Double = i.toDouble()) = Candle(i * 900_000L, 1.5, 3.0, 1.0, c, 7.25)
    private fun same(a: List<Candle>, b: List<Candle>) = assertEquals(a.map { listOf(it.t, it.o, it.h, it.l, it.c, it.v) }, b.map { listOf(it.t, it.o, it.h, it.l, it.c, it.v) })
    private fun put(d: java.io.File, key: String, l: List<Candle>) { val w = CountDownLatch(1); ChartCache.put(d, key, l) { w.countDown() }; assertTrue(w.await(10, TimeUnit.SECONDS)) }

    @Test fun neustart() {
        val d = Files.createTempDirectory("kc").toFile(); val l = (0 until 1200).map { k(it) }
        put(d, "Binance|BTC|15m", l); put(d, "Binance Futures|BTC|15m", l.take(5)); ChartCache.forget()
        same(l.takeLast(1000), ChartCache.get(d, "Binance|BTC|15m")!!); same(l.take(5), ChartCache.get(d, "Binance Futures|BTC|15m")!!)
        assertNull(ChartCache.get(d, "Binance|ETH|15m"))
        ChartCache.forget(); d.listFiles()!!.forEach { it.writeBytes(byteArrayOf(1, 2, 3)) }; assertNull(ChartCache.get(d, "Binance|BTC|15m"))
    }

    @Test fun begrenzt() {
        val d = Files.createTempDirectory("kc").toFile(); for (i in 0 until 70) put(d, "Binance|C$i|1h", listOf(k(1))); assertEquals(60, d.listFiles()!!.size)
    }

    /** Pause: erst kommt die neueste Kerze (WebSocket), dann die fehlenden → keine Lücke, richtige Reihenfolge. */
    @Test fun luecke() {
        val old = (0..100).map { k(it) }; val (a, n1) = ChartCache.merge(old, listOf(k(108))); assertEquals(1, n1)
        val (b, n2) = ChartCache.merge(a, (100..108).map { k(it, 9.0) }); assertEquals(7, n2)
        assertEquals((0..108).map { it * 900_000L }, b.map { it.t }); assertEquals(9.0, b[100].c, 0.0); assertEquals(99.0, b[99].c, 0.0)
        assertEquals(b.size, ChartCache.merge(b, listOf(k(-1))).first.size)
        assertEquals(11, ChartCache.need(100 * 900_000L, 900_000L, 108 * 900_000L + 5)); assertEquals(3, ChartCache.need(5L, 60_000L, 6L)); assertEquals(1000, ChartCache.need(0L, 60_000L, 1L shl 40))
    }
}
