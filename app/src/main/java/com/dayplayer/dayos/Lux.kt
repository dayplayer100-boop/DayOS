package com.dayplayer.dayos

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Nachbauten im Stil von LuxAlgo (nur für die private Nutzung):
 * Order-Block-Detector (Volumen-Pivot + Marktrichtung, Mitigation per Docht) und Volumen-Cluster (k-means).
 */
object Lux {
    class Ob(val idx: Int, val top: Double, val btm: Double, val bull: Boolean)
    class Cluster(val rank: Int, val lo: Double, val bin: Double, val vols: DoubleArray, val poc: Double)
    class Result(val obs: List<Ob>, val clusters: List<Cluster>)

    fun compute(cs: List<Candle>, obLen: Int = 5): Result {
        val n = cs.size
        if (n < obLen * 3) return Result(emptyList(), emptyList())
        val bull = ArrayList<Ob>(); val bear = ArrayList<Ob>()
        var os = 0
        for (i in obLen * 2 until n) {
            val j = i - obLen
            var upper = -Double.MAX_VALUE; var lower = Double.MAX_VALUE
            for (q in i - obLen + 1..i) { upper = max(upper, cs[q].h); lower = min(lower, cs[q].l) }
            os = if (cs[j].h > upper) 0 else if (cs[j].l < lower) 1 else os
            var piv = j + obLen < n
            if (piv) for (q in j - obLen..j + obLen) if (q != j && cs[q].v >= cs[j].v) { piv = false; break }
            val hl2 = (cs[j].h + cs[j].l) / 2
            if (piv && os == 1) bull.add(Ob(j, hl2, cs[j].l, true))
            if (piv && os == 0) bear.add(Ob(j, cs[j].h, hl2, false))
            // Mitigation (Docht)
            bull.removeAll { it.idx < j && lower < it.btm }
            bear.removeAll { it.idx < j && upper > it.top }
        }
        val obs = bull.sortedByDescending { it.top }.take(2) + bear.sortedBy { it.btm }.take(2)

        // k-means-Cluster der letzten 200 Kerzen (hl2, volumengewichtet), Top 3 nach Volumen
        val m = min(200, n); val k = 5
        val p = DoubleArray(m) { (cs[n - 1 - it].h + cs[n - 1 - it].l) / 2 }
        val v = DoubleArray(m) { cs[n - 1 - it].v }
        val minP = p.minOrNull()!!; val maxP = p.maxOrNull()!!
        val cen = DoubleArray(k) { minP + (it + 1) * (maxP - minP) / (k + 1) }
        val asg = IntArray(m)
        repeat(30) {
            for (i in 0 until m) { var best = 0; var bd = Double.MAX_VALUE; for (c in 0 until k) { val d = abs(p[i] - cen[c]); if (d < bd) { bd = d; best = c } }; asg[i] = best }
            val spv = DoubleArray(k); val sv = DoubleArray(k)
            for (i in 0 until m) { spv[asg[i]] += p[i] * v[i]; sv[asg[i]] += v[i] }
            for (c in 0 until k) if (sv[c] > 0) cen[c] = spv[c] / sv[c]
        }
        val tot = DoubleArray(k); for (i in 0 until m) tot[asg[i]] += v[i]
        val order = (0 until k).sortedByDescending { tot[it] }
        val cl = ArrayList<Cluster>()
        for ((rank, c) in order.take(3).withIndex()) {
            if (tot[c] <= 0) continue
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (i in 0 until m) if (asg[i] == c) { lo = min(lo, cs[n - 1 - i].l); hi = max(hi, cs[n - 1 - i].h) }
            val rows = 20
            val bin = max((hi - lo) / rows, 1e-12)
            val vols = DoubleArray(rows)
            for (i in 0 until m) if (asg[i] == c) {
                val kk = cs[n - 1 - i]; val wr = max(kk.h - kk.l, 1e-12)
                for (b in 0 until rows) {
                    val bl = lo + b * bin
                    val iL = max(kk.l, bl); val iH = min(kk.h, bl + bin)
                    if (iH > iL) vols[b] += kk.v * (iH - iL) / wr
                }
            }
            var pi = 0; for (b in 0 until rows) if (vols[b] > vols[pi]) pi = b
            cl.add(Cluster(rank, lo, bin, vols, lo + (pi + 0.5) * bin))
        }
        return Result(obs, cl)
    }
}
