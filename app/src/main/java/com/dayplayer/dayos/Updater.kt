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
import android.os.Handler
import android.os.Looper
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

    /** System-Meldung (erscheint auch außerhalb der App, in der Statusleiste). Tippen öffnet DayOS mit dem Update-Fenster. */
    fun notify(ctx: Context, title: String, text: String, panel: Boolean = true, id: Int = 42) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CH, "DayOS Updates", NotificationManager.IMPORTANCE_HIGH))
            val open = Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("updates", panel)
            nm.notify(id, Notification.Builder(ctx, CH).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title).setContentText(text).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        } catch (e: Exception) { }
    }

    /** Ablauf hängt an der App, nicht an einem Bildschirm: Verlassen oder Drehen bricht nichts ab. READY = geladen, wartet auf „Installieren“. */
    enum class S { IDLE, LOAD, READY, INSTALL }
    private val main = Handler(Looper.getMainLooper())
    @Volatile var state = S.IDLE; private set
    @Volatile var pct = 0; private set
    /** Neueste Version bei GitHub, 0 = noch unbekannt. */
    @Volatile var latest = 0L; private set
    @Volatile var error = ""; private set
    @Volatile private var lastCheck = 0L
    @Volatile var checking = false; private set
    /** Offene Ansichten (Symbol, Fenster), die den Stand zeigen. Nur im Hauptthread. */
    val watchers = LinkedHashSet<() -> Unit>()
    private fun set(s: S, err: String = "") { main.post { state = s; error = err; watchers.toList().forEach { it() } } }
    private fun ping() { main.post { watchers.toList().forEach { it() } } }
    fun isNew(c: Context) = latest > currentCode(c)

    /** Neueste Version abfragen; auto = bei neuer Version einmal von selbst laden. */
    fun check(ctx: Context, auto: Boolean = false) {
        val c = ctx.applicationContext
        if (checking) return
        checking = true; lastCheck = System.currentTimeMillis(); ping()
        Thread {
            val l = latestCode(); checking = false
            if (l == null) { main.post { error = "GitHub nicht erreichbar"; ping() }; return@Thread }
            latest = l
            val have = l > currentCode(c) && apkCode(c) == l
            // Stand erst im Hauptthread lesen: inzwischen kann ein Download laufen
            main.post { if (state == S.IDLE && have) state = S.READY; error = ""; ping() }
            val p = c.getSharedPreferences("home", Context.MODE_PRIVATE)
            if (auto && l > currentCode(c) && p.getBoolean("autoUpd", true) && p.getLong("askedVer", 0L) != l) {
                p.edit().putLong("askedVer", l).apply(); main.post { start(c) }
            }
        }.start()
    }

    /** Von jedem Bildschirm aufrufbar: höchstens alle 10 Min prüfen. */
    fun autoCheck(a: Activity) { if (System.currentTimeMillis() - lastCheck > 600_000L) check(a, true) }

    /** Laden und installieren. Ist DayOS dann nicht im Vordergrund, wartet das Update auf den nächsten Tipp, statt die App zu beenden. */
    fun start(ctx: Context) {
        val c = ctx.applicationContext
        if (state == S.LOAD || state == S.INSTALL) return
        pct = 0; state = S.LOAD; set(S.LOAD)
        Thread {
            try {
                if (apkCode(c).let { it == 0L || it < latest }) {
                    download(c) { if (it != pct) { pct = it; ping() } }
                    if (apkCode(c) <= currentCode(c)) throw RuntimeException("Datei unvollständig – bitte nochmal versuchen")
                }
                main.post {
                    val a = App.resumed
                    if (a == null) { set(S.READY); notify(c, "⬆ DayOS-Update ist geladen", "Tippen zum Installieren") } else install(a)
                }
            } catch (e: Exception) { set(S.IDLE, "Laden fehlgeschlagen: ${e.message}") }
        }.start()
    }

    private fun apk(c: Context) = File(c.cacheDir, "update.apk")
    /** Version der geladenen Datei, 0 = keine oder beschädigt. */
    @Suppress("DEPRECATION")
    private fun apkCode(c: Context): Long = try {
        val f = apk(c)
        c.packageManager.getPackageArchiveInfo(f.path, 0)?.takeIf { f.exists() && it.packageName == c.packageName }?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() } ?: 0L
    } catch (e: Exception) { 0L }

    /** Rückmeldung von Android (siehe [UpdateReceiver]). */
    fun waiting() = set(S.READY)
    fun failed(msg: String) = set(S.READY, msg)

    @Suppress("DEPRECATION")
    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    fun currentName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Neueste Versionsnummer bei GitHub (null = nicht erreichbar). */
    fun latestCode(): Long? = try { Net.get(BASE + "version.txt").trim().toLong() } catch (e: Exception) { null }

    /** APK herunterladen, Fortschritt 0–100. Folgt Weiterleitungen von GitHub. */
    private fun download(ctx: Context, progress: (Int) -> Unit) {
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
        val f = File(ctx.cacheDir, "update.tmp")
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
        apk(ctx).delete()
        if (!f.renameTo(apk(ctx))) throw RuntimeException("Speicher voll?")
    }

    /** Installation starten; Android fragt einmal „Installieren?“. */
    private fun install(a: Activity) {
        val c = a.applicationContext
        // Handy: Android muss DayOS einmal erlauben, Apps zu installieren
        if (!a.packageManager.canRequestPackageInstalls()) {
            set(S.READY, "Erst „Apps aus dieser Quelle zulassen“ einschalten, dann hier auf Installieren tippen")
            try { a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + a.packageName))) } catch (e: Exception) { }
            return
        }
        state = S.INSTALL; set(S.INSTALL)
        Thread {
            try {
                val f = apk(c); val pi = c.packageManager.packageInstaller
                for (o in pi.mySessions) try { pi.abandonSession(o.sessionId) } catch (e: Exception) { }     // Reste abgebrochener Versuche
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(c.packageName)
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("dayos", 0, f.length()).use { out ->
                        f.inputStream().use { it.copyTo(out) }
                        s.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(PendingIntent.getBroadcast(c, id, Intent(c, UpdateReceiver::class.java).setPackage(c.packageName), flags).intentSender)
                }
            } catch (e: Exception) { failed("Installation fehlgeschlagen: ${e.message}") }
        }.start()
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updater.waiting()
                @Suppress("DEPRECATION")
                val conf = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                // Inzwischen aus der App gewechselt: Android verbietet dann das Fenster → Meldung zum Antippen
                if (App.resumed == null || conf == null) Updater.notify(c, "⬆ DayOS-Update ist geladen", "Tippen zum Installieren")
                else try { c.startActivity(conf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Updater.failed("Fenster ließ sich nicht öffnen: ${e.message}") }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Updater.notify(c, "DayOS ${Updater.currentName(c)} installiert ✓", "Tippen zum Öffnen")
                // Klappt nur, wenn Android es erlaubt (Tablet-Startbildschirm); sonst bleibt die Meldung
                val li = c.packageManager.getLaunchIntentForPackage(c.packageName)
                li?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                if (li != null) try { c.startActivity(li) } catch (e: Exception) { }
            }
            // Abgebrochen oder weggewischt: Update bleibt geladen, nichts weiter tun
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.waiting()
            else -> Updater.failed("Installation fehlgeschlagen: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "?"))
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
            // Demo-Trades, die Claude per Sprache in den Drive-Ordner gelegt hat
            try { Demo.voiceTick(this@App) { msg -> android.widget.Toast.makeText(this@App, "🎙 $msg", android.widget.Toast.LENGTH_LONG).show() } } catch (e: Exception) { }
            // Bot-Konten: Unterbrochenes fortsetzen, laufende Vorwärtstests nachrechnen und melden
            try { Bots.tick(this@App) } catch (e: Exception) { }
            // Geräte-Sync: neuere Einstellungen von einem anderen Gerät übernehmen
            try {
                Sync.tick(this@App) {
                    val a = resumed
                    // Neue Werte vom PC/anderen Gerät sichtbar machen – nicht mitten in einer Eingabe
                    val idle = System.currentTimeMillis() - lastTouch
                    if ((a is HomeActivity && idle > 5_000) || (a is TradingActivity && idle > 3_000)) a.recreate()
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
        Thread { try { Bots.open(this); Thread.sleep(5000); Bots.tick(this) } catch (e: Exception) { } }.start()   // gespeicherte Bot-Ergebnisse laden, Unterbrochenes erst fortsetzen, wenn Startbild und Chart stehen
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) {
                resumed = a; touched()
                val cb = a.window.callback
                if (cb != null && cb !is TouchSpy) a.window.callback = TouchSpy(cb)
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
        // Einmalig: neues Aussehen (Violett, neue Heatmap-Farben, 3 Tage) und Orderbuch entfernt. Nach Sync.init, damit die Änderung als neu gilt; eigene Farbwahl bleibt.
        if (!hp.getBoolean("mig190", false)) {
            val tp = getSharedPreferences("trading", MODE_PRIVATE); val e = tp.edit()
            if (tp.getInt("chTheme", 1) == 1) e.putInt("chTheme", 4); if (tp.getInt("hpal", 1) == 1) e.putInt("hpal", 0); if (tp.getInt("hwin", 24) == 24) e.putInt("hwin", 72)
            tp.getString("favs", null)?.let { f -> e.putString("favs", (listOf("anker", "liq", "liqlv", "welle") + f.split(",")).filter { it.isNotBlank() && it != "book" }.distinct().joinToString(",")) }
            e.apply(); hp.edit().putBoolean("mig190", true).apply()
        }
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
