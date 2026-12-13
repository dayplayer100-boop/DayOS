package com.dayplayer.dayos

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Handelssitzungen (Asien, London, New York) und Wochenende – mit Sommerzeit der jeweiligen Stadt. */
object Sessions {
    class S(val name: String, val icon: String, val tz: TimeZone, val from: Int, val to: Int, val col: Int)

    val ALL = listOf(
        S("Asien", "🌏", TimeZone.getTimeZone("Asia/Tokyo"), 9 * 60, 18 * 60, 0xFF3B82F6.toInt()),
        S("London", "🇬🇧", TimeZone.getTimeZone("Europe/London"), 8 * 60, 17 * 60, 0xFF22C55E.toInt()),
        S("New York", "🇺🇸", TimeZone.getTimeZone("America/New_York"), 8 * 60, 17 * 60, 0xFFF59E0B.toInt())
    )
    private val berlin = TimeZone.getTimeZone("Europe/Berlin")

    fun active(s: S, t: Long): Boolean {
        val c = Calendar.getInstance(s.tz); c.timeInMillis = t
        val d = c.get(Calendar.DAY_OF_WEEK)
        if (d == Calendar.SATURDAY || d == Calendar.SUNDAY) return false
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return m in s.from until s.to
    }

    fun weekend(t: Long): Boolean {
        val c = Calendar.getInstance(berlin); c.timeInMillis = t
        val d = c.get(Calendar.DAY_OF_WEEK)
        return d == Calendar.SATURDAY || d == Calendar.SUNDAY
    }

    /** Farbe für den Chart-Hintergrund einer Kerze (0 = keine Sitzung). */
    fun color(t: Long): Int {
        var col = 0; var n = 0
        for (s in ALL) if (active(s, t)) { col = s.col; n++ }
        return if (n > 1) 0xFFA855F7.toInt() else col          // Überschneidung (z. B. London + NY) = lila
    }

    /** Kurzname der Sitzung(en) zu einem Zeitpunkt, z. B. „London + NY“. */
    fun short(t: Long): String = ALL.filter { active(it, t) }.joinToString(" + ") { if (it.name == "New York") "NY" else it.name }

    private fun dur(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) String.format(Locale.GERMANY, "%d:%02d h", m / 60, m % 60) else "$m Min"
    }

    private var cacheMin = -1L
    private var cache = ""
    private var cacheCol = 0

    /** Text für die Anzeige im Chart + Farbe, z. B. „🇬🇧 London + 🇺🇸 New York · endet in 1:20 h“. */
    fun badge(now: Long = System.currentTimeMillis()): Pair<String, Int> {
        val min = now / 60_000
        if (min == cacheMin) return cache to cacheCol
        val act = ALL.filter { active(it, now) }
        // nächster Wechsel (in 5-Minuten-Schritten, max. 3 Tage voraus)
        var change = -1L
        val key = act.map { it.name }
        var t = now - now % 300_000 + 300_000
        while (t < now + 3 * 86_400_000L) {
            if (ALL.filter { active(it, t) }.map { it.name } != key) { change = t; break }
            t += 300_000
        }
        val after = if (change > 0) ALL.filter { active(it, change) } else emptyList()
        val txt = StringBuilder()
        if (weekend(now) && act.isEmpty()) txt.append("🛋 Wochenende · wenig Volumen")
        else if (act.isEmpty()) txt.append("⏸ Zwischen den Sitzungen")
        else txt.append(act.joinToString(" + ") { it.icon + " " + it.name })
        if (change > 0) {
            val started = after.filter { a -> act.none { it.name == a.name } }
            if (started.isNotEmpty()) txt.append(" · ").append(started.joinToString(" + ") { it.name }).append(" in ").append(dur(change - now))
            else txt.append(" · endet in ").append(dur(change - now))
        }
        cacheMin = min; cache = txt.toString()
        cacheCol = when { act.size > 1 -> 0xFFA855F7.toInt(); act.size == 1 -> act[0].col; else -> Ui.MUT }
        return cache to cacheCol
    }
}
