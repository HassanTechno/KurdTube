package com.techno.kurdtube.backend.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.techno.kurdtube.backend.analytics.AnalyticsManager
import com.techno.kurdtube.backend.library.Song
import com.techno.kurdtube.backend.utils.LOG
import org.json.JSONObject

class PlayerManager(
    private val analytics: AnalyticsManager? = null,
) {
    private val playerState = PlayerState()

    private var appContext: Context? = null

    private var tick = 0L

    /** True while the saved song is being restored; the restore must not overwrite it. */
    private var restoringPlayback = false

    private val playbackPreferences
        get() = appContext?.getSharedPreferences(PLAYBACK_PREFERENCES, Context.MODE_PRIVATE)

    fun getPlayerState(): PlayerState = playerState

    private lateinit var player: MediaController

    private lateinit var playerFuture: ListenableFuture<MediaController>

    // MediaController is thread-confined to the main thread, so all position reads
    // and playback-state saves have to happen here as well.
    private val mainHandler = Handler(Looper.getMainLooper())

    private val positionTicker =
        object : Runnable {
            override fun run() {
                if (this@PlayerManager::player.isInitialized) {
                    if (playerState.isPlaying) {
                        // Read the real position instead of adding a second, so a seek
                        // or a delay in the service does not make the shown time drift.
                        playerState.position = player.currentPosition
                    }
                }

                tick++
                if (tick % SAVE_POSITION_INTERVAL_TICKS == 0L) {
                    savePlaybackState()
                }

                mainHandler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }

    fun load(context: Context) {
        LOG("loadPlayer")
        appContext = context.applicationContext

        val componentName = ComponentName(context, PlayerService::class.java)
        val sessionToken = SessionToken(context, componentName)
        playerFuture = MediaController.Builder(context, sessionToken).buildAsync()
        playerFuture.addListener(
            {
                player = playerFuture.get()
                init(player)
            },
            MoreExecutors.directExecutor(),
        )

        mainHandler.removeCallbacks(positionTicker)
        mainHandler.postDelayed(positionTicker, TICK_INTERVAL_MS)
    }

    fun unload() {
        LOG("unloadPlayer")
        mainHandler.removeCallbacks(positionTicker)
        savePlaybackState()
        MediaController.releaseFuture(playerFuture)
    }

    private fun init(player: Player) {
        player.addListener(
            object : Player.Listener {
                override fun onMediaItemTransition(
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                    super.onMediaItemTransition(mediaItem, reason)
                    playerState.currentSong = getSongFromMediaItem(mediaItem)
                    if (playerState.currentSong != null) {
                        savePlaybackState()
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    super.onIsPlayingChanged(playing)
                    playerState.isPlaying = playing
                    if (!playing) {
                        savePlaybackState()
                    }
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    super.onPositionDiscontinuity(oldPosition, newPosition, reason)
                    playerState.position = player.currentPosition // newPosition.positionMs buggy
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    super.onPlaybackStateChanged(playbackState)
                    val duration = player.duration.takeUnless { it == C.TIME_UNSET } ?: 0L
                    playerState.duration = duration
                }

                override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                    super.onShuffleModeEnabledChanged(shuffleModeEnabled)
                    playerState.isShuffle = shuffleModeEnabled
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    super.onRepeatModeChanged(repeatMode)
                    playerState.isRepeat = repeatMode == Player.REPEAT_MODE_ALL
                }
            },
        )

        player.repeatMode = Player.REPEAT_MODE_ALL

        playerState.currentSong = getSongFromMediaItem(player.currentMediaItem)
        playerState.isPlaying = player.isPlaying
        playerState.position = player.currentPosition
        playerState.duration = player.duration.takeUnless { it == C.TIME_UNSET } ?: 0L
        playerState.isShuffle = player.shuffleModeEnabled
        playerState.isRepeat = player.repeatMode == Player.REPEAT_MODE_ALL

        // The player service does not keep a queue across a process restart. Restore
        // the last song and position as a paused item, so the Player screen opens
        // where the user stopped and the play button continues from there.
        if (player.currentMediaItem == null) {
            restorePlaybackState(player)
        }
    }

    private fun savePlaybackState() {
        if (restoringPlayback) return
        val context = appContext ?: return
        val song = playerState.currentSong ?: return

        val position =
            if (this::player.isInitialized) {
                player.currentPosition.coerceAtLeast(0L)
            } else {
                playerState.position.coerceAtLeast(0L)
            }

        context
            .getSharedPreferences(PLAYBACK_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_SONG, song.toJson().toString())
            .putLong(KEY_LAST_POSITION, position)
            .apply()
    }

    private fun restorePlaybackState(player: Player) {
        val context = appContext ?: return
        val preferences =
            context.getSharedPreferences(PLAYBACK_PREFERENCES, Context.MODE_PRIVATE)
        val songJson = preferences.getString(KEY_LAST_SONG, null) ?: return
        val song =
            runCatching { Song.fromJson(JSONObject(songJson)) }.getOrNull() ?: return
        val position = preferences.getLong(KEY_LAST_POSITION, 0L).coerceAtLeast(0L)

        restoringPlayback = true
        try {
            player.setMediaItem(getMediaItemFromSong(song))
            player.prepare()
            if (position > 0L) player.seekTo(position)

            playerState.currentSong = song
            playerState.position = position
            playerState.duration = player.duration.takeUnless { it == C.TIME_UNSET } ?: 0L
        } finally {
            restoringPlayback = false
        }
    }

    fun play(
        songList: List<Song>,
        song: Song? = null,
        shuffle: Boolean? = null,
    ) {
        if (shuffle != null) {
            player.shuffleModeEnabled = shuffle
        }

        val mediaItems = getMediaItemsFromSongList(songList)
        player.setMediaItems(mediaItems)

        if (song != null) {
            val songIndex =
                mediaItems.indexOfFirst { item -> item.mediaId == song.contentUri.toString() }
            if (songIndex != -1) {
                player.seekTo(songIndex, 0L)
            }
        }

        player.prepare()
        player.play()

        analytics?.logSongPlay(
            shuffle = player.shuffleModeEnabled,
            queueSize = songList.size,
        )
    }

    fun handlePlayerAction(
        action: PlayerAction,
        args: Any?,
    ) {
        when (action) {
            PlayerAction.PREVIOUS -> {
                player.seekToPreviousMediaItem()
            }

            PlayerAction.NEXT -> {
                player.seekToNextMediaItem()
            }

            PlayerAction.PLAY_PAUSE -> {
                if (player.isPlaying) {
                    player.pause()
                } else {
                    player.play()
                }
            }

            PlayerAction.SHUFFLE -> {
                player.shuffleModeEnabled = !player.shuffleModeEnabled
            }

            PlayerAction.REPEAT -> {
                player.repeatMode =
                    if (player.repeatMode == Player.REPEAT_MODE_ALL) {
                        Player.REPEAT_MODE_OFF
                    } else {
                        Player.REPEAT_MODE_ALL
                    }
            }

            PlayerAction.SEEK -> {
                val position = args as Long
                player.seekTo(position)
                playerState.position = position
                savePlaybackState()
            }
        }
    }

    private fun getSongFromMediaItem(mediaItem: MediaItem?): Song? {
        val songJson = mediaItem?.mediaMetadata?.extras?.getString("song") ?: return null
        return Song.fromJson(JSONObject(songJson))
    }

    private fun getMediaItemFromSong(song: Song): MediaItem {
        val bundle = Bundle()
        bundle.putString("song", song.toJson().toString())
        val metadata =
            MediaMetadata
                .Builder()
                .setArtist(song.artist)
                .setTitle(song.title)
                .setExtras(bundle)
                .build()
        return MediaItem
            .Builder()
            .setUri(song.contentUri)
            .setMediaId(song.contentUri.toString())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun getMediaItemsFromSongList(songList: List<Song>): List<MediaItem> =
        songList.map { song ->
            getMediaItemFromSong(song)
        }

    private companion object {
        const val PLAYBACK_PREFERENCES = "playback"
        const val KEY_LAST_SONG = "last_song"
        const val KEY_LAST_POSITION = "last_position"
        const val TICK_INTERVAL_MS = 1000L
        const val SAVE_POSITION_INTERVAL_TICKS = 5L
    }
}
