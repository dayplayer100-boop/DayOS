package com.dayplayer.dayos

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Befehle zum Einfügen: gleiche Fälle wie am PC. Fehlerhafte Befehle dürfen nie etwas ändern. */
class BotCmdTest {
    private val def = Bots0
    private val bots = listOf(JSONObject("""{"id":"b1","name":"Bot 1","coins":["Binance:BTC"],"tf":"15m","crv":3,"minSc":3,"be":true,"size":"risk%","riskP":1,"mode":"fwd","fwdFrom":5,"extra":"bleibt"}"""), JSONObject("""{"id":"b2","name":"Zwei","coins":["Binance:ETH"],"tf":"1h","mode":"back"}"""))
    private fun p(s: String) = BotCmd.parse(s, bots, def, 1000L)
    private fun bad(s: String, m: String) { val r = p(s); assertNotNull(s, r.err); assertTrue(r.err!!, m in r.err!!); assertTrue(r.save.isEmpty() && r.del.isEmpty() && r.lines.isEmpty()) }

    @Test fun neuAendernLoeschen() {
        val r = p("Klar!\n```\nDAYOS-BOTS\n{\"do\":[{\"op\":\"new\",\"name\":\"Ruhig\",\"coins\":[\"eth\",\"SOLUSDT\",\"Binance Futures:BTC\"],\"tf\":\"1h\",\"riskP\":0.5},{\"op\":\"edit\",\"bot\":\"bot 1\",\"tf\":\"4h\",\"crv\":2.5},{\"op\":\"del\",\"bot\":\"b2\"}]}\n```")
        assertNull(r.err); assertEquals(3, r.lines.size); assertEquals(listOf("b2"), r.del); assertEquals(2, r.save.size)
        val n = r.save[0]; assertEquals("b1000", n.getString("id")); assertEquals("""["Binance:ETH","Binance:SOL","Binance Futures:BTC"]""", n.getJSONArray("coins").toString()); assertEquals(.5, n.getDouble("riskP"), 0.0); assertEquals(25.0, n.getDouble("brake"), 0.0)
        val e = r.save[1]; assertEquals("4h", e.getString("tf")); assertEquals("bleibt", e.getString("extra")); assertEquals("✎ „Bot 1“: Zeiteinheit 15m → 4h · Ziel 1: 3 → 2,5", r.lines[1])
        assertEquals("15m", bots[0].getString("tf"))        // Original unberührt
    }
    @Test fun alleUndTypografischeAnfuehrungszeichen() {
        val r = p("{„do“:[{„op“:„off“,„bot“:„alle“},{„op“:„restart“,„bot“:„alle“}]}"); assertNull(r.err); assertEquals(2, r.save.size); assertFalse(r.save[0].getBoolean("on")); assertEquals(setOf("b1"), r.restart)
    }
    @Test fun fehlerAendernNichts() {
        bad("hallo", "Kein Befehl"); bad("""{"do":[{"op":"edit","bot":"Bot 1","tf":"4h"}""", "beschädigt"); bad("""{"do":[{"op":"edit","bot":"Bot 9","tf":"4h"}]}""", "gibt es nicht")
        bad("""{"do":[{"op":"del","bot":"b2"},{"op":"edit","bot":"b1","riskP":500}]}""", "zwischen"); bad("""{"do":[{"op":"edit","bot":"b1","hebel":5}]}""", "Unbekannte Einstellung"); bad("""{"do":[{"op":"edit","bot":"b1","tf":"3m"}]}""", "eins davon")
        bad("""{"do":[{"op":"del","bot":"alle"}]}""", "gibt es nicht"); bad("""{"do":[{"op":"edit","bot":"b1","minSc":2.5}]}""", "ganze Zahl"); bad("""{"do":[{"op":"edit","bot":"b1","riskP":"1"}]}""", "Zahl"); bad("""{"do":[{"op":"new","coins":["BTC/../x"]}]}""", "Unbekannter Coin"); bad("""{"do":[{"op":"new"}]}""", "coins fehlen")
    }
    @Test fun beispielAusDerAnleitungIstGueltig() {
        val h = BotCmd.HELP; val a = h.indexOf("DAYOS-BOTS\n"); val s = h.substring(a, h.indexOf("\n]}", a) + 3)
        val r = BotCmd.parse(s, bots + JSONObject("""{"id":"b3","name":"Bot 2","coins":["Binance:BTC"]}"""), def, 1000L); assertNull(r.err); assertEquals(9, r.lines.size)
    }
    @Test fun signaleUndKombinationen() {
        val r = p("""{"do":[{"op":"new","name":"T","coins":["BTC"],"combos":[["sk"],["SK","macd: 5,35,5"],["zone","vol"]]},{"op":"edit","bot":"b1","sigs":["sk","rsi"]}]}""")
        assertNull(r.err); assertEquals(listOf("T · SK", "T · SK + MACD-Kreuz 5/35/5", "T · Zone + Volumen", "Bot 1"), r.save.map { it.getString("name") }); assertEquals("""["sk","macd:5,35,5"]""", r.save[1].getJSONArray("sigs").toString())
        assertEquals("✎ „Bot 1“: Signale Zone → SK + RSI-Umkehr", r.lines[3]); assertEquals(4, r.save.map { it.getString("id") }.toSet().size)
        bad("""{"do":[{"op":"edit","bot":"b1","sigs":["vol"]}]}""", "keine Richtung"); bad("""{"do":[{"op":"edit","bot":"b1","sigs":["foo"]}]}""", "Unbekanntes Signal"); bad("""{"do":[{"op":"edit","bot":"b1","sigs":"sk"}]}""", "Liste")
        bad("""{"do":[{"op":"new","coins":["BTC"],"combos":[]}]}""", "combos"); bad("""{"do":[{"op":"new","coins":["BTC"],"combos":[${List(51) { "[\"sk\"]" }.joinToString(",")}]}]}""", "Höchstens 50")
    }
    companion object { val Bots0 = mapOf<String, Any>("start" to 1000.0, "taker" to .05, "maker" to .02, "crv" to 3.0, "minSc" to 3.0, "margin" to 100.0, "lev" to 10.0, "risk$" to 10.0, "riskP" to 1.0, "backDays" to 90.0, "fwdDays" to 35.0, "brake" to 25.0, "tf" to "15m", "mode" to "back", "size" to "risk%", "be" to true, "tp1" to false, "on" to true, "side" to "both", "stop" to "auto", "win" to 3.0, "slX" to 1.5, "sigs" to BotSig.DEFAULT) }
}
