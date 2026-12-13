package com.techno.kurdtube.backend.utils

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes download diagnostics to `download.log` in the app's external files directory.
 *
 * `Log.d` is stripped from release builds (minifyEnabled), so a download that fails on a
 * user's device leaves nothing behind to inspect. Appending a few lines to a file the user
 * can pull from the device (or that a crash reporter can attach) is enough to tell a
 * googlevideo 403 apart from a proxy or a storage problem.
 *
 * Logging must never break a download: every failure is swallowed.
 */
object DownloadLog {

    private const val FILE_NAME = "download.log"
    private const val MAX_BYTES = 128L * 1024L

    fun append(context: Context, message: String) {
        try {
            val directory = context.getExternalFilesDir(null) ?: context.filesDir
            val file = File(directory, FILE_NAME)

            // a fresh file keeps the log readable and bounded
            if (file.length() > MAX_BYTES) {
                file.delete()
            }

            file.appendText("${timestamp()} $message\n")
        } catch (_: Throwable) {
            // diagnostics are best effort only
        }
    }

    private fun timestamp(): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
    }
}
