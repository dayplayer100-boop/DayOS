package com.dayplayer.dayos

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Geräte-Sync: Einstellungen an einem Gerät ändern → alle anderen übernehmen sie.
 * Alle Geräte mit demselben Sync-Code teilen sich einen Speicher in der Firebase Realtime Database.
 * Der Neueste gewinnt. Zeichnungen und Alarme werden mitsynchronisiert; nur Kacheln, Drehung und Journal bleiben lokal.
 */
object Sync {
    private const val DB = "https://dayos-cd6f8-default-rtdb.europe-west1.firebasedatabase.app"
    private fun url(code: String) = "$DB/dayos/$code/shared.json"
    private fun ovUrl(code: String, id: String) = "$DB/dayos/$code/overrides/$id.json"

    /** Dieses Gerät in der Gruppe anmelden, damit das PC-Terminal es sieht. */
    fun heartbeat(c: Context) {
        val id = code(c); if (id.isEmpty()) return
        io.execute {
            try {
                val info = JSONObject()
                    .put("model", android.os.Build.MODEL)
                    .put("version", Updater.currentName(c))
                    .put("lastSeen", System.currentTimeMillis())
                c.getSharedPreferences("dev", Context.MODE_PRIVATE).getString("geom", null)?.let { info.put("chart", JSONObject(it)) }
                c.getSharedPreferences("trading", Context.MODE_PRIVATE).let { t ->
                    info.put("sel", t.getString("sel", "BTC")).put("tf", t.getString("tf", "15m")).put("ex", t.getString("ex", "Binance"))
                }
                http("PATCH", "$DB/dayos/$id/devices/${dev(c)}.json", info.toString())
            } catch (e: Exception) { }
        }
    }
    val STORES = listOf("home", "trading", "split")

    /** Bleibt pro Gerät: Kachel-Anordnung, Größen, Drehung, zuletzt offener Chart, Journal, interne Merker. */
    private val LOCAL = setOf(
        "tiles", "cols", "tileH2", "clockSize", "rotMode", "lockView", "stayOn", "eveBright", "eveOn",
        "lastBackup", "askedVer", "sel", "tf", "journal", "tpTools", "tpWatch", "tpHead"
    )
    private fun local(k: String) = k in LOCAL || k.startsWith("seen") || k.startsWith("mig") || k.startsWith("use:")

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var applying = false
    @Volatile private var lastPull = 0L
    private val listeners = ArrayList<SharedPreferences.OnSharedPreferenceChangeListener>()
    private lateinit var app: Context

    private fun sp(c: Context) = c.getSharedPreferences("sync", Context.MODE_PRIVATE)
    fun code(c: Context): String = sp(c).getString("code", "") ?: ""
    fun lastOk(c: Context): Long = sp(c).getLong("ok", 0L)
    fun lastErr(c: Context): String = sp(c).getString("err", "") ?: ""
    private fun dev(c: Context): String {
        val p = sp(c)
        return p.getString("dev", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("dev", it).apply() }
    }

    /** Beim App-Start: Änderungen beobachten. */
    fun init(c: Context) {
        app = c.applicationContext
        for (st in STORES) {
            val l = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
                if (applying || k == null || local(k) || code(app).isEmpty()) return@OnSharedPreferenceChangeListener
                main.removeCallbacks(pushLater); main.postDelayed(pushLater, 4000)
            }
            listeners.add(l)   // festhalten, sonst räumt Android den Beobachter weg
            app.getSharedPreferences(st, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(l)
        }
    }

    @Volatile private var lastPush = 0L
    private val pushLater = object : Runnable {
        override fun run() {
            // höchstens alle 15 s hochladen
            val wait = 15_000 - (System.currentTimeMillis() - lastPush)
            if (wait > 0) { main.removeCallbacks(this); main.postDelayed(this, wait); return }
            push(app) {}
        }
    }

    /** Fingerabdruck der übertragbaren Einstellungen (gleich = nichts hochzuladen). */
    private fun hash(snap: JSONObject): Int = snap.getJSONObject("data").toString().hashCode()
    private fun remember(c: Context) = sp(c).edit().putInt("hash", hash(snapshot(c))).apply()

    /** Regelmäßig aufrufen (z. B. alle 10 s) – holt höchstens jede Minute. */
    fun tick(c: Context, changed: () -> Unit) {
        if (code(c).isEmpty()) return
        heartbeat(c)
        if (System.currentTimeMillis() - lastPull < 60_000) return
        lastPull = System.currentTimeMillis()
        pull(c, changed)
    }

    /** Nur das PC-Terminal (Master) gibt Element-Positionen für alle Geräte vor. */
    private val MASTER_ONLY = setOf("layout")

    private fun snapshot(c: Context, forAll: Boolean = false): JSONObject {
        val data = JSONObject()
        for (st in STORES) {
            val so = JSONObject()
            for ((k, v) in c.getSharedPreferences(st, Context.MODE_PRIVATE).all) {
                if (local(k) || (forAll && k in MASTER_ONLY)) continue
                val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> continue }
                if (v is String && v.length > 20_000) continue
                so.put(k, JSONObject().put("t", t).put("v", v))
            }
            data.put(st, so)
        }
        return JSONObject().put("ts", System.currentTimeMillis()).put("dev", dev(c)).put("data", data)
    }

    private fun apply(c: Context, data: JSONObject): Int {
        var n = 0
        applying = true
        try {
            for (st in STORES) {
                val so = data.optJSONObject(st) ?: continue
                val e = c.getSharedPreferences(st, Context.MODE_PRIVATE).edit()
                for (k in so.keys()) {
                    if (local(k)) continue
                    val j = so.getJSONObject(k)
                    when (j.getString("t")) {
                        "b" -> e.putBoolean(k, j.getBoolean("v"))
                        "i" -> e.putInt(k, j.getInt("v"))
                        "l" -> e.putLong(k, j.getLong("v"))
                        "f" -> e.putFloat(k, j.getDouble("v").toFloat())
                        "s" -> e.putString(k, j.getString("v"))
                    }
                    n++
                }
                e.commit()
            }
        } finally { applying = false }
        Ui.ACC = c.getSharedPreferences("home", Context.MODE_PRIVATE).getInt("accent", Ui.ACC)
        return n
    }

    private fun ok(c: Context) = sp(c).edit().putLong("ok", System.currentTimeMillis()).putString("err", "").apply()
    private fun fail(c: Context, e: Exception) = sp(c).edit().putString("err", e.message ?: "Fehler").apply()

    /** Neue Sync-Gruppe mit den Einstellungen dieses Geräts anlegen. done(code oder null). */
    fun create(c: Context, done: (String?) -> Unit) {
        io.execute {
            val code = try {
                val id = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8)
                val snap = snapshot(c)
                http("PUT", url(id), snap.toString())
                sp(c).edit().putString("code", id).putLong("applied", snap.getLong("ts")).putInt("hash", hash(snap)).apply()
                ok(c); id
            } catch (e: Exception) { fail(c, e); null }
            main.post { done(code) }
        }
    }

    /** Vorhandener Gruppe beitreten: deren Einstellungen übernehmen. done(Anzahl Werte oder -1). */
    fun join(c: Context, code: String, done: (Int) -> Unit) {
        val id = code.trim().trimEnd('/').substringAfterLast('/')
        io.execute {
            val n = try {
                val body = http("GET", url(id), null).first
                if (body.isBlank() || body.trim() == "null") throw RuntimeException("Code nicht gefunden")
                val o = JSONObject(body)
                val cnt = apply(c, o.optJSONObject("data") ?: JSONObject())
                sp(c).edit().putString("code", id).putLong("applied", o.optLong("ts")).putLong("appliedOv", 0L).apply()
                remember(c); ok(c); push(c) {}; heartbeat(c); cnt
            } catch (e: Exception) { fail(c, e); -1 }
            main.post { done(n) }
        }
    }

    fun leave(c: Context) { sp(c).edit().remove("code").remove("applied").apply() }

    /** Eigene Einstellungen hochladen – als Override NUR für dieses Gerät (PC-Terminal kann sie dort einzeln ändern). */
    fun push(c: Context, force: Boolean = false, done: (Boolean) -> Unit) {
        val id = code(c); if (id.isEmpty()) { done(false); return }
        io.execute {
            val r = try {
                val snap = snapshot(c)
                if (!force && hash(snap) == sp(c).getInt("hash", 0)) true else {
                    lastPush = System.currentTimeMillis()
                    http("PUT", ovUrl(id, dev(c)), snap.toString())
                    sp(c).edit().putInt("hash", hash(snap)).apply()
                    ok(c); true
                }
            } catch (e: Exception) { fail(c, e); false }
            main.post { done(r) }
        }
    }

    /** Eigene Einstellungen an ALLE Geräte senden (gemeinsame Basis). */
    fun pushAll(c: Context, done: (Boolean) -> Unit) {
        val id = code(c); if (id.isEmpty()) { done(false); return }
        io.execute {
            val r = try {
                // PATCH statt PUT: vom Master gesetztes Layout bleibt erhalten
                val s = snapshot(c, forAll = true); val d = s.getJSONObject("data")
                for (st in STORES) d.optJSONObject(st)?.let { http("PATCH", "$DB/dayos/$id/shared/data/$st.json", it.toString()) }
                http("PATCH", url(id), JSONObject().put("ts", s.getLong("ts")).put("dev", s.getString("dev")).toString()); ok(c); true
            } catch (e: Exception) { fail(c, e); false }
            main.post { done(r) }
        }
    }

    /** Neuere Einstellungen von einem anderen Gerät holen. changed() nur, wenn etwas übernommen wurde. */
    fun pull(c: Context, changed: () -> Unit) {
        val id = code(c); if (id.isEmpty()) return
        io.execute {
            try {
                val p = sp(c); var did = false
                // 1) Gemeinsame Einstellungen (alle Geräte)
                val body = http("GET", url(id), null).first
                if (body.isNotBlank() && body.trim() != "null") {
                    val o = JSONObject(body); val ts = o.optLong("ts")
                    if (ts > p.getLong("applied", 0L) && o.optString("dev") != dev(c)) {
                        o.optJSONObject("data")?.let { apply(c, it) }
                        p.edit().putLong("applied", ts).apply(); remember(c); did = true
                    }
                }
                // 2) Override NUR für dieses Gerät (vom PC-Terminal) – wird zuletzt angewendet, gewinnt
                val ob = http("GET", ovUrl(id, dev(c)), null).first
                if (ob.isNotBlank() && ob.trim() != "null") {
                    val o = JSONObject(ob); val ts = o.optLong("ts")
                    if (ts > p.getLong("appliedOv", 0L) && o.optString("dev") != dev(c)) {
                        o.optJSONObject("data")?.let { apply(c, it) }
                        p.edit().putLong("appliedOv", ts).apply(); did = true
                    }
                }
                if (did) main.post { changed() }
                ok(c)
            } catch (e: Exception) { fail(c, e) }
        }
    }

    /** Einfacher HTTP-Aufruf: (Antwort, Location-Header). */
    private fun http(method: String, url: String, body: String?): Pair<String, String?> {
        val con = URL(url).openConnection() as HttpURLConnection
        if (method == "PATCH") { con.requestMethod = "POST"; con.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
        else con.requestMethod = method
        con.connectTimeout = 10_000; con.readTimeout = 10_000
        con.setRequestProperty("Content-Type", "application/json")
        con.setRequestProperty("Accept", "application/json")
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
        try {
            if (body != null) { con.doOutput = true; con.outputStream.use { it.write(body.toByteArray()) } }
            val rc = con.responseCode
            if (rc !in 200..299) throw RuntimeException("Server antwortet $rc")
            val txt = con.inputStream.bufferedReader().use { it.readText() }
            return txt to (con.getHeaderField("Location") ?: con.getHeaderField("X-jsonblob"))
        } finally { con.disconnect() }
    }
}
