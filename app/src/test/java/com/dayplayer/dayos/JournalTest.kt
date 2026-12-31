package com.dayplayer.dayos

import org.junit.Assert.assertEquals
import org.junit.Test

class JournalTest {
    private val day = 86_400_000L
    private fun e() = Journal.E(1, 0, "BTC", true, 100.0, 95.0, 115.0, 0.0, true, 0, mutableSetOf(), "")
    private fun k(i: Int, h: Double, l: Double) = Candle(i * 300_000L, l, h, l, h, 1.0)
    @Test fun ergebnis() {
        assertEquals(0, Journal.judge(e(), listOf(k(0, 110.0, 105.0)), day))               // Einstieg noch nicht erreicht: bleibt offen
        assertEquals(3, Journal.judge(e(), listOf(k(0, 110.0, 105.0)), 8 * day))
        assertEquals(0, Journal.judge(e(), listOf(k(0, 101.0, 99.0)), 8 * day))
        assertEquals(1, Journal.judge(e(), listOf(k(0, 101.0, 99.0), k(1, 116.0, 110.0)), day))
        assertEquals(-1, Journal.judge(e(), listOf(k(0, 101.0, 99.0), k(1, 116.0, 94.0)), day))
    }
}
