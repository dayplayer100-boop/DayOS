package com.dayplayer.dayos

import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/* Werkzeuge der Bots zum Rechnen im Hintergrund. Ohne Android-Klassen, damit alles als normaler JVM-Test läuft. Gegenstück am PC: web/index.html („Bot-Werkstatt“). */

/** Binance-Kerzen mit Rücksicht auf das Anfrage-Limit: 429 → alle warten (Retry-After), 418 → [Banned] für alle bis zum Ende der Sperre. */
class Binance(private val fetch: (String) -> Reply = ::http, private val now: () -> Long = System::currentTimeMillis, private val sleep: (Long) -> Unit = Thread::sleep) {
    /** [retry] = Retry-After in Sekunden, [used] = verbrauchtes Limit dieser Minute; −1 = nicht angegeben. */
    class Reply(val code: Int, val body: String, val retry: Long = -1, val used: Int = -1)
    class Banned(val until: Long) : RuntimeException("Binance-Sperre")

    @Volatile var ban = 0L
    private val wait = ConcurrentHashMap<String, Long>()        // Spot und Futures haben getrennte Limits
    private fun pause(host: String, t: Long) { wait.merge(host, t) { a, b -> maxOf(a, b) } }

    fun get(u: String): String {
        val host = u.substringAfter("//").substringBefore('/'); var bad = 0; var full = 0
        while (true) {
            if (now() < ban) throw Banned(ban)
            val w = (wait[host] ?: 0L) - now(); if (w > 0) { sleep(min(w, 1000L)); continue }
            val r = try { fetch(u) } catch (e: java.io.IOException) { if (bad++ > 0) throw e; sleep(1200); continue }
            if (r.used > (if ("fapi" in host) 1900 else 4800)) pause(host, now() / 60_000 * 60_000 + 60_500)      // vor dem Limit (2400 / 6000 je Minute) auf die nächste Minute warten
            when (r.code) {
                200 -> return r.body
                429 -> { pause(host, now() + (if (r.retry >= 0) r.retry else 60) * 1000 + 500); if (full++ >= 5) throw RuntimeException("HTTP 429") }
                418 -> { ban = now() + (if (r.retry >= 0) r.retry else 300) * 1000 + 1000; throw Banned(ban) }
                400 -> throw RuntimeException("HTTP 400")
                else -> { if (bad++ > 0) throw RuntimeException("HTTP ${r.code}"); sleep(1200) }
            }
        }
    }

    /** Kerzen ab [from], bis [to] erreicht ist (höchstens 240 Seiten). Letzte Seite kann über [to] hinausgehen. */
    fun pages(key: String, tf: String, from: Long, to: Long, got: (List<Candle>, Long) -> Unit) {
        val base = if (key.startsWith("Binance Futures:")) "https://fapi.binance.com/fapi/v1" else "https://api.binance.com/api/v3"
        val step = Bots.TF.getValue(tf); var f = from; var n = 0
        while (f < to && n++ < 240) {
            val a = JSONArray(get("$base/klines?symbol=${Bots.coin(key)}USDT&interval=$tf&limit=1000&startTime=$f")); if (a.length() == 0) break
            val l = List(a.length()) { i -> val x = a.getJSONArray(i); Candle(x.getLong(0), x.getDouble(1), x.getDouble(2), x.getDouble(3), x.getDouble(4), x.getDouble(7), 2 * x.getDouble(9) - x.getDouble(5)) }
            val nx = l.last().t + step; got(l, nx); if (nx <= f) break; f = nx
        }
    }

    companion object {
        fun http(u: String): Reply {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) DayOS")
            try {
                val code = c.responseCode
                return Reply(code, if (code == 200) c.inputStream.bufferedReader().use { it.readText() } else "", c.getHeaderField("Retry-After")?.trim()?.toLongOrNull() ?: -1, c.getHeaderField("X-MBX-USED-WEIGHT-1M")?.trim()?.toIntOrNull() ?: -1)
            } finally { c.disconnect() }
        }
    }
}

/**
 * Kerzen-Vorrat im Speicher und als Dateien in [dir]: geladen wird nur, was fehlt. Threadsicher – gleicher Coin + Zeiteinheit lädt einmal, andere warten darauf.
 * Die zuletzt empfangene Kerze kann noch laufen; sie wird nie gespeichert und beim nächsten Mal neu geholt.
 */
class CandleStore(private val dir: File?, val api: Binance, private val maxMem: Int = 300_000, private val maxDisk: Long = 60_000_000L, private val now: () -> Long = System::currentTimeMillis) {
    private class Hist(var from: Long) { var k = ArrayList<Candle>(); var tail: Candle? = null; var at = 0L; var disk = -1 }
    private val mem = LinkedHashMap<String, Hist>(16, .75f, true)
    private val locks = ConcurrentHashMap<String, Any>()

    fun get(key: String, tf: String, from: Long, to: Long, prog: (Double) -> Unit = {}): List<Candle> {
        val id = "$key|$tf"; val step = Bots.TF.getValue(tf)
        synchronized(locks.getOrPut(id) { Any() }) {
            val h = synchronized(mem) { mem[id] } ?: read(id) ?: Hist(from)
            try {
                if (from < h.from) {                                                   // Anfang fehlt → nur den davor laden
                    val head = ArrayList<Candle>(); val end = h.from
                    api.pages(key, tf, from, end) { l, nx -> for (c in l) if (c.t < end && (head.isEmpty() || c.t > head.last().t)) head.add(c); prog(((nx - from).toDouble() / (to - from)).coerceIn(0.0, 1.0)) }
                    head.addAll(h.k); h.k = head; h.from = from; h.disk = -1
                }
                val f = if (h.k.isEmpty()) h.from else h.k.last().t + step; val x = h.tail
                val fresh = x != null && now() - h.at in 0..20_000 && now() < x.t + step   // eben erst geholt → für den nächsten Bot noch gut
                if (f < to && !fresh) {
                    h.tail = null; var n = 0
                    api.pages(key, tf, f, to) { l, nx ->
                        h.tail?.let { h.k.add(it) }; h.tail = null
                        for (c in l) if (h.k.isEmpty() || c.t > h.k.last().t) h.k.add(c)
                        if (h.k.isNotEmpty()) h.tail = h.k.removeAt(h.k.size - 1)
                        if (++n % 20 == 0) write(id, h); prog(((nx - f).toDouble() / (to - f)).coerceIn(0.0, 1.0))
                    }
                    h.at = now()
                }
            } finally {
                write(id, h)
                synchronized(mem) { mem[id] = h; var sum = mem.values.sumOf { it.k.size }; val i = mem.entries.iterator()
                    while (sum > maxMem && i.hasNext()) { val e = i.next(); if (e.value !== h) { sum -= e.value.k.size; i.remove() } } }
            }
            // Kopie, damit andere Bots den Vorrat weiter verlängern können
            val a = find(h.k, from); val z = find(h.k, to); val out = ArrayList<Candle>(z - a + 1); out.addAll(h.k.subList(a, maxOf(a, z)))
            h.tail?.let { if (it.t in from until to) out.add(it) }
            return out
        }
    }
    /** Erste Stelle mit Zeit ≥ [t]. */
    private fun find(k: List<Candle>, t: Long): Int { var a = 0; var z = k.size; while (a < z) { val m = (a + z) / 2; if (k[m].t < t) a = m + 1 else z = m }; return a }

    // Datei: Kennung, Anfang, dann je Kerze 7 Zahlen zu 8 Byte. Neue Kerzen werden angehängt.
    private fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9]"), "_") + ".k")
    private fun read(id: String): Hist? {
        if (dir == null) return null
        return try {
            val f = file(id); if (!f.exists()) return null
            val b = ByteBuffer.wrap(f.readBytes()); if (b.remaining() < HEAD || b.long != MAGIC) return null
            val h = Hist(b.long)
            while (b.remaining() >= REC) { val c = Candle(b.long, b.double, b.double, b.double, b.double, b.double, b.double); if (c.t < h.from || h.k.isNotEmpty() && c.t <= h.k.last().t || !(c.c > 0)) break; h.k.add(c) }
            h.disk = h.k.size; f.setLastModified(now()); h
        } catch (e: Exception) { null }
    }
    private fun write(id: String, h: Hist) {
        if (dir == null || h.k.size == h.disk || h.k.isEmpty()) return
        try {
            dir.mkdirs(); val f = file(id); val add = h.disk >= 0 && f.length() >= HEAD + h.disk.toLong() * REC; val i0 = if (add) h.disk else 0
            val b = ByteBuffer.allocate((if (add) 0 else HEAD) + (h.k.size - i0) * REC); if (!add) b.putLong(MAGIC).putLong(h.from)
            for (i in i0 until h.k.size) { val c = h.k[i]; b.putLong(c.t).putDouble(c.o).putDouble(c.h).putDouble(c.l).putDouble(c.c).putDouble(c.v).putDouble(c.d) }
            if (add) RandomAccessFile(f, "rw").use { it.seek(HEAD + i0.toLong() * REC); it.write(b.array()); it.setLength(HEAD + h.k.size.toLong() * REC) } else BotFile.put(f, b.array())
            h.disk = h.k.size
            val all = dir.listFiles { x -> x.name.endsWith(".k") }.orEmpty().sortedBy { it.lastModified() }; var sum = all.sumOf { it.length() }
            for (x in all) if (x != f && (sum > maxDisk || now() - x.lastModified() > 60 * 86_400_000L)) { sum -= x.length(); x.delete() }
        } catch (e: java.io.IOException) { h.disk = -1 }                                // Speicher voll o. Ä.: ohne Datei weiter
    }
    companion object { private const val MAGIC = 0x4441594F53424F54L; private const val HEAD = 16; private const val REC = 56 }
}

/** Mehrere Bots gleichzeitig rechnen; kleinere [add]-Stufe zuerst (0 = Vorwärtstest, 1 = Backtest), sonst der Reihe nach. */
class Crew(n: Int) {
    private class Job(val prio: Int, val seq: Long, val r: () -> Unit) : Runnable, Comparable<Job> {
        override fun run() = r()
        override fun compareTo(other: Job) = compareValuesBy(this, other, { it.prio }, { it.seq })
    }
    private val seq = AtomicLong()
    @Suppress("UNCHECKED_CAST")
    private val ex = ThreadPoolExecutor(n, n, 30, TimeUnit.SECONDS, PriorityBlockingQueue<Job>() as java.util.concurrent.BlockingQueue<Runnable>) { r -> Thread(r, "Bot").apply { priority = Thread.NORM_PRIORITY - 1 } }.apply { allowCoreThreadTimeOut(true) }
    fun size(n: Int) { if (n > ex.maximumPoolSize) { ex.maximumPoolSize = n; ex.corePoolSize = n } else { ex.corePoolSize = n; ex.maximumPoolSize = n } }
    fun add(prio: Int, r: () -> Unit) = ex.execute(Job(prio, seq.getAndIncrement(), r))

    companion object {
        /** Automatik ([want] = 0): Kerne − 1, mindestens 1, höchstens 4; bei wenig Arbeitsspeicher nie mehr als 2. */
        fun threads(cores: Int, low: Boolean, want: Int) = (if (want > 0) want else cores - 1).coerceIn(1, if (low) 2 else 4)
    }
}

/** Begrenzt, wie viele Kerzen alle Bots zusammen gerade verarbeiten, damit lange Backtests nebeneinander nicht den Speicher sprengen. */
class Room(private val max: Int) {
    private val s = Semaphore(max, true)
    fun <T> use(n: Long, f: () -> T): T { val k = n.coerceIn(1, max.toLong()).toInt(); s.acquire(k); try { return f() } finally { s.release(k) } }
}

/** Bot-Ergebnis ↔ Datei. */
object BotFile {
    private const val VER = 1
    /** Erst daneben schreiben, dann umbenennen: ein Abbruch lässt die alte Datei heil. */
    fun put(f: File, b: ByteArray) { val t = File(f.path + ".tmp"); t.writeBytes(b); if (!t.renameTo(f)) { f.delete(); if (!t.renameTo(f)) throw java.io.IOException("Umbenennen") } }

    fun write(id: String, r: Bots.Res): ByteArray = ByteArrayOutputStream().also { o -> DataOutputStream(o).run {
        fun text(s: String) { val b = s.toByteArray(); writeInt(b.size); write(b) }
        fun nums(vararg v: Double) = v.forEach { writeDouble(it) }
        writeInt(VER); text(id); text(r.sig); writeLong(r.from); writeLong(r.to); nums(r.book.bal, r.book.dd, r.book.stopDd); writeLong(r.book.stopT)
        writeInt(r.book.trades.size)
        for (t in r.book.trades) { writeBoolean(t.long); nums(t.e, t.sl, t.tp, t.exit, t.r, t.risk, t.pnl, t.bal, t.t1); writeLong(t.t0); writeLong(t.t); writeLong(t.pt); text(t.reason); text(t.key); writeInt(t.sc)
            val x = t.x; writeBoolean(x != null); if (x != null) { nums(x.m, x.adx, x.rsi, x.vol); writeBoolean(x.trend) } }
        writeInt(r.open.size); for (t in r.open) { writeBoolean(t.long); nums(t.e, t.sl, t.tp, t.t1); writeLong(t.t0); writeLong(t.pt); text(t.key); writeInt(t.sc); writeBoolean(t.beOn) }
        writeInt(r.per.size); for ((k, v) in r.per) { text(k); writeInt(v.first); writeDouble(v.second) }
        writeInt(r.err.size); for ((k, v) in r.err) { text(k); text(v) }
    } }.toByteArray()

    /** null = beschädigt, andere Fassung oder fremder Bot. */
    fun read(id: String, b: ByteArray): Bots.Res? = try { DataInputStream(ByteArrayInputStream(b)).run {
        fun text(): String { val n = readInt(); require(n in 0..b.size); return ByteArray(n).also { readFully(it) }.toString(Charsets.UTF_8) }
        fun count() = readInt().also { require(it in 0..b.size) }
        require(readInt() == VER && text() == id)
        val sig = text(); val from = readLong(); val to = readLong(); val bal = readDouble(); val dd = readDouble(); val stopDd = readDouble(); val stopT = readLong()
        val tr = List(count()) {
            val l = readBoolean(); val v = DoubleArray(9) { readDouble() }; val t0 = readLong(); val t = readLong(); val pt = readLong()
            BotEngine.Trade(l, v[0], v[1], v[2], t0, t, v[3], text(), v[4], text(), readInt()).also { q -> q.risk = v[5]; q.pnl = v[6]; q.bal = v[7]; q.t1 = v[8]; q.pt = pt
                if (readBoolean()) { val m = readDouble(); val adx = readDouble(); val rsi = readDouble(); val vol = readDouble(); q.x = BotEval.Ctx(m, readBoolean(), adx, rsi, vol) } }
        }
        val open = List(count()) { val l = readBoolean(); val e = readDouble(); val sl = readDouble(); val tp = readDouble(); val t1 = readDouble(); val t0 = readLong(); val pt = readLong(); BotEngine.Open(l, e, t0, text(), sl, tp, readInt(), readBoolean(), t1, pt) }
        val per = LinkedHashMap<String, Pair<Int, Double>>(); repeat(count()) { per[text()] = readInt() to readDouble() }
        val err = LinkedHashMap<String, String>(); repeat(count()) { err[text()] = text() }
        Bots.Res(sig, from, to, BotEngine.Book(tr, bal, dd, stopT, stopDd), BotEngine.stats(tr), open, per, err)
    } } catch (e: Exception) { null }
}
