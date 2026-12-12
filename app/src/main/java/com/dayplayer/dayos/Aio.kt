package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Nachbau des Kerns von Daniels TradingView-Indikator "AIO + Spot/Futures v5.6":
 * Spot/Futures-Kaufdruck, Wellenanker (Open Interest + CVD), Top/Bottom-Signale (6 Punkte), Gesamtscore.
 * Daten: Binance Spot + Futures (echtes Taker-Kaufvolumen), Binance Open Interest, Funding, Coinbase, Bitfinex, CoinGecko.
 */
object Aio {
    class Signal(val idx: Int, val top: Boolean, val score: Int, val why: String, val price: Double)

    class Result(
        val spot: DoubleArray, val fut: DoubleArray,        // 0–100, NaN = keine Daten
        val wave: DoubleArray, val sig: DoubleArray,        // bereits auf 0–100 skaliert (50 = neutral)
        val posCls: IntArray,                                // 1 neue Longs, 2 neue Shorts, 3 Shorts schließen, 4 Longs schließen
        val wvUp: BooleanArray, val wvDn: BooleanArray,
        val divBear: BooleanArray, val divBull: BooleanArray,
        val signals: List<Signal>,
        val extLvl: Double,
        val dash: List<Pair<String, Pair<String, Int>>>      // Dashboard: Name → (Text, Farbe)
    )

    private fun cum(a: DoubleArray): DoubleArray { val o = DoubleArray(a.size); var s = 0.0; for (i in a.indices) { s += a[i]; o[i] = s }; return o }

    private fun zscore(x: DoubleArray, n: Int): DoubleArray {
        val o = DoubleArray(x.size)
        for (i in x.indices) {
            val a = max(0, i - n + 1); val cnt = i - a + 1
            var m = 0.0; for (j in a..i) m += x[j]; m /= cnt
            var v = 0.0; for (j in a..i) v += (x[j] - m) * (x[j] - m)
            val sd = sqrt(v / cnt)
            o[i] = if (sd > 0) (x[i] - m) / sd else 0.0
        }
        return o
    }

    private fun pivotHigh(a: DoubleArray, l: Int, r: Int, i: Int): Boolean {
        if (i - l < 0 || i + r >= a.size) return false
        for (j in i - l..i + r) if (j != i && a[j] >= a[i]) return false
        return true
    }

    private fun pivotLow(a: DoubleArray, l: Int, r: Int, i: Int): Boolean {
        if (i - l < 0 || i + r >= a.size) return false
        for (j in i - l..i + r) if (j != i && a[j] <= a[i]) return false
        return true
    }

    private fun atr(cs: List<Candle>, p: Int): DoubleArray {
        val o = DoubleArray(cs.size)
        for (i in cs.indices) {
            val k = cs[i]
            val tr = if (i == 0) k.h - k.l else maxOf(k.h - k.l, abs(k.h - cs[i - 1].c), abs(k.l - cs[i - 1].c))
            o[i] = if (i == 0) tr else (o[i - 1] * (p - 1) + tr) / p
        }
        return o
    }

    /**
     * @param cs Kerzen des Charts
     * @param spot/fut Binance-Kerzen mit Taker-Volumen (per Zeitstempel zugeordnet)
     * @param oi Open Interest (Zeit, USD)
     */
    fun compute(cs: List<Candle>, spot: List<Flow.Bar>, fut: List<Flow.Bar>, oi: List<Pair<Long, Double>>,
                funding: Double?, cbPrem: Double?, bfx: Pair<Double, Double>?, domi: Pair<Double, Double>?): Result {
        val n = cs.size
        if (n < 30) return Result(DoubleArray(n) { Double.NaN }, DoubleArray(n) { Double.NaN }, DoubleArray(n) { 50.0 }, DoubleArray(n) { 50.0 },
            IntArray(n), BooleanArray(n), BooleanArray(n), BooleanArray(n), BooleanArray(n), emptyList(), 2.0, emptyList())
        val sMap = spot.associateBy { it.t }; val fMap = fut.associateBy { it.t }
        val sD = DoubleArray(n) { sMap[cs[it].t]?.delta ?: 0.0 }
        val fD = DoubleArray(n) { fMap[cs[it].t]?.delta ?: 0.0 }
        val sSeen = cs.indices.firstOrNull { sMap.containsKey(cs[it].t) } ?: n
        val fSeen = cs.indices.firstOrNull { fMap.containsKey(cs[it].t) } ?: n

        // Spot/Futures-Kaufdruck = EMA3(RSI14(kumuliertes Delta))
        val spotP = Ind.ema(Ind.rsi(cum(sD), 14), 3).mapIndexed { i, v -> if (i < sSeen + 15) Double.NaN else v }.toDoubleArray()
        val futP = Ind.ema(Ind.rsi(cum(fD), 14), 3).mapIndexed { i, v -> if (i < fSeen + 15) Double.NaN else v }.toDoubleArray()

        // Open Interest je Kerze
        val oiAt = DoubleArray(n) { Double.NaN }
        if (oi.isNotEmpty()) {
            var j = 0
            for (i in 0 until n) {
                while (j + 1 < oi.size && oi[j + 1].first <= cs[i].t) j++
                if (oi[j].first <= cs[i].t + (if (n > 1) cs[1].t - cs[0].t else 0)) oiAt[i] = oi[j].second
            }
        }
        val oiD = DoubleArray(n) { if (it > 0 && !oiAt[it].isNaN() && !oiAt[it - 1].isNaN()) oiAt[it] - oiAt[it - 1] else 0.0 }
        val oiOk = oiAt.any { !it.isNaN() }

        // Wellenanker
        val cvd = DoubleArray(n) { if (fMap.containsKey(cs[it].t)) fD[it] else sD[it] }
        val zOI = zscore(oiD, 50); val zCVD = zscore(cvd, 50)
        val raw = DoubleArray(n) { if (oiOk && !oiAt[it].isNaN()) 0.5 * zOI[it] + 0.5 * zCVD[it] else zCVD[it] }
        val wave = Ind.ema(raw, 5); val sigW = Ind.ema(wave, 9)
        fun wvS(v: Double) = max(2.0, min(98.0, 50.0 + v * 12.5))
        val extLvl = 2.0
        val pos = IntArray(n) { i ->
            if (i == 0 || oiAt[i].isNaN()) 0 else {
                val up = cs[i].c > cs[i - 1].c; val dn = cs[i].c < cs[i - 1].c
                when { oiD[i] > 0 && up -> 1; oiD[i] > 0 && dn -> 2; oiD[i] < 0 && up -> 3; oiD[i] < 0 && dn -> 4; else -> 0 }
            }
        }
        val up = BooleanArray(n) { it > 0 && wave[it] > sigW[it] && wave[it - 1] <= sigW[it - 1] }
        val dn = BooleanArray(n) { it > 0 && wave[it] < sigW[it] && wave[it - 1] >= sigW[it - 1] }
        // Divergenzen Preis vs. Welle (Pivot 5)
        val divBear = BooleanArray(n); val divBull = BooleanArray(n)
        var lwH = Double.NaN; var lpH = Double.NaN; var lwL = Double.NaN; var lpL = Double.NaN
        for (i in 5 until n - 5) {
            if (pivotHigh(wave, 5, 5, i)) {
                if (!lwH.isNaN() && cs[i].h > lpH && wave[i] < lwH && wave[i] > 0) divBear[i] = true
                lwH = wave[i]; lpH = cs[i].h
            }
            if (pivotLow(wave, 5, 5, i)) {
                if (!lwL.isNaN() && cs[i].l < lpL && wave[i] > lwL && wave[i] < 0) divBull[i] = true
                lwL = wave[i]; lpL = cs[i].l
            }
        }

        // Top/Bottom-Signale (Punkte: Divergenz · Überkauft · Hebel · Volumen · Docht · Trend)
        val c = DoubleArray(n) { cs[it].c }
        val h = DoubleArray(n) { cs[it].h }; val l = DoubleArray(n) { cs[it].l }
        val emaT = Ind.ema(c, 200)
        val avgV = Ind.sma(DoubleArray(n) { cs[it].v }, 20)
        val at = atr(cs, 14)
        val pivL = 10; val pivR = 3
        val sigs = ArrayList<Signal>()
        var lastPH = Double.NaN; var lastPHsp = Double.NaN; var lastPL = Double.NaN; var lastPLsp = Double.NaN
        var lastTop = -1000; var lastBot = -1000
        for (b in pivL until n) {
            val p = b - pivR
            if (p < pivL) continue
            val k = cs[p]
            val rng = k.h - k.l
            if (pivotHigh(h, pivL, pivR, p)) {
                val sp = spotP[p]; val fu = futP[p]
                var score = 0; val why = StringBuilder()
                if (!lastPH.isNaN() && k.h > lastPH && sp < lastPHsp) { score++; why.append("• Neues Hoch, aber Spot kauft weniger (Divergenz)\n") }
                if (sp > 65 || fu > 65) { score++; why.append("• Überkauft\n") }
                if (fu > sp + 5) { score++; why.append("• Anstieg von Hebel/Futures getragen\n") }
                if (k.v > 1.8 * avgV[p]) { score++; why.append("• Volumen-Spitze\n") }
                if (rng > 0 && (k.h - max(k.o, k.c)) / rng >= 0.45) { score++; why.append("• Langer Docht oben\n") }
                if (k.c < emaT[p]) { score++; why.append("• Trend abwärts (unter EMA 200)\n") }
                var swLo = Double.MAX_VALUE; for (j in max(0, p - pivL * 2)..p) swLo = min(swLo, l[j])
                if (score >= 3 && c[b] < (k.h + k.l) / 2 && k.h - swLo >= 1.5 * at[p] && b - lastTop > 8) {
                    sigs.add(Signal(p, true, score, why.toString().trim(), k.h)); lastTop = b
                }
                lastPH = k.h; lastPHsp = sp
            }
            if (pivotLow(l, pivL, pivR, p)) {
                val sp = spotP[p]; val fu = futP[p]
                var score = 0; val why = StringBuilder()
                if (!lastPL.isNaN() && k.l < lastPL && sp > lastPLsp) { score++; why.append("• Neues Tief, aber Spot kauft mehr (Divergenz)\n") }
                if (sp < 35 || fu < 35) { score++; why.append("• Überverkauft\n") }
                if (sp > fu + 5) { score++; why.append("• Spot kauft, Hebel wird ausgespült\n") }
                if (k.v > 1.8 * avgV[p]) { score++; why.append("• Volumen-Spitze (Kapitulation)\n") }
                if (rng > 0 && (min(k.o, k.c) - k.l) / rng >= 0.45) { score++; why.append("• Langer Docht unten\n") }
                if (k.c > emaT[p]) { score++; why.append("• Trend aufwärts (über EMA 200)\n") }
                var swHi = -Double.MAX_VALUE; for (j in max(0, p - pivL * 2)..p) swHi = max(swHi, h[j])
                if (score >= 3 && c[b] > (k.h + k.l) / 2 && swHi - k.l >= 1.5 * at[p] && b - lastBot > 8) {
                    sigs.add(Signal(p, false, score, why.toString().trim(), k.l)); lastBot = b
                }
                lastPL = k.l; lastPLsp = sp
            }
        }

        // Dashboard
        val dash = ArrayList<Pair<String, Pair<String, Int>>>()
        val e50 = Ind.ema(c, 50); val e100 = Ind.ema(c, 100)
        val last = n - 1
        val bull = e50[last] > e100[last] && e100[last] > emaT[last]
        val bear = e50[last] < e100[last] && e100[last] < emaT[last]
        dash.add("Trend" to ((if (bull) "▲ aufwärts" else if (bear) "▼ abwärts" else "◆ seitwärts") to (if (bull) Ui.UP else if (bear) Ui.DN else 0xFFFACC15.toInt())))
        val sp = spotP[last]; val fu = futP[last]
        val who = when {
            sp.isNaN() && fu.isNaN() -> "keine Daten"
            sp.isNaN() -> "keine Spot-Daten"
            fu.isNaN() -> "keine Futures-Daten"
            sp > fu + 5 -> "Spot kauft – echtes Geld"
            fu > sp + 5 -> "Hebel treibt – Vorsicht"
            else -> "ausgeglichen"
        }
        dash.add("Spot / Futures" to (who to (if (!sp.isNaN() && !fu.isNaN() && sp > fu + 5) 0xFF22C55E.toInt() else if (!fu.isNaN() && !sp.isNaN() && fu > sp + 5) 0xFFFB923C.toInt() else Ui.MUT)))
        val s = IntArray(5)
        for (i in max(0, n - 10) until n) if (pos[i] in 1..4) s[pos[i]] += 1
        val dom = (1..4).maxByOrNull { s[it] } ?: 1
        val domTxt = if (!oiOk || s[dom] == 0) "OI n/v – nur CVD" else when (dom) { 1 -> "Neue Longs dominieren"; 2 -> "Neue Shorts dominieren"; 3 -> "Shorts schließen"; else -> "Longs schließen / Liquidationen" }
        dash.add("Positionen" to ("$domTxt · " + String.format(java.util.Locale.GERMANY, "%+.1f", wave[last]) to (if (dom == 1 || dom == 3) Ui.UP else if (dom == 2 || dom == 4) Ui.DN else Ui.MUT)))
        // Gesamtscore −100…+100
        fun clamp1(x: Double) = max(-1.0, min(1.0, x))
        var num = 0.0; var den = 0.0
        num += clamp1(wave[last] / extLvl) * 30; den += 30
        if (funding != null) { num += clamp1(-funding / 0.05) * 20; den += 20 }
        if (bfx != null) { num += clamp1(bfx.second / 5.0) * 15; den += 15 }
        if (cbPrem != null) { num += clamp1(cbPrem / 0.1) * 20; den += 20 }
        val g = 100 * num / den
        val gTxt = when { g >= 50 -> "stark bullisch"; g >= 15 -> "bullisch"; g > -15 -> "neutral"; g > -50 -> "bärisch"; else -> "stark bärisch" }
        dash.add("Gesamtscore" to (String.format(java.util.Locale.GERMANY, "%+.0f  %s", g, gTxt) to (if (g >= 15) Ui.UP else if (g <= -15) Ui.DN else Ui.MUT)))
        val f = java.util.Locale.GERMANY
        dash.add("Funding" to ((if (funding == null) "n/v" else String.format(f, "%+.4f %%/8h", funding) + (if (funding >= 0.05) " · Longs überhebelt" else if (funding <= -0.05) " · Shorts überhebelt" else "")) to Ui.MUT))
        dash.add("Coinbase-Prämie" to ((if (cbPrem == null) "n/v" else String.format(f, "%+.3f %%", cbPrem) + (if (cbPrem > 0.01) " · US-Kaufdruck" else if (cbPrem < -0.01) " · US-Verkaufsdruck" else " · neutral")) to Ui.MUT))
        dash.add("Bitfinex L/S" to ((if (bfx == null) "n/v" else String.format(f, "%.2f · %+.1f %% (24h)", bfx.first, bfx.second)) to Ui.MUT))
        dash.add("Markt" to ((if (domi == null) "n/v" else String.format(f, "USDT.D %.2f %% · BTC.D %.1f %%", domi.first, domi.second)) to Ui.MUT))
        return Result(spotP, futP, DoubleArray(n) { wvS(wave[it]) }, DoubleArray(n) { wvS(sigW[it]) }, pos, up, dn, divBear, divBull, sigs, extLvl, dash)
    }
}
