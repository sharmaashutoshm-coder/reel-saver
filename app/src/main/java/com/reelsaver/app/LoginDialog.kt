package com.reelsaver.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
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
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject
import org.json.JSONTokener

/**
 * A rounded rectangle pop-up with the site's own login page (Instagram, X or YouTube) inside the app.
 * It always shows a progress circle and a clear message. The pop-up watches the page and closes by
 * itself when it finds the video, then the download starts right away.
 */
class LoginDialog(
    context: Context,
    private val link: String,
    private val onFound: (videoUrl: String, code: String, audioUrl: String?) -> Unit,
    private val onCancel: () -> Unit
) : Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {

    private var webView: WebView? = null
    private var statusView: TextView? = null
    private var progressBar: ProgressBar? = null
    private val handler = Handler(Looper.getMainLooper())
    private var done = false
    private var cancelled = false
    private var attempts = 0
    private var reloads = 0

    @Volatile private var sniffed: String? = null

    // Instagram plays a reel as two separate files: a video-only stream and an audio-only stream.
    private val igVideo = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val igAudio = java.util.concurrent.CopyOnWriteArrayList<String>()

    private val dark = Theme.isDark(context)
    private val instagram = MediaExtractor.isInstagram(link)
    private val code: String = MediaExtractor.shortCode(link) ?: System.currentTimeMillis().toString()
    private val youtube = !instagram && (link.contains("youtube.com", true) || link.contains("youtu.be", true))
    private val siteName = when {
        instagram -> "Instagram"
        youtube -> "YouTube"
        else -> "X"
    }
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

        fun smallButton(label: String, onClick: () -> Unit) = Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(8), 0, dp(8), 0)
            setTextColor(Theme.textPrimary(dark))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Theme.secondaryButton(dark))
            }
            setOnClickListener { onClick() }
        }

        statusView = TextView(context).apply {
            textSize = 13f
            setTextColor(Theme.textPrimary(dark))
            text = "Loading $siteName…"
        }
        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Theme.accent())
        }
        val tryAgain = smallButton("Try again") { retry() }
        val cancel = smallButton("Cancel") { cancelLogin() }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, 0, dp(8))
            addView(statusView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(progressBar, LinearLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(6) })
            addView(tryAgain, LinearLayout.LayoutParams(-2, dp(40)).apply { leftMargin = dp(6) })
            addView(cancel, LinearLayout.LayoutParams(-2, dp(40)).apply { leftMargin = dp(6) })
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
                    if (isLoginUrl(url)) {
                        say("Log in to $siteName on this page. The download starts by itself after.")
                        return
                    }
                    if (isLoggedIn() && !url.contains(code) && reloads < 4) {
                        // Logged in but the site sent us somewhere else: go back to the video page.
                        reloads++
                        say("Logged in. Opening the video page again…")
                        view.loadUrl(target)
                        return
                    }
                    say("Looking for the video…")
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
            setLayout((dm.widthPixels * 0.94f).toInt(), (dm.heightPixels * 0.75f).toInt())
            setGravity(Gravity.CENTER)
        }

        wv.loadUrl(target)
        handler.postDelayed(poll, 1500)
    }

    private fun say(message: String) {
        statusView?.text = message
    }

    private val poll = object : Runnable {
        override fun run() {
            if (done || cancelled) return
            attempts++
            checkPage()
            when {
                attempts == 16 ->
                    say("Still looking. If you are not logged in, log in on this page. The download starts by itself after.")
                attempts == 45 ->
                    say("This is taking too long. Check your internet or login, then tap Try again.")
            }
            handler.postDelayed(this, 1800)
        }
    }

    /** Reloads the video page and starts looking again. */
    private fun retry() {
        if (done || cancelled) return
        attempts = 0
        reloads = 0
        sniffed = null
        igVideo.clear()
        igAudio.clear()
        say("Trying again…")
        webView?.loadUrl(target)
    }

    private fun checkPage() {
        val wv = webView ?: return
        val js = "(function(){var v=document.querySelector('video');" +
            "var s=v?(v.currentSrc||v.src||''):'';" +
            "var t=document.body?document.body.innerText:'';" +
            "return JSON.stringify({s:s,h:document.documentElement.outerHTML,t:t.substring(0,600)});})()"
        wv.evaluateJavascript(js) { raw ->
            if (done || cancelled || raw == null || raw == "null") return@evaluateJavascript
            try {
                val inner = JSONTokener(raw).nextValue() as? String ?: return@evaluateJavascript
                val obj = JSONObject(inner)
                val src = obj.optString("s")
                val html = obj.optString("h")
                var audioFor: String? = null
                val fromNet: String? = if (instagram) {
                    // Wait a little longer for the audio stream so the saved reel has sound.
                    val v = bestOf(igVideo)
                    if (v != null && attempts >= 4 && (igAudio.isNotEmpty() || attempts >= 9)) {
                        audioFor = bestOf(igAudio)
                        v
                    } else null
                } else if (attempts >= 4) sniffed else null
                val found = findInHtml(html)
                    ?: (if (src.startsWith("http")) src else null)
                    ?: fromNet
                if (found != null) {
                    finish(found, if (found == fromNet) audioFor else null)
                    return@evaluateJavascript
                }
                // Instagram's embed page says "Watch this reel in the app" and hides the video.
                // Leave that page and load the normal reel page instead.
                val text = obj.optString("t")
                val wall = text.contains("Watch this reel in the app") ||
                    text.contains("Continue on web") ||
                    (html.contains("Watch this reel in the app") && !isLoggedIn())
                val current = wv.url ?: ""
                if (wall && !current.startsWith(target.trimEnd('/')) && reloads < 4) {
                    reloads++
                    say("This page hides the video. Loading the $siteName website…")
                    wv.loadUrl(target)
                }
            } catch (e: Exception) {
                // Try again on the next poll.
            }
        }
    }

    private fun isLoginUrl(url: String): Boolean {
        val u = url.lowercase()
        return u.contains("accounts/login") || u.contains("/login") ||
            u.contains("auth_flow") || u.contains("accounts.google.com") || u.contains("consent")
    }

    private fun isLoggedIn(): Boolean {
        val cookies = CookieManager.getInstance()
        return when {
            instagram -> (cookies.getCookie("https://www.instagram.com") ?: "").contains("sessionid=")
            youtube -> {
                val c = cookies.getCookie("https://www.youtube.com") ?: ""
                c.contains("LOGIN_INFO") || c.contains("SAPISID=")
            }
            else -> {
                val c = cookies.getCookie("https://x.com") ?: ""
                c.contains("auth_token=")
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
                val clean = stripParams(uri, listOf("bytestart", "byteend"))
                val tag = streamTag(uri)
                when {
                    tag.contains("audio") -> if (!igAudio.contains(clean)) igAudio.add(clean)
                    // VP9 / AV1 video can't be copied into an MP4 file by Android's muxer.
                    tag.contains("vp9") || tag.contains("av1") -> {}
                    else -> if (!igVideo.contains(clean)) igVideo.add(clean)
                }
                return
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

    /** Instagram describes each stream in the "efg" parameter (base64 JSON), e.g. "..._audio". */
    private fun streamTag(uri: Uri): String {
        val efg = uri.getQueryParameter("efg") ?: return (uri.path ?: "").lowercase()
        val flags = listOf(
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP,
            android.util.Base64.DEFAULT
        )
        for (f in flags) {
            try {
                return String(android.util.Base64.decode(efg, f)).lowercase()
            } catch (e: Exception) {
                // try the next decoding
            }
        }
        return ""
    }

    /** Picks the highest-bitrate candidate (Instagram adds a "bitrate" parameter), else the newest. */
    private fun bestOf(list: List<String>): String? =
        list.maxByOrNull { Uri.parse(it).getQueryParameter("bitrate")?.toLongOrNull() ?: 0L }

    private fun stripParams(uri: Uri, drop: List<String>): String {
        val b = uri.buildUpon().clearQuery()
        for (name in uri.queryParameterNames) {
            if (name in drop) continue
            for (v in uri.getQueryParameters(name)) b.appendQueryParameter(name, v)
        }
        return b.build().toString()
    }

    private fun finish(videoUrl: String, audioUrl: String? = null) {
        if (done || cancelled) return
        done = true
        handler.removeCallbacksAndMessages(null)
        CookieManager.getInstance().flush()
        dismiss()
        onFound(videoUrl, code, audioUrl)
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
