package com.dayplayer.dayos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Bots im Hintergrund: Kerzen-Vorrat, Binance-Limit, Vorrang, gleiche Ergebnisse bei 1 und 4 Threads, Speichern über einen Neustart. */
class BotWorkTest {
    @get:Rule val tmp = TemporaryFolder()
    private val step = 900_000L; private val t0 = 1_760_000_400_000L; private val day = 86_400_000L
    private fun gen(seed: Long, n: Int): List<Candle> { var x = seed; fun r(): Double { x = x * 48271 % 2147483647; return x / 2147483647.0 }; var c = 50000.0
        return (0 until n).map { i -> val o = c; c = o * (1 + (r() - .5) * .012 + (if (r() < .06) (r() - .5) * .05 else 0.0)); Candle(t0 + i * step, o, maxOf(o, c) * (1 + r() * .003), minOf(o, c) * (1 - r() * .003), c, 1e6 * (1 + r() * 4), (r() - .5) * 1000) } }
    private val data = listOf("BTC", "ETH", "SOL", "XRP").flatMapIndexed { i, s -> listOf("api|$s" to gen(7L + i, 6000), "fapi|$s" to gen(70L + i, 6000)) }.toMap()
    private val now = AtomicLong(t0 + 5000 * step + 60_000)
    private val urls: MutableList<String> = Collections.synchronizedList(ArrayList())

    /** Falsches Binance: gibt nur Kerzen bis zur Uhrzeit [now]; die laufende ist noch halb fertig. */
    private fun net(u: String): Binance.Reply {
        urls.add(u); val q = u.substringAfter('?').split("&").associate { it.substringBefore('=') to it.substringAfter('=') }
        val all = data["${if ("fapi" in u) "fapi" else "api"}|${q.getValue("symbol").removeSuffix("USDT")}"] ?: return Binance.Reply(400, "")
        val l = all.filter { it.t >= q.getValue("startTime").toLong() && it.t <= now.get() }.take(1000)
        return Binance.Reply(200, JSONArray(l.map { k -> val live = k.t + step > now.get(); JSONArray(listOf(k.t, "${k.o}", "${if (live) k.o else k.h}", "${if (live) k.o else k.l}", "${if (live) k.o else k.c}", "0", 0, "${k.v}", 1, "${k.d / 2}", "0", "0")) }).toString())
    }
    private fun api(f: (String) -> Binance.Reply = ::net) = Binance(f, { now.get() }, { now.addAndGet(it) })
    private fun store(dir: java.io.File? = null, a: Binance = api()) = CandleStore(dir, a, now = { now.get() })
    private fun bot(i: Int, sigs: String, coins: List<String>, fwd: Boolean = false, days: Int = 30) = Bots.Bot(JSONObject().put("id", "b$i").put("sigs", JSONArray(sigs.split(" "))).put("coins", JSONArray(coins)).put("tf", "15m")
        .put("mode", if (fwd) "fwd" else "back").put("backDays", days).put("fwdFrom", t0 + 1000 * step).put("fwdDays", 40).put("brake", 0))
    private fun show(r: Bots.Res) = JSONArray(BotFile.write("x", r).toList()).toString()
    private val bots = listOf("welle:53", "welle:40 welleup", "macd", "zone", "aio", "rsi", "ema", "sk:10,0").mapIndexed { i, s -> bot(i, s, listOf("Binance:BTC", "Binance:ETH", "Binance Futures:SOL", "Binance:XRP"), i % 2 == 0, 20 + i) }

    @Test fun einUndVierThreadsGleich() {
        val out = listOf(1, 4).map { n ->
            val s = store(tmp.newFolder()); val room = Room(1_000_000); val crew = Crew(n); val done = CountDownLatch(bots.size); val res = Collections.synchronizedMap(HashMap<String, String>()); urls.clear(); val t = now.get()
            for (b in bots) crew.add(if (b.fwd) 0 else 1) { try { val r = Bots.calc(b, t, s, room, null) {}; assertTrue("${r.err}", r.err.isEmpty()); res[b.id] = show(r) } finally { done.countDown() } }
            assertTrue(done.await(60, TimeUnit.SECONDS)); assertEquals(bots.size, res.size)
            assertEquals("keine Seite doppelt geladen", urls.size, urls.toSet().size); res.toMap()
        }
        assertEquals(out[0], out[1])
    }

    @Test fun paarLaedtNurEinmal() {
        val s = store(a = api { Thread.sleep(20); net(it) }); val end = now.get(); val l = (1..8).map { Thread { s.get("Binance:BTC", "15m", t0, end) }.apply { start() } }; l.forEach { it.join() }
        assertEquals(6, urls.size); assertEquals(6, urls.toSet().size)      // 5001 Kerzen = 6 Seiten, nicht 48
    }

    @Test fun nachNeustartNurNeueKerzen() {
        val d = tmp.newFolder(); val t = now.get(); val a = store(d).get("Binance:BTC", "15m", t0 + 100 * step, t)
        assertEquals(4901, a.size); urls.clear(); now.addAndGet(10 * step)
        val b = store(d).get("Binance:BTC", "15m", t0 + 100 * step, now.get())
        assertEquals(1, urls.size); assertTrue("startTime=${t0 + 5000 * step}" in urls[0])      // ab der damals laufenden Kerze
        assertEquals(data.getValue("api|BTC").subList(100, 5010), b.dropLast(1)); assertEquals(5010, ((b.last().t - t0) / step).toInt())
        urls.clear(); assertEquals(5010, store(d).get("Binance:BTC", "15m", t0, now.get()).dropLast(1).size)      // früherer Anfang: nur der fehlende Kopf
        assertEquals(2, urls.size); assertTrue("startTime=$t0" in urls[0])
        // halb geschriebene Datei: Rest zählt, Ende wird neu geladen
        val f = d.listFiles()!!.single(); f.writeBytes(f.readBytes().copyOf(16 + 56 * 3000 + 13)); urls.clear()
        assertEquals(data.getValue("api|BTC").subList(0, 5010), store(d).get("Binance:BTC", "15m", t0, now.get()).dropLast(1)); assertTrue("startTime=${t0 + 3000 * step}" in urls[0])
    }

    @Test fun speicherBegrenzt() {
        val d = tmp.newFolder(); val s = CandleStore(d, api(), 6000, 16 + 56 * 5000L + 100, { now.get() })
        s.get("Binance:BTC", "15m", t0, now.get()); d.listFiles()!!.single().setLastModified(1000); s.get("Binance:ETH", "15m", t0, now.get())
        assertEquals(listOf("Binance_ETH_15m.k"), d.listFiles()!!.map { it.name })
    }

    @Test fun limit429Und418() {
        var n = 0; val t = now.get(); val a = api { u -> if (n++ == 0) Binance.Reply(429, "", 7) else net(u) }
        assertTrue(store(a = a).get("Binance:BTC", "15m", t0 + 4900 * step, now.get()).isNotEmpty()); assertTrue(now.get() - t in 7000..9000); assertEquals(2, n)
        var m = 0; val b = api { m++; Binance.Reply(418, "", 120) }; val s = store(a = b)
        repeat(3) { try { Bots.calc(bots[0], now.get(), s, Room(1000), null) {}; fail() } catch (e: Binance.Banned) { assertTrue(e.until > now.get() + 100_000) } }
        assertEquals("nach der Sperre keine weitere Anfrage", 1, m)
        // vor dem Limit: Rest der Minute warten
        val v = now.get(); val c = api { u -> net(u).let { Binance.Reply(200, it.body, used = 5500) } }; c.get("https://api.binance.com/x?symbol=BTCUSDT&startTime=$t0"); c.get("https://api.binance.com/x?symbol=BTCUSDT&startTime=$t0")
        assertTrue(now.get() / 60_000 > v / 60_000)
    }

    @Test fun vorwaertstestZuerst() {
        val c = Crew(1); val go = CountDownLatch(1); val l = Collections.synchronizedList(ArrayList<String>()); val end = CountDownLatch(5)
        c.add(1) { go.await(); end.countDown() }; for ((p, s) in listOf(1 to "back1", 1 to "back2", 0 to "vor1", 0 to "vor2")) c.add(p) { l.add(s); end.countDown() }
        go.countDown(); assertTrue(end.await(10, TimeUnit.SECONDS)); assertEquals(listOf("vor1", "vor2", "back1", "back2"), l)
        assertEquals(listOf(1, 3, 4, 2, 1, 2, 4), listOf(Crew.threads(1, false, 0), Crew.threads(4, false, 0), Crew.threads(8, false, 0), Crew.threads(8, true, 0), Crew.threads(8, false, 1), Crew.threads(8, true, 4), Crew.threads(2, false, 4)))
    }

    @Test fun ergebnisUeberlebtNeustart() {
        val r = Bots.calc(bots[4], now.get(), store(), Room(1_000_000), null) {}; assertTrue(r.st.n > 0 && r.book.trades.all { it.x != null }); val b = BotFile.write("b4", r); val x = BotFile.read("b4", b)!!
        assertArrayEquals(b, BotFile.write("b4", x)); assertEquals(r.st.pf, x.st.pf, 0.0)
        fun ev(z: Bots.Res) = with(BotEval) { of(.07, z.book.trades, z.from, z.to)!!.text() }
        assertEquals(ev(r), ev(x))
        assertNull(BotFile.read("b5", b)); assertNull(BotFile.read("b4", b.copyOf(b.size / 2))); assertNull(BotFile.read("b4", ByteArray(0)))
        // offline: altes Ergebnis bleibt, nur mit Hinweis
        val off = Bots.calc(bots[4], now.get() + step, store(a = api { throw java.io.IOException("offline") }), Room(1_000_000), r) {}
        assertEquals(r.st.n, off.st.n); assertEquals(r.to, off.to); assertEquals("Kurse nicht erreichbar", off.err["Binance:BTC"])
    }

    /** Gerät war 10 Tage aus: Nachrechnen mit gespeicherten Kerzen = durchgehend gelaufen = alles frisch geladen. */
    @Test fun vorwaertstestLueckenlos() {
        val b = bots[0]; now.set(t0 + 2000 * step); val d = tmp.newFolder(); Bots.calc(b, now.get(), store(d), Room(1_000_000), null) {}
        now.set(t0 + 2000 * step + 10 * day); val late = Bots.calc(b, now.get(), store(d), Room(1_000_000), null) {}
        assertEquals(show(Bots.calc(b, now.get(), store(), Room(1_000_000), null) {}), show(late)); assertTrue(late.book.trades.any { it.t0 > t0 + 2000 * step })
    }
}
