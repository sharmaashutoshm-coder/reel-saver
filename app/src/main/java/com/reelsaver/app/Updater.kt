package com.reelsaver.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the GitHub releases of this app's repo for a newer build.
 * Releases are tagged "build-N" where N is the app's versionCode.
 */
object Updater {

    private const val REPO = "sharmaashutoshm-coder/reel-saver"

    class Update(val build: Int, val apkUrl: String)

    /** Returns the newer release, or null if up to date. Call from a background thread. */
    fun check(currentVersionCode: Int): Update? {
        val conn = (URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "ReelSaver-Updater")
        }
        try {
            if (conn.responseCode != 200) throw java.io.IOException("GitHub answered HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val build = json.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
            if (build <= currentVersionCode) return null
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    return Update(build, a.getString("browser_download_url"))
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }
}
