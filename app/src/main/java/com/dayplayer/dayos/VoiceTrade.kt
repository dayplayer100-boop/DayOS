package com.dayplayer.dayos

import java.time.OffsetDateTime

/**
 * Demo-Trades per Sprache: Claude legt je Trade eine Datei in einen Google-Drive-Ordner, der ganze Auftrag steht im Dateinamen.
 * Format: docs/TRADES-PER-SPRACHE.md. Hier nur Lesen und Prüfen des Textes (ohne Android, dadurch einzeln testbar).
 */
object VoiceTrade {
    /** entry = tatsächlicher Einstieg, limit = wartende Order; beides null → Kurs zur Zeit t. unit: 0 Margin $, 1 Margin %, 2 Risiko %. */
    class Order(val id: Long, val t: Long, val long: Boolean, val coin: String, val ex: String, val tf: String, val entry: Double?, val limit: Double?,
                val sl: Double, val tp: Double?, val size: Double?, val unit: Int, val lev: Double?, val rules: Boolean?, val exit: Double?, val tExit: Long?)

    /** Tatsächlicher Einstieg und Ziel zum Kurs px; wait = Limit wartet noch. full = R-Wert des Full-TP, falls kein Ziel angesagt. */
    class Plan(val entry: Double, val tp: Double, val wait: Boolean, sl: Double) {
        val crv = Math.abs(tp - entry) / Math.abs(entry - sl)
        /** Ziel, das genau 3:1 ergäbe. */
        val tp3 = entry + (entry - sl) * 3
        val ok get() = crv >= 2.95
    }
    fun plan(o: Order, px: Double, full: Double): Plan {
        val wait = o.limit != null && (if (o.long) o.limit < px else o.limit > px)
        val e = if (wait) o.limit!! else px
        return Plan(e, o.tp ?: (e + (e - o.sl) * full), wait, o.sl)
    }

    class Bad(msg: String) : Exception(msg)

    const val PREFIX = "TRADE "
    private val EX = listOf("Binance", "Binance Futures", "TradFi", "OKX", "Bybit", "BingX", "Kraken", "Kraken Futures", "CME")
    private val KEYS = setOf("E", "LIMIT", "SL", "TP", "M", "RISIKO", "H", "TF", "EX", "REGEL", "X", "XT")
    private val LINK = Regex("<a\\s[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
    private val FILE = Regex("/d/([\\w-]{10,})")

    /** Ordner-ID aus Freigabe-Link oder direkt eingegebener ID; null = unbrauchbar. */
    fun folderId(s: String): String? = (Regex("/folders/([\\w-]{10,})").find(s) ?: Regex("[?&]id=([\\w-]{10,})").find(s))?.groupValues?.get(1)
        ?: s.trim().takeIf { it.matches(Regex("[\\w-]{10,}")) }

    /** Dateien aus der öffentlichen Ordner-Ansicht: Datei-ID → Name. */
    fun files(html: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in LINK.findAll(html)) {
            val id = FILE.find(m.groupValues[1])?.groupValues?.get(1) ?: continue
            val name = m.groupValues[2].replace(Regex("<[^>]*>"), " ").replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&amp;", "&").replace(Regex("\\s+"), " ").trim()
            out[id] = name
        }
        return out
    }

    private fun time(s: String): Long = try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) { throw Bad("Zeit nicht lesbar: $s") }

    /** Dateiname → Auftrag; wirft [Bad] mit dem Grund. Gleiche Datei ergibt auf jedem Gerät dieselbe id. */
    fun parse(fileId: String, name: String, now: Long): Order {
        val w = name.removePrefix(PREFIX).removeSuffix(".txt").trim().split(Regex("\\s+"))
        if (w.size < 4) throw Bad("Auftrag unvollständig")
        val t = time(w[0])
        if (t > now + 120_000) throw Bad("Zeit liegt in der Zukunft")
        val long = when (w[1].uppercase()) { "LONG" -> true; "SHORT" -> false; else -> throw Bad("LONG oder SHORT fehlt") }
        val coin = w[2].uppercase(); if (!coin.matches(Regex("[A-Z0-9]{1,15}"))) throw Bad("Coin nicht lesbar: $coin")
        val kv = HashMap<String, String>()
        for (x in w.drop(3)) {
            val i = x.indexOf('='); val k = if (i > 0) x.substring(0, i).uppercase() else x
            if (i <= 0 || k !in KEYS) throw Bad("Unbekannte Angabe: $x")
            if (kv.put(k, x.substring(i + 1)) != null) throw Bad("$k steht doppelt")
        }
        fun num(k: String, s: String? = kv[k]): Double? = s?.let { it.replace(',', '.').toDoubleOrNull()?.takeIf { v -> v.isFinite() && v > 0 } ?: throw Bad("$k ist keine gültige Zahl: $it") }
        val m = kv["M"]; val risk = kv["RISIKO"]
        if (m != null && risk != null) throw Bad("Nur M oder RISIKO angeben")
        val entry = num("E"); val limit = num("LIMIT")
        if (entry != null && limit != null) throw Bad("Nur E oder LIMIT angeben")
        val lev = num("H"); if (lev != null && (lev < 1 || lev > 10)) throw Bad("Hebel nur 1 bis 10")
        val exit = num("X"); val tx = kv["XT"]?.let { time(it) }
        if ((exit == null) != (tx == null)) throw Bad("Ausstieg braucht X und XT")
        if (tx != null && (tx <= t || tx > now + 120_000)) throw Bad("Ausstieg muss zwischen Einstieg und jetzt liegen")
        if (exit != null && limit != null) throw Bad("Bei Ausstieg E statt LIMIT angeben")
        val ex = kv["EX"]?.replace('_', ' ')?.let { n -> EX.firstOrNull { it.equals(n, true) } ?: throw Bad("Börse unbekannt: $n") } ?: "Binance"
        val rules = when (kv["REGEL"]?.lowercase()) { null -> null; "ja" -> true; "nein" -> false; else -> throw Bad("REGEL nur ja oder nein") }
        return Order(t / 60_000 * 60_000 + Math.floorMod(fileId.hashCode(), 60_000), t, long, coin, ex, kv["TF"] ?: "", entry, limit,
            num("SL") ?: throw Bad("Stop-Loss (SL) fehlt"), num("TP"), if (risk != null) num("RISIKO", risk.removeSuffix("%")) else num("M", m?.removeSuffix("%")),
            if (risk != null) 2 else if (m?.endsWith("%") == true) 1 else 0, lev, rules, exit, tx)
    }
}
