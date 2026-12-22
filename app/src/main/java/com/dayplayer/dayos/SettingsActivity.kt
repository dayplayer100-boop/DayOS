package com.dayplayer.dayos

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors

/** DayOS-Einstellungen: links Bereiche, rechts Karten mit Schaltern, Reglern und Anzeigen. */
class SettingsActivity : Activity() {
    companion object {
        const val RES_NIGHT_TEST = 101
        const val RES_RECREATE = 102
        val ACCENTS = intArrayOf(
            0xFFF7931A.toInt(), 0xFF16C784.toInt(), 0xFF3B82F6.toInt(),
            0xFFA855F7.toInt(), 0xFFEC4899.toInt(), 0xFF06B6D4.toInt(), 0xFFEAB308.toInt()
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SharedPreferences
    private lateinit var page: LinearLayout
    private lateinit var nav: LinearLayout
    private var current = "overview"
    private var narrow = false
    private val ticker = ArrayList<() -> Unit>()
    private var result = RESULT_OK

    private val sections = listOf(
        "overview" to "📊  Übersicht",
        "display" to "☀  Anzeige",
        "evening" to "🌆  Abendmodus",
        "night" to "🌙  Nachtmodus",
        "home" to "🏠  Startbildschirm",
        "saver" to "🖼  Bildschirmschoner",
        "daily" to "☕  Morgen & Wetter",
        "trading" to "📈  Trading",
        "alarms" to "⏰  Alarme",
        "guard" to "🔋  Akku-Schutz",
        "voice" to "🎙  Trades per Sprache",
        "backup" to "💾  Sicherung & Sync",
        "system" to "⚙  System & Updates",
        "about" to "ℹ  Über DayOS"
    )

    private val tick = object : Runnable {
        override fun run() { runTicker(); main.postDelayed(this, 3000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Sys.prefs(this)
        current = b?.getString("sec") ?: "overview"
        narrow = resources.configuration.smallestScreenWidthDp < 600
        val body = LinearLayout(this).apply { orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        nav = LinearLayout(this).apply {
            orientation = if (narrow) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(10), dp(if (narrow) 6 else 10), dp(6), dp(if (narrow) 6 else 10))
        }
        if (narrow) body.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        else {
            body.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(nav) },
                LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.MATCH_PARENT))
            body.addView(View(this).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(24))
        }
        body.addView(ScrollView(this).apply { addView(page) },
            if (narrow) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        if (narrow) page.setPadding(dp(12), dp(8), dp(12), dp(24))
        setContentView(withTopBar(body))
        show(current)
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("sec", current) }

    override fun onResume() {
        super.onResume()
        Ui.immersive(this)
        main.post(tick)
        preview?.start()
    }

    override fun onPause() { super.onPause(); main.removeCallbacks(tick); preview?.stop() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }

    // ---------- Navigation ----------

    /** Handy: alle Bereiche auf einen Blick, zwei Spalten. */
    private fun menu() {
        Sheet.open(this, "Einstellungen", side = false, widthDp = 440, solid = true) { p, d ->
            for (pair in sections.chunked(2)) {
                val l = LinearLayout(this)
                for (i in 0..1) {
                    val s = pair.getOrNull(i)
                    val sel = s?.first == current
                    val v: View = if (s == null) View(this) else TextView(this).apply {
                        text = s.second; textSize = 14.5f; maxLines = 2; gravity = Gravity.CENTER_VERTICAL; minHeight = dp(50)
                        setTextColor(if (sel) Ui.BG else Ui.INK); typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        background = Ui.bg(if (sel) Ui.ACC else 0x33000000, dpf(12f), if (sel) Ui.ACC else Ui.LINE)
                        setPadding(dp(12), dp(6), dp(8), dp(6))
                        setOnClickListener { d.dismiss(); show(s.first) }
                    }
                    l.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = dp(6) })
                }
                p.addView(l, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            }
        }
    }

    private fun buildNav() {
        nav.removeAllViews()
        if (narrow) {
            nav.gravity = Gravity.CENTER_VERTICAL
            nav.addView(TextView(this).apply {
                text = "⌂  Zurück"; textSize = 15f; setTextColor(Ui.MUT)
                setPadding(dp(8), dp(12), dp(14), dp(12)); setOnClickListener { finish() }
            })
            nav.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = Ui.bg(Ui.CARD, dpf(12f), Ui.ACC, 2); setPadding(dp(14), dp(12), dp(14), dp(12))
                addView(TextView(context).apply { text = sections.first { it.first == current }.second; textSize = 16f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD; maxLines = 1 },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(context).apply { text = "☰ Alle ▾"; textSize = 14f; setTextColor(Ui.ACC); typeface = Typeface.DEFAULT_BOLD })
                setOnClickListener { menu() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return
        }
        nav.addView(TextView(this).apply {
            text = "⌂  Zurück"; textSize = 15f; setTextColor(Ui.MUT)
            setPadding(dp(12), dp(10), dp(12), dp(14))
            setOnClickListener { finish() }
        })
        for ((id, label) in sections) {
            val sel = id == current
            nav.addView(TextView(this).apply {
                text = label; textSize = 16f
                setTextColor(if (sel) Ui.BG else Ui.INK)
                typeface = if (sel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                background = Ui.bg(if (sel) Ui.ACC else 0, dpf(10f))
                setPadding(dp(14), dp(12), dp(10), dp(12))
                setOnClickListener { show(id) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        }
    }

    private fun show(id: String) {
        if (id != current) (page.parent as? ScrollView)?.scrollTo(0, 0)
        current = id
        buildNav()
        ticker.clear()
        preview?.stop(); preview = null
        page.removeAllViews()
        when (id) {
            "overview" -> overview()
            "display" -> display()
            "evening" -> evening()
            "night" -> night()
            "home" -> home()
            "saver" -> saver()
            "daily" -> daily()
            "trading" -> trading()
            "alarms" -> alarms()
            "guard" -> guard()
            "voice" -> voice()
            "backup" -> backup()
            "system" -> system()
            "about" -> about()
        }
        runTicker()
    }

    /** Anzeigen auffrischen; ein Fehler darf die Einstellungen nie abstürzen lassen. */
    private fun runTicker() { for (t in ticker) try { t() } catch (e: Exception) { } }

    // ---------- Bausteine ----------

    private fun title(t: String, sub: String? = null) {
        page.addView(TextView(this).apply { text = t; textSize = 24f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD })
        if (sub != null) page.addView(TextView(this).apply { text = sub; textSize = 14f; setTextColor(Ui.MUT); setPadding(0, dp(2), 0, 0) })
        page.addView(View(this), LinearLayout.LayoutParams(1, dp(12)))
    }

    private fun card(head: String? = null): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(Ui.CARD, dpf(14f), Ui.LINE, 2)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        if (head != null) c.addView(TextView(this).apply {
            text = head.uppercase(Locale.GERMANY); textSize = 12f; setTextColor(Ui.ACC)
            typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.08f
            setPadding(0, dp(6), 0, dp(4))
        })
        page.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        return c
    }

    /** Zeile: Titel + Untertitel links, Bedienelement rechts. */
    private fun row(parent: LinearLayout, t: String, sub: String?, right: View?, onClick: (() -> Unit)? = null): TextView {
        if (parent.childCount > 1 || (parent.childCount == 1 && parent.getChildAt(0) !is TextView)) {
            parent.addView(View(this).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            if (onClick != null) setOnClickListener { onClick() }
        }
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(TextView(this).apply { text = t; textSize = 16f; setTextColor(Ui.INK) })
        val s = TextView(this).apply { textSize = 13f; setTextColor(Ui.MUT); text = sub ?: ""; visibility = if (sub == null) View.GONE else View.VISIBLE }
        txt.addView(s)
        r.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right != null) r.addView(right)
        parent.addView(r)
        return s
    }

    private fun toggle(parent: LinearLayout, t: String, sub: String?, key: String, def: Boolean, after: ((Boolean) -> Unit)? = null) {
        val sw = Toggle(this, prefs.getBoolean(key, def))
        val change = {
            sw.on = !sw.on
            prefs.edit().putBoolean(key, sw.on).apply()
            after?.invoke(sw.on)
        }
        sw.setOnClickListener { change() }
        row(parent, t, sub, sw) { change() }
    }

    /** −  Wert  + mit Umlauf (z. B. Stunden 0–23). */
    private fun stepper(parent: LinearLayout, t: String, sub: String?, key: String, def: Int, min: Int, max: Int, fmt: (Int) -> String, after: (() -> Unit)? = null) {
        val box = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val v = TextView(this).apply { textSize = 17f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; minWidth = dp(84) }
        fun upd() { v.text = fmt(prefs.getInt(key, def)) }
        fun btn(s: String, d: Int) = TextView(this).apply {
            text = s; textSize = 20f; setTextColor(Ui.INK); gravity = Gravity.CENTER
            background = Ui.bg(Ui.BG, dpf(10f), Ui.LINE, 2)
            setOnClickListener {
                var n = prefs.getInt(key, def) + d
                if (n > max) n = min; if (n < min) n = max
                prefs.edit().putInt(key, n).apply(); upd(); after?.invoke()
            }
        }
        box.addView(btn("−", -1), LinearLayout.LayoutParams(dp(44), dp(40)))
        box.addView(v)
        box.addView(btn("+", 1), LinearLayout.LayoutParams(dp(44), dp(40)))
        upd()
        row(parent, t, sub, box)
    }

    private fun slider(parent: LinearLayout, t: String, value: Int, max: Int, fmt: (Int) -> String, onChange: (Int) -> Unit) {
        if (parent.childCount > 1) parent.addView(View(this).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        val head = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        head.addView(TextView(this).apply { text = t; textSize = 16f; setTextColor(Ui.INK) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(this).apply { textSize = 15f; setTextColor(Ui.ACC); typeface = Typeface.DEFAULT_BOLD; text = fmt(value) }
        head.addView(v)
        parent.addView(head)
        parent.addView(SeekBar(this).apply {
            this.max = max; progress = value
            progressTintList = ColorStateList.valueOf(Ui.ACC)
            thumbTintList = ColorStateList.valueOf(Ui.ACC)
            progressBackgroundTintList = ColorStateList.valueOf(Ui.LINE)
            setPadding(dp(4), dp(12), dp(4), dp(12))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { v.text = fmt(p); onChange(p) } }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })
    }

    private fun button(parent: LinearLayout, t: String, primary: Boolean = false, onClick: () -> Unit): TextView {
        val b = TextView(this).apply {
            text = t; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(if (primary) Ui.BG else Ui.INK)
            typeface = if (primary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = Ui.bg(if (primary) Ui.ACC else Ui.BG, dpf(10f), if (primary) Ui.ACC else Ui.LINE, 2)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            setOnClickListener { onClick() }
        }
        parent.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6); bottomMargin = dp(6) })
        return b
    }

    private fun hour(h: Int) = String.format(Locale.GERMANY, "%02d:00", h)

    private fun confirm(t: String, msg: String, ok: String, action: () -> Unit) {
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle(t).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> action() }
            .setNegativeButton("Abbrechen", null).show()
    }

    // ---------- Übersicht ----------

    private fun overview() {
        title("Übersicht", "Live-Zustand des Tablets – aktualisiert alle 3 Sekunden")
        val gauges = LinearLayout(this)
        page.addView(gauges, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)).apply { bottomMargin = dp(12) })
        fun gauge(): Gauge {
            val g = Gauge(this)
            gauges.addView(g, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(8) })
            return g
        }
        val gBat = gauge(); val gCpu = gauge(); val gBt = gauge(); val gRam = gauge(); val gDisk = gauge()

        val info = card("Status")
        val sUp = row(info, "Laufzeit seit Neustart", "", null)
        val sNet = row(info, "Internet", "", null)
        val sMode = row(info, "Modus jetzt", "", null)
        val sOwner = row(info, "Systemmodus (Geräte-Besitzer)", "", null)

        ticker.add {
            val p = Sys.power(this)
            if (p != null) gBat.set("Akku", "${p.level} %", p.level / 100f,
                if (p.level < 20) Ui.DN else if (p.level < 40) Ui.ACC else Ui.UP,
                if (p.plugged) "⚡ lädt" else "Akku")
            val c = Sys.cpuTemp()
            gCpu.set("CPU", if (c == null) "–" else String.format(Locale.GERMANY, "%.0f °C", c), ((c ?: 0.0) / 80.0).toFloat(), tempColor(c), "Prozessor")
            val bt = p?.temp
            gBt.set("Akku-Temp", if (bt == null) "–" else String.format(Locale.GERMANY, "%.0f °C", bt), ((bt ?: 0.0) / 60.0).toFloat(), tempColor(bt), "Akku")
            val am = getSystemService(ActivityManager::class.java)
            val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
            val used = 1f - mi.availMem.toFloat() / mi.totalMem
            gRam.set("RAM", "${(used * 100).toInt()} %", used, if (used > 0.85f) Ui.DN else Ui.ACC,
                String.format(Locale.GERMANY, "%.1f / %.1f GB", (mi.totalMem - mi.availMem) / 1e9, mi.totalMem / 1e9))
            val st = StatFs(filesDir.absolutePath)
            val du = 1f - st.availableBytes.toFloat() / st.totalBytes
            gDisk.set("Speicher", "${(du * 100).toInt()} %", du, if (du > 0.9f) Ui.DN else Ui.ACC,
                String.format(Locale.GERMANY, "%.1f GB frei", st.availableBytes / 1e9))

            val up = SystemClock.elapsedRealtime() / 60000
            sUp.text = if (up >= 1440) "${up / 1440} Tage ${up % 1440 / 60} Std" else "${up / 60} Std ${up % 60} Min"
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val caps = try { cm?.getNetworkCapabilities(cm.activeNetwork) } catch (e: Exception) { null }
            sNet.text = when {
                caps == null -> "✗ offline"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "✓ WLAN verbunden"
                else -> "✓ verbunden"
            }
            sNet.setTextColor(if (caps == null) Ui.DN else Ui.UP)
            sMode.text = when {
                Sys.eveningActive(this) -> "🌆 Abendmodus aktiv"
                else -> "☀ Tag"
            }
            val owner = getSystemService(DevicePolicyManager::class.java)?.isDeviceOwnerApp(packageName) == true
            sOwner.text = if (owner) "✓ aktiv – DayOS ist fest als System eingerichtet" else "aus – Google-Konto entfernen und Bat erneut starten"
            sOwner.setTextColor(if (owner) Ui.UP else Ui.MUT)
        }
    }

    private fun tempColor(t: Double?) = when {
        t == null -> Ui.MUT
        t >= 50 -> Ui.DN
        t >= 42 -> Ui.ACC
        else -> Ui.UP
    }

    // ---------- Anzeige ----------

    private fun display() {
        title("Anzeige", "Helligkeit, Bildschirmzeit und Farben")
        val c = card("Bildschirm")
        slider(c, "Helligkeit", Sys.brightness(this), 255, { "${it * 100 / 255} %" }) {
            Sys.setBrightness(this, it)
            if (Sys.eveningActive(this)) prefs.edit().putInt("eveBright", it).apply()
            else prefs.edit().putInt("dayBright", it).apply()
        }
        toggle(c, "Bildschirm an beim Laden", "Dauer-Monitor: geht nicht aus, solange das Kabel steckt", "stayOn", resources.getBoolean(R.bool.is_tablet))
        toggle(c, "Sperrbildschirm-Ansicht", "Große Uhr, BTC-Preis und Mini-Chart beim Ausschalten", "lockView", resources.getBoolean(R.bool.is_tablet))
        if (!Sys.canWrite(this)) row(c, "⚠ Helligkeit nur für DayOS", "System-Helligkeit erlauben (einmalig)", null) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:$packageName")))
        }

        val a = card("Akzentfarbe")
        val sw = LinearLayout(this).apply { setPadding(0, dp(8), 0, dp(10)) }
        val curAcc = prefs.getInt("accent", ACCENTS[0])
        for (col in ACCENTS) {
            sw.addView(View(this).apply {
                background = Ui.bg(col, dpf(22f), if (col == curAcc) Ui.INK else 0, dp(3))
                setOnClickListener {
                    prefs.edit().putInt("accent", col).apply()
                    Ui.ACC = col
                    result = RES_RECREATE; setResult(result)
                    recreate()
                }
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
        }
        a.addView(sw)
        a.addView(TextView(this).apply { text = "Gilt für Knöpfe, Uhr-Akzente und Markierungen in ganz DayOS."; textSize = 13f; setTextColor(Ui.MUT); setPadding(0, 0, 0, dp(8)) })
    }

    // ---------- Abendmodus ----------

    private fun evening() {
        title("Abendmodus", "Wärmeres, etwas dunkleres Bild am Abend – von Hand oder nach Uhrzeit")
        val c = card("Schalten")
        toggle(c, "Abendmodus jetzt an", "Gleich wie der 🌆-Knopf auf dem Startbildschirm", "eveOn", false) { Sys.applyEvening(this) }
        toggle(c, "Automatisch nach Uhrzeit", null, "eveAuto", false) { Sys.applyEvening(this) }
        stepper(c, "Beginnt um", null, "eveFrom", 19, 0, 23, ::hour) { Sys.applyEvening(this) }
        stepper(c, "Endet um", null, "eveTo", 22, 0, 23, ::hour) { Sys.applyEvening(this) }

        val l = card("Aussehen")
        slider(l, "Helligkeit am Abend", prefs.getInt("eveBright", 110), 255, { "${it * 100 / 255} %" }) {
            prefs.edit().putInt("eveBright", it).apply()
            if (Sys.eveningActive(this)) Sys.setBrightness(this, it)
        }
        slider(l, "Warmfilter-Stärke", prefs.getInt("eveTint", 20), 60, { "$it %" }) {
            prefs.edit().putInt("eveTint", it).apply()
            Sys.applyEvening(this, true)
        }
    }

    // ---------- Nachtmodus ----------

    private fun night() {
        title("Nachtmodus", "Nachts dunkler – du entscheidest, wie stark")
        val c = card("Zeitplan")
        toggle(c, "Nachtmodus", null, "night", resources.getBoolean(R.bool.is_tablet))
        stepper(c, "Beginnt um", null, "nightFrom", 22, 0, 23, ::hour)
        stepper(c, "Endet um", null, "nightTo", 6, 0, 23, ::hour)
        val m = card("Art")
        val modeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val clockBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun vis() { val dim = prefs.getInt("nightMode", 0) == 0; modeBox.visibility = if (dim) View.VISIBLE else View.GONE; clockBox.visibility = if (dim) View.GONE else View.VISIBLE }
        Sheet.chips(m, listOf("Gedimmt – alles sichtbar", "Schwarz mit Uhr"), prefs.getInt("nightMode", 0)) { i -> prefs.edit().putInt("nightMode", i).apply(); vis() }
        m.addView(modeBox); m.addView(clockBox)
        slider(modeBox, "Helligkeit nachts", prefs.getInt("nightBright", 20), 100, { "$it %" }) { prefs.edit().putInt("nightBright", it.coerceAtLeast(3)).apply(); Sys.applyNightDim(this) }
        slider(modeBox, "Zusätzlich abdunkeln", prefs.getInt("nightShade", 25), 70, { if (it == 0) "aus" else "$it %" }) { prefs.edit().putInt("nightShade", it).apply(); Sys.applyNightDim(this) }
        Sheet.note(modeBox, "Gilt in ganz DayOS (Startbildschirm, Chart, Einstellungen). Alles bleibt bedienbar.")
        toggle(clockBox, "BTC-Preis nachts zeigen", null, "nightPrice", true)
        slider(clockBox, "Helligkeit der Uhr", prefs.getInt("nightDim", 5), 30, { "$it %" }) { prefs.edit().putInt("nightDim", it.coerceAtLeast(1)).apply() }
        Sheet.note(clockBox, "Antippen weckt den Bildschirm für 60 Sekunden.")
        vis()
        button(m, "Nachtmodus 10 Sekunden testen", true) { setResult(RES_NIGHT_TEST); finish() }
    }

    // ---------- Startbildschirm ----------

    private fun home() {
        title("Startbildschirm", "Uhr, Kacheln und Anordnung")
        val c = card("Uhr")
        slider(c, "Uhrgröße", prefs.getInt("clockSize", 60) - 30, 70, { "${it + 30}" }) {
            prefs.edit().putInt("clockSize", it + 30).apply()
        }
        toggle(c, "BTC-Preis unter der Uhr", null, "homeBtc", true)
        toggle(c, "Dashboard-Leiste", "BTC 24 h, Trend, nächster Termin, Journal, Sitzung", "dash", true)
        toggle(c, "Sekunden anzeigen", null, "clockSec", false)

        val k = card("Kacheln")
        stepper(k, "Spalten", "0 = automatisch", "cols", 0, 0, 6, { if (it == 0) "auto" else "$it" })
        stepper(k, "Kachelhöhe", null, "tileH2", 62, 44, 140, { "$it" })
        row(k, "Apps hinzufügen / entfernen", "Startbildschirm: Kachel ＋ Apps · lange tippen = verschieben, entfernen", null)
        button(k, "Kacheln auf Standard zurücksetzen") {
            confirm("Kacheln zurücksetzen?", "Alle hinzugefügten Apps verschwinden vom Startbildschirm (sie bleiben installiert).", "Zurücksetzen") {
                prefs.edit().remove("tiles").apply()
                Toast.makeText(this, "Kacheln zurückgesetzt", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------- System & Updates ----------

    private fun system() {
        title("System & Updates", "Updates kommen direkt von GitHub – kein PC nötig")
        val u = card("Update")
        row(u, "Installiert: " + Updater.currentName(this), "Neue Version suchen, installieren und nachlesen, was neu ist", null)
        button(u, "⬆ Updates öffnen", true) { Updates.open(this) }
        toggle(u, "Automatisch suchen", "Beim Öffnen und stündlich – neue Version wird direkt angeboten", "autoUpd", true)
        toggle(u, "Im Hintergrund offen halten", "Dezente Benachrichtigung „DayOS läuft“ – Android beendet die App beim Verlassen nicht", "keepAlive", true) { on ->
            if (on) KeepAlive.start(this) else stopService(android.content.Intent(this, KeepAlive::class.java))
        }

        val s = card("Systemmodus")
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val owner = dpm?.isDeviceOwnerApp(packageName) == true
        row(s, if (owner) "✓ Aktiv" else "Aus", if (owner) "DayOS ist fest als Startbildschirm eingerichtet und nicht deinstallierbar."
            else "Zum Aktivieren: Google-Konto am Tablet entfernen, dann DayOS-installieren.bat erneut starten.", null)
        if (owner) button(s, "Systemmodus beenden") {
            confirm("Systemmodus beenden?", "DayOS bleibt installiert, ist danach aber wieder eine normale App.", "Beenden") {
                try {
                    val adm = ComponentName(this, AdminReceiver::class.java)
                    dpm!!.setUninstallBlocked(adm, packageName, false)
                    dpm.clearPackagePersistentPreferredActivities(adm, packageName)
                    @Suppress("DEPRECATION") dpm.clearDeviceOwnerApp(packageName)
                    show("system")
                } catch (e: Exception) { Toast.makeText(this, "Fehler: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }

        dataCheck(card("Daten-Check"))

        val a = card("Android")
        row(a, "WLAN", "Netzwerk wählen", null) { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        row(a, "Bluetooth", "Geräte koppeln", null) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        row(a, "Apps verwalten", null, null) { startActivity(Intent(Settings.ACTION_APPLICATION_SETTINGS)) }
        row(a, "Alle Android-Einstellungen", null, null) { startActivity(Intent(Settings.ACTION_SETTINGS)) }

        val crash = java.io.File(filesDir, "crash-alt.txt")
        if (crash.exists()) {
            val d = card("Letzter Absturz")
            d.addView(TextView(this).apply {
                text = try { crash.readText().lines().take(10).joinToString("\n") } catch (e: Exception) { "" }
                textSize = 11f; setTextColor(Ui.MUT); typeface = Typeface.MONOSPACE; setPadding(0, dp(4), 0, dp(4))
            })
            button(d, "Bericht löschen") { crash.delete(); show("system") }
        }
    }

    // ---------- Bildschirmschoner ----------

    private var preview: SaverView? = null

    private fun saver() {
        title("Bildschirmschoner", "Startet, wenn eine Weile niemand das Tablet berührt – Antippen beendet ihn")
        val pv = card("Vorschau (live)")
        val frame = android.widget.FrameLayout(this).apply { clipChildren = true; background = Ui.bg(0xFF000000.toInt(), dpf(12f)) }
        val sw = resources.displayMetrics.widthPixels; val sh = resources.displayMetrics.heightPixels
        val big = maxOf(sw, sh); val small = minOf(sw, sh)
        val scale = 0.42f
        val sv = SaverView(this, true)
        frame.addView(sv, android.widget.FrameLayout.LayoutParams(big, small))
        sv.pivotX = 0f; sv.pivotY = 0f; sv.scaleX = scale; sv.scaleY = scale
        pv.addView(frame, LinearLayout.LayoutParams((big * scale).toInt(), (small * scale).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4); bottomMargin = dp(8) })
        preview?.stop(); preview = sv; sv.start()
        val re = { sv.restart() }
        button(pv, "▶ Vollbild-Vorschau (antippen = Ende)", true) { startActivity(Intent(this, ScreensaverActivity::class.java)) }

        val c = card("Wann")
        toggle(c, "Bildschirmschoner", null, "saverOn", resources.getBoolean(R.bool.is_tablet))
        Sheet.note(c, "Startet nach … ohne Berührung")
        val mins = listOf(1, 2, 5, 10, 15, 30, 60)
        Sheet.chips(c, mins.map { "$it Min" }, mins.indexOf(prefs.getInt("saverMin", 5))) { i -> prefs.edit().putInt("saverMin", mins[i]).apply() }
        toggle(c, "Nur beim Laden", "läuft nur, wenn das Ladekabel steckt", "saverCharging", false)
        toggle(c, "Rund um die Uhr", "aus = nur im Zeitfenster unten", "saverAlways", true)
        stepper(c, "Von", null, "saverFrom", 8, 0, 23, ::hour)
        stepper(c, "Bis", null, "saverTo", 22, 0, 23, ::hour)
        Sheet.note(c, "An diesen Tagen")
        val dayRow = LinearLayout(this).apply { setPadding(0, dp(2), 0, dp(8)) }
        val names = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
        for (i in 0 until 7) {
            val v = TextView(this).apply { text = names[i]; textSize = 14f; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }
            fun st() {
                val on = (prefs.getString("saverDays", "1111111") ?: "1111111").getOrNull(i) != '0'
                v.setTextColor(if (on) Ui.BG else Ui.INK); v.background = Ui.bg(if (on) Ui.ACC else Ui.BG, dpf(10f), if (on) Ui.ACC else Ui.LINE, 2)
            }
            st()
            v.setOnClickListener {
                val d = (prefs.getString("saverDays", "1111111") ?: "1111111").padEnd(7, '1').toCharArray()
                d[i] = if (d[i] == '0') '1' else '0'
                prefs.edit().putString("saverDays", String(d)).apply(); st()
            }
            dayRow.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        }
        c.addView(dayRow)
        Sheet.note(c, "Läuft nicht, solange der Nachtmodus aktiv ist.")

        val s = card("Was zu sehen ist (Reihenfolge mit ▲▼)")
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        s.addView(list)
        fun order(): MutableList<String> {
            val on = (prefs.getString("saverScenes", null)?.split(",")?.filter { Scenes.ALL.containsKey(it) } ?: Scenes.DEFAULT).toMutableList()
            return (on + Scenes.ALL.keys.filter { it !in on }).toMutableList()
        }
        fun enabled() = prefs.getString("saverScenes", null)?.split(",")?.filter { Scenes.ALL.containsKey(it) } ?: Scenes.DEFAULT
        fun save(all: List<String>, on: Set<String>) { prefs.edit().putString("saverScenes", all.filter { it in on }.joinToString(",")).apply(); re() }
        fun fill() {
            list.removeAllViews()
            val all = order(); val on = enabled().toMutableSet()
            for ((i, id) in all.withIndex()) {
                val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
                val tg = Toggle(this, id in on)
                tg.setOnClickListener { tg.on = !tg.on; if (tg.on) on.add(id) else on.remove(id); save(all, on) }
                r.addView(tg)
                r.addView(TextView(this).apply { text = Scenes.ALL[id]; textSize = 16f; setTextColor(Ui.INK); setPadding(dp(12), 0, 0, 0) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                fun mv(t: String, d: Int) = TextView(this).apply {
                    text = t; textSize = 15f; setTextColor(Ui.INK); gravity = Gravity.CENTER
                    background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE, 2)
                    setOnClickListener {
                        val j = i + d
                        if (j in all.indices) { java.util.Collections.swap(all, i, j); save(all, on); fill() }
                    }
                }
                r.addView(mv("▲", -1), LinearLayout.LayoutParams(dp(40), dp(34)).apply { marginEnd = dp(6) })
                r.addView(mv("▼", 1), LinearLayout.LayoutParams(dp(40), dp(34)))
                list.addView(r)
            }
        }
        fill()
        Sheet.note(s, "Wechseln alle …")
        val durs = listOf(10, 30, 60, 120, 300, 900)
        Sheet.chips(s, listOf("10 s", "30 s", "1 Min", "2 Min", "5 Min", "15 Min"), durs.indexOf(prefs.getInt("saverDur", 30))) { i -> prefs.edit().putInt("saverDur", durs[i]).apply(); re() }
        Sheet.note(s, "Kurs-/Chart-Szene zeigt")
        val favs = Feed.favs(this).take(6)
        Sheet.chips(s, favs, favs.indexOf(prefs.getString("saverCoin", "BTC"))) { i -> prefs.edit().putString("saverCoin", favs[i]).apply(); re() }
        val tfs = listOf("15m", "1h", "4h", "1T")
        Sheet.chips(s, tfs, tfs.indexOf(prefs.getString("saverTf", "1h"))) { i -> prefs.edit().putString("saverTf", tfs[i]).apply(); re() }

        val sc = card("Szenen im Detail")
        Sheet.note(sc, "🕐 Uhr")
        Sheet.note(sc, "Schriftart der Uhr")
        Sheet.chips(sc, listOf("Dünn", "Normal", "Fett", "Digital"), prefs.getInt("saverClockStyle", 0)) { i -> prefs.edit().putInt("saverClockStyle", i).apply(); re() }
        toggle(sc, "Datum unter der Uhr", null, "saverClockDate", true) { re() }
        toggle(sc, "Kurs unter der Uhr", null, "saverClockBtc", true) { re() }
        toggle(sc, "Wetter unter der Uhr", null, "saverClockWx", true) { re() }
        Sheet.note(sc, "📋 Favoriten: Anzahl Coins")
        val cn = listOf(4, 6, 8)
        Sheet.chips(sc, cn.map { "$it" }, cn.indexOf(prefs.getInt("saverCoinsN", 8))) { i -> prefs.edit().putInt("saverCoinsN", cn[i]).apply(); re() }
        toggle(sc, "📈 Chart: EMA-Linien", null, "saverChartEma", true) { re() }
        toggle(sc, "₿ Kurs: 24-Stunden-Verlauf", null, "saverSpark", true) { re() }
        toggle(sc, "🌤 Wetter: Stundenverlauf", null, "saverWxHourly", true) { re() }

        val l = card("Aussehen")
        Sheet.note(l, "Schriftgröße")
        val scs = listOf(70, 85, 100, 115, 130)
        Sheet.chips(l, listOf("70 %", "85 %", "100 %", "115 %", "130 %"), scs.indexOf(prefs.getInt("saverScale", 100))) { i -> prefs.edit().putInt("saverScale", scs[i]).apply(); re() }
        Sheet.note(l, "Textfarbe")
        Sheet.chips(l, listOf("Weiß", "Akzent", "Grau", "Warm"), prefs.getInt("saverInk", 0)) { i -> prefs.edit().putInt("saverInk", i).apply(); re() }
        Sheet.note(l, "Übergang")
        Sheet.chips(l, listOf("Überblenden", "Schieben", "Zoomen", "Keiner"), prefs.getInt("saverAnim", 0)) { i -> prefs.edit().putInt("saverAnim", i).apply(); re() }
        Sheet.note(l, "Hintergrund")
        Sheet.chips(l, listOf("Schwarz", "Nachtblau", "Verlauf", "Akzent"), prefs.getInt("saverBg", 0)) { i -> prefs.edit().putInt("saverBg", i).apply(); re() }
        toggle(l, "Kleine Uhr in der Ecke", "bei allen Szenen außer Uhr", "saverCorner", true) { re() }
        toggle(l, "Sekunden bei der großen Uhr", null, "saverSec", false) { re() }
        toggle(l, "Langsam wandern", "Einbrenn-Schutz: Inhalt verschiebt sich jede Minute", "saverMove", true)
        slider(l, "Helligkeit im Schoner", prefs.getInt("saverBright", 0), 100, { if (it == 0) "unverändert" else "$it %" }) { prefs.edit().putInt("saverBright", it).apply() }
    }

    // ---------- Morgen & Wetter ----------

    private fun daily() {
        title("Morgen & Wetter", "Für die Kachel ☕ Morgen und den Bildschirmschoner")
        val c = card("Ort")
        var locTv: TextView? = null
        locTv = row(c, "Ort  ›", Place.name(this) + String.format(Locale.GERMANY, "  (%.3f, %.3f)", Place.lat(this), Place.lon(this)), null) {
            val ed = android.widget.EditText(this).apply { hint = "z. B. Essen oder 45149"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT) }
            AlertDialog.Builder(this, R.style.DayDialog).setTitle("Ort suchen").setView(ed)
                .setPositiveButton("Suchen") { _, _ ->
                    val q = ed.text.toString().trim()
                    if (q.isEmpty()) return@setPositiveButton
                    io.execute {
                        val r = try { Wx.search(q) } catch (e: Exception) { emptyList() }
                        main.post {
                            if (r.isEmpty()) { Toast.makeText(this, "Nichts gefunden", Toast.LENGTH_SHORT).show(); return@post }
                            AlertDialog.Builder(this, R.style.DayDialog).setTitle("Ort wählen")
                                .setItems(r.map { it.first }.toTypedArray()) { _, i ->
                                    prefs.edit().putString("locName", r[i].first.substringBefore(",")).putFloat("lat", r[i].second.toFloat()).putFloat("lon", r[i].third.toFloat()).apply()
                                    Feed.wx = null; Feed.invalidateFuel()
                                    locTv?.text = r[i].first
                                }.show()
                        }
                    }
                }.setNegativeButton("Abbrechen", null).show()
        }
        val f = card("Spritpreise (Tankerkönig)")
        Sheet.note(f, "Sorte")
        Sheet.chips(f, Fuel.TYPES.map { it.second }, Fuel.TYPES.indexOfFirst { it.first == prefs.getString("fuelType", "e5") }) { i ->
            prefs.edit().putString("fuelType", Fuel.TYPES[i].first).apply(); Feed.invalidateFuel()
        }
        Sheet.note(f, "Umkreis")
        val rads = listOf(2, 5, 10, 15, 25)
        Sheet.chips(f, rads.map { "$it km" }, rads.indexOf(prefs.getInt("fuelRad", 5))) { i -> prefs.edit().putInt("fuelRad", rads[i]).apply(); Feed.invalidateFuel() }
        val key = prefs.getString("fuelKey", "") ?: ""
        var keyTv: TextView? = null
        keyTv = row(f, "API-Schlüssel  ›", if (key.isBlank()) "fehlt – antippen zum Eintragen" else "✓ eingetragen (…${key.takeLast(4)})", null) {
            val ed = android.widget.EditText(this).apply { setText(prefs.getString("fuelKey", "")); hint = "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); textSize = 14f }
            AlertDialog.Builder(this, R.style.DayDialog).setTitle("Tankerkönig-API-Schlüssel").setView(ed)
                .setPositiveButton("Speichern") { _, _ ->
                    val k = ed.text.toString().trim()
                    prefs.edit().putString("fuelKey", k).apply(); Feed.invalidateFuel()
                    keyTv?.text = if (k.isBlank()) "fehlt" else "✓ eingetragen (…${k.takeLast(4)})"
                }.setNegativeButton("Abbrechen", null).show()
        }
        Sheet.note(f, "Kostenlos: auf creativecommons.tankerkoenig.de registrieren, Schlüssel kommt per E-Mail. Daten: MTS-K (Bundeskartellamt).")
    }

    // ---------- Trading ----------

    private fun tprefs() = getSharedPreferences("trading", MODE_PRIVATE)

    private fun trading() {
        title("Trading", "Womit der Einzel-Chart startet und wie oft er aktualisiert")
        val tp = tprefs()
        val c = card("Beim Öffnen")
        fun pick(t: String, key: String, opts: List<String>, labelOf: (String) -> String) {
            val cur = tp.getString(key, "") ?: ""
            var sub: TextView? = null
            sub = row(c, "$t  ›", if (cur.isEmpty()) "Zuletzt benutzt" else labelOf(cur), null) {
                val names = listOf("Zuletzt benutzt") + opts.map(labelOf)
                AlertDialog.Builder(this, R.style.DayDialog).setTitle(t)
                    .setItems(names.toTypedArray()) { _, i ->
                        tp.edit().putString(key, if (i == 0) "" else opts[i - 1]).apply()
                        sub?.text = names[i]
                    }.show()
            }
        }
        val favs = tp.getString("coins", null)?.split(",")?.filter { it.isNotBlank() } ?: listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")
        pick("Coin", "startCoin", favs) { "$it/USDT" }
        pick("Börse", "startEx", Api.exchanges) { it }
        pick("Zeiteinheit", "startTf", listOf("1m", "5m", "15m", "1h", "4h", "1T", "1W")) { it }

        val z = card("Zeichnen")
        Sheet.toggle(z, "Lupe beim Zeichnen", "vergrößerte Ecke zeigt die Stelle unter dem Finger", tp.getBoolean("loupe", true)) { tp.edit().putBoolean("loupe", it).apply() }
        Sheet.note(z, "Vergrößerung")
        val zs = listOf(2f, 2.4f, 3f, 4f)
        Sheet.chips(z, listOf("2×", "2,4×", "3×", "4×"), zs.indexOf(tp.getFloat("loupeZ", 2.4f))) { i -> tp.edit().putFloat("loupeZ", zs[i]).apply() }

        val r = card("Aktualisierung")
        val opts = listOf(1000 to "1 s", 3000 to "3 s", 10000 to "10 s", 30000 to "30 s")
        val cur = opts.indexOfFirst { it.first == tp.getInt("refreshMs", 3000) }.coerceAtLeast(1)
        Sheet.note(r, "Schneller = live, langsamer = weniger Akku, Wärme und Daten")
        Sheet.chips(r, opts.map { it.second }, cur) { i -> tp.edit().putInt("refreshMs", opts[i].first).apply() }

        val d = card("Zeichnungen")
        val coinsWith = tp.all.keys.filter { it.startsWith("dr_") && (tp.getString(it, "[]") ?: "[]").length > 2 }.map { it.removePrefix("dr_") }.sorted()
        row(d, "Coins mit Zeichnungen", if (coinsWith.isEmpty()) "keine" else coinsWith.joinToString(" · "), null)
        if (coinsWith.isNotEmpty()) button(d, "Alle Zeichnungen löschen …") {
            confirm("Alle Zeichnungen löschen?", "Linien, Fibs, Boxen und Alarme aller Coins werden entfernt. Tipp: vorher unter „Sicherung“ speichern.", "Löschen") {
                val e = tp.edit(); coinsWith.forEach { e.remove("dr_$it") }; e.apply(); show("trading")
            }
        }
    }

    // ---------- Alarme ----------

    private fun alarms() {
        title("Alarme", "Preisalarme setzt du im Chart mit ⏰ – hier hast du alle im Blick")
        val l = card("Aktive Alarme")
        val all = Alarms.all(this)
        if (all.isEmpty()) row(l, "Keine Alarme", "Im Einzel-Chart links ⏰ wählen und Preis antippen", null)
        for ((coin, price) in all) {
            val x = TextView(this).apply {
                text = "✕"; textSize = 16f; setTextColor(Ui.DN); gravity = Gravity.CENTER
                background = Ui.bg(Ui.BG, dpf(10f), Ui.LINE, 2)
                setOnClickListener { Alarms.remove(this@SettingsActivity, coin, price); show("alarms") }
            }
            row(l, "⏰ $coin/USDT", "bei ${Ui.price(price)} $", x).let { x.layoutParams = LinearLayout.LayoutParams(dp(40), dp(36)) }
        }
        val sg = card("Signal-Alarme (während der Chart offen ist)")
        val tp = getSharedPreferences("trading", MODE_PRIVATE)
        Sheet.toggle(sg, "SK-Signal ✓ an GKL 50", "wenn eine geprüfte SK-Sequenz auslöst (SK-Indikator an)", tp.getBoolean("alSk", true)) { tp.edit().putBoolean("alSk", it).apply() }
        Sheet.toggle(sg, "Kurs erreicht Zone ★★☆+", "Zonen-Score an", tp.getBoolean("alZone", false)) { tp.edit().putBoolean("alZone", it).apply() }
        Sheet.toggle(sg, "Große Liquidation", "Liquidationen live an", tp.getBoolean("alLiq", false)) { tp.edit().putBoolean("alLiq", it).apply() }
        Sheet.note(sg, "Große Liquidation ab")
        val lm = listOf(100, 250, 500, 1000, 5000)
        Sheet.chips(sg, listOf("100 T$", "250 T$", "500 T$", "1 Mio $", "5 Mio $"), lm.indexOf(tp.getInt("alLiqMin", 500))) { i -> tp.edit().putInt("alLiqMin", lm[i]).apply() }

        val ca = card("Termine (Fed, CPI, Arbeitsmarkt …)")
        toggle(ca, "Vor wichtigen Terminen warnen", "hohe Wirkung, mit Ton", "calWarn", true)
        toggle(ca, "Nur US-Termine", null, "calUsd", true)
        Sheet.note(ca, "Warnung vorher")
        val wm = listOf(10, 15, 30, 60)
        Sheet.chips(ca, wm.map { "$it Min" }, wm.indexOf(prefs.getInt("calWarnMin", 30))) { i -> prefs.edit().putInt("calWarnMin", wm[i]).apply() }
        button(ca, "📰 Termine & News öffnen") { startActivity(Intent(this, NewsActivity::class.java)) }

        val s = card("Signal")
        toggle(s, "Ton", null, "alarmSound", true)
        Sheet.note(s, "Tonart")
        Sheet.chips(s, Alarms.TONE_NAMES, prefs.getInt("alarmTone", 0)) { i -> prefs.edit().putInt("alarmTone", i).apply(); Alarms.ring(this) }
        slider(s, "Lautstärke", prefs.getInt("alarmVol", 90), 100, { "$it %" }) { prefs.edit().putInt("alarmVol", it).apply() }
        toggle(s, "Vibration", null, "alarmVib", true)
        toggle(s, "🗣 Sprachansage", "liest Alarme und Signale auf Deutsch vor", "alarmVoice", true)
        button(s, "▶ Alarm testen", true) { Alarms.ring(this) }
        Sheet.note(s, "Alarme werden geprüft, solange DayOS läuft und der Bildschirm an ist (beim Laden bleibt er an).")
    }

    // ---------- Akku-Schutz ----------

    private fun guard() {
        title("Akku-Schutz", "Für den Dauerbetrieb am Ladekabel")
        val c = card("Hitze")
        toggle(c, "Akku-Schutz", "Bei Hitze: langsamer aktualisieren, dunkler, Warnung", "heatGuard", true)
        stepper(c, "Grenze Akku-Temperatur", "CPU-Grenze liegt 15 °C höher", "heatLimit", 45, 38, 55, { "$it °C" })
        toggle(c, "Bei Hitze dunkler schalten", null, "heatDim", true)
        val st = row(c, "Jetzt", "", null)
        ticker.add {
            val p = Sys.power(this); val cpu = Sys.cpuTemp()
            val hot = Sys.hot(this)
            st.text = (if (hot) "🔥 zu warm – Schutz aktiv" else "✓ normal") +
                "  ·  Akku ${p?.temp?.let { String.format(Locale.GERMANY, "%.0f °C", it) } ?: "–"}" +
                "  ·  CPU ${cpu?.let { String.format(Locale.GERMANY, "%.0f °C", it) } ?: "–"}"
            st.setTextColor(if (hot) Ui.DN else Ui.UP)
        }
        val b = card("Einbrenn-Schutz")
        toggle(b, "Inhalt leicht verschieben", "Uhr und Kacheln wandern alle 5 Minuten um wenige Pixel", "burnIn", true)
    }

    // ---------- Sicherung ----------

    private val stores = listOf("home", "trading", "split", "demo")

    private fun voice() {
        title("Trades per Sprache", "Claude trägt deine angesagten Trades ins Demo-Konto ein")
        val vo = card("Google-Drive-Ordner")
        Sheet.note(vo, "Du sagst Claude einen Trade, DayOS holt ihn aus deinem Google-Drive-Ordner und trägt ihn ins Demo-Konto ein (ca. 1 Min). " +
            "Der Ordner muss auf „Jeder mit dem Link · Betrachter“ stehen. Der Link gilt für alle Geräte in deiner Sync-Gruppe.")
        val vf = Demo.voiceFolder(this)
        val st = row(vo, "Status", "", null)
        ticker.add {       // aktualisiert sich alle 3 s von selbst
            val t = Demo.voiceStatus(this)
            st.text = when { vf.isEmpty() -> "aus"; t.isEmpty() -> "prüfe …"; else -> t } +
                (if (vf.isNotEmpty() && Demo.voiceLast > 0) "\nZuletzt geprüft: " + java.text.SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(java.util.Date(Demo.voiceLast)) else "")
            st.setTextColor(when { vf.isEmpty() || t.isEmpty() -> Ui.MUT; "✗" in t -> Ui.DN; else -> Ui.UP })
        }
        if (vf.isNotEmpty()) button(vo, "⟳ Jetzt prüfen", true) { Demo.voiceNow(this) { m -> Toast.makeText(this, "🎙 $m", Toast.LENGTH_LONG).show() } }
        button(vo, if (vf.isEmpty()) "🔗 Ordner-Link einfügen …" else "🔗 Ordner-Link ändern …", vf.isEmpty()) {
            val inp = android.widget.EditText(this).apply {
                hint = "https://drive.google.com/drive/folders/…"; setText(vf); setTextColor(Ui.INK); setHintTextColor(Ui.MUT)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            android.app.AlertDialog.Builder(this, R.style.DayDialog).setTitle("Google-Drive-Ordner").setView(inp)
                .setPositiveButton("Speichern") { _, _ ->
                    val id = VoiceTrade.folderId(inp.text.toString())
                    if (id == null) Toast.makeText(this, "✗ Das ist kein Ordner-Link", Toast.LENGTH_LONG).show() else { Demo.setVoiceFolder(this, id); show("voice") }
                }
                .setNegativeButton("Abbrechen", null).show()
        }
        if (vf.isNotEmpty()) button(vo, "Ausschalten") { Demo.setVoiceFolder(this, ""); show("voice") }
    }

    private fun backup() {
        title("Sicherung", "Alle Einstellungen, Kacheln, Favoriten und Zeichnungen in einer Datei")
        // ---- Geräte-Sync ----
        val sy = card("🔄 Geräte-Sync")
        Sheet.note(sy, "Alle Geräte mit demselben Sync-Code teilen Einstellungen, Zeichnungen, Journal und Demo-Konto. " +
            "Läuft DayOS Master am PC im selben WLAN, kommt jede Änderung sofort an; sonst übers Internet in ca. 15 s. " +
            "Aussehen gilt je Gerätetyp (Handy/Tablet) und lässt sich am PC im Geräte-Studio einstellen. Kacheln und Drehung bleiben pro Gerät.")
        val code = Sync.code(this)
        if (code.isEmpty()) {
            button(sy, "➕ Neue Sync-Gruppe erstellen (dieses Gerät ist die Vorlage)", true) {
                Sync.create(this) { newCode ->
                    if (newCode == null) Toast.makeText(this, "✗ Sync fehlgeschlagen: " + Sync.lastErr(this), Toast.LENGTH_LONG).show()
                    else { Toast.makeText(this, "✓ Sync-Code: $newCode", Toast.LENGTH_LONG).show(); show("backup") }
                }
            }
            button(sy, "🔑 Sync-Code eingeben …") {
                val inp = android.widget.EditText(this).apply {
                    hint = "Sync-Code"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT)
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                android.app.AlertDialog.Builder(this, R.style.DayDialog)
                    .setTitle("Sync-Code eingeben").setView(inp)
                    .setPositiveButton("Verbinden") { _, _ ->
                        val t = inp.text.toString().trim()
                        if (t.isNotEmpty()) Sync.join(this, t) { n ->
                            if (n < 0) Toast.makeText(this, "✗ Code ungültig oder offline: " + Sync.lastErr(this), Toast.LENGTH_LONG).show()
                            else { Toast.makeText(this, "✓ Verbunden – $n Einstellungen übernommen", Toast.LENGTH_LONG).show()
                                setResult(RES_RECREATE); result = RES_RECREATE; recreate() }
                        }
                    }
                    .setNegativeButton("Abbrechen", null).show()
            }
        } else {
            row(sy, "Sync-Code", code, null) {
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("DayOS Sync-Code", code))
                Toast.makeText(this, "Code kopiert", Toast.LENGTH_SHORT).show()
            }
            val ok = Sync.lastOk(this); val err = Sync.lastErr(this)
            row(sy, "Status", when {
                err.isNotEmpty() -> "✗ $err"
                ok > 0 -> "✓ zuletzt " + java.text.SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY).format(java.util.Date(ok))
                else -> "wartet …"
            }, null)
            row(sy, "Verbindung", Sync.status(this), null)
            button(sy, "🖥 PC-Adresse" + Sync.hubAddr(this).let { if (it.isEmpty()) " (automatisch)" else ": $it" }) {
                val inp = android.widget.EditText(this).apply {
                    hint = "leer = automatisch, z. B. 192.168.1.20"; setText(Sync.hubAddr(this@SettingsActivity)); setTextColor(Ui.INK); setHintTextColor(Ui.MUT)
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                android.app.AlertDialog.Builder(this, R.style.DayDialog)
                    .setTitle("PC-Adresse (DayOS Master)").setView(inp)
                    .setPositiveButton("Speichern") { _, _ -> Sync.setHubAddr(this, inp.text.toString()); show("backup") }
                    .setNegativeButton("Abbrechen", null).show()
            }
            button(sy, "⬆ Dieses Gerät an alle senden", true) {
                Sync.push(this, true) { r -> Toast.makeText(this, if (r) "✓ An alle gesendet" else "✗ " + Sync.lastErr(this), Toast.LENGTH_LONG).show(); show("backup") }
            }
            button(sy, "Sync auf diesem Gerät beenden") {
                confirm("Sync beenden?", "Dieses Gerät behält seine Einstellungen, bekommt aber keine Änderungen mehr.", "Beenden") { Sync.leave(this); show("backup") }
            }
        }

        val c = card("Speichern")
        row(c, "Speicherort", "Tablet › Download › DayOS-Sicherung-….json", null)
        val last = prefs.getString("lastBackup", null)
        row(c, "Letzte Sicherung", last ?: "noch keine", null)
        button(c, "💾 Jetzt sichern", true) {
            try {
                val o = org.json.JSONObject()
                for (st in stores) {
                    val so = org.json.JSONObject()
                    for ((k, v) in getSharedPreferences(st, MODE_PRIVATE).all) {
                        val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> continue }
                        so.put(k, org.json.JSONObject().put("t", t).put("v", v))
                    }
                    o.put(st, so)
                }
                val name = "DayOS-Sicherung-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.GERMANY).format(java.util.Date()) + ".json"
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                if (Build.VERSION.SDK_INT < 29) throw RuntimeException("braucht Android 10+")
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw RuntimeException("kein Speicherplatz")
                contentResolver.openOutputStream(uri)?.use { it.write(o.toString(1).toByteArray()) }
                prefs.edit().putString("lastBackup", java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(java.util.Date())).apply()
                Toast.makeText(this, "✓ Gespeichert: Download/$name", Toast.LENGTH_LONG).show()
                show("backup")
            } catch (e: Exception) { Toast.makeText(this, "✗ Sichern fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show() }
        }
        val r = card("Wiederherstellen")
        Sheet.note(r, "Sicherungsdatei auswählen – alle aktuellen Einstellungen werden damit ersetzt.")
        button(r, "📂 Sicherung laden …") {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 31)
            } catch (e: Exception) { Toast.makeText(this, "Dateiauswahl nicht verfügbar", Toast.LENGTH_LONG).show() }
        }
        val x = card("Zurücksetzen")
        button(x, "Alle DayOS-Einstellungen zurücksetzen …") {
            confirm("Alles zurücksetzen?", "Einstellungen, Kacheln, Favoriten und Zeichnungen werden gelöscht. Vorher sichern!", "Zurücksetzen") {
                for (st in stores) getSharedPreferences(st, MODE_PRIVATE).edit().clear().apply()
                Ui.ACC = ACCENTS[0]; setResult(RES_RECREATE); finish()
            }
        }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (req != 31 || res != RESULT_OK || uri == null) return
        try {
            val o = org.json.JSONObject(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
            var n = 0
            for (st in stores) {
                val so = o.optJSONObject(st) ?: continue
                val e = getSharedPreferences(st, MODE_PRIVATE).edit().clear()
                for (k in so.keys()) {
                    val j = so.getJSONObject(k)
                    when (j.getString("t")) {
                        "b" -> e.putBoolean(k, j.getBoolean("v"))
                        "i" -> e.putInt(k, j.getInt("v"))
                        "l" -> e.putLong(k, j.getLong("v"))
                        "f" -> e.putFloat(k, j.getDouble("v").toFloat())
                        "s" -> e.putString(k, j.getString("v"))
                    }
                    n++
                }
                e.apply()
            }
            Ui.ACC = prefs.getInt("accent", ACCENTS[0])
            Toast.makeText(this, "✓ Wiederhergestellt ($n Werte)", Toast.LENGTH_LONG).show()
            setResult(RES_RECREATE); result = RES_RECREATE
            recreate()
        } catch (e: Exception) { Toast.makeText(this, "✗ Datei ungültig: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    // ---------- Daten-Check ----------

    private fun dataCheck(parent: LinearLayout) {
        val srcs = listOf(
            "Binance" to "https://api.binance.com/api/v3/ping",
            "Binance Futures" to "https://fapi.binance.com/fapi/v1/ping",
            "OKX" to "https://www.okx.com/api/v5/public/time",
            "Bybit" to "https://api.bybit.com/v5/market/time",
            "BingX" to "https://open-api.bingx.com/openApi/swap/v2/server/time",
            "CoinGecko" to "https://api.coingecko.com/api/v3/ping",
            "GitHub (Updates)" to "https://github.com/dayplayer100-boop/DayOS/releases/latest/download/version.txt")
        val labels = srcs.map { (n, _) -> row(parent, n, "–", null) }
        button(parent, "Verbindungen prüfen") {
            labels.forEach { it.text = "prüfe …"; it.setTextColor(Ui.MUT) }
            srcs.forEachIndexed { i, (_, url) ->
                io.execute {
                    val t0 = SystemClock.elapsedRealtime()
                    val ok = try { Net.get(url); true } catch (e: Exception) { false }
                    val ms = SystemClock.elapsedRealtime() - t0
                    main.post {
                        labels[i].text = if (ok) "✓ erreichbar · $ms ms" else "✗ nicht erreichbar"
                        labels[i].setTextColor(if (!ok) Ui.DN else if (ms > 1500) Ui.ACC else Ui.UP)
                    }
                }
            }
        }
    }

    // ---------- Über ----------

    private fun about() {
        title("Über DayOS")
        val c = card()
        c.addView(TextView(this).apply {
            text = "DayOS"; textSize = 34f; setTextColor(Ui.ACC); typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(6), 0, 0)
        })
        c.addView(TextView(this).apply { text = "Trading-Monitor & Konsole · Version ${Updater.currentName(this@SettingsActivity)}"; textSize = 14f; setTextColor(Ui.MUT); setPadding(0, 0, 0, dp(8)) })
        row(c, "Gerät", "${Build.MANUFACTURER} ${Build.MODEL} · ${Build.HARDWARE}", null)
        row(c, "Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · Patch ${Build.VERSION.SECURITY_PATCH}", null)
        row(c, "Bildschirm", "${resources.displayMetrics.widthPixels} × ${resources.displayMetrics.heightPixels} · ${resources.displayMetrics.densityDpi} dpi", null)
        row(c, "Quellcode & Updates", "github.com/dayplayer100-boop/DayOS", null)
        row(c, "Daten", "Binance · OKX · Bybit · BingX · CoinGecko · alternative.me · Coinbase · Bitfinex", null)
    }

    override fun onDestroy() { io.shutdown(); super.onDestroy() }
}

/** Schalter im DayOS-Stil. */
class Toggle(ctx: Context, initial: Boolean) : View(ctx) {
    var on = initial
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(52), context.dp(30))

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        r.set(0f, 0f, w, h)
        p.color = if (on) Ui.ACC else Ui.LINE
        c.drawRoundRect(r, h / 2, h / 2, p)
        p.color = if (on) Ui.BG else Ui.MUT
        val k = h / 2 - context.dpf(4f)
        c.drawCircle(if (on) w - h / 2 else h / 2, h / 2, k, p)
    }
}

/** Ring-Anzeige (Akku, Temperatur, RAM …). */
class Gauge(ctx: Context) : View(ctx) {
    private var label = ""; private var value = ""; private var frac = 0f; private var col = Ui.ACC; private var sub = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    fun set(label: String, value: String, frac: Float, col: Int, sub: String) {
        this.label = label; this.value = value; this.frac = frac.coerceIn(0f, 1f); this.col = col; this.sub = sub
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        p.style = Paint.Style.FILL; p.color = Ui.CARD
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawRoundRect(r, context.dpf(14f), context.dpf(14f), p)
        val sw = context.dpf(8f)
        val d = minOf(width.toFloat() - context.dpf(24f), height - context.dpf(44f))
        val cx = width / 2f; val cy = context.dpf(12f) + d / 2
        r.set(cx - d / 2 + sw / 2, cy - d / 2 + sw / 2, cx + d / 2 - sw / 2, cy + d / 2 - sw / 2)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.strokeCap = Paint.Cap.ROUND
        p.color = Ui.LINE; c.drawArc(r, 135f, 270f, false, p)
        p.color = col; if (frac > 0f) c.drawArc(r, 135f, 270f * frac, false, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
        p.color = Ui.INK; p.textSize = context.dpf(17f); p.typeface = Typeface.DEFAULT_BOLD
        c.drawText(value, cx, cy + context.dpf(6f), p)
        p.typeface = Typeface.DEFAULT; p.color = Ui.MUT; p.textSize = context.dpf(11f)
        c.drawText(label, cx, cy + d / 2 + context.dpf(4f), p)
        p.textSize = context.dpf(10f)
        c.drawText(sub, cx, height - context.dpf(8f), p)
    }
}
