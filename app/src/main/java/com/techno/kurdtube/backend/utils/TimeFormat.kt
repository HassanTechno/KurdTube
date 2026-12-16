package com.techno.kurdtube.backend.utils

import java.util.Locale

/**
 * Formats elapsed seconds for the player and the cut dialog.
 *
 * The app locale can be Sorani, whose digits are normally rendered with
 * Arabic-Indic glyphs, and the bundled Rudaw font has no Latin digit mappings.
 * The player must still show the familiar 0-9 digits, so the format locale is
 * pinned to [Locale.US] instead of using the current app locale.
 */
object TimeFormat {
    /** Matches Android's [android.text.format.DateUtils.formatElapsedTime] layout. */
    fun elapsedTime(totalSeconds: Long): String {
        val seconds = totalSeconds.coerceAtLeast(0L)
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainingSeconds = seconds % 60

        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, remainingSeconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, remainingSeconds)
        }
    }
}
