package com.techno.kurdtube.backend.library

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.mediastore.MediaStoreDirectory
import com.techno.kurdtube.backend.mediastore.MediaStoreFile
import com.techno.kurdtube.backend.mediastore.MediaStoreManager

class PlaylistManager(
    context: Context,
    private val mediaStoreManager: MediaStoreManager,
) {
    private val playlistFileExtension = ".txt"

    private val playlistsDirectory =
        MediaStoreDirectory(
            Environment.DIRECTORY_DOCUMENTS,
            context.getString(R.string.app_name).plus("/playlists"),
        )

    private val filesCollection = getFilesCollection()

    private fun getFilesCollection(): Uri {
        val collection =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Files.getContentUri("external") // MediaStore.VOLUME_EXTERNAL
            }
        return collection
    }

    fun getSinglePlaylist(uri: Uri): Playlist {
        val file = mediaStoreManager.getFileByUri(uri)
        return getPlaylistFromFile(file)
    }

    fun getAllPlaylists(): List<Playlist> {
        val files =
            mediaStoreManager.getFilesFromDirectory(
                filesCollection,
                playlistsDirectory,
                listOf(playlistFileExtension),
            )
        return files.map { file -> getPlaylistFromFile(file) }
    }

    private fun getPlaylistFromFile(file: MediaStoreFile): Playlist = Playlist(file.uri, file.name.replace(playlistFileExtension, ""))

    fun createPlaylist(
        name: String,
        files: List<String>,
    ): Uri? {
        val fileName = name.plus(playlistFileExtension)
        val uri =
            mediaStoreManager.createFile(fileName, filesCollection, playlistsDirectory)
                ?: return null
        val outputStream = mediaStoreManager.openFileOutputStream(uri, "w") ?: return null
        val data = files.joinToString("\n").toByteArray()
        outputStream.use { out ->
            out.write(data)
        }
        return uri
    }

    fun readPlaylist(uri: Uri): List<String>? {
        val inputStream = mediaStoreManager.openFileInputStream(uri) ?: return null
        inputStream.bufferedReader().use { reader ->
            return reader.readLines()
        }
    }

    /** Replaces the content of an existing playlist, e.g. after songs were moved out. */
    fun writePlaylist(
        uri: Uri,
        files: List<String>,
    ): Boolean {
        val outputStream = mediaStoreManager.openFileOutputStream(uri, "wt") ?: return false
        outputStream.use { out ->
            out.write(files.joinToString("\n").toByteArray())
        }
        return true
    }

    fun deletePlaylist(uri: Uri): Int = mediaStoreManager.deleteFile(uri)
}
