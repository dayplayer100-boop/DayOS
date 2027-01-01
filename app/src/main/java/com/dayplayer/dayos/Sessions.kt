package com.dayplayer.dayos

import java.time.Instant
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Handelssitzungen (Asien, London, New York) und Wochenende – mit Sommerzeit der jeweiligen Stadt.
 * „NY-Session“ = Devisen/Krypto ab 8:00 New York (meist 14:00 bei uns). Die US-Börse (Aktien) öffnet
 * An Feiertagen des Ortes ([Holidays]) bleibt die Sitzung zu. Die US-Börse öffnet
 * erst 9:30 New York (meist 15:30) und steht deshalb extra, siehe [UsMarket]. Selbstprüfung: [TimeCheck].
 */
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
        return m in s.from until s.to && Holidays.of(s.tz.id, LocalDate.of(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))) == null
    }

    /** Name des Feiertags, der am Ort der Sitzung gerade ist, sonst null. hours = nur zu den üblichen Zeiten der Sitzung. */
    fun holiday(s: S, t: Long, hours: Boolean = false): String? {
        val z = Instant.ofEpochMilli(t).atZone(s.tz.toZoneId())
        if (hours && z.hour * 60 + z.minute !in s.from until s.to) return null
        return Holidays.of(s.tz.id, z.toLocalDate())
    }

    /** „🎉 Feiertag 🇬🇧🇺🇸 Neujahr“ bzw. leer. */
    private fun holText(now: Long, hours: Boolean): String {
        val h = ALL.mapNotNull { s -> holiday(s, now, hours)?.let { s.icon to it } }
        if (h.isEmpty()) return ""
        return "🎉 " + (if (hours) "" else "Feiertag ") + h.joinToString("") { it.first } + " " + h.map { it.second }.distinct().joinToString(" / ")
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
        // nächster Wechsel (in 5-Minuten-Schritten, max. 10 Tage voraus)
        var change = -1L
        val key = act.map { it.name }
        var t = now - now % 300_000 + 300_000
        while (t < now + 10 * 86_400_000L) {
            if (ALL.filter { active(it, t) }.map { it.name } != key) { change = t; break }
            t += 300_000
        }
        // Start der US-Börse (9:30 New York) ist ein eigener Wechsel, nicht dasselbe wie die NY-Session
        val us = UsMarket.next(now)
        val usFirst = !us.open && us.at - now < 4 * 3_600_000L && (change < 0 || us.at < change)
        val after = if (change > 0) ALL.filter { active(it, change) } else emptyList()
        val txt = StringBuilder()
        if (weekend(now) && act.isEmpty()) txt.append("🛋 Wochenende")
        else if (act.isEmpty()) txt.append(holText(now, false).ifEmpty { "⏸ Pause" })
        else { txt.append(act.joinToString(" + ") { it.icon + " " + it.name }); holText(now, true).let { if (it.isNotEmpty()) txt.append(" · ").append(it) } }
        if (usFirst) txt.append(" · US-Börse in ").append(dur(us.at - now))
        else if (change > 0) {
            val started = after.filter { a -> act.none { it.name == a.name } }
            if (started.isNotEmpty()) txt.append(" · ").append(started.joinToString(" + ") { if (it.name == "New York") "NY-Session" else it.name }).append(" in ").append(dur(change - now))
            else txt.append(" · endet in ").append(dur(change - now))
        }
        if (TimeCheck.warn.isNotEmpty()) txt.insert(0, "⚠ ")
        cacheMin = min; cache = txt.toString()
        cacheCol = when { act.size > 1 -> 0xFFA855F7.toInt(); act.size == 1 -> act[0].col; else -> Ui.MUT }
        return cache to cacheCol
    }

    /** Nach einer Zeitprüfung: Anzeige sofort neu berechnen. */
    fun refresh() { cacheMin = -1 }

    /** Nächster Wechsel einer Sitzung: läuft sie gerade, und wann endet/beginnt sie. */
    fun next(s: S, now: Long): Pair<Boolean, Long> {
        val on = active(s, now)
        var t = now - now % 300_000 + 300_000
        while (active(s, t) == on && t < now + 10 * 86_400_000L) t += 300_000
        return on to t
    }

    /** Uhrzeit in Deutschland, bei anderem Tag mit Wochentag: „15:30“ / „Mo 15:30“. */
    fun clock(t: Long, now: Long): String {
        val f = java.text.SimpleDateFormat("HH:mm", Locale.GERMANY).apply { timeZone = berlin }
        val d = java.text.SimpleDateFormat("yyyyMMdd", Locale.GERMANY).apply { timeZone = berlin }
        val w = java.text.SimpleDateFormat("EE", Locale.GERMANY).apply { timeZone = berlin }
        return if (d.format(t) == d.format(now)) f.format(t) else w.format(t).removeSuffix(".") + " " + f.format(t)
    }

    /** Alle Zeiten fürs Fenster: Name → „offen bis 18:00“ / „öffnet 14:00 · in 13 Min“. */
    fun overview(now: Long = System.currentTimeMillis()): List<Pair<String, String>> {
        fun line(on: Boolean, t: Long) = if (on) "offen bis ${clock(t, now)} · noch ${dur(t - now)}" else "öffnet ${clock(t, now)} · in ${dur(t - now)}"
        fun hol(s: S) = holiday(s, now)?.let { "🎉 Feiertag ($it) · " } ?: ""
        val us = UsMarket.next(now)
        return ALL.map { s -> val (on, t) = next(s, now); "${s.icon} ${s.name}-Session" to hol(s) + line(on, t) } +
            ("🔔 US-Börse (Aktien)" to hol(ALL[2]) + line(us.open, us.at))
    }
}
