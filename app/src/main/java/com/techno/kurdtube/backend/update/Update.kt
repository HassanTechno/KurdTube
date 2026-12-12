package com.techno.kurdtube.backend.update

/**
 * A newer GitHub release. The app only links to [githubUrl]; it never downloads
 * or installs the APK itself, so no installer permission is needed.
 */
class Update(
    val title: String,
    val version: String,
    val description: String,
    val githubUrl: String,
)
