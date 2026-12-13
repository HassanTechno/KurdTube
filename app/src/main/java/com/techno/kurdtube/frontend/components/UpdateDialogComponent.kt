package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.update.Update
import com.techno.kurdtube.backend.update.UpdateDownloadState

/**
 * Shows a newer release, its notes and the state of the in-app APK download.
 * Releases without an APK fall back to opening the GitHub page.
 */
@Composable
fun UpdateDialogComponent(
    update: Update,
    downloadState: UpdateDownloadState,
    onCancel: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onOpen: () -> Unit,
) {

    val cancelButton = DialogButton(
        textId = R.string.dialog_update_button_cancel,
        onClick = onCancel,
        enabled = downloadState !is UpdateDownloadState.Downloading,
    )

    val actionButton = when (downloadState) {
        is UpdateDownloadState.Downloading -> DialogButton(
            textId = R.string.dialog_update_button_download,
            onClick = {},
            enabled = false,
        )

        is UpdateDownloadState.Ready -> DialogButton(
            textId = R.string.dialog_update_button_install,
            onClick = onInstall,
        )

        is UpdateDownloadState.Failed -> {
            if (update.downloadUrl != null) {
                DialogButton(
                    textId = R.string.dialog_update_button_retry,
                    onClick = onDownload,
                )
            } else {
                DialogButton(
                    textId = R.string.dialog_update_button_open,
                    onClick = onOpen,
                )
            }
        }

        is UpdateDownloadState.Idle -> {
            if (update.downloadUrl != null) {
                DialogButton(
                    textId = R.string.dialog_update_button_download,
                    onClick = onDownload,
                )
            } else {
                DialogButton(
                    textId = R.string.dialog_update_button_open,
                    onClick = onOpen,
                )
            }
        }
    }

    DialogComponent(
        titleId = R.string.dialog_update_title,
        iconId = R.drawable.icon_update,
        buttons = listOf(cancelButton, actionButton),
        onDismiss = {
            // a running download must not be hidden by tapping outside the dialog
            if (downloadState !is UpdateDownloadState.Downloading) {
                onCancel()
            }
        },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = update.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = update.version,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
            ) {
                Text(text = update.description)
            }

            when (downloadState) {
                is UpdateDownloadState.Downloading -> {
                    val progress = downloadState.progress

                    if (progress == null) {
                        LinearProgressIndicator(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = progress / 100f,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp),
                        )
                    }

                    Text(
                        text =
                            if (progress == null) {
                                stringResource(id = R.string.dialog_update_downloading_unknown)
                            } else {
                                stringResource(id = R.string.dialog_update_downloading, progress)
                            },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                is UpdateDownloadState.Failed -> {
                    Text(
                        text =
                            stringResource(
                                id =
                                    if (update.checksumUrl != null) {
                                        R.string.dialog_update_checksum_failed
                                    } else {
                                        R.string.dialog_update_download_failed
                                    }
                            ),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                else -> {}
            }
        }
    }
}
