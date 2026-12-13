package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.Executors

class HomeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SharedPreferences
    private lateinit var btc: TextView
    private lateinit var topBar: TopBar
    private lateinit var eveChip: TextView
    private lateinit var bright: android.widget.SeekBar
    private lateinit var nightBtc: TextView
    private lateinit var nightView: View
    private lateinit var grid: GridLayout
    private lateinit var clock: TextClock
    private lateinit var homeRoot: View
    private var hotWarned = 0L
    private var lastShift = 0L
    private var marketTile: TextView? = null
    private var marketText = ""
    private var wakeUntil = 0L
    private var lastUpdCheck = 0L
    private lateinit var lockView: View
    private lateinit var lockBtc: TextView
    private lateinit var lockChart: ChartView
    private var lockLoaded = 0L
    private val screenRx = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF && prefs.getBoolean("lockView", resources.getBoolean(R.bool.is_tablet))) showLock(true)
        }
    }
    private var updChip: TextView? = null
    private var lastMarket = 0L
    private var isNight = false

    /** Eingebaute Kacheln: id → (Symbol, Name). Apps werden als "app:paket/klasse" gespeichert. */
    private val builtIn = linkedMapOf(
        "chart" to ("📈" to "Einzel-Chart"),
        "split" to ("◫" to "Geteilt"),
        "multi" to ("▦" to "Multi-Chart"),
        "market" to ("🧭" to "Markt"),
        "morning" to ("☕" to "Morgen"),
        "journal" to ("📒" to "Journal"),
        "news" to ("📰" to "Termine & News"),
        "console" to ("🎮" to "Konsole"),
        "youtube" to ("▶" to "YouTube")
    )

    private val consoles = listOf(
        "com.swordfish.lemuroid", "com.retroarch", "com.retroarch.ra32",
        "com.retroarch.aarch64", "com.explusalpha.Snes9xPlus"
    )

    private val poll = object : Runnable {
        override fun run() {
            loadBtc()
            if (System.currentTimeMillis() - lastMarket > 5 * 60_000) loadMarket()
            checkNight(); checkPower(); updateEvening()
            checkAlarms()
            heatGuard(); burnIn()
            if (prefs.getBoolean("autoUpd", true) && System.currentTimeMillis() - lastUpdCheck > 3600_000L) checkUpdate(false)
            main.postDelayed(this, 15_000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = getSharedPreferences("home", MODE_PRIVATE)
        systemMode()
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val frame = FrameLayout(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        // Leiste oben: Uhrzeit, Akku, Temperaturen + Helligkeit, Abendmodus, Einstellungen
        topBar = TopBar(this)
        topBar.addRight(TextView(this).apply { text = "☀"; textSize = 18f; setTextColor(Ui.MUT) })
        bright = android.widget.SeekBar(this).apply {
            max = 255
            progress = Sys.brightness(this@HomeActivity)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar, v: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    Sys.setBrightness(this@HomeActivity, v)
                    if (Sys.eveningActive(this@HomeActivity)) prefs.edit().putInt("eveBright", v).apply()
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
            })
        }
        topBar.addRight(bright, dp(170))
        eveChip = TextView(this).apply {
            text = "🌆 Abend"; textSize = 14f; gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                prefs.edit().putBoolean("eveOn", !prefs.getBoolean("eveOn", false)).apply()
                updateEvening()
            }
        }
        topBar.addRight(eveChip)
        updChip = TextView(this).apply {
            text = "⬆ Update"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Ui.BG); typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = Ui.bg(Ui.UP, dpf(8f))
            visibility = View.GONE
            setOnClickListener { runUpdate() }
        }
        topBar.addRight(updChip!!)
        topBar.addRight(TextView(this).apply {
            text = "⚙"; textSize = 22f; setTextColor(Ui.MUT)
            setPadding(dp(10), 0, dp(6), 0)
            setOnClickListener { settings() }
        })
        root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        clock = TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"
            textSize = if (land) 60f else 64f
            setTextColor(Ui.INK)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setOnLongClickListener { settings(); true }
        }
        val date = TextClock(this).apply {
            format24Hour = "EEEE, d. MMMM"; format12Hour = "EEEE, d. MMMM"
            textSize = 16f; setTextColor(Ui.MUT)
        }
        btc = TextView(this).apply {
            textSize = 18f; setTextColor(Ui.ACC); text = "BTC …"
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(12))
        }
        root.addView(clock); root.addView(date); root.addView(btc)

        grid = GridLayout(this).apply { columnCount = if (land) 4 else 3 }
        val sc = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(grid) }
        root.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(root)
        homeRoot = root

        // Nachtmodus: schwarzer Bildschirm, gedimmte Uhr wie ein Wecker
        val nightBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
            setOnClickListener { wakeUntil = System.currentTimeMillis() + 60_000; checkNight() }
        }
        val nClock = TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"
            textSize = 120f; setTextColor(0xFF7A3E0A.toInt())
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        }
        nightBtc = TextView(this).apply { textSize = 22f; setTextColor(0xFF4A3A2A.toInt()); gravity = Gravity.CENTER }
        nightBox.addView(nClock); nightBox.addView(nightBtc)
        nightView = nightBox
        frame.addView(nightBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Sperrbildschirm: große Uhr, BTC-Preis, Mini-Chart. Tippen = entsperren
        val lock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xFF05070A.toInt())
            setPadding(dp(20), dp(20), dp(20), dp(12))
            visibility = View.GONE
            setOnClickListener { showLock(false) }
        }
        lock.addView(TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = 96f; setTextColor(Ui.INK)
            typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        })
        lock.addView(TextClock(this).apply { format24Hour = "EEEE, d. MMMM"; format12Hour = "EEEE, d. MMMM"; textSize = 18f; setTextColor(Ui.MUT) })
        lockBtc = TextView(this).apply { textSize = 30f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Ui.ACC); setPadding(0, dp(10), 0, dp(8)) }
        lock.addView(lockBtc)
        lockChart = ChartView(this).apply { compact = true; showVol = false; isClickable = false }
        lock.addView(lockChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        lock.addView(TextView(this).apply { text = "Tippen zum Entsperren"; textSize = 13f; setTextColor(Ui.MUT); setPadding(0, dp(6), 0, 0) })
        // Tipp auf den Chart soll auch entsperren (Chart verarbeitet sonst die Berührung selbst)
        lockChart.setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_UP) showLock(false); true }
        lockView = lock
        frame.addView(lock, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        // Nur auf dem Tablet über dem Sperrbildschirm – auf dem Handy bleibt die Sperre unangetastet
        if (android.os.Build.VERSION.SDK_INT >= 27 && resources.getBoolean(R.bool.is_tablet)) setShowWhenLocked(true)
        registerReceiver(screenRx, IntentFilter(Intent.ACTION_SCREEN_OFF))
        buildTiles()
        showCrash()
    }

    // ---------- Systemmodus (Geräte-Besitzer) ----------

    private fun admin() = ComponentName(this, AdminReceiver::class.java)
    private fun dpm() = getSystemService(DevicePolicyManager::class.java)

    private fun systemMode() {
        val d = dpm() ?: return
        if (!d.isDeviceOwnerApp(packageName)) return
        try {
            val f = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT)
            }
            d.addPersistentPreferredActivity(admin(), f, ComponentName(this, HomeActivity::class.java))
            d.setUninstallBlocked(admin(), packageName, true)
        } catch (e: Exception) { }
    }

    private fun leaveSystemMode() {
        val d = dpm() ?: return
        if (!d.isDeviceOwnerApp(packageName)) {
            Toast.makeText(this, "Systemmodus ist nicht aktiv", Toast.LENGTH_SHORT).show(); return
        }
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Systemmodus beenden?")
            .setMessage("DayOS bleibt installiert, ist danach aber wieder eine normale App (deinstallierbar, Startbildschirm wählbar).")
            .setPositiveButton("Beenden") { _, _ ->
                try {
                    d.setUninstallBlocked(admin(), packageName, false)
                    d.clearPackagePersistentPreferredActivities(admin(), packageName)
                    @Suppress("DEPRECATION")
                    d.clearDeviceOwnerApp(packageName)
                    Toast.makeText(this, "Systemmodus beendet", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Fehler: " + e.message, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---------- Kacheln ----------

    private fun tileIds(): MutableList<String> {
        val s = prefs.getString("tiles", null) ?: return builtIn.keys.toMutableList()
        // alte Kachel "Trading" heißt jetzt "Einzel-Chart"
        val l = s.split("|").filter { it.isNotBlank() }.map { if (it == "trading") "chart" else it }.distinct().toMutableList()
        if (!prefs.getBoolean("seenSplit", false)) {
            if ("split" !in l) l.add(minOf(1, l.size), "split")
            prefs.edit().putBoolean("seenSplit", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenJN", false)) {
            for (id in listOf("journal", "news")) if (id !in l) l.add(minOf(2, l.size), id)
            prefs.edit().putBoolean("seenJN", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenMorning", false)) {
            if ("morning" !in l) l.add(0, "morning")
            prefs.edit().putBoolean("seenMorning", true).putString("tiles", l.joinToString("|")).apply()
        }
        return l
    }

    private fun saveTiles(l: List<String>) {
        prefs.edit().putString("tiles", l.joinToString("|")).apply()
        buildTiles()
    }

    private fun appComponent(id: String): ComponentName? =
        if (id.startsWith("app:")) ComponentName.unflattenFromString(id.removePrefix("app:")) else null

    private fun buildTiles() {
        grid.removeAllViews()
        marketTile = null
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val h = dp(prefs.getInt("tileH", if (land) 88 else 104))
        val cols = prefs.getInt("cols", 0)
        grid.columnCount = if (cols > 0) cols else if (land) 4 else 3
        val ids = tileIds()
        for (id in ids + listOf("+")) {
            val t = TextView(this).apply {
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(Ui.INK)
                background = Ui.bg(Ui.CARD, dpf(14f), Ui.LINE)
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            when {
                id == "+" -> {
                    t.text = "＋\nApps"; t.setTextColor(Ui.MUT)
                    t.setOnClickListener { showApps() }
                }
                builtIn.containsKey(id) -> {
                    val (icon, name) = builtIn[id]!!
                    t.text = "$icon\n$name"
                    t.setOnClickListener { openBuiltIn(id) }
                    t.setOnLongClickListener { tileMenu(id, name); true }
                    if (id == "market") { marketTile = t; if (marketText.isNotEmpty()) t.text = marketText }
                }
                else -> {
                    val cn = appComponent(id) ?: continue
                    val ai = try { packageManager.getActivityInfo(cn, 0) } catch (e: Exception) { null } ?: continue
                    val name = ai.loadLabel(packageManager).toString()
                    t.text = name
                    t.maxLines = 2
                    val ic: Drawable = ai.loadIcon(packageManager)
                    ic.setBounds(0, 0, dp(40), dp(40))
                    t.setCompoundDrawables(null, ic, null, null)
                    t.compoundDrawablePadding = dp(4)
                    t.setOnClickListener { launch(cn) }
                    t.setOnLongClickListener { tileMenu(id, name); true }
                }
            }
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply { width = 0; height = h; setMargins(dp(5), dp(5), dp(5), dp(5)) }
            grid.addView(t, lp)
        }
    }

    private fun tileMenu(id: String, name: String) {
        val ids = tileIds()
        val i = ids.indexOf(id)
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle(name)
            .setItems(arrayOf("◀  Nach vorne", "▶  Nach hinten", "✕  Vom Startbildschirm entfernen")) { _, w ->
                when (w) {
                    0 -> if (i > 0) { ids.removeAt(i); ids.add(i - 1, id); saveTiles(ids) }
                    1 -> if (i in 0 until ids.size - 1) { ids.removeAt(i); ids.add(i + 1, id); saveTiles(ids) }
                    2 -> { ids.remove(id); saveTiles(ids) }
                }
            }
            .show()
    }

    private fun openBuiltIn(id: String) {
        when (id) {
            "chart" -> startActivity(Intent(this, TradingActivity::class.java))
            "split" -> startActivity(Intent(this, SplitActivity::class.java))
            "multi" -> startActivity(Intent(this, MultiChartActivity::class.java))
            "market" -> startActivity(Intent(this, MarketActivity::class.java))
            "morning" -> startActivity(Intent(this, MorningActivity::class.java))
            "journal" -> startActivity(Intent(this, JournalActivity::class.java))
            "news" -> startActivity(Intent(this, NewsActivity::class.java))
            "console" -> startConsole()
            "youtube" -> {
                val i = packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                if (i != null) startActivity(i) else Toast.makeText(this, "YouTube ist nicht installiert", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun launch(cn: ComponentName) {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "App nicht gefunden", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startConsole() {
        for (p in consoles) {
            val i = packageManager.getLaunchIntentForPackage(p)
            if (i != null) { startActivity(i); return }
        }
        Toast.makeText(this, "Noch kein Emulator installiert – DayOS-installieren.bat erneut starten", Toast.LENGTH_LONG).show()
    }

    /** Alle Apps + entfernte DayOS-Kacheln. Antippen → öffnen oder auf den Startbildschirm legen. */
    private fun showApps() {
        val ids = tileIds()
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val entries = ArrayList<Pair<String, String>>()   // (Anzeige, id)
        for ((id, v) in builtIn) if (id !in ids) entries.add("DayOS: ${v.second}" to id)
        packageManager.queryIntentActivities(q, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { it.loadLabel(packageManager).toString() to "app:" + ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString() }
            .sortedBy { it.first.lowercase() }
            .forEach { entries.add(it) }
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Apps")
            .setItems(entries.map { (if (it.second in ids) "★ " else "") + it.first }.toTypedArray()) { _, i ->
                val (name, id) = entries[i]
                val pinned = id in ids
                val opts = arrayOf("Öffnen", if (pinned) "Vom Startbildschirm entfernen" else "Auf den Startbildschirm")
                AlertDialog.Builder(this, R.style.DayDialog)
                    .setTitle(name)
                    .setItems(opts) { _, w ->
                        if (w == 0) {
                            if (builtIn.containsKey(id)) openBuiltIn(id) else appComponent(id)?.let { launch(it) }
                        } else {
                            val l = tileIds()
                            if (pinned) l.remove(id) else l.add(id)
                            saveTiles(l)
                        }
                    }
                    .show()
            }
            .show()
    }

    // ---------- Nachtmodus ----------

    private fun nightWanted(): Boolean = Sys.nightWindow(this) && System.currentTimeMillis() >= wakeUntil

    private fun checkNight() {
        val on = nightWanted()
        if (on == isNight) return
        setNight(on)
        if (!on && wakeUntil > System.currentTimeMillis()) main.postDelayed({ checkNight() }, 61_000)
    }

    private fun setNight(on: Boolean) {
        isNight = on
        if (Sys.nightMode(this) == 0) {
            // gedimmt: alles bleibt sichtbar, nur dunkler (Schleier + Helligkeit)
            Sys.nightNow = false
            nightView.visibility = View.GONE
            Sys.applyNightDim(this)
            return
        }
        Sys.nightNow = on
        nightView.visibility = if (on) View.VISIBLE else View.GONE
        nightBtc.visibility = if (prefs.getBoolean("nightPrice", true)) View.VISIBLE else View.GONE
        val lp = window.attributes
        lp.screenBrightness = if (on) prefs.getInt("nightDim", 2).coerceAtLeast(1) / 100f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
    }

    /** Bildschirm bleibt an, solange das Tablet lädt (Dauer-Monitor). */
    private fun checkPower() {
        val st = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (st?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        if (plugged && prefs.getBoolean("stayOn", resources.getBoolean(R.bool.is_tablet))) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Abendmodus anwenden: Helligkeit, Farbfilter, Knopf und Leiste aktualisieren. */
    private fun updateEvening() {
        Sys.syncEveningBrightness(this)
        Sys.applyEvening(this)
        val on = Sys.eveningActive(this)
        eveChip.setTextColor(if (on) Ui.BG else Ui.INK)
        eveChip.background = Ui.bg(if (on) Ui.ACC else Ui.BG, dpf(8f), if (on) Ui.ACC else Ui.LINE)
        bright.progress = Sys.brightness(this)
        topBar.refresh()
    }

    // ---------- Sperrbildschirm ----------

    private fun showLock(on: Boolean) {
        lockView.visibility = if (on) View.VISIBLE else View.GONE
        if (on) loadLock()
        else if (android.os.Build.VERSION.SDK_INT >= 26) {
            val km = getSystemService(android.app.KeyguardManager::class.java)
            if (km?.isKeyguardLocked == true) km.requestDismissKeyguard(this, null)
        }
    }

    private fun loadLock() {
        if (System.currentTimeMillis() - lockLoaded < 60_000) return
        lockLoaded = System.currentTimeMillis()
        io.execute {
            val cs = try { Api.klinesEx("Binance", "BTC", "15m", 160) } catch (e: Exception) { null }
            if (cs != null) main.post { lockChart.set(cs, false, true) }
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(screenRx) } catch (e: Exception) { }
        super.onDestroy()
    }

    // ---------- Updates ----------

    private fun checkUpdate(manual: Boolean) {
        lastUpdCheck = System.currentTimeMillis()
        io.execute {
            val latest = Updater.latestCode()
            val cur = Updater.currentCode(this)
            main.post {
                val newer = latest != null && latest > cur
                updChip?.visibility = if (newer) View.VISIBLE else View.GONE
                // neue Version: einmal direkt fragen (Tablet und Handy bekommen jede Version gleichzeitig)
                if (!manual && newer && prefs.getLong("askedVer", 0L) != latest) {
                    prefs.edit().putLong("askedVer", latest!!).apply()
                    AlertDialog.Builder(this, R.style.DayDialog)
                        .setTitle("⬆ Neue DayOS-Version 1.${latest - 1000}")
                        .setMessage("Jetzt installieren? Dauert ca. 20 Sekunden.")
                        .setPositiveButton("Installieren") { _, _ -> runUpdate() }
                        .setNegativeButton("Später", null).show()
                }
                if (manual) {
                    when {
                        latest == null -> Toast.makeText(this, "Update-Server nicht erreichbar", Toast.LENGTH_LONG).show()
                        newer -> runUpdate()
                        else -> Toast.makeText(this, "DayOS ist aktuell (${Updater.currentName(this)})", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun runUpdate() {
        val tv = TextView(this).apply { textSize = 16f; setTextColor(Ui.INK); setPadding(dp(20), dp(16), dp(20), dp(8)); text = "Lade Update … 0 %" }
        val dlg = AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("DayOS Update").setView(tv).setCancelable(false).create()
        dlg.show()
        io.execute {
            try {
                val f = Updater.download(this) { pc -> main.post { tv.text = "Lade Update … $pc %" } }
                main.post {
                    tv.text = "Installiere …"
                    try { Updater.install(this, f) } catch (e: Exception) {
                        Toast.makeText(this, "Installation fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                    dlg.dismiss()
                }
            } catch (e: Exception) {
                main.post { dlg.dismiss(); Toast.makeText(this, "Download fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showCrash() {
        val f = java.io.File(filesDir, "crash.txt")
        if (!f.exists()) return
        val txt = try { f.readText() } catch (e: Exception) { "" }
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("DayOS war abgestürzt")
            .setMessage(txt.lines().take(14).joinToString("\n") + "\n\n(Gespeichert in crash.txt – für Claude per Bat abholbar)")
            .setPositiveButton("OK") { _, _ -> f.renameTo(java.io.File(filesDir, "crash-alt.txt")) }
            .show()
    }

    // ---------- Alarme ----------

    private fun checkAlarms() {
        val cs = Alarms.coins(this)
        if (cs.isEmpty()) return
        io.execute {
            try {
                val sym = cs.joinToString(",", "[", "]") { "\"${it}USDT\"" }
                val a = org.json.JSONArray(Net.get("https://api.binance.com/api/v3/ticker/price?symbols=" + java.net.URLEncoder.encode(sym, "UTF-8")))
                val prices = HashMap<String, Double>()
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    prices[o.getString("symbol").removeSuffix("USDT")] = o.getDouble("price")
                }
                val msgs = Alarms.check(this, prices)
                if (msgs.isNotEmpty()) main.post {
                    setNight(false); wakeUntil = System.currentTimeMillis() + 120_000
                    for (m in msgs) Toast.makeText(this, m, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) { }
        }
    }

    private fun settings() {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, SettingsActivity::class.java), 7)
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 7) return
        when (res) {
            SettingsActivity.RES_NIGHT_TEST -> main.postDelayed({
                Sys.nightTestUntil = System.currentTimeMillis() + 10_000
                setNight(true)
                main.postDelayed({ Sys.nightTestUntil = 0L; setNight(false); Sys.applyNightDim(this); checkNight() }, 10_200)
            }, 300)
            SettingsActivity.RES_RECREATE -> recreate()
        }
    }

    /** Akku-Schutz: bei Hitze warnen und dunkler schalten (höchstens alle 30 Minuten). */
    private fun heatGuard() {
        if (!Sys.hot(this) || System.currentTimeMillis() - hotWarned < 30 * 60_000L) return
        hotWarned = System.currentTimeMillis()
        val t = Sys.power(this)?.temp
        Toast.makeText(this, "🌡 Tablet warm" + (t?.let { String.format(java.util.Locale.GERMANY, " (%.0f °C)", it) } ?: "") +
            " – Akku-Schutz: Charts aktualisieren langsamer", Toast.LENGTH_LONG).show()
        if (prefs.getBoolean("heatDim", true) && Sys.brightness(this) > 70) { Sys.setBrightness(this, 70); bright.progress = 70 }
    }

    /** Einbrenn-Schutz: Inhalt alle 5 Minuten um wenige Pixel verschieben. */
    private fun burnIn() {
        if (System.currentTimeMillis() - lastShift < 5 * 60_000L) return
        lastShift = System.currentTimeMillis()
        val on = prefs.getBoolean("burnIn", true)
        val r = java.util.Random()
        homeRoot.translationX = if (on) (r.nextInt(9) - 4) * resources.displayMetrics.density else 0f
        homeRoot.translationY = if (on) (r.nextInt(7) - 3) * resources.displayMetrics.density else 0f
        nightView.translationX = homeRoot.translationX * 3; nightView.translationY = homeRoot.translationY * 3
    }

    /** Uhr, BTC-Zeile und Nachtmodus nach den Einstellungen ausrichten. */
    private fun applyHomePrefs() {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        clock.textSize = prefs.getInt("clockSize", if (land) 60 else 64).toFloat()
        val f = if (prefs.getBoolean("clockSec", false)) "HH:mm:ss" else "HH:mm"
        clock.format24Hour = f; clock.format12Hour = f
        btc.visibility = if (prefs.getBoolean("homeBtc", true)) View.VISIBLE else View.GONE
        isNight = !nightWanted(); checkNight()
        checkPower()
    }

    // ---------- Daten ----------

    private fun loadBtc() {
        io.execute {
            try {
                val o = JSONObject(Net.get("https://api.binance.com/api/v3/ticker/24hr?symbol=BTCUSDT"))
                val p = o.getDouble("lastPrice")
                val ch = o.getDouble("priceChangePercent")
                main.post {
                    btc.text = "BTC  ${Ui.price(p)} $   ${Ui.pct(ch)}"
                    btc.setTextColor(if (ch >= 0) Ui.UP else Ui.DN)
                    nightBtc.text = "BTC ${Ui.price(p)}  ${Ui.pct(ch)}"
                    lockBtc.text = "BTC  ${Ui.price(p)} $   ${Ui.pct(ch)}"
                    lockBtc.setTextColor(if (ch >= 0) Ui.UP else Ui.DN)
                    if (lockView.visibility == View.VISIBLE) loadLock()
                }
            } catch (e: Exception) {
                main.post { btc.text = "BTC  – offline –"; btc.setTextColor(Ui.MUT) }
            }
        }
    }

    private fun loadMarket() {
        lastMarket = System.currentTimeMillis()
        io.execute {
            try {
                val f = Market.fng()
                main.post {
                    marketText = "🧭\nMarkt · F&G ${f.value}\n${f.label}"
                    marketTile?.let {
                        it.text = marketText
                        it.setTextColor(Market.fngColor(f.value))
                    }
                }
            } catch (e: Exception) { }
        }
    }

    override fun onResume() {
        super.onResume()
        Ui.immersive(this)
        buildTiles()
        applyHomePrefs()
        if (prefs.getBoolean("autoUpd", true) && System.currentTimeMillis() - lastUpdCheck > 10 * 60_000L) checkUpdate(false)
        main.removeCallbacks(poll); main.post(poll)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(poll)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }

    @Deprecated("Startbildschirm: Zurück macht nichts")
    override fun onBackPressed() { if (!resources.getBoolean(R.bool.is_tablet)) moveTaskToBack(true) /* Tablet: bleibt auf dem Startbildschirm */ }
}
