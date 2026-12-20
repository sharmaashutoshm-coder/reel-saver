package com.reelsaver.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Opens the reel in an in-app browser so the user can log in to their own Instagram account,
 * then picks the video file URL out of the loaded page and downloads it.
 * The app never sees the password: login happens on Instagram's own page inside the WebView.
 */
class ReelWebActivity : Activity() {

    companion object {
        const val EXTRA_LINK = "link"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }

    private lateinit var web: WebView
    private lateinit var statusView: TextView
    private lateinit var code: String
    private lateinit var target: String

    private val handler = Handler(Looper.getMainLooper())
    private var done = false
    private var attempts = 0
    private var reloads = 0

    @Volatile private var sniffed: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Smooth.requestHighRefreshRate(this)
        val dark = Theme.isDark(this)
        Theme.applyBars(this, dark)
        val link = intent.getStringExtra(EXTRA_LINK)
        val shortCode = link?.let { ReelExtractor.shortCode(it) }
        if (shortCode == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        code = shortCode
        target = "https://www.instagram.com/reel/$code/"

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Theme.textPrimary(dark))
            text = "Loading Instagram…"
        }
        val cancel = Button(this).apply {
            text = "Cancel"
            isAllCaps = false
            setTextColor(Theme.textPrimary(dark))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Theme.secondaryButton(dark))
            }
            setOnClickListener { setResult(RESULT_CANCELED); finish() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(8))
            setBackgroundColor(Theme.webBarBackground(dark))
            addView(statusView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(cancel, LinearLayout.LayoutParams(-2, dp(44)))
        }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.userAgentString = USER_AGENT
            setBackgroundColor(Theme.background(dark))
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // Never hand off to the real Instagram app (instagram://, intent://, ...).
                    val scheme = request.url.scheme ?: ""
                    return scheme != "http" && scheme != "https"
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    sniff(request.url)
                    return null
                }

                override fun onPageFinished(view: WebView, url: String) {
                    onPage(url)
                }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.background(dark))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)

        web.loadUrl(target)
        handler.postDelayed(poll, 2000)
    }

    private val poll = object : Runnable {
        override fun run() {
            if (done) return
            val url = web.url ?: ""
            if (url.contains(code)) {
                attempts++
                tryExtract()
            }
            handler.postDelayed(this, if (attempts > 20) 3000 else 1500)
        }
    }

    private fun onPage(url: String) {
        if (done) return
        if (url.contains(code)) {
            statusView.text = "Looking for the video…"
            return
        }
        val cookies = CookieManager.getInstance().getCookie("https://www.instagram.com") ?: ""
        val loggedIn = cookies.contains("sessionid=")
        if (loggedIn && reloads < 5 && !url.contains("/accounts/login")) {
            // Logged in but Instagram sent us somewhere else (home, "save login info"...): go back to the reel.
            reloads++
            web.loadUrl(target)
        } else {
            statusView.text = "Log in to Instagram. The reel will load after."
        }
    }

    /** Remembers progressive video file requests the page makes (used as a last resort). */
    private fun sniff(uri: Uri) {
        val host = uri.host ?: return
        if (!(host.contains("cdninstagram.com") || host.contains("fbcdn.net"))) return
        val url = uri.toString()
        if (!url.contains(".mp4")) return
        // Instagram tags audio-only streams inside the "efg" parameter; skip those.
        uri.getQueryParameter("efg")?.let { efg ->
            val decoded = try {
                String(Base64.decode(efg, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
            } catch (e: Exception) { "" }
            if (decoded.contains("audio", ignoreCase = true)) return
        }
        // Drop byte-range parameters so the whole file is downloaded, not one chunk.
        val b = uri.buildUpon().clearQuery()
        for (name in uri.queryParameterNames) {
            if (name == "bytestart" || name == "byteend") continue
            for (v in uri.getQueryParameters(name)) b.appendQueryParameter(name, v)
        }
        sniffed = b.build().toString()
    }

    private fun tryExtract() {
        val js = "(function(){var v=document.querySelector('video');" +
            "var s=v?(v.currentSrc||v.src||''):'';" +
            "return JSON.stringify({s:s,h:document.documentElement.outerHTML});})()"
        web.evaluateJavascript(js) { raw ->
            if (done || raw == null || raw == "null") return@evaluateJavascript
            try {
                val inner = JSONTokener(raw).nextValue() as? String ?: return@evaluateJavascript
                val obj = JSONObject(inner)
                val fromHtml = ReelExtractor.findVideoUrl(obj.optString("h"))
                val src = obj.optString("s")
                val fromTag = if (src.startsWith("http")) src else null
                val fromNetwork = if (attempts >= 6) sniffed else null
                val found = fromHtml ?: fromTag ?: fromNetwork
                if (found != null) finishWith(found)
            } catch (e: Exception) {
                // try again on the next poll
            }
        }
    }

    private fun finishWith(videoUrl: String) {
        if (done) return
        done = true
        setResult(
            RESULT_OK,
            android.content.Intent().putExtra("videoUrl", videoUrl).putExtra("code", code)
        )
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else {
            setResult(RESULT_CANCELED)
            super.onBackPressed()
        }
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}
