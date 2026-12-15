package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.SharedPlaylistUiState

/**
 * Dialog for a playlist link shared from another app. The playlist is resolved first,
 * then the user selects the songs that should be downloaded.
 */
@Composable
fun SharedPlaylistDialogComponent(
    state: SharedPlaylistUiState,
    onToggleVideo: (videoId: String) -> Unit,
    onToggleAll: () -> Unit,
    onRetry: () -> Unit,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
    downloadEnabled: Boolean = true,
) {
    val buttons =
        when {
            state.loading -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_button_cancel,
                        onClick = onDismiss,
                    ),
                )
            }

            state.failed -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_update_button_retry,
                        onClick = onRetry,
                    ),
                    DialogButton(
                        textId = R.string.dialog_button_cancel,
                        onClick = onDismiss,
                    ),
                )
            }

            else -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_share_playlist_download,
                        onClick = onDownload,
                        enabled = downloadEnabled && state.selectedVideoIds.isNotEmpty(),
                    ),
                    DialogButton(
                        textId = R.string.dialog_button_cancel,
                        onClick = onDismiss,
                    ),
                )
            }
        }

    DialogComponent(
        titleId = R.string.dialog_share_playlist_title,
        iconId = R.drawable.icon_playlist,
        buttons = buttons,
        onDismiss = onDismiss,
    ) {
        when {
            state.loading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(id = R.string.dialog_share_playlist_loading),
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }

            state.failed -> {
                Text(text = stringResource(id = R.string.dialog_share_playlist_error))
            }

            else -> {
                Column {
                    if (state.title.isNotBlank()) {
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Text(
                        text = stringResource(id = R.string.dialog_share_playlist_description),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.dialog_share_playlist_selected,
                                    state.selectedVideoIds.size,
                                    state.videos.size,
                                ),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onToggleAll) {
                            Text(
                                text =
                                    stringResource(
                                        id =
                                            if (state.allSelected) {
                                                R.string.dialog_share_playlist_select_none
                                            } else {
                                                R.string.selection_select_all
                                            },
                                    ),
                            )
                        }
                    }

                    LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                        items(state.videos, key = { it.videoId }) { video ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleVideo(video.videoId) }
                                        .padding(vertical = 2.dp),
                            ) {
                                Checkbox(
                                    checked = video.videoId in state.selectedVideoIds,
                                    onCheckedChange = { onToggleVideo(video.videoId) },
                                )
                                Text(
                                    text = video.title.ifBlank { video.videoId },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
