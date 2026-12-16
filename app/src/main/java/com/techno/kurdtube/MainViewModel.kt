package com.techno.kurdtube

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.techno.kurdtube.backend.analytics.AnalyticsManager
import com.techno.kurdtube.backend.download.PlaylistStage
import com.techno.kurdtube.backend.download.YoutubeApi
import com.techno.kurdtube.backend.download.YoutubeDownloadInfo
import com.techno.kurdtube.backend.download.YoutubeDownloadManager
import com.techno.kurdtube.backend.download.YoutubePlaylistDownloadInfo
import com.techno.kurdtube.backend.download.YoutubePlaylistVideo
import com.techno.kurdtube.backend.library.CutResult
import com.techno.kurdtube.backend.library.LibraryManager
import com.techno.kurdtube.backend.library.Song
import com.techno.kurdtube.backend.locale.AppLanguage
import com.techno.kurdtube.backend.locale.LocaleManager
import com.techno.kurdtube.backend.permission.AppPermissionManager
import com.techno.kurdtube.backend.player.PlayerManager
import com.techno.kurdtube.backend.proxy.PublicProxyManager
import com.techno.kurdtube.backend.screen.Screen
import com.techno.kurdtube.backend.screen.ScreenManager
import com.techno.kurdtube.backend.setting.Setting
import com.techno.kurdtube.backend.setting.SettingManager
import com.techno.kurdtube.backend.update.UpdateManager
import com.techno.kurdtube.backend.utils.LOG
import com.techno.kurdtube.backend.utils.async
import com.techno.kurdtube.backend.utils.sync
import com.techno.kurdtube.frontend.components.currentBrowser

data class CutUiState(
    val song: Song,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long,
    val processing: Boolean = false,
    val progress: Float = 0f,
    val result: CutResult? = null,
    val renamed: Boolean = false,
    val error: Boolean = false,
)

/**
 * A playlist link received from another app. The song list is resolved first so the
 * user can choose which songs are downloaded; [loading] and [failed] drive the dialog.
 */
data class SharedPlaylistUiState(
    val playlistId: String,
    val title: String = "",
    val videos: List<YoutubePlaylistVideo> = emptyList(),
    val selectedVideoIds: Set<String> = emptySet(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** False when the playlist is opened from the in-app browser. */
    val fromSharedLink: Boolean = true,
) {
    val allSelected: Boolean
        get() = videos.isNotEmpty() && selectedVideoIds.size == videos.size
}

class MainViewModel(
    application: Application,
) : AndroidViewModel(application) {
    init {
        LOG("init MainViewModel")
    }

    private fun getAppContext(): Context = getApplication<Application>().applicationContext

    val screenManager = ScreenManager(getAppContext())

    val libraryManager = LibraryManager(getAppContext())

    val analyticsManager = AnalyticsManager(getAppContext())

    val playerManager = PlayerManager(analyticsManager)

    val settingManager = SettingManager(getAppContext())

    val permissionManager = AppPermissionManager(getAppContext())

    private val publicProxyManager = PublicProxyManager()

    private var searchReadyState by mutableStateOf(false)
    private var proxyLoadingState by mutableStateOf(false)

    init {
        if (isPublicProxyEnabled()) {
            configurePublicProxy()
        } else {
            searchReadyState = true
        }
    }

    fun isSearchReady(): Boolean = searchReadyState

    fun isProxyLoading(): Boolean = proxyLoadingState

    fun isPublicProxyEnabled(): Boolean = settingManager.getSetting(Setting.USE_PUBLIC_PROXY).toBoolean()

    fun configurePublicProxy() {
        proxyLoadingState = true
        searchReadyState = false

        publicProxyManager.configure { result ->
            proxyLoadingState = false
            // A missing proxy list must not block the browser: fall back to a
            // direct connection and let the page report its own error.
            searchReadyState = true
            result.exceptionOrNull()?.let {
                LOG("public proxy setup failed: ${it.message}")
                showToast(R.string.proxy_unavailable)
            }
        }
    }

    fun setPublicProxyEnabled(enabled: Boolean) {
        // Persist the choice: the button on the "page did not load" screen is a
        // user decision too, so it must survive a restart and keep the settings
        // switch in sync.
        settingManager.setSetting(Setting.USE_PUBLIC_PROXY.name, enabled.toString())

        if (enabled) {
            configurePublicProxy()
        } else {
            proxyLoadingState = true
            publicProxyManager.clear {
                proxyLoadingState = false
                searchReadyState = true
            }
        }
    }

    // download info ==========================================

    private var downloadInfoState by mutableStateOf(null as YoutubeDownloadInfo?)

    private var playlistInfoState by mutableStateOf(null as YoutubePlaylistDownloadInfo?)

    private val autoDownloadUrls = mutableListOf<String>()

    /** Video shared from YouTube that the user can confirm for download. */
    var shareDownloadPrompt by mutableStateOf(null as YoutubeDownloadInfo?)
        private set

    /** Playlist link shared from outside the app; the user picks the songs to download. */
    var sharedPlaylistUiState by mutableStateOf(null as SharedPlaylistUiState?)
        private set

    private var pendingSharedVideoId: String? = null
    private var pendingDownload = false
    private var pendingDownloadInfo: YoutubeDownloadInfo? = null
    private var pendingPlaylistInfo: YoutubePlaylistDownloadInfo? = null
    private var pendingPlaylistVideoIds: Set<String>? = null

    // cut state ==========================================

    /** The player's Cut dialog; null while it is closed. */
    var cutState by mutableStateOf(null as CutUiState?)
        private set

    fun hasFoundDownloadInfo(): Boolean = downloadInfoState != null

    fun hasFoundPlaylistInfo(): Boolean = playlistInfoState != null

    /**
     * The playlist page that the browser currently shows. The full video list is
     * resolved when the user taps "Download playlist", so opening a playlist does
     * not start a chain of network requests.
     */
    fun updatePlaylistInfo(playlistInfo: YoutubePlaylistDownloadInfo?) {
        if (playlistInfo?.playlistId == playlistInfoState?.playlistId &&
            playlistInfo?.title == playlistInfoState?.title
        ) {
            return
        }

        playlistInfoState = playlistInfo
    }

    fun updateDownloadInfo(downloadInfo: YoutubeDownloadInfo?) {
        if (downloadInfoState == downloadInfo) return

        if (downloadInfo == null) {
            // Keep a shared-video prompt (and its info) stable while the browser
            // reloads; it is cleared when the user acts or another video resolves.
            if (shareDownloadPrompt != null) return

            LOG("url is null")
            downloadInfoState = null
            return
        }

        LOG("url is ${downloadInfo.downloadUrl}")
        downloadInfoState = downloadInfo

        val videoId = YoutubeApi.extractVideoId(downloadInfo.videoUrl.toString())
        val downloadKey = videoId ?: downloadInfo.videoUrl.toString()
        val isSharedVideo = pendingSharedVideoId != null && videoId == pendingSharedVideoId
        val autoDownload = settingManager.getSetting(Setting.AUTO_DOWNLOAD).toBoolean()

        if (shareDownloadPrompt != null && !isSharedVideo) {
            // the browser left the shared video while its confirmation dialog was open
            pendingSharedVideoId = null
            shareDownloadPrompt = null
        }

        if (isSharedVideo) {
            if (!autoDownload) {
                shareDownloadPrompt = downloadInfo
                return
            }

            // auto download is enabled, so no confirmation dialog is needed
            pendingSharedVideoId = null
        }

        if (autoDownload && !autoDownloadUrls.contains(downloadKey)) {
            autoDownloadUrls.add(downloadKey)
            startDownload()
        }
    }

    // download ==========================================

    val downloadManager =
        YoutubeDownloadManager(
            getAppContext(),
            libraryManager.songManager,
            isProxyEnabled = { isPublicProxyEnabled() },
            findProxy = { publicProxyManager.findDownloadProxy() },
            invalidateProxy = { publicProxyManager.invalidateDownloadProxy() },
        )

    fun startDownload() {
        val downloadInfo = downloadInfoState ?: return

        if (downloadManager.isBusy()) {
            if (downloadManager.getDownloadState().processing) {
                showToast(R.string.toast_download_preparing)
            }
            return
        }

        val videoId = YoutubeApi.extractVideoId(downloadInfo.videoUrl.toString())
        if (videoId != null && libraryManager.findDownloadedSong(videoId) != null) {
            showToast(R.string.toast_already_downloaded)
            return
        }

        if (permissionManager.getMissingPermission() != null) {
            pendingDownload = true
            pendingDownloadInfo = downloadInfo
            pendingPlaylistInfo = null
            return
        }

        pendingDownload = false
        pendingDownloadInfo = null
        pendingPlaylistInfo = null
        pendingSharedVideoId = null
        shareDownloadPrompt = null
        sharedPlaylistUiState = null

        val bufferBytes = settingManager.getSetting(Setting.DOWNLOAD_BUFFER).toInt() * 1000L
        analyticsManager.logDownloadStarted()
        downloadManager.start(downloadInfo, bufferBytes) { song, removedUris ->

            libraryManager.addToSongs(song, removedUris)

            analyticsManager.logDownloadCompleted()
            showToast(R.string.toast_download_completed)

            sync {
                if (settingManager.getSetting(Setting.PLAY_SONG_AFTER_DOWNLOAD).toBoolean()) {
                    playerManager.play(libraryManager.getSongs(), song)
                    screenManager.openScreen(Screen.PLAYER)
                }
            }

            // insert uri & videoId into database for later usage (e.g. loading thumbnails from yt)
            if (videoId != null) {
                libraryManager.databaseManager.writeLine("${song.contentUri} $videoId")
            }

            // Keep the download info so the browser's download button stays
            // available after a finished download. It is cleared when the
            // browser navigates to another page.
        }
    }

    /**
     * Downloads every song of the playlist that the browser currently shows and adds
     * the result as a new playlist with the same name. The downloaded songs are
     * hidden from the Songs tab but remain playable through that playlist.
     */
    fun startPlaylistDownload(selectedVideoIds: Set<String>? = null) {
        val playlistInfo = playlistInfoState ?: return

        if (downloadManager.isBusy()) {
            if (downloadManager.getDownloadState().processing) {
                showToast(R.string.toast_download_preparing)
            }
            return
        }

        if (permissionManager.getMissingPermission() != null) {
            pendingDownload = true
            pendingPlaylistInfo = playlistInfo
            pendingPlaylistVideoIds = selectedVideoIds
            pendingDownloadInfo = null
            return
        }

        pendingDownload = false
        pendingDownloadInfo = null
        pendingPlaylistInfo = null
        pendingPlaylistVideoIds = null
        pendingSharedVideoId = null
        shareDownloadPrompt = null
        sharedPlaylistUiState = null

        val bufferBytes = settingManager.getSetting(Setting.DOWNLOAD_BUFFER).toInt() * 1000L
        val downloadedSongs = mutableListOf<Song>()
        val downloadedUris = mutableListOf<String>()

        analyticsManager.logDownloadStarted()

        downloadManager.startPlaylist(
            playlistInfo = playlistInfo,
            bufferBytes = bufferBytes,
            selectedVideoIds = selectedVideoIds,
            onSongDownloaded = { song, videoId, removedUris ->
                // Hide first, so the Songs tab never shows a playlist song even for a
                // single frame while the playlist is still being prepared.
                libraryManager.hideSongsFromSongsTab(listOf(song))
                libraryManager.addToSongs(song, removedUris)
                libraryManager.databaseManager.writeLine("${song.contentUri} $videoId")

                downloadedSongs.add(song)
                downloadedUris.add(song.contentUri.toString())
                analyticsManager.logDownloadCompleted()
            },
            onFinished = { downloaded, failed ->
                val downloadState = downloadManager.getDownloadState()
                val playlistName =
                    downloadState.playlistName.ifBlank { playlistInfo.title }

                if (downloaded == 0) {
                    showToast(R.string.toast_playlist_download_failed)
                    downloadState.finishPlaylist()
                    return@startPlaylist
                }

                libraryManager.createPlaylist(playlistName, downloadedUris) { playlist ->
                    when {
                        playlist == null -> {
                            // Without the playlist the hidden songs would be
                            // unreachable, so show them in the Songs tab again.
                            libraryManager.showSongsInSongsTab(downloadedSongs)
                            showToast(R.string.toast_playlist_download_failed)
                        }

                        failed > 0 -> {
                            showToast(R.string.toast_playlist_download_partial, failed)
                        }

                        else -> {
                            showToast(R.string.toast_playlist_download_completed)
                        }
                    }

                    if (playlist == null) {
                        downloadState.finishPlaylist()
                    } else {
                        // Keep the completed state on screen briefly, so the user sees
                        // the success animation instead of the dialog vanishing.
                        downloadState.markPlaylistCompleted()
                        Handler(Looper.getMainLooper()).postDelayed(
                            { downloadState.finishPlaylist() },
                            900L,
                        )
                    }
                }
            },
        )
    }

    /** Starts a download that was waiting for the storage permission. */
    fun continuePendingDownload() {
        if (!pendingDownload) return
        pendingDownload = false

        // resume the exact video/playlist that was requested, even if the browser moved on
        val playlistInfo = pendingPlaylistInfo
        val playlistVideoIds = pendingPlaylistVideoIds
        pendingPlaylistInfo = null
        pendingPlaylistVideoIds = null

        if (playlistInfo != null) {
            playlistInfoState = playlistInfo
            startPlaylistDownload(playlistVideoIds)
            return
        }

        pendingDownloadInfo?.let { downloadInfoState = it }
        pendingDownloadInfo = null

        startDownload()
    }

    fun hideDownloadDialog() {
        val downloadState = downloadManager.getDownloadState()
        if (downloadState.playlistStage == PlaylistStage.COMPLETED) {
            // The Done button closes the completed dialog right away so the
            // browser's Download buttons return without waiting for the timer.
            downloadState.finishPlaylist()
            return
        }
        downloadState.hide()
        showToast(R.string.toast_download_hidden)
    }

    fun showDownloadDialog() {
        downloadManager.getDownloadState().hidden = false
    }

    fun clearShareDownloadPrompt() {
        shareDownloadPrompt = null
        pendingSharedVideoId = null
    }

    /** Downloads only the songs selected in the shared-playlist dialog. */
    fun startSharedPlaylistDownload() {
        val state = sharedPlaylistUiState ?: return
        if (state.loading || state.failed || state.selectedVideoIds.isEmpty()) return
        if (downloadManager.isBusy()) return
        sharedPlaylistUiState = null

        val resolved =
            playlistInfoState?.takeIf { it.playlistId == state.playlistId }
                ?: YoutubePlaylistDownloadInfo(state.playlistId, state.title)
        playlistInfoState = resolved
        startPlaylistDownload(state.selectedVideoIds)
    }

    fun toggleSharedPlaylistVideo(videoId: String) {
        val state = sharedPlaylistUiState ?: return
        if (state.loading || state.failed) return

        val selected = state.selectedVideoIds.toMutableSet()
        if (!selected.add(videoId)) {
            selected.remove(videoId)
        }
        sharedPlaylistUiState = state.copy(selectedVideoIds = selected)
    }

    fun toggleAllSharedPlaylistVideos() {
        val state = sharedPlaylistUiState ?: return
        if (state.loading || state.failed) return

        val selected =
            if (state.allSelected) {
                emptySet()
            } else {
                state.videos.map { it.videoId }.toSet()
            }
        sharedPlaylistUiState = state.copy(selectedVideoIds = selected)
    }

    fun retrySharedPlaylistResolution() {
        val state = sharedPlaylistUiState ?: return
        sharedPlaylistUiState =
            state.copy(
                loading = true,
                failed = false,
                videos = emptyList(),
                selectedVideoIds = emptySet(),
            )
        resolveSharedPlaylist(state.playlistId)
    }

    private fun openSharedPlaylistPrompt(playlistId: String) {
        sharedPlaylistUiState = SharedPlaylistUiState(playlistId = playlistId)
        resolveSharedPlaylist(playlistId)
    }

    private fun resolveSharedPlaylist(playlistId: String) {
        async {
            // The playlist page may be blocked even when the app itself is usable.
            // Resolve directly first, then through the public proxy when it is on.
            val resolved =
                runCatching {
                    try {
                        YoutubeApi.resolvePlaylist(playlistId)
                    } catch (directError: Exception) {
                        if (!isPublicProxyEnabled()) throw directError

                        LOG("shared playlist direct resolve failed: ${directError.message}")
                        val proxy =
                            publicProxyManager.findDownloadProxy() ?: throw directError
                        YoutubeApi.resolvePlaylist(playlistId, proxy)
                    }
                }.getOrNull()

            sync {
                val current =
                    sharedPlaylistUiState?.takeIf { it.playlistId == playlistId }
                        ?: return@sync

                val videos =
                    resolved
                        ?.videos
                        ?.distinctBy { video -> video.videoId }
                        .orEmpty()

                sharedPlaylistUiState =
                    if (videos.isEmpty()) {
                        current.copy(loading = false, failed = true)
                    } else {
                        current.copy(
                            title =
                                resolved?.title?.takeIf { it.isNotBlank() }
                                    ?: current.title,
                            videos = videos,
                            selectedVideoIds = videos.map { it.videoId }.toSet(),
                            loading = false,
                            failed = false,
                        )
                    }
            }
        }
    }

    fun clearSharePlaylistPrompt() {
        sharedPlaylistUiState = null
    }

    /**
     * Opens the song picker for the playlist page in the in-app browser. The
     * videos are resolved first, so the user chooses which songs to download.
     */
    fun openPlaylistSongPicker() {
        val playlistInfo = playlistInfoState ?: return
        if (downloadManager.isBusy()) {
            if (downloadManager.getDownloadState().processing) {
                showToast(R.string.toast_download_preparing)
            }
            return
        }

        sharedPlaylistUiState =
            SharedPlaylistUiState(
                playlistId = playlistInfo.playlistId,
                title = playlistInfo.title,
                fromSharedLink = false,
            )
        resolveSharedPlaylist(playlistInfo.playlistId)
    }

    // share ==========================================

    /** Opens the Android share sheet with the files of [songs]. */
    fun shareSongs(songs: List<Song>) {
        val targets = songs.distinctBy { it.contentUri }
        if (targets.isEmpty()) return

        val sendIntent =
            if (targets.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "audio/*"
                    putExtra(Intent.EXTRA_STREAM, targets.first().contentUri)
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "audio/*"
                    putParcelableArrayListExtra(
                        Intent.EXTRA_STREAM,
                        ArrayList(targets.map { it.contentUri }),
                    )
                }
            }

        sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val chooser =
            Intent.createChooser(
                sendIntent,
                LocaleManager.wrap(getAppContext()).getString(R.string.share_chooser_title),
            )
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getAppContext().startActivity(chooser)
    }

    // cut ==========================================

    fun openCutDialog(
        song: Song,
        durationMs: Long,
    ) {
        val duration = durationMs.coerceAtLeast(0L)
        cutState =
            CutUiState(
                song = song,
                durationMs = duration,
                startMs = 0L,
                endMs = duration,
            )
    }

    fun startCut(
        startMs: Long,
        endMs: Long,
    ) {
        val state = cutState ?: return
        if (state.processing || state.durationMs <= 0L) return
        if (endMs <= startMs) {
            cutState = state.copy(error = true)
            return
        }

        cutState =
            state.copy(
                startMs = startMs,
                endMs = endMs,
                processing = true,
                progress = 0f,
                result = null,
                renamed = false,
                error = false,
            )

        libraryManager.cutSong(
            song = state.song,
            startMs = startMs,
            endMs = endMs,
            onProgress = { progress ->
                cutState = cutState?.copy(progress = progress)
            },
            onFinished = { result ->
                cutState =
                    cutState?.copy(
                        processing = false,
                        progress = if (result != null) 1f else 0f,
                        result = result,
                        renamed = false,
                        error = result == null,
                    )
            },
        )
    }

    fun renameCut(newName: String) {
        val state = cutState ?: return
        val result = state.result ?: return
        if (state.renamed) return

        cutState = state.copy(processing = true, error = false)
        libraryManager.renameCut(result.uri, newName) { path ->
            cutState =
                cutState?.copy(
                    processing = false,
                    renamed = path != null,
                    error = path == null,
                    result =
                        if (path != null) {
                            CutResult(
                                uri = result.uri,
                                displayPath = path,
                                suggestedName = newName.ifBlank { result.suggestedName },
                            )
                        } else {
                            result
                        },
                )
        }
    }

    fun closeCutDialog(discardUnsaved: Boolean = true) {
        val state = cutState ?: return
        if (state.processing) return

        val result = state.result
        if (discardUnsaved && result != null && !state.renamed) {
            libraryManager.discardCut(result.uri)
        }
        cutState = null
    }

    fun dismissCutAfterSave() {
        cutState = null
    }

    private var lastDownloadUnavailableToastTime = 0L

    /** YouTube sometimes refuses to hand out an audio stream for the current network. */
    fun showDownloadUnavailableToast() {
        val now = System.currentTimeMillis()
        if (now - lastDownloadUnavailableToastTime < 5000L) return
        lastDownloadUnavailableToastTime = now
        showToast(R.string.toast_download_unavailable)
    }

    // update ==========================================

    val updateManager = UpdateManager(getAppContext())

    fun hasUpdatesEnabled(): Boolean = settingManager.getSetting(Setting.UPDATES).toBoolean()

    // browser ==========================================

    /**
     * A shared link can arrive at the activity before the browser exists, so it is kept
     * until the search screen creates the WebView.
     */
    private var pendingUrl: String? = null

    fun loadUrl(url: String) {
        pendingUrl = url
        currentBrowser?.let {
            pendingUrl = null
            it.loadUrl(url)
        }
    }

    /** Returns the link that was waiting for the browser, and forgets it. */
    fun consumePendingUrl(): String? {
        val url = pendingUrl
        pendingUrl = null
        return url
    }

    fun isResetBrowserEnabled(): Boolean = settingManager.getSetting(Setting.RESET_BROWSER).toBoolean()

    fun isKurdishOnlySearchEnabled(): Boolean = settingManager.getSetting(Setting.KURDISH_ONLY_SEARCH).toBoolean()

    fun getKurdishMusicSearchUrl(): String {
        val searchQuery =
            listOf(
                "kurdish music",
                "kurdi music",
                "kurmanji song",
                "kurmancî song",
                "sorani song",
                "soranî song",
                "badini song",
                "gorani song",
                "goranî song",
                "hawrami song",
                "hawramî song",
                "zazaki song",
                "zazakî song",
                "feyli song",
                "laki song",
            ).joinToString(" | ")

        return Uri
            .parse("https://www.youtube.com/results")
            .buildUpon()
            .appendQueryParameter("search_query", searchQuery)
            // YouTube's upload-date sort filter; newer uploads appear first.
            .appendQueryParameter("sp", "CAI=")
            .build()
            .toString()
    }

    // theme ==========================================

    // check isSystemInDarkMode
    private fun checkDarkMode(): Boolean {
        val uiMode = getAppContext().resources.configuration.uiMode
        return (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun getTheme(): Boolean =
        when (settingManager.getSetting(Setting.THEME)) {
            "Dark" -> true
            "Light" -> false
            else -> checkDarkMode()
        }

    // language ==========================================

    fun getLanguage(): AppLanguage = LocaleManager.getLanguage(getAppContext())

    fun setLanguage(languageCode: String) {
        LocaleManager.setLanguage(getAppContext(), languageCode)
        analyticsManager.logLanguageChanged(languageCode)
    }

    // other ==========================================

    var hasRequestedFinish by mutableStateOf(false)

    fun showToast(stringId: Int) {
        // the application context has the system locale, so resolve the string with the app language
        showToast(LocaleManager.wrap(getAppContext()).getString(stringId))
    }

    fun showToast(
        stringId: Int,
        vararg args: Any,
    ) {
        showToast(LocaleManager.wrap(getAppContext()).getString(stringId, *args))
    }

    fun showToast(text: String) {
        Toast.makeText(getAppContext(), text, Toast.LENGTH_SHORT).show()
    }

    fun openUrlInStandardBrowser(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        getAppContext().startActivity(intent)
    }

    fun loadSharedYoutubeUrlInBrowser(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return

        val sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (sharedText.isNullOrBlank()) {
            showToast(R.string.toast_share_no_youtube_link)
            return
        }

        val playlistUrl = YoutubeApi.extractPlaylistUrl(sharedText)
        val playlistId = playlistUrl?.let(YoutubeApi::extractPlaylistId)

        if (playlistUrl != null && playlistId != null) {
            if (sharedPlaylistUiState?.playlistId == playlistId) return

            shareDownloadPrompt = null
            pendingSharedVideoId = null
            openSharedPlaylistPrompt(playlistId)
            loadUrl(playlistUrl)
            screenManager.openScreen(Screen.SEARCH)
            return
        }

        val youtubeUrl = YoutubeApi.extractYoutubeUrl(sharedText)
        val videoId = youtubeUrl?.let(YoutubeApi::extractVideoId)

        if (youtubeUrl == null || videoId == null) {
            showToast(R.string.toast_share_no_youtube_link)
            return
        }

        val currentPromptVideoId =
            shareDownloadPrompt?.let {
                YoutubeApi.extractVideoId(it.videoUrl.toString())
            }
        if (videoId == pendingSharedVideoId || videoId == currentPromptVideoId) return

        shareDownloadPrompt = null
        pendingSharedVideoId = videoId
        loadUrl(youtubeUrl)
        screenManager.openScreen(Screen.SEARCH)
    }

    fun getGithubUrl(): String {
        val appName = getAppContext().getString(R.string.app_name)
        val accountName = getAppContext().getString(R.string.github_account)
        return "https://github.com/$accountName/$appName"
    }
}
