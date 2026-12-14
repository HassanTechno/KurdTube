package com.techno.kurdtube.backend.library

import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.nio.channels.FileChannel

/**
 * Seekable writer for a pending song.
 *
 * The parallel downloader writes every byte range at its own offset, so it needs
 * random access instead of the sequential [java.io.OutputStream] that the normal
 * download uses. The stream owns the descriptor and closes both when the download
 * is finished or has failed.
 */
class RandomAccessSongFile internal constructor(
    descriptor: ParcelFileDescriptor,
) : Closeable {
    private val stream = ParcelFileDescriptor.AutoCloseOutputStream(descriptor)

    val channel: FileChannel = stream.channel

    override fun close() {
        stream.close()
    }
}
