package com.techno.kurdtube.backend.mediastore

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class MediaStoreManager(
    context: Context,
) {
    private val contentResolver = context.contentResolver

    fun createFile(
        fileName: String,
        collection: Uri,
        directory: MediaStoreDirectory,
        columnValues: Map<String, String> = emptyMap(),
        isPending: Boolean = false,
    ): Uri? {
        val contentValues =
            ContentValues().apply {
                columnValues.entries.forEach { put(it.key, it.value) }

                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, directory.relativeDirectoryString)
                    // Intermediate files (the downloaded container and the MP3 that is
                    // still being written) stay invisible until they are complete.
                    put(MediaStore.MediaColumns.IS_PENDING, if (isPending) 1 else 0)
                } else {
                    val directoryFile = directory.fullDirectoryFile
                    if (!directoryFile.exists()) {
                        val success = directoryFile.mkdirs()
                        if (!success) throw Exception("ERROR CREATING DIRECTORY ${directoryFile.absolutePath}")
                    }
                    val absolutePath = File(directoryFile, fileName).absolutePath
                    put(MediaStore.MediaColumns.DATA, absolutePath)
                }
            }

        return contentResolver.insert(collection, contentValues)
    }

    fun updateFile(
        uri: Uri,
        columnValues: Map<String, String>,
    ): Int {
        val contentValues =
            ContentValues().apply {
                columnValues.entries.forEach { put(it.key, it.value) }
            }
        return contentResolver.update(uri, contentValues, null, null)
    }

    /** Makes a pending media item visible to the library again. */
    fun setFilePending(
        uri: Uri,
        pending: Boolean,
    ): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 1

        val contentValues =
            ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
            }
        return contentResolver.update(uri, contentValues, null, null)
    }

    fun deleteFile(uri: Uri): Int = contentResolver.delete(uri, null, null)

    /**
     * Android 11+ lets the user approve deleting a whole group of media files
     * with a single system dialog. Returns null on older versions.
     */
    fun createDeleteRequest(uris: Collection<Uri>): PendingIntent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return null
        return runCatching { MediaStore.createDeleteRequest(contentResolver, uris) }.getOrNull()
    }

    fun openFileOutputStream(
        uri: Uri,
        mode: String,
    ): OutputStream? = contentResolver.openOutputStream(uri, mode)

    fun openFileDescriptor(
        uri: Uri,
        mode: String,
    ): ParcelFileDescriptor? = contentResolver.openFileDescriptor(uri, mode)

    fun openFileInputStream(uri: Uri): InputStream? = contentResolver.openInputStream(uri)

    private fun queryFiles(
        collection: Uri,
        columns: Array<String> = emptyArray(),
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        sortOrder: String? = null,
        uriIsSingleFile: Boolean,
    ): List<MediaStoreFile> {
        val projection =
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                *columns,
            )

        val query =
            contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )

        val fileList = mutableListOf<MediaStoreFile>()
        query?.use { cursor ->

            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val fileNameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)

            val columnIndexes =
                columns.associateWith { column ->
                    cursor.getColumnIndexOrThrow(column)
                }

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val contentUri =
                    if (uriIsSingleFile) collection else ContentUris.withAppendedId(collection, id)

                val fileName = cursor.getString(fileNameColumn)

                val columnValues =
                    columns.associateWith { column ->
                        val columnIndex = columnIndexes[column]!!
                        cursor.getString(columnIndex)
                    }

                fileList.add(MediaStoreFile(contentUri, fileName, columnValues))
            }
        }
        return fileList
    }

    fun getFileByUri(
        uri: Uri,
        columns: Array<String> = emptyArray(),
    ): MediaStoreFile {
        val files = queryFiles(uri, columns, uriIsSingleFile = true)
        if (files.size != 1) throw Exception("files.size != 1")
        return files[0]
    }

    fun getFilesFromDirectory(
        collection: Uri,
        directory: MediaStoreDirectory,
        fileExtensions: List<String> = emptyList(),
        columns: Array<String> = emptyArray(),
        excludePending: Boolean = false,
    ): List<MediaStoreFile> {
        val extensionSelection =
            fileExtensions
                .joinToString(separator = " OR ") { "${MediaStore.MediaColumns.DATA} LIKE ?" }
                .ifEmpty { null }

        // Pending items are only visible to the app that owns them. They are
        // intermediate download/conversion files, not songs in the library yet.
        // Rows created before Android 10 can have a NULL value, so they stay visible.
        val pendingSelection =
            if (excludePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "(${MediaStore.MediaColumns.IS_PENDING} = 0 OR ${MediaStore.MediaColumns.IS_PENDING} IS NULL)"
            } else {
                null
            }

        val selection =
            listOfNotNull(extensionSelection, pendingSelection)
                .joinToString(separator = " AND ")
                .ifEmpty { null }

        val selectionArgs =
            fileExtensions
                .map { extension -> "%/${directory.relativeDirectoryString}/%$extension" }
                .toTypedArray()
                .ifEmpty { null }

        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} ASC"

        return queryFiles(
            collection,
            columns,
            selection,
            selectionArgs,
            sortOrder,
            false,
        )
    }
}
