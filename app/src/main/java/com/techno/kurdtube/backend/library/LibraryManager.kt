package com.techno.kurdtube.backend.library

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.techno.kurdtube.backend.mediastore.MediaStoreManager
import com.techno.kurdtube.backend.permission.FilePermissionManager
import com.techno.kurdtube.backend.permission.FilePermissionRequest
import com.techno.kurdtube.backend.utils.async
import com.techno.kurdtube.backend.utils.sync

class LibraryManager(
    private val context: Context,
) {
    private val mediaStoreManager = MediaStoreManager(context)

    // songs ==================================================================

    val songManager = SongManager(context, mediaStoreManager)

    // library state

    private val songsStateList = mutableStateListOf<Song>()

    /**
     * Songs that were downloaded as part of a playlist. They stay in
     * [songsStateList] so playlists can still resolve them, but the Songs tab does
     * not list them again.
     */
    private val hiddenSongsPreferences by
        lazy(LazyThreadSafetyMode.NONE) {
            context.getSharedPreferences("library", Context.MODE_PRIVATE)
        }

    private var hiddenSongUrisState by mutableStateOf(loadHiddenSongUris())

    fun getSongs(): List<Song> {
        val hidden = hiddenSongUrisState
        return if (hidden.isEmpty()) {
            songsStateList
        } else {
            songsStateList.filter { it.contentUri.toString() !in hidden }
        }
    }

    /** Every song, including the songs that only belong to a downloaded playlist. */
    fun getAllSongs(): List<Song> = songsStateList

    /** Hides the songs of a downloaded playlist from the Songs tab. */
    fun hideSongsFromSongsTab(songs: List<Song>) {
        if (songs.isEmpty()) return

        val hidden = hiddenSongUrisState + songs.map { it.contentUri.toString() }
        hiddenSongUrisState = hidden
        hiddenSongsPreferences.edit().putStringSet(HIDDEN_SONGS_KEY, hidden).apply()
    }

    /**
     * Makes the songs of a deleted playlist visible again, so deleting the playlist
     * does not leave inaccessible files in the library.
     */
    fun showSongsInSongsTab(songs: List<Song>) {
        if (songs.isEmpty()) return

        val hidden = hiddenSongUrisState - songs.map { it.contentUri.toString() }.toSet()
        hiddenSongUrisState = hidden
        hiddenSongsPreferences.edit().putStringSet(HIDDEN_SONGS_KEY, hidden).apply()
    }

    private fun loadHiddenSongUris(): Set<String> =
        hiddenSongsPreferences
            .getStringSet(HIDDEN_SONGS_KEY, emptySet())
            ?.toSet()
            ?: emptySet()

    private fun forgetHiddenSong(song: Song) {
        val uri = song.contentUri.toString()
        if (uri !in hiddenSongUrisState) return

        val hidden = hiddenSongUrisState - uri
        hiddenSongUrisState = hidden
        hiddenSongsPreferences.edit().putStringSet(HIDDEN_SONGS_KEY, hidden).apply()
    }

    fun addToSongs(
        song: Song,
        removedUris: Set<Uri> = emptySet(),
    ) {
        if (removedUris.isNotEmpty()) {
            songsStateList.removeAll { it.contentUri in removedUris }
        }

        val existingIndex = songsStateList.indexOfFirst { it.contentUri == song.contentUri }
        if (existingIndex >= 0) {
            songsStateList[existingIndex] = song
        } else {
            songsStateList.add(song)
        }
    }

    fun replaceSongs(songs: List<Song>) {
        songsStateList.clear()
        songsStateList.addAll(songs.distinctBy { it.contentUri })
    }

    /** Finds a still-existing library file that was downloaded from [videoId]. */
    fun findDownloadedSong(videoId: String): Song? {
        val uris =
            runCatching { databaseManager.findSongUris(videoId) }
                .getOrDefault(emptyList<Uri>())

        val uri = uris.firstOrNull { songManager.exists(it) } ?: return null
        return runCatching { songManager.getSingleSong(uri) }.getOrNull()
    }

    // edit state

    private var editSongState by mutableStateOf(null as Song?)

    fun openEditSongDialog(song: Song) {
        editSongState = song
    }

    fun closeEditSongDialog() {
        editSongState = null
    }

    fun getEditSong(): Song? = editSongState

    // load/delete/rename

    fun loadLibrary() {
        async {
            val songs = songManager.getAllSongs()
            sync { replaceSongs(songs) }
        }
    }

    fun deleteSong(song: Song) {
        async {
            filePermissionManager.handleSecurityException(
                f = {
                    val rowsDeleted = songManager.deleteSong(song.contentUri)
                    if (rowsDeleted == 1) {
                        songsStateList.remove(song)
                        forgetHiddenSong(song)
                    }
                },
                onSecurityException = {
                    filePermissionManager.setRequest(
                        FilePermissionRequest(it) { success ->
                            if (success) deleteSong(song)
                        },
                    )
                },
            )
        }
    }

    fun renameSong(
        song: Song,
        newFileName: String,
    ) {
        async {
            filePermissionManager.handleSecurityException(
                f = {
                    val rowsUpdated = songManager.renameSong(song.contentUri, newFileName)
                    if (rowsUpdated == 1) {
                        val updatedSong = songManager.getSingleSong(song.contentUri)
                        songsStateList[songsStateList.indexOf(song)] = updatedSong
                    }
                },
                onSecurityException = {
                    filePermissionManager.setRequest(
                        FilePermissionRequest(it) { success ->
                            if (success) renameSong(song, newFileName)
                        },
                    )
                },
            )
        }
    }

    // playlists ==================================================================

    private val playlistManager = PlaylistManager(context, mediaStoreManager)

    // library state

    private val playlistsStateList = mutableStateListOf<Playlist>()

    fun getPlaylists(): List<Playlist> = playlistsStateList

    // create state

    private var createPlaylistDialogOpenState by mutableStateOf(false)

    fun openCreatePlaylistDialog() {
        createPlaylistDialogOpenState = true
    }

    fun closeCreatePlaylistDialog() {
        createPlaylistDialogOpenState = false
    }

    fun isCreatePlaylistDialogOpen(): Boolean = createPlaylistDialogOpenState

    // edit playlist

    private var editPlaylistState by mutableStateOf(null as Playlist?)

    fun openEditPlaylistDialog(playlist: Playlist) {
        loadPlaylistSongs(playlist) { songs ->
            playlist.songs = songs
            editPlaylistState = playlist
        }
    }

    fun closeEditPlaylistDialog() {
        editPlaylistState = null
    }

    fun getEditPlaylist(): Playlist? = editPlaylistState

    // load/create/delete playlists

    fun loadPlaylists() {
        async {
            val playlists = playlistManager.getAllPlaylists()
            playlistsStateList.clear()
            playlistsStateList.addAll(playlists)
        }
    }

    fun loadPlaylistSongs(
        playlist: Playlist,
        onLoad: (songs: List<Song>?) -> Unit,
    ) {
        async {
            val playlistSongUris = playlistManager.readPlaylist(playlist.uri)
            if (playlistSongUris == null) {
                onLoad(null)
                return@async
            }
            val songs =
                songsStateList.filter { playlistSongUris.contains(it.contentUri.toString()) }
            onLoad(songs)
        }
    }

    fun createPlaylist(
        name: String,
        songUris: List<String>,
        onCreated: (Playlist?) -> Unit = {},
    ) {
        val playlistName = sanitizePlaylistName(name)

        async {
            val playlist =
                runCatching {
                    val uri =
                        playlistManager.createPlaylist(playlistName, songUris)
                            ?: return@runCatching null
                    playlistManager.getSinglePlaylist(uri)
                }.getOrNull()

            sync {
                if (playlist != null) {
                    playlistsStateList.add(playlist)
                }
                onCreated(playlist)
            }
        }
    }

    /** A playlist title can contain characters that MediaStore does not accept. */
    private fun sanitizePlaylistName(name: String): String {
        val cleaned =
            name
                .replace(ILLEGAL_PLAYLIST_NAME_CHARS, " ")
                .replace(WHITESPACES, " ")
                .trim()
                .trim('.')

        return cleaned.take(MAX_PLAYLIST_NAME_LENGTH).ifBlank { FALLBACK_PLAYLIST_NAME }
    }

    fun deletePlaylist(playlistFile: Playlist) {
        async {
            val playlistSongUris =
                playlistManager.readPlaylist(playlistFile.uri)?.toSet() ?: emptySet()

            filePermissionManager.handleSecurityException(
                f = {
                    val rowsDeleted = playlistManager.deletePlaylist(playlistFile.uri)
                    if (rowsDeleted == 1) {
                        playlistsStateList.remove(playlistFile)

                        // Songs that were only hidden because of this playlist become
                        // normal library songs again.
                        showSongsInSongsTab(
                            songsStateList.filter {
                                it.contentUri.toString() in playlistSongUris
                            },
                        )
                    }
                },
                onSecurityException = {
                    filePermissionManager.setRequest(
                        FilePermissionRequest(it) { success ->
                            if (success) deletePlaylist(playlistFile)
                        },
                    )
                },
            )
        }
    }

    // database ==================================================================

    val databaseManager = DatabaseManager(context, mediaStoreManager)

    // file permission ==================================================================

    val filePermissionManager = FilePermissionManager()

    private companion object {
        const val HIDDEN_SONGS_KEY = "hidden_playlist_song_uris"
        const val MAX_PLAYLIST_NAME_LENGTH = 120
        const val FALLBACK_PLAYLIST_NAME = "Playlist"

        val ILLEGAL_PLAYLIST_NAME_CHARS = Regex("""[\\/:*?"<>|]""")
        val WHITESPACES = Regex("\\s+")
    }
}
