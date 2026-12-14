package com.techno.kurdtube.backend.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.webkit.*
import androidx.annotation.RequiresApi
import com.techno.kurdtube.backend.download.YoutubeApi
import com.techno.kurdtube.backend.download.YoutubeDownloadInfo
import com.techno.kurdtube.backend.download.YoutubePlaylistDownloadInfo
import com.techno.kurdtube.backend.utils.LOG

@SuppressLint("SetJavaScriptEnabled")
class YoutubeBrowser(
    context: Context,
) : WebView(context) {
    init {
        LOG("init YoutubeBrowser")
        layoutParams =
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        setBackgroundColor(Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        // YouTube keeps its session and player preferences in localStorage; the
        // WebView disables it by default and the player then fails to start.
        settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = Client()
        webChromeClient = ChromeClient()
    }

    var progressListener: ((Int) -> Unit)? = null

    var downloadListener: ((YoutubeDownloadInfo?) -> Unit)? = null

    /** Called with the playlist of a playlist page, or null for every other page. */
    var playlistListener: ((YoutubePlaylistDownloadInfo?) -> Unit)? = null

    /** Called when a watch page is open but YouTube does not provide an audio stream. */
    var resolveErrorListener: (() -> Unit)? = null

    /** Called when the page itself (not a subresource) failed to load. */
    var errorListener: ((BrowserError) -> Unit)? = null

    /** The last main-frame error, kept so the message survives a tab switch. */
    var lastError: BrowserError? = null

    /** Called when a new page starts loading, so a previous error can be cleared. */
    var pageStartedListener: (() -> Unit)? = null

    private var videoTitle: String? = null
    private var videoUrl: Uri? = null
    private var downloadUrl: Uri? = null

    /** Set while the open page is a playlist page. */
    private var playlistId: String? = null
    private var playlistTitle: String? = null

    /** Cached mimeType and contentLength from the InnerTube API resolution. */
    private var resolvedMimeType: String? = null
    private var resolvedContentLength: Long = -1L

    /** Increases with every navigation, so an old player request is thrown away. */
    private var resolveGeneration = 0

    /**
     * Resets the download info for the new page and asks the player API for the audio
     * stream of a watch page. The stream is requested off the main thread and delivered
     * back with [post], so Compose state is only touched on the UI thread.
     */
    fun onNavigated(url: String?) {
        videoTitle = null
        videoUrl = url?.let(Uri::parse)
        downloadUrl = null
        playlistId = url?.let(YoutubeApi::extractPlaylistId)
        playlistTitle = null

        val generation = ++resolveGeneration
        val videoId = url?.let(YoutubeApi::extractVideoId)

        checkNewDownload()
        checkNewPlaylist()

        if (videoId == null) return

        Thread {
            try {
                val stream = YoutubeApi.resolveAudio(videoId)

                post {
                    if (generation != resolveGeneration) return@post

                    LOG("resolved ${stream.mimeType} (${stream.contentLength} bytes)")
                    videoTitle = stream.title
                    downloadUrl = Uri.parse(stream.downloadUrl)
                    resolvedMimeType = stream.mimeType
                    resolvedContentLength = stream.contentLength
                    checkNewDownload()
                }
            } catch (error: Exception) {
                LOG("could not resolve the audio stream: ${error.message}")
                post {
                    if (generation == resolveGeneration) {
                        resolveErrorListener?.invoke()
                    }
                }
            }
        }.start()
    }

    fun checkNewDownload() {
        val finalVideoTitle = videoTitle
        val finalVideoUrl = videoUrl
        val finalDownloadUrl = downloadUrl
        val downloadInfo =
            if (finalVideoTitle == null || finalVideoUrl == null || finalDownloadUrl == null) {
                null
            } else {
                YoutubeDownloadInfo(
                    finalVideoTitle,
                    finalVideoUrl,
                    finalDownloadUrl,
                    // mimeType =
                    resolvedMimeType,
                    // contentLength =
                    resolvedContentLength,
                )
            }
        downloadListener?.invoke(downloadInfo)
    }

    fun checkNewPlaylist() {
        val id = playlistId
        playlistListener?.invoke(
            if (id == null) {
                null
            } else {
                YoutubePlaylistDownloadInfo(id, playlistTitle.orEmpty())
            },
        )
    }

    fun reset() {
        clearCache(true)
        CookieManager.getInstance().removeAllCookies(null)
    }

    class Client : WebViewClient() {
        init {
            LOG("init YoutubeBrowser.Client")
        }

        @Deprecated("Deprecated in API level 24")
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            url: String?,
        ): Boolean {
            val uri = if (url != null) Uri.parse(url) else null
            return !checkIfYoutube(uri)
        }

        @RequiresApi(Build.VERSION_CODES.N)
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            val uri = request?.url
            return !checkIfYoutube(uri)
        }

        private fun checkIfYoutube(url: Uri?): Boolean {
            val host = url?.host?.lowercase() ?: return false
            return host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
        }

        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?,
        ): WebResourceResponse? {
            val browser = view as? YoutubeBrowser ?: return null

            if (browser.downloadUrl != null) {
                return null
            }

            val url = request?.url ?: return null
            val path = url.path ?: return null
            val mime =
                if (url.isHierarchical) {
                    url.getQueryParameter("mime")?.lowercase()
                } else {
                    null
                }

            val isVideoPlayback = path == "/videoplayback"
            val isSupportedAudio = mime?.startsWith("audio/") == true

            if (isVideoPlayback && isSupportedAudio) {
                browser.downloadUrl = url
                browser.checkNewDownload()
            }

            return null
        }

        override fun doUpdateVisitedHistory(
            view: WebView?,
            url: String?,
            isReload: Boolean,
        ) {
            super.doUpdateVisitedHistory(view, url, isReload)

            val browser = view as? YoutubeBrowser ?: return
            browser.onNavigated(url)
        }

        override fun onPageStarted(
            view: WebView?,
            url: String?,
            favicon: Bitmap?,
        ) {
            super.onPageStarted(view, url, favicon)

            val browser = view as? YoutubeBrowser ?: return
            browser.lastError = null
            browser.pageStartedListener?.invoke()
        }

        @RequiresApi(Build.VERSION_CODES.M)
        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            super.onReceivedError(view, request, error)

            // subresources fail all the time (ads, tracking, blocked thumbnails);
            // only a failed main page leaves the user without any content
            if (request?.isForMainFrame != true) return

            val code = error?.errorCode ?: -1
            val description = error?.description?.toString().orEmpty()
            LOG("onReceivedError $code $description")

            // ERR_ABORTED is reported for redirects and for a load that a newer
            // navigation replaced; it is not a broken page
            if (code == ERROR_ABORTED) return

            val browser = view as? YoutubeBrowser ?: return
            val browserError = BrowserError(code, description)
            browser.lastError = browserError
            browser.errorListener?.invoke(browserError)
        }

        @RequiresApi(Build.VERSION_CODES.M)
        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?,
        ) {
            super.onReceivedHttpError(view, request, errorResponse)

            if (request?.isForMainFrame != true) return

            val statusCode = errorResponse?.statusCode ?: return
            LOG("onReceivedHttpError $statusCode ${request.url}")

            val browser = view as? YoutubeBrowser ?: return
            val browserError = BrowserError(-statusCode, "HTTP $statusCode")
            browser.lastError = browserError
            browser.errorListener?.invoke(browserError)
        }
    }

    class ChromeClient : WebChromeClient() {
        init {
            LOG("init YoutubeBrowser.ChromeClient")
        }

        override fun onReceivedTitle(
            view: WebView?,
            title: String?,
        ) {
            super.onReceivedTitle(view, title)

            title ?: return

            val titleSuffix = "- YouTube"

            val updatedTitle =
                if (title.endsWith(titleSuffix)) {
                    title.substring(0, title.length - titleSuffix.length)
                } else {
                    title
                }

            if (updatedTitle.isBlank() || updatedTitle.removePrefix("Home").isBlank()) {
                return
            }

            val browser = view as? YoutubeBrowser ?: return
            if (browser.playlistId == null) {
                browser.url?.let { currentUrl ->
                    browser.playlistId = YoutubeApi.extractPlaylistId(currentUrl)
                }
            }

            if (browser.playlistId != null) {
                browser.playlistTitle = updatedTitle.removeSuffix(" ")
                browser.checkNewPlaylist()
                return
            }

            browser.videoTitle = updatedTitle.removeSuffix(" ")
            browser.checkNewDownload()
        }

        override fun onProgressChanged(
            view: WebView?,
            newProgress: Int,
        ) {
            super.onProgressChanged(view, newProgress)
            val browser = view as? YoutubeBrowser ?: return
            browser.progressListener?.invoke(newProgress)
        }
    }
}

/** `WebViewClient.ERROR_ABORTED`; the constant is not part of the public SDK. */
private const val ERROR_ABORTED = -3
