package com.reelsaver.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Resolves public Instagram, YouTube and X (Twitter) video links to a direct video file URL. */
object MediaExtractor {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val INSTAGRAM_LINK = Regex(
        """https?://(?:www\.)?instagram\.com/(?:[A-Za-z0-9_.]+/)?(?:reels?|p|tv)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val YOUTU_BE = Regex(
        """https?://(?:www\.)?youtu\.be/([A-Za-z0-9_-]{11})""",
        RegexOption.IGNORE_CASE
    )
    private val YOUTUBE_PATH = Regex(
        """https?://(?:(?:www|m)\.)?youtube\.com/(?:shorts|live|embed|v)/([A-Za-z0-9_-]{11})""",
        RegexOption.IGNORE_CASE
    )
    private val YOUTUBE_WATCH = Regex(
        """https?://(?:(?:www|m)\.)?youtube\.com/watch\?(?:[^\s]*?&)?v=([A-Za-z0-9_-]{11})""",
        RegexOption.IGNORE_CASE
    )
    private val X_LINK = Regex(
        """https?://(?:(?:www|mobile)\.)?(?:twitter\.com|x\.com)/[A-Za-z0-9_]{1,30}/status(?:es)?/(\d+)""",
        RegexOption.IGNORE_CASE
    )

    /** Pulls the first Instagram, YouTube or X video link out of arbitrary shared text. */
    fun findLink(text: String?): String? {
        if (text == null) return null
        val found = listOfNotNull(
            INSTAGRAM_LINK.find(text),
            YOUTU_BE.find(text),
            YOUTUBE_PATH.find(text),
            YOUTUBE_WATCH.find(text),
            X_LINK.find(text)
        )
        return found.minByOrNull { it.range.first }?.value
    }

    /** A short text from the link, used in the saved file name. */
    fun shortCode(link: String): String? =
        INSTAGRAM_LINK.find(link)?.groupValues?.get(1)
            ?: youtubeId(link)
            ?: X_LINK.find(link)?.groupValues?.get(1)

    fun isInstagram(link: String): Boolean = INSTAGRAM_LINK.containsMatchIn(link)

    private fun youtubeId(link: String): String? =
        YOUTU_BE.find(link)?.groupValues?.get(1)
            ?: YOUTUBE_PATH.find(link)?.groupValues?.get(1)
            ?: YOUTUBE_WATCH.find(link)?.groupValues?.get(1)

    /** Returns a direct video file URL. Call from a background thread. */
    fun resolveVideoUrl(link: String): String {
        youtubeId(link)?.let { return resolveYouTube(it) }
        X_LINK.find(link)?.let { return resolveX(it.groupValues[1]) }
        if (INSTAGRAM_LINK.containsMatchIn(link)) return ReelExtractor.resolveVideoUrl(link)
        throw ReelExtractor.ExtractionException("That link is not an Instagram, YouTube or X video link.")
    }

    // ---- YouTube ----

    private fun resolveYouTube(id: String): String {
        // Two public player clients. Android usually gives a direct MP4 link with sound.
        val clients = listOf(
            Triple("ANDROID", "19.09.37", "AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w"),
            Triple("WEB", "2.20240726.00.00", "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8")
        )
        var lastReason: String? = null
        for ((name, version, key) in clients) {
            val client = JSONObject()
                .put("clientName", name)
                .put("clientVersion", version)
                .put("hl", "en")
                .put("gl", "US")
            if (name == "ANDROID") client.put("androidSdkVersion", 30)
            val body = JSONObject()
                .put("context", JSONObject().put("client", client))
                .put("videoId", id)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)
                .toString()
            val answer = try {
                post(
                    "https://www.youtube.com/youtubei/v1/player?key=$key&prettyPrint=false",
                    body,
                    if (name == "ANDROID") "com.google.android.youtube/19.09.37 (Linux; U; Android 11)" else USER_AGENT
                )
            } catch (e: Exception) {
                lastReason = e.message ?: e.javaClass.simpleName
                continue
            }
            if (answer.first !in 200..299) {
                lastReason = "HTTP ${answer.first}"
                continue
            }
            val root = try {
                JSONObject(answer.second)
            } catch (e: Exception) {
                lastReason = "unexpected answer"
                continue
            }
            val reason = root.optJSONObject("playabilityStatus")?.optString("reason")
            val formats = root.optJSONObject("streamingData")?.optJSONArray("formats")
            if (formats != null) {
                var bestUrl: String? = null
                var bestScore = -1
                var anyMp4: String? = null
                for (i in 0 until formats.length()) {
                    val f = formats.optJSONObject(i) ?: continue
                    val url = f.optString("url")
                    val mime = f.optString("mimeType")
                    if (url.isEmpty() || !mime.startsWith("video/mp4")) continue
                    if (anyMp4 == null) anyMp4 = url
                    // Prefer H.264 (avc1) so the phone's gallery can play the file.
                    if (!mime.contains("avc1")) continue
                    val score = f.optInt("height", 0) * 100000 + f.optInt("bitrate", 0) / 1000
                    if (score > bestScore) {
                        bestScore = score
                        bestUrl = url
                    }
                }
                val chosen = bestUrl ?: anyMp4
                if (chosen != null) return chosen
            }
            lastReason = if (!reason.isNullOrBlank()) reason else "no video file in the answer"
        }
        throw ReelExtractor.ExtractionException(
            "Couldn't get this YouTube video. It may be private, age-restricted, or the link may be wrong." +
                (lastReason?.let { "\nDetails: $it" } ?: "")
        )
    }

    private fun post(url: String, body: String, userAgent: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            instanceFollowRedirects = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", userAgent)
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }

    // ---- X (Twitter) ----

    private fun resolveX(tweetId: String): String {
        val answer = get("https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&lang=en&token=a")
        if (answer.first == 404) {
            throw ReelExtractor.ExtractionException("This X post was not found. It may be private or deleted.")
        }
        if (answer.first !in 200..299) {
            throw ReelExtractor.ExtractionException("X answered HTTP ${answer.first}. Try again later.")
        }
        val root = try {
            JSONObject(answer.second)
        } catch (e: Exception) {
            throw ReelExtractor.ExtractionException("X gave an unexpected answer. Try again later.")
        }

        val options = ArrayList<Pair<String, Int>>() // url and bitrate
        fun addVariants(info: JSONObject?) {
            val variants = info?.optJSONArray("variants") ?: return
            for (i in 0 until variants.length()) {
                val v = variants.optJSONObject(i) ?: continue
                val url = v.optString("url")
                if (url.isEmpty() || !v.optString("content_type").contains("video/mp4")) continue
                options.add(url to v.optInt("bitrate", 0))
            }
        }
        addVariants(root.optJSONObject("video"))
        root.optJSONArray("mediaDetails")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                addVariants(item.optJSONObject("video_info"))
            }
        }
        val best = options.maxByOrNull { it.second }?.first
            ?: throw ReelExtractor.ExtractionException("This X post has no video. Only posts with a video can be saved.")
        return best
    }

    private fun get(url: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json,text/plain,*/*")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            setRequestProperty("Accept-Encoding", "identity")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }
}
