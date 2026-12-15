package com.techno.kurdtube.backend.download

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.techno.kurdtube.backend.library.Song
import com.techno.kurdtube.backend.utils.LOG

/** The stage of a playlist download; the playlist is only created after the last song. */
enum class PlaylistStage {
    NONE,
    RESOLVING,
    DOWNLOADING,
    CREATING,
    COMPLETED,
}

enum class PlaylistItemState {
    PENDING,
    DOWNLOADING,
    COMPLETED,
    FAILED,
}

data class PlaylistDownloadItem(
    val title: String,
    val state: PlaylistItemState = PlaylistItemState.PENDING,
    /** The finished file; set as soon as this song is downloaded, so it can be played. */
    val song: Song? = null,
)

class YoutubeDownloadState {
    init {
        LOG("init YoutubeDownloadState")
    }

    var active by mutableStateOf(false)

    /** The user dismissed the progress dialog; the download keeps running. */
    var hidden by mutableStateOf(false)

    /** The file is downloaded and is being converted to MP3 in the background. */
    var processing by mutableStateOf(false)
    var fileName by mutableStateOf("")
    var progressBytes by mutableStateOf(0L)
    var sizeBytes by mutableStateOf(0L)
    var startTime by mutableStateOf(0L)
    var speedBytesPerSecond by mutableStateOf(0L)

    /** Set while a whole playlist is downloaded, otherwise empty. */
    var playlistName by mutableStateOf("")
    var playlistIndex by mutableStateOf(0)
    var playlistCount by mutableStateOf(0)

    /** Playlist UI state. The songs are only listed under the pending playlist row. */
    var playlistStage by mutableStateOf(PlaylistStage.NONE)
    var playlistItems by mutableStateOf(emptyList<PlaylistDownloadItem>())

    private var lastUpdateTime = 0L

    val progressPercent: Float
        get() =
            if (sizeBytes > 0L && progressBytes > 0L) {
                (progressBytes * 100L / sizeBytes).toFloat() / 100f
            } else {
                0f
            }

    val progressMB: Float
        get() = progressBytes.coerceAtLeast(0L) / 1000000f

    val sizeMB: Float
        get() = sizeBytes / 1000000f

    val speedMBPS: Float
        get() = speedBytesPerSecond / 1000000f

    val error: Boolean
        get() = progressBytes < 0L

    /** Progress of the whole playlist; completed and failed songs both count as done. */
    val playlistOverallProgress: Float
        get() {
            val total = playlistItems.size.takeIf { it > 0 } ?: playlistCount
            if (total <= 0) return 0f
            if (playlistStage == PlaylistStage.CREATING ||
                playlistStage == PlaylistStage.COMPLETED
            ) {
                return 1f
            }

            val finished =
                playlistItems.count {
                    it.state == PlaylistItemState.COMPLETED ||
                        it.state == PlaylistItemState.FAILED
                }
            val currentItem = playlistItems.getOrNull(playlistIndex - 1)
            val current =
                if (playlistStage == PlaylistStage.DOWNLOADING &&
                    currentItem?.state == PlaylistItemState.DOWNLOADING
                ) {
                    progressPercent.coerceIn(0f, 1f)
                } else {
                    0f
                }

            return ((finished + current) / total).coerceIn(0f, 1f)
        }

    /** The fill of one song row; the current row follows the byte progress. */
    fun playlistItemProgress(index: Int): Float {
        val item = playlistItems.getOrNull(index) ?: return 0f

        return when (item.state) {
            PlaylistItemState.COMPLETED, PlaylistItemState.FAILED -> {
                1f
            }

            PlaylistItemState.DOWNLOADING -> {
                if (index + 1 == playlistIndex) progressPercent.coerceIn(0f, 1f) else 0f
            }

            PlaylistItemState.PENDING -> {
                0f
            }
        }
    }

    /** Resets the state for a new download. Call on the main thread. */
    fun prepare(
        name: String,
        size: Long,
    ) {
        fileName = name
        sizeBytes = if (size > 0L) size else 0L
        progressBytes = 0L
        speedBytesPerSecond = 0L
        startTime = System.currentTimeMillis()
        lastUpdateTime = startTime
        hidden = false
        processing = false
        playlistName = ""
        playlistIndex = 0
        playlistCount = 0
        playlistStage = PlaylistStage.NONE
        playlistItems = emptyList()
        active = true
    }

    /** Resets the state for a playlist download and keeps the dialog open between songs. */
    fun preparePlaylist(
        name: String,
        count: Int,
    ) {
        prepare(name = name, size = 0L)
        playlistName = name
        playlistIndex = 0
        playlistCount = count
        playlistStage = PlaylistStage.RESOLVING
        playlistItems = emptyList()
    }

    /** Fills the pending rows as soon as the full playlist is resolved. */
    fun setPlaylistTitles(titles: List<String>) {
        playlistItems =
            titles.map { title ->
                PlaylistDownloadItem(title = title, state = PlaylistItemState.PENDING)
            }
        playlistCount = titles.size
    }

    fun setPlaylistItemState(
        index: Int,
        state: PlaylistItemState,
        song: Song? = null,
    ) {
        val item = playlistItems.getOrNull(index) ?: return
        if (item.state == state && song == null) return

        playlistItems =
            playlistItems.toMutableList().apply {
                this[index] = item.copy(state = state, song = song ?: item.song)
            }
    }

    /**
     * Switches the progress dialog to the next song of a playlist. The hidden state is kept,
     * so a dialog that the user dismissed does not open for every song again.
     */
    fun preparePlaylistSong(
        name: String,
        size: Long,
        index: Int,
        count: Int,
    ) {
        val wasHidden = hidden
        fileName = name
        sizeBytes = if (size > 0L) size else 0L
        progressBytes = 0L
        speedBytesPerSecond = 0L
        startTime = System.currentTimeMillis()
        lastUpdateTime = startTime
        processing = false
        hidden = wasHidden
        playlistIndex = index
        playlistCount = count
        playlistStage = PlaylistStage.DOWNLOADING
        active = true
        setPlaylistItemState(index - 1, PlaylistItemState.DOWNLOADING)
    }

    /** All songs are downloaded; the playlist file is being written now. */
    fun markPlaylistCreating() {
        playlistIndex = playlistCount
        playlistStage = PlaylistStage.CREATING
    }

    /** The playlist file exists; show a short success animation before closing. */
    fun markPlaylistCompleted() {
        playlistStage = PlaylistStage.COMPLETED
    }

    /** Closes the progress dialog without cancelling the running download. */
    fun hide() {
        if (!active) return
        hidden = true
    }

    /** Call on the main thread. */
    fun updateProgress(
        downloadedBytes: Long,
        totalBytes: Long,
    ) {
        val now = System.currentTimeMillis()
        val deltaBytes = downloadedBytes - progressBytes.coerceAtLeast(0L)
        val deltaTime = now - lastUpdateTime

        if (deltaBytes > 0L && deltaTime > 0L) {
            val currentSpeed = deltaBytes * 1000f / deltaTime
            speedBytesPerSecond =
                if (speedBytesPerSecond <= 0L) {
                    currentSpeed.toLong()
                } else {
                    // smoothed, so a single fast read does not make the shown speed jump
                    (speedBytesPerSecond * 0.75f + currentSpeed * 0.25f).toLong()
                }
        }

        lastUpdateTime = now
        progressBytes = downloadedBytes
        if (totalBytes > 0L) sizeBytes = totalBytes
    }

    fun finish() {
        active = false
        speedBytesPerSecond = 0L
    }

    /** Closes the playlist progress after the playlist was added to the library. */
    fun finishPlaylist() {
        active = false
        processing = false
        hidden = false
        speedBytesPerSecond = 0L
        playlistName = ""
        playlistIndex = 0
        playlistCount = 0
        playlistStage = PlaylistStage.NONE
        playlistItems = emptyList()
    }

    fun fail() {
        active = false
        processing = false
        hidden = false
        speedBytesPerSecond = 0L
        progressBytes = -1L
    }
}
