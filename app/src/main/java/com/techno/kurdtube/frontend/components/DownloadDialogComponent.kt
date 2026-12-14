package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.download.YoutubeDownloadState

@Composable
fun DownloadDialogComponent(
    downloadState: YoutubeDownloadState,
    onClickHide: () -> Unit,
    onClickCancel: () -> Unit,
) {
    val fileName = downloadState.fileName
    val playlistName = downloadState.playlistName
    val playlistCount = downloadState.playlistCount
    val playlistIndex = downloadState.playlistIndex
    val progressPercent = downloadState.progressPercent
    val progressMB = downloadState.progressMB
    val sizeMB = downloadState.sizeMB
    val speedMBPS = downloadState.speedMBPS
    val error = downloadState.error
    val processing = downloadState.processing

    DialogComponent(
        titleId = R.string.dialog_download_title,
        iconId = R.drawable.icon_download,
        buttons =
            listOf(
                DialogButton(textId = R.string.dialog_download_button_hide, onClick = onClickHide),
                DialogButton(textId = R.string.dialog_download_button_cancel, onClick = onClickCancel),
            ),
        onDismiss = onClickHide,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (playlistName.isNotBlank()) {
                Text(
                    text = playlistName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }

            when {
                // The playlist is still being resolved, so there is no song and no
                // size to show yet.
                playlistName.isNotBlank() && playlistCount == 0 && !error -> {
                    Text(
                        text = stringResource(id = R.string.dialog_download_preparing),
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                error -> {
                    if (fileName != playlistName) {
                        Text(
                            text = fileName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Text(
                        text = stringResource(id = R.string.dialog_download_error),
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }

                else -> {
                    Text(
                        text = fileName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = if (playlistName.isNotBlank()) 8.dp else 0.dp),
                    )

                    if (processing) {
                        LinearProgressIndicator(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                        )
                        Text(text = stringResource(id = R.string.dialog_download_preparing))
                    } else {
                        LinearProgressIndicator(
                            progress = progressPercent,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                        )
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(text = stringResource(id = R.string.dialog_download_progress, progressMB))
                            Text(text = stringResource(id = R.string.dialog_download_speed, speedMBPS))
                            Text(text = stringResource(id = R.string.dialog_download_progress, sizeMB))
                        }
                    }

                    if (playlistCount > 0) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.dialog_download_playlist_progress,
                                    playlistIndex,
                                    playlistCount,
                                ),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
