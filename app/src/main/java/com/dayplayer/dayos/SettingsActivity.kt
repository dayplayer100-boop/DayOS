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
    private val ticker = ArrayList<() -> Unit>()
    private var result = RESULT_OK

    private val sections = listOf(
        "overview" to "📊  Übersicht",
        "display" to "☀  Anzeige",
        "evening" to "🌆  Abendmodus",
        "night" to "🌙  Nachtmodus",
        "home" to "🏠  Startbildschirm",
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
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(6), dp(10))
        }
        body.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(nav) },
            LinearLayout.LayoutParams(dp(210), ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(View(this).apply { setBackgroundColor(Ui.LINE) }, LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT))
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(24))
        }
        body.addView(ScrollView(this).apply { addView(page) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        setContentView(withTopBar(body))
        show(current)
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("sec", current) }

    override fun onResume() {
        super.onResume()
        Ui.immersive(this)
        main.post(tick)
    }

    override fun onPause() { super.onPause(); main.removeCallbacks(tick) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }

    // ---------- Navigation ----------

    private fun buildNav() {
        nav.removeAllViews()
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
        current = id
        buildNav()
        ticker.clear()
        page.removeAllViews()
        when (id) {
            "overview" -> overview()
            "display" -> display()
            "evening" -> evening()
            "night" -> night()
            "home" -> home()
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
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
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
        toggle(c, "Bildschirm an beim Laden", "Dauer-Monitor: geht nicht aus, solange das Kabel steckt", "stayOn", true)
        toggle(c, "Sperrbildschirm-Ansicht", "Große Uhr, BTC-Preis und Mini-Chart beim Ausschalten", "lockView", true)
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
        title("Abendmodus", "Wärmeres, dunkleres Bild am Abend – von Hand oder nach Uhrzeit")
        val c = card("Schalten")
        toggle(c, "Abendmodus jetzt an", "Gleich wie der 🌆-Knopf auf dem Startbildschirm", "eveOn", false) { Sys.applyEvening(this) }
        toggle(c, "Automatisch nach Uhrzeit", null, "eveAuto", false) { Sys.applyEvening(this) }
        stepper(c, "Beginnt um", null, "eveFrom", 19, 0, 23, ::hour) { Sys.applyEvening(this) }
        stepper(c, "Endet um", null, "eveTo", 22, 0, 23, ::hour) { Sys.applyEvening(this) }

        val l = card("Aussehen")
        slider(l, "Helligkeit am Abend", prefs.getInt("eveBright", 40), 255, { "${it * 100 / 255} %" }) {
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
        title("Nachtmodus", "Schwarzer Bildschirm mit gedimmter Uhr – wie ein Wecker")
        val c = card("Zeitplan")
        toggle(c, "Nachtmodus", "Tippen auf den schwarzen Bildschirm weckt 60 s", "night", true)
        stepper(c, "Beginnt um", null, "nightFrom", 22, 0, 23, ::hour)
        stepper(c, "Endet um", null, "nightTo", 6, 0, 23, ::hour)
        val l = card("Anzeige")
        toggle(l, "BTC-Preis nachts zeigen", null, "nightPrice", true)
        slider(l, "Helligkeit nachts", prefs.getInt("nightDim", 2), 30, { "$it %" }) { prefs.edit().putInt("nightDim", it.coerceAtLeast(1)).apply() }
        button(l, "Nachtmodus 10 Sekunden testen", true) { setResult(RES_NIGHT_TEST); finish() }
    }

    // ---------- Startbildschirm ----------

    private fun home() {
        title("Startbildschirm", "Uhr, Kacheln und Anordnung")
        val c = card("Uhr")
        slider(c, "Uhrgröße", prefs.getInt("clockSize", 60) - 30, 70, { "${it + 30}" }) {
            prefs.edit().putInt("clockSize", it + 30).apply()
        }
        toggle(c, "BTC-Preis unter der Uhr", null, "homeBtc", true)
        toggle(c, "Sekunden anzeigen", null, "clockSec", false)

        val k = card("Kacheln")
        stepper(k, "Spalten", "0 = automatisch", "cols", 0, 0, 6, { if (it == 0) "auto" else "$it" })
        stepper(k, "Kachelhöhe", null, "tileH", 88, 60, 140, { "$it" })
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
        val st = row(u, "Installiert: " + Updater.currentName(this), "Prüfe …", null)
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(Ui.ACC); visibility = View.GONE
        }
        u.addView(bar)
        val btn = button(u, "Nach Updates suchen", true) {}
        fun check() {
            st.text = "Prüfe …"; st.setTextColor(Ui.MUT)
            io.execute {
                val latest = Updater.latestCode(); val cur = Updater.currentCode(this)
                main.post {
                    when {
                        latest == null -> { st.text = "✗ Server nicht erreichbar"; st.setTextColor(Ui.DN); btn.text = "Erneut prüfen" }
                        latest > cur -> { st.text = "⬆ Neue Version 1.${latest - 1000} verfügbar"; st.setTextColor(Ui.UP); btn.text = "Jetzt installieren" }
                        else -> { st.text = "✓ DayOS ist aktuell"; st.setTextColor(Ui.UP); btn.text = "Erneut prüfen" }
                    }
                }
            }
        }
        btn.setOnClickListener {
            if (btn.text.startsWith("Jetzt")) {
                bar.visibility = View.VISIBLE; btn.isEnabled = false; st.text = "Lade …"
                io.execute {
                    try {
                        val f = Updater.download(this) { pc -> main.post { bar.progress = pc; st.text = "Lade … $pc %" } }
                        main.post { st.text = "Installiere …"; Updater.install(this, f) }
                    } catch (e: Exception) {
                        main.post { st.text = "✗ " + e.message; st.setTextColor(Ui.DN); btn.isEnabled = true; bar.visibility = View.GONE }
                    }
                }
            } else check()
        }
        check()
        toggle(u, "Automatisch suchen", "Alle 6 Stunden, Knopf ⬆ erscheint oben", "autoUpd", true)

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

        val a = card("Android")
        row(a, "WLAN", "Netzwerk wählen", null) { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        row(a, "Bluetooth", "Controller koppeln", null) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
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
