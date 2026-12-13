package com.dayplayer.dayos

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MarketActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var busy = false

    private lateinit var gauge: GaugeView
    private lateinit var spark: SparkView
    private lateinit var fngTxt: TextView
    private lateinit var domTxt: TextView
    private lateinit var domBar: SplitBar
    private lateinit var domLegend: TextView
    private lateinit var mcapTxt: TextView
    private lateinit var lsBar: SplitBar
    private lateinit var lsTxt: TextView
    private lateinit var oiTxt: TextView
    private lateinit var fundBox: LinearLayout
    private lateinit var updTxt: TextView
    private var coins = listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")

    private val loop = object : Runnable {
        override fun run() { load(); main.postDelayed(this, 60_000) }
    }

    private fun label(size: Float, color: Int = Ui.INK, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun card(title: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.bg(Ui.CARD, dpf(12f))
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(label(13f, Ui.MUT, true).apply { text = title })
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSharedPreferences("trading", MODE_PRIVATE).getString("coins", null)
            ?.split(",")?.filter { it.isNotBlank() }?.let { if (it.isNotEmpty()) coins = it }
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(20f, Ui.MUT).apply { text = "⌂"; setPadding(dp(4), 0, dp(14), 0); setOnClickListener { finish() } })
        head.addView(label(18f, Ui.INK, true).apply { text = "Markt" })
        updTxt = label(12f, Ui.MUT).apply { setPadding(dp(14), 0, 0, 0); text = "Lade …" }
        head.addView(updTxt)
        root.addView(head)

        val cols = LinearLayout(this).apply { orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        fun lp() = if (land) LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(dp(4), dp(6), dp(4), 0) }
        else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(6), 0, 0) }

        // Fear & Greed
        val c1 = card("Fear & Greed")
        gauge = GaugeView(this)
        c1.addView(gauge, LinearLayout.LayoutParams(MATCH_PARENT, dp(150)))
        c1.addView(label(12f, Ui.MUT).apply { text = "Letzte 30 Tage" })
        spark = SparkView(this)
        c1.addView(spark, LinearLayout.LayoutParams(MATCH_PARENT, dp(50)))
        fngTxt = label(12f, Ui.MUT)
        c1.addView(fngTxt)
        cols.addView(c1, lp())

        // Dominanz
        val c2 = card("BTC-Dominanz")
        domTxt = label(34f, Ui.ACC, true).apply { text = "–" }
        c2.addView(domTxt)
        domBar = SplitBar(this)
        c2.addView(domBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(18)).apply { topMargin = dp(6) })
        domLegend = label(12f, Ui.MUT).apply { setPadding(0, dp(4), 0, dp(12)) }
        c2.addView(domLegend)
        c2.addView(label(13f, Ui.MUT, true).apply { text = "Gesamte Marktkapitalisierung" })
        mcapTxt = label(20f, Ui.INK, true).apply { text = "–" }
        c2.addView(mcapTxt)
        cols.addView(c2, lp())

        // Futures
        val c3 = card("BTC Futures (Binance)")
        lsTxt = label(15f, Ui.INK, true).apply { text = "Long/Short –" }
        c3.addView(lsTxt)
        lsBar = SplitBar(this)
        c3.addView(lsBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(16)).apply { topMargin = dp(4) })
        oiTxt = label(13f, Ui.MUT).apply { setPadding(0, dp(6), 0, dp(10)); text = "Open Interest –" }
        c3.addView(oiTxt)
        c3.addView(label(13f, Ui.MUT, true).apply { text = "Funding Rate (8h)" })
        fundBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c3.addView(ScrollView(this).apply { addView(fundBox) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        cols.addView(c3, lp())

        // Rohstoffe & Indizes (CME-Futures, ca. 10 Min verzögert) – Tippen öffnet den Chart
        val c4 = card("Rohstoffe & Indizes · CME (~10 Min verzögert)")
        for ((sym, name) in listOf("GC" to "Gold", "SI" to "Silber", "CL" to "Öl WTI", "ES" to "S&P 500", "NQ" to "Nasdaq 100")) {
            val r = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5))
                setOnClickListener { startActivity(android.content.Intent(this@MarketActivity, TradingActivity::class.java).putExtra("coin", sym).putExtra("ex", "CME")) }
            }
            r.addView(label(14f, Ui.INK, true).apply { text = name }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val pv = label(14f, Ui.INK).apply { text = "…" }
            val cv = label(13f, Ui.MUT, true).apply { setPadding(dp(8), 0, 0, 0) }
            r.addView(pv); r.addView(cv)
            cmeViews[sym] = pv to cv
            c4.addView(r)
        }
        c4.addView(label(12f, Ui.ACC, true).apply { text = "24/7 handelbar (Binance TradFi-Perps, live)"; setPadding(0, dp(10), 0, dp(2)) })
        for ((sym, name) in listOf("XAU" to "Gold 24/7", "XAG" to "Silber 24/7", "CL" to "Öl WTI 24/7", "SPY" to "S&P 500 24/7", "QQQ" to "Nasdaq 100 24/7")) {
            val r = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5))
                setOnClickListener { startActivity(android.content.Intent(this@MarketActivity, TradingActivity::class.java).putExtra("coin", sym).putExtra("ex", "TradFi")) }
            }
            r.addView(label(14f, Ui.INK, true).apply { text = name }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val pv = label(14f, Ui.INK).apply { text = "…" }
            val cv = label(13f, Ui.MUT, true).apply { setPadding(dp(8), 0, 0, 0) }
            r.addView(pv); r.addView(cv)
            perpViews[sym] = pv to cv
            c4.addView(r)
        }
        cols.addView(c4, lp())

        // Verlauf: Open Interest und Funding für BTC und ETH
        val hist = LinearLayout(this).apply { orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val hOi = card("Open Interest · letzte ~20 Tage (Binance Futures)")
        val hFu = card("Funding je 8 h · letzte 30 Tage (in %)")
        for (c in listOf("BTC", "ETH")) {
            for ((box, map, lbl) in listOf(Triple(hOi, oiLines, oiLbl), Triple(hFu, fuLines, fuLbl))) {
                val t = label(11f, Ui.MUT).apply { text = "$c …" }
                lbl[c] = t; box.addView(t)
                val lv = LineView(this).apply { color = if (c == "BTC") 0xFFF7931A.toInt() else 0xFF8B9CFF.toInt() }
                map[c] = lv; box.addView(lv, LinearLayout.LayoutParams(MATCH_PARENT, dp(if (land) 44 else 60)))
            }
        }
        hist.addView(hOi, lp()); hist.addView(hFu, lp())
        if (land) {
            root.addView(cols, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            root.addView(hist, LinearLayout.LayoutParams(MATCH_PARENT, dp(150)))
        } else {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(cols); addView(hist) }
            root.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(withTopBar(root))
    }

    private val oiLines = HashMap<String, LineView>()
    private val fuLines = HashMap<String, LineView>()
    private val oiLbl = HashMap<String, TextView>()
    private val fuLbl = HashMap<String, TextView>()

    private fun loadHist() {
        io.execute {
            for (c in listOf("BTC", "ETH")) {
                val oi = try { Api.openInterest(c, "1h") } catch (e: Exception) { emptyList() }
                val fu = try {
                    val a = org.json.JSONArray(Net.get("https://fapi.binance.com/fapi/v1/fundingRate?symbol=${c}USDT&limit=90"))
                    (0 until a.length()).map { a.getJSONObject(it).getDouble("fundingRate") * 100 }
                } catch (e: Exception) { emptyList() }
                main.post {
                    if (oi.size > 2) {
                        oiLines[c]?.values = oi.map { it.second }
                        val ch = (oi.last().second - oi.first().second) / oi.first().second * 100
                        oiLbl[c]?.text = "$c  ${Ui.vol(oi.last().second)} $   " + String.format(java.util.Locale.GERMANY, "%+.1f %%", ch)
                    }
                    if (fu.size > 2) {
                        fuLines[c]?.values = fu
                        fuLbl[c]?.text = "$c  jetzt " + String.format(java.util.Locale.GERMANY, "%+.4f %%  ·  Ø %+.4f %%", fu.last(), fu.average())
                    }
                }
            }
        }
    }

    private val cmeViews = HashMap<String, Pair<TextView, TextView>>()
    private val perpViews = HashMap<String, Pair<TextView, TextView>>()
    private var cmeAt = 0L

    private fun loadCme() {
        if (System.currentTimeMillis() - cmeAt < 60_000) return
        cmeAt = System.currentTimeMillis()
        io.execute {
            for (sym in perpViews.keys.toList()) {
                val q = try { Api.futQuote(sym) } catch (e: Exception) { null }
                main.post {
                    val (pv, cv) = perpViews[sym] ?: return@post
                    if (q == null) { pv.text = "nicht verfügbar"; return@post }
                    pv.text = Ui.price(q.first); cv.text = Ui.pct(q.second); cv.setTextColor(if (q.second >= 0) Ui.UP else Ui.DN)
                }
            }
            for (sym in cmeViews.keys.toList()) {
                val q = try { Api.cmeQuote(sym) } catch (e: Exception) { null }
                main.post {
                    val (pv, cv) = cmeViews[sym] ?: return@post
                    if (q == null) { pv.text = "–"; return@post }
                    pv.text = Ui.price(q.first); cv.text = Ui.pct(q.second); cv.setTextColor(if (q.second >= 0) Ui.UP else Ui.DN)
                }
            }
        }
    }

    private var histAt = 0L

    private fun load() {
        loadCme()
        if (System.currentTimeMillis() - histAt > 600_000) { histAt = System.currentTimeMillis(); loadHist() }
        if (busy) return
        busy = true
        val cs = coins
        io.execute {
            val fng = try { Market.fng() } catch (e: Exception) { null }
            val gl = try { Market.global() } catch (e: Exception) { null }
            val ls = try { Market.longShort("BTC") } catch (e: Exception) { null }
            val btcP = try { JSONObject(Net.get("https://api.binance.com/api/v3/ticker/price?symbol=BTCUSDT")).getDouble("price") } catch (e: Exception) { 0.0 }
            val oi = try { if (btcP > 0) Market.openInterestUsd("BTC", btcP) else null } catch (e: Exception) { null }
            val fu = try { Market.funding(cs) } catch (e: Exception) { emptyList() }
            main.post {
                busy = false
                if (isFinishing) return@post
                fng?.let {
                    gauge.value = it.value; gauge.label = it.label; spark.values = it.history
                    val wk = it.history.getOrNull(it.history.size - 8)
                    fngTxt.text = if (wk != null) "Vor 7 Tagen: $wk" else ""
                }
                gl?.let {
                    domTxt.text = String.format(Locale.GERMANY, "%.1f %%", it.btcDom)
                    domBar.parts = listOf(it.btcDom to Ui.ACC, it.ethDom to 0xFF5C8DFF.toInt(), (100 - it.btcDom - it.ethDom) to Ui.MUT)
                    domLegend.text = String.format(Locale.GERMANY, "BTC %.1f %%   ETH %.1f %%   Rest %.1f %%", it.btcDom, it.ethDom, 100 - it.btcDom - it.ethDom)
                    mcapTxt.text = String.format(Locale.GERMANY, "%.2f Bio $  ", it.mcap / 1e12) + Ui.pct(it.mcapCh)
                    mcapTxt.setTextColor(if (it.mcapCh >= 0) Ui.UP else Ui.DN)
                }
                ls?.let {
                    lsTxt.text = String.format(Locale.GERMANY, "Long %.0f %%  ·  Short %.0f %%  (Ratio %.2f)", it.longPct, 100 - it.longPct, it.ratio)
                    lsBar.parts = listOf(it.longPct to Ui.UP, (100 - it.longPct) to Ui.DN)
                }
                oi?.let { oiTxt.text = "Open Interest " + Ui.vol(it) + " $" }
                if (fu.isNotEmpty()) {
                    fundBox.removeAllViews()
                    val mx = maxOf(0.03, fu.maxOf { kotlin.math.abs(it.rate) })
                    for (f in fu) {
                        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, dp(3)) }
                        row.addView(label(13f, Ui.INK, true).apply { text = f.coin }, LinearLayout.LayoutParams(dp(48), WRAP_CONTENT))
                        row.addView(CenterBar(this).apply { maxAbs = mx; value = f.rate }, LinearLayout.LayoutParams(0, dp(14), 1f))
                        row.addView(label(12f, if (f.rate >= 0) Ui.UP else Ui.DN).apply {
                            text = String.format(Locale.GERMANY, "%+.4f %%", f.rate); gravity = Gravity.END
                        }, LinearLayout.LayoutParams(dp(78), WRAP_CONTENT))
                        fundBox.addView(row)
                    }
                }
                updTxt.text = "Stand " + SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date()) + " · alle 60 s"
            }
        }
    }

    override fun onResume() {
        super.onResume(); Ui.immersive(this)
        main.removeCallbacks(loop); main.post(loop)
    }

    override fun onPause() { super.onPause(); main.removeCallbacks(loop) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this)
    }
}
