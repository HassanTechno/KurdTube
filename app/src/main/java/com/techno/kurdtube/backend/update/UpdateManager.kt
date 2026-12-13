package com.techno.kurdtube.backend.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.locale.LocaleManager
import com.techno.kurdtube.backend.utils.LOG
import com.techno.kurdtube.backend.utils.async
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** State of the in-app update APK download. */
sealed class UpdateDownloadState {

    object Idle : UpdateDownloadState()

    /** [progress] is 0..100, or null while the server does not report a size. */
    data class Downloading(val progress: Int?) : UpdateDownloadState()

    data class Ready(val file: File) : UpdateDownloadState()

    object Failed : UpdateDownloadState()
}

/**
 * Looks for a newer release on GitHub and can download its APK for the system
 * package installer.
 *
 * The APK is written to the app cache and shared with the installer through a
 * FileProvider, so the user has to allow installing unknown apps once.
 *
 * All network work runs on a background thread; the state is Compose state so
 * the update dialog follows the download.
 */
class UpdateManager(
    private val context: Context,
) {
    // state

    private var updateAvailableState by mutableStateOf(null as Update?)

    private var downloadStateHolder by mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle)

    /** Set after the install permission screen was opened. */
    private var awaitingInstallPermission = false

    fun isUpdateAvailable(): Update? = updateAvailableState

    fun getDownloadState(): UpdateDownloadState = downloadStateHolder

    fun hideUpdate() {
        updateAvailableState = null
        awaitingInstallPermission = false

        // a running download keeps its state; it is cleaned up when it finishes
        if (downloadStateHolder is UpdateDownloadState.Downloading) return

        (downloadStateHolder as? UpdateDownloadState.Ready)?.file?.delete()
        downloadStateHolder = UpdateDownloadState.Idle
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
                LOG("update available: ${update.version} (apk: ${update.fileName ?: "none"})")
                updateAvailableState = update
            }
        }
    }

    private fun getLastUpdate(): Update? {
        // HttpURLConnection instead of URL.readText(): GitHub rejects requests
        // without a User-Agent, and the timeouts keep a hung connection from
        // blocking the update check forever.
        val connection = (URL(githubReleasesUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/vnd.github+json")
        }

        val text =
            try {
                val responseCode = connection.responseCode
                if (responseCode !in 200..299) {
                    LOG("could not read the releases: HTTP $responseCode")
                    return null
                }
                connection.inputStream.bufferedReader().use { it.readText() }
            } catch (error: Exception) {
                LOG("could not read the releases: ${error.message}")
                return null
            } finally {
                connection.disconnect()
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

            val assets = getAssets(releaseJson)

            // the first APK is the update itself; a matching .sha256 is optional
            val apkAsset = assets.firstOrNull { (name, _) ->
                name.endsWith(".apk", ignoreCase = true) &&
                        !name.endsWith(".sha256", ignoreCase = true)
            }

            val checksumAsset = apkAsset?.let { (apkName, _) ->
                assets.firstOrNull { (name, _) ->
                    name.equals("$apkName.sha256", ignoreCase = true)
                } ?: assets.firstOrNull { (name, _) ->
                    name.endsWith(".sha256", ignoreCase = true)
                }
            }

            return Update(
                title = releaseJson.optString("name").ifBlank { version },
                version = version,
                description = releaseJson.optString("body"),
                githubUrl = githubUrl,
                downloadUrl = apkAsset?.second,
                checksumUrl = checksumAsset?.second,
                fileName = apkAsset?.first,
            )
        }
        return null
    }

    private fun getAssets(releaseJson: JSONObject): List<Pair<String, String>> {
        val assetsJson = releaseJson.optJSONArray("assets") ?: return emptyList()
        val assets = mutableListOf<Pair<String, String>>()

        for (i in 0 until assetsJson.length()) {
            val assetJson = assetsJson.optJSONObject(i) ?: continue
            val name = assetJson.optString("name")
            val downloadUrl = assetJson.optString("browser_download_url")

            if (name.isNotBlank() && downloadUrl.isNotBlank()) {
                assets.add(name to downloadUrl)
            }
        }

        return assets
    }

    // download & install ==========================================

    fun downloadUpdate(update: Update) {
        if (downloadStateHolder is UpdateDownloadState.Downloading) {
            LOG("update download is already running")
            return
        }

        val downloadUrl = update.downloadUrl
        val fileName = update.fileName

        if (downloadUrl.isNullOrBlank() || fileName.isNullOrBlank()) {
            LOG("update download requires a download url and a file name")
            downloadStateHolder = UpdateDownloadState.Failed
            return
        }

        awaitingInstallPermission = false

        // replace a previously downloaded update
        (downloadStateHolder as? UpdateDownloadState.Ready)?.file?.delete()

        downloadStateHolder = UpdateDownloadState.Downloading(null)

        async {
            val updatesDirectory = File(context.cacheDir, UPDATES_DIRECTORY)
            val target = File(updatesDirectory, sanitizeFileName(fileName))
            val temp = File(updatesDirectory, target.name + TEMP_SUFFIX)

            try {
                if (!updatesDirectory.exists() && !updatesDirectory.mkdirs()) {
                    throw IOException("could not create the update directory")
                }

                // never reuse bytes from an interrupted download
                temp.delete()
                target.delete()

                LOG("downloading update: $downloadUrl")
                downloadFile(downloadUrl, temp)

                update.checksumUrl?.let { checksumUrl ->
                    verifyChecksum(checksumUrl, temp)
                    LOG("update checksum verified")
                }

                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }

                LOG("update ready: ${target.absolutePath}")
                downloadStateHolder = UpdateDownloadState.Ready(target)
            } catch (error: Exception) {
                LOG("update download failed: ${error.message}")
                temp.delete()
                target.delete()
                downloadStateHolder = UpdateDownloadState.Failed
            }
        }
    }

    private fun downloadFile(url: String, target: File) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/octet-stream")
        }

        try {
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                throw IOException("HTTP $responseCode")
            }

            val totalBytes = connection.contentLengthLong
            downloadStateHolder = if (totalBytes > 0L) {
                UpdateDownloadState.Downloading(0)
            } else {
                UpdateDownloadState.Downloading(null)
            }

            FileOutputStream(target).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var downloadedBytes = 0L
                    var lastProgress = -1

                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break

                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        if (totalBytes > 0L) {
                            val progress = (downloadedBytes * 100L / totalBytes)
                                .toInt()
                                .coerceIn(0, 100)

                            if (progress != lastProgress) {
                                lastProgress = progress
                                downloadStateHolder = UpdateDownloadState.Downloading(progress)
                            }
                        }
                    }

                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun verifyChecksum(checksumUrl: String, file: File) {
        val expected = readChecksum(checksumUrl)
        if (expected == null) {
            // The checksum is a nice-to-have: if the .sha256 asset is missing,
            // empty or unreachable the update is still installable, so log and
            // continue instead of failing the whole download.
            LOG("update checksum unavailable, skipping verification")
            return
        }

        val actual = sha256(file)
        if (!actual.equals(expected, ignoreCase = true)) {
            LOG("update checksum mismatch: expected $expected, got $actual")
            throw IOException("checksum mismatch")
        }
    }

    private fun readChecksum(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = CHECKSUM_TIMEOUT_MS
            readTimeout = CHECKSUM_TIMEOUT_MS
        }

        return try {
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                LOG("could not read the update checksum: HTTP $responseCode")
                null
            } else {
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                CHECKSUM_PATTERN.find(text)?.value
            }
        } catch (error: Exception) {
            LOG("could not read the update checksum: ${error.message}")
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")

        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }

        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun installUpdate() {
        val ready = downloadStateHolder as? UpdateDownloadState.Ready
        if (ready == null) {
            LOG("install requested without a downloaded update")
            return
        }

        if (!ready.file.exists()) {
            LOG("downloaded update file is missing")
            downloadStateHolder = UpdateDownloadState.Failed
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            LOG("install permission is required")
            awaitingInstallPermission = true
            showToast(R.string.dialog_update_install_permission)
            openInstallPermissionSettings()
            return
        }

        awaitingInstallPermission = false
        launchInstaller(ready.file)
    }

    fun onAppResumed() {
        if (!awaitingInstallPermission) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            return
        }

        val ready = downloadStateHolder as? UpdateDownloadState.Ready
        if (ready == null || !ready.file.exists()) {
            LOG("install permission granted, but the update file is gone")
            awaitingInstallPermission = false
            return
        }

        awaitingInstallPermission = false
        LOG("install permission granted")
        launchInstaller(ready.file)
    }

    private fun openInstallPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        try {
            context.startActivity(intent)
        } catch (error: Exception) {
            LOG("could not open the install permission settings: ${error.message}")
        }
    }

    private fun launchInstaller(file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                context,
                context.packageName + FILE_PROVIDER_SUFFIX,
                file
            )

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            LOG("opening the package installer for ${file.name}")
            context.startActivity(intent)
        } catch (error: Exception) {
            LOG("could not open the package installer: ${error.message}")
        }
    }

    private fun showToast(stringId: Int) {
        Toast.makeText(
            LocaleManager.wrap(context),
            stringId,
            Toast.LENGTH_LONG
        ).show()
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(ILLEGAL_FILE_NAME_CHARS, "_")
            .trim()

        if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
            return FALLBACK_FILE_NAME
        }

        return cleaned
    }

    private companion object {
        const val UPDATES_DIRECTORY = "updates"
        const val TEMP_SUFFIX = ".part"
        const val FALLBACK_FILE_NAME = "update.apk"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val FILE_PROVIDER_SUFFIX = ".fileprovider"

        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val CHECKSUM_TIMEOUT_MS = 8_000
        const val BUFFER_SIZE = 64 * 1024

        // GitHub's API answers 403 to requests without a User-Agent header.
        const val USER_AGENT = "KurdTube"

        val ILLEGAL_FILE_NAME_CHARS = Regex("""[\\/:*?"<>|]""")
        val CHECKSUM_PATTERN = Regex("[a-fA-F0-9]{64}")
    }
}
