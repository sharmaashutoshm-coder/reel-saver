package com.reelsaver.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * Resolves a public Instagram reel link to a direct video file URL.
 *
 * Instagram has no official download API, so this reads the public embed page
 * (and falls back to the page's og:video tag). It only works for public reels,
 * and Instagram may change its markup at any time, in which case the patterns
 * below are the only thing that needs updating.
 */
object ReelExtractor {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val LINK_REGEX = Regex(
        """https?://(?:www\.)?instagram\.com/(?:[A-Za-z0-9_.]+/)?(?:reels?|p|tv)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )

    // Matches both  "video_url":"https:..."  and the escaped form  \"video_url\":\"https:...\"
    private val VIDEO_URL_JSON = Regex(""""?\\*"video_url\\*"\s*:\s*\\*"(https?:.+?)\\*"""")
    private val OG_VIDEO = Regex(
        """<meta[^>]+property=["']og:video(?::secure_url)?["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val OG_VIDEO_REVERSED = Regex(
        """<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:video(?::secure_url)?["']""",
        RegexOption.IGNORE_CASE
    )

    // Logged-in pages list the progressive files in "video_versions":[{"url":"..."}]
    private val VIDEO_VERSIONS = Regex(
        """\\*"video_versions\\*"\s*:\s*\[\s*\{.*?\\*"url\\*"\s*:\s*\\*"(https?:.+?)\\*"""",
        RegexOption.DOT_MATCHES_ALL
    )

    class ExtractionException(message: String) : Exception(message)

    /** Looks for a direct video URL anywhere in a page's HTML. Returns it unescaped, or null. */
    fun findVideoUrl(html: String): String? {
        val raw = VIDEO_VERSIONS.find(html)?.groupValues?.get(1)
            ?: VIDEO_URL_JSON.find(html)?.groupValues?.get(1)
            ?: OG_VIDEO.find(html)?.groupValues?.get(1)
            ?: OG_VIDEO_REVERSED.find(html)?.groupValues?.get(1)
        return raw?.let { unescape(it) }
    }

    private class Page(val code: Int, val body: String)

    /** Pulls the first Instagram reel/post link out of arbitrary shared text. */
    fun findLink(text: String?): String? = text?.let { LINK_REGEX.find(it)?.value }

    fun shortCode(link: String): String? = LINK_REGEX.find(link)?.groupValues?.get(1)

    /** Returns a direct .mp4 URL. Call from a background thread. */
    fun resolveVideoUrl(link: String): String {
        val code = shortCode(link) ?: throw ExtractionException("That doesn't look like an Instagram reel link.")

        val candidates = listOf(
            "https://www.instagram.com/reel/$code/embed/captioned/",
            "https://www.instagram.com/p/$code/embed/captioned/",
            "https://www.instagram.com/reel/$code/embed/",
            "https://www.instagram.com/reel/$code/"
        )
        val notes = mutableListOf<String>()
        for (page in candidates) {
            val result = try {
                fetch(page)
            } catch (e: Exception) {
                notes += "${page.substringAfter("instagram.com")}: ${e.javaClass.simpleName}"
                continue
            }
            val html = result.body
            findVideoUrl(html)?.let { return it }

            val loginWall = html.contains("accounts/login", ignoreCase = true) && html.length < 200_000
            notes += "${page.substringAfter("instagram.com")}: HTTP ${result.code}, ${html.length / 1024} KB" +
                if (loginWall) ", login page" else ""
        }
        throw ExtractionException(
            "Couldn't find a video. The reel may be private or removed, or Instagram is blocking the request.\n" +
                "Details: " + notes.joinToString(" | ")
        )
    }

    private fun fetch(url: String): Page {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            Page(code, stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }

    private fun unescape(s: String): String =
        s.replace(Regex("""\\+u0026"""), "&")
            .replace(Regex("""\\+"""), "")
            .replace("&amp;", "&")
}
