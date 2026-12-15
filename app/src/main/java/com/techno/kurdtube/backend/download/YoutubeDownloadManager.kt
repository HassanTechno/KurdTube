package com.techno.kurdtube.backend.download

import android.content.Context
import android.net.Uri
import com.techno.kurdtube.backend.library.Song
import com.techno.kurdtube.backend.library.SongManager
import com.techno.kurdtube.backend.utils.DownloadLog
import com.techno.kurdtube.backend.utils.LOG
import com.techno.kurdtube.backend.utils.async
import com.techno.kurdtube.backend.utils.sync
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.Future

class YoutubeDownloadManager(
    private val context: Context,
    private val songManager: SongManager,
    /** True when the user turned on the in-app public proxy. */
    private val isProxyEnabled: () -> Boolean = { false },
    /** Blocking: returns a proxy that can reach YouTube, null when none works. */
    private val findProxy: () -> Proxy? = { null },
    /** Drops the cached proxy after a failed proxied download. */
    private val invalidateProxy: () -> Unit = {},
) {
    private val downloadState = YoutubeDownloadState()

    fun getDownloadState(): YoutubeDownloadState = downloadState

    /**
     * True while bytes are downloaded, the MP3 conversion is still running, or a
     * downloaded playlist has not been added to the library yet.
     */
    fun isBusy(): Boolean =
        downloadState.active ||
            processing ||
            downloadState.playlistName.isNotBlank() ||
            downloadState.playlistStage != PlaylistStage.NONE

    private var downloadThread: Future<*>? = null
    private var lastFileUri: Uri? = null

    private var currentDownload: YoutubeDownload? = null
    private var cancelled = false

    /** Set on the download thread, read on the main thread to block a second download. */
    @Volatile
    private var processing = false

    private var lastReportedBytes = 0L
    private var lastReportTime = 0L

    fun start(
        downloadInfo: YoutubeDownloadInfo,
        bufferBytes: Long,
        onSuccess: (song: Song, removedUris: Set<Uri>) -> Unit,
    ) {
        // only one download at a time
        if (isBusy()) return

        val download = YoutubeDownload(downloadInfo)
        val videoId = YoutubeApi.extractVideoId(downloadInfo.videoUrl.toString())

        prepareDownload(download, download.fileName)

        downloadThread =
            async {
                val removedUris = mutableSetOf<Uri>()

                try {
                    val song =
                        downloadSong(
                            downloadInfo = downloadInfo,
                            videoId = videoId,
                            bufferBytes = bufferBytes,
                            removedUris = removedUris,
                            proxy = null,
                            closeDialogWhenProcessing = true,
                        )

                    // Post the "download complete" notification only after the MP3
                    // is ready and the song can be handed to the library.
                    DownloadService.complete(
                        context,
                        song.title.ifBlank { download.fileName },
                    )

                    sync { onSuccess(song, removedUris.toSet()) }
                } catch (error: Throwable) {
                    LOG("DOWNLOAD FAILED ${error.message}")
                    DownloadLog.append(context, "download failed: ${error.message}")

                    if (!cancelled) {
                        sync { downloadState.fail() }
                    }

                    DownloadService.stop()
                } finally {
                    finishDownloadThread()
                }
            }
    }

    /**
     * Downloads every video of [playlistInfo] one after another. The progress dialog
     * stays open between the songs; [onSongDownloaded] is called on the main thread
     * after each song is ready, and [onFinished] after the last one.
     */
    fun startPlaylist(
        playlistInfo: YoutubePlaylistDownloadInfo,
        bufferBytes: Long,
        /** Only these videos of the playlist; null downloads the whole playlist. */
        selectedVideoIds: Set<String>? = null,
        onSongDownloaded: (song: Song, videoId: String, removedUris: Set<Uri>) -> Unit,
        onFinished: (downloaded: Int, failed: Int) -> Unit,
    ) {
        if (isBusy()) return

        preparePlaylistState(playlistInfo.title)

        downloadThread =
            async {
                var downloaded = 0
                var failed = 0
                var proxy: Proxy? = null

                try {
                    val playlist =
                        resolvePlaylist(playlistInfo.playlistId) { foundProxy ->
                            proxy = foundProxy
                        }

                    val title = playlist.title.ifBlank { playlistInfo.title }
                    val videos =
                        playlist.videos
                            .filter { video ->
                                selectedVideoIds == null || video.videoId in selectedVideoIds
                            }
                            // A playlist may contain the same video twice; download it once.
                            .distinctBy { video -> video.videoId }
                    if (videos.isEmpty()) {
                        throw YoutubeResolutionException("the playlist has no selected videos")
                    }

                    DownloadService.start(context, title)
                    sync {
                        downloadState.playlistName = title
                        downloadState.fileName = title
                        downloadState.playlistCount = videos.size
                        downloadState.setPlaylistTitles(
                            videos.map { video -> video.title.ifBlank { video.videoId } },
                        )
                    }

                    for ((index, video) in videos.withIndex()) {
                        if (cancelled) break

                        val stream =
                            try {
                                resolveStream(video.videoId, proxy) { foundProxy ->
                                    proxy = foundProxy
                                }
                            } catch (error: Exception) {
                                LOG("playlist song ${video.videoId} could not be resolved: ${error.message}")
                                DownloadLog.append(
                                    context,
                                    "playlist song ${video.videoId} resolve failed: ${error.message}",
                                )
                                failed++
                                sync {
                                    downloadState.setPlaylistItemState(
                                        index,
                                        PlaylistItemState.FAILED,
                                    )
                                }
                                continue
                            }

                        if (cancelled) break

                        sync {
                            downloadState.preparePlaylistSong(
                                name = stream.title.ifBlank { video.title },
                                size = stream.contentLength,
                                index = index + 1,
                                count = videos.size,
                            )
                        }

                        val removedUris = mutableSetOf<Uri>()

                        try {
                            val song =
                                downloadSong(
                                    downloadInfo =
                                        YoutubeDownloadInfo(
                                            videoTitle = stream.title.ifBlank { video.title },
                                            videoUrl =
                                                Uri.parse(
                                                    "https://www.youtube.com/watch?v=${video.videoId}",
                                                ),
                                            downloadUrl = Uri.parse(stream.downloadUrl),
                                            mimeType = stream.mimeType,
                                            contentLength = stream.contentLength,
                                        ),
                                    videoId = video.videoId,
                                    bufferBytes = bufferBytes,
                                    removedUris = removedUris,
                                    proxy = proxy,
                                    closeDialogWhenProcessing = false,
                                )

                            downloaded++
                            sync {
                                downloadState.setPlaylistItemState(
                                    index = index,
                                    state = PlaylistItemState.COMPLETED,
                                    song = song,
                                )
                                onSongDownloaded(song, video.videoId, removedUris.toSet())
                            }
                        } catch (error: Throwable) {
                            if (cancelled) break

                            LOG("PLAYLIST SONG FAILED ${error.message}")
                            DownloadLog.append(context, "playlist song failed: ${error.message}")
                            failed++
                            sync {
                                downloadState.setPlaylistItemState(
                                    index,
                                    PlaylistItemState.FAILED,
                                )
                            }
                        }
                    }

                    if (downloaded > 0) {
                        DownloadService.complete(
                            context,
                            playlist.title.ifBlank { playlistInfo.title },
                        )
                    } else {
                        DownloadService.stop()
                    }

                    // The remaining songs were neither downloaded nor failed when the
                    // user cancelled; report them so the partial result is explained.
                    if (cancelled) {
                        failed = (videos.size - downloaded).coerceAtLeast(failed)
                    }

                    sync {
                        downloadState.processing = false
                        downloadState.markPlaylistCreating()
                        onFinished(downloaded, failed)
                    }
                } catch (error: Throwable) {
                    LOG("PLAYLIST DOWNLOAD FAILED ${error.message}")
                    DownloadLog.append(context, "playlist download failed: ${error.message}")

                    DownloadService.stop()

                    sync {
                        downloadState.processing = false
                        onFinished(0, 0)
                    }
                } finally {
                    finishDownloadThread()
                }
            }
    }

    /** Resolves a playlist directly, then through a proxy when one is enabled. */
    private fun resolvePlaylist(
        playlistId: String,
        onProxyFound: (Proxy) -> Unit,
    ): YoutubePlaylistInfo =
        try {
            YoutubeApi.resolvePlaylist(playlistId)
        } catch (directError: Exception) {
            if (!isProxyEnabled()) throw directError

            DownloadLog.append(context, "playlist resolve failed: ${directError.message}")
            val proxy =
                try {
                    findProxy()
                } catch (scanError: Exception) {
                    LOG("playlist proxy scan failed: ${scanError.message}")
                    null
                } ?: throw directError

            onProxyFound(proxy)
            YoutubeApi.resolvePlaylist(playlistId, proxy)
        }

    /** Resolves one song, using the playlist proxy and scanning one when needed. */
    private fun resolveStream(
        videoId: String,
        proxy: Proxy?,
        onProxyFound: (Proxy) -> Unit,
    ): YoutubeAudioStream =
        try {
            YoutubeApi.resolveAudio(videoId, proxy)
        } catch (error: Exception) {
            if (proxy != null || !isProxyEnabled()) throw error

            val foundProxy =
                try {
                    findProxy()
                } catch (scanError: Exception) {
                    LOG("song proxy scan failed: ${scanError.message}")
                    null
                } ?: throw error

            onProxyFound(foundProxy)
            YoutubeApi.resolveAudio(videoId, foundProxy)
        }

    /** Resets state and starts the foreground service for a single download. */
    private fun prepareDownload(
        download: YoutubeDownload,
        displayName: String,
    ) {
        currentDownload = download
        cancelled = false
        lastReportedBytes = 0L
        lastReportTime = 0L
        lastFileUri = null

        downloadState.prepare(displayName, download.contentLength)

        // A foreground service keeps the process and the network transfer alive
        // when the app is in the background, and hosts the progress/completion
        // notifications. The notification's cancel action calls back into cancel().
        DownloadService.cancelHandler = { cancel() }
        DownloadService.start(context, displayName)
    }

    private fun preparePlaylistState(title: String) {
        currentDownload = null
        cancelled = false
        lastReportedBytes = 0L
        lastReportTime = 0L
        lastFileUri = null

        downloadState.preparePlaylist(name = title, count = 0)
        DownloadService.cancelHandler = { cancel() }

        // Keep the process alive while the playlist pages are resolved; the title is
        // updated again when the resolved playlist name is known.
        DownloadService.start(context, title)
    }

    /**
     * Downloads, converts and publishes one song. Throws when the song could not be
     * downloaded; the partial file is removed first.
     */
    private fun downloadSong(
        downloadInfo: YoutubeDownloadInfo,
        videoId: String?,
        bufferBytes: Long,
        removedUris: MutableSet<Uri>,
        proxy: Proxy?,
        closeDialogWhenProcessing: Boolean,
    ): Song {
        var current = YoutubeDownload(downloadInfo, proxy)
        currentDownload = current
        lastFileUri = null
        lastReportedBytes = 0L
        lastReportTime = 0L

        var uri: Uri? = null

        try {
            var currentUri = createSongFile(current)
            uri = currentUri

            var written = 0L
            var renewals = 0
            var activeProxy = proxy
            var proxyScanAttempted = false

            while (true) {
                try {
                    written = downloadFile(current, currentUri, bufferBytes, removedUris)
                    break
                } catch (error: ExpiredLinkException) {
                    // googlevideo signs the link for the requesting IP, so a new network
                    // path (proxy, mobile data, VPN) makes it invalid. Ask for a new one.
                    DownloadLog.append(
                        context,
                        "link refused${if (activeProxy != null) " (proxy)" else " (direct)"}: " +
                            error.message,
                    )

                    if (cancelled || videoId == null || renewals >= MAX_LINK_RENEWALS) {
                        DownloadLog.append(
                            context,
                            "download failed after $renewals renewals: ${error.message}",
                        )
                        throw error
                    }

                    if (activeProxy != null) {
                        // the proxy did not help either: drop it and go direct again
                        invalidateProxy()
                        DownloadLog.append(context, "proxy download failed, retrying direct")
                        activeProxy = null
                    } else if (renewals >= 1 && !proxyScanAttempted && isProxyEnabled()) {
                        // the first renewal stays direct; only a second 403 triggers
                        // the proxy scan, and only once per download
                        proxyScanAttempted = true
                        activeProxy =
                            try {
                                findProxy()
                            } catch (scanError: Exception) {
                                LOG("download proxy scan failed: ${scanError.message}")
                                null
                            }

                        if (activeProxy != null) {
                            DownloadLog.append(
                                context,
                                "download proxy: ${proxyLabel(activeProxy)}",
                            )
                        } else {
                            DownloadLog.append(
                                context,
                                "no working download proxy, staying direct",
                            )
                        }
                    }

                    renewals++
                    LOG("download link expired, resolving a fresh one ($renewals, proxy=${activeProxy != null})")

                    val next =
                        try {
                            resolveDownload(videoId, activeProxy)
                        } catch (resolveError: Exception) {
                            if (activeProxy == null) throw resolveError

                            // a broken proxy must not cost the download
                            invalidateProxy()
                            DownloadLog.append(
                                context,
                                "proxy resolve failed: ${resolveError.message}",
                            )
                            activeProxy = null
                            resolveDownload(videoId, null)
                        }

                    current = next
                    currentDownload = current

                    deleteIntermediate(currentUri, removedUris)
                    lastReportedBytes = 0L
                    currentUri = createSongFile(current)
                    uri = currentUri
                    reportProgress(0L, current.contentLength)
                }
            }

            val downloadedUri = lastFileUri ?: currentUri

            // The bytes are on disk. A single download closes the progress dialog
            // now and finishes the MP3 in the background; a playlist keeps the
            // dialog open and only switches to the preparing state.
            processing = true
            DownloadService.showPreparing()
            sync {
                downloadState.updateProgress(written, current.contentLength)
                downloadState.processing = true
                if (closeDialogWhenProcessing) {
                    downloadState.finish()
                }
            }

            val finishedUri =
                convertToMp3(downloadedUri, current.fileName)
                    ?: downloadedUri

            if (finishedUri != downloadedUri) {
                deleteIntermediate(downloadedUri, removedUris)
            }

            lastFileUri = finishedUri

            return songManager.getSingleSong(finishedUri)
        } catch (error: Throwable) {
            (lastFileUri ?: uri)?.let { failedUri ->
                async {
                    runCatching { songManager.deleteSong(failedUri) }
                }
            }

            throw error
        } finally {
            processing = false
            sync { downloadState.processing = false }
            currentDownload = null
        }
    }

    private fun finishDownloadThread() {
        processing = false
        DownloadService.cancelHandler = null
        DownloadService.stop()
        sync { downloadState.processing = false }
        currentDownload = null
    }

    /**
     * Deletes an intermediate file and remembers its URI. MediaStore deletions are
     * best effort: on Android 10+ the file was pending and was never visible in the
     * library, so a failure must not break a finished download.
     */
    private fun deleteIntermediate(
        uri: Uri,
        removedUris: MutableSet<Uri>,
    ) {
        val deleted =
            runCatching { songManager.deleteSong(uri) }
                .onFailure { error ->
                    LOG("could not delete the intermediate file: ${error.message}")
                }.getOrNull()

        if (deleted != null) {
            removedUris.add(uri)
        }
    }

    /**
     * Downloads into the file behind [uri]. Large files use several parallel range
     * requests when the storage can write at arbitrary offsets; the sequential
     * downloader remains the fallback (host without range support, no seekable file).
     */
    private fun downloadFile(
        download: YoutubeDownload,
        uri: Uri,
        bufferBytes: Long,
        removedUris: MutableSet<Uri>,
    ): Long {
        val onProgress: (Long) -> Unit = { downloadedBytes ->
            reportProgress(downloadedBytes, download.contentLength)
        }

        if (download.supportsParallelDownload) {
            val randomAccessFile = songManager.openSongForRandomAccess(uri)

            if (randomAccessFile != null) {
                try {
                    return download.start(randomAccessFile.channel, bufferBytes, onProgress)
                } catch (error: RangeNotSupportedException) {
                    LOG("host does not support parallel ranges, downloading sequentially")
                    // close before the partially written file is deleted
                    runCatching { randomAccessFile.close() }
                    return restartSequentially(
                        download,
                        uri,
                        bufferBytes,
                        onProgress,
                        removedUris,
                    )
                } finally {
                    runCatching { randomAccessFile.close() }
                }
            }

            LOG("no seekable file available, downloading sequentially")
        }

        return downloadSequentially(download, uri, bufferBytes, onProgress, removedUris)
    }

    /** Throws away a partial parallel download and restarts the file with one connection. */
    private fun restartSequentially(
        download: YoutubeDownload,
        uri: Uri,
        bufferBytes: Long,
        onProgress: (Long) -> Unit,
        removedUris: MutableSet<Uri>,
    ): Long {
        deleteIntermediate(uri, removedUris)

        val newUri = createSongFile(download)
        lastReportedBytes = 0L

        return downloadSequentially(download, newUri, bufferBytes, onProgress, removedUris)
    }

    /**
     * Streams the file through a normal output stream. When the host ignores the
     * resume request the file is thrown away and downloaded from the beginning once.
     */
    private fun downloadSequentially(
        download: YoutubeDownload,
        uri: Uri,
        bufferBytes: Long,
        onProgress: (Long) -> Unit,
        removedUris: MutableSet<Uri>,
    ): Long {
        val outputStream =
            songManager.openSongForWriting(uri)
                ?: throw IllegalStateException("openFileForWriting error")

        return try {
            download.start(outputStream, bufferBytes, onProgress)
        } catch (error: RangeNotSupportedException) {
            LOG("host does not support resuming, downloading from the beginning again")

            deleteIntermediate(uri, removedUris)

            val newUri = createSongFile(download)
            lastFileUri = newUri

            val newOutputStream =
                songManager.openSongForWriting(newUri)
                    ?: throw IllegalStateException("openFileForWriting error")

            lastReportedBytes = 0L
            download.start(newOutputStream, bufferBytes, onProgress)
        }
    }

    /**
     * Converts the downloaded stream into an MP3 so the library holds a real `.mp3` file.
     * Returns `null` when the conversion is not possible and the downloaded file should be
     * kept as it is.
     */
    private fun convertToMp3(
        sourceUri: Uri,
        fileName: String,
    ): Uri? {
        val mp3Uri =
            try {
                songManager.createSong(
                    fileName = sanitizeFileName(fileName),
                    extension = MP3_EXTENSION,
                    mimeType = MP3_MIME_TYPE,
                    isPending = true,
                )
            } catch (error: Throwable) {
                LOG("could not create the mp3 file: ${error.message}")
                null
            } ?: return publishSourceOrThrow(sourceUri)

        lastFileUri = mp3Uri

        val outputStream = songManager.openSongForWriting(mp3Uri)
        val inputFile = songManager.openSongForReading(sourceUri)

        if (outputStream == null || inputFile == null) {
            LOG("could not open the files for the mp3 conversion")
            runCatching { outputStream?.close() }
            runCatching { inputFile?.close() }
            runCatching { songManager.deleteSong(mp3Uri) }
            return publishSourceOrThrow(sourceUri)
        }

        val converted =
            try {
                Mp3Converter.convert(
                    source = inputFile,
                    output = outputStream,
                    shouldCancel = { cancelled },
                )
            } catch (error: Throwable) {
                LOG("MP3 conversion failed: ${error.message}")
                false
            } finally {
                runCatching { outputStream.close() }
                runCatching { inputFile.close() }
            }

        if (!converted) {
            runCatching { songManager.deleteSong(mp3Uri) }
            return publishSourceOrThrow(sourceUri)
        }

        if (!songManager.publishSong(mp3Uri)) {
            LOG("could not make the mp3 file visible")
            runCatching { songManager.deleteSong(mp3Uri) }
            return publishSourceOrThrow(sourceUri)
        }

        return mp3Uri
    }

    /**
     * Publishes the downloaded container when the MP3 conversion was not possible.
     * Returns `null` because the caller keeps using [sourceUri].
     */
    private fun publishSourceOrThrow(sourceUri: Uri): Uri? {
        if (songManager.publishSong(sourceUri)) {
            lastFileUri = sourceUri
            return null
        }

        throw IllegalStateException("could not publish the downloaded file")
    }

    private fun createSongFile(download: YoutubeDownload): Uri {
        val uri =
            songManager.createSong(
                fileName = sanitizeFileName(download.fileName),
                extension = download.fileExtension,
                mimeType = download.mimeType,
                isPending = true,
            ) ?: throw IllegalStateException("createFile error")

        lastFileUri = uri
        return uri
    }

    private fun reportProgress(
        downloadedBytes: Long,
        totalBytes: Long,
    ) {
        val now = System.currentTimeMillis()
        val enoughData = downloadedBytes - lastReportedBytes >= PROGRESS_STEP_BYTES
        val enoughTime = now - lastReportTime >= PROGRESS_INTERVAL_MS

        if (!enoughData && !enoughTime) return

        lastReportedBytes = downloadedBytes
        lastReportTime = now

        // compose state must only be changed on the main thread
        sync {
            downloadState.updateProgress(downloadedBytes, totalBytes)
            DownloadService.updateProgress(
                downloadedBytes,
                totalBytes,
                downloadState.speedBytesPerSecond,
            )
        }
    }

    fun cancel() {
        if (!downloadState.active && downloadState.playlistCount == 0) return

        cancelled = true

        currentDownload?.cancel()
        downloadThread?.cancel(true)

        downloadState.active = false
        downloadState.speedBytesPerSecond = 0L
        DownloadService.stop()
    }

    /** File names come from the video title, so they can contain characters MediaStore rejects. */
    private fun sanitizeFileName(name: String): String {
        val cleaned =
            name
                .replace(ILLEGAL_FILE_NAME_CHARS, " ")
                .replace(WHITESPACES, " ")
                .trim()
                .trim('.')

        val limited =
            if (cleaned.length > MAX_FILE_NAME_LENGTH) {
                cleaned.substring(0, MAX_FILE_NAME_LENGTH)
            } else {
                cleaned
            }

        return limited.ifBlank { FALLBACK_FILE_NAME }
    }

    /** Resolves a fresh signed link, through [proxy] when one is given. */
    private fun resolveDownload(
        videoId: String,
        proxy: Proxy?,
    ): YoutubeDownload {
        val stream = YoutubeApi.resolveAudio(videoId, proxy)

        return YoutubeDownload(
            stream.title,
            stream.downloadUrl,
            stream.mimeType,
            stream.contentLength,
            proxy,
        )
    }

    private fun proxyLabel(proxy: Proxy): String {
        val address = proxy.address() as? InetSocketAddress
        return if (address != null) "${address.hostString}:${address.port}" else proxy.toString()
    }

    companion object {
        private const val PROGRESS_STEP_BYTES = 32L * 1024L
        private const val PROGRESS_INTERVAL_MS = 250L

        /** direct, proxy, direct and one more direct attempt */
        private const val MAX_LINK_RENEWALS = 4
        private const val MAX_FILE_NAME_LENGTH = 120
        private const val FALLBACK_FILE_NAME = "audio"
        private const val MP3_EXTENSION = ".mp3"
        private const val MP3_MIME_TYPE = "audio/mpeg"

        private val ILLEGAL_FILE_NAME_CHARS = Regex("""[\\/:*?"<>|]""")
        private val WHITESPACES = Regex("\\s+")
    }
}
