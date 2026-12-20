package com.reelsaver.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment

object Downloads {
    /** Queues a video download into Movies/ReelSaver. Shows a notification when finished. */
    fun enqueueVideo(context: Context, videoUrl: String, fileName: String) {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(videoUrl))
            .setTitle(fileName)
            .setMimeType("video/mp4")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "ReelSaver/$fileName")
        dm.enqueue(request)
    }
}
