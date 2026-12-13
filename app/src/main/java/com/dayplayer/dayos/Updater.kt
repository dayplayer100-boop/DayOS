package com.dayplayer.dayos

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Updates aus GitHub: github.com/dayplayer100-boop/DayOS → Releases → DayOS.apk + version.txt */
object Updater {
    const val BASE = "https://github.com/dayplayer100-boop/DayOS/releases/latest/download/"
    private const val CH = "dayos_update"

    /** System-Meldung (erscheint auch außerhalb der App, in der Statusleiste). */
    fun notify(ctx: Context, title: String, text: String, ongoing: Boolean = false) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
                NotificationChannel(CH, "DayOS Updates", NotificationManager.IMPORTANCE_HIGH))
            @Suppress("DEPRECATION")
            val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else Notification.Builder(ctx)
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text).setOngoing(ongoing)
            nm.notify(42, b.build())
        } catch (e: Exception) { }
    }

    @Volatile private var lastCheck = 0L
    @Volatile private var checking = false

    /** Von jedem Bildschirm aufrufbar: höchstens alle 10 Min prüfen, bei neuer Version automatisch installieren. */
    fun autoCheck(a: Activity) {
        val p = a.getSharedPreferences("home", Context.MODE_PRIVATE)
        if (!p.getBoolean("autoUpd", true) || checking || System.currentTimeMillis() - lastCheck < 600_000L) return
        lastCheck = System.currentTimeMillis(); checking = true
        Thread {
            try {
                val latest = latestCode()
                if (latest != null && latest > currentCode(a) && p.getLong("askedVer", 0L) != latest) {
                    p.edit().putLong("askedVer", latest).apply()
                    a.runOnUiThread {
                        notify(a, "⬆ DayOS 1.${latest - 1000}", "Neue Version wird installiert …")
                        Thread {
                            try {
                                val f = download(a) {}
                                a.runOnUiThread { try { install(a, f) } catch (e: Exception) { notify(a, "Update fehlgeschlagen", e.message ?: "?") } }
                            } catch (e: Exception) { a.runOnUiThread { notify(a, "Update fehlgeschlagen", e.message ?: "?") } }
                        }.start()
                    }
                }
            } catch (e: Exception) { } finally { checking = false }
        }.start()
    }

    @Suppress("DEPRECATION")
    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    fun currentName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Neueste Versionsnummer bei GitHub (null = nicht erreichbar). */
    fun latestCode(): Long? = try { Net.get(BASE + "version.txt").trim().toLong() } catch (e: Exception) { null }

    /** APK herunterladen, Fortschritt 0–100. Folgt Weiterleitungen von GitHub. */
    fun download(ctx: Context, progress: (Int) -> Unit): File {
        var url = URL(BASE + ctx.getString(R.string.apk_name))
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000; c.readTimeout = 30000
            val code = c.responseCode
            if (code in 300..399 && hops < 5) {
                url = URL(url, c.getHeaderField("Location")); c.disconnect(); hops++; continue
            }
            if (code != 200) throw RuntimeException("HTTP $code")
            break
        }
        val total = c.contentLength.toLong()
        val f = File(ctx.cacheDir, "update.apk")
        c.inputStream.use { inp ->
            f.outputStream().use { out ->
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            }
        }
        c.disconnect()
        return f
    }

    /** Installation starten; Android fragt einmal „Installieren?“. */
    fun install(a: Activity, f: File) {
        // Handy: Android muss DayOS einmal erlauben, Apps zu installieren
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(a, "Bitte „Apps aus dieser Quelle zulassen“ einschalten und dann Update erneut tippen", Toast.LENGTH_LONG).show()
            a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + a.packageName)))
            throw RuntimeException("Installations-Erlaubnis fehlt")
        }
        val pi = a.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(a.packageName)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("dayos", 0, f.length()).use { out ->
                f.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val p = PendingIntent.getBroadcast(a, id, Intent(a, UpdateReceiver::class.java), flags)
            s.commit(p.intentSender)
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updater.notify(c, "DayOS-Update", "Zum Abschließen auf „Installieren“ tippen")
                @Suppress("DEPRECATION")
                val conf = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                conf?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (conf != null) c.startActivity(conf)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Updater.notify(c, "DayOS aktualisiert ✓", "Neustart …")
                val li = c.packageManager.getLaunchIntentForPackage(c.packageName)
                li?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                if (li != null) c.startActivity(li)
            }
            else -> {
                Toast.makeText(c, "Update fehlgeschlagen: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "?") + " – öffne Download im Browser", Toast.LENGTH_LONG).show()
                // Ausweg: APK direkt im Browser laden und von Hand installieren
                try { c.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Updater.BASE + c.getString(R.string.apk_name))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
            }
        }
    }
}

/** Fängt Abstürze ab und speichert sie, damit sie beim nächsten Start angezeigt werden. */
class App : Application() {
    companion object {
        @Volatile var lastTouch = System.currentTimeMillis()
        @Volatile var saverOpen = false
        var resumed: android.app.Activity? = null
        fun touched() { lastTouch = System.currentTimeMillis() }

        /** Darf der Bildschirmschoner jetzt laufen (Zeitfenster + Wochentage)? */
        fun saverAllowed(p: android.content.SharedPreferences): Boolean {
            val c = java.util.Calendar.getInstance()
            val days = p.getString("saverDays", "1111111") ?: "1111111"
            val di = (c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7       // Mo = 0 … So = 6
            if (days.getOrNull(di) == '0') return false
            if (p.getBoolean("saverAlways", true)) return true
            val h = c.get(java.util.Calendar.HOUR_OF_DAY)
            val f = p.getInt("saverFrom", 8); val t = p.getInt("saverTo", 22)
            return if (f <= t) h in f until t else h >= f || h < t
        }
    }

    /** Merkt jede Berührung, damit der Bildschirmschoner weiß, wie lange niemand getippt hat. */
    private class TouchSpy(val d: android.view.Window.Callback) : android.view.Window.Callback by d {
        override fun dispatchTouchEvent(e: android.view.MotionEvent?): Boolean { touched(); return d.dispatchTouchEvent(e) }
        override fun dispatchGenericMotionEvent(e: android.view.MotionEvent?): Boolean { touched(); return d.dispatchGenericMotionEvent(e) }
        /** Controller: A = Antippen (lange halten = langes Drücken), B = Zurück. */
        override fun dispatchKeyEvent(e: android.view.KeyEvent?): Boolean {
            touched()
            if (e != null) {
                val to = when (e.keyCode) {
                    android.view.KeyEvent.KEYCODE_BUTTON_A -> android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    android.view.KeyEvent.KEYCODE_BUTTON_B -> android.view.KeyEvent.KEYCODE_BACK
                    else -> 0
                }
                if (to != 0) return d.dispatchKeyEvent(android.view.KeyEvent(e.downTime, e.eventTime, e.action, to, e.repeatCount, e.metaState, e.deviceId, e.scanCode, e.flags, e.source))
            }
            return d.dispatchKeyEvent(e)
        }
    }

    /** Sichtbarer Fokus-Rahmen, sobald mit Controller/Tastatur gesteuert wird (nicht bei Touch). */
    private val ringed = java.util.WeakHashMap<android.view.View, Boolean>()
    private fun focusRing(a: android.app.Activity) {
        val dp = a.resources.displayMetrics.density
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            if (old != null && ringed.remove(old) != null) old.foreground = null
            if (new != null && !new.isInTouchMode && new !is android.widget.EditText && new.foreground == null) {
                new.foreground = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 14 * dp; setStroke((3 * dp).toInt(), Ui.ACC); setColor(0x22FFFFFF)
                }
                ringed[new] = true
            }
        }
    }

    private val idleH = android.os.Handler(android.os.Looper.getMainLooper())
    private val idle = object : Runnable {
        override fun run() {
            try { checkSaver() } catch (e: Exception) { }
            try {
                News.tick(this@App) { msg ->
                    resumed?.let { act -> Alarms.ring(act); android.widget.Toast.makeText(act, msg, android.widget.Toast.LENGTH_LONG).show(); Alarms.speak(act, msg) }
                }
            } catch (e: Exception) { }
            // Geräte-Sync: neuere Einstellungen von einem anderen Gerät übernehmen
            try {
                Sync.tick(this@App) {
                    val a = resumed
                    if (a is HomeActivity && System.currentTimeMillis() - lastTouch > 20_000) a.recreate()
                }
            } catch (e: Exception) { }
            // Abend/Nacht auch in Chart, Einstellungen usw. pünktlich umschalten
            try { resumed?.let { Sys.applyEvening(it) } } catch (e: Exception) { }
            idleH.postDelayed(this, 10_000)
        }
    }

    private fun checkSaver() {
        val p = getSharedPreferences("home", MODE_PRIVATE)
        if (!p.getBoolean("saverOn", resources.getBoolean(R.bool.is_tablet)) || saverOpen || Sys.nightNow) return
        val a = resumed ?: return
        if (a is ScreensaverActivity) return
        if (System.currentTimeMillis() - lastTouch < p.getInt("saverMin", 5) * 60_000L) return
        if (!saverAllowed(p)) return
        if (p.getBoolean("saverCharging", false) && Sys.power(this)?.plugged != true) return
        saverOpen = true
        a.startActivity(android.content.Intent(a, ScreensaverActivity::class.java))
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) {
                resumed = a; touched()
                val cb = a.window.callback
                if (cb != null && cb !is TouchSpy) { a.window.callback = TouchSpy(cb); try { focusRing(a) } catch (e: Exception) { } }
            }
            override fun onActivityPaused(a: android.app.Activity) { if (resumed === a) resumed = null }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        // Einmalig: neue Standards (Zonen-Score, SK geprüft, Liq-Heatmap Glut 15 % / 1,5×, OLED-Schwarz, Schoner = Chart)
        val hp = getSharedPreferences("home", MODE_PRIVATE)
        if (!hp.getBoolean("mig1229", false)) {
            getSharedPreferences("trading", MODE_PRIVATE).edit()
                .putBoolean("zones", true).putBoolean("sk", true).putBoolean("skGood", true).putBoolean("liq", true)
                .putInt("hpal", 1).putInt("hmin", 15).putInt("hgain", 15).putInt("chTheme", 1).apply()
            hp.edit().putString("saverScenes", "chart").putBoolean("mig1229", true).apply()
        }
        // Einheitlicher Chart-Look auf ALLEN Geräten ab diesem Update (Sync hält sie danach zusammen)
        if (!hp.getBoolean("migUni1", false)) {
            getSharedPreferences("trading", MODE_PRIVATE).edit()
                .putInt("chTheme", 1).putInt("chStyle", 0)
                .putBoolean("chGrid", true).putBoolean("chWm", true)
                .putBoolean("chCd", true).putBoolean("chOhlc", true)
                .putInt("hpal", 1).putInt("hmin", 15).putInt("hgain", 15)
                .apply()
            hp.edit().putBoolean("migUni1", true).apply()
        }
        Sync.init(this)
        idleH.postDelayed(idle, 10_000)
        Ui.ACC = getSharedPreferences("home", MODE_PRIVATE).getInt("accent", Ui.ACC)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date())
                File(filesDir, "crash.txt").writeText("DayOS ${Updater.currentName(this)} – $stamp\n$sw")
            } catch (x: Exception) { }
            prev?.uncaughtException(t, e)
        }
    }
}
