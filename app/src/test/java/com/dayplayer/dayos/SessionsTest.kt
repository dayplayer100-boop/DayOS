package com.dayplayer.dayos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class SessionsTest {
    private fun de(s: String) = LocalDateTime.parse(s).atZone(ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli()
    private fun start(i: Int, s: String) = Sessions.clock(Sessions.next(Sessions.ALL[i], de(s)).second, de(s))
    private fun us(s: String) = Sessions.clock(UsMarket.next(de(s)).at, de(s))

    @Test fun winter() {
        assertEquals("01:00", start(0, "2026-12-23T00:10")); assertEquals("09:00", start(1, "2026-12-23T00:10"))
        assertEquals("14:00", start(2, "2026-12-23T00:10")); assertEquals("15:30", us("2026-12-23T00:10"))
    }
    @Test fun sommer() {
        assertEquals("02:00", start(0, "2026-07-08T00:10")); assertEquals("09:00", start(1, "2026-07-08T00:10"))
        assertEquals("14:00", start(2, "2026-07-08T00:10")); assertEquals("15:30", us("2026-07-08T00:10"))
    }
    @Test fun umstellungsWochen() {      // USA schon/noch Sommerzeit, Europa nicht
        for (d in listOf("2026-03-16", "2026-10-28")) { assertEquals("13:00", start(2, d + "T00:10")); assertEquals("14:30", us(d + "T00:10")) }
    }
    @Test fun anzeige() {
        assertEquals("🇬🇧 London · NY-Session in 13 Min", Sessions.badge(de("2026-12-23T13:47")).first)
        assertEquals("🇬🇧 London + 🇺🇸 New York · US-Börse in 1:00 h", Sessions.badge(de("2026-12-23T14:30")).first)
        assertEquals("🇬🇧 London + 🇺🇸 New York · endet in 2:00 h", Sessions.badge(de("2026-12-23T16:00")).first)
    }
    @Test fun feiertage() {
        assertEquals("19:00", us("2026-12-24T16:00"))            // Heiligabend bis 13:00 New York
        assertEquals("Mo 15:30", us("2026-12-25T12:00"))
        for (d in listOf("2026-01-01", "2026-01-19", "2026-02-16", "2026-04-03", "2026-05-25", "2026-06-19", "2026-07-03", "2026-09-07", "2026-11-26", "2026-12-25", "2027-03-26", "2027-06-18", "2027-07-05", "2027-12-24"))
            assertTrue(d, UsMarket.holiday(LocalDate.parse(d)))
        assertFalse(UsMarket.holiday(LocalDate.parse("2027-12-31")))
    }
    @Test fun sitzungenAmFeiertag() {
        assertEquals("🎉 Feiertag 🌏🇬🇧🇺🇸 Neujahr · Asien in 59:00 h", Sessions.badge(de("2027-01-01T14:00")).first)
        assertEquals("Mo 01:00", start(0, "2027-01-01T14:00")); assertEquals("Mo 09:00", start(1, "2027-01-01T14:00")); assertEquals("Mo 14:00", start(2, "2027-01-01T14:00"))
        assertEquals("🇬🇧 London · 🎉 🇺🇸 Thanksgiving · endet in 3:00 h", Sessions.badge(de("2027-11-25T15:00")).first)
        assertEquals("🇺🇸 New York · 🎉 🇬🇧 Bank Holiday · US-Börse in 1:00 h", Sessions.badge(de("2027-08-30T14:30")).first)
        assertEquals("🎉 Feiertag (Neujahr) · öffnet Mo 15:30 · in 73:30 h", Sessions.overview(de("2027-01-01T14:00"))[3].second)
        assertEquals("", Sessions.short(de("2027-01-01T15:00")))
    }
    @Test fun feiertagsListen() {        // amtliche Listen: gov.uk bzw. Japan Exchange Group
        fun all(tz: String, y: Int) = (0..365).map { LocalDate.of(y, 1, 1).plusDays(it.toLong()) }.filter { it.year == y && Holidays.of(tz, it) != null }.map { it.toString().substring(5) }
        assertEquals("01-01 04-03 04-06 05-04 05-25 08-31 12-25 12-28", all("Europe/London", 2026).joinToString(" "))
        assertEquals("01-01 03-26 03-29 05-03 05-31 08-30 12-27 12-28", all("Europe/London", 2027).joinToString(" "))
        assertEquals("01-01 01-02 01-12 02-11 02-23 03-20 04-29 05-04 05-05 05-06 07-20 08-11 09-21 09-22 09-23 10-12 11-03 11-23 12-31", all("Asia/Tokyo", 2026).joinToString(" "))
        assertEquals("01-01 01-11 02-11 02-23 03-22 04-29 05-03 05-04 05-05 07-19 08-11 09-20 09-23 10-11 11-03 11-23 12-31", all("Asia/Tokyo", 2027).joinToString(" "))
    }
    @Test fun selbstpruefung() {
        val t = de("2026-12-23T13:47"); val b = TimeZone.getTimeZone("Europe/Berlin")
        assertEquals(emptyList<String>(), TimeCheck.eval(t, 500, b))
        assertEquals(1, TimeCheck.eval(t, 120_000, b).size)
        assertEquals(1, TimeCheck.eval(t, 0, TimeZone.getTimeZone("UTC")).size)
        assertEquals(4, TimeCheck.zones(t) { TimeZone.getTimeZone("GMT") }.size)
    }
}
