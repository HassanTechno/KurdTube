package com.techno.kurdtube.backend.library

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class Playlist(
    val uri: Uri,
    val name: String,
) {
    /** Compose state, so moving or deleting songs refreshes an open playlist. */
    var songs by mutableStateOf<List<Song>?>(null)
}
