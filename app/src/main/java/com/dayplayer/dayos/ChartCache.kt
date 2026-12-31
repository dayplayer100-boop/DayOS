package com.dayplayer.dayos

import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** Zuletzt gezeigte Kerzen je Markt und Zeiteinheit: Der Chart steht sofort, frische Kurse kommen im Hintergrund nach. */
object ChartCache {
    const val MAX = 1000
    val MS = mapOf("1m" to 60_000L, "5m" to 300_000L, "15m" to 900_000L, "1h" to 3_600_000L, "4h" to 14_400_000L, "1T" to 86_400_000L, "1W" to 604_800_000L)
    private const val FILES = 60
    private const val REC = 48
    private val mem = object : LinkedHashMap<String, List<Candle>>(16, 0.75f, true) { override fun removeEldestEntry(e: Map.Entry<String, List<Candle>>) = size > 24 }
    private val io = Executors.newSingleThreadExecutor()
    private fun file(dir: File, key: String) = File(dir, key.replace(Regex("[^A-Za-z0-9|]"), "_").replace('|', '-') + ".k")

    fun get(dir: File, key: String): List<Candle>? {
        synchronized(mem) { mem[key] }?.let { return it }
        return try {
            val f = file(dir, key); if (!f.exists() || f.length() % REC != 0L) return null
            val b = ByteBuffer.wrap(f.readBytes())
            List(b.remaining() / REC) { Candle(b.long, b.double, b.double, b.double, b.double, b.double) }.takeIf { it.isNotEmpty() }?.also { synchronized(mem) { mem.putIfAbsent(key, it) } }
        } catch (e: Exception) { null }
    }

    fun put(dir: File, key: String, all: List<Candle>, done: () -> Unit = {}) {
        if (all.isEmpty()) return
        val l = all.takeLast(MAX).toList(); synchronized(mem) { mem[key] = l }
        io.execute {
            try {
                dir.mkdirs(); val b = ByteBuffer.allocate(l.size * REC)
                for (c in l) b.putLong(c.t).putDouble(c.o).putDouble(c.h).putDouble(c.l).putDouble(c.c).putDouble(c.v)
                BotFile.put(file(dir, key), b.array())
                dir.listFiles()?.takeIf { it.size > FILES }?.sortedBy { it.lastModified() }?.dropLast(FILES)?.forEach { it.delete() }
            } catch (e: Exception) { }
            done()
        }
    }

    /** Nur für Tests: Arbeitsspeicher leeren wie nach einem App-Neustart. */
    fun forget() = synchronized(mem) { mem.clear() }

    /** Neue/geänderte Kerzen einsortieren. Zweiter Wert: wie viele am Ende dazukamen. Auch Lücken nach einer Pause werden gefüllt. */
    fun merge(old: List<Candle>, upd: List<Candle>): Pair<ArrayList<Candle>, Int> {
        val l = ArrayList(old); var added = 0
        for (c in upd) {
            var i = l.size - 1; while (i >= 0 && l[i].t > c.t) i--
            when { i >= 0 && l[i].t == c.t -> l[i] = c; i < 0 && l.isNotEmpty() -> {}; else -> { l.add(i + 1, c); added++ } }
        }
        return l to added
    }

    /** So viele Kerzen fehlen seit [last] (mit etwas Reserve), höchstens [MAX]. */
    fun need(last: Long, ms: Long, now: Long) = ((now - last) / ms + 3).coerceIn(3, MAX.toLong()).toInt()
}
