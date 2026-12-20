package com.dayplayer.dayos

import com.dayplayer.dayos.DemoEngine.Acc
import com.dayplayer.dayos.DemoEngine.Bar
import com.dayplayer.dayos.DemoEngine.Mgmt
import com.dayplayer.dayos.DemoEngine.Pos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoEngineTest {
    private val M = 60_000L
    private val E = 1e-9

    /** Konto ohne Gebühren, damit R exakt bleibt. */
    private fun acc() = Acc(1000.0, 1000.0, taker = 0.0, maker = 0.0)

    /** margin 100 × lev 10 / entry 100 → qty 10; 1R = 10 $. */
    private fun pos(a: Acc, long: Boolean = true, entry: Double = 100.0, sl: Double = 99.0, tp: Double = 103.0,
                    open: Boolean = true, mg: List<Mgmt> = emptyList()): Pos {
        val p = Pos(1, "Binance", "BTCUSDT", long, 100.0, 10.0, entry, sl, tp, Math.abs(entry - sl) * 10, open, 0)
        p.mg.addAll(mg); a.pos.add(p); return p
    }

    private fun bars(vararg c: DoubleArray) = c.mapIndexed { i, x -> Bar(Candle(i * M, x[0], x[1], x[2], x[3], 1.0), M, true) }
    private fun ohlc(o: Double, h: Double, l: Double, c: Double) = doubleArrayOf(o, h, l, c)
    private fun std() = listOf(Mgmt(1.0, 0), Mgmt(2.0, 1, 50), Mgmt(3.0, 2))

    @Test fun slAndTpInSameBar_stopWins() {
        val a = acc(); val p = pos(a)
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 104.0, 98.0, 100.0)))!!
        assertEquals("Stop-Loss", d.reason); assertEquals(-1.0, d.r, E); assertEquals(-1, d.status)
    }

    @Test fun breakevenAt1R_thenReturn_closesAtEntry() {
        val a = acc(); val p = pos(a, mg = listOf(Mgmt(1.0, 0)))
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 101.2, 99.8, 101.0), ohlc(101.0, 101.0, 99.9, 100.0)))!!
        assertEquals("Breakeven", d.reason); assertEquals(0.0, d.pnl, E); assertEquals(2, d.status)
    }

    @Test fun partialAt2R_thenBreakeven_isPlus1R() {
        val a = acc(); val p = pos(a, mg = std())
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 101.2, 99.8, 101.0), ohlc(101.0, 102.1, 100.5, 102.0), ohlc(102.0, 102.0, 99.9, 100.0)))!!
        assertEquals("Breakeven", d.reason); assertEquals(10.0, d.pnl, E); assertEquals(1.0, d.r, E)
        assertEquals(1010.0, a.bal, E); assertTrue(a.pos.isEmpty())
    }

    @Test fun allLevelsInOneBar_endsAsFullTp3R_withPartial() {
        val a = acc(); val p = pos(a, tp = 104.0, mg = std())
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 103.5, 99.5, 103.0)))!!
        // 50 % bei 2R (+10) + Rest bei 3R (5 × 3 = +15) = 25 $ = 2,5R
        assertTrue(d.reason.startsWith("Full TP")); assertEquals(25.0, d.pnl, E); assertEquals(2.5, d.r, E)
    }

    @Test fun levelsBeyondTp_ignored_tpFillsFirst() {
        val a = acc(); val p = pos(a, tp = 102.0, mg = std())
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 103.5, 99.5, 103.0)))!!
        assertEquals("Ziel erreicht", d.reason); assertEquals(20.0, d.pnl, E)
    }

    @Test fun shortPartialAndBreakeven_symmetric() {
        val a = acc(); val p = pos(a, long = false, sl = 101.0, tp = 97.0, mg = std())
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 100.2, 97.9, 98.0), ohlc(98.0, 100.1, 98.0, 100.0)))!!
        assertEquals("Breakeven", d.reason); assertEquals(10.0, d.pnl, E)
    }

    @Test fun gapThroughStop_fillsAtOpen() {
        val a = acc(); val p = pos(a)
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 100.5, 99.5, 100.0), ohlc(98.0, 98.5, 97.5, 98.0)))!!
        assertEquals(98.0, d.exit, E); assertEquals(-2.0, d.r, E)
    }

    @Test fun limitFillBar_highBeforeFillDoesNotHitTp() {
        val a = acc(); val p = pos(a, entry = 100.0, sl = 99.0, tp = 101.0, open = false)
        assertNull(DemoEngine.run(a, p, bars(ohlc(101.5, 101.5, 99.8, 100.5))))
        assertTrue(p.open)
        val d = DemoEngine.run(a, p, listOf(Bar(Candle(M, 100.5, 101.2, 100.4, 101.0, 1.0), M, true)))!!
        assertEquals("Ziel erreicht", d.reason)
    }

    @Test fun limitNotTouched_staysPending() {
        val a = acc(); val p = pos(a, entry = 99.0, sl = 98.0, tp = 102.0, open = false)
        assertNull(DemoEngine.run(a, p, bars(ohlc(100.0, 100.5, 99.5, 100.0)))); assertFalse(p.open)
    }

    @Test fun lossCappedAtMargin() {
        val a = acc(); val p = pos(a, sl = 80.0, tp = 120.0)
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 100.0, 99.0, 99.5), ohlc(50.0, 50.0, 40.0, 45.0)))!!
        assertEquals(-100.0, d.pnl, E)
    }

    @Test fun feesCharged_inAndOut() {
        val a = Acc(1000.0, 1000.0, taker = 0.05, maker = 0.02); val p = pos(a, open = false)
        val d = DemoEngine.run(a, p, bars(ohlc(100.5, 100.5, 99.9, 100.2), ohlc(100.2, 103.2, 100.1, 103.0)))!!
        // Einstieg maker 0,02 % von 1000 $ = 0,2; Ziel maker 0,02 % von 1030 $ = 0,206
        assertEquals(30.0 - 0.2 - 0.206, d.pnl, 1e-6); assertEquals(1000.0 + d.pnl, a.bal, 1e-6)
    }

    @Test fun check_rejectsStopBehindLiquidation_andWrongSides() {
        assertNotNull(DemoEngine.check(true, 100.0, 10.0, 100.0, 89.0, 110.0))   // liq ≈ 90,5
        assertNull(DemoEngine.check(true, 100.0, 10.0, 100.0, 95.0, 110.0))
        assertNotNull(DemoEngine.check(true, 100.0, 10.0, 100.0, 101.0, 110.0))
        assertNotNull(DemoEngine.check(false, 100.0, 10.0, 100.0, 101.0, 102.0))
    }

    @Test fun worseSl_onlyWhenRiskGrows() {
        assertTrue(DemoEngine.worseSl(true, 99.0, 98.0)); assertFalse(DemoEngine.worseSl(true, 99.0, 99.5))
        assertTrue(DemoEngine.worseSl(false, 101.0, 102.0)); assertFalse(DemoEngine.worseSl(false, 101.0, 100.5))
    }

    @Test fun disabledRule_ignored() {
        val a = acc(); val p = pos(a, mg = listOf(Mgmt(1.0, 0, on = false)))
        val d = DemoEngine.run(a, p, bars(ohlc(100.0, 101.2, 99.8, 101.0), ohlc(101.0, 101.0, 98.9, 99.0)))!!
        assertEquals("Stop-Loss", d.reason)
    }
}
