package com.techno.kurdtube.backend.update

import android.content.Context
import androidx.annotation.StringRes
import com.techno.kurdtube.R

/**
 * Maps a GitHub release version to the release notes bundled in the app, so the
 * update dialog and notification follow the selected app language. Unknown
 * versions fall back to the English body from the GitHub release.
 */
object UpdateNotes {
    fun normalizeVersion(version: String): String = version.trim().removePrefix("v").removePrefix("V")

    @StringRes
    fun descriptionResourceId(version: String): Int? =
        when (normalizeVersion(version)) {
            "1.3.8" -> R.string.update_notes_1_3_8
            "1.3.7" -> R.string.update_notes_1_3_7
            else -> null
        }

    fun resolveDescription(
        localizedDescription: String?,
        remoteDescription: String,
    ): String = localizedDescription?.takeIf { it.isNotBlank() } ?: remoteDescription

    fun localizedDescription(
        context: Context,
        update: Update,
    ): String? {
        val resourceId = descriptionResourceId(update.version) ?: return null
        return runCatching { context.getString(resourceId) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun dialogDescription(
        context: Context,
        update: Update,
    ): String = resolveDescription(localizedDescription(context, update), update.description)
}
