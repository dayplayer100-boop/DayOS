package com.dayplayer.dayos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Xml
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Wirtschaftstermine (Fed, CPI …) und Krypto-Schlagzeilen – kostenlos, ohne Schlüssel. */
object News {
    class Ev(val t: Long, val title: String, val country: String, val impact: String, val forecast: String, val previous: String)
    class Item(val title: String, val link: String, val t: Long)

    @Volatile var events: List<Ev> = emptyList()
    @Volatile var items: List<Item> = emptyList()
    @Volatile var evAt = 0L
    @Volatile var itAt = 0L
    private val warned = HashSet<String>()

    fun loadEvents(): List<Ev> {
        val a = JSONArray(Net.get("https://nfs.faireconomy.media/ff_calendar_thisweek.json"))
        val out = ArrayList<Ev>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val t = try { java.time.OffsetDateTime.parse(o.getString("date")).toInstant().toEpochMilli() } catch (e: Exception) { continue }
            out.add(Ev(t, o.optString("title"), o.optString("country"), o.optString("impact"), o.optString("forecast"), o.optString("previous")))
        }
        events = out.sortedBy { it.t }; evAt = System.currentTimeMillis()
        return events
    }

    fun loadNews(): List<Item> {
        val xml = Net.get("https://de.cointelegraph.com/rss")
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(xml.reader())
        val out = ArrayList<Item>()
        var inItem = false; var title = ""; var link = ""; var date = ""; var tag = ""
        val df = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH)
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> { tag = p.name; if (tag == "item") { inItem = true; title = ""; link = ""; date = "" } }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (inItem) when (tag) {
                    "title" -> title += p.text; "link" -> link += p.text.trim(); "pubDate" -> date += p.text
                }
                XmlPullParser.END_TAG -> { if (p.name == "item") { inItem = false
                    out.add(Item(title.trim(), link, try { df.parse(date.trim())?.time ?: 0L } catch (e: Exception) { 0L })) }; tag = "" }
            }
            p.nextToken()
        }
        items = out.take(40); itAt = System.currentTimeMillis()
        return items
    }

    fun impactColor(i: String) = when (i) { "High" -> 0xFFEF4444.toInt(); "Medium" -> 0xFFF59E0B.toInt(); else -> Ui.MUT }
    fun impactDe(i: String) = when (i) { "High" -> "hoch"; "Medium" -> "mittel"; "Low" -> "gering"; "Holiday" -> "Feiertag"; else -> i }

    /** Vom App-Takt aufgerufen: Termine nachladen und rechtzeitig warnen. */
    fun tick(ctx: Context, onWarn: (String) -> Unit) {
        val p = Sys.prefs(ctx)
        if (!p.getBoolean("calWarn", true)) return
        if (System.currentTimeMillis() - evAt > 6 * 3_600_000L) { evAt = System.currentTimeMillis(); Thread { try { loadEvents() } catch (e: Exception) { evAt = 0L } }.start(); return }
        val lead = p.getInt("calWarnMin", 30) * 60_000L
        val now = System.currentTimeMillis()
        val onlyUsd = p.getBoolean("calUsd", true)
        for (e in events) {
            if (e.impact != "High" || (onlyUsd && e.country != "USD")) continue
            val d = e.t - now
            if (d in 1..lead) {
                val key = "${e.t}${e.title}"
                if (warned.add(key)) onWarn("📅 In ${d / 60_000 + 1} Min: ${e.country} ${e.title} (hohe Wirkung) – Vorsicht mit neuen Trades")
            }
        }
    }
}

/** Termine + Schlagzeilen. */
class NewsActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var box: LinearLayout
    private var tab = 0
    private val dfDay = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY)
    private val dfTime = SimpleDateFormat("HH:mm", Locale.GERMANY)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(24)) }
        setContentView(withTopBar(ScrollView(this).apply { addView(box) }))
        build(); load()
    }

    override fun onResume() { super.onResume(); Ui.immersive(this) }

    private fun load() {
        io.execute {
            try { News.loadEvents() } catch (e: Exception) { }
            try { News.loadNews() } catch (e: Exception) { }
            main.post { if (!isFinishing) build() }
        }
    }

    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply {
        textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun build() {
        box.removeAllViews()
        box.addView(tv(24f, Ui.INK, "📰 Termine & News", true))
        val tabs = LinearLayout(this); box.addView(tabs)
        Sheet.chips(tabs, listOf("📅 Termine", "🗞 Schlagzeilen", "𝕏 Posts"), tab) { i -> if (i == 2) startActivity(Intent(this, XActivity::class.java)) else { tab = i; build() } }
        if (tab == 0) events() else news()
    }

    private fun events() {
        val p = Sys.prefs(this)
        val fr = LinearLayout(this); box.addView(fr)
        Sheet.chips(fr, listOf("Nur USD", "Alle Länder"), if (p.getBoolean("calUsd", true)) 0 else 1) { i -> p.edit().putBoolean("calUsd", i == 0).apply(); build() }
        val onlyUsd = p.getBoolean("calUsd", true)
        val l = News.events.filter { (!onlyUsd || it.country == "USD") && it.impact != "Low" }
        if (l.isEmpty()) { box.addView(tv(15f, Ui.MUT, if (News.evAt == 0L) "Lade …" else "Keine wichtigen Termine diese Woche.")); return }
        val now = System.currentTimeMillis()
        l.firstOrNull { it.t > now && it.impact == "High" }?.let { nx ->
            val m = (nx.t - now) / 60_000
            box.addView(tv(15f, Ui.BG, "⏳ Nächster wichtiger Termin in " + (if (m >= 60) "${m / 60} h ${m % 60} Min" else "$m Min") + ": ${nx.country} ${nx.title}", true).apply {
                background = Ui.bg(0xFFEF4444.toInt(), dpf(10f)); setPadding(dp(12), dp(10), dp(12), dp(10))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(4) })
        }
        var day = ""
        for (e in l) {
            val d = dfDay.format(Date(e.t))
            if (d != day) { day = d; box.addView(tv(14f, Ui.ACC, d, true).apply { setPadding(0, dp(14), 0, dp(4)) }) }
            val r = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8))
                background = Ui.bg(Ui.CARD, dpf(10f)); alpha = if (e.t < now) 0.5f else 1f
            }
            r.addView(tv(15f, Ui.INK, dfTime.format(Date(e.t)), true), LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT))
            r.addView(tv(12f, Ui.BG, e.country, true).apply { background = Ui.bg(News.impactColor(e.impact), dpf(6f)); setPadding(dp(6), dp(2), dp(6), dp(2)) })
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
            t.addView(tv(15f, Ui.INK, e.title))
            t.addView(tv(12f, Ui.MUT, "Wirkung ${News.impactDe(e.impact)}" + (if (e.forecast.isNotEmpty()) " · Prognose ${e.forecast}" else "") + (if (e.previous.isNotEmpty()) " · vorher ${e.previous}" else "")))
            r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) })
        }
        box.addView(tv(11f, Ui.MUT, "Quelle: Forex Factory Wochenkalender. Zeiten in deiner Zeitzone.").apply { setPadding(0, dp(10), 0, 0) })
    }

    private fun news() {
        val l = News.items
        if (l.isEmpty()) { box.addView(tv(15f, Ui.MUT, if (News.itAt == 0L) "Lade …" else "Keine Schlagzeilen.")); return }
        val now = System.currentTimeMillis()
        for (n in l) {
            val ago = if (n.t > 0) { val m = (now - n.t) / 60_000; if (m >= 1440) "vor ${m / 1440} T" else if (m >= 60) "vor ${m / 60} h" else "vor $m Min" } else ""
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)); background = Ui.bg(Ui.CARD, dpf(10f))
                setOnClickListener {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(n.link))) }
                    catch (e: Exception) { Toast.makeText(this@NewsActivity, "Kein Browser installiert", Toast.LENGTH_SHORT).show() }
                }
            }
            r.addView(tv(15f, Ui.INK, n.title))
            r.addView(tv(12f, Ui.MUT, "$ago · Cointelegraph"))
            box.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
    }
}

/**
 * Posts von X (Twitter) – ausgewählte Accounts als Live-Feed in einem eingebauten Browser.
 * X gibt seine Daten nicht kostenlos per Schnittstelle her; nach einmaligem Anmelden bleibt man eingeloggt.
 */
class XActivity : Activity() {
    companion object {
        val GROUPS = linkedMapOf(
            "Krypto" to "WatcherGuru,tier10k,WuBlockchain,lookonchain,whale_alert,CoinDesk,Cointelegraph",
            "Finanzmarkt" to "DeItaone,FirstSquawk,LiveSquawk,zerohedge,KobeissiLetter,Bloomberg,Reuters"
        )
    }

    private lateinit var web: android.webkit.WebView
    private lateinit var chips: LinearLayout
    private lateinit var status: TextView
    private lateinit var holder: android.widget.FrameLayout
    private var group = "Krypto"

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = Sys.prefs(this)
        group = p.getString("xGroup", "Krypto") ?: "Krypto"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chips = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        root.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        status = TextView(this).apply { textSize = 12f; setTextColor(Ui.MUT); setPadding(dp(10), 0, dp(10), dp(2)) }
        root.addView(status)
        web = makeWeb()
        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        holder = android.widget.FrameLayout(this).apply { addView(web) }
        root.addView(holder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        checkWebView()
        setContentView(withTopBar(root))
        buildChips(); load()
    }

    override fun onResume() { super.onResume(); Ui.immersive(this) }
    override fun onPause() { super.onPause(); android.webkit.CookieManager.getInstance().flush() }

    private fun makeWeb(): android.webkit.WebView = android.webkit.WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        setBackgroundColor(Ui.BG)
        setup(this)
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onCreateWindow(v: android.webkit.WebView, dialog: Boolean, user: Boolean, msg: android.os.Message): Boolean {
                val child = android.webkit.WebView(this@XActivity); setup(child)
                val dlg = android.app.Dialog(this@XActivity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                child.webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onCloseWindow(w: android.webkit.WebView) { dlg.dismiss() }
                }
                // Login-Fenster schließt sich bei X nicht immer selbst → eigener "Fertig"-Knopf
                val box = android.widget.FrameLayout(this@XActivity)
                box.addView(child)
                box.addView(TextView(this@XActivity).apply {
                    text = "✓ Fertig / Schließen"; textSize = 15f; setTextColor(Ui.BG); typeface = Typeface.DEFAULT_BOLD
                    background = Ui.bg(Ui.ACC, dpf(12f), Ui.ACC, 1); setPadding(dp(16), dp(10), dp(16), dp(10))
                    setOnClickListener { dlg.dismiss() }
                }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })
                dlg.setContentView(box); dlg.setOnDismissListener { child.destroy(); android.webkit.CookieManager.getInstance().flush(); load() }
                dlg.show()
                (msg.obj as android.webkit.WebView.WebViewTransport).webView = child; msg.sendToTarget()
                return true
            }
            override fun onProgressChanged(v: android.webkit.WebView, p: Int) {
                if (p < 100) status.text = "Lädt … $p %  (X ist schwer – auf dem Tablet etwas Geduld)"
            }
        }
    }

    private fun wvPkg() = try { android.webkit.WebView.getCurrentWebViewPackage() } catch (_: Exception) { null }
    private fun wvMajor() = wvPkg()?.versionName?.substringBefore('.')?.toIntOrNull() ?: 0
    private fun webInfo() = "✓ Geladen · Browser-Version ${wvPkg()?.versionName?.substringBefore(' ') ?: "?"}"

    /** X braucht einen aktuellen System-Browser (Android System WebView). Alte Versionen → schwarzes Bild. */
    private fun checkWebView() {
        val m = wvMajor()
        if (m in 1..119) {
            val pkg = wvPkg()?.packageName ?: "com.google.android.webview"
            android.app.AlertDialog.Builder(this, R.style.DayDialog)
                .setTitle("System-Browser veraltet (Version $m)")
                .setMessage("X läuft nur mit einem aktuellen „Android System WebView“. Bei alter Version bleibt das Bild nach dem Login schwarz.\n\nJetzt im Play Store aktualisieren (kostenlos), danach X-Posts neu öffnen.")
                .setPositiveButton("Play Store") { _, _ ->
                    try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$pkg"))) }
                    catch (_: Exception) { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))) }
                }
                .setNegativeButton("Später", null).show()
        }
    }

    /** Gleicher Feed in der X-App bzw. in Chrome (dort klappt auch der Google-Login direkt). */
    private fun openExternal() {
        val q = accounts(group).joinToString(" OR ") { "from:$it" }
        val u = android.net.Uri.parse("https://x.com/search?f=live&q=" + java.net.URLEncoder.encode(q, "UTF-8"))
        try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) { status.text = "✗ Kein Browser gefunden" }
    }


    /** Google blockiert Logins in "eingebetteten" Browsern → normale Chrome-Kennung, Pop-ups erlaubt. */
    private fun setup(w: android.webkit.WebView) {
        w.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true; setSupportMultipleWindows(true)
            userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/[\\d.]+ "), "")
        }
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(v: android.webkit.WebView, u: String) { if (v === web) status.text = webInfo() }
            override fun onReceivedError(v: android.webkit.WebView, r: android.webkit.WebResourceRequest, e: android.webkit.WebResourceError) {
                if (r.isForMainFrame && v === web) status.text = "✗ Laden fehlgeschlagen: ${e.description} – ⟳ oder ↗ Extern"
            }
            override fun onRenderProcessGone(v: android.webkit.WebView, d: android.webkit.RenderProcessGoneDetail): Boolean {
                // X ist für das Tablet zu schwer → Browser wurde beendet; neu aufbauen statt App-Absturz
                if (v === web) {
                    holder.removeAllViews(); try { v.destroy() } catch (_: Exception) {}
                    status.text = "✗ X war zu schwer für den Speicher – neu geladen. Klappt's nicht: ↗ Extern"
                    web = makeWeb(); holder.addView(web); load()
                } else try { v.destroy() } catch (_: Exception) {}
                return true
            }
            override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest): Boolean {
                val u = r.url.toString()
                return if (u.startsWith("http")) false else { try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (_: Exception) {}; true }
            }
        }
    }

    private fun accounts(g: String): List<String> {
        val p = Sys.prefs(this)
        val raw = if (g == "Eigene") p.getString("xOwn", "") ?: "" else p.getString("xAcc_$g", GROUPS[g]) ?: GROUPS[g] ?: ""
        return raw.split(",", " ", "\n").map { it.trim().removePrefix("@") }.filter { it.isNotEmpty() }
    }

    private fun buildChips() {
        chips.removeAllViews()
        for (g in GROUPS.keys + "Eigene") {
            val on = g == group
            chips.addView(TextView(this).apply {
                text = when (g) { "Krypto" -> "₿ Krypto"; "Finanzmarkt" -> "📊 Finanzmarkt"; else -> "★ Eigene" }
                textSize = 14f; setTextColor(if (on) Ui.BG else Ui.INK); typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                background = Ui.bg(if (on) Ui.ACC else 0x33000000, dpf(10f), if (on) Ui.ACC else Ui.LINE, 1)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { group = g; Sys.prefs(this@XActivity).edit().putString("xGroup", g).apply(); buildChips(); load() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        fun small(t: String, click: () -> Unit) = chips.addView(TextView(this).apply {
            text = t; textSize = 14f; setTextColor(Ui.INK); setPadding(dp(10), dp(6), dp(10), dp(6))
            background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 1); setOnClickListener { click() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        small("✎ Accounts") { editAccounts() }
        small("⟳") { web.reload() }
        small("Anmelden") { web.loadUrl("https://x.com/i/flow/login") }
        small("↗ Extern") { openExternal() }
    }

    /** Ein gemeinsamer Live-Feed aller Accounts der Gruppe (neueste zuerst). */
    private fun load() {
        val acc = accounts(group)
        if (acc.isEmpty()) { editAccounts(); return }
        val q = acc.joinToString(" OR ") { "from:$it" }
        web.loadUrl("https://x.com/search?f=live&q=" + java.net.URLEncoder.encode(q, "UTF-8"))
    }

    private fun editAccounts() {
        val p = Sys.prefs(this)
        val ed = android.widget.EditText(this).apply {
            setText(accounts(group).joinToString(", ")); setTextColor(Ui.INK); setHintTextColor(Ui.MUT)
            hint = "z. B. WatcherGuru, DeItaone, …"; minLines = 3
        }
        android.app.AlertDialog.Builder(this, R.style.DayDialog).setTitle("Accounts für „$group“ (mit Komma trennen)").setView(ed)
            .setPositiveButton("Speichern") { _, _ ->
                val v = ed.text.toString()
                if (group == "Eigene") p.edit().putString("xOwn", v).apply() else p.edit().putString("xAcc_$group", v).apply()
                load()
            }
            .setNeutralButton("Standard") { _, _ -> if (group != "Eigene") { p.edit().remove("xAcc_$group").apply(); load() } }
            .setNegativeButton("Abbrechen", null).show()
    }

    @Deprecated("Zurück im Browser zuerst")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed() }
}
