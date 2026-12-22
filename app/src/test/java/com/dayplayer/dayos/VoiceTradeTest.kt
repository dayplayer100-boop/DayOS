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
    private fun c(s: String) = VoiceTrade.parseCmd(id, s, now)
    private fun badC(s: String, part: String) { try { c(s) } catch (e: VoiceTrade.Bad) { assertTrue(e.message, part in e.message!!); return }; fail("angenommen: $s") }
    private fun pos(n: Long, coin: String, long: Boolean, e: Double, sl: Double, tp: Double, open: Boolean = true) = DemoEngine.Pos(n, "Binance", coin, long, 10.0, 10.0, e, sl, tp, 1.0, open, 0)

    @Test fun befehle() {
        val z = c("BEFEHL 2026-12-22T08:30Z ZU BTC SHORT TEIL=50%"); assertTrue(z.close); assertEquals(false, z.long); assertEquals(50, z.part)
        assertNull(c("BEFEHL 2026-12-22T08:30Z ZU ALLE").coin)
        val a = c("BEFEHL 2026-12-22T08:30Z AENDERN btc SL=BE TP=44000"); assertTrue(a.be); assertNull(a.sl); assertEquals(44000.0, a.tp!!, 1e-9)
        badC("BEFEHL 2026-12-22T08:30Z AENDERN BTC", "fehlt"); badC("BEFEHL 2026-12-22T08:30Z ZU BTC SL=5", "Unbekannte"); badC("BEFEHL 2026-12-22T08:30Z LOESCHE BTC", "Unbekannter")
        badC("BEFEHL 2026-12-22T08:30Z AENDERN ALLE SL=5", "einen Coin"); badC("BEFEHL 2026-12-22T08:30Z ZU BTC TEIL=100%", "TEIL")
    }
    @Test fun welcherTrade() {
        val l = listOf(pos(1, "BTC", false, 45350.0, 45650.0, 44450.0), pos(2, "BTC", true, 45000.0, 44900.0, 45300.0), pos(3, "ETH", true, 3000.0, 2900.0, 3300.0))
        fun ids(s: String) = VoiceTrade.pick(c("BEFEHL 2026-12-22T08:30Z $s"), l).map { it.id }
        assertEquals(listOf(3L), ids("ZU ETH")); assertEquals(listOf(1L), ids("ZU BTC SHORT")); assertEquals(listOf(2L), ids("ZU BTC E=45010")); assertEquals(3, ids("ZU ALLE").size)
        try { ids("ZU BTC"); fail() } catch (e: VoiceTrade.Bad) { assertTrue("Richtung" in e.message!!) }
        try { ids("ZU SOL"); fail() } catch (e: VoiceTrade.Bad) { assertTrue("Kein" in e.message!!) }
    }
    @Test fun aenderungGegenRegel() {
        val p = pos(1, "BTC", false, 45000.0, 45100.0, 44700.0)
        assertTrue(VoiceTrade.breaks(p, 45000.0, 45100.0, 44900.0))      // Ziel näher
        assertTrue(VoiceTrade.breaks(p, 45000.0, 45200.0, 44700.0))      // Stop weiter weg
        assertTrue(!VoiceTrade.breaks(p, 45000.0, 45000.0, 44700.0))     // Breakeven
        assertTrue(!VoiceTrade.breaks(p, 45000.0, 45050.0, 44700.0))     // Stop nachgezogen
        assertTrue(!VoiceTrade.breaks(p, 45000.0, 45100.0, 44500.0))     // Ziel weiter weg
        assertTrue(VoiceTrade.breaks(pos(2, "BTC", true, 45000.0, 44900.0, 45300.0, false), 45200.0, 44900.0, 45300.0))   // Limit verschoben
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
