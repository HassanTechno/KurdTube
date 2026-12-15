package com.techno.kurdtube.frontend.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.download.PlaylistStage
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
    val playlistStage = downloadState.playlistStage
    val progressPercent = downloadState.progressPercent
    val progressMB = downloadState.progressMB
    val sizeMB = downloadState.sizeMB
    val speedMBPS = downloadState.speedMBPS
    val error = downloadState.error
    val processing = downloadState.processing

    val completed = playlistStage == PlaylistStage.COMPLETED
    val creatingPlaylist = playlistStage == PlaylistStage.CREATING
    val resolvingPlaylist = playlistStage == PlaylistStage.RESOLVING && !error
    val isPlaylist = playlistStage != PlaylistStage.NONE || playlistName.isNotBlank()

    val titleId =
        when {
            completed -> R.string.dialog_download_playlist_ready
            creatingPlaylist -> R.string.dialog_download_creating_title
            isPlaylist -> R.string.dialog_download_playlist_title
            else -> R.string.dialog_download_title
        }

    DialogComponent(
        titleId = titleId,
        iconId = R.drawable.icon_download,
        buttons =
            if (completed) {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_button_done,
                        onClick = onClickHide,
                    ),
                )
            } else {
                listOf(
                    DialogButton(textId = R.string.dialog_download_button_hide, onClick = onClickHide),
                    DialogButton(textId = R.string.dialog_download_button_cancel, onClick = onClickCancel),
                )
            },
        onDismiss = onClickHide,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isPlaylist) {
                Text(
                    text = playlistName.ifBlank { fileName },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }

            when {
                completed -> {
                    CompletionCheck()
                    Text(
                        text = stringResource(id = R.string.dialog_download_completed_text),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                creatingPlaylist -> {
                    CircularProgressIndicator(
                        modifier =
                            Modifier
                                .padding(top = 12.dp)
                                .size(44.dp),
                        strokeWidth = 3.dp,
                    )
                    Text(
                        text = stringResource(id = R.string.dialog_download_creating_playlist),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }

                resolvingPlaylist -> {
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
                        modifier = Modifier.padding(top = if (isPlaylist) 8.dp else 0.dp),
                    )

                    if (processing) {
                        LinearProgressIndicator(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                        )
                        Text(
                            text =
                                if (playlistCount > 0) {
                                    stringResource(
                                        id = R.string.dialog_download_converting_song,
                                        playlistIndex,
                                        playlistCount,
                                    )
                                } else {
                                    stringResource(id = R.string.dialog_download_preparing)
                                },
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        AnimatedDownloadBar(
                            progress = progressPercent,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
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

/** A gradient bar that fills smoothly; the percentage is conveyed by the length alone. */
@Composable
private fun AnimatedDownloadBar(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val animated by
        animateFloatAsState(
            targetValue = progress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 350),
            label = "download-bar",
        )
    val accent = MaterialTheme.colorScheme.primary

    Box(
        modifier =
            modifier
                .height(10.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.12f)),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animated)
                    .background(
                        Brush.horizontalGradient(
                            listOf(accent.copy(alpha = 0.55f), accent),
                        ),
                    ),
        )
    }
}

@Composable
private fun CompletionCheck() {
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = true

    AnimatedVisibility(
        visibleState = visible,
        enter =
            scaleIn(
                initialScale = 0.45f,
                animationSpec =
                    spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
            ) + fadeIn(animationSpec = tween(200)),
    ) {
        Box(
            modifier =
                Modifier
                    .padding(top = 12.dp)
                    .size(52.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        shape = CircleShape,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(id = R.drawable.icon_check),
                contentDescription = stringResource(id = R.string.dialog_download_playlist_ready),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}
