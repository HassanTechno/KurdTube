package com.techno.kurdtube.backend.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.techno.kurdtube.MainActivity
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.notification.AppNotificationIcons
import com.techno.kurdtube.backend.utils.LOG

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerService :
    MediaSessionService(),
    MediaSession.Callback {
    private lateinit var mediaSession: MediaSession

    private var artworkBytes: ByteArray? = null

    override fun onCreate() {
        LOG("onCreate PlayerService")
        super.onCreate()
        artworkBytes = AppNotificationIcons.artworkBytes(this)
        val notificationProvider =
            DefaultMediaNotificationProvider
                .Builder(this)
                .build()
                .apply { setSmallIcon(R.drawable.ic_stat_kurdtube) }
        setMediaNotificationProvider(notificationProvider)

        val player = ExoPlayer.Builder(this).build()
        mediaSession =
            MediaSession
                .Builder(this, player)
                .setCallback(this)
                .setSessionActivity(getActivityPendingIntent())
                .build()
    }

    override fun onDestroy() {
        LOG("onDestroy PlayerService")
        mediaSession.player.release()
        mediaSession.release()
        super.onDestroy()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = mediaSession

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val artwork = artworkBytes
        val updatedMediaItems =
            mediaItems
                .map { item ->
                    val metadata =
                        if (artwork != null) {
                            item.mediaMetadata
                                .buildUpon()
                                .setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                                .build()
                        } else {
                            item.mediaMetadata
                        }
                    item
                        .buildUpon()
                        .setUri(item.mediaId)
                        .setMediaMetadata(metadata)
                        .build()
                }.toMutableList()
        return Futures.immediateFuture(updatedMediaItems)
    }

    private fun getActivityPendingIntent(): PendingIntent {
        val activityIntent = Intent(this, MainActivity::class.java)
        val flags =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        return PendingIntent.getActivity(this, 111, activityIntent, flags)
    }
}
