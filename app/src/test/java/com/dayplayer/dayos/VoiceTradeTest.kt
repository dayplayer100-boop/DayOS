package com.dayplayer.dayos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VoiceTradeTest {
    private val now = java.time.Instant.parse("2026-12-22T09:00:00Z").toEpochMilli()
    private val id = "1AbCdEfGhIjKlMnOp"
    private fun p(s: String) = VoiceTrade.parse(id, s, now)
    private fun bad(s: String, part: String) { try { p(s) } catch (e: VoiceTrade.Bad) { assertTrue(e.message, part in e.message!!); return }; fail("angenommen: $s") }

    @Test fun kurzUndLang() {
        val a = p("TRADE 2026-12-22T08:30Z LONG btc SL=94000")
        assertTrue(a.long); assertEquals("BTC", a.coin); assertEquals("Binance", a.ex); assertNull(a.tp); assertNull(a.size); assertNull(a.rules)
        val b = p("TRADE 2026-12-22T09:30+01:00 SHORT ETH LIMIT=3000,5 SL=3100 TP=2700 RISIKO=1% H=5 TF=15m EX=binance_futures REGEL=ja.txt")
        assertEquals(a.t, b.t); assertEquals(3000.5, b.limit!!, 1e-9); assertEquals(2, b.unit); assertEquals(1.0, b.size!!, 1e-9); assertEquals("Binance Futures", b.ex); assertEquals(true, b.rules)
        assertEquals(1, p("TRADE 2026-12-22T08:30Z LONG BTC SL=1 M=10%").unit)
    }
    @Test fun gleicheDateiGleicheId() {
        val s = "TRADE 2026-12-22T08:30Z LONG BTC SL=94000"
        assertEquals(p(s).id, p(s).id); assertTrue(p(s).id != VoiceTrade.parse(id + "x", s, now).id); assertTrue(p(s).id - p(s).t in 0 until 60_000)
    }
    @Test fun fehler() {
        bad("TRADE 2026-12-22T08:30Z LONG BTC TP=5", "SL"); bad("TRADE gestern LONG BTC SL=5", "Zeit"); bad("TRADE 2026-12-22T10:00Z LONG BTC SL=5", "Zukunft")
        bad("TRADE 2026-12-22T08:30Z LONG BTC SL=5 H=50", "Hebel"); bad("TRADE 2026-12-22T08:30Z LONG BTC SL=5 X=6", "XT"); bad("TRADE 2026-12-22T08:30Z LONG BTC SL=-5", "SL")
        bad("TRADE 2026-12-22T08:30Z LONG BTC SL=5 FOO=1", "Unbekannt"); bad("TRADE 2026-12-22T08:30Z LONG BTC SL=5 E=6 LIMIT=6", "LIMIT")
    }
    @Test fun dreiZuEins() {
        val o = p("TRADE 2026-12-22T08:30Z SHORT BTC SL=45650 TP=45043")
        val a = VoiceTrade.plan(o, 45350.0, 3.0); assertTrue(!a.ok); assertEquals(1.02, a.crv, 0.01); assertEquals(44450.0, a.tp3, 1e-6)
        assertTrue(VoiceTrade.plan(o, 45500.0, 3.0).ok)
        assertTrue(VoiceTrade.plan(p("TRADE 2026-12-22T08:30Z LONG BTC SL=94000"), 95000.0, 3.0).ok)
        val l = VoiceTrade.plan(p("TRADE 2026-12-22T08:30Z LONG BTC LIMIT=94500 SL=94000 TP=96000"), 95000.0, 3.0)
        assertTrue(l.wait); assertEquals(94500.0, l.entry, 1e-9); assertTrue(l.ok)
    }
    @Test fun ordnerAnsicht() {
        val h = """<div class="flip-entry" id="entry-$id"><a href="https://drive.google.com/file/d/$id/view?usp=drive_web" target="_blank"><div><img src="x"/></div><div class="flip-entry-title">TRADE 2026-12-22T08:30Z LONG BTC SL=94000</div></a></div>
            <a href="https://drive.google.com/drive/folders/1ZZZZZZZZZZZZ"><div>Ordner</div></a>"""
        assertEquals(mapOf(id to "TRADE 2026-12-22T08:30Z LONG BTC SL=94000"), VoiceTrade.files(h))
    }
    @Test fun ordnerLink() {
        assertEquals("1lnEm6wgouonjG", VoiceTrade.folderId("https://drive.google.com/drive/folders/1lnEm6wgouonjG?usp=sharing"))
        assertEquals("1lnEm6wgouonjG", VoiceTrade.folderId(" 1lnEm6wgouonjG ")); assertNull(VoiceTrade.folderId("hallo"))
    }
}
