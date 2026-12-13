package com.techno.kurdtube.backend.update

/**
 * A newer GitHub release. When the release publishes an APK asset, [downloadUrl]
 * points to it and [fileName] is the asset name; [checksumUrl] is the matching
 * `.sha256` asset when the release provides one. Releases without an APK are
 * only opened in the browser through [githubUrl].
 */
class Update(
    val title: String,
    val version: String,
    val description: String,
    val githubUrl: String,
    val downloadUrl: String? = null,
    val checksumUrl: String? = null,
    val fileName: String? = null,
)
