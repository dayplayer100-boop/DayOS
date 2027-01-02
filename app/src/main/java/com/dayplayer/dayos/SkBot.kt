package com.dayplayer.dayos

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Anzeige für den SK-Bot, der rund um die Uhr bei Google läuft (Apps Script) und die SK-Level rechnet.
 * DayOS rechnet hier nichts selbst, sondern holt jede Minute den fertigen Stand. Der Link enthält den Schlüssel → nie ins Repo.
 */
object SkBot {
    class Seq(val nr: Int, val up: Boolean, val ph: Int, val name: String, val von: Double, val bis: Double, val stop: Double, val ziel: Pair<Double, Double>?) {
        /** Abstand des Kurses zur Korrekturbox in Prozent, 0 = in der Box, −1 = schon durch. */
        fun dist(k: Double): Double {
            val lo = minOf(von, bis); val hi = maxOf(von, bis)
            return when { k in lo..hi -> 0.0; (k > hi) == up -> abs(k - von) / k * 100; else -> -1.0 }
        }
    }
    class Coin(val coin: String, val kurs: Double, val seq: List<Seq>)
    class Msg(val t: Long, val typ: String, val coin: String, val text: String)
    class Data(val t: Long, val quelle: String, val kerze: String, val coins: List<Coin>, val log: List<Msg>)

    fun parse(s: String): Data {
        if (!s.trimStart().startsWith("{")) throw RuntimeException("Google liefert keine Daten – Web-App-Zugriff auf „Jeder“ stellen")
        val o = JSONObject(s)
        if (!o.optBoolean("ok")) throw RuntimeException("Schlüssel im Link stimmt nicht")
        val c = o.getJSONArray("coins"); val l = o.getJSONArray("log")
        return Data(o.getLong("t"), o.getString("quelle"), o.getString("kerze"), List(c.length()) { i ->
            val x = c.getJSONObject(i); val q = x.getJSONArray("seq")
            Coin(x.getString("coin"), x.getDouble("kurs"), List(q.length()) { j -> q.getJSONObject(j).let { y ->
                Seq(y.getInt("nr"), y.getBoolean("auf"), y.getInt("ph"), y.getString("name"), y.getDouble("von"), y.getDouble("bis"), y.getDouble("stop"), y.optJSONArray("ziel")?.let { z -> z.getDouble(0) to z.getDouble(1) })
            } })
        }, List(l.length()) { i -> l.getJSONObject(i).let { m -> Msg(m.getLong("t"), m.getString("typ"), m.getString("coin"), m.getString("text")) } }.sortedByDescending { it.t })
    }

    fun okCoin(c: String) = Regex("[A-Z0-9]{2,10}").matches(c)
    /** dayos://sk/BTC → BTC, alles andere → null. */
    fun coinAus(u: String): String? = Regex("dayos://sk/([A-Z0-9]{2,10})/?").matchEntire(u)?.groupValues?.get(1)
    fun okLink(u: String) = Regex("https://script\\.google\\.com/\\S+/exec\\?k=\\w+").matches(u)
    private fun sp(c: Context) = c.getSharedPreferences("trading", Context.MODE_PRIVATE)
    fun link(c: Context): String = sp(c).getString("skBot", "") ?: ""
    fun setLink(c: Context, u: String) = sp(c).edit().putString("skBot", u).apply()

    val io = Executors.newSingleThreadExecutor()
    @Volatile private var last = 0L
    /** Vom Startbildschirm aus: jede Minute nachsehen und neue Meldungen zeigen. Nur Tablet – aufs Handy kommen sie schon per Telegram. */
    fun poll(c: Context) {
        val u = link(c); val now = System.currentTimeMillis()
        if (u.isEmpty() || now - last < 55_000 || !c.resources.getBoolean(R.bool.is_tablet)) return
        last = now; val app = c.applicationContext
        io.execute { try { news(app, parse(Net.get(u))) } catch (e: Exception) { } }
    }
    fun news(c: Context, d: Data) {
        val p = c.getSharedPreferences("sync", Context.MODE_PRIVATE); val seen = p.getLong("skBotSeen", 0L); val now = System.currentTimeMillis()
        for (m in d.log.reversed()) if (m.t > seen && now - m.t < 900_000L) Updater.notify(c, "🎯 SK-Bot · ${m.coin}", m.text.replace("\n", " · "), false, 60 + (m.t % 1000).toInt())
        d.log.firstOrNull()?.let { if (it.t > seen) p.edit().putLong("skBotSeen", it.t).apply() }
    }
}

class SkBotActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var web: WebView
    private var ready = false
    private var json = ""
    private val kIo = Executors.newFixedThreadPool(2)
    private val tick = object : Runnable { override fun run() { load(); main.postDelayed(this, 60_000) } }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(withTopBar(box))
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(16), 0) }
        head.addView(tv(24f, Ui.INK, "🎯 SK-Bot", true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(tv(14f, Ui.INK, "🔗 Link").apply { setPadding(dp(14), dp(8), dp(14), dp(8)); background = Ui.bg(Ui.CARD, dpf(10f), Ui.LINE, 2); setOnClickListener { ask() } })
        box.addView(head)
        status = tv(13f, Ui.MUT, "").apply { setPadding(dp(16), dp(4), dp(16), dp(10)); setOnClickListener { load() } }
        box.addView(status)
        // Ansicht = assets/sk.html, derselbe Code wie am PC. Die Seite hat keinen Netzzugriff, Kerzen und Stand holt die App.
        web = WebView(this).apply {
            setBackgroundColor(Ui.BG); visibility = View.INVISIBLE
            settings.javaScriptEnabled = true; settings.blockNetworkLoads = true; settings.allowContentAccess = false
            addJavascriptInterface(Bridge(), "DayOS")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, url: String) { ready = true; zeig() }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            }
            loadUrl("file:///android_asset/sk.html")
        }
        box.addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        ausKnopf(intent)
    }

    /** Knopf „In DayOS öffnen“ aus Telegram: dayos://sk/BTC */
    private fun ausKnopf(i: Intent?) {
        val c = SkBot.coinAus(i?.dataString ?: return) ?: return
        prefs().edit().putString("skBotSicht", JSONObject(sicht()).put("skbC", c).toString()).apply()
        if (ready) zeig()
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); ausKnopf(i) }

    override fun onResume() { super.onResume(); Ui.immersive(this); main.removeCallbacks(tick); main.post(tick) }
    override fun onPause() { super.onPause(); main.removeCallbacks(tick) }
    override fun onDestroy() { super.onDestroy(); kIo.shutdownNow(); web.destroy() }

    private fun prefs() = getSharedPreferences("trading", Context.MODE_PRIVATE)
    private fun sicht(): String = prefs().getString("skBotSicht", "{}") ?: "{}"
    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply { textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD }

    private fun ask() {
        val ed = EditText(this).apply { setText(SkBot.link(this@SkBotActivity)); hint = "https://script.google.com/…/exec?k=…"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); textSize = 14f }
        AlertDialog.Builder(this, R.style.DayDialog).setTitle("Link vom SK-Bot")
            .setMessage("Schick deinem Telegram-Bot /schnell und dahinter den Web-App-Link. Er antwortet mit dem fertigen Link. Einmal eintragen reicht, der Sync verteilt ihn.")
            .setView(ed).setNegativeButton("Abbrechen", null)
            .setPositiveButton("Speichern") { _, _ ->
                val u = ed.text.toString().trim()
                if (u.isEmpty() || SkBot.okLink(u)) { SkBot.setLink(this, u); load() } else status.text = "✗ Das ist nicht der fertige Link. Er enthält /exec?k="
            }.show()
    }

    private fun load() {
        val u = SkBot.link(this)
        if (u.isEmpty()) { web.visibility = View.INVISIBLE; status.text = "Noch nicht verbunden. Tippe oben auf 🔗 Link."; return }
        SkBot.io.execute {
            val r = try { val t = Net.get(u); Result.success(t to SkBot.parse(t)) } catch (e: Exception) { Result.failure(e) }
            main.post { if (!isDestroyed) r.fold({ show(it.first, it.second) }) { status.text = "✗ ${it.message} – hier tippen zum Neuladen"; status.setTextColor(Ui.DN) } }
        }
    }

    private fun show(roh: String, d: SkBot.Data) {
        val min = (System.currentTimeMillis() - d.t) / 60_000
        status.text = if (min > 10) "⚠ Bot meldet sich seit $min Minuten nicht – Level können veraltet sein" else "${d.quelle} · ${d.kerze} · Stand ${SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(d.t))}"
        status.setTextColor(if (min > 10) Ui.DN else Ui.MUT)
        json = roh; zeig()
    }

    private fun zeig() {
        if (!ready || json.isEmpty()) return
        web.visibility = View.VISIBLE
        // JSONObject.quote macht aus dem Text eine sichere Zeichenkette für JavaScript
        web.evaluateJavascript("zeig(JSON.parse(${JSONObject.quote(json)}),JSON.parse(${JSONObject.quote(sicht())}))", null)
    }

    private inner class Bridge {
        @JavascriptInterface fun kerzen(id: Int, ex: String, coin: String, tf: String) {
            if (!SkBot.okCoin(coin)) return
            kIo.execute {
                val k = try { Market.klinesEx(ex, coin, tf, 1000) } catch (e: Exception) { emptyList() }
                val js = if (k.isEmpty()) "null" else k.joinToString(",", "[", "]") { "[${it.t},${it.o},${it.h},${it.l},${it.c}]" }
                main.post { if (!isDestroyed) web.evaluateJavascript("kDa($id,$js)", null) }
            }
        }
        @JavascriptInterface fun merken(s: String) { prefs().edit().putString("skBotSicht", s).apply() }
        @JavascriptInterface fun oeffnen(coin: String) { if (SkBot.okCoin(coin)) main.post { startActivity(Intent(this@SkBotActivity, TradingActivity::class.java).putExtra("coin", coin)) } }
    }
}
