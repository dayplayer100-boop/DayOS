package com.dayplayer.dayos

/**
 * Regeln des Sync-Schemas v2 – identisch mit desktop/hub/merge.js (PC-Hub).
 * Pro Feld gewinnt die neueste Änderung (u = ms UTC); bei Gleichstand die größere Geräte-ID, damit alle Geräte gleich entscheiden.
 * Bewusst ohne Android-Klassen, damit es als normaler JVM-Test läuft.
 */
object SyncMerge {
    const val SCHEMA = 2
    val KINDS = listOf("phone", "tablet", "desktop")
    private val BAD = Regex("[.$#\\[\\]/\\u0000-\\u001f]")

    /** Stempel eines Felds: Zeit + Gerät. */
    data class Stamp(val u: Long, val d: String)

    fun newer(local: Stamp?, remote: Stamp): Boolean =
        local == null || remote.u > local.u || (remote.u == local.u && remote.d > local.d)

    /** Schlüssel, die Firebase als Pfad nicht erlaubt, werden nicht übertragen. */
    fun okKey(k: String) = k.isNotEmpty() && !BAD.containsMatchIn(k)

    fun encode(s: Stamp) = "${s.u},${s.d}"
    fun decode(s: String?): Stamp? = s?.let { val i = it.indexOf(','); if (i < 0) null else it.substring(0, i).toLongOrNull()?.let { u -> Stamp(u, it.substring(i + 1)) } }

    /** Journal: lokale Einträge (id → Stempel) mit Gegenstelle zusammenführen. Ergebnis: übernehmen, löschen. */
    data class JournalPlan(val take: Set<String>, val drop: Set<String>)

    fun planJournal(local: Map<String, Stamp>, localDel: Map<String, Long>, remote: Map<String, Stamp>, remoteDel: Map<String, Long>): JournalPlan {
        val take = HashSet<String>(); val drop = HashSet<String>()
        for ((id, s) in remote) if (newer(local[id], s) && !((localDel[id] ?: -1) >= s.u) && !((remoteDel[id] ?: -1) >= s.u)) take.add(id)
        for ((id, du) in remoteDel) { val l = local[id]; if (l != null && l.u <= du && id !in take) drop.add(id) }
        return JournalPlan(take, drop)
    }

    /** Aus der aktuellen und der zuletzt gesehenen Liste: geänderte und gelöschte Einträge (Fingerabdruck je ID). */
    fun journalChanges(now: Map<String, Int>, before: Map<String, Int>): Pair<Set<String>, Set<String>> =
        now.filter { (id, h) -> before[id] != h }.keys to (before.keys - now.keys)
}
