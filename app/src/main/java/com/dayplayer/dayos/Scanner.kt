package com.dayplayer.dayos

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/** Durchsucht die meistgehandelten USDT-Coins nach SK-Sequenzen, Volumen-Ausbrüchen und Order Blocks. */
class ScannerActivity : Activity() {
    class Hit(val coin: String, val price: Double, val ch: Double, val tags: List<Pair<String, Int>>)

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var box: LinearLayout
    private lateinit var status: TextView
    private lateinit var res: LinearLayout
    private var tf = "1h"
    private var count = 40
    private var filter = 0
    private val hits = ArrayList<Hit>()
    @Volatile private var run = 0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = getSharedPreferences("trading", MODE_PRIVATE)
        tf = p.getString("scanTf", "1h") ?: "1h"; count = p.getInt("scanN", 40)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(24)) }
        setContentView(withTopBar(ScrollView(this).apply { addView(box) }))
        box.addView(tv(24f, Ui.INK, "🔍 Coin-Scanner", true))
        box.addView(tv(13f, Ui.MUT, "Sucht in den meistgehandelten USDT-Coins (Binance) nach Setups. Tippen öffnet den Chart."))
        val r1 = LinearLayout(this); box.addView(r1)
        val tfs = listOf("15m", "1h", "4h", "1T")
        Sheet.chips(r1, tfs, tfs.indexOf(tf)) { i -> tf = tfs[i]; p.edit().putString("scanTf", tf).apply(); scan() }
        val r2 = LinearLayout(this); box.addView(r2)
        val ns = listOf(20, 40, 80)
        Sheet.chips(r2, ns.map { "Top $it" }, ns.indexOf(count)) { i -> count = ns[i]; p.edit().putInt("scanN", count).apply(); scan() }
        val r3 = LinearLayout(this); box.addView(r3)
        Sheet.chips(r3, listOf("Alle Treffer", "SK", "Volumen", "Order Block"), filter) { i -> filter = i; show() }
        status = tv(14f, Ui.ACC, "", true).apply { setPadding(0, dp(8), 0, dp(4)) }
        box.addView(status)
        res = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(res)
        scan()
    }

    override fun onResume() { super.onResume(); Ui.immersive(this) }
    override fun onDestroy() { run++; io.shutdownNow(); super.onDestroy() }

    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply {
        textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun scan() {
        val my = ++run
        hits.clear(); show()
        status.text = "Lade Coin-Liste …"
        val n = count; val t = tf
        io.execute {
            val coins = try {
                val a = JSONArray(Net.get("https://api.binance.com/api/v3/ticker/24hr"))
                val bad = setOf("USDC", "FDUSD", "TUSD", "DAI", "BUSD", "USDP", "EUR", "AEUR", "USDE", "PAXG", "WBTC")
                (0 until a.length()).map { a.getJSONObject(it) }
                    .filter { o -> val s = o.getString("symbol"); s.endsWith("USDT") && s.removeSuffix("USDT") !in bad && !Regex("[A-Z0-9]{3,}(UP|DOWN|BULL|BEAR)").matches(s.removeSuffix("USDT").removePrefix("SYRUP")) && o.getDouble("lastPrice") > 0 }
                    .sortedByDescending { it.getDouble("quoteVolume") }.take(n)
                    .map { Triple(it.getString("symbol").removeSuffix("USDT"), it.getDouble("lastPrice"), it.getDouble("priceChangePercent")) }
            } catch (e: Exception) { emptyList() }
            if (coins.isEmpty()) { main.post { status.text = "✗ Binance nicht erreichbar" }; return@execute }
            for ((i, c) in coins.withIndex()) {
                if (run != my) return@execute
                main.post { if (run == my) status.text = "Scanne ${i + 1}/${coins.size} · ${c.first} …" }
                val tags = try { check(c.first, t) } catch (e: Exception) { emptyList() }
                if (tags.isNotEmpty()) main.post { if (run == my) { hits.add(Hit(c.first, c.second, c.third, tags)); show() } }
            }
            main.post { if (run == my) status.text = "✓ Fertig · ${hits.size} Treffer in ${coins.size} Coins (${t})" }
        }
    }

    /** Prüfungen je Coin; Farbe 1 = Long, −1 = Short, 0 = neutral. */
    private fun check(coin: String, t: String): List<Pair<String, Int>> {
        val cs = Api.klinesEx("Binance", coin, t, 300)
        val n = cs.size
        if (n < 60) return emptyList()
        val out = ArrayList<Pair<String, Int>>()
        val last = cs[n - 1].c
        val sk = Sk.compute(cs, 10, 0.4, 0.618, true)
        for (a in listOfNotNull(sk.armedL, sk.armedS)) if (a.cvdOk && a.impOk) {
            val g = a.pA - 0.5 * (a.pA - a.p0)
            out.add("SK ${if (a.long) "Long" else "Short"} wartet · GKL 50 ${Ui.price(g)} (${String.format(Locale.GERMANY, "%.1f", abs(last - g) / last * 100)} % entfernt)" to if (a.long) 1 else -1)
        }
        sk.trades.lastOrNull()?.let { tr -> if (tr.ok && tr.iTrig >= n - 3) out.add("SK ${if (tr.long) "Long" else "Short"} ✓ ausgelöst · Ziel ${Ui.price(tr.tp)}" to if (tr.long) 1 else -1) }
        val k = cs[n - 2]
        val avgV = (n - 22 until n - 2).map { cs[it].v }.average()
        val hi20 = (n - 22 until n - 2).maxOf { cs[it].h }; val lo20 = (n - 22 until n - 2).minOf { cs[it].l }
        if (avgV > 0 && k.v >= avgV * 3) {
            if (k.c > hi20) out.add("Volumen-Ausbruch ▲ (${String.format(Locale.GERMANY, "%.1f", k.v / avgV)}× Volumen)" to 1)
            else if (k.c < lo20) out.add("Volumen-Ausbruch ▼ (${String.format(Locale.GERMANY, "%.1f", k.v / avgV)}× Volumen)" to -1)
        }
        val lux = Lux.compute(cs)
        for (o in lux.obs) if (last in o.btm..o.top) out.add("Im Order Block ${if (o.bull) "▲ Unterstützung" else "▼ Widerstand"} ${Ui.price(o.btm)} – ${Ui.price(o.top)}" to if (o.bull) 1 else -1)
        return out
    }

    private fun show() {
        res.removeAllViews()
        val l = hits.filter { h ->
            when (filter) {
                1 -> h.tags.any { it.first.startsWith("SK") }
                2 -> h.tags.any { it.first.startsWith("Volumen") }
                3 -> h.tags.any { it.first.startsWith("Im Order") }
                else -> true
            }
        }.sortedByDescending { it.tags.size }
        for (h in l) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)); background = Ui.bg(Ui.CARD, dpf(12f), Ui.LINE, 2)
                setOnClickListener { startActivity(Intent(this@ScannerActivity, TradingActivity::class.java).putExtra("coin", h.coin)) }
            }
            val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(tv(18f, Ui.INK, h.coin, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(tv(15f, Ui.INK, Ui.price(h.price) + "  "))
            top.addView(tv(14f, if (h.ch >= 0) Ui.UP else Ui.DN, Ui.pct(h.ch), true))
            r.addView(top)
            for ((t, d) in h.tags) r.addView(tv(13f, if (d > 0) Ui.UP else if (d < 0) Ui.DN else Ui.MUT, "• $t"))
            res.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
    }
}
