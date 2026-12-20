package com.reelsaver.app

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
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
 * One screen, one job: turn an Instagram reel link into a video in Movies/ReelSaver.
 * Works by pasting a link, or via Instagram's Share > Reel Saver.
 */
class MainActivity : Activity() {

    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var downloadBtn: Button

    private var pendingLink: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        handleIntent(intent)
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
            setPadding(dp(24), dp(48), dp(24), dp(24))
            setBackgroundColor(Color.WHITE)
        }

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

        setContentView(root)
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
                    enqueue(videoUrl, "reel_$code.mp4")
                    setStatus("Downloading… you'll get a notification when it's saved to Movies/ReelSaver.")
                    setBusy(false)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    setStatus(e.message ?: "Something went wrong.", error = true)
                    setBusy(false)
                }
            }
        }
    }

    private fun enqueue(videoUrl: String, fileName: String) {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(videoUrl))
            .setTitle(fileName)
            .setMimeType("video/mp4")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "ReelSaver/$fileName")
        dm.enqueue(request)
    }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        downloadBtn.isEnabled = !busy
    }

    private fun setStatus(msg: String, error: Boolean = false) {
        status.text = msg
        status.setTextColor(Color.parseColor(if (error) "#B91C1C" else "#374151"))
    }
}
