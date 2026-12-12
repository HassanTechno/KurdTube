package com.techno.kurdtube.backend.browser

/**
 * A failed page load in the embedded browser.
 *
 * [code] is the WebView error code (`WebViewClient.ERROR_*`, negative) or the
 * negative HTTP status for an error response. [description] is the platform
 * message, shown as a small technical detail so a reviewer or the user can tell
 * a blocked network from an offline device.
 */
data class BrowserError(
    val code: Int,
    val description: String,
)
