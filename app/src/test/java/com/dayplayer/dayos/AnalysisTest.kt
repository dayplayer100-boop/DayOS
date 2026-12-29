package com.dayplayer.dayos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Auswertung einfügen: das Beispiel gilt, jeder Fehler lehnt alles ab (gleiche Fälle wie am PC). */
class AnalysisTest {
    private val ex = javaClass.getResource("/auswertung.txt")!!.readText().trim()
    private val def = Bots.DEF + mapOf("tf" to "15m", "mode" to "back", "size" to "risk%", "be" to true, "tp1" to false, "on" to true, "side" to "both", "stop" to "auto", "sigs" to BotSig.DEFAULT)
    private fun p(t: String) = Analysis.parse(t) { b -> BotCmd.parse(b, emptyList(), def, 1_766_000_000_000L).err }
    private fun bad(name: String, f: (JSONObject, JSONObject) -> Unit) { val o = JSONObject(ex.substring(ex.indexOf('{'))); f(o, o.getJSONArray("markets").getJSONObject(0).getJSONArray("tfs").getJSONObject(0)); val r = p("DAYOS-AUSWERTUNG\n$o"); assertNotNull(name, r.err); assertTrue(name, r.list.isEmpty()) }

    @Test fun beispiel() {
        assertTrue(Analysis.isAna(ex)); assertFalse(Analysis.isAna("DAYOS-BOTS\n{\"do\":[]}"))
        val r = p(ex); assertNull(r.err); assertEquals(r.list.size, r.lines.size); assertTrue(r.list.isNotEmpty())
        assertNull(p(ex.replace('"', '„')).err); assertEquals(p(ex).list.map { it.toString() }, p(ex).list.map { m -> p(JSONObject().put("v", 1).put("at", m.get("at")).put("markets", JSONArray().put(m)).toString()).list.single().toString() })
        val o = JSONObject(ex.substring(ex.indexOf('{'))).put("foo", 1); val q = p("DAYOS-AUSWERTUNG\n$o"); assertNull(q.err); assertFalse(q.list[0].has("foo"))
    }
    @Test fun fehler() {
        bad("n<30") { _, t -> t.put("n", 12) }; bad("avgR") { _, t -> t.put("avgR", -.1) }; bad("v2") { o, _ -> o.put("v", 2) }; bad("at") { o, _ -> o.put("at", "29.12.2026") }; bad("tag") { o, _ -> o.put("at", "2026-02-31") }
        bad("tf") { _, t -> t.put("tf", "2h") }; bad("verdict") { _, t -> t.put("verdict", "toll") }; bad("show") { _, t -> t.put("show", JSONArray(listOf("book"))) }; bad("sigs") { _, t -> t.getJSONObject("bot").put("sigs", JSONArray(listOf("xyz"))) }
        bad("wr") { _, t -> t.put("wr", 140) }; bad("wrText") { _, t -> t.put("wr", "62") }; bad("botkeins") { _, t -> t.put("verdict", "keins") }; bad("mode") { _, t -> t.getJSONObject("bot").put("mode", "back") }
        bad("key") { o, _ -> o.getJSONArray("markets").getJSONObject(0).put("key", "Foo:BTC") }; bad("doppelt") { o, _ -> o.getJSONArray("markets").let { it.put(JSONObject(it.getJSONObject(0).toString())) } }; bad("lang") { _, t -> t.put("good", JSONArray(List(13) { "x" })) }
        for (t in listOf("DAYOS-AUSWERTUNG", "DAYOS-AUSWERTUNG\n{\"v\":1,\"at\"", "{}", "x".repeat(200_001))) assertNotNull(p(t).err)
    }
}
