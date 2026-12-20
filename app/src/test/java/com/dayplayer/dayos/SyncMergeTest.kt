package com.dayplayer.dayos

import com.dayplayer.dayos.SyncMerge.Stamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergeTest {
    @Test fun neuereAenderungGewinnt() {
        assertTrue(SyncMerge.newer(Stamp(100, "a"), Stamp(200, "b")))
        assertFalse(SyncMerge.newer(Stamp(200, "a"), Stamp(100, "b")))
        assertTrue(SyncMerge.newer(null, Stamp(1, "a")))
    }

    /** Gleiche Entscheidung wie merge.js: bei Gleichstand gewinnt die größere Geräte-ID. */
    @Test fun gleichstandWieAmPc() {
        assertTrue(SyncMerge.newer(Stamp(5, "pc"), Stamp(5, "zz")))
        assertFalse(SyncMerge.newer(Stamp(5, "zz"), Stamp(5, "pc")))
        assertFalse(SyncMerge.newer(Stamp(5, "zz"), Stamp(5, "zz")))
    }

    @Test fun stempelHinUndZurueck() {
        assertEquals(Stamp(17, "dev,1"), SyncMerge.decode(SyncMerge.encode(Stamp(17, "dev,1"))))
        assertNull(SyncMerge.decode("kaputt"))
    }

    @Test fun firebaseSchluessel() {
        assertTrue(SyncMerge.okKey("trading:dr_BTC"))
        assertFalse(SyncMerge.okKey("a.b")); assertFalse(SyncMerge.okKey("a/b")); assertFalse(SyncMerge.okKey(""))
    }

    @Test fun journalLoeschungUndNeuereFassung() {
        val local = mapOf("1" to Stamp(10, "a"), "2" to Stamp(10, "a"))
        // Gegenstelle hat 1 gelöscht (später), 3 neu, 2 älter
        val p = SyncMerge.planJournal(local, emptyMap(), mapOf("2" to Stamp(5, "b"), "3" to Stamp(12, "b")), mapOf("1" to 20L))
        assertEquals(setOf("3"), p.take); assertEquals(setOf("1"), p.drop)
        // eigene Löschung (30) schlägt ältere fremde Fassung (25)
        assertTrue(SyncMerge.planJournal(emptyMap(), mapOf("4" to 30L), mapOf("4" to Stamp(25, "b")), emptyMap()).take.isEmpty())
        // neuere fremde Fassung (40) nach Löschung (30) kommt zurück
        assertEquals(setOf("4"), SyncMerge.planJournal(emptyMap(), mapOf("4" to 30L), mapOf("4" to Stamp(40, "b")), emptyMap()).take)
    }

    @Test fun journalAenderungenErkennen() {
        val (ch, del) = SyncMerge.journalChanges(mapOf("1" to 11, "2" to 22, "3" to 3), mapOf("1" to 11, "2" to 20, "9" to 9))
        assertEquals(setOf("2", "3"), ch); assertEquals(setOf("9"), del)
    }
}
