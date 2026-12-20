package com.dayplayer.dayos

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Marktdaten aus öffentlichen Schnittstellen (ohne Konto/Schlüssel). */
object Market {
    data class Fng(val value: Int, val label: String, val history: List<Int>)
    data class Global(val btcDom: Double, val ethDom: Double, val mcap: Double, val mcapCh: Double)
    data class Funding(val coin: String, val rate: Double)
    data class Ls(val longPct: Double, val ratio: Double)

    fun fngLabel(en: String): String = when (en.lowercase()) {
        "extreme fear" -> "Extreme Angst"
        "fear" -> "Angst"
        "neutral" -> "Neutral"
        "greed" -> "Gier"
        "extreme greed" -> "Extreme Gier"
        else -> en
    }

    fun fng(): Fng {
        val a = JSONObject(Net.get("https://api.alternative.me/fng/?limit=30")).getJSONArray("data")
        val first = a.getJSONObject(0)
        val hist = (a.length() - 1 downTo 0).map { a.getJSONObject(it).getString("value").toInt() }
        return Fng(first.getString("value").toInt(), fngLabel(first.getString("value_classification")), hist)
    }

    fun global(): Global {
        val d = JSONObject(Net.get("https://api.coingecko.com/api/v3/global")).getJSONObject("data")
        val pct = d.getJSONObject("market_cap_percentage")
        return Global(pct.optDouble("btc"), pct.optDouble("eth"),
            d.getJSONObject("total_market_cap").optDouble("usd"),
            d.optDouble("market_cap_change_percentage_24h_usd"))
    }

    fun funding(coins: List<String>): List<Funding> = coins.mapNotNull { c ->
        try {
            val o = JSONObject(Net.get("https://fapi.binance.com/fapi/v1/premiumIndex?symbol=${c}USDT"))
            Funding(c, o.getDouble("lastFundingRate") * 100)
        } catch (e: Exception) { null }
    }

    fun longShort(coin: String): Ls {
        val o = JSONArray(Net.get("https://fapi.binance.com/futures/data/globalLongShortAccountRatio?symbol=${coin}USDT&period=1h&limit=1")).getJSONObject(0)
        return Ls(o.getDouble("longAccount") * 100, o.getDouble("longShortRatio"))
    }

    fun openInterestUsd(coin: String, price: Double): Double =
        JSONObject(Net.get("https://fapi.binance.com/fapi/v1/openInterest?symbol=${coin}USDT")).getDouble("openInterest") * price

    fun fngColor(v: Int): Int = when {
        v < 25 -> Ui.DN
        v < 45 -> 0xFFF7931A.toInt()
        v < 56 -> 0xFFFFD54F.toInt()
        v < 75 -> 0xFF8BC34A.toInt()
        else -> Ui.UP
    }
}

/** Halbkreis-Anzeige 0–100 mit Zeiger (Fear & Greed). */
class GaugeView(ctx: Context) : View(ctx) {
    var value = -1; set(v) { field = v; invalidate() }
    var label = ""; set(v) { field = v; invalidate() }
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val arcP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val needleP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.INK; strokeCap = Paint.Cap.ROUND }
    private val numP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.INK; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val lblP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val r = RectF()

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val stroke = min(w, h) * 0.12f
        val rad = min(w / 2 - stroke, h - stroke * 1.2f - sp(28f))
        val cx = w / 2; val cy = stroke / 2 + rad + stroke / 2
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        arcP.strokeWidth = stroke
        val cols = intArrayOf(Ui.DN, 0xFFF7931A.toInt(), 0xFFFFD54F.toInt(), 0xFF8BC34A.toInt(), Ui.UP)
        for (i in 0 until 5) {
            arcP.color = cols[i]
            cv.drawArc(r, 180f + i * 36f + 1f, 34f, false, arcP)
        }
        if (value < 0) return
        val a = Math.toRadians(180.0 + value * 1.8)
        needleP.strokeWidth = stroke * 0.25f
        cv.drawLine(cx, cy, cx + (rad * 0.85 * cos(a)).toFloat(), cy + (rad * 0.85 * sin(a)).toFloat(), needleP)
        cv.drawCircle(cx, cy, stroke * 0.3f, needleP)
        numP.textSize = sp(30f)
        cv.drawText(value.toString(), cx, cy + sp(32f), numP)
        lblP.textSize = sp(15f); lblP.color = Market.fngColor(value)
        cv.drawText(label, cx, cy + sp(50f), lblP)
    }
}

/** Kleine Linie über Werte (z. B. Fear & Greed der letzten 30 Tage). */
class SparkView(ctx: Context) : View(ctx) {
    var values: List<Int> = emptyList(); set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2f); color = Ui.ACC }
    private val g = Paint().apply { color = Ui.LINE }
    private val path = Path()
    override fun onDraw(cv: Canvas) {
        if (values.size < 2) return
        val w = width.toFloat(); val h = height.toFloat()
        cv.drawLine(0f, h / 2, w, h / 2, g)
        path.reset()
        values.forEachIndexed { i, v ->
            val x = i * w / (values.size - 1); val y = h - v / 100f * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        cv.drawPath(path, p)
    }
}

/** Geteilter Balken (z. B. BTC / ETH / Rest oder Long / Short). */
class SplitBar(ctx: Context) : View(ctx) {
    var parts: List<Pair<Double, Int>> = emptyList(); set(v) { field = v; invalidate() }
    private val p = Paint()
    private val r = RectF()
    override fun onDraw(cv: Canvas) {
        val total = parts.sumOf { it.first }
        if (total <= 0) return
        var x = 0f
        val w = width.toFloat(); val h = height.toFloat()
        for ((v, c) in parts) {
            val pw = (v / total * w).toFloat()
            p.color = c
            r.set(x, 0f, x + pw - 2f, h)
            cv.drawRoundRect(r, h / 4, h / 4, p)
            x += pw
        }
    }
}

/** Waagerechter Balken um die Null (Funding Rate). */
class CenterBar(ctx: Context) : View(ctx) {
    var value = 0.0; set(v) { field = v; invalidate() }
    var maxAbs = 0.05
    private val p = Paint()
    private val z = Paint().apply { color = Ui.MUT }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val mid = w / 2
        val len = (min(1.0, kotlin.math.abs(value) / max(1e-9, maxAbs)) * mid).toFloat()
        p.color = if (value >= 0) Ui.UP else Ui.DN
        if (value >= 0) cv.drawRect(mid, h * 0.2f, mid + len, h * 0.8f, p) else cv.drawRect(mid - len, h * 0.2f, mid, h * 0.8f, p)
        cv.drawRect(mid - 1f, 0f, mid + 1f, h, z)
    }
}

/** Kerzen und Open Interest von Binance (öffentlich, ohne Schlüssel). */
object Api {
    val tfs = linkedMapOf("1m" to "1m", "5m" to "5m", "15m" to "15m", "1h" to "1h", "4h" to "4h", "1T" to "1d", "1W" to "1w")

    fun klines(coin: String, iv: String, limit: Int): List<Candle> {
        val a = JSONArray(Net.get("https://api.binance.com/api/v3/klines?symbol=${coin}USDT&interval=$iv&limit=$limit"))
        return (0 until a.length()).map {
            val k = a.getJSONArray(it)
            Candle(k.getLong(0), k.getDouble(1), k.getDouble(2), k.getDouble(3), k.getDouble(4), k.getDouble(7))
        }
    }

    val exchanges = listOf("Binance", "Binance Futures", "OKX", "Bybit", "BingX", "Kraken", "Kraken Futures", "TradFi", "CME")
    fun exLabel(ex: String) = when (ex) {
        "Kraken Futures" -> "Kraken Futures (Prop)"
        "Binance Futures" -> "Binance Futures (Perps)"
        "CME" -> "CME-Futures (FundedNext)"
        "TradFi" -> "TradFi 24/7 (Binance)"
        else -> ex
    }

    /** CME-Kontrakte, wie bei FundedNext Futures handelbar (Micros MES/MNQ … haben denselben Kurs). */
    val cme: Map<String, String> get() = Cme.names
    fun isCme(ex: String) = ex == "CME"

    /** Rund um die Uhr handelbare Perps auf Rohstoffe und Indizes (Binance Futures, Live-Kurse). */
    val tradfi = linkedMapOf(
        "XAU" to "Gold", "XAG" to "Silber", "CL" to "Öl WTI", "BZ" to "Öl Brent", "NATGAS" to "Erdgas",
        "SPY" to "S&P 500 (ETF SPY)", "QQQ" to "Nasdaq 100 (ETF QQQ)")

    /** Feste Instrumentenliste je Markt (CME / TradFi), sonst null = Krypto mit Coin-Auswahl. */
    fun instr(ex: String): Map<String, String>? = when (ex) { "CME" -> cme; "TradFi" -> tradfi; else -> null }
    fun isInstr(ex: String) = instr(ex) != null

    /** 24h-Kurs eines Binance-Futures-Kontrakts: (Preis, %). */
    fun futQuote(sym: String): Pair<Double, Double> {
        val o = JSONObject(Net.get("https://fapi.binance.com/fapi/v1/ticker/24hr?symbol=${sym}USDT"))
        return o.getDouble("lastPrice") to o.getDouble("priceChangePercent")
    }

    /** Kurs + Tagesänderung eines CME-Kontrakts (ca. 10 Min verzögert): (Preis, % zum Vortag). */
    fun cmeQuote(sym: String): Pair<Double, Double> {
        val m = JSONObject(Net.get("https://query1.finance.yahoo.com/v8/finance/chart/$sym=F?interval=1d&range=5d"))
            .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
        val p = m.getDouble("regularMarketPrice")
        val prev = m.optDouble("chartPreviousClose", m.optDouble("previousClose", p))
        return p to if (prev > 0) (p - prev) / prev * 100 else 0.0
    }

    /** Alle USDT-/USD-Coins einer Börse (für die Suche). */
    fun symbols(ex: String): List<String> {
        fun clean(b: String) = b.takeUnless { it.isEmpty() || it.endsWith("UP") && it.length > 4 || it.endsWith("DOWN") || it.endsWith("BULL") || it.endsWith("BEAR") }
        return when (ex) {
            "Binance", "Binance Futures" -> {
                val a = JSONArray(Net.get(if (ex == "Binance") "https://api.binance.com/api/v3/ticker/price" else "https://fapi.binance.com/fapi/v1/ticker/price"))
                (0 until a.length()).mapNotNull { a.getJSONObject(it).getString("symbol").takeIf { s -> s.endsWith("USDT") }?.removeSuffix("USDT")?.let(::clean) }
            }
            "OKX" -> {
                val a = JSONObject(Net.get("https://www.okx.com/api/v5/market/tickers?instType=SPOT")).getJSONArray("data")
                (0 until a.length()).mapNotNull { a.getJSONObject(it).getString("instId").takeIf { s -> s.endsWith("-USDT") }?.removeSuffix("-USDT") }
            }
            "Bybit" -> {
                val a = JSONObject(Net.get("https://api.bybit.com/v5/market/tickers?category=spot")).getJSONObject("result").getJSONArray("list")
                (0 until a.length()).mapNotNull { a.getJSONObject(it).getString("symbol").takeIf { s -> s.endsWith("USDT") }?.removeSuffix("USDT") }
            }
            "BingX" -> {
                val a = JSONObject(Net.get("https://open-api.bingx.com/openApi/spot/v1/common/symbols")).getJSONObject("data").getJSONArray("symbols")
                (0 until a.length()).mapNotNull { a.getJSONObject(it).getString("symbol").takeIf { s -> s.endsWith("-USDT") }?.removeSuffix("-USDT") }
            }
            "Kraken" -> {
                val r = JSONObject(Net.get("https://api.kraken.com/0/public/AssetPairs")).getJSONObject("result")
                r.keys().asSequence().mapNotNull { k -> r.getJSONObject(k).optString("wsname").takeIf { it.endsWith("/USD") }?.removeSuffix("/USD") }
                    .map { when (it) { "XBT" -> "BTC"; "XDG" -> "DOGE"; else -> it } }.toList()
            }
            else -> emptyList()
        }.distinct()
    }

    private fun krakenCoin(c: String) = when (c) { "BTC" -> "XBT"; "DOGE" -> "XDG"; else -> c }

    private fun yahoo(sym: String, tf: String, small: Boolean): List<Candle> {
        val (iv, range) = when (tf) {
            "1m" -> "1m" to (if (small) "1d" else "5d")
            "5m" -> "5m" to (if (small) "1d" else "5d")
            "15m" -> "15m" to (if (small) "1d" else "1mo")
            "1h", "4h" -> "60m" to (if (small) "5d" else if (tf == "4h") "6mo" else "3mo")
            "1T" -> "1d" to (if (small) "1mo" else "5y")
            else -> "1wk" to (if (small) "3mo" else "10y")
        }
        val r = JSONObject(Net.get("https://query1.finance.yahoo.com/v8/finance/chart/$sym=F?interval=$iv&range=$range"))
            .getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val ts = r.getJSONArray("timestamp")
        val q = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
        val o = q.getJSONArray("open"); val h = q.getJSONArray("high"); val l = q.getJSONArray("low"); val c = q.getJSONArray("close"); val v = q.getJSONArray("volume")
        val out = ArrayList<Candle>()
        for (i in 0 until ts.length()) {
            if (c.isNull(i) || o.isNull(i) || h.isNull(i) || l.isNull(i)) continue
            out.add(Candle(ts.getLong(i) * 1000, o.getDouble(i), h.getDouble(i), l.getDouble(i), c.getDouble(i), if (v.isNull(i)) 0.0 else v.getDouble(i) * c.getDouble(i)))
        }
        if (tf != "4h") return out
        // 4h aus 1h zusammensetzen
        val agg = ArrayList<Candle>()
        for (k in out) {
            val b = k.t / 14_400_000L * 14_400_000L
            val last = agg.lastOrNull()
            if (last != null && last.t == b) agg[agg.size - 1] = Candle(b, last.o, max(last.h, k.h), min(last.l, k.l), k.c, last.v + k.v)
            else agg.add(Candle(b, k.o, k.h, k.l, k.c, k.v))
        }
        return agg
    }

    /** Kerzen von der gewählten Börse (Spot, gegen USDT), immer alt → neu sortiert. tf = DayOS-Zeitrahmen (1m … 1W). */
    fun klinesEx(ex: String, coin: String, tf: String, limit: Int): List<Candle> {
        val out: List<Candle> = when (ex) {
            "OKX" -> {
                val bar = mapOf("1m" to "1m", "5m" to "5m", "15m" to "15m", "1h" to "1H", "4h" to "4H", "1T" to "1Dutc", "1W" to "1Wutc")[tf] ?: "15m"
                val a = JSONObject(Net.get("https://www.okx.com/api/v5/market/candles?instId=$coin-USDT&bar=$bar&limit=${min(limit, 300)}")).getJSONArray("data")
                (0 until a.length()).map {
                    val k = a.getJSONArray(it)
                    Candle(k.getString(0).toLong(), k.getString(1).toDouble(), k.getString(2).toDouble(), k.getString(3).toDouble(), k.getString(4).toDouble(), k.getString(7).toDouble())
                }
            }
            "Bybit" -> {
                val iv = mapOf("1m" to "1", "5m" to "5", "15m" to "15", "1h" to "60", "4h" to "240", "1T" to "D", "1W" to "W")[tf] ?: "15"
                val a = JSONObject(Net.get("https://api.bybit.com/v5/market/kline?category=spot&symbol=${coin}USDT&interval=$iv&limit=${min(limit, 1000)}"))
                    .getJSONObject("result").getJSONArray("list")
                (0 until a.length()).map {
                    val k = a.getJSONArray(it)
                    Candle(k.getString(0).toLong(), k.getString(1).toDouble(), k.getString(2).toDouble(), k.getString(3).toDouble(), k.getString(4).toDouble(), k.getString(6).toDouble())
                }
            }
            "BingX" -> {
                val iv = mapOf("1m" to "1m", "5m" to "5m", "15m" to "15m", "1h" to "1h", "4h" to "4h", "1T" to "1d", "1W" to "1w")[tf] ?: "15m"
                val a = JSONObject(Net.get("https://open-api.bingx.com/openApi/spot/v1/market/kline?symbol=$coin-USDT&interval=$iv&limit=${min(limit, 1000)}")).getJSONArray("data")
                (0 until a.length()).map {
                    val k = a.getJSONArray(it)
                    Candle(k.getLong(0), k.getDouble(1), k.getDouble(2), k.getDouble(3), k.getDouble(4), if (k.length() > 7) k.getDouble(7) else k.getDouble(5) * k.getDouble(4))
                }
            }
            "Kraken" -> {
                val iv = mapOf("1m" to 1, "5m" to 5, "15m" to 15, "1h" to 60, "4h" to 240, "1T" to 1440, "1W" to 10080)[tf] ?: 15
                val res = JSONObject(Net.get("https://api.kraken.com/0/public/OHLC?pair=${krakenCoin(coin)}USD&interval=$iv")).getJSONObject("result")
                val key = res.keys().asSequence().first { it != "last" }
                val a = res.getJSONArray(key)
                (0 until a.length()).map {
                    val k = a.getJSONArray(it)
                    Candle(k.getLong(0) * 1000, k.getString(1).toDouble(), k.getString(2).toDouble(), k.getString(3).toDouble(), k.getString(4).toDouble(), k.getString(6).toDouble() * k.getString(4).toDouble())
                }.takeLast(limit)
            }
            "Kraken Futures" -> {
                val res = mapOf("1m" to "1m", "5m" to "5m", "15m" to "15m", "1h" to "1h", "4h" to "4h", "1T" to "1d", "1W" to "1w")[tf] ?: "15m"
                val sec = mapOf("1m" to 60L, "5m" to 300L, "15m" to 900L, "1h" to 3600L, "4h" to 14400L, "1T" to 86400L, "1W" to 604800L)[tf] ?: 900L
                val from = System.currentTimeMillis() / 1000 - sec * min(limit, 2000)
                val a = JSONObject(Net.get("https://futures.kraken.com/api/charts/v1/trade/PF_${krakenCoin(coin)}USD/$res?from=$from")).getJSONArray("candles")
                (0 until a.length()).map {
                    val k = a.getJSONObject(it)
                    val c = k.getString("close").toDouble()
                    Candle(k.getLong("time"), k.getString("open").toDouble(), k.getString("high").toDouble(), k.getString("low").toDouble(), c, k.optString("volume", "0").toDouble() * c)
                }
            }
            "CME" -> yahoo(coin, tf, limit <= 3).takeLast(limit)
            "TradFi", "Binance Futures" -> {
                val iv = mapOf("1m" to "1m", "5m" to "5m", "15m" to "15m", "1h" to "1h", "4h" to "4h", "1T" to "1d", "1W" to "1w")[tf] ?: "15m"
                val a = JSONArray(Net.get("https://fapi.binance.com/fapi/v1/klines?symbol=${coin}USDT&interval=$iv&limit=${min(limit, 1500)}"))
                (0 until a.length()).map {
                    val k = a.getJSONArray(it)
                    Candle(k.getLong(0), k.getString(1).toDouble(), k.getString(2).toDouble(), k.getString(3).toDouble(), k.getString(4).toDouble(), k.getString(7).toDouble())
                }
            }
            else -> klines(coin, tfs[tf] ?: "15m", limit)
        }
        return out.sortedBy { it.t }
    }

    private fun oiPeriod(iv: String) = when (iv) {
        "1m", "5m" -> "5m"; "15m" -> "15m"; "1h" -> "1h"; "4h" -> "4h"; else -> "1d"
    }

    /** Open-Interest-Verlauf in USD (Binance Futures, max. 30 Tage zurück). */
    fun openInterest(coin: String, iv: String): List<Pair<Long, Double>> {
        val a = JSONArray(Net.get("https://fapi.binance.com/futures/data/openInterestHist?symbol=${coin}USDT&period=${oiPeriod(iv)}&limit=500"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            o.getLong("timestamp") to o.getDouble("sumOpenInterestValue")
        }
    }
}

/** Zusatzdaten für AIO + Wellenanker (alles öffentlich, ohne Schlüssel). */
object Flow {
    /** Kerze mit echtem Taker-Kaufvolumen (Binance): Delta = Kauf − Verkauf. */
    data class Bar(val t: Long, val c: Double, val v: Double, val buy: Double) { val delta get() = 2 * buy - v }

    private fun parse(a: JSONArray) = (0 until a.length()).map {
        val k = a.getJSONArray(it)
        Bar(k.getLong(0), k.getDouble(4), k.getDouble(5), k.getDouble(9))
    }

    /** Spot-Kerzen Binance. iv = Binance-Intervall (1m, 15m, 1h, 4h, 1d, 1w). */
    fun spot(coin: String, iv: String, limit: Int): List<Bar> =
        parse(JSONArray(Net.get("https://api.binance.com/api/v3/klines?symbol=${coin}USDT&interval=$iv&limit=${min(limit, 1000)}")))

    /** Perpetual-Futures-Kerzen Binance. */
    fun futures(coin: String, iv: String, limit: Int): List<Bar> =
        parse(JSONArray(Net.get("https://fapi.binance.com/fapi/v1/klines?symbol=${coin}USDT&interval=$iv&limit=${min(limit, 1500)}")))

    /** Funding in % je 8h (Binance). */
    fun funding(coin: String): Double? = try {
        JSONObject(Net.get("https://fapi.binance.com/fapi/v1/premiumIndex?symbol=${coin}USDT")).getDouble("lastFundingRate") * 100
    } catch (e: Exception) { null }

    /** Coinbase-Prämie in %: Coinbase USD gegen Binance USDT. Positiv = US-Kaufdruck. */
    fun coinbasePremium(coin: String): Double? = try {
        val cb = JSONObject(Net.get("https://api.coinbase.com/v2/prices/$coin-USD/spot")).getJSONObject("data").getString("amount").toDouble()
        val bn = JSONObject(Net.get("https://api.binance.com/api/v3/ticker/price?symbol=${coin}USDT")).getDouble("price")
        (cb - bn) / bn * 100
    } catch (e: Exception) { null }

    /** Bitfinex Margin-Positionen: Veränderung Long/Short-Verhältnis über 24 h in %. */
    fun bitfinexLsChange(coin: String): Pair<Double, Double>? = try {
        fun hist(side: String): JSONArray = JSONArray(Net.get("https://api-pub.bitfinex.com/v2/stats1/pos.size:1h:t${coin}USD:$side/hist?limit=25"))
        val l = hist("long"); val s = hist("short")
        val rNow = l.getJSONArray(0).getDouble(1) / s.getJSONArray(0).getDouble(1)
        val rOld = l.getJSONArray(l.length() - 1).getDouble(1) / s.getJSONArray(s.length() - 1).getDouble(1)
        rNow to (rNow / rOld - 1) * 100
    } catch (e: Exception) { null }

    /** USDT- und BTC-Dominanz in % (CoinGecko). */
    fun dominance(): Pair<Double, Double>? = try {
        val p = JSONObject(Net.get("https://api.coingecko.com/api/v3/global")).getJSONObject("data").getJSONObject("market_cap_percentage")
        p.optDouble("usdt") to p.optDouble("btc")
    } catch (e: Exception) { null }
}

/** Live-Daten: Orderbuch (Binance Futures) und echte Liquidationen (OKX). */
object Live {
    class LiqEvent(val t: Long, val price: Double, val usd: Double, val longLiq: Boolean)
    class Wall(val price: Double, val usd: Double, val bid: Boolean)
    class Book(val t: Long, val lo: Double, val bin: Double, val bids: FloatArray, val asks: FloatArray, val walls: List<Wall> = emptyList(), val src: String = "Binance")

    private val ctVal = HashMap<String, Double>()

    /** Kontraktgröße eines OKX-Perps (z. B. 0,01 BTC). */
    private fun okxCtVal(coin: String): Double = ctVal.getOrPut(coin) {
        try {
            JSONObject(Net.get("https://www.okx.com/api/v5/public/instruments?instType=SWAP&instId=$coin-USDT-SWAP"))
                .getJSONArray("data").getJSONObject(0).getString("ctVal").toDouble()
        } catch (e: Exception) { 1.0 }
    }

    /** Letzte echte Liquidationen auf OKX (öffentlich). longLiq = eine Long-Position wurde liquidiert. */
    fun okxLiquidations(coin: String): List<LiqEvent> {
        val cv = okxCtVal(coin)
        val data = JSONObject(Net.get("https://www.okx.com/api/v5/public/liquidation-orders?instType=SWAP&uly=$coin-USDT&state=filled")).getJSONArray("data")
        val out = ArrayList<LiqEvent>()
        for (i in 0 until data.length()) {
            val det = data.getJSONObject(i).getJSONArray("details")
            for (j in 0 until det.length()) {
                val d = det.getJSONObject(j)
                val px = d.getString("bkPx").toDouble()
                val sz = d.getString("sz").toDouble()
                // posSide "long" bzw. Seite "sell" = Long-Position wurde zwangsverkauft
                val longLiq = d.optString("posSide") == "long" || (d.optString("posSide") == "net" && d.optString("side") == "sell")
                out.add(LiqEvent(d.getString("ts").toLong(), px, sz * cv * px, longLiq))
            }
        }
        return out
    }

    /** Orderbuch aus Binance + OKX + Bybit (Futures) zusammengelegt, mit großen Wänden. */
    fun depthMulti(coin: String): Book {
        val lv = ArrayList<Triple<Double, Double, Boolean>>()       // Preis, USD, Kaufseite
        var mid = 0.0
        val used = ArrayList<String>()
        try {
            val o = JSONObject(Net.get("https://fapi.binance.com/fapi/v1/depth?symbol=${coin}USDT&limit=1000"))
            val b = o.getJSONArray("bids"); val a = o.getJSONArray("asks")
            mid = (b.getJSONArray(0).getString(0).toDouble() + a.getJSONArray(0).getString(0).toDouble()) / 2
            for (i in 0 until b.length()) { val q = b.getJSONArray(i); val p = q.getString(0).toDouble(); lv.add(Triple(p, q.getString(1).toDouble() * p, true)) }
            for (i in 0 until a.length()) { val q = a.getJSONArray(i); val p = q.getString(0).toDouble(); lv.add(Triple(p, q.getString(1).toDouble() * p, false)) }
            used.add("Binance")
        } catch (e: Exception) { }
        try {
            val cv = okxCtVal(coin)
            val d = JSONObject(Net.get("https://www.okx.com/api/v5/market/books?instId=$coin-USDT-SWAP&sz=400")).getJSONArray("data").getJSONObject(0)
            for ((k, bid) in listOf("bids" to true, "asks" to false)) {
                val arr = d.getJSONArray(k)
                for (i in 0 until arr.length()) { val q = arr.getJSONArray(i); val p = q.getString(0).toDouble(); lv.add(Triple(p, q.getString(1).toDouble() * cv * p, bid)) }
            }
            if (mid == 0.0) mid = (d.getJSONArray("bids").getJSONArray(0).getString(0).toDouble() + d.getJSONArray("asks").getJSONArray(0).getString(0).toDouble()) / 2
            used.add("OKX")
        } catch (e: Exception) { }
        try {
            val r = JSONObject(Net.get("https://api.bybit.com/v5/market/orderbook?category=linear&symbol=${coin}USDT&limit=500")).getJSONObject("result")
            for ((k, bid) in listOf("b" to true, "a" to false)) {
                val arr = r.getJSONArray(k)
                for (i in 0 until arr.length()) { val q = arr.getJSONArray(i); val p = q.getString(0).toDouble(); lv.add(Triple(p, q.getString(1).toDouble() * p, bid)) }
            }
            used.add("Bybit")
        } catch (e: Exception) { }
        if (lv.isEmpty() || mid <= 0) throw RuntimeException("kein Orderbuch")
        val lo = mid * 0.92; val hi = mid * 1.08
        val rows = 160
        val bin = (hi - lo) / rows
        val bids = FloatArray(rows); val asks = FloatArray(rows)
        for ((p, usd, bid) in lv) {
            val r = ((p - lo) / bin).toInt()
            if (r !in 0 until rows) continue
            if (bid) bids[r] += usd.toFloat() else asks[r] += usd.toFloat()
        }
        val tot = FloatArray(rows) { bids[it] + asks[it] }
        val nz = tot.filter { it > 0 }
        val mean = if (nz.isEmpty()) 0.0 else nz.average()
        val walls = (0 until rows).filter { tot[it] >= mean * 4 }.sortedByDescending { tot[it] }.take(6)
            .map { r -> val p = lo + (r + 0.5) * bin; Wall(p, tot[r].toDouble(), p < mid) }
        return Book(System.currentTimeMillis(), lo, bin, bids, asks, walls, used.joinToString(" + "))
    }

    /** Orderbuch-Momentaufnahme (Binance Futures, 1000 Stufen) auf 160 Preisstufen um den Kurs verteilt. */
    fun depth(coin: String): Book {
        val o = JSONObject(Net.get("https://fapi.binance.com/fapi/v1/depth?symbol=${coin}USDT&limit=1000"))
        val b = o.getJSONArray("bids"); val a = o.getJSONArray("asks")
        val mid = (b.getJSONArray(0).getString(0).toDouble() + a.getJSONArray(0).getString(0).toDouble()) / 2
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (i in 0 until b.length()) lo = min(lo, b.getJSONArray(i).getString(0).toDouble())
        for (i in 0 until a.length()) hi = max(hi, a.getJSONArray(i).getString(0).toDouble())
        lo = max(lo, mid * 0.9); hi = min(hi, mid * 1.1)
        val rows = 160
        val bin = (hi - lo) / rows
        val bids = FloatArray(rows); val asks = FloatArray(rows)
        fun add(arr: JSONArray, dst: FloatArray) {
            for (i in 0 until arr.length()) {
                val q = arr.getJSONArray(i)
                val p = q.getString(0).toDouble()
                val r = ((p - lo) / bin).toInt()
                if (r in 0 until rows) dst[r] += (q.getString(1).toDouble() * p).toFloat()
            }
        }
        add(b, bids); add(a, asks)
        return Book(System.currentTimeMillis(), lo, bin, bids, asks)
    }
}
