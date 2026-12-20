package com.reelsaver.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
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
 * A rounded rectangle pop-up with the site's own login page (Instagram, X or YouTube) inside the app.
 * The user logs in there. The pop-up watches the page and closes by itself when it finds the video,
 * then the download starts right away.
 */
class LoginDialog(
    context: Context,
    private val link: String,
    private val onFound: (videoUrl: String, code: String) -> Unit,
    private val onCancel: () -> Unit
) : Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {

    private var webView: WebView? = null
    private var statusView: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var done = false
    private var cancelled = false
    private var attempts = 0

    @Volatile private var sniffed: String? = null

    private val dark = Theme.isDark(context)
    private val instagram = MediaExtractor.isInstagram(link)
    private val code: String = MediaExtractor.shortCode(link) ?: System.currentTimeMillis().toString()
    private val youtube = !instagram && (link.contains("youtube.com", true) || link.contains("youtu.be", true))
    private val target: String = when {
        instagram -> "https://www.instagram.com/reel/$code/"
        youtube -> "https://m.youtube.com/watch?v=$code"
        else -> "https://x.com/i/status/$code"
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val radius = dp(16).toFloat()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(Theme.background(dark))
                setStroke(dp(1), Theme.inputStroke(dark))
            }
        }

        statusView = TextView(context).apply {
            textSize = 14f
            setTextColor(Theme.textPrimary(dark))
            text = "Opening the page…"
        }
        val cancel = Button(context).apply {
            text = "Cancel"
            isAllCaps = false
            setTextColor(Theme.textPrimary(dark))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Theme.secondaryButton(dark))
            }
            setOnClickListener { cancelLogin() }
        }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, 0, dp(8))
            addView(statusView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(cancel, LinearLayout.LayoutParams(-2, dp(42)).apply { leftMargin = dp(8) })
        }

        val wv = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.userAgentString = USER_AGENT
            setBackgroundColor(Theme.background(dark))
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme ?: ""
                    // Stay in the pop-up: keep http/https, block app deep links (instagram://, intent://...).
                    return scheme != "http" && scheme != "https"
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    sniff(request.url)
                    return null
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (done || cancelled) return
                    val loginPage = url.contains("/accounts/login") || url.contains("accounts.google.com")
                    statusView?.text = if (loginPage) {
                        "Log in on this page. The download starts by itself after."
                    } else {
                        "Looking for the video…"
                    }
                }
            }
        }
        webView = wv

        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        root.addView(wv, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        setCanceledOnTouchOutside(false)
        setOnCancelListener { cancelLogin() }
        setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
            webView?.destroy()
            webView = null
        }
        window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.6f)
            val dm = context.resources.displayMetrics
            setLayout((dm.widthPixels * 0.92f).toInt(), (dm.heightPixels * 0.75f).toInt())
            setGravity(Gravity.CENTER)
        }

        wv.loadUrl(target)
        handler.postDelayed(poll, 1500)
    }

    private val poll = object : Runnable {
        override fun run() {
            if (done || cancelled) return
            attempts++
            checkPage()
            handler.postDelayed(this, 1800)
        }
    }

    private fun checkPage() {
        val wv = webView ?: return
        val js = "(function(){var v=document.querySelector('video');" +
            "var s=v?(v.currentSrc||v.src||''):'';" +
            "return JSON.stringify({s:s,h:document.documentElement.outerHTML});})()"
        wv.evaluateJavascript(js) { raw ->
            if (done || cancelled || raw == null || raw == "null") return@evaluateJavascript
            try {
                val inner = JSONTokener(raw).nextValue() as? String ?: return@evaluateJavascript
                val obj = JSONObject(inner)
                val src = obj.optString("s")
                val found = findInHtml(obj.optString("h"))
                    ?: (if (src.startsWith("http")) src else null)
                    ?: (if (attempts >= 4) sniffed else null)
                if (found != null) finish(found)
            } catch (e: Exception) {
                // Try again on the next poll.
            }
        }
    }

    /** Looks for a direct video file link in the loaded page. */
    private fun findInHtml(html: String): String? {
        if (html.isEmpty()) return null
        if (instagram) return ReelExtractor.findVideoUrl(html)
        val clean = html.replace("\\u0026", "&").replace("\\/", "/").replace("&amp;", "&")
        if (youtube) {
            val re = Regex("""https://[^"'\s\\]+googlevideo\.com/videoplayback[^"'\s\\]+""")
            for (m in re.findAll(clean)) {
                val u = m.value
                val video = u.contains("mime=video%2Fmp4") || u.contains("mime=video/mp4")
                if (video && !u.contains("mime=audio")) {
                    return stripParams(Uri.parse(u), listOf("range", "rn", "rbuf"))
                }
            }
            return null
        }
        val re = Regex("""https://video\.twimg\.com/[^"'\s\\]+\.mp4[^"'\s\\]*""")
        return re.find(clean)?.value
    }

    /** Remembers video file requests the page makes (used when the page hides the link). */
    private fun sniff(uri: Uri) {
        val host = uri.host ?: return
        val url = uri.toString()
        val found: String? = when {
            instagram -> {
                if (!(host.contains("cdninstagram.com") || host.contains("fbcdn.net"))) return
                if (!url.contains(".mp4")) return
                stripParams(uri, listOf("bytestart", "byteend"))
            }
            youtube -> {
                if (!host.contains("googlevideo.com")) return
                if (!url.contains("videoplayback")) return
                val video = url.contains("mime=video%2Fmp4") || url.contains("mime=video/mp4")
                if (!video) return
                stripParams(uri, listOf("range", "rn", "rbuf"))
            }
            else -> {
                if (!host.contains("video.twimg.com")) return
                if (!url.contains(".mp4")) return
                url
            }
        }
        sniffed = found
    }

    private fun stripParams(uri: Uri, drop: List<String>): String {
        val b = uri.buildUpon().clearQuery()
        for (name in uri.queryParameterNames) {
            if (name in drop) continue
            for (v in uri.getQueryParameters(name)) b.appendQueryParameter(name, v)
        }
        return b.build().toString()
    }

    private fun finish(videoUrl: String) {
        if (done || cancelled) return
        done = true
        handler.removeCallbacksAndMessages(null)
        CookieManager.getInstance().flush()
        dismiss()
        onFound(videoUrl, code)
    }

    private fun cancelLogin() {
        if (done || cancelled) return
        cancelled = true
        handler.removeCallbacksAndMessages(null)
        CookieManager.getInstance().flush()
        dismiss()
        onCancel()
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }
}
