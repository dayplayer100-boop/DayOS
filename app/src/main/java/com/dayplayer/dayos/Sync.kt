package com.dayplayer.dayos

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Geräte-Sync (Schema v2, Regeln in SyncMerge / desktop/hub/merge.js).
 *
 * - Jedes Feld trägt Zeit + Gerät; pro Feld gewinnt die neueste Änderung (kein Überschreiben ganzer Einstellungs-Pakete mehr).
 * - Läuft das PC-Programm (DayOS Master) im selben WLAN, verbindet sich das Gerät per WebSocket mit dem PC-Hub: Änderungen kommen in < 1 s an.
 * - Sonst Firebase (dayos/{code}/v2) als Weg über das Internet. Der PC-Hub spiegelt beides.
 * - Aussehen (Farben, Chart-Stil, Anzeige-Schalter) gilt je Gerätetyp: Profil "phone" bzw. "tablet".
 * - Journal je Eintrag, Demo-Konto als Ganzes. Kacheln, Drehung, zuletzt offener Chart bleiben pro Gerät.
 */
object Sync {
    private const val DB = "https://dayos-cd6f8-default-rtdb.europe-west1.firebasedatabase.app"
    val STORES = listOf("home", "trading", "split")

    /** Bleibt pro Gerät: Kachel-Anordnung, Größen, Drehung, zuletzt offener Chart, Journal (eigener Abschnitt), interne Merker. */
    private val LOCAL = setOf(
        "tiles", "cols", "tileH2", "clockSize", "rotMode", "lockView", "stayOn", "eveBright", "eveOn",
        "lastBackup", "askedVer", "sel", "tf", "journal", "tpTools", "tpWatch", "tpHead"
    )
    private fun local(k: String) = k in LOCAL || k.startsWith("seen") || k.startsWith("mig") || k.startsWith("use:")

    /** Aussehen: je Gerätetyp eigenes Profil (am PC im Geräte-Studio einstellbar). */
    val APPEAR = setOf(
        "home:accent", "home:saverClockStyle", "home:saverBg", "home:saverInk",
        "trading:chTheme", "trading:chStyle", "trading:chGrid", "trading:gridColor", "trading:gridW", "trading:chOhlc", "trading:chWm",
        "trading:chCd", "trading:chSessBg", "trading:chSessLbl", "trading:wmSize", "trading:wmAlpha", "trading:wmPos",
        "trading:showTools", "trading:favBar", "trading:layout"
    )

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<SharedPreferences.OnSharedPreferenceChangeListener>()
    private lateinit var app: Context
    /** Was der Sync selbst geschrieben hat – der Beobachter meldet es (verzögert) und darf es nicht zurückschicken. */
    private val ownWrites = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private var onChanged: (() -> Unit)? = null

    private fun sp(c: Context) = c.getSharedPreferences("sync", Context.MODE_PRIVATE)
    fun code(c: Context): String = sp(c).getString("code", "") ?: ""
    fun lastOk(c: Context): Long = sp(c).getLong("ok", 0L)
    fun lastErr(c: Context): String = sp(c).getString("err", "") ?: ""
    private fun dev(c: Context): String {
        val p = sp(c)
        return p.getString("dev", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("dev", it).apply() }
    }
    private fun kind(c: Context) = if (c.resources.getBoolean(R.bool.is_tablet)) "tablet" else "phone"
    private fun ok(c: Context) = sp(c).edit().putLong("ok", System.currentTimeMillis()).putString("err", "").apply()
    private fun fail(c: Context, e: Exception) = sp(c).edit().putString("err", e.message ?: "Fehler").apply()

    // ---------- Stempel je Feld (Zeit, Gerät) ----------
    private var stamps: JSONObject? = null
    private fun st(c: Context): JSONObject = stamps ?: JSONObject(sp(c).getString("kts", "{}") ?: "{}").also { stamps = it }
    private fun stamp(c: Context, k: String): SyncMerge.Stamp? = SyncMerge.decode(st(c).optString(k, null))
    private fun setStamp(c: Context, k: String, s: SyncMerge.Stamp) { st(c).put(k, SyncMerge.encode(s)) }
    private fun saveStamps(c: Context) { sp(c).edit().putString("kts", st(c).toString()).apply() }
    private val now get() = System.currentTimeMillis()

    /** Status für die Einstellungen, z. B. „LAN · PC live · 12 ms“ oder „Internet (Firebase)“. */
    fun status(c: Context): String = when {
        code(c).isEmpty() -> "aus"
        lan.open -> "LAN · ${lan.hubName.ifEmpty { "PC" }} live" + (if (lan.rtt >= 0) " · ${lan.rtt} ms" else "")
        else -> "Internet (Firebase)" + (if (lan.lastTry > 0) " · PC-Hub nicht erreichbar" else "")
    }
    /** Feste PC-Adresse (z. B. 192.168.1.20), falls der PC nicht automatisch gefunden wird. Leer = automatisch. */
    fun hubAddr(c: Context): String = sp(c).getString("hub", "") ?: ""
    fun setHubAddr(c: Context, a: String) { sp(c).edit().putString("hub", a.trim()).apply(); lan.close(); lan.nextTry = 0L }

    // ---------- Beobachten ----------
    fun init(c: Context) {
        app = c.applicationContext
        for (store in STORES + "demo") {
            val l = SharedPreferences.OnSharedPreferenceChangeListener { p, k ->
                if (k == null || code(app).isEmpty()) return@OnSharedPreferenceChangeListener
                val sk = "$store:$k"
                val v = p.all[k]
                val own = ownWrites[sk]
                if (own != null && own == v) { ownWrites.remove(sk); return@OnSharedPreferenceChangeListener }
                if (store == "demo" && k != "acc") return@OnSharedPreferenceChangeListener
                if (store != "demo" && local(k) && sk != "trading:journal") return@OnSharedPreferenceChangeListener
                io.execute { localChange(sk) }
            }
            listeners.add(l)   // festhalten, sonst räumt Android den Beobachter weg
            app.getSharedPreferences(store, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(l)
        }
    }

    /** Demo-Konto ohne die Felder, die sich mit jedem Kurs ändern: nur echte Änderungen gehen an andere Geräte. */
    private var demoCore: String? = null
    private fun core(s: String?) = (s ?: "").replace(Regex("\"(checked|last)\":[^,}]*,?"), "")

    private fun localChange(sk: String) {
        if (sk == "demo:acc") {
            val k = core(app.getSharedPreferences("demo", Context.MODE_PRIVATE).getString("acc", null))
            if (k == demoCore) return
            demoCore = k
        }
        val c = app; val t = SyncMerge.Stamp(now, dev(c))
        if (sk == "trading:journal") journalLocal(c, t) else setStamp(c, if (sk == "demo:acc") "demo" else sk, t)
        saveStamps(c); dirty = true
        main.removeCallbacks(sendLater); main.postDelayed(sendLater, if (lan.open) 300L else 1000L)
    }

    @Volatile private var dirty = false
    @Volatile private var lastCloudPush = 0L
    private val sendLater = object : Runnable {
        override fun run() {
            if (!dirty) return
            if (lan.open) { io.execute { lan.sendPatch() }; return }
            val wait = 3_000 - (now - lastCloudPush)      // übers Internet höchstens alle 3 s
            if (wait > 0) { main.removeCallbacks(this); main.postDelayed(this, wait); return }
            io.execute { cloudPush(app, false) }
        }
    }

    // ---------- Journal: Fingerabdruck je Eintrag, damit nur Geändertes/Gelöschtes übertragen wird ----------
    private fun journalArr(c: Context) = try { JSONArray(c.getSharedPreferences("trading", Context.MODE_PRIVATE).getString("journal", "[]")) } catch (e: Exception) { JSONArray() }
    private fun journalLocal(c: Context, t: SyncMerge.Stamp) {
        val a = journalArr(c); val nowH = HashMap<String, Int>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { nowH[it.optLong("id").toString()] = it.toString().hashCode() }
        val beforeO = JSONObject(sp(c).getString("jsig", "{}") ?: "{}"); val before = HashMap<String, Int>()
        for (k in beforeO.keys()) before[k] = beforeO.getInt(k)
        val (ch, del) = SyncMerge.journalChanges(nowH, before)
        for (id in ch) setStamp(c, "j:$id", t)
        val jd = JSONObject(sp(c).getString("jdel", "{}") ?: "{}")
        for (id in del) { jd.put(id, t.u); st(c).remove("j:$id") }
        sp(c).edit().putString("jsig", JSONObject(nowH as Map<*, *>).toString()).putString("jdel", jd.toString()).apply()
    }

    // ---------- Eigenen Stand als Dokument (alles oder nur Änderungen seit 'since') ----------
    private fun typed(v: Any?): Pair<String, Any>? = when (v) {
        is Boolean -> "b" to v; is Int -> "i" to v; is Long -> "l" to v; is Float -> "f" to v.toDouble()
        is String -> if (v.length > 200_000) null else "s" to v
        else -> null
    }

    private fun doc(c: Context, since: Long = -1): JSONObject {
        val me = dev(c); val myKind = kind(c)
        val settings = JSONObject(); val prof = JSONObject()
        for (store in STORES) for ((k, v) in c.getSharedPreferences(store, Context.MODE_PRIVATE).all) {
            val sk = "$store:$k"
            if (local(k) || !SyncMerge.okKey(sk)) continue
            val (t, vv) = typed(v) ?: continue
            val s = stamp(c, sk) ?: SyncMerge.Stamp(1, me)     // nie geändert = ältester Stand, jede echte Änderung gewinnt
            if (s.u <= since) continue
            (if (sk in APPEAR) prof else settings).put(sk, JSONObject().put("t", t).put("v", vv).put("u", s.u).put("d", s.d))
        }
        val items = JSONObject(); val a = journalArr(c)
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue; val id = o.optLong("id").toString()
            val s = stamp(c, "j:$id") ?: SyncMerge.Stamp(1, me)
            if (s.u > since) items.put(id, JSONObject().put("v", o).put("u", s.u).put("d", s.d))
        }
        val del = JSONObject(); val jd = JSONObject(sp(c).getString("jdel", "{}") ?: "{}")
        for (id in jd.keys()) if (jd.getLong(id) > since) del.put(id, jd.getLong(id))
        val d = JSONObject().put("schemaVersion", SyncMerge.SCHEMA).put("settings", settings)
            .put("profiles", JSONObject().put(myKind, prof)).put("journal", JSONObject().put("items", items).put("del", del))
        c.getSharedPreferences("demo", Context.MODE_PRIVATE).getString("acc", null)?.let { acc ->
            val s = stamp(c, "demo") ?: SyncMerge.Stamp(1, me)
            if (s.u > since) d.put("demo", JSONObject().put("v", acc).put("u", s.u).put("d", s.d))
        }
        return d
    }

    // ---------- Fremden Stand übernehmen (nur neuere Felder) ----------
    private fun applyDoc(c: Context, d: JSONObject): Int {
        if (d.optInt("schemaVersion", SyncMerge.SCHEMA) > SyncMerge.SCHEMA) throw RuntimeException("PC/anderes Gerät hat neuere Sync-Version – bitte DayOS aktualisieren")
        var n = 0
        val editors = HashMap<String, SharedPreferences.Editor>()
        fun put(sk: String, e: JSONObject): Boolean {
            val i = sk.indexOf(':'); if (i < 0) return false
            val store = sk.substring(0, i); val k = sk.substring(i + 1)
            if (store !in STORES || local(k)) return false
            val rs = SyncMerge.Stamp(e.optLong("u"), e.optString("d"))
            if (!SyncMerge.newer(stamp(c, sk), rs)) return false
            val ed = editors.getOrPut(store) { c.getSharedPreferences(store, Context.MODE_PRIVATE).edit() }
            val v: Any = when (e.optString("t")) {
                "b" -> e.getBoolean("v"); "i" -> e.getInt("v"); "l" -> e.getLong("v"); "f" -> e.getDouble("v").toFloat(); "s" -> e.getString("v")
                else -> return false
            }
            when (v) { is Boolean -> ed.putBoolean(k, v); is Int -> ed.putInt(k, v); is Long -> ed.putLong(k, v); is Float -> ed.putFloat(k, v); is String -> ed.putString(k, v) }
            ownWrites[sk] = v; setStamp(c, sk, rs); return true
        }
        d.optJSONObject("settings")?.let { s -> for (sk in s.keys()) if (sk !in APPEAR && put(sk, s.getJSONObject(sk))) n++ }
        d.optJSONObject("profiles")?.optJSONObject(kind(c))?.let { s -> for (sk in s.keys()) if (sk in APPEAR && put(sk, s.getJSONObject(sk))) n++ }
        for (ed in editors.values) ed.commit()
        d.optJSONObject("journal")?.let { n += applyJournal(c, it) }
        d.optJSONObject("demo")?.let { e ->
            val rs = SyncMerge.Stamp(e.optLong("u"), e.optString("d"))
            if (SyncMerge.newer(stamp(c, "demo"), rs)) {
                val v = e.getString("v"); ownWrites["demo:acc"] = v
                c.getSharedPreferences("demo", Context.MODE_PRIVATE).edit().putString("acc", v).commit(); setStamp(c, "demo", rs); n++
            }
        }
        if (n > 0) { saveStamps(c); Ui.ACC = c.getSharedPreferences("home", Context.MODE_PRIVATE).getInt("accent", Ui.ACC) }
        return n
    }

    private fun applyJournal(c: Context, j: JSONObject): Int {
        val items = j.optJSONObject("items") ?: JSONObject(); val del = j.optJSONObject("del") ?: JSONObject()
        if (items.length() == 0 && del.length() == 0) return 0
        val a = journalArr(c); val byId = LinkedHashMap<String, JSONObject>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { byId[it.optLong("id").toString()] = it }
        val local = byId.keys.associateWith { stamp(c, "j:$it") ?: SyncMerge.Stamp(1, dev(c)) }
        val jd = JSONObject(sp(c).getString("jdel", "{}") ?: "{}")
        val localDel = jd.keys().asSequence().associateWith { jd.getLong(it) }
        val remote = items.keys().asSequence().associateWith { val e = items.getJSONObject(it); SyncMerge.Stamp(e.optLong("u"), e.optString("d")) }
        val remoteDel = del.keys().asSequence().associateWith { del.getLong(it) }
        val plan = SyncMerge.planJournal(local, localDel, remote, remoteDel)
        if (plan.take.isEmpty() && plan.drop.isEmpty()) { remoteDel.forEach { (id, u) -> if (jd.optLong(id, -1) < u) jd.put(id, u) }; sp(c).edit().putString("jdel", jd.toString()).apply(); return 0 }
        for (id in plan.take) { byId[id] = items.getJSONObject(id).getJSONObject("v"); setStamp(c, "j:$id", remote.getValue(id)) }
        for (id in plan.drop) { byId.remove(id); st(c).remove("j:$id") }
        remoteDel.forEach { (id, u) -> if (jd.optLong(id, -1) < u) jd.put(id, u) }
        val out = JSONArray(byId.values.sortedByDescending { it.optLong("t") }).toString()
        ownWrites["trading:journal"] = out
        c.getSharedPreferences("trading", Context.MODE_PRIVATE).edit().putString("journal", out).commit()
        val sig = JSONObject(); byId.forEach { (id, o) -> sig.put(id, o.toString().hashCode()) }
        sp(c).edit().putString("jsig", sig.toString()).putString("jdel", jd.toString()).apply()
        return plan.take.size + plan.drop.size
    }

    private fun changed(n: Int) { if (n > 0) main.post { onChanged?.invoke(); Demo.onChange?.invoke() } }

    // ---------- PC-Hub im WLAN (WebSocket, Neuverbindung mit wachsendem Abstand) ----------
    private val lan = Lan()
    private class Lan {
        val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        @Volatile var ws: WebSocket? = null
        @Volatile var open = false
        @Volatile var hubName = ""
        @Volatile var rtt = -1L
        @Volatile var lastTry = 0L
        @Volatile var nextTry = 0L
        var back = 2_000L
        var sentAt = 0L
        var cands: List<String> = emptyList()
        var ci = 0

        fun close() { open = false; ws?.close(1000, null); ws = null }

        fun connect(c: Context, addr: String) {
            lastTry = System.currentTimeMillis()
            val req = Request.Builder().url("ws://$addr/ws?code=${code(c)}&dev=${dev(c)}").build()
            ws = http.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(w: WebSocket, r: Response) {
                    io.execute {
                        open = true; back = 2_000L; sp(c).edit().putString("hubOk", addr).apply()
                        val since = sentAt.takeIf { it > 0 } ?: -1
                        w.send(JSONObject().put("type", "hello").put("dev", dev(c)).put("kind", kind(c)).put("name", android.os.Build.MODEL)
                            .put("doc", doc(c, since)).toString())
                        sentAt = System.currentTimeMillis(); dirty = false
                    }
                }
                override fun onMessage(w: WebSocket, text: String) {
                    io.execute {
                        try {
                            val m = JSONObject(text)
                            when (m.optString("type")) {
                                "doc", "patch" -> { hubName = m.optJSONObject("hub")?.optString("name") ?: hubName; changed(applyDoc(c, m.getJSONObject("doc"))); ok(c) }
                                "ack" -> ok(c)
                                "pong" -> rtt = System.currentTimeMillis() - m.optLong("t")
                                "error" -> sp(c).edit().putString("err", m.optString("error")).apply()
                            }
                        } catch (e: Exception) { fail(c, e) }
                    }
                }
                override fun onClosed(w: WebSocket, code: Int, reason: String) = lost(w)
                override fun onFailure(w: WebSocket, t: Throwable, r: Response?) = lost(w)
            })
        }
        fun lost(w: WebSocket) {
            if (ws !== w) return
            open = false; ws = null; ci++
            nextTry = System.currentTimeMillis() + back; back = (back * 2).coerceAtMost(60_000L)
        }
        fun ping() { if (open) ws?.send(JSONObject().put("type", "ping").put("t", System.currentTimeMillis()).toString()) }
        fun sendPatch() {
            val w = ws ?: return; if (!open) return
            val t = System.currentTimeMillis(); val d = doc(app, sentAt - 1)
            if (w.send(JSONObject().put("type", "patch").put("doc", d).toString())) { sentAt = t; dirty = false }
        }
    }

    /** PC-Adresse: feste Eingabe, sonst die, die der PC-Hub in Firebase meldet (dayos/{code}/hub). */
    private fun discover(c: Context): List<String> {
        hubAddr(c).takeIf { it.isNotEmpty() }?.let { return listOf(if (':' in it) it else "$it:8787") }
        val o = try { JSONObject(http("GET", "$DB/dayos/${code(c)}/hub.json", null)) } catch (e: Exception) { return emptyList() }
        if (now - o.optLong("ts") > 10 * 60_000L) return emptyList()           // PC seit 10 Min nicht gemeldet
        val port = o.optInt("port", 8787); val ips = o.optJSONArray("ips") ?: return emptyList()
        val last = sp(c).getString("hubOk", null)
        val l = (0 until ips.length()).map { "${ips.getString(it)}:$port" }
        return if (last != null && last in l) listOf(last) + (l - last) else l
    }

    // ---------- Internet (Firebase) ----------
    private fun fb(c: Context, p: String) = "$DB/dayos/${code(c)}/$p.json"

    private fun cloudPull(c: Context, force: Boolean = false): Int {
        val u = http("GET", fb(c, "v2/updatedAt"), null).trim().toLongOrNull() ?: 0L
        if (!force && u <= sp(c).getLong("cloudAt", 0L)) return 0
        val body = http("GET", fb(c, "v2"), null)
        val n = if (body.isBlank() || body.trim() == "null") fromV1(c) else applyDoc(c, JSONObject(body))
        sp(c).edit().putLong("cloudAt", u).apply()
        return n
    }

    /** Alte Gruppe (vor Schema v2): Werte einmal übernehmen. */
    private fun fromV1(c: Context): Int {
        val b = http("GET", fb(c, "shared"), null); if (b.isBlank() || b.trim() == "null") return 0
        val o = JSONObject(b); val ts = o.optLong("ts", 1); val data = o.optJSONObject("data") ?: return 0
        val s = JSONObject()
        for (store in data.keys()) data.optJSONObject(store)?.let { so -> for (k in so.keys()) so.optJSONObject(k)?.let { e -> s.put("$store:$k", JSONObject(e.toString()).put("u", ts).put("d", "v1")) } }
        val prof = JSONObject(); for (k in APPEAR) if (s.has(k)) prof.put(k, s.get(k))
        return applyDoc(c, JSONObject().put("settings", s).put("profiles", JSONObject().put(kind(c), prof)))
    }

    private fun cloudPush(c: Context, all: Boolean) {
        val since = if (all) -1 else sp(c).getLong("cloudSent", 0L) - 1
        val t = now; val d = doc(c, since); val p = JSONObject(); var mx = 0L
        fun e(path: String, o: JSONObject) { p.put(path, o); mx = maxOf(mx, o.optLong("u")) }
        d.getJSONObject("settings").let { s -> for (k in s.keys()) e("settings/$k", s.getJSONObject(k)) }
        d.getJSONObject("profiles").let { ps -> for (kd in ps.keys()) ps.getJSONObject(kd).let { s -> for (k in s.keys()) e("profiles/$kd/$k", s.getJSONObject(k)) } }
        d.getJSONObject("journal").let { j ->
            j.getJSONObject("items").let { s -> for (k in s.keys()) e("journal/items/$k", s.getJSONObject(k)) }
            j.getJSONObject("del").let { s -> for (k in s.keys()) { p.put("journal/del/$k", s.getLong(k)); p.put("journal/items/$k", JSONObject.NULL); mx = maxOf(mx, s.getLong(k)) } }
        }
        d.optJSONObject("demo")?.let { e("demo", it) }
        try {
            if (p.length() > 0) {
                val cur = http("GET", fb(c, "v2/updatedAt"), null).trim().toLongOrNull() ?: 0L
                val at = maxOf(cur + 1, mx)      // immer höher, auch bei nachgehender Uhr – sonst merken es die anderen nicht
                p.put("updatedAt", at).put("schemaVersion", SyncMerge.SCHEMA)
                http("PATCH", fb(c, "v2"), p.toString())
                if (cur <= sp(c).getLong("cloudAt", 0L)) sp(c).edit().putLong("cloudAt", at).apply()      // eigene Änderung nicht zurückladen
            }
            lastCloudPush = t; dirty = false; sp(c).edit().putLong("cloudSent", t).apply(); ok(c)
        } catch (e: Exception) { fail(c, e) }
    }

    // ---------- Öffentliche Schnittstelle (wie bisher) ----------

    /** Dieses Gerät in der Gruppe anmelden, damit das PC-Terminal es sieht. */
    fun heartbeat(c: Context) {
        val id = code(c); if (id.isEmpty()) return
        io.execute {
            try {
                val info = JSONObject().put("model", android.os.Build.MODEL).put("kind", kind(c)).put("version", Updater.currentName(c))
                    .put("lastSeen", System.currentTimeMillis()).put("via", if (lan.open) "lan" else "cloud")
                c.getSharedPreferences("dev", Context.MODE_PRIVATE).getString("geom", null)?.let { info.put("chart", JSONObject(it)) }
                c.getSharedPreferences("trading", Context.MODE_PRIVATE).let { t ->
                    info.put("sel", t.getString("sel", "BTC")).put("tf", t.getString("tf", "15m")).put("ex", t.getString("ex", "Binance"))
                }
                http("PATCH", "$DB/dayos/$id/devices/${dev(c)}.json", info.toString())
            } catch (e: Exception) { }
        }
    }

    // ---------- Sofort-Meldung von Firebase (Server-Sent Events), solange DayOS offen ist ----------
    private val sseHttp by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(75, TimeUnit.SECONDS).build() }
    @Volatile private var sse: okhttp3.Call? = null
    @Volatile private var sseNext = 0L
    private fun listen(c: Context) {
        val want = App.resumed != null && !lan.open
        if (!want) { sse?.cancel(); sse = null; return }
        if (sse != null || now < sseNext) return
        val id = code(c)
        val call = sseHttp.newCall(Request.Builder().url("$DB/dayos/$id/v2/updatedAt.json").header("Accept", "text/event-stream").build())
        sse = call
        Thread {
            try {
                call.execute().use { r ->
                    val src = r.body?.source() ?: return@use
                    while (r.isSuccessful && code(c) == id) {
                        val l = src.readUtf8Line() ?: break
                        if (!l.startsWith("data: {")) continue
                        val u = try { JSONObject(l.substring(6)).optLong("data") } catch (e: Exception) { 0L }
                        if (u > sp(c).getLong("cloudAt", 0L)) io.execute { try { changed(cloudPull(c)); ok(c) } catch (e: Exception) { fail(c, e) } }
                    }
                }
            } catch (e: Exception) { }
            sseNext = now + 5_000; if (sse === call) sse = null
        }.start()
    }

    @Volatile private var lastPull = 0L
    @Volatile private var lastBeat = 0L

    /** Alle 10 s aufrufen: PC-Hub suchen/halten, sonst übers Internet abgleichen. */
    fun tick(c: Context, changed: () -> Unit) {
        if (code(c).isEmpty()) return
        onChanged = changed
        listen(c)
        if (now - lastBeat > 60_000L) { lastBeat = now; heartbeat(c) }
        io.execute {
            if (lan.open) lan.ping()
            else if (now >= lan.nextTry && lan.ws == null) {
                if (lan.cands.isEmpty() || lan.ci >= lan.cands.size) { lan.cands = discover(c); lan.ci = 0 }
                if (lan.cands.isNotEmpty()) lan.connect(c, lan.cands[lan.ci]) else lan.nextTry = now + 60_000L
            }
            // Internet: ohne PC alle 15 s, mit PC nur jede Minute (der Hub gleicht ohnehin ab)
            if (now - lastPull >= if (lan.open) 60_000L else 15_000L) {
                lastPull = now
                try { changed(cloudPull(c)); ok(c) } catch (e: Exception) { fail(c, e) }
                if (dirty && !lan.open && now - lastCloudPush > 3_000L) cloudPush(c, false)
            }
        }
    }

    /** Neue Sync-Gruppe mit den Einstellungen dieses Geräts anlegen. done(code oder null). */
    fun create(c: Context, done: (String?) -> Unit) {
        io.execute {
            val code = try {
                val id = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 8)
                sp(c).edit().putString("code", id).apply()
                touchAll(c); cloudPush(c, true)
                if (lastErr(c).isNotEmpty()) throw RuntimeException(lastErr(c))
                ok(c); id
            } catch (e: Exception) { sp(c).edit().remove("code").apply(); fail(c, e); null }
            main.post { done(code) }
        }
    }

    /** Vorhandener Gruppe beitreten: deren Einstellungen übernehmen. done(Anzahl Werte oder -1). */
    fun join(c: Context, code: String, done: (Int) -> Unit) {
        val id = code.trim().trimEnd('/').substringAfterLast('/')
        io.execute {
            val n = try {
                val probe = http("GET", "$DB/dayos/$id.json?shallow=true", null)
                if (probe.isBlank() || probe.trim() == "null") throw RuntimeException("Code nicht gefunden")
                sp(c).edit().putString("code", id).remove("cloudAt").remove("cloudSent").apply()
                lan.close(); lan.cands = emptyList(); lan.nextTry = 0L
                val cnt = cloudPull(c, true)
                cloudPush(c, true); ok(c); heartbeat(c); cnt
            } catch (e: Exception) { fail(c, e); -1 }
            main.post { done(n) }
        }
    }

    fun leave(c: Context) { lan.close(); sp(c).edit().remove("code").remove("cloudAt").remove("cloudSent").apply() }

    /** Alle eigenen Werte als neuesten Stand markieren und senden („Dieses Gerät an alle senden“). */
    fun push(c: Context, force: Boolean = false, done: (Boolean) -> Unit) {
        if (code(c).isEmpty()) { done(false); return }
        io.execute {
            if (force) touchAll(c)
            if (lan.open) { lan.sendPatch() }
            cloudPush(c, force)
            val r = lastErr(c).isEmpty()
            main.post { done(r) }
        }
    }

    fun pushAll(c: Context, done: (Boolean) -> Unit) = push(c, true, done)

    private fun touchAll(c: Context) {
        val t = SyncMerge.Stamp(now, dev(c))
        for (store in STORES) for (k in c.getSharedPreferences(store, Context.MODE_PRIVATE).all.keys) if (!local(k)) setStamp(c, "$store:$k", t)
        val a = journalArr(c); for (i in 0 until a.length()) a.optJSONObject(i)?.let { setStamp(c, "j:" + it.optLong("id"), t) }
        if (c.getSharedPreferences("demo", Context.MODE_PRIVATE).contains("acc")) setStamp(c, "demo", t)
        saveStamps(c)
    }

    /** Einfacher HTTP-Aufruf. */
    private fun http(method: String, url: String, body: String?): String {
        val con = URL(url).openConnection() as HttpURLConnection
        if (method == "PATCH") { con.requestMethod = "POST"; con.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
        else con.requestMethod = method
        con.connectTimeout = 10_000; con.readTimeout = 10_000
        con.setRequestProperty("Content-Type", "application/json")
        con.setRequestProperty("Accept", "application/json")
        try {
            if (body != null) { con.doOutput = true; con.outputStream.use { it.write(body.toByteArray()) } }
            val rc = con.responseCode
            if (rc !in 200..299) throw RuntimeException("Server antwortet $rc")
            return con.inputStream.bufferedReader().use { it.readText() }
        } finally { con.disconnect() }
    }
}
