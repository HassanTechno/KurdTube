package com.techno.kurdtube.frontend.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.browser.BrowserError
import com.techno.kurdtube.backend.browser.YoutubeBrowser
import com.techno.kurdtube.backend.download.YoutubeDownloadInfo
import com.techno.kurdtube.backend.download.YoutubePlaylistDownloadInfo

var currentBrowser: YoutubeBrowser? = null // todo improve

@Composable
fun BrowserComponent(
    onLoad: (browser: YoutubeBrowser, firstLoad: Boolean) -> Unit,
    onFindDownload: (downloadInfo: YoutubeDownloadInfo?) -> Unit,
    onFindPlaylist: (playlistInfo: YoutubePlaylistDownloadInfo?) -> Unit = {},
    onResolveError: () -> Unit = {},
    proxyEnabled: Boolean = false,
    proxyLoading: Boolean = false,
    proxyReady: Boolean = true,
    onEnableProxy: () -> Unit = {},
    onDisableProxy: () -> Unit = {},
    onOpenInBrowser: (url: String) -> Unit = {},
) {
    var progress by remember { mutableStateOf(100) }
    // the browser keeps the error, so the message also survives a tab switch
    var error by remember { mutableStateOf(currentBrowser?.lastError) }

    // A proxy that became ready after a failed load gets one more chance, so the
    // user does not have to press "Try again" after enabling it. Only the change
    // to ready counts, not a recomposition or a return to this tab.
    var wasProxyReady by remember { mutableStateOf(proxyReady) }
    LaunchedEffect(proxyReady) {
        val becameReady = proxyReady && !wasProxyReady
        wasProxyReady = proxyReady
        if (becameReady && error != null) {
            error = null
            progress = 0
            currentBrowser?.reload()
        }
    }

    DisposableEffect(Unit) {
        currentBrowser?.onResume()
        onDispose {
            currentBrowser?.onPause()
        }
    }

    BackHandler(currentBrowser?.canGoBack() == true && error == null) {
        currentBrowser?.goBack()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (progress < 100 && error == null && !proxyLoading) {
            LinearProgressIndicator(
                progress = progress / 100f,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val messageVisible = proxyLoading || error != null

        Box(modifier = Modifier.weight(1f)) {
            // The WebView stays attached while a message is shown (re-attaching a
            // kept WebView to a new parent is not safe) but is measured to nothing,
            // so it can neither be seen nor receive touches behind the message.
            AndroidView(
                factory = { context ->
                    var first = false
                    if (currentBrowser == null) {
                        currentBrowser = YoutubeBrowser(context)
                        first = true
                    }
                    val browser = currentBrowser!!
                    onLoad(browser, first)
                    browser.downloadListener = onFindDownload
                    browser.playlistListener = onFindPlaylist
                    browser.resolveErrorListener = onResolveError
                    browser.progressListener = { newProgress ->
                        progress = newProgress
                    }
                    browser.errorListener = { browserError ->
                        progress = 100
                        error = browserError
                    }
                    browser.pageStartedListener = {
                        error = null
                    }
                    browser
                },
                modifier = if (messageVisible) Modifier.size(0.dp) else Modifier.fillMaxSize(),
            )

            val browserError = error
            when {
                proxyLoading -> {
                    ConnectionMessageComponent(
                        title = stringResource(id = R.string.proxy_loading),
                        description = stringResource(id = R.string.proxy_loading_description),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface),
                    )
                }

                browserError != null -> {
                    val retry =
                        MessageAction(
                            text = stringResource(id = R.string.browser_error_retry),
                            onClick = {
                                error = null
                                progress = 0
                                currentBrowser?.reload()
                            },
                        )
                    val openInBrowser =
                        MessageAction(
                            text = stringResource(id = R.string.browser_error_open_browser),
                            onClick = {
                                val url = currentBrowser?.url ?: YOUTUBE_URL
                                onOpenInBrowser(url)
                            },
                        )
                    val proxyToggle =
                        if (proxyEnabled) {
                            MessageAction(
                                text = stringResource(id = R.string.browser_error_disable_proxy),
                                onClick = onDisableProxy,
                            )
                        } else {
                            MessageAction(
                                text = stringResource(id = R.string.browser_error_enable_proxy),
                                onClick = onEnableProxy,
                            )
                        }

                    ConnectionMessageComponent(
                        title = stringResource(id = R.string.browser_error_title),
                        description = stringResource(id = R.string.browser_error_description),
                        detail =
                            stringResource(
                                id = R.string.browser_error_detail,
                                browserError.description,
                                browserError.code,
                            ),
                        // When YouTube is blocked, the proxy is the real fix, so
                        // it is the main button until the user turns it on.
                        primaryAction = if (proxyEnabled) retry else proxyToggle,
                        secondaryAction = if (proxyEnabled) openInBrowser else retry,
                        tertiaryAction = if (proxyEnabled) proxyToggle else openInBrowser,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface),
                    )
                }
            }
        }
    }
}

private const val YOUTUBE_URL = "https://youtube.com"
