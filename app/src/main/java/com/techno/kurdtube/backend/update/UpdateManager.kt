package com.techno.kurdtube.backend.update

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.utils.LOG
import com.techno.kurdtube.backend.utils.async
import org.json.JSONArray
import java.net.URL

/**
 * Looks for a newer release on GitHub and only points the user to its page.
 *
 * The app deliberately does not download or install APKs on its own: that would
 * need the `REQUEST_INSTALL_PACKAGES` permission. The user installs the new
 * version from the browser.
 */
class UpdateManager(
    private val context: Context,
) {
    // state

    private var updateAvailableState by mutableStateOf(null as Update?)

    fun isUpdateAvailable(): Update? = updateAvailableState

    fun hideUpdate() {
        updateAvailableState = null
    }

    //

    private val appVersion =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName

    private val accountName = context.getString(R.string.github_account)

    private val appName = context.getString(R.string.app_name)

    private val githubReleasesUrl = "https://api.github.com/repos/$accountName/$appName/releases"

    fun checkForUpdates() {
        async {
            val update = getLastUpdate() ?: return@async
            val currentVersion = appVersion ?: return@async
            // only offer a real upgrade: comparing for inequality would let an older
            // GitHub release "update" (and downgrade) a newer local build
            if (VersionComparator.isNewerVersion(update.version, currentVersion)) {
                updateAvailableState = update
            }
        }
    }

    private fun getLastUpdate(): Update? {
        val text =
            try {
                URL(githubReleasesUrl).readText()
            } catch (error: Exception) {
                LOG("could not read the releases: ${error.message}")
                return null
            }

        val releasesJson =
            try {
                JSONArray(text)
            } catch (error: Exception) {
                LOG("could not parse the releases: ${error.message}")
                return null
            }

        for (i in 0 until releasesJson.length()) {
            val releaseJson = releasesJson.optJSONObject(i) ?: continue

            // drafts and prereleases must never be offered to a stable build
            if (releaseJson.optBoolean("draft") || releaseJson.optBoolean("prerelease")) {
                continue
            }

            val version = releaseJson.optString("tag_name")
            if (version.isBlank()) {
                continue
            }

            val githubUrl = releaseJson.optString("html_url")
            if (githubUrl.isBlank()) {
                continue
            }

            return Update(
                title = releaseJson.optString("name").ifBlank { version },
                version = version,
                description = releaseJson.optString("body"),
                githubUrl = githubUrl,
            )
        }
        return null
    }
}
