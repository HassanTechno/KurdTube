package com.techno.kurdtube.backend.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the Download action of the update notification. A notification action cannot
 * start an activity directly with custom code, so it goes through this receiver: open the
 * APK in the browser and post the install-help notification.
 */
class UpdateNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val url = intent.getStringExtra(UpdateManager.EXTRA_DOWNLOAD_URL) ?: return
        UpdateManager(context.applicationContext).openUpdateFromNotification(url)
    }
}
