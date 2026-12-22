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

    /** Befehl zu offenen Trades: close = schließen (Limit: löschen), sonst ändern. coin null = alle, near = Einstieg zum Unterscheiden, be = Stop auf Einstieg. */
    class Cmd(val id: Long, val t: Long, val close: Boolean, val coin: String?, val long: Boolean?, val near: Double?, val part: Int?,
              val sl: Double?, val be: Boolean, val tp: Double?, val limit: Double?)

    const val PREFIX = "TRADE "
    const val CMD = "BEFEHL "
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

    private fun id(fileId: String, t: Long) = t / 60_000 * 60_000 + Math.floorMod(fileId.hashCode(), 60_000)
    private fun number(k: String, s: String) = s.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: throw Bad("$k ist keine gültige Zahl: $s")

    /** „BEFEHL <Zeit> <ZU|AENDERN> <COIN|ALLE> [LONG|SHORT] [E=] [TEIL=50%] [SL=Preis|BE] [TP=] [LIMIT=]“ */
    fun parseCmd(fileId: String, name: String, now: Long): Cmd {
        val w = name.removePrefix(CMD).removeSuffix(".txt").trim().split(Regex("\\s+"))
        if (w.size < 3) throw Bad("Befehl unvollständig")
        val t = time(w[0]); if (t > now + 120_000) throw Bad("Zeit liegt in der Zukunft")
        val close = when (w[1].uppercase()) { "ZU" -> true; "AENDERN", "ÄNDERN" -> false; else -> throw Bad("Unbekannter Befehl: ${w[1]}") }
        val coin = w[2].uppercase(); if (!coin.matches(Regex("[A-Z0-9]{1,15}"))) throw Bad("Coin nicht lesbar: $coin")
        var long: Boolean? = null; val kv = HashMap<String, String>()
        for (x in w.drop(3)) when (x.uppercase()) {
            "LONG" -> long = true
            "SHORT" -> long = false
            else -> {
                val i = x.indexOf('='); val k = if (i > 0) x.substring(0, i).uppercase() else ""
                if (k !in (if (close) setOf("E", "TEIL") else setOf("E", "SL", "TP", "LIMIT"))) throw Bad("Unbekannte Angabe: $x")
                kv[k] = x.substring(i + 1)
            }
        }
        val part = kv["TEIL"]?.let { number("TEIL", it.removeSuffix("%")).toInt().takeIf { p -> p in 1..99 } ?: throw Bad("TEIL nur 1 bis 99 %") }
        val be = kv["SL"].equals("BE", true)
        if (!close && coin == "ALLE") throw Bad("Ändern geht nur für einen Coin")
        if (!close && kv.keys.none { it != "E" }) throw Bad("Neuer Stop, Ziel oder Limit fehlt")
        return Cmd(id(fileId, t), t, close, coin.takeIf { it != "ALLE" }, long, kv["E"]?.let { number("E", it) }, part,
            if (be) null else kv["SL"]?.let { number("SL", it) }, be, kv["TP"]?.let { number("TP", it) }, kv["LIMIT"]?.let { number("LIMIT", it) })
    }

    /** Gemeinte Positionen; wirft [Bad], wenn keine passt oder nicht klar ist, welche. */
    fun pick(c: Cmd, l: List<DemoEngine.Pos>): List<DemoEngine.Pos> {
        val m = l.filter { (c.coin == null || it.coin == c.coin) && (c.long == null || it.long == c.long) }
        if (m.isEmpty()) throw Bad("Kein offener Demo-Trade" + (c.coin?.let { " für $it" } ?: ""))
        if (c.coin == null || m.size == 1) return m
        if (c.near != null) return listOf(m.minBy { Math.abs(it.entry - c.near) })
        throw Bad("${m.size} Trades für ${c.coin} offen – Richtung oder Einstieg dazusagen")
    }

    /** Bricht die Änderung die 3:1-Regel? Nur wenn Ziel näher oder Stop weiter weg rückt; Stop nachziehen ist immer in Ordnung. */
    fun breaks(p: DemoEngine.Pos, e: Double, sl: Double, tp: Double): Boolean {
        val worse = DemoEngine.worseSl(p.long, p.sl, sl)
        val risk = if (!p.open || worse) Math.abs(e - sl) else p.rDist
        val now = Math.abs(tp - e) / risk; val before = Math.abs(p.tp - p.entry) / p.rDist
        return now < 2.95 && now < before - 1e-6
    }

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
        return Order(id(fileId, t), t, long, coin, ex, kv["TF"] ?: "", entry, limit,
            num("SL") ?: throw Bad("Stop-Loss (SL) fehlt"), num("TP"), if (risk != null) num("RISIKO", risk.removeSuffix("%")) else num("M", m?.removeSuffix("%")),
            if (risk != null) 2 else if (m?.endsWith("%") == true) 1 else 0, lev, rules, exit, tx)
    }
}
