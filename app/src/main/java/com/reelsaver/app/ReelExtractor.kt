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

    private val VIDEO_URL_JSON = Regex(""""video_url"\s*:\s*"([^"]+)"""")
    private val OG_VIDEO = Regex(
        """<meta[^>]+property=["']og:video(?::secure_url)?["'][^>]+content=["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )

    class ExtractionException(message: String) : Exception(message)

    /** Pulls the first Instagram reel/post link out of arbitrary shared text. */
    fun findLink(text: String?): String? = text?.let { LINK_REGEX.find(it)?.value }

    fun shortCode(link: String): String? = LINK_REGEX.find(link)?.groupValues?.get(1)

    /** Returns a direct .mp4 URL. Call from a background thread. */
    fun resolveVideoUrl(link: String): String {
        val code = shortCode(link) ?: throw ExtractionException("That doesn't look like an Instagram reel link.")

        val candidates = listOf(
            "https://www.instagram.com/reel/$code/embed/captioned/",
            "https://www.instagram.com/reel/$code/"
        )
        for (page in candidates) {
            val html = try { fetch(page) } catch (e: Exception) { null } ?: continue
            val raw = VIDEO_URL_JSON.find(html)?.groupValues?.get(1)
                ?: OG_VIDEO.find(html)?.groupValues?.get(1)
            if (raw != null) return unescape(raw)
        }
        throw ExtractionException(
            "Couldn't find a video. The reel may be private, removed, or Instagram changed its page."
        )
    }

    private fun fetch(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        return try {
            if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun unescape(s: String): String =
        s.replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
}
