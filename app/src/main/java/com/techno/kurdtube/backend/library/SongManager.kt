package com.techno.kurdtube.backend.library

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.mediastore.MediaStoreDirectory
import com.techno.kurdtube.backend.mediastore.MediaStoreFile
import com.techno.kurdtube.backend.mediastore.MediaStoreManager
import java.io.OutputStream

class SongManager(
    context: Context,
    private val mediaStoreManager: MediaStoreManager,
) {
    /**
     * The downloaded streams are webm/opus or mp4/aac, so the file keeps the extension of
     * its container. Older versions used .mp3 for every stream, it is still listed.
     */
    private val songFileExtensions = listOf(".m4a", ".webm", ".mp3")

    private val songDirectory =
        MediaStoreDirectory(
            Environment.DIRECTORY_MUSIC,
            context.getString(R.string.app_name),
        )

    /** Cuts are documents, not songs, so they never appear in the Songs tab. */
    private val cutDirectory =
        MediaStoreDirectory(
            Environment.DIRECTORY_DOCUMENTS,
            context.getString(R.string.app_name).plus("/Cut"),
        )

    private val audioCollection = getAudioCollection()

    private val filesCollection = getFilesCollection()

    private fun getAudioCollection(): Uri {
        val collection =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Audio.Media.getContentUri("external") // MediaStore.VOLUME_EXTERNAL
            }
        return collection
    }

    private fun getFilesCollection(): Uri {
        val collection =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Files.getContentUri("external") // MediaStore.VOLUME_EXTERNAL
            }
        return collection
    }

    fun getSingleSong(uri: Uri): Song {
        val file = mediaStoreManager.getFileByUri(uri)
        return getSongFromFile(file)
    }

    /**
     * True when the MediaStore still owns the file behind [uri]. A security
     * exception is rethrown so callers can request consent instead of treating
     * the file as already deleted.
     */
    fun exists(uri: Uri): Boolean =
        try {
            mediaStoreManager.getFileByUri(uri)
            true
        } catch (error: SecurityException) {
            throw error
        } catch (error: Exception) {
            false
        }

    fun getAllSongs(): List<Song> {
        val files =
            mediaStoreManager.getFilesFromDirectory(
                audioCollection,
                songDirectory,
                songFileExtensions,
                columns = arrayOf(MediaStore.MediaColumns.SIZE),
                excludePending = true,
            )

        // Older versions could leave the downloaded m4a/webm container next to
        // the converted MP3 when deleting it failed. Hide the container when a
        // valid MP3 with the same base name exists, so the library shows one song.
        val mp3BaseNames =
            files
                .asSequence()
                .filter { it.name.endsWith(MP3_EXTENSION, ignoreCase = true) }
                .filter { file ->
                    (file.columnValues[MediaStore.MediaColumns.SIZE]?.toLongOrNull() ?: 0L) > 0L
                }.map { removeExtension(it.name).lowercase() }
                .toSet()

        return files
            .filter { file ->
                file.name.endsWith(MP3_EXTENSION, ignoreCase = true) ||
                    removeExtension(file.name).lowercase() !in mp3BaseNames
            }.map { file -> getSongFromFile(file) }
    }

    private fun getSongFromFile(file: MediaStoreFile): Song = Song(file.uri, removeExtension(file.name))

    private fun removeExtension(fileName: String): String {
        val extension =
            songFileExtensions.firstOrNull {
                fileName.endsWith(it, ignoreCase = true)
            }
        return if (extension == null) fileName else fileName.dropLast(extension.length)
    }

    fun createSong(
        fileName: String,
        extension: String = MP3_EXTENSION,
        mimeType: String? = null,
        isPending: Boolean = false,
    ): Uri? {
        val columnValues =
            if (mimeType != null) {
                mapOf(MediaStore.MediaColumns.MIME_TYPE to mimeType)
            } else {
                emptyMap()
            }

        return mediaStoreManager.createFile(
            fileName.plus(extension),
            audioCollection,
            songDirectory,
            columnValues,
            isPending,
        )
    }

    /** Makes a pending download visible in the library. */
    fun publishSong(uri: Uri): Boolean = mediaStoreManager.setFilePending(uri, false) > 0

    fun openSongForWriting(uri: Uri): OutputStream? = mediaStoreManager.openFileOutputStream(uri, "w")

    /**
     * Opens the pending song for writes at arbitrary offsets, which the parallel
     * downloader needs. Returns `null` when the storage provider cannot hand out a
     * seekable descriptor; the downloader then falls back to [openSongForWriting].
     */
    fun openSongForRandomAccess(uri: Uri): RandomAccessSongFile? {
        val descriptor = mediaStoreManager.openFileDescriptor(uri, "rw") ?: return null

        return try {
            RandomAccessSongFile(descriptor)
        } catch (error: Exception) {
            runCatching { descriptor.close() }
            null
        }
    }

    /** Used by the MP3 conversion, which needs a seekable file descriptor. */
    fun openSongForReading(uri: Uri): ParcelFileDescriptor? = mediaStoreManager.openFileDescriptor(uri, "r")

    /** Renames the song but keeps its extension, otherwise it would disappear from the library. */
    fun renameSong(
        uri: Uri,
        newFileName: String,
    ): Int {
        val currentFileName = mediaStoreManager.getFileByUri(uri).name
        val extension =
            songFileExtensions.firstOrNull {
                currentFileName.endsWith(it, ignoreCase = true)
            } ?: MP3_EXTENSION

        val columnValues =
            mapOf(MediaStore.MediaColumns.DISPLAY_NAME to newFileName.plus(extension))

        return mediaStoreManager.updateFile(uri, columnValues)
    }

    fun deleteSong(uri: Uri): Int = mediaStoreManager.deleteFile(uri)

    // cut files ============================================================

    /** Removes characters that MediaStore rejects and keeps the name readable. */
    fun sanitizeCutName(name: String): String {
        val withoutExtension =
            songFileExtensions
                .firstOrNull { name.endsWith(it, ignoreCase = true) }
                ?.let { name.dropLast(it.length) }
                ?: name

        val cleaned =
            withoutExtension
                .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trimEnd('.')
                .take(80)
        return cleaned.ifBlank { "cut" }
    }

    /**
     * Creates the target for a trimmed song in `Documents/KurdTube/Cut`. Documents are
     * used on purpose: a file below `Music/KurdTube` would be listed as a normal song.
     */
    fun createCutFile(fileName: String): Uri? =
        mediaStoreManager.createFile(
            fileName.plus(MP3_EXTENSION),
            filesCollection,
            cutDirectory,
            mapOf(MediaStore.MediaColumns.MIME_TYPE to MP3_MIME_TYPE),
            isPending = true,
        )

    fun openCutForWriting(uri: Uri): OutputStream? = mediaStoreManager.openFileOutputStream(uri, "w")

    fun publishCut(uri: Uri): Boolean = mediaStoreManager.setFilePending(uri, false) > 0

    fun deleteCut(uri: Uri): Int = mediaStoreManager.deleteFile(uri)

    fun renameCut(
        uri: Uri,
        newFileName: String,
    ): Int =
        mediaStoreManager.updateFile(
            uri,
            mapOf(MediaStore.MediaColumns.DISPLAY_NAME to newFileName.plus(MP3_EXTENSION)),
        )

    /** Absolute path shown to the user after a cut. */
    fun getCutDisplayPath(uri: Uri): String {
        val columns =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                arrayOf(MediaStore.MediaColumns.DATA)
            }

        val file = mediaStoreManager.getFileByUri(uri, columns)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativePath = file.columnValues[MediaStore.MediaColumns.RELATIVE_PATH].orEmpty()
            java.io
                .File(Environment.getExternalStorageDirectory(), relativePath + file.name)
                .absolutePath
        } else {
            file.columnValues[MediaStore.MediaColumns.DATA] ?: file.name
        }
    }

    companion object {
        private const val MP3_EXTENSION = ".mp3"
        private const val MP3_MIME_TYPE = "audio/mpeg"
    }
}
