package com.reelsaver.app

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.animation.LayoutTransition
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * One screen, one job: turn an Instagram reel link into a video in Movies/Reels.
 * Works by pasting a link, or via Instagram's Share > Reel Saver.
 */
class MainActivity : Activity() {

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var downloadBtn: Button

    private var pendingLink: String? = null

    private companion object {
        const val REQUEST_WEB = 2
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
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(updateReceiver, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(updateReceiver, filter)
        handleIntent(intent)
    }

    private var lastUpdateCheck = 0L

    override fun onResume() {
        super.onResume()
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheck > 30_000) {
            lastUpdateCheck = now
            checkForUpdate()
        }
    }

    override fun onDestroy() {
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
        thread {
            var failure: String? = null
            val update = try {
                Updater.check(currentVersionCode())
            } catch (e: Exception) {
                failure = e.message ?: e.javaClass.simpleName
                null
            }
            runOnUiThread {
                if (update != null) {
                    availableUpdate = update
                    updateText.text = "Update available (build ${update.build})"
                    updateBtn.text = "Install"
                    updateBtn.isEnabled = true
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
            setStatus("Allow Reel Saver to install updates, then tap Install again.")
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        updateBtn.isEnabled = false
        updateBtn.text = "Downloading…"
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(update.apkUrl))
            .setTitle("Reel Saver update")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "ReelSaver-update.apk")
        updateDownloadId = dm.enqueue(request)
    }

    private fun installDownloadedApk(id: Long) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val uri = dm.getUriForDownloadedFile(id)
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
            val link = ReelExtractor.findLink(shared)
            if (link != null) {
                input.setText(link)
                startDownload()
            } else {
                setStatus("No Instagram link found in what you shared.", error = true)
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(40), dp(24), dp(24))
            setBackgroundColor(Color.WHITE)
        }

        updateText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#1E3A8A"))
        }
        updateBtn = Button(this).apply {
            text = "Install"
            isAllCaps = false
            setOnClickListener { startUpdate() }
        }
        updateBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#DBEAFE"))
            }
            addView(updateText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(updateBtn, LinearLayout.LayoutParams(-2, dp(44)))
        }
        root.addView(updateBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })

        root.addView(TextView(this).apply {
            text = "Reel Saver"
            textSize = 28f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
        })
        root.addView(TextView(this).apply {
            text = "Paste a public Instagram reel link, or share a reel to this app."
            textSize = 15f
            setTextColor(Color.parseColor("#6B7280"))
            setPadding(0, dp(6), 0, dp(24))
        })

        input = EditText(this).apply {
            hint = "https://www.instagram.com/reel/..."
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            textSize = 15f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#D1D5DB"))
            }
        }
        root.addView(input, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        val pasteBtn = Button(this).apply {
            text = "Paste"
            isAllCaps = false
            setOnClickListener { pasteFromClipboard() }
        }
        downloadBtn = Button(this).apply {
            text = "Download"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1F2937"))
            }
            setOnClickListener { startDownload() }
        }
        row.addView(pasteBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        row.addView(downloadBtn, LinearLayout.LayoutParams(0, dp(48), 2f))
        root.addView(row, LinearLayout.LayoutParams(-1, -2))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
            visibility = View.GONE
        }
        root.addView(progress, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(20); gravity = Gravity.CENTER_HORIZONTAL
        })

        status = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(16), 0, 0)
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        root.addView(TextView(this).apply {
            text = "Only download reels you own or have permission to save. " +
                "Private reels won't work."
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, dp(32), 0, 0)
        })

        root.addView(TextView(this).apply {
            text = "Build ${currentVersionCode()} · Check for updates"
            textSize = 13f
            setTextColor(Color.parseColor("#2563EB"))
            setPadding(0, dp(16), 0, dp(8))
            setOnClickListener { checkForUpdate(manual = true) }
        })

        Smooth.pressable(pasteBtn)
        Smooth.pressable(downloadBtn)
        Smooth.pressable(updateBtn)

        setContentView(root)
        Smooth.enter(root)
        // From here on, anything that appears or disappears (update banner, spinner) glides instead of jumping.
        root.layoutTransition = LayoutTransition().apply {
            enableTransitionType(LayoutTransition.CHANGING)
            setDuration(280)
            setInterpolator(LayoutTransition.CHANGING, Smooth.emphasized)
        }
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (text.isNullOrBlank()) {
            setStatus("Clipboard is empty.", error = true)
        } else {
            input.setText(ReelExtractor.findLink(text) ?: text)
        }
    }

    private fun startDownload() {
        val link = ReelExtractor.findLink(input.text.toString())
        if (link == null) {
            setStatus("Enter a valid Instagram reel link.", error = true)
            return
        }
        // Android 9 and below need storage permission for public folders.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingLink = link
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            return
        }
        runDownload(link)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        val link = pendingLink
        pendingLink = null
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED && link != null) {
            runDownload(link)
        } else {
            setStatus("Storage permission is needed to save the video.", error = true)
        }
    }

    private fun runDownload(link: String) {
        setBusy(true)
        setStatus("Finding video…")
        thread {
            try {
                val videoUrl = ReelExtractor.resolveVideoUrl(link)
                val code = ReelExtractor.shortCode(link) ?: System.currentTimeMillis().toString()
                runOnUiThread {
                    trackDownload(Downloads.enqueueVideo(this, videoUrl, Downloads.fileNameFor(code)))
                    setBusy(false)
                }
            } catch (e: ReelExtractor.ExtractionException) {
                // Instagram wouldn't hand the video to a logged-out request: use the login view.
                runOnUiThread {
                    setBusy(false)
                    setStatus("Instagram needs you to be logged in. Opening it…")
                    startActivityForResult(
                        Intent(this, ReelWebActivity::class.java).putExtra(ReelWebActivity.EXTRA_LINK, link),
                        REQUEST_WEB
                    )
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setStatus(e.message ?: "Something went wrong.", error = true)
                    setBusy(false)
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_WEB) {
            val id = data?.getLongExtra("downloadId", -1L) ?: -1L
            if (resultCode == RESULT_OK && id >= 0) {
                trackDownload(id)
            } else {
                setStatus("Cancelled.")
            }
        }
    }

    /** Watches a download and shows its progress, success, or the reason it failed. */
    private fun trackDownload(id: Long) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val ui = Handler(Looper.getMainLooper())
        var ticks = 0
        val check = object : Runnable {
            override fun run() {
                var again = true
                dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                    if (!c.moveToFirst()) {
                        setStatus("The download was removed.", error = true)
                        again = false
                    } else {
                        val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                setStatus("Saved to Movies/Reels (${got / 1024} KB). Open your Gallery or Files app to watch it.")
                                again = false
                            }
                            DownloadManager.STATUS_FAILED -> {
                                setStatus("Download failed: ${Downloads.describeReason(reason)}.", error = true)
                                again = false
                            }
                            DownloadManager.STATUS_PAUSED ->
                                setStatus("Download paused: ${Downloads.describeReason(reason)}.")
                            DownloadManager.STATUS_PENDING ->
                                setStatus("Download queued…")
                            else -> setStatus(
                                if (total > 0) "Downloading… ${got * 100 / total}%" else "Downloading… ${got / 1024} KB"
                            )
                        }
                    }
                }
                ticks++
                if (again && ticks < 300) ui.postDelayed(this, 1000)
            }
        }
        ui.post(check)
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        downloadBtn.isEnabled = !busy
    }

    private fun setStatus(msg: String, error: Boolean = false) {
        // Only animate when the message really changes, not on every progress tick ("Downloading… 41%").
        val changed = status.text.take(8) != msg.take(8)
        status.text = msg
        status.setTextColor(Color.parseColor(if (error) "#B91C1C" else "#374151"))
        if (changed) {
            status.alpha = 0f
            status.translationY = resources.displayMetrics.density * 8
            status.animate().alpha(1f).translationY(0f).setDuration(240)
                .setInterpolator(Smooth.emphasized).start()
        }
    }
}
