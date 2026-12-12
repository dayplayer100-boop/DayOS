package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Geteilter Bildschirm innerhalb von DayOS: zwei Bereiche (Chart oder Webseite),
 * nebeneinander oder übereinander, tauschbar, Trennlinie verschiebbar.
 */
class SplitActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("split", MODE_PRIVATE) }
    private lateinit var area: LinearLayout
    private lateinit var paneA: FrameLayout
    private lateinit var paneB: FrameLayout
    private lateinit var bar: LinearLayout

    private val types = linkedMapOf("chart" to "📈 Chart", "web" to "🌐 Webseite")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(6), dp(2), dp(6), dp(6))
        }
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bar) })
        area = LinearLayout(this)
        root.addView(area, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(4) })
        setContentView(withTopBar(root))
        build()
    }

    private fun vertical() = prefs.getBoolean("vertical", false)
    private fun ratio() = prefs.getFloat("ratio", 0.5f)
    private fun typeA() = prefs.getString("typeA", "chart") ?: "chart"
    private fun typeB() = prefs.getString("typeB", "web") ?: "web"

    private fun build() {
        val v = vertical()
        val (n1, n2) = if (v) "Oben" to "Unten" else "Links" to "Rechts"

        bar.removeAllViews()
        bar.addView(TextView(this).apply {
            text = "⌂"; textSize = 20f; setTextColor(Ui.MUT); setPadding(dp(4), 0, dp(12), 0)
            setOnClickListener { finish() }
        })
        bar.addView(chipView("⇆ Nebeneinander", !v) { prefs.edit().putBoolean("vertical", false).apply(); build() }, chipLp(this))
        bar.addView(chipView("⇅ Übereinander", v) { prefs.edit().putBoolean("vertical", true).apply(); build() }, chipLp(this))
        bar.addView(chipView("⇄ Tauschen") {
            val a = typeA(); val bb = typeB()
            prefs.edit().putString("typeA", bb).putString("typeB", a).apply(); build()
        }, chipLp(this))
        bar.addView(chipView("$n1: ${types[typeA()]} ▾") { pick("typeA") }, chipLp(this))
        bar.addView(chipView("$n2: ${types[typeB()]} ▾") { pick("typeB") }, chipLp(this))
        bar.addView(chipView("½") { prefs.edit().putFloat("ratio", 0.5f).apply(); applyRatio() }, chipLp(this))

        area.removeAllViews()
        area.orientation = if (v) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        paneA = FrameLayout(this); paneB = FrameLayout(this)
        paneA.addView(panel(typeA(), "A"))
        paneB.addView(panel(typeB(), "B"))

        // Trennlinie: ziehen = Größe ändern
        val divider = View(this).apply {
            background = Ui.bg(Ui.LINE, dpf(3f))
            setOnTouchListener { _, e -> drag(e); true }
        }
        val dw = dp(14)
        area.addView(paneA, weightLp(v, ratio()))
        area.addView(divider, if (v) LinearLayout.LayoutParams(MATCH_PARENT, dw).apply { setMargins(dp(60), dp(2), dp(60), dp(2)) }
        else LinearLayout.LayoutParams(dw, MATCH_PARENT).apply { setMargins(dp(2), dp(60), dp(2), dp(60)) })
        area.addView(paneB, weightLp(v, 1f - ratio()))
    }

    private fun weightLp(v: Boolean, w: Float) =
        if (v) LinearLayout.LayoutParams(MATCH_PARENT, 0, w) else LinearLayout.LayoutParams(0, MATCH_PARENT, w)

    private fun applyRatio() {
        val v = vertical()
        paneA.layoutParams = weightLp(v, ratio())
        paneB.layoutParams = weightLp(v, 1f - ratio())
        area.requestLayout()
    }

    private fun drag(e: MotionEvent) {
        if (e.actionMasked != MotionEvent.ACTION_MOVE && e.actionMasked != MotionEvent.ACTION_UP) return
        val loc = IntArray(2); area.getLocationOnScreen(loc)
        val v = vertical()
        val pos = if (v) e.rawY - loc[1] else e.rawX - loc[0]
        val size = if (v) area.height else area.width
        if (size <= 0) return
        val r = (pos / size).coerceIn(0.2f, 0.8f)
        prefs.edit().putFloat("ratio", r).apply()
        applyRatio()
    }

    private fun panel(type: String, key: String): View = when (type) {
        "web" -> WebPanel(this, "web$key")
        else -> ChartPanel(this, "split$key")
    }.also { it.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT) }

    private fun pick(which: String) {
        val keys = types.keys.toList()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Inhalt wählen")
            .setItems(keys.map { types[it]!! }.toTypedArray()) { _, i ->
                prefs.edit().putString(which, keys[i]).apply(); build()
            }.show()
    }

    override fun onResume() { super.onResume(); Ui.immersive(this) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this)
    }
}
