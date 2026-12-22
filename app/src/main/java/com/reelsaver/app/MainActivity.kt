package com.reelsaver.app

import android.Manifest
import android.animation.LayoutTransition
import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * One screen, one job: turn an Instagram, YouTube or X video link into a video in the phone's
 * "Reels" folder (searched for on the phone, or Movies/Reels when no such folder exists).
 * Works by pasting a link, or via the phone's Share menu.
 */
class MainActivity : Activity() {

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var downloadBtn: Button
    private lateinit var linkRow: LinearLayout

    private var pendingLink: String? = null
    private var activeLink: String? = null
    private var lastDownloadedLink: String? = null
    private var awaitingStorageAccess = false
    private var loginDialog: LoginDialog? = null

    private companion object {
        const val UPDATE_INTERVAL_MS = 30_000L
    }

    private lateinit var updateBar: LinearLayout
    private lateinit var updateText: TextView
    private lateinit var updateBtn: Button
    private var updateDownloadId = -1L
    private var availableUpdate: Updater.Update? = null

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != -1L && id == updateDownloadId) installDownloadedApk(id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Smooth.requestHighRefreshRate(this)
        buildUi()
        Theme.applyBars(this, Theme.isDark(this))
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(updateReceiver, filter)
        }
        handleIntent(intent)
        autoPasteFromClipboard()
    }

    private var checkingUpdate = false
    private var updateDownloading = false
    private val updateHandler = Handler(Looper.getMainLooper())

    /** Checks for a newer build now and again every [UPDATE_INTERVAL_MS] while the app is on screen. */
    private val updateTicker = object : Runnable {
        override fun run() {
            checkForUpdate()
            updateHandler.postDelayed(this, UPDATE_INTERVAL_MS)
        }
    }

    override fun onResume() {
        super.onResume()
        if (awaitingStorageAccess) {
            awaitingStorageAccess = false
            val link = pendingLink
            pendingLink = null
            if (link != null) {
                if (Downloads.hasStorageAccess(this)) {
                    runDownload(link)
                } else {
                    setStatus("Storage access is needed to find your Reels folder and save the video.", error = true)
                }
            }
        }
        autoPasteFromClipboard()
        updateHandler.removeCallbacks(updateTicker)
        updateHandler.post(updateTicker)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android lets an app read the clipboard only while its window has focus.
        if (hasFocus) autoPasteFromClipboard()
    }

    override fun onPause() {
        updateHandler.removeCallbacks(updateTicker)
        super.onPause()
    }

    override fun onDestroy() {
        updateHandler.removeCallbacks(updateTicker)
        loginDialog?.dismiss()
        loginDialog = null
        unregisterReceiver(updateReceiver)
        super.onDestroy()
    }

    // ---- In-app updates (from GitHub releases) ----

    private fun currentVersionCode(): Int {
        val pi = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt()
        else @Suppress("DEPRECATION") pi.versionCode
    }

    private fun checkForUpdate(manual: Boolean = false) {
        if (manual) setStatus("Checking for updates…")
        if (checkingUpdate) return
        checkingUpdate = true
        thread {
            var failure: String? = null
            val update = try {
                Updater.check(currentVersionCode())
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
                null
            }
            runOnUiThread {
                checkingUpdate = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (update != null) {
                    availableUpdate = update
                    updateText.text = "Update available (build ${update.build})"
                    if (!updateDownloading) {
                        updateBtn.text = "Install"
                        updateBtn.isEnabled = true
                    }
                    updateBar.visibility = View.VISIBLE
                    if (manual) setStatus("Build ${update.build} is available. Tap Install at the top.")
                } else if (manual) {
                    if (failure != null) setStatus("Couldn't check for updates: $failure", error = true)
                    else setStatus("You're on the latest version (build ${currentVersionCode()}).")
                }
            }
        }
    }

    private fun startUpdate() {
        val update = availableUpdate ?: return
        // Android needs a one-time permission for this app to install APKs.
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            setStatus("Allow Icebox to install updates, then tap Install again.")
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        updateDownloading = true
        updateBtn.isEnabled = false
        updateBtn.text = "Downloading…"
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request =
            DownloadManager.Request(Uri.parse(update.apkUrl))
                .setTitle("Icebox update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "Icebox-update.apk")
        updateDownloadId = dm.enqueue(request)
    }

    private fun installDownloadedApk(id: Long) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = dm.getUriForDownloadedFile(id)
        updateDownloading = false
        if (uri == null) {
            updateBtn.isEnabled = true
            updateBtn.text = "Retry"
            setStatus("Update download failed.", error = true)
            return
        }
        startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        updateBtn.isEnabled = true
        updateBtn.text = "Install"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            val link = MediaExtractor.findLink(shared)
            if (link != null) {
                input.setText(link)
                startDownload()
            } else {
                setStatus("No Instagram, YouTube or X video link found in what you shared.", error = true)
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val dark = Theme.isDark(this)

        // Same gap on all sides and between all blocks and buttons.
        val gap = dp(12)
        val edge = dp(20)
        val buttonHeight = dp(48)
        val radius = dp(10).toFloat()
        // Height of the dark lower edge that makes buttons and the link box look 3D.
        val depth = dp(4)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Keeps the whole block in the middle of the screen, not at the top.
            gravity = Gravity.CENTER_VERTICAL
            setPadding(edge, edge, edge, edge)
            setBackgroundColor(Theme.background(dark))
            // Let the drop shadows draw outside the child bounds.
            clipChildren = false
            clipToPadding = false
        }

        fun styleSecondary(button: Button) {
            button.isAllCaps = false
            button.textSize = 14f
            button.setTextColor(Theme.textPrimary(dark))
            button.background =
                Smooth.ripple(Theme.secondaryButton(dark), radius, Theme.rippleOnSecondary(dark), depth)
        }

        fun fullWidthRowMargin(top: Int = gap) = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = top
        }

        // Each button in a row has the same height and the same gap to its neighbour.
        fun addRow(children: List<View>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            children.forEachIndexed { index, child ->
                val lp = LinearLayout.LayoutParams(0, buttonHeight, 1f)
                if (index > 0) lp.leftMargin = gap
                row.addView(child, lp)
            }
            root.addView(row, fullWidthRowMargin())
        }

        updateText = TextView(this).apply {
            textSize = 14f
            setTextColor(Theme.updateBarText(dark))
        }
        updateBtn = Button(this).apply {
            text = "Install"
            styleSecondary(this)
            setOnClickListener { startUpdate() }
        }
        updateBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(gap, dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(Theme.updateBarBackground(dark))
            }
            addView(updateText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(updateBtn, LinearLayout.LayoutParams(-2, dp(44)).apply { leftMargin = gap })
        }
        root.addView(updateBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })

        root.addView(TextView(this).apply {
            text = "Icebox"
            textSize = 28f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Theme.textPrimary(dark))
        })
        root.addView(TextView(this).apply {
            text = "Paste a public Instagram, YouTube or X link, or share a video link to this app."
            textSize = 15f
            setTextColor(Theme.textSecondary(dark))
            setPadding(0, dp(6), 0, dp(16))
        })

        input = EditText(this).apply {
            hint = "Paste an Instagram, YouTube or X link"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            textSize = 15f
            setTextColor(Theme.textPrimary(dark))
            setHintTextColor(Theme.inputHint(dark))
            setPadding(dp(14), dp(12), dp(14), dp(12) + depth)
            background = Smooth.raisedBox(
                fill = Theme.inputBackground(dark),
                edge = Theme.inputEdge(dark),
                stroke = Theme.inputStroke(dark),
                strokeWidth = dp(1),
                radius = radius,
                depth = depth
            )
            // Soft drop shadow under the raised link box.
            elevation = dp(6).toFloat()
        }
        downloadBtn = Button(this).apply {
            text = "Download"
            styleSecondary(this)
            setTextColor(Theme.onDownloadButton())
            background = Smooth.ripple(Theme.downloadButton(dark), radius, Theme.rippleOnDownload(), depth)
            setOnClickListener { startDownload() }
        }
        // The Download button sits right next to the link box, small, as tall as the box.
        downloadBtn.apply {
            minWidth = 0
            minHeight = 0
            minimumWidth = 0
            minimumHeight = 0
            textSize = 13f
            setPadding(dp(14), 0, dp(14), depth)
        }
        linkRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            addView(downloadBtn, LinearLayout.LayoutParams(-2, -1).apply { leftMargin = dp(8) })
        }
        root.addView(linkRow, LinearLayout.LayoutParams(-1, -2))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Theme.accent())
        }
        root.addView(progress, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = gap
            gravity = Gravity.CENTER_HORIZONTAL
        })

        status = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        val checkBtn = Button(this).apply {
            text = "Check for updates"
            styleSecondary(this)
            setOnClickListener { checkForUpdate(manual = true) }
        }
        val themeBtn = Button(this).apply {
            text = if (dark) "Light mode" else "Dark mode"
            styleSecondary(this)
            setOnClickListener { Theme.toggle(this@MainActivity) }
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(checkBtn, LinearLayout.LayoutParams(0, buttonHeight, 1f))
            addView(themeBtn, LinearLayout.LayoutParams(0, buttonHeight, 1f).apply { leftMargin = gap })
        }, fullWidthRowMargin(top = dp(16)))

        root.addView(TextView(this).apply {
            text = "Build ${currentVersionCode()}"
            textSize = 12f
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Theme.textMuted(dark))
            setPadding(0, gap, 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "Only download videos you own or have permission to save. " +
                "Private videos won't work."
            textSize = 12f
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Theme.textMuted(dark))
            setPadding(0, gap, 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))

        Smooth.pressable(downloadBtn, depth)
        Smooth.pressable(checkBtn, depth)
        Smooth.pressable(themeBtn, depth)
        Smooth.pressable(updateBtn, depth)

        // The ScrollView lets the screen shrink smoothly when the keyboard opens.
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Theme.background(dark))
            clipChildren = false
            clipToPadding = false
        }
        scroller.addView(
            root,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        // Follow the window height. When it shrinks (keyboard opens), slide the content so the
        // link box and the Download button stay just above the keyboard. When it grows again,
        // slide back to the centered position.
        var lastViewportHeight = 0
        scroller.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val height = scroller.height
            if (height == lastViewportHeight) return@addOnLayoutChangeListener
            val shrank = height < lastViewportHeight
            lastViewportHeight = height
            if (shrank) {
                scroller.post {
                    val margin = dp(12)
                    val target = (linkRow.bottom + margin - scroller.height).coerceAtLeast(0)
                    scroller.smoothScrollTo(0, target)
                }
            } else if (scroller.scrollY != 0) {
                scroller.smoothScrollTo(0, 0)
            }
        }

        setContentView(scroller)
        Smooth.enter(root)
        // From here on, anything that appears or disappears (update banner, spinner) glides instead of jumping.
        root.layoutTransition = LayoutTransition().apply {
            enableTransitionType(LayoutTransition.CHANGING)
            setDuration(280)
            setInterpolator(
                LayoutTransition.CHANGING,
                Smooth.emphasized
            )
        }
    }

    /** Puts a supported link from the clipboard into the link box, unless the user typed something else. */
    private fun autoPasteFromClipboard() {
        if (!::input.isInitialized) return
        val text = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (e: Exception) {
            null
        }
        val link = MediaExtractor.findLink(text) ?: return
        // Do not put back a link that was just downloaded.
        if (link == lastDownloadedLink) return
        val current = input.text.toString().trim()
        if (current == link) return
        // Fill an empty box, or replace an old link.
        // Keep text the user typed by hand.
        if (current.isEmpty() || MediaExtractor.findLink(current) != null) {
            input.setText(link)
            input.setSelection(link.length)
        }
    }

    private fun startDownload() {
        hideKeyboard()
        if (loginDialog != null) return
        val link = MediaExtractor.findLink(input.text.toString())
        if (link == null) {
            setStatus("Enter a valid Instagram, YouTube or X video link.", error = true)
            return
        }
        // The app must be able to search the phone and write into the user's Reels folder.
        if (!Downloads.hasStorageAccess(this)) {
            pendingLink = link
            requestStorageAccess()
            return
        }
        runDownload(link)
    }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setStatus("Allow \"All files access\" so the app can find and save to your Reels folder.")
            awaitingStorageAccess = true
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        val link = pendingLink
        pendingLink = null
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED && link != null) {
            runDownload(link)
        } else {
            setStatus("Storage permission is needed to find your Reels folder and save the video.", error = true)
        }
    }

    private fun runDownload(link: String) {
        activeLink = link
        setBusy(true)
        setStatus("Finding video…")
        thread {
            try {
                // Try in the background first.
                // No login screen is shown when this works.
                val videoUrl = MediaExtractor.resolveVideoUrl(link)
                val code = MediaExtractor.shortCode(link) ?: System.currentTimeMillis().toString()
                runOnUiThread { saveVideo(videoUrl, code) }
            } catch (e: ReelExtractor.ExtractionException) {
                // The site needs a login. Show the login page in a small pop-up window.
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    setStatus("Login needed. Opening the site in a pop-up…")
                    showLoginDialog(link)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setStatus(e.message ?: "Something went wrong.", error = true)
                    setBusy(false)
                }
            }
        }
    }

    /** Shows the site's login page in a rounded pop-up. The download starts when the video is found. */
    private fun showLoginDialog(link: String) {
        loginDialog?.dismiss()
        val dialog = LoginDialog(
            this,
            link,
            onFound = { videoUrl, code, audioUrl ->
                loginDialog = null
                setStatus("Video found. Starting download…")
                saveVideo(videoUrl, code, audioUrl)
            },
            onCancel = {
                loginDialog = null
                setBusy(false)
                setStatus("Cancelled.")
            }
        )
        loginDialog = dialog
        dialog.show()
    }

    /** Searches the phone for the user's Reels folder, then downloads the video into it. */
    private fun saveVideo(videoUrl: String, code: String, audioUrl: String? = null) {
        val ui = Handler(Looper.getMainLooper())
        setBusy(true)
        setStatus("Looking for your Reels folder…")
        thread {
            try {
                val destination = Downloads.findReelsFolder(this) ?: Downloads.defaultDestination()
                val fileName = Downloads.fileNameFor(code)
                val progress: (Long, Long) -> Unit = { got, total ->
                    ui.post {
                        setStatus(if (total > 0) "Downloading… ${got * 100 / total}%" else "Downloading… ${got / 1024} KB")
                    }
                }
                val result = if (audioUrl != null) {
                    Downloads.downloadAndMux(videoUrl, audioUrl, destination.folder, fileName, progress)
                } else {
                    Downloads.Saved(Downloads.download(videoUrl, destination.folder, fileName, progress), null)
                }
                // Open the file to make sure it is a real video before saying it was saved.
                val info = Downloads.verifyVideo(result.file)
                Downloads.scan(this, result.file)
                ui.post {
                    setBusy(false)
                    // Clear the link box so the old link does not look like a new download.
                    lastDownloadedLink = activeLink
                    activeLink = null
                    input.setText("")
                    val secs = info.durationMs / 1000
                    val length = "%d:%02d".format(secs / 60, secs % 60)
                    val where = result.file.parentFile?.absolutePath ?: destination.label
                    val noSound = result.note
                        ?: if (!info.hasAudio) "This copy has no sound." else null
                    setStatus(
                        "Saved ${result.file.name}\n$where · $length · ${result.file.length() / 1024} KB" +
                            (noSound?.let { "\n$it" } ?: "")
                    )
                }
            } catch (e: Exception) {
                ui.post {
                    setBusy(false)
                    setStatus(e.message ?: "Something went wrong.", error = true)
                }
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        downloadBtn.isEnabled = !busy
    }

    /** Closes the on-screen keyboard and takes focus away from the link box. */
    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            val target = currentFocus ?: input
            imm.hideSoftInputFromWindow(target.windowToken, 0)
        } catch (e: Exception) {
            // The keyboard may already be closed.
        }
        input.clearFocus()
        currentFocus?.clearFocus()
    }

    private fun setStatus(msg: String, error: Boolean = false) {
        // Only animate when the message really changes, not on every progress tick ("Downloading… 41%").
        val changed = status.text.take(8) != msg.take(8)
        status.text = msg
        val dark = Theme.isDark(this)
        status.setTextColor(if (error) Theme.errorText(dark) else Theme.statusText(dark))
        if (changed) {
            hideKeyboard()
            status.alpha = 0f
            status.translationY = resources.displayMetrics.density * 8
            status.animate().alpha(1f).translationY(0f).setDuration(240)
                .setInterpolator(Smooth.emphasized).start()
        }
    }
}
