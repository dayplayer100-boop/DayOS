package com.dayplayer.dayos

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap

/**
 * Feiertage der Börsenplätze New York, London und Tokio, für jedes Jahr berechnet (ohne Internet).
 * Nicht enthalten: einmalige Sonder-Schließungen (z. B. Staatstrauer). PC: `holOf` in web/index.html, beide müssen gleich rechnen.
 */
object Holidays {
    private val cache = ConcurrentHashMap<String, Map<LocalDate, String>>()

    /** Name des Feiertags am Ort [tz] oder null. Wochenenden zählen nicht als Feiertag. */
    fun of(tz: String, d: LocalDate): String? {
        if (d.dayOfWeek >= DayOfWeek.SATURDAY) return null
        return cache.getOrPut(tz + d.year) { when (tz) { "America/New_York" -> us(d.year); "Europe/London" -> uk(d.year); "Asia/Tokyo" -> jp(d.year); else -> emptyMap() } }[d]
    }

    private fun nth(y: Int, m: Int, n: Int, w: DayOfWeek) = LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, w))

    /** Ostersonntag (gregorianisch). */
    private fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val x = h + l - 7 * m + 114
        return LocalDate.of(y, x / 31, x % 31 + 1)
    }

    private fun us(y: Int): Map<LocalDate, String> {
        // fester Feiertag: Samstag → Freitag davor frei, Sonntag → Montag danach frei
        fun fix(m: Int, day: Int): LocalDate { val f = LocalDate.of(y, m, day); return when (f.dayOfWeek) { DayOfWeek.SATURDAY -> f.minusDays(1); DayOfWeek.SUNDAY -> f.plusDays(1); else -> f } }
        val ny = LocalDate.of(y, 1, 1).let { if (it.dayOfWeek == DayOfWeek.SUNDAY) it.plusDays(1) else it }   // Samstag: kein Ersatz
        val mo = DayOfWeek.MONDAY
        return mapOf(ny to "Neujahr", nth(y, 1, 3, mo) to "Martin-Luther-King-Tag", nth(y, 2, 3, mo) to "Presidents’ Day", easter(y).minusDays(2) to "Karfreitag",
            nth(y, 5, -1, mo) to "Memorial Day", fix(6, 19) to "Juneteenth", fix(7, 4) to "Unabhängigkeitstag", nth(y, 9, 1, mo) to "Labor Day",
            nth(y, 11, 4, DayOfWeek.THURSDAY) to "Thanksgiving", fix(12, 25) to "Weihnachten")
    }

    private fun uk(y: Int): Map<LocalDate, String> {
        val r = HashMap<LocalDate, String>(); val mo = DayOfWeek.MONDAY
        r[easter(y).minusDays(2)] = "Karfreitag"; r[easter(y).plusDays(1)] = "Ostermontag"
        for (d in listOf(nth(y, 5, 1, mo), nth(y, 5, -1, mo), nth(y, 8, -1, mo))) r[d] = "Bank Holiday"
        // am Wochenende → nächster freier Werktag
        for ((d, n) in listOf(LocalDate.of(y, 1, 1) to "Neujahr", LocalDate.of(y, 12, 25) to "Weihnachten", LocalDate.of(y, 12, 26) to "2. Weihnachtstag").sortedBy { it.first.dayOfWeek >= DayOfWeek.SATURDAY }) {
            var x = d; while (x.dayOfWeek >= DayOfWeek.SATURDAY || x in r) x = x.plusDays(1)
            r[x] = n
        }
        return r
    }

    private fun jp(y: Int): Map<LocalDate, String> {
        val r = HashMap<LocalDate, String>(); val mo = DayOfWeek.MONDAY
        fun eq(b: Double) = (b + 0.242194 * (y - 1980)).toInt() - (y - 1980) / 4      // Tag-und-Nacht-Gleiche, gültig bis 2099
        for ((m, d) in listOf(1 to 1, 2 to 11, 2 to 23, 3 to eq(20.8431), 4 to 29, 5 to 3, 5 to 4, 5 to 5, 8 to 11, 9 to eq(23.2488), 11 to 3, 11 to 23)) r[LocalDate.of(y, m, d)] = "Feiertag in Japan"
        for (d in listOf(nth(y, 1, 2, mo), nth(y, 7, 3, mo), nth(y, 9, 3, mo), nth(y, 10, 2, mo))) r[d] = "Feiertag in Japan"
        // Sonntag → nächster Tag, der noch kein Feiertag ist; ein Tag zwischen zwei Feiertagen ist auch frei
        for (d in r.keys.toList()) {
            if (d.dayOfWeek == DayOfWeek.SUNDAY) { var x = d.plusDays(1); while (x in r) x = x.plusDays(1); r[x] = "Feiertag in Japan" }
            if (d.plusDays(2) in r) r[d.plusDays(1)] = "Feiertag in Japan"
        }
        for (d in 1..3) r[LocalDate.of(y, 1, d)] = "Neujahr"
        r[LocalDate.of(y, 12, 31)] = "Silvester"
        return r
    }
}
