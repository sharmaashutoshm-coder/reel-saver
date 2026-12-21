package com.reelsaver.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.media.MediaExtractor as AndroidExtractor
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

object Downloads {

    private const val FOLDER_NAME = "Reels"
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /** Where a reel will be saved: the folder on disk and a short label to show the user. */
    data class Destination(val folder: File, val label: String)

    /** A file name that won't collide with an earlier download of the same reel. */
    fun fileNameFor(code: String): String = "reel_${code}_${System.currentTimeMillis() / 1000}.mp4"

    /** True when the app may search shared storage and write into the user's Reels folder. */
    fun hasStorageAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    /** The fallback place, used only when the phone has no folder named "Reels". */
    fun defaultDestination(): Destination = Destination(
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER_NAME),
        "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME"
    )

    /**
     * Searches the phone for an existing folder named "Reels": first in the gallery index
     * (MediaStore), then by walking the storage folders (main storage and any SD card).
     * A "Movies/Reels" folder created by an older version of this app is used only when nothing else exists.
     */
    fun findReelsFolder(context: Context): Destination? {
        val primary = Environment.getExternalStorageDirectory()
        val fallbackPath = defaultDestination().folder.absolutePath

        class Candidate(val folder: File, val label: String, val files: Int, val isFallback: Boolean)

        val found = LinkedHashMap<String, Candidate>()
        fun addCandidate(folder: File, root: File) {
            if (found.containsKey(folder.absolutePath)) return
            val rel = folder.absolutePath.removePrefix(root.absolutePath).trimStart('/')
            val label = if (primary != null && root.absolutePath == primary.absolutePath) rel else "${root.name}/$rel"
            val files = try {
                folder.listFiles()?.count { it.isFile && !it.name.endsWith(".part") } ?: 0
            } catch (e: Exception) {
                0
            }
            found[folder.absolutePath] = Candidate(folder, label, files, folder.absolutePath == fallbackPath)
        }

        // 1. Ask the gallery index where folders named "Reels" are.
        for ((folder, root) in mediaStoreReelsFolders(context, primary)) {
            addCandidate(folder, root)
        }

        // 2. Walk the storage folders.
        val queue = ArrayDeque<Pair<File, File>>() // folder to scan, storage root it belongs to
        for (root in storageRoots(context)) queue.add(root to root)

        while (queue.isNotEmpty()) {
            val (dir, root) = queue.removeFirst()
            val children = try {
                dir.listFiles()
            } catch (e: Exception) {
                null
            } ?: continue
            for (child in children) {
                if (!child.isDirectory) continue
                val name = child.name
                if (name.startsWith(".")) continue
                if (name.equals("Android", ignoreCase = true)) {
                    // Android/data and Android/obb are not readable; Android/media may hold a Reels folder.
                    val media = File(child, "media")
                    if (media.isDirectory) queue.add(media to root)
                    continue
                }
                if (name.equals(FOLDER_NAME, ignoreCase = true)) {
                    addCandidate(child, root)
                } else {
                    queue.add(child to root)
                }
            }
        }

        // Prefer the user's own folder over the old fallback, then the folder that already holds the most files.
        val candidates = found.values.sortedWith(
            compareBy<Candidate> { it.isFallback }
                .thenByDescending { it.files }
                .thenBy { it.folder.absolutePath.length }
        )
        return candidates.firstOrNull()?.let { Destination(it.folder, it.label) }
    }

    /**
     * Asks the gallery index for every folder named "Reels" that holds a file.
     * This finds folders even when the folder walk cannot see them.
     */
    private fun mediaStoreReelsFolders(context: Context, primary: File?): List<Pair<File, File>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val result = ArrayList<Pair<File, File>>()
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.VOLUME_NAME
        )
        try {
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("%$FOLDER_NAME/%"),
                null
            )?.use { cursor ->
                val relCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val volCol = cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                if (relCol < 0) return@use
                while (cursor.moveToNext()) {
                    val rel = cursor.getString(relCol) ?: continue
                    val volume = if (volCol >= 0) cursor.getString(volCol) else null
                    val parts = rel.trim('/').split('/')
                    if (parts.isEmpty() || !parts.last().equals(FOLDER_NAME, ignoreCase = true)) continue
                    val root: File? = if (volume == null || volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) {
                        primary ?: Environment.getExternalStorageDirectory()
                    } else {
                        File("/storage", volume)
                    }
                    if (root == null) continue
                    val folder = File(root, parts.joinToString("/"))
                    if (folder.isDirectory) result.add(folder to root)
                }
            }
        } catch (e: Exception) {
            // The folder walk below still runs.
        }
        return result
    }

    /** Main shared storage plus any SD card, as top-level folders. */
    private fun storageRoots(context: Context): List<File> {
        val roots = LinkedHashSet<File>()
        Environment.getExternalStorageDirectory()?.let { if (it.isDirectory) roots.add(it) }
        val dirs = ArrayList<File>()
        dirs.addAll(context.getExternalFilesDirs(null).filterNotNull())
        dirs.addAll(context.getExternalMediaDirs().filterNotNull())
        for (dir in dirs) {
            val path = dir.absolutePath
            val cut = path.indexOf("/Android/")
            if (cut > 0) roots.add(File(path.substring(0, cut)))
        }
        return roots.filter { it.isDirectory && it.canRead() }
    }

    /** The Referer header each video server expects. A wrong one can get the request refused (403). */
    private fun refererFor(videoUrl: String): String? = when {
        videoUrl.contains("cdninstagram", true) || videoUrl.contains("fbcdn", true) -> "https://www.instagram.com/"
        videoUrl.contains("googlevideo", true) -> "https://www.youtube.com/"
        videoUrl.contains("twimg", true) || videoUrl.contains("x.com", true) || videoUrl.contains("twitter.com", true) -> "https://x.com/"
        else -> null
    }

    /**
     * Downloads [videoUrl] into [folder] and returns the saved file.
     * [onProgress] is called from the calling thread with (bytes downloaded, total bytes or -1).
     */
    fun download(
        videoUrl: String,
        folder: File,
        fileName: String,
        onProgress: (Long, Long) -> Unit
    ): File {
        if (!folder.isDirectory && !folder.mkdirs()) {
            throw IOException("Couldn't create the folder ${folder.absolutePath}")
        }
        val target = File(folder, fileName)
        val part = File(folder, "$fileName.part")
        val conn = (URL(videoUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            // Send only the referer that matches the video's own site.
            refererFor(videoUrl)?.let { setRequestProperty("Referer", it) }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Download failed: the server answered HTTP $code")
            val total = conn.contentLengthLong
            var got = 0L
            var reported = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (got - reported >= 256 * 1024) {
                            reported = got
                            onProgress(got, total)
                        }
                    }
                }
            }
            if (got == 0L) throw IOException("the server sent an empty file")
            onProgress(got, total)
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        return target
    }

    /** A finished save. [note] is shown to the user when something is worth knowing. */
    class Saved(val file: File, val note: String?)

    /** What was found when the saved file was opened. */
    class VideoInfo(val durationMs: Long, val hasAudio: Boolean)

    /**
     * Instagram sends a reel as two files: video without sound, and sound without video.
     * Downloads both and joins them into one MP4. If the audio can't be fetched or merged,
     * the video-only file is saved instead and [Saved.note] says so.
     */
    fun downloadAndMux(
        videoUrl: String,
        audioUrl: String,
        folder: File,
        fileName: String,
        onProgress: (Long, Long) -> Unit
    ): Saved {
        val target = File(folder, fileName)
        val videoTmp = download(videoUrl, folder, ".$fileName.v.tmp", onProgress)
        var audioTmp: File? = null
        try {
            audioTmp = download(audioUrl, folder, ".$fileName.a.tmp", onProgress)
            mux(videoTmp, audioTmp, target)
            return Saved(target, null)
        } catch (e: Exception) {
            target.delete()
            if (!videoTmp.renameTo(target)) videoTmp.copyTo(target, overwrite = true)
            return Saved(target, "Saved without sound: the audio part couldn't be merged.")
        } finally {
            videoTmp.delete()
            audioTmp?.delete()
        }
    }

    /** Copies the video track of [video] and the audio track of [audio] into one MP4 file. */
    private fun mux(video: File, audio: File, out: File) {
        val videoEx = AndroidExtractor()
        val audioEx = AndroidExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            videoEx.setDataSource(video.absolutePath)
            audioEx.setDataSource(audio.absolutePath)
            val vTrack = trackIndex(videoEx, "video/")
            val aTrack = trackIndex(audioEx, "audio/")
            if (vTrack < 0 || aTrack < 0) throw IOException("a stream has no usable track")

            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            videoEx.selectTrack(vTrack)
            audioEx.selectTrack(aTrack)
            val vOut = muxer.addTrack(videoEx.getTrackFormat(vTrack))
            val aOut = muxer.addTrack(audioEx.getTrackFormat(aTrack))
            muxer.start()
            started = true
            copySamples(videoEx, muxer, vOut)
            copySamples(audioEx, muxer, aOut)
        } finally {
            try { if (started) muxer?.stop() } catch (e: Exception) { /* nothing was written */ }
            try { muxer?.release() } catch (e: Exception) { }
            videoEx.release()
            audioEx.release()
        }
    }

    private fun trackIndex(ex: AndroidExtractor, mimePrefix: String): Int {
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun copySamples(ex: AndroidExtractor, muxer: MediaMuxer, track: Int) {
        val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buffer.clear()
            val size = ex.readSampleData(buffer, 0)
            if (size < 0) break
            val flags = if (ex.sampleFlags and AndroidExtractor.SAMPLE_FLAG_SYNC != 0)
                MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, ex.sampleTime, flags)
            muxer.writeSampleData(track, buffer, info)
            ex.advance()
        }
    }

    /**
     * Opens the saved file and checks it really is a video with a picture.
     * A file that isn't is deleted and an error is thrown, so the app never says "Saved"
     * for something that won't show up in the Gallery.
     */
    fun verifyVideo(file: File): VideoInfo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (!hasVideo) {
                file.delete()
                throw IOException(
                    "The file that was downloaded has no picture (audio only), so it was not saved. Tap Download to try again."
                )
            }
            return VideoInfo(duration, hasAudio)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            file.delete()
            throw IOException("The downloaded file isn't a playable video, so it was removed. Tap Download to try again.")
        } finally {
            try { retriever.release() } catch (e: Exception) { }
        }
    }

    /** Asks the gallery and Files app to show the saved video right away. */
    fun scan(context: Context, file: File) {
        try {
            MediaScannerConnection.scanFile(
                context, arrayOf(file.absolutePath), arrayOf("video/mp4"), null
            )
        } catch (e: Exception) {
            // The file is saved; the gallery will pick it up on its next scan.
        }
    }
}
