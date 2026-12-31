package com.dayplayer.dayos

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

/**
 * Halbdurchsichtige Menüs (ca. 70 %), damit der Chart dahinter sichtbar bleibt.
 * side = true: Leiste am rechten Rand über die volle Höhe, sonst mittig.
 */
object Sheet {
    const val GLASS = 0xB3121922.toInt()     // 70 % deckend

    fun open(a: Activity, title: String, side: Boolean = true, widthDp: Int = 380, solid: Boolean = false, build: (LinearLayout, Dialog) -> Unit): Dialog {
        val d = Dialog(a, R.style.DaySheet)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(14))
        }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, a.dp(6)) }
        head.addView(TextView(a).apply { text = title; textSize = 19f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(a).apply {
            text = "✕"; textSize = 18f; setTextColor(Ui.MUT); gravity = Gravity.CENTER
            background = Ui.bg(0x33000000, a.dpf(16f))
            setOnClickListener { d.dismiss() }
        }, LinearLayout.LayoutParams(a.dp(34), a.dp(34)))
        val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val sc = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(content) }
        box.addView(head)
        box.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (side) 0 else ViewGroup.LayoutParams.WRAP_CONTENT, if (side) 1f else 0f))
        box.background = Ui.bg(if (solid) 0xF5121922.toInt() else GLASS, a.dpf(18f), 0x33FFFFFF, a.dp(1))
        // Griff unten rechts: ziehen = Größe ändern
        val grip = TextView(a).apply { text = "◢"; textSize = 16f; setTextColor(Ui.MUT); gravity = Gravity.END or Gravity.BOTTOM; setPadding(a.dp(14), a.dp(2), 0, 0) }
        val foot = LinearLayout(a).apply { gravity = Gravity.END }
        foot.addView(grip, LinearLayout.LayoutParams(a.dp(44), a.dp(22)))
        box.addView(foot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = -a.dp(10) })
        d.setContentView(box)
        build(content, d)
        val key = "sheetG:" + title.take(40)
        val prefs = a.getSharedPreferences("sheets", 0)
        // Handy hochkant: Fenster unten über 62 % der Höhe, damit der Chart darüber sichtbar und zum Schließen antippbar bleibt
        val cf = a.resources.configuration; val low = side && cf.screenWidthDp < 600 && cf.screenHeightDp > cf.screenWidthDp
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(0))
            w.setLayout(a.dp(minOf(widthDp, a.resources.configuration.screenWidthDp - 12)), if (low) a.dp(cf.screenHeightDp * 62 / 100) else if (side) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(if (low) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else if (side) Gravity.END else Gravity.CENTER)
            w.setDimAmount(0.08f)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.attributes = w.attributes.apply { if (low) { x = 0; y = a.dp(6) } else if (side) { x = a.dp(6); y = 0 } }
            if (side) w.setWindowAnimations(android.R.style.Animation_InputMethod)
            // gemerkte Lage/Größe (je Fenster-Titel) wiederherstellen
            prefs.getString(key, null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }?.let { g -> float(a, w, sc, g[0], g[1], g[2], g[3]) }
        }
        movable(a, d, head, grip, sc) { g -> prefs.edit().putString(key, g.joinToString(",")).apply() }
        head.setOnClickListener { }      // macht den Kopf zum Touch-Ziel, damit Ziehen ankommt
        d.show()
        return d
    }

    /** Fenster frei platzieren (oben links = x/y in px) mit fester Größe; Inhalt füllt die Höhe. */
    private fun float(a: Activity, w: android.view.Window, sc: View, x: Int, y: Int, wd: Int, ht: Int) {
        val dm = a.resources.displayMetrics
        val W = wd.coerceIn(minOf(a.dp(220), dm.widthPixels), dm.widthPixels); val H = ht.coerceIn(minOf(a.dp(140), dm.heightPixels), dm.heightPixels)
        w.setGravity(Gravity.TOP or Gravity.START)
        w.attributes = w.attributes.apply { this.x = x.coerceIn(0, maxOf(0, dm.widthPixels - a.dp(80))); this.y = y.coerceIn(0, maxOf(0, dm.heightPixels - a.dp(60))) }
        w.setLayout(W, H)
        (sc.layoutParams as? LinearLayout.LayoutParams)?.let { if (it.weight != 1f) { it.height = 0; it.weight = 1f; sc.layoutParams = it } }
    }

    /** Kopf ziehen = verschieben, Griff ◢ ziehen = Größe; Ende → save(x, y, Breite, Höhe).  */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun movable(a: Activity, d: Dialog, head: View, grip: View, sc: View, save: (List<Int>) -> Unit) {
        var rx = 0f; var ry = 0f; var gx = 0; var gy = 0; var gw = 0; var gh = 0; var moved = false
        fun start(e: android.view.MotionEvent) {
            val w = d.window ?: return; val dv = w.decorView; val loc = IntArray(2); dv.getLocationOnScreen(loc)
            rx = e.rawX; ry = e.rawY; gx = loc[0]; gy = loc[1]; gw = dv.width; gh = dv.height; moved = false
        }
        fun cur(): List<Int> { val w = d.window!!; val at = w.attributes; return listOf(at.x, at.y, w.decorView.width, w.decorView.height) }
        head.setOnTouchListener { _, e ->
            val w = d.window ?: return@setOnTouchListener false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { start(e); false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!moved && kotlin.math.hypot(e.rawX - rx, e.rawY - ry) < a.dp(8)) return@setOnTouchListener false
                    moved = true
                    // Statusleiste: Fenster-y bezieht sich auf den Bereich darunter
                    val top = a.window.decorView.let { v -> val r = android.graphics.Rect(); v.getWindowVisibleDisplayFrame(r); r.top }
                    float(a, w, sc, (gx + e.rawX - rx).toInt(), (gy - top + e.rawY - ry).toInt(), gw, gh); true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { if (moved) { save(cur()); moved = false; true } else false }
                else -> false
            }
        }
        grip.setOnTouchListener { _, e ->
            val w = d.window ?: return@setOnTouchListener false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { start(e); true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val top = a.window.decorView.let { v -> val r = android.graphics.Rect(); v.getWindowVisibleDisplayFrame(r); r.top }
                    moved = true; float(a, w, sc, gx, gy - top, (gw + e.rawX - rx).toInt(), (gh + e.rawY - ry).toInt()); true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { if (moved) save(cur()); moved = false; true }
                else -> false
            }
        }
    }

    fun section(p: LinearLayout, t: String) {
        p.addView(TextView(p.context).apply {
            text = t.uppercase(Locale.GERMANY); textSize = 12f; setTextColor(Ui.ACC)
            typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.08f
            setPadding(0, p.context.dp(14), 0, p.context.dp(4))
        })
    }

    fun note(p: LinearLayout, t: String) {
        p.addView(TextView(p.context).apply { text = t; textSize = 13f; setTextColor(Ui.MUT); setPadding(0, p.context.dp(2), 0, p.context.dp(6)) })
    }

    /** Zeile mit Schalter; Tippen auf die ganze Zeile schaltet sofort um. */
    fun toggle(p: LinearLayout, t: String, sub: String?, on: Boolean, change: (Boolean) -> Unit): Toggle {
        val c = p.context
        val sw = Toggle(c, on)
        val r = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(10), c.dp(9), c.dp(10), c.dp(9))
            background = Ui.bg(0x22000000, c.dpf(12f))
        }
        val txt = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(TextView(c).apply { text = t; textSize = 15f; setTextColor(Ui.INK) })
        if (sub != null) txt.addView(TextView(c).apply { text = sub; textSize = 12f; setTextColor(Ui.MUT) })
        r.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(sw)
        val act = { sw.on = !sw.on; change(sw.on) }
        r.setOnClickListener { act() }; sw.setOnClickListener { act() }
        p.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(5) })
        return sw
    }

    /** Auswahl-Chips in einer Reihe. */
    fun chips(p: LinearLayout, opts: List<String>, sel: Int, pick: (Int) -> Unit) {
        val c = p.context
        val row = LinearLayout(c).apply { setPadding(0, c.dp(4), 0, c.dp(6)) }
        val views = ArrayList<TextView>()
        fun style(i: Int, s: Int) {
            val v = views[i]; val on = i == s
            v.setTextColor(if (on) Ui.BG else Ui.INK)
            v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            v.background = Ui.bg(if (on) Ui.ACC else 0x33000000, c.dpf(10f), if (on) Ui.ACC else Ui.LINE, 2)
        }
        opts.forEachIndexed { i, o ->
            val v = TextView(c).apply {
                text = o; textSize = 13f; gravity = Gravity.CENTER
                setPadding(c.dp(6), c.dp(8), c.dp(6), c.dp(8))
                setOnClickListener { for (j in views.indices) style(j, i); pick(i) }
            }
            views.add(v)
            row.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = c.dp(5) })
        }
        for (j in views.indices) style(j, sel)
        p.addView(row)
    }

    /** Regler mit Wertanzeige; onChange kommt während des Ziehens (gedrosselt vom Aufrufer). */
    fun slider(p: LinearLayout, t: String, value: Int, max: Int, fmt: (Int) -> String, onChange: (Int) -> Unit) {
        val c = p.context
        val head = LinearLayout(c).apply { setPadding(c.dp(2), c.dp(6), c.dp(2), 0) }
        head.addView(TextView(c).apply { text = t; textSize = 14f; setTextColor(Ui.INK) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(c).apply { textSize = 14f; setTextColor(Ui.ACC); typeface = Typeface.DEFAULT_BOLD; text = fmt(value) }
        head.addView(v)
        p.addView(head)
        p.addView(SeekBar(c).apply {
            this.max = max; progress = value
            progressTintList = ColorStateList.valueOf(Ui.ACC); thumbTintList = ColorStateList.valueOf(Ui.ACC)
            progressBackgroundTintList = ColorStateList.valueOf(Ui.LINE)
            setPadding(c.dp(8), c.dp(10), c.dp(8), c.dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, pr: Int, fromUser: Boolean) { if (fromUser) { v.text = fmt(pr); onChange(pr) } }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })
    }

    /** Farbverlauf als kleine Vorschau (für Heatmap-Farbschemen). */
    fun gradient(c: android.content.Context, colors: IntArray): View = object : View(c) {
        val pt = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: android.graphics.Canvas) {
            pt.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
            cv.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, pt)
        }
    }

    fun button(p: LinearLayout, t: String, primary: Boolean = false, click: () -> Unit): TextView {
        val c = p.context
        val b = TextView(c).apply {
            text = t; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(if (primary) Ui.BG else Ui.INK)
            typeface = if (primary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = Ui.bg(if (primary) Ui.ACC else 0x33000000, c.dpf(12f), if (primary) Ui.ACC else Ui.LINE, 2)
            setPadding(c.dp(14), c.dp(11), c.dp(14), c.dp(11))
            setOnClickListener { click() }
        }
        p.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6) })
        return b
    }
}
