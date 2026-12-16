package com.techno.kurdtube.backend.notification

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.techno.kurdtube.R

/**
 * The KurdTube falcon badge: a white falcon on a dark circular badge with a soft
 * ring and transparent corners, so the falcon stays visible on both light and
 * dark media cards and notifications. [R.drawable.ic_stat_kurdtube] is the
 * monochrome silhouette required for the status-bar small icon, while the badge
 * artwork is used as the large icon and media cover.
 */
object AppNotificationIcons {
    private val LARGE_ICON_RESOURCE = R.raw.ic_kurdtube_notification_logo

    private var cachedArtworkBytes: ByteArray? = null
    private var cachedLargeIcon: Bitmap? = null

    /** Raw PNG bytes of the app logo, suitable for MediaMetadata artwork. */
    @Synchronized
    fun artworkBytes(context: Context): ByteArray? {
        cachedArtworkBytes?.let { return it }
        val bytes =
            runCatching {
                context.resources.openRawResource(LARGE_ICON_RESOURCE).use { it.readBytes() }
            }.getOrNull() ?: return null
        cachedArtworkBytes = bytes
        return bytes
    }

    /** Decoded app logo bitmap for NotificationCompat.Builder.setLargeIcon. */
    @Synchronized
    fun largeIcon(context: Context): Bitmap? {
        cachedLargeIcon?.let { return it }
        val bytes = artworkBytes(context) ?: return null
        val bitmap =
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
                ?: return null
        cachedLargeIcon = bitmap
        return bitmap
    }
}
