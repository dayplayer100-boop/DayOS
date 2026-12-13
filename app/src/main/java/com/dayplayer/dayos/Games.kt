package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

/** Externe Spiele (nicht gebündelt): starten, sonst APK auswählen (z. B. aus Google Drive) und installieren. */
object Games {
    const val REQ_DICE = 4711
    private const val KEY = "dicePkg"
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(c: Context) = c.getSharedPreferences("home", Context.MODE_PRIVATE)

    /** Paketname: gemerkt (aus der APK gelesen) oder installierte App mit „Dice“ im Namen. */
    private fun dicePkg(c: Context): String? {
        val pm = c.packageManager
        prefs(c).getString(KEY, null)?.let { p -> if (pm.getLaunchIntentForPackage(p) != null) return p }
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(q, 0).firstOrNull {
            val l = it.loadLabel(pm).toString().lowercase()
            l.contains("dice") && l.contains("million")
        }?.activityInfo?.packageName?.also { prefs(c).edit().putString(KEY, it).apply() }
    }

    fun openDice(a: Activity) {
        val p = dicePkg(a)
        val li = p?.let { a.packageManager.getLaunchIntentForPackage(it) }
        if (li != null) { a.startActivity(li); return }
        AlertDialog.Builder(a, R.style.DayDialog)
            .setTitle("🎲 Dice a Million")
            .setMessage("Noch nicht installiert.\n\nAPK auswählen – im Auswahlfenster links „Drive“ öffnen und „Dice-A-Million…apk“ antippen. DayOS installiert sie dann.")
            .setPositiveButton("APK auswählen") { _, _ ->
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
                try { a.startActivityForResult(i, REQ_DICE) } catch (e: Exception) { Toast.makeText(a, "Keine Dateiauswahl verfügbar", Toast.LENGTH_LONG).show() }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    /** Ergebnis der Dateiauswahl: kopieren → Paketname lesen → installieren. */
    fun onPicked(a: Activity, uri: Uri?) {
        uri ?: return
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(a, "Bitte „Apps aus dieser Quelle zulassen“ einschalten und dann die Kachel erneut tippen", Toast.LENGTH_LONG).show()
            a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
            return
        }
        val app = a.applicationContext
        Toast.makeText(a, "🎲 Lade APK … (Fortschritt in der Benachrichtigung)", Toast.LENGTH_LONG).show()
        io.execute {
            val f = File(app.cacheDir, "game.apk")
            try {
                val size = app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
                } ?: -1L
                app.contentResolver.openInputStream(uri)!!.use { inp ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16); var done = 0L; var lastPct = -1
                        while (true) {
                            val r = inp.read(buf); if (r < 0) break
                            out.write(buf, 0, r); done += r
                            val pct = if (size > 0) (done * 100 / size).toInt() else -1
                            if (pct != lastPct && pct % 5 == 0) { lastPct = pct; Updater.notify(app, "🎲 Dice a Million", "Lade … $pct %", true) }
                        }
                    }
                }
                val info = app.packageManager.getPackageArchiveInfo(f.path, 0) ?: throw RuntimeException("Datei ist keine gültige APK")
                prefs(app).edit().putString(KEY, info.packageName).apply()
                Updater.notify(app, "🎲 Dice a Million", "Installiere …", true)
                val pi = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(info.packageName)
                params.setSize(f.length())
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    s.openWrite("game", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out, 1 shl 16) }; s.fsync(out) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val p = PendingIntent.getBroadcast(app, id, Intent(app, GameInstallReceiver::class.java).putExtra("pkg", info.packageName), flags)
                    s.commit(p.intentSender)
                }
            } catch (e: Exception) {
                Updater.notify(app, "🎲 Dice a Million", "Fehlgeschlagen: ${e.message}")
                main.post { Toast.makeText(app, "Installation fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show() }
            } finally { f.delete() }
        }
    }
}

class GameInstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updater.notify(c, "🎲 Dice a Million", "Zum Abschließen auf „Installieren“ tippen")
                @Suppress("DEPRECATION")
                val conf = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                conf?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (conf != null) c.startActivity(conf)
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Updater.notify(c, "🎲 Dice a Million ✓", "Installiert – Kachel antippen zum Spielen")
                i.getStringExtra("pkg")?.let { c.packageManager.getLaunchIntentForPackage(it) }?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); try { c.startActivity(it) } catch (e: Exception) { }
                }
            }
            else -> Updater.notify(c, "🎲 Dice a Million", "Installation fehlgeschlagen: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "?"))
        }
    }
}
