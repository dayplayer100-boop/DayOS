package com.dayplayer.dayos

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone

/** US-Börse (NYSE/Nasdaq): Mo–Fr 9:30–16:00 New York, mit Feiertagen und verkürzten Tagen (bis 13:00). */
object UsMarket {
    class Next(val open: Boolean, val at: Long)
    private val NY = ZoneId.of("America/New_York")

    private fun nth(y: Int, m: Month, n: Int, d: DayOfWeek) = LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, d))

    /** Ostersonntag (gregorianisch). */
    private fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val x = h + l - 7 * m + 114
        return LocalDate.of(y, x / 31, x % 31 + 1)
    }

    fun holiday(d: LocalDate): Boolean {
        val y = d.year
        // fester Feiertag: Samstag → Freitag davor frei, Sonntag → Montag danach frei
        fun fix(m: Int, day: Int): LocalDate { val f = LocalDate.of(y, m, day); return when (f.dayOfWeek) { DayOfWeek.SATURDAY -> f.minusDays(1); DayOfWeek.SUNDAY -> f.plusDays(1); else -> f } }
        val newYear = LocalDate.of(y, 1, 1).let { if (it.dayOfWeek == DayOfWeek.SUNDAY) it.plusDays(1) else it }   // Samstag: kein Ersatz
        return d in listOf(newYear, nth(y, Month.JANUARY, 3, DayOfWeek.MONDAY), nth(y, Month.FEBRUARY, 3, DayOfWeek.MONDAY), easter(y).minusDays(2),
            nth(y, Month.MAY, -1, DayOfWeek.MONDAY), fix(6, 19), fix(7, 4), nth(y, Month.SEPTEMBER, 1, DayOfWeek.MONDAY),
            nth(y, Month.NOVEMBER, 4, DayOfWeek.THURSDAY), fix(12, 25))
    }

    /** Verkürzt: Tag nach Thanksgiving, 3. Juli und Heiligabend (sofern Handelstag). */
    fun early(d: LocalDate) = d == nth(d.year, Month.NOVEMBER, 4, DayOfWeek.THURSDAY).plusDays(1) ||
        (d.monthValue == 7 && d.dayOfMonth == 3) || (d.monthValue == 12 && d.dayOfMonth == 24)

    fun next(now: Long): Next {
        var d = Instant.ofEpochMilli(now).atZone(NY).toLocalDate()
        while (true) {
            if (d.dayOfWeek < DayOfWeek.SATURDAY && !holiday(d)) {
                val o = d.atTime(LocalTime.of(9, 30)).atZone(NY).toInstant().toEpochMilli()
                val c = d.atTime(LocalTime.of(if (early(d)) 13 else 16, 0)).atZone(NY).toInstant().toEpochMilli()
                if (now < o) return Next(false, o)
                if (now < c) return Next(true, c)
            }
            d = d.plusDays(1)
        }
    }
}

/**
 * Selbstprüfung der Zeiten:
 * 1. Zeitzonen-Daten des Geräts gegen die festen Umstellungsregeln (USA/EU) für die nächsten 12 Monate,
 * 2. Gerät steht auf deutscher Zeit, 3. Geräteuhr gegen die Server-Uhr von Binance.
 */
object TimeCheck {
    @Volatile var warn: List<String> = emptyList(); private set
    /** Abweichung der Geräteuhr in ms (null = noch nicht prüfbar, z. B. offline). */
    @Volatile var drift: Long? = null; private set
    @Volatile private var last = 0L
    @Volatile private var busy = false

    /** Soll-Abstand zu UTC in Stunden, unabhängig von den Zeitzonen-Daten des Geräts. */
    fun rule(id: String, t: Long): Int {
        val y = Instant.ofEpochMilli(t).atOffset(ZoneOffset.UTC).year
        fun utc(d: LocalDate, h: Int) = d.atTime(h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fun sun(m: Month, n: Int) = LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, DayOfWeek.SUNDAY))
        val eu = t >= utc(sun(Month.MARCH, -1), 1) && t < utc(sun(Month.OCTOBER, -1), 1)
        val us = t >= utc(sun(Month.MARCH, 2), 7) && t < utc(sun(Month.NOVEMBER, 1), 6)
        return when (id) {
            "Asia/Tokyo" -> 9
            "Europe/London" -> if (eu) 1 else 0
            "Europe/Berlin" -> if (eu) 2 else 1
            "America/New_York" -> if (us) -4 else -5
            else -> throw IllegalArgumentException(id)
        }
    }

    fun zones(now: Long, zone: (String) -> TimeZone = { TimeZone.getTimeZone(it) }): List<String> =
        listOf("Asia/Tokyo" to "Asien", "Europe/London" to "London", "America/New_York" to "New York", "Europe/Berlin" to "Deutschland")
            .filter { (id, _) -> val z = zone(id); (0..365).any { d -> val t = now + d * 86_400_000L; z.getOffset(t) != rule(id, t) * 3_600_000 } }
            .map { "Zeitzone ${it.second} ist auf dem Gerät falsch oder veraltet" }

    fun eval(now: Long, drift: Long?, dev: TimeZone = TimeZone.getDefault()): List<String> {
        val w = zones(now).toMutableList()
        if (dev.getOffset(now) != rule("Europe/Berlin", now) * 3_600_000) w += "Gerät steht nicht auf deutscher Zeit (${dev.id})"
        if (drift != null && Math.abs(drift) > 30_000) w += "Geräteuhr geht ${Math.abs(drift) / 1000} s ${if (drift > 0) "vor" else "nach"}"
        return w
    }

    /** Im Hintergrund prüfen: alle 30 Min, bei Warnung/ohne Netz jede Minute; force = sofort. done läuft im Hintergrund-Thread. */
    fun run(force: Boolean = false, done: () -> Unit = {}) {
        val up = System.nanoTime() / 1_000_000
        val wait = if (warn.isEmpty() && drift != null) 1_800_000L else 60_000L
        if (busy || (!force && last != 0L && up - last < wait)) return
        busy = true; last = up
        Thread {
            try {
                drift = try {
                    val a = System.currentTimeMillis()
                    val srv = Regex("\\d{13}").find(Net.get("https://api.binance.com/api/v3/time"))!!.value.toLong()
                    val b = System.currentTimeMillis()
                    (a + b) / 2 - srv
                } catch (e: Exception) { null }
                warn = eval(System.currentTimeMillis(), drift)
                Sessions.refresh()
            } finally { busy = false }
            done()
        }.start()
    }

    /** Ergebnis fürs Fenster. */
    fun result(): String = when {
        warn.isNotEmpty() -> warn.joinToString("\n") { "⚠ $it" }
        drift == null -> "✓ Zeitzonen stimmen · Geräteuhr noch nicht geprüft (kein Netz?)"
        else -> "✓ Geprüft: Zeitzonen und Geräteuhr stimmen"
    }
}
