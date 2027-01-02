package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private lateinit var res: LinearLayout
    private val col = intArrayOf(0xFF42A5F5.toInt(), 0xFFFFA726.toInt(), 0xFFBA68C8.toInt())     // wie im Indikator „SK Fibs“
    private val tick = object : Runnable { override fun run() { load(); main.postDelayed(this, 60_000) } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(24)) }
        setContentView(withTopBar(ScrollView(this).apply { addView(box) }))
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv(24f, Ui.INK, "🎯 SK-Bot", true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(tv(14f, Ui.INK, "🔗 Link").apply { setPadding(dp(14), dp(8), dp(14), dp(8)); background = Ui.bg(Ui.CARD, dpf(10f), Ui.LINE, 2); setOnClickListener { ask() } })
        box.addView(head)
        status = tv(13f, Ui.MUT, "").apply { setPadding(0, dp(4), 0, dp(4)); setOnClickListener { load() } }
        box.addView(status)
        res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(res)
    }

    override fun onResume() { super.onResume(); Ui.immersive(this); main.removeCallbacks(tick); main.post(tick) }
    override fun onPause() { super.onPause(); main.removeCallbacks(tick) }

    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply { textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD }

    private fun ask() {
        val ed = EditText(this).apply { setText(SkBot.link(this@SkBotActivity)); hint = "https://script.google.com/…/exec?k=…"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); textSize = 14f }
        AlertDialog.Builder(this, R.style.DayDialog).setTitle("Link vom SK-Bot")
            .setMessage("Schick deinem Telegram-Bot /dayos und dahinter den Web-App-Link. Er antwortet mit dem fertigen Link. Einmal eintragen reicht, der Sync verteilt ihn.")
            .setView(ed).setNegativeButton("Abbrechen", null)
            .setPositiveButton("Speichern") { _, _ ->
                val u = ed.text.toString().trim()
                if (u.isEmpty() || SkBot.okLink(u)) { SkBot.setLink(this, u); load() } else status.text = "✗ Das ist nicht der fertige Link. Er enthält /exec?k="
            }.show()
    }

    private fun load() {
        val u = SkBot.link(this)
        if (u.isEmpty()) { res.removeAllViews(); status.text = "Noch nicht verbunden. Tippe oben auf 🔗 Link."; return }
        SkBot.io.execute {
            val r = try { Result.success(SkBot.parse(Net.get(u))) } catch (e: Exception) { Result.failure(e) }
            main.post { if (!isDestroyed) r.fold({ show(it) }) { status.text = "✗ ${it.message} – hier tippen zum Neuladen"; status.setTextColor(Ui.DN) } }
        }
    }

    private fun show(d: SkBot.Data) {
        val min = (System.currentTimeMillis() - d.t) / 60_000
        status.text = if (min > 10) "⚠ Bot meldet sich seit $min Minuten nicht – Level können veraltet sein" else "${d.quelle} · ${d.kerze} · Stand ${SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(d.t))}"
        status.setTextColor(if (min > 10) Ui.DN else Ui.MUT)
        res.removeAllViews()
        for (c in d.coins) {
            val r = card(); r.setOnClickListener { startActivity(Intent(this, TradingActivity::class.java).putExtra("coin", c.coin)) }
            val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(tv(19f, Ui.INK, c.coin, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); top.addView(tv(17f, Ui.INK, Ui.price(c.kurs), true)); r.addView(top)
            if (c.seq.isEmpty()) r.addView(tv(13f, Ui.MUT, "Gerade keine Sequenz, die groß genug ist"))
            for (q in c.seq) {
                val f = col[(q.nr - 1).coerceIn(0, 2)]; val x = q.dist(c.kurs)
                r.addView(tv(15f, f, "${if (q.up) "▲" else "▼"} ${q.name}   ${Ui.price(q.von)} – ${Ui.price(q.bis)}", true).apply { setPadding(0, dp(10), 0, 0) })
                r.addView(Bar(this, q, c.kurs, f), LinearLayout.LayoutParams(MATCH_PARENT, dp(34)))
                val s = when { x == 0.0 -> "Kurs ist in der Box"; x < 0 -> "Kurs ist durch die Box"; else -> "noch ${String.format(Locale.GERMANY, "%.2f", x)} % bis zur Box" }
                val z = when { q.ziel == null -> ""; q.ph == 4 -> " · Ziel erreicht ✓"; else -> " · Ziel ab ${Ui.price(q.ziel.first)}" }
                r.addView(tv(13f, if (x == 0.0) Ui.INK else Ui.MUT, s + z + " · ungültig ${if (q.up) "unter" else "über"} ${Ui.price(q.stop)}"))
            }
            res.addView(r, lp())
        }
        res.addView(tv(17f, Ui.INK, "Letzte Meldungen", true).apply { setPadding(0, dp(18), 0, 0) })
        if (d.log.isEmpty()) res.addView(tv(13f, Ui.MUT, "Noch keine"))
        val df = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)
        for (m in d.log) res.addView(card().apply { addView(tv(12f, Ui.MUT, "${m.coin} · ${df.format(Date(m.t))}")); addView(tv(14f, Ui.INK, m.text)) }, lp())
    }

    private fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); background = Ui.tile(dpf(14f)) }
    private fun lp() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }

    /** Preisskala: farbig = Korrekturbox, grün = Zielbox, rot = ungültig, weiß = Kurs. */
    private class Bar(c: Context, val q: SkBot.Seq, val k: Double, val f: Int) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(g: Canvas) {
            val all = listOfNotNull(q.von, q.bis, q.stop, k, q.ziel?.first, q.ziel?.second); val lo = all.min(); val span = (all.max() - lo).coerceAtLeast(1e-12)
            val pad = context.dpf(7f); val w = width - 2 * pad; val y = height * .62f; val h = context.dpf(5f)
            fun x(v: Double) = pad + ((v - lo) / span * w).toFloat()
            fun seg(a: Double, b: Double, c: Int) { p.color = c; g.drawRoundRect(minOf(x(a), x(b)), y - h, maxOf(x(a), x(b)), y + h, h / 2, h / 2, p) }
            p.color = Ui.LINE; g.drawRoundRect(pad, y - h / 2, pad + w, y + h / 2, h / 2, h / 2, p)
            q.ziel?.let { seg(it.first, it.second, if (q.ph == 4) Ui.UP else 0x8016C784.toInt()) }
            seg(q.von, q.bis, f)
            p.color = Ui.DN; g.drawRect(x(q.stop) - h / 4, y - h * 1.4f, x(q.stop) + h / 4, y + h * 1.4f, p)
            p.color = Ui.INK; val s = context.dpf(6f); val m = x(k)
            g.drawRect(m - h / 5, y - h * 1.6f, m + h / 5, y + h * 1.4f, p)
            g.drawPath(Path().apply { moveTo(m - s, y - h * 1.6f - s); lineTo(m + s, y - h * 1.6f - s); lineTo(m, y - h * 1.6f); close() }, p)
        }
    }
}
