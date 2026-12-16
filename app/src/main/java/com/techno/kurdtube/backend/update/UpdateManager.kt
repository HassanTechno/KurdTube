package com.techno.kurdtube.backend.update

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.techno.kurdtube.MainActivity
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.locale.LocaleManager
import com.techno.kurdtube.backend.notification.AppNotificationIcons
import com.techno.kurdtube.backend.utils.LOG
import com.techno.kurdtube.backend.utils.async
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks for a newer release on GitHub and guides the user through the update.
 *
 * The APK is downloaded by the phone browser, not by the app: Download opens the
 * signed asset URL with [Intent.ACTION_VIEW]. The browser writes the file to the
 * Downloads folder and its own notification opens the system installer, where the
 * user confirms the installation. An update notification is posted as soon as a
 * newer version is found.
 */
class UpdateManager(
    private val context: Context,
) {
    // state

    private var updateAvailableState by mutableStateOf(null as Update?)

    fun isUpdateAvailable(): Update? = updateAvailableState

    fun hideUpdate() {
        // Hide the dialog only. The notification stays, so the user can still start
        // the update later from the notification shade.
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
                LOG("update available: ${update.version} (apk: ${update.fileName ?: "none"})")
                updateAvailableState = update
                showUpdateNotification(update)
            }
        }
    }

    private fun getLastUpdate(): Update? {
        // HttpURLConnection instead of URL.readText(): GitHub rejects requests
        // without a User-Agent, and the timeouts keep a hung connection from
        // blocking the update check forever.
        val connection =
            (URL(githubReleasesUrl).openConnection() as HttpURLConnection).apply {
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
            val apkAsset =
                assets.firstOrNull { (name, _) ->
                    name.endsWith(".apk", ignoreCase = true) &&
                        !name.endsWith(".sha256", ignoreCase = true)
                }

            val checksumAsset =
                apkAsset?.let { (apkName, _) ->
                    assets.firstOrNull { (name, _) ->
                        name.equals("$apkName.sha256", ignoreCase = true)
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

    // browser download ==========================================

    /**
     * Opens the APK (or the release page when no APK exists) in the phone browser.
     * Afterwards the install-help notification points the user to the finished
     * browser download, where Android shows its install confirmation.
     */
    fun downloadUpdate(update: Update) {
        openUpdateInBrowser(update.downloadUrl ?: update.githubUrl)
    }

    /** Called from the notification action after the user tapped Download there. */
    fun openUpdateFromNotification(url: String) {
        notifyManager()?.cancel(UPDATE_NOTIFICATION_ID)
        openUpdateInBrowser(url)
    }

    private fun openUpdateInBrowser(url: String) {
        notifyManager()?.cancel(UPDATE_NOTIFICATION_ID)
        try {
            val intent =
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(intent)
            showInstallNotification()
            LOG("opened update download in the browser: $url")
        } catch (error: Exception) {
            LOG("could not open the browser for the update: ${error.message}")
            showToast(R.string.dialog_update_browser_unavailable)
        }
    }

    // notifications ==========================================

    private fun showUpdateNotification(update: Update) {
        createNotificationChannel()

        val localized = LocaleManager.wrap(context)
        val contentIntent = appPendingIntent()
        val downloadUrl = update.downloadUrl ?: update.githubUrl
        val downloadIntent = downloadPendingIntent(downloadUrl)

        val text = localized.getString(R.string.update_notification_text, update.version)
        val localizedNotes = UpdateNotes.localizedDescription(localized, update)
        val bigText =
            if (localizedNotes.isNullOrBlank()) {
                text
            } else {
                "$text\n\n$localizedNotes"
            }

        val notification =
            NotificationCompat
                .Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_kurdtube)
                .setLargeIcon(AppNotificationIcons.largeIcon(context))
                .setContentTitle(localized.getString(R.string.update_notification_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .addAction(
                    R.drawable.icon_download,
                    localized.getString(R.string.dialog_update_button_download),
                    downloadIntent,
                ).build()

        notify(UPDATE_NOTIFICATION_ID, notification)
    }

    /**
     * After the browser was opened, a second notification tells the user where the
     * downloaded APK is and opens the system Downloads screen for installation.
     */
    private fun showInstallNotification() {
        createNotificationChannel()

        val openDownloads =
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        val pendingIntent =
            PendingIntent.getActivity(
                context,
                INSTALL_REQUEST_CODE,
                openDownloads,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val localized = LocaleManager.wrap(context)
        val notification =
            NotificationCompat
                .Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_kurdtube)
                .setLargeIcon(AppNotificationIcons.largeIcon(context))
                .setContentTitle(localized.getString(R.string.update_install_notification_title))
                .setContentText(localized.getString(R.string.update_install_notification_text))
                .setStyle(
                    NotificationCompat
                        .BigTextStyle()
                        .bigText(localized.getString(R.string.update_install_notification_text)),
                ).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .addAction(
                    R.drawable.icon_install,
                    localized.getString(R.string.update_install_notification_open),
                    pendingIntent,
                ).build()

        notify(INSTALL_NOTIFICATION_ID, notification)
    }

    private fun appPendingIntent(): PendingIntent {
        val launchIntent =
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }

        return PendingIntent.getActivity(
            context,
            APP_REQUEST_CODE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun downloadPendingIntent(url: String): PendingIntent {
        val intent =
            Intent(context, UpdateNotificationReceiver::class.java).apply {
                action = ACTION_OPEN_UPDATE
                putExtra(EXTRA_DOWNLOAD_URL, url)
            }

        return PendingIntent.getBroadcast(
            context,
            DOWNLOAD_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val localized = LocaleManager.wrap(context)
        val channel =
            NotificationChannel(
                UPDATE_CHANNEL_ID,
                localized.getString(R.string.notification_channel_update),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description =
                    localized.getString(R.string.notification_channel_update_description)
            }
        manager.createNotificationChannel(channel)
    }

    private fun notifyManager(): NotificationManagerCompat? = runCatching { NotificationManagerCompat.from(context) }.getOrNull()

    private fun notify(
        id: Int,
        notification: android.app.Notification,
    ) {
        try {
            notifyManager()?.notify(id, notification)
        } catch (error: SecurityException) {
            LOG("could not post the update notification: ${error.message}")
        } catch (error: Exception) {
            LOG("could not post the update notification: ${error.message}")
        }
    }

    private fun showToast(stringId: Int) {
        Toast
            .makeText(
                LocaleManager.wrap(context),
                stringId,
                Toast.LENGTH_LONG,
            ).show()
    }

    companion object {
        const val EXTRA_DOWNLOAD_URL = "download_url"

        private const val ACTION_OPEN_UPDATE = "com.techno.kurdtube.OPEN_UPDATE"
        private const val UPDATE_CHANNEL_ID = "updates"
        private const val UPDATE_NOTIFICATION_ID = 2001
        private const val INSTALL_NOTIFICATION_ID = 2002
        private const val APP_REQUEST_CODE = 2101
        private const val DOWNLOAD_REQUEST_CODE = 2102
        private const val INSTALL_REQUEST_CODE = 2103

        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        // GitHub's API answers 403 to requests without a User-Agent header.
        private const val USER_AGENT = "KurdTube"
    }
}
