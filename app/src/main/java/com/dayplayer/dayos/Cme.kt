package com.dayplayer.dayos

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.Executors

/**
 * CME-Group-Futures (CME, CBOT, NYMEX, COMEX): Kontraktliste, Kontraktdaten, Frontmonat, Vorwärtskurve.
 * Kurse über Yahoo (ca. 10 Min verzögert, kostenlos).
 */
object Cme {
    /** Verfallsregel für den Frontmonat (Näherung, ohne Feiertage). */
    enum class Roll { INDEX, FX, BOND, CL, NG, METAL, CRYPTO }

    class Spec(
        val sym: String, val name: String, val exch: String, val group: String,
        val mult: Double, val tick: Double, val months: String, val roll: Roll, val unit: String,
    ) {
        val yx get() = when (exch) { "CBOT" -> "CBT"; "NYMEX" -> "NYM"; "COMEX" -> "CMX"; else -> "CME" }
        val tickValue get() = mult * tick
    }

    private const val Q = "HMUZ"
    private const val ALL = "FGHJKMNQUVXZ"

    val list = listOf(
        Spec("ES", "E-mini S&P 500", "CME", "Indizes", 50.0, 0.25, Q, Roll.INDEX, "Indexpunkte"),
        Spec("MES", "Micro E-mini S&P 500", "CME", "Indizes", 5.0, 0.25, Q, Roll.INDEX, "Indexpunkte"),
        Spec("NQ", "E-mini Nasdaq-100", "CME", "Indizes", 20.0, 0.25, Q, Roll.INDEX, "Indexpunkte"),
        Spec("MNQ", "Micro E-mini Nasdaq-100", "CME", "Indizes", 2.0, 0.25, Q, Roll.INDEX, "Indexpunkte"),
        Spec("YM", "E-mini Dow Jones", "CBOT", "Indizes", 5.0, 1.0, Q, Roll.INDEX, "Indexpunkte"),
        Spec("MYM", "Micro E-mini Dow Jones", "CBOT", "Indizes", 0.5, 1.0, Q, Roll.INDEX, "Indexpunkte"),
        Spec("RTY", "E-mini Russell 2000", "CME", "Indizes", 50.0, 0.1, Q, Roll.INDEX, "Indexpunkte"),
        Spec("M2K", "Micro E-mini Russell 2000", "CME", "Indizes", 5.0, 0.1, Q, Roll.INDEX, "Indexpunkte"),
        Spec("GC", "Gold", "COMEX", "Metalle", 100.0, 0.1, "GJMQVZ", Roll.METAL, "Feinunzen"),
        Spec("MGC", "Micro Gold", "COMEX", "Metalle", 10.0, 0.1, "GJMQVZ", Roll.METAL, "Feinunzen"),
        Spec("SI", "Silber", "COMEX", "Metalle", 5000.0, 0.005, "HKNUZ", Roll.METAL, "Feinunzen"),
        Spec("SIL", "Micro Silber", "COMEX", "Metalle", 1000.0, 0.005, "HKNUZ", Roll.METAL, "Feinunzen"),
        Spec("HG", "Kupfer", "COMEX", "Metalle", 25000.0, 0.0005, "HKNUZ", Roll.METAL, "Pfund"),
        Spec("CL", "Rohöl WTI", "NYMEX", "Energie", 1000.0, 0.01, ALL, Roll.CL, "Barrel"),
        Spec("MCL", "Micro Rohöl WTI", "NYMEX", "Energie", 100.0, 0.01, ALL, Roll.CL, "Barrel"),
        Spec("NG", "Erdgas Henry Hub", "NYMEX", "Energie", 10000.0, 0.001, ALL, Roll.NG, "MMBtu"),
        Spec("6E", "Euro FX", "CME", "Währungen", 125000.0, 0.00005, Q, Roll.FX, "EUR"),
        Spec("M6E", "Micro EUR/USD", "CME", "Währungen", 12500.0, 0.0001, Q, Roll.FX, "EUR"),
        Spec("6B", "Britisches Pfund", "CME", "Währungen", 62500.0, 0.0001, Q, Roll.FX, "GBP"),
        Spec("6S", "Schweizer Franken", "CME", "Währungen", 125000.0, 0.00005, Q, Roll.FX, "CHF"),
        Spec("6J", "Japanischer Yen", "CME", "Währungen", 12500000.0, 0.0000005, Q, Roll.FX, "JPY"),
        Spec("6C", "Kanadischer Dollar", "CME", "Währungen", 100000.0, 0.00005, Q, Roll.FX, "CAD"),
        Spec("6A", "Australischer Dollar", "CME", "Währungen", 100000.0, 0.00005, Q, Roll.FX, "AUD"),
        Spec("ZB", "US-Anleihe 30 J.", "CBOT", "Zinsen", 1000.0, 1.0 / 32, Q, Roll.BOND, "100.000 $ Nennwert"),
        Spec("ZN", "US-Anleihe 10 J.", "CBOT", "Zinsen", 1000.0, 1.0 / 64, Q, Roll.BOND, "100.000 $ Nennwert"),
        Spec("BTC", "Bitcoin", "CME", "Krypto", 5.0, 5.0, ALL, Roll.CRYPTO, "BTC"),
        Spec("MBT", "Micro Bitcoin", "CME", "Krypto", 0.1, 5.0, ALL, Roll.CRYPTO, "BTC"),
        Spec("ETH", "Ether", "CME", "Krypto", 50.0, 0.5, ALL, Roll.CRYPTO, "ETH"),
    )
    val bySym = list.associateBy { it.sym }

    /** Für die bestehende Instrumentenauswahl (Symbol → Anzeigename). */
    val names: LinkedHashMap<String, String> = LinkedHashMap<String, String>().apply { for (s in list) put(s.sym, "${s.name} · ${s.exch}") }

    // ───── Frontmonat ─────

    private const val CODES = "FGHJKMNQUVXZ"
    private fun nthWeekday(y: Int, m: Int, n: Int, d: DayOfWeek) =
        LocalDate.of(y, m, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, d))
    private fun lastBizDay(y: Int, m: Int): LocalDate {
        var x = LocalDate.of(y, m, 1).with(TemporalAdjusters.lastDayOfMonth())
        while (x.dayOfWeek == DayOfWeek.SATURDAY || x.dayOfWeek == DayOfWeek.SUNDAY) x = x.minusDays(1)
        return x
    }

    /** Letzter Handelstag (Näherung) des Kontrakts mit Liefermonat y/m. */
    private fun lastTrade(s: Spec, y: Int, m: Int): LocalDate {
        val prev = LocalDate.of(y, m, 1).minusMonths(1)
        return when (s.roll) {
            Roll.INDEX -> nthWeekday(y, m, 3, DayOfWeek.FRIDAY)
            Roll.FX -> nthWeekday(y, m, 3, DayOfWeek.WEDNESDAY).minusDays(2)
            Roll.BOND, Roll.METAL -> lastBizDay(prev.year, prev.monthValue).minusDays(2)   // vor First Notice
            Roll.CL -> LocalDate.of(prev.year, prev.monthValue, 20).minusDays(3)
            Roll.NG -> lastBizDay(prev.year, prev.monthValue).minusDays(3)
            Roll.CRYPTO -> LocalDate.of(y, m, 1).with(TemporalAdjusters.lastInMonth(DayOfWeek.FRIDAY))
        }
    }

    /** Die nächsten n Kontrakte ab heute als (Code wie „Z26“, Monat). */
    fun contracts(s: Spec, n: Int): List<Pair<String, LocalDate>> {
        val today = LocalDate.now(ZoneId.of("America/Chicago"))
        val out = ArrayList<Pair<String, LocalDate>>()
        var d = LocalDate.of(today.year, today.monthValue, 1)
        var guard = 0
        while (out.size < n && guard++ < 60) {
            val c = CODES[d.monthValue - 1]
            if (c in s.months && !lastTrade(s, d.year, d.monthValue).isBefore(today))
                out.add("$c${d.year % 100}" to d)
            d = d.plusMonths(1)
        }
        return out
    }

    fun frontMonth(s: Spec): String = contracts(s, 1).firstOrNull()?.let { (code, d) -> s.sym + code[0] + d.year } ?: "–"

    // ───── Daten ─────

    class Info(
        val price: Double, val prev: Double, val dayLo: Double, val dayHi: Double,
        val yLo: Double, val yHi: Double, val volume: Double, val currency: String,
    ) { val change get() = price - prev; val pct get() = if (prev > 0) change / prev * 100 else 0.0 }

    /** Kurs, Tages- und 52-Wochen-Spanne aus einem Abruf (Tageskerzen, 1 Jahr). */
    fun info(sym: String): Info {
        val r = JSONObject(Net.get("https://query1.finance.yahoo.com/v8/finance/chart/$sym=F?interval=1d&range=1y"))
            .getJSONObject("chart").getJSONArray("result").getJSONObject(0)
        val m = r.getJSONObject("meta")
        val q = r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
        val h = q.getJSONArray("high"); val l = q.getJSONArray("low"); val v = q.getJSONArray("volume"); val c = q.getJSONArray("close")
        var yHi = Double.NaN; var yLo = Double.NaN; var last = -1
        for (i in 0 until h.length()) {
            if (h.isNull(i) || l.isNull(i)) continue
            yHi = if (yHi.isNaN()) h.getDouble(i) else maxOf(yHi, h.getDouble(i))
            yLo = if (yLo.isNaN()) l.getDouble(i) else minOf(yLo, l.getDouble(i))
            last = i
        }
        val p = m.optDouble("regularMarketPrice", if (last >= 0) c.optDouble(last) else Double.NaN)
        var prev = m.optDouble("previousClose", Double.NaN)
        if (prev.isNaN() && last > 0) prev = c.optDouble(last - 1)
        val dHi = m.optDouble("regularMarketDayHigh", if (last >= 0) h.getDouble(last) else p)
        val dLo = m.optDouble("regularMarketDayLow", if (last >= 0) l.getDouble(last) else p)
        val vol = m.optDouble("regularMarketVolume", if (last >= 0 && !v.isNull(last)) v.getDouble(last) else 0.0)
        return Info(p, prev, dLo, dHi, minOf(m.optDouble("fiftyTwoWeekLow", yLo), yLo).takeUnless { it.isNaN() } ?: p,
            maxOf(m.optDouble("fiftyTwoWeekHigh", yHi), yHi).takeUnless { it.isNaN() } ?: p, vol, m.optString("currency", "USD"))
    }

    /** Vorwärtskurve: Kurse der nächsten Kontraktmonate (fehlende werden übersprungen). */
    fun curve(s: Spec, n: Int = 6): List<Pair<String, Double>> = contracts(s, n).mapNotNull { (code, d) ->
        try {
            val m = JSONObject(Net.get("https://query1.finance.yahoo.com/v8/finance/chart/${s.sym}$code.${s.yx}?interval=1d&range=5d"))
                .getJSONObject("chart").getJSONArray("result").getJSONObject(0).getJSONObject("meta")
            val p = m.optDouble("regularMarketPrice", Double.NaN)
            if (p.isNaN() || p <= 0) null else String.format(Locale.GERMANY, "%02d/%02d", d.monthValue, d.year % 100) to p
        } catch (e: Exception) { null }
    }

    private fun num(v: Double, digits: Int = 2): String {
        val nf = java.text.NumberFormat.getNumberInstance(Locale.GERMANY)
        nf.minimumFractionDigits = 0; nf.maximumFractionDigits = digits
        return nf.format(v)
    }

    // ───── Auswahl-Liste (wie Watchlist: Symbol, Name, Börse, Kurs, %) ─────

    fun picker(a: Activity, current: String, pick: (String) -> Unit) {
        val pool = Executors.newFixedThreadPool(4)
        val d = Sheet.open(a, "CME-Futures · ~10 Min verzögert", widthDp = 420) { p, dlg ->
            Sheet.note(p, "Tipp: im Chart auf den Kurs tippen → Kontrakt-Info mit Tagesbereich, 52W-Spanne und Vorwärtskurve.")
            var group = ""
            for (s in list) {
                if (s.group != group) { group = s.group; Sheet.section(p, group) }
                val r = LinearLayout(a).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8))
                    background = Ui.bg(if (s.sym == current) 0x33F7931A else 0x22000000, a.dpf(12f))
                    setOnClickListener { dlg.dismiss(); pick(s.sym) }
                }
                val left = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                left.addView(TextView(a).apply { text = s.sym; textSize = 15f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD })
                left.addView(TextView(a).apply { text = s.name; textSize = 12f; setTextColor(Ui.MUT); maxLines = 1 })
                r.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val right = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                val pv = TextView(a).apply { text = s.exch; textSize = 14f; setTextColor(Ui.INK); gravity = Gravity.END }
                val cv = TextView(a).apply { text = "…"; textSize = 12f; setTextColor(Ui.MUT); gravity = Gravity.END }
                right.addView(pv); right.addView(cv)
                r.addView(right)
                p.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(5) })
                pool.execute {
                    val (pr, ch) = (try { Api.cmeQuote(s.sym) } catch (e: Exception) { null }) ?: return@execute
                    r.post {
                        pv.text = Ui.price(pr)
                        cv.text = "${s.exch} · ${Ui.pct(ch)}"; cv.setTextColor(if (ch >= 0) Ui.UP else Ui.DN)
                    }
                }
            }
        }
        d.setOnDismissListener { pool.shutdownNow() }
    }

    // ───── Kontrakt-Infoblatt (Tagesbereich, 52W-Spanne, Vorwärtskurve, Kontraktdaten) ─────

    fun sheet(a: Activity, sym: String) {
        val s = bySym[sym] ?: return
        val io = Executors.newSingleThreadExecutor()
        val d = Sheet.open(a, "${sym}1!", widthDp = 420) { p, _ ->
            Sheet.note(p, "${s.name} Futures · ${s.exch}")
            val price = TextView(a).apply { text = "…"; textSize = 26f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD }
            val chg = TextView(a).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setPadding(a.dp(10), 0, 0, 0) }
            val head = LinearLayout(a).apply { gravity = Gravity.BOTTOM; addView(price); addView(chg) }
            p.addView(head)
            val day = RangeBar(a); val year = RangeBar(a)
            fun bar(title: String, b: RangeBar): TextView {
                val lbl = TextView(a).apply { text = title; textSize = 12f; setTextColor(Ui.MUT); setPadding(0, a.dp(12), 0, a.dp(2)) }
                p.addView(lbl)
                p.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(30)))
                return lbl
            }
            val dayLbl = bar("Tagesbereich", day)
            val yearLbl = bar("52W-Spanne", year)

            Sheet.section(p, "Vorwärtskurve")
            val curveView = LineView(a).apply { color = 0xFF3D6BFF.toInt() }
            val curveNote = TextView(a).apply { text = "Lade Kontraktmonate …"; textSize = 12f; setTextColor(Ui.MUT) }
            p.addView(curveNote)
            p.addView(curveView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(130)))

            Sheet.section(p, "Kontrakt-Highlights")
            fun row(k: String, v: String): TextView {
                val r = LinearLayout(a).apply { setPadding(0, a.dp(4), 0, a.dp(4)) }
                r.addView(TextView(a).apply { text = k; textSize = 14f; setTextColor(Ui.MUT) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val t = TextView(a).apply { text = v; textSize = 14f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD }
                r.addView(t); p.addView(r); return t
            }
            val volTv = row("Volumen", "…")
            row("Kontraktgröße", "${num(s.mult, 4)} × ${s.unit}")
            row("Tick", "${num(s.tick, 7)} = ${num(s.tickValue, 2)} $")
            row("1 Punkt", "${num(s.mult, 2)} $")
            row("Frontmonat (≈)", frontMonth(s))
            Sheet.note(p, "Kurse ca. 10 Min verzögert · historische Daten, keine Anlageempfehlung.")

            io.execute {
                val inf = try { info(sym) } catch (e: Exception) { null }
                price.post {
                    if (inf == null) { price.text = "–"; chg.text = "nicht erreichbar"; chg.setTextColor(Ui.MUT); return@post }
                    val col = if (inf.change >= 0) Ui.UP else Ui.DN
                    price.text = Ui.price(inf.price) + " " + inf.currency
                    chg.text = (if (inf.change >= 0) "+" else "") + Ui.price(inf.change) + "  " + Ui.pct(inf.pct); chg.setTextColor(col)
                    day.set(inf.dayLo, inf.dayHi, inf.price, inf.prev)
                    year.set(inf.yLo, inf.yHi, inf.price, Double.NaN)
                    dayLbl.text = "Tagesbereich   ${Ui.price(inf.dayLo)} – ${Ui.price(inf.dayHi)}"
                    yearLbl.text = "52W-Spanne   ${Ui.price(inf.yLo)} – ${Ui.price(inf.yHi)}"
                    volTv.text = if (inf.volume > 0) Ui.vol(inf.volume) else "–"
                }
                val cv = curve(s)
                curveView.post {
                    if (cv.size >= 2) { curveView.labels = cv.map { it.first }; curveView.values = cv.map { it.second }; curveNote.text = cv.joinToString("   ") { "${it.first}: ${Ui.price(it.second)}" } }
                    else { curveNote.text = "Keine Kontraktmonate abrufbar."; curveView.visibility = View.GONE }
                }
            }
        }
        d.setOnDismissListener { io.shutdownNow() }
    }
}

/** Spannen-Balken: grau = ganze Spanne, farbig = Vortag→jetzt (falls bekannt), Dreieck = aktueller Kurs. */
class RangeBar(ctx: Context) : View(ctx) {
    private var lo = 0.0; private var hi = 0.0; private var now = Double.NaN; private var ref = Double.NaN
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tri = Path()

    fun set(lo: Double, hi: Double, now: Double, ref: Double) { this.lo = lo; this.hi = hi; this.now = now; this.ref = ref; invalidate() }

    override fun onDraw(c: Canvas) {
        if (hi <= lo || now.isNaN()) return
        val pad = context.dpf(6f); val w = width - 2 * pad
        val y = context.dpf(8f); val th = context.dpf(6f)
        fun x(v: Double) = pad + (((v - lo) / (hi - lo)).coerceIn(0.0, 1.0) * w).toFloat()
        p.color = Ui.LINE
        c.drawRoundRect(pad, y, pad + w, y + th, th, th, p)
        if (!ref.isNaN()) {
            p.color = if (now >= ref) Ui.UP else Ui.DN
            c.drawRect(minOf(x(ref), x(now)), y, maxOf(x(ref), x(now)), y + th, p)
        }
        val xn = x(now); val s = context.dpf(6f)
        tri.reset(); tri.moveTo(xn, y + th + 2); tri.lineTo(xn - s, y + th + 2 + s * 1.4f); tri.lineTo(xn + s, y + th + 2 + s * 1.4f); tri.close()
        p.color = Ui.INK; c.drawPath(tri, p)
    }
}
