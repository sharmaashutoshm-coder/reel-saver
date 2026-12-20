package com.reelsaver.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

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
     * Searches the shared storage (main storage and any SD card) for an existing folder named "Reels".
     * Returns the best match, or null when no such folder exists.
     * A "Movies/Reels" folder created by an older version of this app is used only when nothing else exists.
     */
    fun findReelsFolder(context: Context): Destination? {
        val primary = Environment.getExternalStorageDirectory()
        val fallbackPath = defaultDestination().folder.absolutePath

        class Candidate(val folder: File, val label: String, val files: Int, val isFallback: Boolean)

        val candidates = ArrayList<Candidate>()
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
                if (name.startsWith(".") || name.equals("Android", ignoreCase = true)) continue
                if (name.equals(FOLDER_NAME, ignoreCase = true)) {
                    val rel = child.absolutePath.removePrefix(root.absolutePath).trimStart('/')
                    val label = if (root.absolutePath == primary?.absolutePath) rel else "${root.name}/$rel"
                    val files = try {
                        child.listFiles()?.count { it.isFile && !it.name.endsWith(".part") } ?: 0
                    } catch (e: Exception) {
                        0
                    }
                    candidates.add(Candidate(child, label, files, child.absolutePath == fallbackPath))
                } else {
                    queue.add(child to root)
                }
            }
        }

        // Prefer the user's own folder over the old fallback, then the folder that already holds the most files.
        candidates.sortWith(
            compareBy<Candidate> { it.isFallback }
                .thenByDescending { it.files }
                .thenBy { it.folder.absolutePath.length }
        )
        return candidates.firstOrNull()?.let { Destination(it.folder, it.label) }
    }

    /** Main shared storage plus any SD card, as top-level folders. */
    private fun storageRoots(context: Context): List<File> {
        val roots = LinkedHashSet<File>()
        Environment.getExternalStorageDirectory()?.let { if (it.isDirectory) roots.add(it) }
        for (dir in context.getExternalFilesDirs(null)) {
            if (dir == null) continue
            val path = dir.absolutePath
            val cut = path.indexOf("/Android/")
            if (cut > 0) roots.add(File(path.substring(0, cut)))
        }
        return roots.filter { it.isDirectory && it.canRead() }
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
            setRequestProperty("Referer", "https://www.instagram.com/")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("the server answered HTTP $code")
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

    /** Asks the gallery and Files app to show the saved video right away. */
    fun scan(context: Context, file: File) {
        try {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("video/mp4"), null)
        } catch (e: Exception) {
            // The file is saved; the gallery will pick it up on its next scan.
        }
    }
}
