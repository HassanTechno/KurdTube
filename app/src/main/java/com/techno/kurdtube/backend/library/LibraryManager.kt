package com.techno.kurdtube.backend.library

import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.techno.kurdtube.backend.download.Mp3Converter
import com.techno.kurdtube.backend.mediastore.MediaStoreManager
import com.techno.kurdtube.backend.permission.FilePermissionManager
import com.techno.kurdtube.backend.permission.FilePermissionRequest
import com.techno.kurdtube.backend.utils.LOG
import com.techno.kurdtube.backend.utils.async
import com.techno.kurdtube.backend.utils.sync

data class CutResult(
    val uri: Uri,
    val displayPath: String,
    val suggestedName: String,
)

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

    fun isSongHidden(song: Song): Boolean = song.contentUri.toString() in hiddenSongUrisState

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

        val uri =
            uris.firstOrNull { uri ->
                runCatching { songManager.exists(uri) }.getOrDefault(false)
            } ?: return null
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
        deleteSongs(listOf(song))
    }

    /**
     * Deletes the files and the library rows of [songs]. When [playlistToUpdate] is given,
     * the deleted songs are also removed from that playlist file.
     */
    fun deleteSongs(
        songs: List<Song>,
        playlistToUpdate: Playlist? = null,
        onFinished: (deletedCount: Int) -> Unit = {},
    ) {
        val uniqueSongs = songs.distinctBy { it.contentUri }
        if (uniqueSongs.isEmpty()) {
            onFinished(0)
            return
        }

        async {
            val alreadyGone = mutableListOf<Song>()
            val deletedDirectly = mutableListOf<Song>()
            val needsConsent = mutableListOf<Song>()
            var recoverable: RecoverableSecurityException? = null

            for (song in uniqueSongs) {
                val exists =
                    try {
                        songManager.exists(song.contentUri)
                    } catch (error: SecurityException) {
                        // A query can already require consent for a foreign file.
                        needsConsent.add(song)
                        if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                error is RecoverableSecurityException
                        ) {
                            recoverable = recoverable ?: error
                        }
                        continue
                    } catch (error: Exception) {
                        false
                    }

                if (!exists) {
                    // already gone; still clean the library row and playlist
                    alreadyGone.add(song)
                    continue
                }

                try {
                    if (songManager.deleteSong(song.contentUri) > 0) {
                        deletedDirectly.add(song)
                    }
                } catch (error: SecurityException) {
                    needsConsent.add(song)
                    if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            error is RecoverableSecurityException
                    ) {
                        recoverable = recoverable ?: error
                    }
                } catch (error: Exception) {
                    LOG("could not delete song: ${error.message}")
                }
            }

            if (needsConsent.isNotEmpty()) {
                // Android 11+ asks once for the whole selection instead of one
                // system dialog per song.
                val batchSender =
                    mediaStoreManager
                        .createDeleteRequest(needsConsent.map { it.contentUri })
                        ?.intentSender

                if (batchSender != null) {
                    val immediate = deletedDirectly + alreadyGone
                    sync {
                        filePermissionManager.setRequest(
                            FilePermissionRequest(batchSender) { success ->
                                val removed =
                                    if (success) immediate + needsConsent else immediate
                                if (removed.isNotEmpty()) {
                                    completeSongDeletion(
                                        playlistToUpdate = playlistToUpdate,
                                        removedSongs = removed,
                                        onFinished = onFinished,
                                    )
                                }
                            },
                        )
                    }
                    return@async
                }

                val securityException = recoverable
                if (securityException != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    sync {
                        filePermissionManager.setRequest(
                            FilePermissionRequest(
                                securityException.userAction.actionIntent.intentSender,
                            ) { success ->
                                if (success) {
                                    deleteSongs(uniqueSongs, playlistToUpdate, onFinished)
                                } else if (deletedDirectly.isNotEmpty()) {
                                    completeSongDeletion(
                                        playlistToUpdate = playlistToUpdate,
                                        removedSongs = deletedDirectly,
                                        onFinished = onFinished,
                                    )
                                }
                            },
                        )
                    }
                    return@async
                }

                LOG("could not request permission to delete the selected songs")
            }

            completeSongDeletion(
                playlistToUpdate = playlistToUpdate,
                removedSongs = deletedDirectly + alreadyGone,
                onFinished = onFinished,
            )
        }
    }

    /** Cleans the library rows after the files were deleted (or were already missing). */
    private fun completeSongDeletion(
        playlistToUpdate: Playlist?,
        removedSongs: List<Song>,
        onFinished: (deletedCount: Int) -> Unit,
    ) {
        val unique = removedSongs.distinctBy { it.contentUri }
        if (unique.isEmpty()) {
            sync { onFinished(0) }
            return
        }

        async {
            if (playlistToUpdate != null) {
                removeSongsFromPlaylist(playlistToUpdate, unique)
            }
            sync {
                unique.forEach { song ->
                    songsStateList.removeAll { it.contentUri == song.contentUri }
                    forgetHiddenSong(song)
                }
                onFinished(unique.size)
            }
        }
    }

    /** Rewrites a playlist without [songs]; used for batch delete and move-to-Songs. */
    private fun removeSongsFromPlaylist(
        playlist: Playlist,
        songs: List<Song>,
    ) {
        val removedUris = songs.map { it.contentUri.toString() }.toSet()
        val storedUris = playlistManager.readPlaylist(playlist.uri) ?: return
        val remaining = storedUris.filterNot { it in removedUris }
        if (playlistManager.writePlaylist(playlist.uri, remaining)) {
            sync {
                playlist.songs =
                    playlist.songs?.filterNot {
                        it.contentUri.toString() in removedUris
                    }
            }
        }
    }

    /**
     * Moves playlist songs back to the Songs tab. The files stay where they are; only the
     * hidden flag and the playlist entry are removed.
     */
    fun moveSongsToSongs(
        playlist: Playlist,
        songs: List<Song>,
        onFinished: (movedCount: Int) -> Unit = {},
    ) {
        val uniqueSongs = songs.distinctBy { it.contentUri }
        if (uniqueSongs.isEmpty()) {
            onFinished(0)
            return
        }

        async {
            val movedUris = uniqueSongs.map { it.contentUri.toString() }.toSet()
            val storedUris = playlistManager.readPlaylist(playlist.uri)
            if (storedUris == null) {
                sync { onFinished(0) }
                return@async
            }

            val remaining = storedUris.filterNot { it in movedUris }
            if (!playlistManager.writePlaylist(playlist.uri, remaining)) {
                sync { onFinished(0) }
                return@async
            }

            sync {
                showSongsInSongsTab(uniqueSongs)
                playlist.songs =
                    playlist.songs?.filterNot { it.contentUri.toString() in movedUris }
                onFinished(uniqueSongs.size)
            }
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
        deletePlaylists(listOf(playlistFile))
    }

    /**
     * Deletes playlists and their playlist-only songs. Songs that are also referenced by
     * another playlist, or that the user moved to the Songs tab, are kept.
     */
    fun deletePlaylists(
        playlists: List<Playlist>,
        onFinished: (deletedPlaylists: Int) -> Unit = {},
    ) {
        val targets = playlists.distinctBy { it.uri }
        if (targets.isEmpty()) {
            onFinished(0)
            return
        }

        async {
            val targetUris = targets.map { it.uri }.toSet()
            val otherPlaylistSongUris =
                playlistsStateList
                    .filter { it.uri !in targetUris }
                    .flatMap { playlist ->
                        playlistManager.readPlaylist(playlist.uri).orEmpty()
                    }.toSet()
            val hiddenUris = hiddenSongUrisState

            val songsToDelete =
                targets
                    .flatMap { target ->
                        val playlistSongUris =
                            playlistManager.readPlaylist(target.uri)?.toSet() ?: emptySet()
                        songsStateList.filter { song ->
                            val uri = song.contentUri.toString()
                            uri in playlistSongUris &&
                                uri in hiddenUris &&
                                uri !in otherPlaylistSongUris
                        }
                    }.distinctBy { it.contentUri }

            val alreadyGone = mutableListOf<Song>()
            val deletedDirectly = mutableListOf<Song>()
            val needsConsent = mutableListOf<Song>()
            val deletedPlaylists = mutableListOf<Playlist>()
            val playlistsNeedingConsent = mutableListOf<Playlist>()
            var recoverable: RecoverableSecurityException? = null

            for (song in songsToDelete) {
                val exists =
                    try {
                        songManager.exists(song.contentUri)
                    } catch (error: SecurityException) {
                        needsConsent.add(song)
                        if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                error is RecoverableSecurityException
                        ) {
                            recoverable = recoverable ?: error
                        }
                        continue
                    } catch (error: Exception) {
                        false
                    }

                if (!exists) {
                    alreadyGone.add(song)
                    continue
                }

                try {
                    if (songManager.deleteSong(song.contentUri) > 0) {
                        deletedDirectly.add(song)
                    }
                } catch (error: SecurityException) {
                    needsConsent.add(song)
                    if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            error is RecoverableSecurityException
                    ) {
                        recoverable = recoverable ?: error
                    }
                } catch (error: Exception) {
                    LOG("could not delete playlist song: ${error.message}")
                }
            }

            if (needsConsent.isNotEmpty()) {
                // Include the target playlist files in the same system request so
                // one approval removes the selected songs and their playlists.
                val consentUris =
                    needsConsent.map { it.contentUri } + targets.map { it.uri }
                val batchSender =
                    mediaStoreManager.createDeleteRequest(consentUris)?.intentSender

                if (batchSender != null) {
                    val immediateSongs = deletedDirectly + alreadyGone
                    sync {
                        filePermissionManager.setRequest(
                            FilePermissionRequest(batchSender) { success ->
                                if (success) {
                                    completePlaylistDeletion(
                                        targets = targets,
                                        deletedSongs = immediateSongs + needsConsent,
                                        deletedPlaylists = targets,
                                        onFinished = onFinished,
                                    )
                                } else if (immediateSongs.isNotEmpty()) {
                                    // The playlist files still exist, so only clean
                                    // up the songs that were already removed.
                                    completePlaylistDeletion(
                                        targets = targets,
                                        deletedSongs = immediateSongs,
                                        deletedPlaylists = emptyList(),
                                        onFinished = null,
                                    )
                                }
                            },
                        )
                    }
                    return@async
                }

                val securityException = recoverable
                if (securityException != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val immediateSongs = deletedDirectly + alreadyGone
                    sync {
                        filePermissionManager.setRequest(
                            FilePermissionRequest(
                                securityException.userAction.actionIntent.intentSender,
                            ) { success ->
                                if (success) {
                                    deletePlaylists(targets, onFinished)
                                } else if (immediateSongs.isNotEmpty()) {
                                    completePlaylistDeletion(
                                        targets = targets,
                                        deletedSongs = immediateSongs,
                                        deletedPlaylists = emptyList(),
                                        onFinished = null,
                                    )
                                }
                            },
                        )
                    }
                    return@async
                }

                LOG("could not request permission to delete the playlist songs")
                // Keep the playlist files so the songs that could not be deleted
                // stay reachable; only clean up any songs already removed.
                val immediateSongs = deletedDirectly + alreadyGone
                if (immediateSongs.isNotEmpty()) {
                    completePlaylistDeletion(
                        targets = targets,
                        deletedSongs = immediateSongs,
                        deletedPlaylists = emptyList(),
                        onFinished = null,
                    )
                }
                return@async
            }

            for (target in targets) {
                try {
                    val rowsDeleted = playlistManager.deletePlaylist(target.uri)
                    if (rowsDeleted > 0 || !playlistExists(target.uri)) {
                        deletedPlaylists.add(target)
                    }
                } catch (error: SecurityException) {
                    playlistsNeedingConsent.add(target)
                    if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            error is RecoverableSecurityException
                    ) {
                        recoverable = recoverable ?: error
                    }
                } catch (error: Exception) {
                    LOG("could not delete playlist file: ${error.message}")
                }
            }

            if (playlistsNeedingConsent.isNotEmpty()) {
                val batchSender =
                    mediaStoreManager
                        .createDeleteRequest(playlistsNeedingConsent.map { it.uri })
                        ?.intentSender

                if (batchSender != null) {
                    val immediateSongs = deletedDirectly + alreadyGone
                    val immediatePlaylists = deletedPlaylists
                    sync {
                        filePermissionManager.setRequest(
                            FilePermissionRequest(batchSender) { success ->
                                if (success) {
                                    completePlaylistDeletion(
                                        targets = targets,
                                        deletedSongs = immediateSongs,
                                        deletedPlaylists =
                                            immediatePlaylists + playlistsNeedingConsent,
                                        onFinished = onFinished,
                                    )
                                } else if (
                                    immediateSongs.isNotEmpty() ||
                                    immediatePlaylists.isNotEmpty()
                                ) {
                                    completePlaylistDeletion(
                                        targets = targets,
                                        deletedSongs = immediateSongs,
                                        deletedPlaylists = immediatePlaylists,
                                        onFinished = null,
                                    )
                                }
                            },
                        )
                    }
                    return@async
                }

                val securityException = recoverable
                if (securityException != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val immediateSongs = deletedDirectly + alreadyGone
                    val immediatePlaylists = deletedPlaylists
                    sync {
                        filePermissionManager.setRequest(
                            FilePermissionRequest(
                                securityException.userAction.actionIntent.intentSender,
                            ) { success ->
                                if (success) {
                                    deletePlaylists(targets, onFinished)
                                } else if (
                                    immediateSongs.isNotEmpty() ||
                                    immediatePlaylists.isNotEmpty()
                                ) {
                                    completePlaylistDeletion(
                                        targets = targets,
                                        deletedSongs = immediateSongs,
                                        deletedPlaylists = immediatePlaylists,
                                        onFinished = null,
                                    )
                                }
                            },
                        )
                    }
                    return@async
                }

                LOG("could not request permission to delete the playlist files")
            }

            completePlaylistDeletion(
                targets = targets,
                deletedSongs = deletedDirectly + alreadyGone,
                deletedPlaylists = deletedPlaylists,
                onFinished = onFinished,
            )
        }
    }

    private fun playlistExists(uri: Uri): Boolean =
        try {
            playlistManager.getSinglePlaylist(uri)
            true
        } catch (error: SecurityException) {
            true
        } catch (error: Exception) {
            false
        }

    /**
     * Updates the library state after playlist files and their playlist-only songs
     * were deleted (or were already missing). Any surviving playlist is rewritten
     * without the songs that are gone.
     */
    private fun completePlaylistDeletion(
        targets: List<Playlist>,
        deletedSongs: List<Song>,
        deletedPlaylists: List<Playlist>,
        onFinished: ((deletedPlaylists: Int) -> Unit)?,
    ) {
        val uniqueSongs = deletedSongs.distinctBy { it.contentUri }
        val uniquePlaylists = deletedPlaylists.distinctBy { it.uri }

        async {
            if (uniqueSongs.isNotEmpty()) {
                val removedUris = uniqueSongs.map { it.contentUri.toString() }.toSet()
                for (target in targets) {
                    if (uniquePlaylists.any { it.uri == target.uri }) continue
                    val storedUris =
                        runCatching { playlistManager.readPlaylist(target.uri) }.getOrNull()
                            ?: continue
                    val remaining = storedUris.filterNot { it in removedUris }
                    if (remaining.size != storedUris.size) {
                        runCatching { playlistManager.writePlaylist(target.uri, remaining) }
                    }
                }
            }

            sync {
                uniquePlaylists.forEach { playlist ->
                    playlistsStateList.removeAll { it.uri == playlist.uri }
                }
                uniqueSongs.forEach { song ->
                    songsStateList.removeAll { it.contentUri == song.contentUri }
                    forgetHiddenSong(song)
                }
                onFinished?.invoke(uniquePlaylists.size)
            }
        }
    }

    // cut =====================================================================

    /**
     * Trims [song] into `Documents/KurdTube/Cut` and returns the finished file. The
     * callback runs on the main thread; a null result means the cut failed.
     */
    fun cutSong(
        song: Song,
        startMs: Long,
        endMs: Long,
        onProgress: (percent: Float) -> Unit,
        onFinished: (CutResult?) -> Unit,
    ) {
        async {
            var cutUri: Uri? = null
            var source: android.os.ParcelFileDescriptor? = null

            try {
                filePermissionManager.handleSecurityException(
                    f = {
                        val suggestedName = songManager.sanitizeCutName(song.fileName)
                        val uri =
                            songManager.createCutFile(suggestedName)
                                ?: throw IllegalStateException("could not create the cut file")
                        cutUri = uri

                        val openedSource =
                            songManager.openSongForReading(song.contentUri)
                                ?: throw IllegalStateException("could not read the song")
                        source = openedSource

                        val output =
                            songManager.openCutForWriting(uri)
                                ?: throw IllegalStateException("could not write the cut file")

                        val converted =
                            Mp3Converter.trim(
                                source = openedSource,
                                output = output,
                                startMs = startMs,
                                endMs = endMs,
                                onProgress = { percent ->
                                    sync { onProgress(percent.coerceIn(0f, 1f)) }
                                },
                            )

                        if (!converted) throw IllegalStateException("the cut was empty")
                        if (!songManager.publishCut(uri)) {
                            throw IllegalStateException("could not publish the cut")
                        }

                        val path = songManager.getCutDisplayPath(uri)
                        sync {
                            onFinished(
                                CutResult(
                                    uri = uri,
                                    displayPath = path,
                                    suggestedName = suggestedName,
                                ),
                            )
                        }
                    },
                    onSecurityException = {
                        sync {
                            filePermissionManager.setRequest(
                                FilePermissionRequest(it) { success ->
                                    if (success) {
                                        cutSong(song, startMs, endMs, onProgress, onFinished)
                                    }
                                },
                            )
                        }
                    },
                )
            } catch (error: Exception) {
                LOG("cut failed: ${error.message}")
                cutUri?.let { uri -> runCatching { songManager.deleteCut(uri) } }
                sync { onFinished(null) }
            } finally {
                runCatching { source?.close() }
            }
        }
    }

    fun renameCut(
        uri: Uri,
        newName: String,
        onFinished: (displayPath: String?) -> Unit,
    ) {
        async {
            val sanitized = songManager.sanitizeCutName(newName)
            val rows = songManager.renameCut(uri, sanitized)
            val path =
                if (rows > 0) {
                    runCatching { songManager.getCutDisplayPath(uri) }.getOrNull()
                } else {
                    null
                }
            sync { onFinished(path) }
        }
    }

    fun discardCut(uri: Uri) {
        async {
            runCatching { songManager.deleteCut(uri) }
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
