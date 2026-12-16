package com.techno.kurdtube.backend.browser

import android.webkit.CookieManager
import com.techno.kurdtube.backend.utils.LOG

/**
 * YouTube stores the interface theme in the `f6` bit field of its `PREF` cookie:
 * `0x400` forces the dark theme and `0x80000` forces the light one. The WebView
 * otherwise follows YouTube's own preference, which is why the page could stay
 * dark while the app was light. The theme is written before the page loads and
 * every other field and bit in the cookie is preserved.
 */
object YouTubeTheme {
    private const val COOKIE_NAME = "PREF"
    private const val THEME_FIELD = "f6"
    private const val DARK_FLAG = 0x400L
    private const val LIGHT_FLAG = 0x80000L
    private const val THEME_FLAGS = DARK_FLAG or LIGHT_FLAG

    private const val COOKIE_URL = "https://www.youtube.com/"
    private const val COOKIE_ATTRIBUTES =
        "Domain=.youtube.com; Path=/; Max-Age=34560000; Secure"
    private val READ_URLS =
        listOf(
            COOKIE_URL,
            "https://m.youtube.com/",
            "https://youtube.com/",
        )

    /**
     * Forces the theme in the YouTube cookie and returns whether the cookie was
     * read back with that theme. [force] is used after the browser cookies have
     * been cleared: the old cookie may still be visible for a moment, so the
     * value has to be written again even when it already looks correct.
     */
    fun apply(
        dark: Boolean,
        force: Boolean = false,
    ): Boolean =
        try {
            val cookieManager = CookieManager.getInstance()
            val stored = readPref(cookieManager)
            val updated = merge(stored, dark)
            if (force || updated != stored) {
                cookieManager.setCookie(
                    COOKIE_URL,
                    "$COOKIE_NAME=$updated; $COOKIE_ATTRIBUTES",
                )
                cookieManager.flush()
            }
            hasTheme(readPref(cookieManager), dark)
        } catch (error: Exception) {
            LOG("could not sync the YouTube theme: ${error.message}")
            false
        }

    /**
     * Swaps only the two theme bits; unrelated bits, fields and their order are
     * kept as YouTube stored them. A missing `f6` field is appended.
     */
    fun merge(
        pref: String?,
        dark: Boolean,
    ): String {
        val fields =
            pref
                ?.split('&')
                ?.filter { it.isNotEmpty() }
                ?.toMutableList()
                ?: mutableListOf()

        val index = fields.indexOfFirst { it.substringBefore('=').trim() == THEME_FIELD }
        val oldValue = if (index >= 0) fields[index].substringAfter('=', "") else null
        val oldFlags = parseFlags(oldValue) ?: 0L
        val newFlags = (oldFlags and THEME_FLAGS.inv()) or (if (dark) DARK_FLAG else LIGHT_FLAG)
        val newField = "$THEME_FIELD=${newFlags.toString(16)}"

        if (index >= 0) {
            fields[index] = newField
        } else {
            fields.add(newField)
        }
        return fields.joinToString("&")
    }

    private fun readPref(cookieManager: CookieManager): String? {
        for (url in READ_URLS) {
            val pref = prefValue(cookieManager.getCookie(url))
            if (pref != null) return pref
        }
        return null
    }

    private fun prefValue(cookies: String?): String? =
        cookies
            ?.split(';')
            ?.asSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$COOKIE_NAME=") }
            ?.substringAfter('=')

    private fun hasTheme(
        pref: String?,
        dark: Boolean,
    ): Boolean {
        val value =
            pref
                ?.split('&')
                ?.firstOrNull { it.substringBefore('=').trim() == THEME_FIELD }
                ?.substringAfter('=', "")
        val flags = parseFlags(value) ?: return false
        return if (dark) {
            flags and DARK_FLAG != 0L
        } else {
            flags and DARK_FLAG == 0L && flags and LIGHT_FLAG != 0L
        }
    }

    private fun parseFlags(value: String?): Long? =
        value
            ?.trim()
            ?.removePrefix("0x")
            ?.toLongOrNull(16)
}
