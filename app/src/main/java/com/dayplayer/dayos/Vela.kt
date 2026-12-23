package com.dayplayer.dayos

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Vela by LuxAlgo: installierte Vela-App öffnen, sonst die Webseite direkt in DayOS (Anmeldung bleibt gespeichert). */
object Vela {
    const val URL = "https://vela.luxalgo.com/chart"
    private const val PKG = "com.luxalgo.vela"
    fun open(a: Activity) {
        val app = a.packageManager.getLaunchIntentForPackage(PKG)
        try { a.startActivity(app ?: Intent(a, VelaActivity::class.java)) } catch (e: Exception) { a.startActivity(Intent(a, VelaActivity::class.java)) }
    }
}

class VelaActivity : Activity() {
    private lateinit var holder: FrameLayout
    private lateinit var status: TextView
    /** Hauptseite unten, darüber evtl. ein Anmelde-Fenster (Google, Apple …). */
    private val views = ArrayList<WebView>()
    private var pick: ValueCallback<Array<Uri>>? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        holder = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        status = TextView(this).apply { textSize = 13f; setTextColor(Ui.MUT); setPadding(dp(12), dp(6), dp(12), dp(6)); visibility = android.view.View.GONE; setOnClickListener { views.lastOrNull()?.reload() } }
        CookieManager.getInstance().setAcceptCookie(true)
        setContentView(withTopBar(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)); addView(holder, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }))
        add().loadUrl(Vela.URL)
    }

    override fun onResume() { super.onResume(); Ui.immersive(this); views.forEach { it.onResume() } }
    override fun onPause() { super.onPause(); views.forEach { it.onPause() }; CookieManager.getInstance().flush() }
    override fun onDestroy() { holder.removeAllViews(); views.forEach { it.destroy() }; views.clear(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = views.lastOrNull()
        if (w != null && w.canGoBack()) w.goBack() else if (views.size > 1) drop(w!!) else { @Suppress("DEPRECATION") super.onBackPressed() }
    }

    /** Google erlaubt Anmeldungen nur in echten Browsern, nicht in eingebauten → passende Wege anbieten. */
    private fun google(v: WebView) {
        if (views.size > 1 && v !== views.first()) v.post { if (v in views) drop(v) }
        android.app.AlertDialog.Builder(this, R.style.DayDialog).setTitle("Google-Anmeldung geht hier nicht")
            .setMessage("Google lässt das nur in echten Browsern oder in der Vela-App zu.\n\n• Vela-App (empfohlen): einmal installieren, danach öffnet die Kachel „Vela“ direkt die App.\n• Browser: Vela in Chrome öffnen.\n• Oder hier zurück und mit „Continue with email“ und derselben E-Mail anmelden.")
            .setPositiveButton("Vela-App holen") { _, _ -> extern(Uri.parse("https://play.google.com/store/apps/details?id=com.luxalgo.vela")) }
            .setNeutralButton("Im Browser") { _, _ -> extern(Uri.parse(Vela.URL)) }.setNegativeButton("Zurück", null).show()
    }

    private fun say(t: String?) { status.text = t ?: ""; status.visibility = if (t == null) android.view.View.GONE else android.view.View.VISIBLE }
    private fun drop(w: WebView) { holder.removeView(w); views.remove(w); w.destroy() }
    private fun extern(u: Uri) = try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { say("✗ Keine App zum Öffnen gefunden") }

    @SuppressLint("SetJavaScriptEnabled")
    private fun add(): WebView = WebView(this).apply {
        setBackgroundColor(Ui.BG)
        settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; javaScriptCanOpenWindowsAutomatically = true; setSupportMultipleWindows(true)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, u: String, i: android.graphics.Bitmap?) { say("Lädt …") }
            override fun onPageFinished(v: WebView, u: String) { if (!status.text.startsWith("✗")) say(null) }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) say("✗ Vela nicht erreichbar: ${e.description} – hier tippen zum Neuladen") }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.isForMainFrame && r.url.host.orEmpty().startsWith("accounts.google.")) { google(v); return true }
                if (r.url.scheme == "https" && r.url.host != "play.google.com") return false
                extern(r.url); return true
            }
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                // Speicher knapp (kleine Tablets): neu aufbauen statt App-Absturz
                views.toList().forEach { drop(it) }
                add(); say("✗ Vela war zu schwer für den Speicher – hier tippen zum Neuladen")
                status.setOnClickListener { views.lastOrNull()?.loadUrl(Vela.URL) }
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(v: WebView, dialog: Boolean, user: Boolean, msg: Message): Boolean {
                (msg.obj as WebView.WebViewTransport).webView = add(); msg.sendToTarget(); return true
            }
            override fun onCloseWindow(w: WebView) { if (views.size > 1) drop(w) }
            // Bild für Quant („From a screenshot“) auswählen
            override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                pick?.onReceiveValue(null); pick = cb
                return try { @Suppress("DEPRECATION") startActivityForResult(p.createIntent(), 7); true } catch (e: Exception) { pick = null; false }
            }
        }
        views.add(this); holder.addView(this, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rq: Int, rc: Int, d: Intent?) {
        if (rq == 7) { pick?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(rc, d)); pick = null }
    }
}
