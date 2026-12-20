package com.reelsaver.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment

object Downloads {

    /** A file name that won't collide with an earlier download of the same reel. */
    fun fileNameFor(code: String): String = "reel_${code}_${System.currentTimeMillis() / 1000}.mp4"

    /** Queues a video download into Movies/ReelSaver and returns the download id. */
    fun enqueueVideo(context: Context, videoUrl: String, fileName: String): Long {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(videoUrl))
            .setTitle(fileName)
            .setMimeType("video/mp4")
            .addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
            .addRequestHeader("Referer", "https://www.instagram.com/")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "ReelSaver/$fileName")
        return dm.enqueue(request)
    }

    /** Plain-language reason for a failed or paused DownloadManager entry. */
    fun describeReason(reason: Int): String = when {
        reason in 400..599 -> "the server answered HTTP $reason"
        reason == DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "a file with that name already exists"
        reason == DownloadManager.ERROR_INSUFFICIENT_SPACE -> "not enough storage space"
        reason == DownloadManager.ERROR_DEVICE_NOT_FOUND -> "storage not available"
        reason == DownloadManager.ERROR_FILE_ERROR -> "couldn't write the file"
        reason == DownloadManager.ERROR_HTTP_DATA_ERROR -> "network error while downloading"
        reason == DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "too many redirects"
        reason == DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "unexpected server answer"
        reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "waiting for Wi-Fi"
        reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "waiting for a network connection"
        reason == DownloadManager.PAUSED_WAITING_TO_RETRY -> "retrying after an error"
        else -> "code $reason"
    }
}
