package com.techno.kurdtube.backend.download

import com.techno.kurdtube.backend.utils.LOG
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** The download link of the web player is no longer valid (it expires after a while). */
class ExpiredLinkException(
    message: String,
) : IOException(message)

/** The host answered with the whole file although a byte range was requested. */
class RangeNotSupportedException : IOException("the host does not support range requests")

/**
 * Downloads a single audio stream that the YouTube web player requested.
 *
 * The player links are signed and expire, and connections are frequently closed in the
 * middle of a transfer. The downloader either streams sequentially and continues from
 * the last written byte, or splits large files into parallel ranges:
 *
 * - `Range: bytes=<start>-<end>` keeps every request bounded
 * - `Accept-Encoding: identity`, so the bytes on the wire are the bytes of the file
 * - retries with backoff for temporary errors (timeouts, 5xx, 429)
 * - no retry for 403/404/410, because the link itself has expired
 * - the written byte count is verified against the announced size
 */
class YoutubeDownload(
    val fileName: String,
    private val downloadUrl: String,
    /** Mime type of the stream, e.g. "audio/mp4". If non-null and non-blank, used directly
     *  for extension determination; otherwise the download URL is parsed for a "mime" query parameter.
     *  This is provided by the caller (YoutubeBrowser) via YoutubeDownloadInfo.
     */
    val mimeType: String? = null,
    /** File size in bytes. If >0, used for size verification in the download loop;
     *  otherwise the download URL is parsed for a "clen" query parameter, or defaults to -1L.
     *  This is provided by the caller (YoutubeBrowser) via YoutubeDownloadInfo.
     */
    initialContentLength: Long = -1L,
    /** Optional proxy for the media request. googlevideo signs the URL for the IP that
     *  resolved it, so the proxy has to be the same one the link was resolved through.
     */
    private val proxy: Proxy? = null,
) {
    /** Entry point used by the player, which hands over the captured request. */
    constructor(downloadInfo: YoutubeDownloadInfo, proxy: Proxy? = null) : this(
        downloadInfo.videoTitle,
        downloadInfo.downloadUrl.toString(),
        // mimeType =
        downloadInfo.mimeType,
        // initialContentLength =
        downloadInfo.contentLength,
        proxy,
    )

    private val queryParameters: Map<String, String> = parseQueryParameters(downloadUrl)

    /** Mime type of the stream, e.g. "audio/mp4".
     *  Uses the provided [mimeType] from the constructor if non-null and non-blank,
     *  otherwise falls back to parsing the download URL for a "mime" query parameter.
     */
    val effectiveMimeType: String
        get() =
            mimeType
                ?.takeIf { it.isNotBlank() }
                ?: queryParameters[QUERY_MIME] ?: "audio/webm"

    /** File extension that belongs to the effective mime type. */
    val fileExtension: String
        get() =
            when {
                effectiveMimeType.contains("webm") -> ".webm"
                effectiveMimeType.contains("mp4") || effectiveMimeType.contains("m4a") -> ".m4a"
                effectiveMimeType.contains("mpeg") -> ".mp3"
                else -> ".webm"
            }

    /** True if the download URL contains a "range" query parameter. */
    private val urlHasRangeParameter: Boolean
        get() = queryParameters.containsKey(RANGE_PARAMETER)

    /** Size of the file in bytes, -1 until a response tells us.
     *  Uses the provided [contentLength] from the constructor if >0,
     *  otherwise falls back to parsing the download URL for a "clen" query parameter.
     */
    var contentLength: Long = initialContentLength
        get() = field
        set(value) {
            field = value
        }

    /** Stops the download as soon as possible, even while a socket read is blocking. */
    @Volatile
    private var cancelled = false

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    /** Connections of the parallel segments; all of them are closed on cancel. */
    private val activeConnections: MutableSet<HttpURLConnection> =
        Collections.newSetFromMap(ConcurrentHashMap<HttpURLConnection, Boolean>())

    /** True when the URL can be split into independent byte ranges. */
    val supportsParallelDownload: Boolean
        get() = !urlHasRangeParameter

    /** Stops the download as soon as possible, even while a socket read is blocking. */
    fun cancel() {
        cancelled = true
        activeConnection?.disconnect()
        disconnectConnections()
    }

    /**
     * Streams the file into [outputStream], reports the downloaded byte count and returns
     * the number of written bytes.
     */
    @Throws(IOException::class)
    fun start(
        outputStream: OutputStream,
        bufferBytes: Long,
        onProgress: (downloadedBytes: Long) -> Unit,
    ): Long {
        val bufferSize = bufferBytes.coerceIn(MIN_BUFFER_SIZE, MAX_BUFFER_SIZE).toInt()
        val startedAt = System.currentTimeMillis()

        var downloaded = 0L
        var failedAttempts = 0

        outputStream.use { output ->
            while (contentLength < 0L || downloaded < contentLength) {
                try {
                    val added = downloadFrom(output, downloaded, bufferSize, onProgress)
                    if (added <= 0L) {
                        if (contentLength > 0L && downloaded < contentLength) {
                            throw IOException("no data received at byte $downloaded")
                        }
                        break
                    }
                    downloaded += added
                    failedAttempts = 0

                    // no announced size: a short chunk means the end of the file was reached
                    if (contentLength <= 0L && added < CHUNK_SIZE_BYTES) break
                } catch (error: IOException) {
                    val retryable =
                        error !is ExpiredLinkException &&
                            error !is RangeNotSupportedException &&
                            error !is InterruptedIOException

                    if (!retryable || cancelled || failedAttempts >= MAX_RETRIES) throw error

                    failedAttempts++
                    LOG("download interrupted at $downloaded bytes (${error.message}), retry $failedAttempts")
                    backoff(failedAttempts)
                }
            }

            output.flush()
        }

        if (downloaded <= 0L) {
            throw IOException("the download was empty")
        }

        if (contentLength > 0L && downloaded != contentLength) {
            throw IOException("incomplete download: $downloaded of $contentLength bytes")
        }

        LOG("ENDED DOWNLOAD ($downloaded bytes in ${System.currentTimeMillis() - startedAt} ms)")
        return downloaded
    }

    /**
     * Downloads the file in several byte ranges at the same time into a seekable target.
     *
     * googlevideo limits the throughput of a single connection, so large files get
     * noticeably faster with independent range requests. Every segment writes at its
     * own offset, and a dropped connection only resumes that segment from the last
     * written byte. When the host ignores the range it throws [RangeNotSupportedException]
     * before writing, so the caller can restart with [start].
     */
    @Throws(IOException::class)
    fun start(
        channel: FileChannel,
        bufferBytes: Long,
        onProgress: (downloadedBytes: Long) -> Unit,
    ): Long {
        if (cancelled) throw InterruptedIOException("download cancelled")
        if (!supportsParallelDownload) throw RangeNotSupportedException()

        val startedAt = System.currentTimeMillis()
        val totalBytes = probeContentLength()
        contentLength = totalBytes

        val bufferSize = bufferBytes.coerceIn(MIN_BUFFER_SIZE, MAX_BUFFER_SIZE).toInt()
        val segments = segmentCount(totalBytes)
        val downloadedBytes = AtomicLong(0L)
        val aborted = AtomicBoolean(false)
        val failure = AtomicReference<Throwable>()

        // Several segment threads report at the same time; only forward growing values
        // so the dialog and the speed calculation never move backwards.
        val lastReportedBytes = AtomicLong(0L)
        val progressLock = Any()
        val reportProgress: (Long) -> Unit = { bytes ->
            synchronized(progressLock) {
                if (bytes > lastReportedBytes.get()) {
                    lastReportedBytes.set(bytes)
                    onProgress(bytes)
                }
            }
        }

        val segmentSize = totalBytes / segments
        val executor =
            Executors.newFixedThreadPool(segments) { task ->
                Thread(task, "KurdTube-download").apply { isDaemon = true }
            }

        val futures =
            (0 until segments).map { index ->
                val segmentStart = index * segmentSize
                val segmentEnd =
                    if (index == segments - 1) {
                        totalBytes - 1L
                    } else {
                        (index + 1) * segmentSize - 1L
                    }

                executor.submit {
                    try {
                        downloadSegment(
                            channel = channel,
                            segmentStart = segmentStart,
                            segmentEnd = segmentEnd,
                            bufferSize = bufferSize,
                            downloadedBytes = downloadedBytes,
                            aborted = aborted,
                            onProgress = reportProgress,
                        )
                    } catch (error: Throwable) {
                        // One broken segment aborts the others, otherwise they keep
                        // downloading bytes nobody is going to use. An expired link
                        // wins over the errors of the segments it aborted, so the
                        // manager can resolve a fresh link instead of failing.
                        if (recordFailure(failure, error)) {
                            aborted.set(true)
                            disconnectConnections()
                        }
                        if (error is InterruptedException) Thread.currentThread().interrupt()
                    }
                }
            }

        executor.shutdown()

        try {
            for (future in futures) {
                try {
                    future.get()
                } catch (error: InterruptedException) {
                    aborted.set(true)
                    disconnectConnections()
                    executor.shutdownNow()
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("download cancelled")
                } catch (error: Exception) {
                    // the worker keeps the real failure in `failure`
                }
            }
        } finally {
            executor.shutdownNow()
        }

        if (cancelled) throw InterruptedIOException("download cancelled")

        failure.get()?.let { error ->
            throw if (error is IOException) error else IOException(error.message, error)
        }

        val written = downloadedBytes.get()
        if (written != totalBytes) {
            throw IOException("incomplete download: $written of $totalBytes bytes")
        }

        runCatching { channel.force(false) }
            .onFailure { error ->
                LOG("could not flush the downloaded file: ${error.message}")
            }
        LOG(
            "ENDED PARALLEL DOWNLOAD ($written bytes in $segments segments, " +
                "${System.currentTimeMillis() - startedAt} ms)",
        )
        return written
    }

    private fun downloadFrom(
        output: OutputStream,
        startOffset: Long,
        bufferSize: Int,
        onProgress: (downloadedBytes: Long) -> Unit,
    ): Long {
        val connection =
            openConnection(
                startOffset = startOffset,
                endOffset = startOffset + CHUNK_SIZE_BYTES - 1L,
                useRangeHeader = !urlHasRangeParameter,
            )
        activeConnection = connection

        // A completed response is returned to the HTTP keep-alive pool, so the
        // next range request can reuse the same socket instead of a new TLS
        // handshake. Only aborted connections are disconnected explicitly.
        var completed = false

        try {
            val responseCode = connection.responseCode

            when {
                responseCode == HttpURLConnection.HTTP_PARTIAL -> {
                    val contentRange = connection.getHeaderField("Content-Range")
                    val rangeStart =
                        contentRange
                            ?.substringAfter("bytes ")
                            ?.substringBefore("-")
                            ?.trim()
                            ?.toLongOrNull()
                    if (rangeStart != null && rangeStart != startOffset) {
                        throw IOException("unexpected range start $rangeStart (expected $startOffset)")
                    }
                    val total = contentRange?.substringAfter("/")?.trim()?.toLongOrNull()
                    if (total != null && total > 0L) contentLength = total
                }

                responseCode == HttpURLConnection.HTTP_OK -> {
                    // the host ignored the resume request, the stream starts at byte zero again
                    if (startOffset > 0L) throw RangeNotSupportedException()
                    if (contentLength <= 0L) {
                        val length = connection.contentLengthLong
                        if (length > 0L) contentLength = length
                    }
                }

                responseCode == 403 || responseCode == 404 || responseCode == 410 -> {
                    throw ExpiredLinkException(
                        "the download link expired (HTTP $responseCode${errorDetails(connection)})",
                    )
                }

                responseCode == 429 || responseCode >= 500 -> {
                    throw IOException("the server is busy (HTTP $responseCode)")
                }

                responseCode == HTTP_RANGE_NOT_SATISFIABLE &&
                    startOffset > 0L && contentLength == startOffset -> {
                    return 0L
                }

                else -> {
                    throw IOException("download request failed (HTTP $responseCode)")
                }
            }

            val written = copy(connection.inputStream, output, startOffset, bufferSize, onProgress)
            completed = true

            return written
        } finally {
            activeConnection = null
            if (!completed) {
                runCatching { connection.disconnect() }
            }
        }
    }

    private fun copy(
        input: InputStream,
        output: OutputStream,
        startOffset: Long,
        bufferSize: Int,
        onProgress: (downloadedBytes: Long) -> Unit,
    ): Long {
        val buffer = ByteArray(bufferSize)
        var total = 0L

        input.use { stream ->
            while (true) {
                if (cancelled || Thread.currentThread().isInterrupted) {
                    throw InterruptedIOException("download cancelled")
                }

                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue

                output.write(buffer, 0, read)
                total += read
                onProgress(startOffset + total)
            }
        }

        return total
    }

    /**
     * Asks for the first byte to learn the exact size and whether the host supports
     * ranges. The body itself is never written, so a host that ignores the range
     * cannot corrupt the file before the caller switches to the sequential path.
     */
    private fun probeContentLength(): Long {
        val connection =
            openConnection(
                startOffset = 0L,
                endOffset = 0L,
                useRangeHeader = true,
            )

        try {
            val responseCode = connection.responseCode

            return when {
                responseCode == HttpURLConnection.HTTP_PARTIAL -> {
                    val contentRange = connection.getHeaderField("Content-Range")
                    val total =
                        contentRange
                            ?.substringAfter("/")
                            ?.trim()
                            ?.toLongOrNull()

                    if (total == null || total <= 0L) {
                        throw IOException("the host did not announce the file size")
                    }
                    total
                }

                responseCode == HttpURLConnection.HTTP_OK -> {
                    throw RangeNotSupportedException()
                }

                responseCode == 403 || responseCode == 404 || responseCode == 410 -> {
                    throw ExpiredLinkException(
                        "the download link expired (HTTP $responseCode${errorDetails(connection)})",
                    )
                }

                responseCode == 429 || responseCode >= 500 -> {
                    throw IOException("the server is busy (HTTP $responseCode)")
                }

                else -> {
                    throw IOException("download request failed (HTTP $responseCode)")
                }
            }
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** More connections for larger files; a single one for files that are barely split. */
    private fun segmentCount(totalBytes: Long): Int =
        when {
            totalBytes < MIN_PARALLEL_BYTES -> 1
            totalBytes < 16L * 1024L * 1024L -> 3
            totalBytes < 64L * 1024L * 1024L -> 4
            else -> 6
        }

    private fun downloadSegment(
        channel: FileChannel,
        segmentStart: Long,
        segmentEnd: Long,
        bufferSize: Int,
        downloadedBytes: AtomicLong,
        aborted: AtomicBoolean,
        onProgress: (Long) -> Unit,
    ) {
        var position = segmentStart
        var failedAttempts = 0

        while (position <= segmentEnd) {
            if (cancelled || aborted.get() || Thread.currentThread().isInterrupted) {
                throw InterruptedIOException("download cancelled")
            }

            val windowEnd = minOf(position + PARALLEL_CHUNK_SIZE_BYTES - 1L, segmentEnd)
            val connection =
                openConnection(
                    startOffset = position,
                    endOffset = windowEnd,
                    useRangeHeader = true,
                )
            activeConnections.add(connection)
            var completed = false

            try {
                val responseCode = connection.responseCode

                when {
                    responseCode == HttpURLConnection.HTTP_PARTIAL -> {
                        val contentRange = connection.getHeaderField("Content-Range")
                        val rangeStart =
                            contentRange
                                ?.substringAfter("bytes ")
                                ?.substringBefore("-")
                                ?.trim()
                                ?.toLongOrNull()

                        if (rangeStart != null && rangeStart != position) {
                            throw IOException(
                                "unexpected range start $rangeStart (expected $position)",
                            )
                        }

                        val total =
                            contentRange
                                ?.substringAfter("/")
                                ?.trim()
                                ?.toLongOrNull()
                        if (total != null && total != contentLength) {
                            throw IOException("the file size changed during the download")
                        }
                    }

                    responseCode == HttpURLConnection.HTTP_OK -> {
                        throw RangeNotSupportedException()
                    }

                    responseCode == 403 || responseCode == 404 || responseCode == 410 -> {
                        throw ExpiredLinkException(
                            "the download link expired (HTTP $responseCode${errorDetails(connection)})",
                        )
                    }

                    responseCode == 429 || responseCode >= 500 -> {
                        throw IOException("the server is busy (HTTP $responseCode)")
                    }

                    else -> {
                        throw IOException("download request failed (HTTP $responseCode)")
                    }
                }

                val added =
                    copyToChannel(
                        input = connection.inputStream,
                        channel = channel,
                        startOffset = position,
                        endOffset = windowEnd,
                        bufferSize = bufferSize,
                        downloadedBytes = downloadedBytes,
                        aborted = aborted,
                        onProgress = onProgress,
                    )

                if (added <= 0L) throw IOException("no data received at byte $position")

                position += added
                failedAttempts = 0
                completed = true
            } catch (error: IOException) {
                val retryable =
                    error !is ExpiredLinkException &&
                        error !is RangeNotSupportedException &&
                        error !is InterruptedIOException

                if (!retryable || cancelled || aborted.get() || failedAttempts >= MAX_RETRIES) {
                    throw error
                }

                failedAttempts++
                LOG("segment at $position interrupted (${error.message}), retry $failedAttempts")
                backoff(failedAttempts)
            } finally {
                activeConnections.remove(connection)
                if (!completed) runCatching { connection.disconnect() }
            }
        }
    }

    private fun copyToChannel(
        input: InputStream,
        channel: FileChannel,
        startOffset: Long,
        endOffset: Long,
        bufferSize: Int,
        downloadedBytes: AtomicLong,
        aborted: AtomicBoolean,
        onProgress: (Long) -> Unit,
    ): Long {
        val buffer = ByteArray(bufferSize)
        var position = startOffset

        input.use { stream ->
            while (position <= endOffset) {
                if (cancelled || aborted.get() || Thread.currentThread().isInterrupted) {
                    throw InterruptedIOException("download cancelled")
                }

                val maxRead = minOf(buffer.size.toLong(), endOffset - position + 1L).toInt()
                val read = stream.read(buffer, 0, maxRead)
                if (read < 0) break
                if (read == 0) continue

                writeAt(channel, buffer, read, position)
                position += read
                onProgress(downloadedBytes.addAndGet(read.toLong()))
            }
        }

        return position - startOffset
    }

    /** Writes the whole buffer at [position]; FileChannel may accept only parts of it. */
    private fun writeAt(
        channel: FileChannel,
        buffer: ByteArray,
        length: Int,
        position: Long,
    ) {
        val byteBuffer = ByteBuffer.wrap(buffer, 0, length)
        var written = 0L

        while (byteBuffer.hasRemaining()) {
            val count = channel.write(byteBuffer, position + written)
            if (count <= 0) {
                Thread.yield()
                continue
            }
            written += count
        }
    }

    /**
     * Keeps the most useful failure: an expired link can be renewed, a range
     * rejection can be retried sequentially, while a socket error that the abort
     * caused must not hide either of them. Returns true when the caller should
     * abort the remaining segments.
     */
    private fun recordFailure(
        failure: AtomicReference<Throwable>,
        error: Throwable,
    ): Boolean {
        while (true) {
            val current = failure.get()
            if (current != null && failurePriority(current) >= failurePriority(error)) {
                return false
            }
            if (failure.compareAndSet(current, error)) return true
        }
    }

    private fun failurePriority(error: Throwable): Int =
        when (error) {
            is ExpiredLinkException -> 3
            is RangeNotSupportedException -> 2
            else -> 1
        }

    private fun disconnectConnections() {
        activeConnections.forEach { connection ->
            runCatching { connection.disconnect() }
        }
        activeConnections.clear()
    }

    private fun openConnection(
        startOffset: Long,
        endOffset: Long,
        useRangeHeader: Boolean,
    ): HttpURLConnection {
        val url = buildUrl(startOffset)

        val connection: URLConnection =
            if (proxy == null) {
                URL(url).openConnection()
            } else {
                // googlevideo binds the signed URL to the IP of the resolver, so a proxied
                // link must be fetched through the same proxy
                URL(url).openConnection(proxy)
            }

        return (connection as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
            // keeps the byte count of the response equal to the size of the file
            setRequestProperty("Accept-Encoding", "identity")

            // googlevideo answers 403 when a stream is requested without a range, so the
            // download always asks for one bounded chunk and continues from the last byte
            if (useRangeHeader) {
                setRequestProperty("Range", "bytes=$startOffset-$endOffset")
            }
        }
    }

    /** Rewrites only the value of the `range` query parameter and keeps every other byte. */
    private fun buildUrl(startOffset: Long): String {
        if (startOffset <= 0L || !urlHasRangeParameter) return downloadUrl
        return downloadUrl.replace(Regex("([?&]$RANGE_PARAMETER=)[^&]*"), "$1$startOffset-")
    }

    /** The first bytes of an error response, they name the reason (IP-bound, expired, ...). */
    private fun errorDetails(connection: HttpURLConnection): String =
        try {
            val text =
                connection.errorStream
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    ?.take(400)

            if (text.isNullOrBlank()) "" else ": $text"
        } catch (error: Exception) {
            ""
        }

    private fun backoff(attempt: Int) {
        try {
            Thread.sleep(RETRY_DELAY_MS * attempt)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("download cancelled")
        }
    }

    private fun parseQueryParameters(url: String): Map<String, String> {
        val query =
            try {
                java.net.URI(url).rawQuery
            } catch (error: Exception) {
                null
            } ?: return emptyMap()

        val parameters = mutableMapOf<String, String>()

        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue

            val name = decodeQueryValue(pair.substringBefore('='))
            val value = decodeQueryValue(pair.substringAfter('=', ""))
            parameters[name] = value
        }

        return parameters
    }

    private fun decodeQueryValue(value: String): String =
        try {
            java.net.URLDecoder.decode(value, "UTF-8")
        } catch (error: Exception) {
            value
        }

    companion object {
        private const val RANGE_PARAMETER = "range"
        private const val QUERY_MIME = "mime"
        private const val QUERY_CLEN = "clen"
        private const val DEFAULT_EXTENSION = ".webm"
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 1_000L
        private const val MIN_BUFFER_SIZE = 16L * 1024L
        private const val MAX_BUFFER_SIZE = 2L * 1024L * 1024L

        /**
         * Size of a single range request. Larger chunks keep one connection open
         * for longer and avoid a TLS handshake every few megabytes. An interrupted
         * chunk is still resumed from the last written byte, so a dropped
         * connection does not lose progress.
         */
        private const val CHUNK_SIZE_BYTES = 32L * 1024L * 1024L

        /** A file below this size is not worth several connections. */
        private const val MIN_PARALLEL_BYTES = 2L * 1024L * 1024L

        /**
         * Bounded window per parallel request. Smaller than a whole segment, so a
         * connection that googlevideo closes early is renewed close to the last
         * written byte instead of restarting a very large request.
         */
        private const val PARALLEL_CHUNK_SIZE_BYTES = 16L * 1024L * 1024L
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
    }
}
