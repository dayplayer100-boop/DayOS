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
    private val miniIo = Executors.newSingleThreadExecutor()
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
    private var rotChip: TextView? = null
    /** Großer Bildschirm (kleinste Seite ≥ 720 dp) → großes Layout */
    private var big = false
    private var lastMarket = 0L
    private var isNight = false

    /** Eingebaute Kacheln: id → (Symbol, Name). Apps werden als "app:paket/klasse" gespeichert. */
    private val builtIn = linkedMapOf(
        "charts" to ("📈" to "Charts"),
        "demo" to ("🎮" to "Demo-\u200BTrading"),
        "bots" to ("🤖" to "Bots"),
        "vela" to ("📊" to "Vela"),
        "skbot" to ("🎯" to "SK-Bot"),
        "market" to ("🧭" to "Markt"),
        "morning" to ("☕" to "Morgen"),
        "journal" to ("📒" to "Journal"),
        "news" to ("📰" to "Termine & News"),
        "scanner" to ("🔍" to "Scanner"),
        "x" to ("𝕏" to "X-Posts"),
        "youtube" to ("▶" to "YouTube"),
        "sync" to ("🔄" to "Sync")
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
            checkAlarms(); SkBot.poll(this@HomeActivity)
            heatGuard(); burnIn()
            try { updDash() } catch (e: Exception) { }
            Updater.autoCheck(this@HomeActivity)
            main.postDelayed(this, 15_000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = getSharedPreferences("home", MODE_PRIVATE)
        systemMode()
        if (!Sys.canWrite(this)) Sys.setRotMode(this, prefs.getInt("rotMode", 0))
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        // Großer Bildschirm (z. B. 10-Zoll-Tablet): großer Chart, größere Karten und Kacheln
        big = minOf(resources.configuration.screenWidthDp, resources.configuration.screenHeightDp) >= 720
        val scrH = resources.configuration.screenHeightDp

        val frame = FrameLayout(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        // Leiste oben: Uhrzeit, Akku, Temperaturen + Helligkeit, Abendmodus, Einstellungen
        topBar = TopBar(this)
        // Handy hochkant: Helligkeit, Abend und Drehen in eine zweite Zeile, sonst rutschen Update und ⚙ aus dem Bild
        val bar2 = if (resources.configuration.screenWidthDp < 600) LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(4), dp(2)) } else null
        fun tool(v: View) { if (bar2 == null) topBar.addRight(v) else bar2.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) }) }
        tool(TextView(this).apply { text = "☀"; textSize = 18f; setTextColor(Ui.MUT) })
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
        if (bar2 == null) topBar.addRight(bright, dp(170)) else bar2.addView(bright, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        eveChip = TextView(this).apply {
            text = "🌆 Abend"; textSize = 14f; gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                prefs.edit().putBoolean("eveOn", !prefs.getBoolean("eveOn", false)).apply()
                updateEvening()
            }
        }
        tool(eveChip)
        updChip = TextView(this).apply {
            textSize = 14f; gravity = Gravity.CENTER; maxLines = 1; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            contentDescription = "Updates"
            setOnClickListener { Updates.open(this@HomeActivity) }
        }
        topBar.addRight(updChip!!)
        rotChip = TextView(this).apply {
            textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Ui.INK); background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                val next = (Sys.rotModeShown(this@HomeActivity) + 1) % 3
                Sys.setRotMode(this@HomeActivity, next)
                markRot()
                Toast.makeText(this@HomeActivity, when (next) {
                    0 -> "Bildschirm dreht sich automatisch"; 1 -> "Fest im Hochformat"; else -> "Fest im Querformat"
                }, Toast.LENGTH_SHORT).show()
            }
        }
        tool(rotChip!!)
        markRot()
        topBar.addRight(TextView(this).apply {
            text = "⚙"; textSize = 22f; setTextColor(Ui.MUT)
            setPadding(dp(10), 0, dp(6), 0)
            setOnClickListener { settings() }
        })
        root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (bar2 != null) root.addView(bar2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        clock = TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"
            textSize = if (land) 52f else 60f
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
            setPadding(0, dp(4), 0, dp(4))
        }
        if (big && !land) {
            // Großes Hochformat: Uhr links, Preis rechts – darunter ein großer Chart über die volle Breite
            btc.textSize = 26f
            date.textSize = 18f
            val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(clockRow()); left.addView(date)
            head.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            btc.gravity = Gravity.END
            head.addView(btc)
            root.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            root.addView(buildMiniChart(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp((scrH * 0.40f).toInt()))
                .apply { bottomMargin = dp(10) })
        } else {
            if (big) { btc.textSize = 24f; date.textSize = 18f }
            val narrowP = resources.configuration.smallestScreenWidthDp < 600 && !land
            val topRow = LinearLayout(this).apply { orientation = if (narrowP) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            left.addView(clockRow()); left.addView(date); left.addView(btc)
            val chartH = if (big) (scrH * 0.45f).toInt() else if (land) 175 else 190
            topRow.addView(left, if (narrowP) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (big) 0.30f else 0.42f))
            topRow.addView(buildMiniChart(), if (narrowP) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170))
                else LinearLayout.LayoutParams(0, dp(chartH), if (big) 0.70f else 0.58f))
            root.addView(topRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        buildDash(root)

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
        maybeAskSync()
        syncFromIntent(intent)
        if (b == null) updatesFromIntent(intent)
    }

    /** Aus der Update-Meldung geöffnet → Update-Fenster zeigen (einmal, nicht nochmal nach Drehen). */
    private fun updatesFromIntent(i: Intent?) {
        if (i?.getBooleanExtra("updates", false) != true) return
        i.removeExtra("updates"); main.post { if (!isFinishing) Updates.open(this) }
    }

    /** Sync-Kachel: Gruppe erstellen / beitreten / Code zeigen. */
    private fun showSyncDialog() {
        val code = Sync.code(this)
        val b = AlertDialog.Builder(this, R.style.DayDialog).setTitle("🔄 Geräte-Sync")
        if (code.isEmpty()) {
            b.setItems(arrayOf("📷 QR vom PC scannen", "Gruppe erstellen", "Code eingeben")) { _, w ->
                when (w) { 0 -> startQrScan(); 1 -> createSyncGroup(); 2 -> askSyncCode() }
            }.setNegativeButton("Abbrechen", null)
            b.show(); return
        } else {
            b.setMessage("Verbunden.\n\nSync-Code:\n$code\n\nGib ihn auf weiteren Geräten ein.")
                .setPositiveButton("An alle senden") { _, _ -> Sync.pushAll(this) { r -> Toast.makeText(this, if (r) "✓ An alle gesendet" else "✗ ${Sync.lastErr(this)}", Toast.LENGTH_LONG).show() } }
                .setNeutralButton("Trennen") { _, _ -> Sync.leave(this); Toast.makeText(this, "Sync getrennt", Toast.LENGTH_SHORT).show() }
                .setNegativeButton("Schließen", null)
        }
        b.show()
    }

    private fun startQrScan() {
        val ig = com.google.zxing.integration.android.IntentIntegrator(this)
        ig.setDesiredBarcodeFormats(com.google.zxing.integration.android.IntentIntegrator.QR_CODE)
        ig.setPrompt("QR-Code im PC-Terminal scannen")
        ig.setBeepEnabled(false); ig.setOrientationLocked(false)
        ig.initiateScan()
    }

    private fun createSyncGroup() {
        Sync.create(this) { c ->
            if (c == null) Toast.makeText(this, "Fehler: ${Sync.lastErr(this)}", Toast.LENGTH_LONG).show()
            else AlertDialog.Builder(this, R.style.DayDialog).setTitle("Sync-Code")
                .setMessage("Gib diesen Code auf deinen anderen Geräten ein – oder scanne den QR im PC-Terminal:\n\n$c")
                .setPositiveButton("OK", null).show()
        }
    }

    private fun askSyncCode() {
        val inp = android.widget.EditText(this).apply { hint = "Sync-Code"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT) }
        AlertDialog.Builder(this, R.style.DayDialog).setTitle("Sync-Code eingeben").setView(inp)
            .setPositiveButton("Verbinden") { _, _ ->
                val t = inp.text.toString().trim()
                if (t.isNotEmpty()) Sync.join(this, t) { n -> Toast.makeText(this, if (n >= 0) "✓ Verbunden" else "✗ ${Sync.lastErr(this)}", Toast.LENGTH_LONG).show() }
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Einmalig (z. B. direkt nach einem Update): Geräte-Sync anbieten, wenn noch nicht eingerichtet. */
    private fun maybeAskSync() {
        if (Sync.code(this).isNotEmpty() || prefs.getBoolean("migSyncAsk", false)) return
        prefs.edit().putBoolean("migSyncAsk", true).apply()
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("🔄 Geräte verbinden?")
            .setMessage("Damit alle deine Geräte dieselben Einstellungen, Zeichnungen und Alarme haben.\n\nAuf dem ERSTEN Gerät eine Gruppe erstellen, auf den anderen den angezeigten Code eingeben.")
            .setPositiveButton("Gruppe erstellen") { _, _ ->
                Sync.create(this) { code ->
                    if (code == null) Toast.makeText(this, "Sync fehlgeschlagen: ${Sync.lastErr(this)}", Toast.LENGTH_LONG).show()
                    else AlertDialog.Builder(this, R.style.DayDialog).setTitle("Sync-Code")
                        .setMessage("Gib diesen Code auf deinen anderen Geräten ein:\n\n$code")
                        .setPositiveButton("OK", null).show()
                }
            }
            .setNeutralButton("Code eingeben") { _, _ ->
                val inp = android.widget.EditText(this).apply { hint = "Sync-Code"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT) }
                AlertDialog.Builder(this, R.style.DayDialog).setTitle("Sync-Code eingeben").setView(inp)
                    .setPositiveButton("Verbinden") { _, _ ->
                        val t = inp.text.toString().trim()
                        if (t.isNotEmpty()) Sync.join(this, t) { n ->
                            Toast.makeText(this, if (n >= 0) "✓ Verbunden" else "✗ ${Sync.lastErr(this)}", Toast.LENGTH_LONG).show()
                        }
                    }.setNegativeButton("Abbrechen", null).show()
            }
            .setNegativeButton("Später", null).show()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        updatesFromIntent(i)
        syncFromIntent(i)
    }

    /** Sync-Code per Startbefehl (z. B. adb … --es syncCode X): Gruppe beitreten. */
    private fun syncFromIntent(i: Intent?) {
        val code = i?.getStringExtra("syncCode")?.trim()
        if (code.isNullOrEmpty() || code == Sync.code(this)) return
        Sync.join(this, code) { n ->
            Toast.makeText(this, if (n >= 0) "🔄 Sync verbunden – $n Einstellungen übernommen" else "Sync fehlgeschlagen: " + Sync.lastErr(this), Toast.LENGTH_LONG).show()
            if (n >= 0) recreate()
        }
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

    /** Dreh-Knopf oben beschriften: ⟳ automatisch, ▯ Hochformat, ▭ Querformat. */
    private fun markRot() {
        val m = Sys.rotModeShown(this)
        val wide = resources.configuration.screenWidthDp >= 700
        rotChip?.text = when (m) {
            0 -> if (wide) "⟳ Auto" else "⟳"
            1 -> if (wide) "▯ Hoch" else "▯"
            else -> if (wide) "▭ Quer" else "▭"
        }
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

    // ---------- Dashboard auf der Startseite ----------

    private var dashRow: LinearLayout? = null
    private var dashBtcLine: LineView? = null
    private var dashBtcTv: TextView? = null
    private var dashTrendTv: TextView? = null
    private var dashEvTv: TextView? = null
    private var dashJnTv: TextView? = null
    private var dashSessTv: TextView? = null
    private var dashAt = 0L

    /** Kartentext, der automatisch kleiner wird, damit nichts abgeschnitten ist. */
    private fun dashBody(c: LinearLayout, maxSp: Int, bold: Boolean = false): TextView {
        val t = TextView(this).apply {
            setTextColor(Ui.INK); if (bold) typeface = Typeface.DEFAULT_BOLD
            setAutoSizeTextTypeUniformWithConfiguration(7, maxSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        c.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return t
    }

    private fun dashCard(title: String, click: (() -> Unit)?): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.tile(dpf(14f))
        setPadding(dp(12), dp(8), dp(12), dp(8))
        addView(TextView(this@HomeActivity).apply { text = title; textSize = if (big) 14f else 12f; setTextColor(Ui.MUT) })
        if (click != null) setOnClickListener { click() }
    }

    private var dashFngTv: TextView? = null
    private var miniChart: ChartView? = null
    private var miniInfo: TextView? = null
    private var miniAt = 0L

    /** BTC-Mini-Chart rechts neben der Uhr, Zeiteinheit oben wählbar. */
    /** Runde Uhr links neben der Digitaluhr. */
    private fun clockRow(): View {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.CENTER_HORIZONTAL }
        val sz = dp(if (resources.configuration.smallestScreenWidthDp >= 600) 96 else 72)
        row.addView(ClockView(this), LinearLayout.LayoutParams(sz, sz).apply { rightMargin = dp(12) })
        row.addView(clock)
        return row
    }

    private fun buildMiniChart(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.tile(dpf(16f)); setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        miniInfo = TextView(this).apply { textSize = if (big) 16f else 13f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD; text = "BTC" }
        head.addView(miniInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tfs = listOf("15m", "1h", "4h", "1T")
        val chips = ArrayList<TextView>()
        fun mark() { val cur = prefs.getString("homeTf", "1h"); chips.forEachIndexed { i, c -> val on = tfs[i] == cur
            c.setTextColor(if (on) Ui.BG else Ui.INK); c.background = Ui.bg(if (on) Ui.ACC else 0, dpf(7f), if (on) Ui.ACC else Ui.LINE, 1) } }
        for (t in tfs) {
            val c = TextView(this).apply { text = t; textSize = if (big) 14f else 11.5f; gravity = Gravity.CENTER; setPadding(dp(if (big) 10 else 7), dp(if (big) 4 else 2), dp(if (big) 10 else 7), dp(if (big) 4 else 2))
                setOnClickListener { prefs.edit().putString("homeTf", t).apply(); mark(); miniAt = 0L; loadMini() } }
            chips.add(c); head.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4) })
        }
        mark()
        box.addView(head)
        val ch = ChartView(this).apply { compact = true; showVol = big; showEma = true }
        miniChart = ch
        box.addView(ch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return box
    }

    private fun loadMini() {
        if (System.currentTimeMillis() - miniAt < 60_000) return
        miniAt = System.currentTimeMillis()
        val tf = prefs.getString("homeTf", "1h") ?: "1h"; val dir = java.io.File(cacheDir, "chart")
        if (miniChart?.tag != tf) { miniChart?.tag = tf; ChartCache.get(dir, "mini|$tf")?.let { miniChart?.set(it, tf == "1T", true) } }
        miniIo.execute {
            val cs = try { Api.klinesEx("Binance", "BTC", tf, if (big) 160 else 120) } catch (e: Exception) { emptyList() }
            main.post {
                if (cs.size > 2 && tf == (prefs.getString("homeTf", "1h") ?: "1h")) {
                    ChartCache.put(dir, "mini|$tf", cs)
                    miniChart?.set(cs, tf == "1T", true)
                    val ch = (cs.last().c - cs.first().c) / cs.first().c * 100
                    miniInfo?.text = "BTC · $tf   " + Ui.pct(ch) + " im Bild"
                    miniInfo?.setTextColor(if (ch >= 0) Ui.UP else Ui.DN)
                }
            }
        }
    }

    private fun buildDash(root: LinearLayout) {
        val row = LinearLayout(this)
        val small = resources.configuration.smallestScreenWidthDp < 600
        fun add(v: View) = row.addView(v, LinearLayout.LayoutParams(0, dp(if (big) 104 else if (small) 74 else 80), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        val txt = if (big) 17 else 13
        val cards = LinkedHashMap<String, View>()
        val c2 = dashCard("🧭 Trend BTC") { openBuiltIn("chart") }
        dashTrendTv = dashBody(c2, txt); cards["trend"] = c2
        val c6 = dashCard("😨 Angst & Gier") { openBuiltIn("market") }
        dashFngTv = dashBody(c6, if (big) 24 else 18, true); cards["fng"] = c6
        val c3 = dashCard("📅 Termin") { startActivity(Intent(this, NewsActivity::class.java)) }
        dashEvTv = dashBody(c3, txt); cards["ev"] = c3
        val c4 = dashCard("📒 Journal") { startActivity(Intent(this, JournalActivity::class.java)) }
        dashJnTv = dashBody(c4, txt); cards["jn"] = c4
        if (!small || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            val c5 = dashCard("🌍 Sitzung") { SessionSheet.open(this) }
            dashSessTv = dashBody(c5, txt); cards["sess"] = c5
        }
        // Anordnung: gespeicherte Reihenfolge, lange drücken + ziehen zum Umsortieren
        val order = (prefs.getString("dashOrder", "") ?: "").split("|").filter { it in cards }
        for (k in order + cards.keys.filter { it !in order }) {
            val v = cards[k]!!; v.tag = k; add(v)
            v.setOnLongClickListener { it.startDragAndDrop(null, View.DragShadowBuilder(it), it, 0); true }
            v.setOnDragListener { tv, e ->
                val src = e.localState as? View
                if (src == null || src.parent !== row) return@setOnDragListener false
                when (e.action) {
                    android.view.DragEvent.ACTION_DRAG_ENTERED -> tv.alpha = 0.5f
                    android.view.DragEvent.ACTION_DRAG_EXITED, android.view.DragEvent.ACTION_DRAG_ENDED -> tv.alpha = 1f
                    android.view.DragEvent.ACTION_DROP -> {
                        tv.alpha = 1f
                        if (src !== tv) {
                            val lp = src.layoutParams; val to = row.indexOfChild(tv)
                            row.removeView(src); row.addView(src, to, lp)
                            prefs.edit().putString("dashOrder", (0 until row.childCount).joinToString("|") { row.getChildAt(it).tag.toString() }).apply()
                        }
                    }
                }
                true
            }
        }
        row.tag = "dashBox"
        root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        dashRow = row
        row.visibility = if (prefs.getBoolean("dash", true)) View.VISIBLE else View.GONE
    }

    private fun updDash() {
        if (dashRow == null || !prefs.getBoolean("dash", true)) return
        // schnell: Sitzung, Journal, Termin
        TimeCheck.run()
        dashSessTv?.text = Sessions.badge().first
        val j = Journal.load(this).filter { !it.demo }
        val done = j.filter { it.status == 1 || it.status == -1 || it.status == 2 }
        val w = done.count { it.status == 1 }; val l = done.count { it.status == -1 }
        dashJnTv?.text = if (j.isEmpty()) "Noch keine Trades" else
            "${j.size} Trades · " + (if (w + l > 0) "${w * 100 / (w + l)} % Treffer" else "–") + "\n" +
            String.format(java.util.Locale.GERMANY, "%+.1f R", done.sumOf { it.r }) + " · ${j.count { it.status == 0 }} offen"
        val now = System.currentTimeMillis()
        val ev = News.events.firstOrNull { it.t > now && it.impact == "High" && it.country == "USD" }
        dashEvTv?.text = if (ev == null) (if (News.evAt == 0L) "Lade …" else "Keine wichtigen US-Termine") else {
            val m = (ev.t - now) / 60_000
            (if (m >= 1440) "in ${m / 1440} T ${m % 1440 / 60} h" else if (m >= 60) "in ${m / 60} h ${m % 60} Min" else "in $m Min") + "\n" + ev.title
        }
        if (News.evAt == 0L) { News.evAt = 1L; io.execute { try { News.loadEvents() } catch (e: Exception) { News.evAt = 0L } } }
        loadMini()
        // langsam: Trend und Angst & Gier (alle 5 Minuten)
        if (now - dashAt < 300_000) return
        dashAt = now
        io.execute {
            val k = emptyList<Candle>()
            val fng = try { Market.fng() } catch (e: Exception) { null }
            val tr = ArrayList<Pair<String, Int>>()
            for (t in listOf("15m", "1h", "4h", "1T", "1W")) try {
                val cs = Api.klinesEx("Binance", "BTC", t, 120).map { it.c }.toDoubleArray()
                val e20 = Ind.ema(cs, 20); val e50 = Ind.ema(cs, 50); val n = cs.size - 1
                tr.add(t to if (e20[n] > e50[n] && cs[n] > e50[n]) 1 else if (e20[n] < e50[n] && cs[n] < e50[n]) -1 else 0)
            } catch (e: Exception) { }
            main.post {
                fng?.let { f -> dashFngTv?.text = "${f.value}\n${f.label}"; dashFngTv?.setTextColor(Market.fngColor(f.value)) }
                if (k.size > 2) {
                    dashBtcLine?.values = k.map { it.c }
                    dashBtcLine?.color = if (k.last().c >= k.first().c) Ui.UP else Ui.DN
                    val ch = (k.last().c - k.first().c) / k.first().c * 100
                    dashBtcTv?.text = Ui.price(k.last().c) + "  " + Ui.pct(ch)
                    dashBtcTv?.setTextColor(if (ch >= 0) Ui.UP else Ui.DN)
                }
                if (tr.isNotEmpty()) {
                    val sb = android.text.SpannableStringBuilder()
                    for ((t, d) in tr) {
                        val st = sb.length
                        if (t == "1T") sb.append("\n")
                        sb.append(t).append(if (d > 0) "▲ " else if (d < 0) "▼ " else "■ ")
                        sb.setSpan(android.text.style.ForegroundColorSpan(if (d > 0) Ui.UP else if (d < 0) Ui.DN else Ui.MUT), st, sb.length, 0)
                    }
                    val s = tr.sumOf { it.second }
                    sb.append("· ").append(when { s >= 3 -> "Long"; s <= -3 -> "Short"; else -> "gemischt" })
                    dashTrendTv?.text = sb
                }
            }
        }
    }

    // ---------- Kacheln ----------

    private fun tileIds(): MutableList<String> {
        val s = prefs.getString("tiles", null) ?: return builtIn.keys.toMutableList()
        // alte Kachel "Trading" heißt jetzt "Einzel-Chart"
        val l = s.split("|").filter { it.isNotBlank() && it != "dice" }.map { if (it == "trading") "chart" else it }.distinct().toMutableList()
        if (!prefs.getBoolean("seenSplit", false)) {
            if ("split" !in l) l.add(minOf(1, l.size), "split")
            prefs.edit().putBoolean("seenSplit", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenCharts", false)) {
            val pos = l.indexOfFirst { it == "chart" || it == "split" || it == "multi" }.let { if (it < 0) 0 else it }
            l.removeAll { it == "chart" || it == "split" || it == "multi" || it == "console" }
            if ("charts" !in l) l.add(minOf(pos, l.size), "charts")
            prefs.edit().putBoolean("seenCharts", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenX", false)) {
            if ("x" !in l) l.add(minOf(4, l.size), "x")
            prefs.edit().putBoolean("seenX", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenScan", false)) {
            if ("scanner" !in l) l.add(minOf(3, l.size), "scanner")
            prefs.edit().putBoolean("seenScan", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenJN", false)) {
            for (id in listOf("journal", "news")) if (id !in l) l.add(minOf(2, l.size), id)
            prefs.edit().putBoolean("seenJN", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenMorning", false)) {
            if ("morning" !in l) l.add(0, "morning")
            prefs.edit().putBoolean("seenMorning", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenSync", false)) {
            if ("sync" !in l) l.add(l.size, "sync")
            prefs.edit().putBoolean("seenSync", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenDemo", false)) {
            if ("demo" !in l) l.add(minOf(l.indexOf("charts") + 1, l.size), "demo")
            prefs.edit().putBoolean("seenDemo", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenBots", false)) {
            if ("bots" !in l) l.add(minOf(l.indexOf("demo") + 1, l.size), "bots")
            prefs.edit().putBoolean("seenBots", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenVela", false)) {
            if ("vela" !in l) l.add(minOf(l.indexOf("bots") + 1, l.size), "vela")
            prefs.edit().putBoolean("seenVela", true).putString("tiles", l.joinToString("|")).apply()
        }
        if (!prefs.getBoolean("seenSkBot", false)) {
            if ("skbot" !in l) l.add(minOf(l.indexOf("vela") + 1, l.size), "skbot")
            prefs.edit().putBoolean("seenSkBot", true).putString("tiles", l.joinToString("|")).apply()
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
        val h = dp(prefs.getInt("tileH2", if (big) (if (land) 84 else 96) else if (land) 62 else 72))
        val cols = prefs.getInt("cols", 0)
        grid.columnCount = if (cols > 0) cols else if (land) 6 else 4
        val ids = tileIds()
        for (id in ids + listOf("+")) {
            val t = TextView(this).apply {
                textSize = if (big) 16f else 13.5f
                gravity = Gravity.CENTER
                setTextColor(Ui.INK)
                background = Ui.tile(dpf(16f))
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
                    dragTile(t, id, name)
                    if (id == "market") { marketTile = t; if (marketText.isNotEmpty()) t.text = marketText }
                }
                else -> {
                    val cn = appComponent(id) ?: continue
                    val ai = try { packageManager.getActivityInfo(cn, 0) } catch (e: Exception) { null } ?: continue
                    val name = ai.loadLabel(packageManager).toString()
                    t.text = name
                    t.maxLines = 2
                    val ic: Drawable = ai.loadIcon(packageManager)
                    ic.setBounds(0, 0, dp(26), dp(26))
                    t.setCompoundDrawables(null, ic, null, null)
                    t.compoundDrawablePadding = dp(4)
                    t.setOnClickListener { launch(cn) }
                    dragTile(t, id, name)
                }
            }
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply { width = 0; height = h; setMargins(dp(5), dp(5), dp(5), dp(5)) }
            grid.addView(t, lp)
        }
        grid.post {
            val avail = (grid.parent as? View)?.height ?: return@post
            val rows = (grid.childCount + grid.columnCount - 1) / grid.columnCount
            if (rows <= 0 || avail <= 0) return@post
            val fit = avail / rows - dp(10)
            // zu wenig Platz: Kacheln kleiner; viel Platz frei: Kacheln wachsen mit (höchstens 1,8-fach)
            val target = when {
                fit in dp(36) until h -> fit
                fit > h -> minOf(fit, (h * 1.8f).toInt())
                else -> -1
            }
            if (target > 0 && target != h) for (i in 0 until grid.childCount) {
                val c = grid.getChildAt(i); val p = c.layoutParams; p.height = target; c.layoutParams = p
                (c as? TextView)?.textSize = when {
                    target < dp(50) -> 12f
                    big && target > dp(120) -> 19f
                    big -> 16f
                    target > dp(100) -> 15f
                    else -> 13.5f
                }
            }
        }
    }

    /** Anordnung: Kachel lange drücken und auf eine andere ziehen = verschieben; auf sich selbst loslassen = Menü. */
    private fun dragTile(t: View, id: String, name: String) {
        t.setOnLongClickListener { it.startDragAndDrop(null, View.DragShadowBuilder(it), id, 0); true }
        t.setOnDragListener { v, e ->
            val src = e.localState as? String ?: return@setOnDragListener false
            when (e.action) {
                android.view.DragEvent.ACTION_DRAG_ENTERED -> v.alpha = 0.5f
                android.view.DragEvent.ACTION_DRAG_EXITED, android.view.DragEvent.ACTION_DRAG_ENDED -> v.alpha = 1f
                android.view.DragEvent.ACTION_DROP -> {
                    v.alpha = 1f
                    if (src == id) tileMenu(id, name)
                    else { val l = tileIds(); val to = l.indexOf(id); if (to >= 0 && l.remove(src)) { l.add(to, src); saveTiles(l) } }
                }
            }
            true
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

    /** Kachel „Charts“: Einzel-Chart, Geteilt oder Multi-Chart wählen. */
    private fun pickChart() {
        Sheet.open(this, "📈 Charts", side = false, widthDp = 420) { p, d ->
            for ((ic, name, act) in listOf(
                Triple("📈", "Einzel-Chart\nein Coin, alle Werkzeuge") { startActivity(Intent(this, TradingActivity::class.java)) },
                Triple("◫", "Geteilt\nzwei Ansichten nebeneinander") { startActivity(Intent(this, SplitActivity::class.java)) },
                Triple("▦", "Multi-Chart\nvier Zeiteinheiten auf einen Blick") { startActivity(Intent(this, MultiChartActivity::class.java)) })) {
                p.addView(TextView(this).apply {
                    text = "$ic   $name"; textSize = 16f; setTextColor(Ui.INK); setPadding(dp(16), dp(14), dp(16), dp(14))
                    background = Ui.bg(0x33000000, dpf(12f), Ui.LINE)
                    setOnClickListener { d.dismiss(); act() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            }
        }
    }

    private fun openBuiltIn(id: String) {
        when (id) {
            "charts" -> pickChart()
            "demo" -> Demo.menu(this)
            "bots" -> startActivity(Intent(this, BotsActivity::class.java))
            "chart" -> startActivity(Intent(this, TradingActivity::class.java))
            "split" -> startActivity(Intent(this, SplitActivity::class.java))
            "multi" -> startActivity(Intent(this, MultiChartActivity::class.java))
            "vela" -> Vela.open(this)
            "skbot" -> startActivity(Intent(this, SkBotActivity::class.java))
            "market" -> startActivity(Intent(this, MarketActivity::class.java))
            "morning" -> startActivity(Intent(this, MorningActivity::class.java))
            "journal" -> startActivity(Intent(this, JournalActivity::class.java))
            "news" -> startActivity(Intent(this, NewsActivity::class.java))
            "scanner" -> startActivity(Intent(this, ScannerActivity::class.java))
            "x" -> startActivity(Intent(this, XActivity::class.java))
            "sync" -> showSyncDialog()
            "console" -> startConsole()
            "youtube" -> {
                val i = packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                if (i != null) startActivity(i) else Toast.makeText(this, "YouTube ist nicht installiert", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun launch(cn: ComponentName) {
        val k = "use:" + cn.flattenToString()
        prefs.edit().putInt(k, prefs.getInt(k, 0) + 1).apply()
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
        val sort = prefs.getInt("appSort", 0)   // 0 A–Z · 1 meistgenutzt · 2 neueste zuerst
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val entries = ArrayList<Pair<String, String>>()   // (Anzeige, id)
        for ((id, v) in builtIn) if (id !in ids) entries.add("DayOS: ${v.second}" to id)
        packageManager.queryIntentActivities(q, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { it.loadLabel(packageManager).toString() to "app:" + ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString() }
            .sortedBy { it.first.lowercase() }
            .let { l -> when (sort) {
                1 -> l.sortedByDescending { prefs.getInt("use:" + it.second.removePrefix("app:"), 0) }
                2 -> l.sortedByDescending { e -> appComponent(e.second)?.let { try { packageManager.getPackageInfo(it.packageName, 0).firstInstallTime } catch (x: Exception) { 0L } } ?: 0L }
                else -> l
            } }
            .forEach { entries.add(it) }
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Apps")
            .setNeutralButton("Sortierung: " + arrayOf("A–Z", "meistgenutzt", "neueste")[sort.coerceIn(0, 2)]) { _, _ ->
                prefs.edit().putInt("appSort", (sort + 1) % 3).apply(); showApps()
            }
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

    /** ⬆-Symbol oben: grün = aktuell, rot = neue Version, orange = läuft gerade, grau = noch nicht geprüft. */
    private val updWatch: () -> Unit = {
        val new = Updater.isNew(this); val st = Updater.state
        updChip?.apply {
            text = when { st == Updater.S.LOAD -> "⬆ ${Updater.pct} %"; st == Updater.S.INSTALL -> "⬆ …"; new -> "⬆ Update"; Updater.latest > 0 -> "✓"; else -> "⬆" }
            val col = when { st == Updater.S.LOAD || st == Updater.S.INSTALL -> Ui.ACC; new -> Ui.DN; Updater.latest > 0 -> Ui.UP; else -> null }
            setTextColor(if (col != null) Ui.BG else Ui.MUT)
            background = Ui.bg(col ?: Ui.BG, dpf(8f), col ?: Ui.LINE)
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
                val prices = Api.tickers(cs, "price").associate { it.getString("symbol").removeSuffix("USDT") to it.getDouble("price") }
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
        val qr = com.google.zxing.integration.android.IntentIntegrator.parseActivityResult(req, res, data)
        if (qr != null) {
            val txt = qr.contents
            if (!txt.isNullOrBlank()) {
                val c = txt.trim().removePrefix("dayos:").trim()
                Sync.join(this, c) { n -> Toast.makeText(this, if (n >= 0) "✓ Verbunden" else "✗ ${Sync.lastErr(this)}", Toast.LENGTH_LONG).show() }
            }
            return
        }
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
        clock.textSize = prefs.getInt("clockSize", if (big) (if (land) 76 else 84) else if (land) 60 else 64).toFloat()
        val f = if (prefs.getBoolean("clockSec", false)) "HH:mm:ss" else "HH:mm"
        clock.format24Hour = f; clock.format12Hour = f
        btc.visibility = if (prefs.getBoolean("homeBtc", true)) View.VISIBLE else View.GONE
        homeRoot.findViewWithTag<View>("dashBox")?.visibility = if (prefs.getBoolean("dash", true)) View.VISIBLE else View.GONE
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
        KeepAlive.start(this)
        Ui.immersive(this)
        buildTiles()
        applyHomePrefs()
        Updater.watchers.add(updWatch); updWatch(); Updater.autoCheck(this)
        main.removeCallbacks(poll); main.post(poll)
    }

    override fun onPause() {
        super.onPause()
        Updater.watchers.remove(updWatch)
        main.removeCallbacks(poll)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Ui.immersive(this)
    }

    @Deprecated("Startbildschirm: Zurück macht nichts")
    override fun onBackPressed() { if (!resources.getBoolean(R.bool.is_tablet)) moveTaskToBack(true) /* Tablet: bleibt auf dem Startbildschirm */ }
}
