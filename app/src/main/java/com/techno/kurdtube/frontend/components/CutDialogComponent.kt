package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.CutUiState
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.utils.TimeFormat
import kotlin.math.roundToInt

/**
 * Cuts the current song into `Documents/KurdTube/Cut`. The range is chosen with a
 * range slider; after the conversion the user can name the file and sees the
 * absolute path where it was saved.
 */
@Composable
fun CutDialogComponent(
    state: CutUiState,
    onCut: (startMs: Long, endMs: Long) -> Unit,
    onRename: (name: String) -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val duration = state.durationMs.coerceAtLeast(1L)
    var startMs by remember { mutableStateOf(state.startMs.coerceIn(0L, duration)) }
    var endMs by remember { mutableStateOf(state.endMs.coerceIn(0L, duration)) }
    var name by remember(state.result) {
        mutableStateOf(state.result?.suggestedName.orEmpty())
    }

    val title =
        when {
            state.result != null && state.renamed -> R.string.dialog_cut_saved_title
            state.result != null -> R.string.dialog_cut_name_title
            state.processing -> R.string.dialog_cut_processing_title
            else -> R.string.dialog_cut_title
        }

    val buttons =
        when {
            state.processing -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_button_cancel,
                        onClick = {},
                        enabled = false,
                    ),
                )
            }

            state.result != null && state.renamed -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_button_done,
                        onClick = onDone,
                    ),
                )
            }

            state.result != null -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_cut_button_discard,
                        onClick = onDismiss,
                    ),
                    DialogButton(
                        textId = R.string.dialog_cut_button_save,
                        onClick = { onRename(name) },
                        enabled = name.isNotBlank(),
                    ),
                )
            }

            state.error -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_button_cancel,
                        onClick = onDismiss,
                    ),
                    DialogButton(
                        textId = R.string.dialog_update_button_retry,
                        onClick = { onCut(startMs, endMs) },
                    ),
                )
            }

            else -> {
                listOf(
                    DialogButton(
                        textId = R.string.dialog_button_cancel,
                        onClick = onDismiss,
                    ),
                    DialogButton(
                        textId = R.string.dialog_cut_button_cut,
                        onClick = { onCut(startMs, endMs) },
                        enabled = endMs > startMs,
                    ),
                )
            }
        }

    DialogComponent(
        titleId = title,
        iconId = R.drawable.icon_cut,
        buttons = buttons,
        onDismiss = {
            if (!state.processing) onDismiss()
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = state.song.fileName,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )

            when {
                state.result != null && state.renamed -> {
                    Text(
                        text =
                            stringResource(
                                id = R.string.dialog_cut_saved,
                                state.result.displayPath,
                            ),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }

                state.result != null -> {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(text = stringResource(id = R.string.dialog_cut_name_label)) },
                        singleLine = true,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                    )
                    Text(
                        text =
                            stringResource(
                                id = R.string.dialog_cut_saved,
                                state.result.displayPath,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                state.processing -> {
                    LinearProgressIndicator(
                        progress = state.progress.coerceIn(0f, 1f),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp),
                    )
                    Text(
                        text =
                            stringResource(
                                id = R.string.dialog_cut_progress,
                                (state.progress.coerceIn(0f, 1f) * 100).roundToInt(),
                            ),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                else -> {
                    Text(
                        text =
                            "${formatTime(startMs)}  –  ${formatTime(endMs)}",
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    RangeSlider(
                        value = startMs.toFloat()..endMs.toFloat(),
                        onValueChange = { range ->
                            startMs = range.start.toLong().coerceIn(0L, duration)
                            endMs = range.endInclusive.toLong().coerceIn(startMs, duration)
                        },
                        valueRange = 0f..duration.toFloat(),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (state.error) {
                        Text(
                            text = stringResource(id = R.string.dialog_cut_failed),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun formatTime(positionMs: Long): String = TimeFormat.elapsedTime(positionMs.coerceAtLeast(0L) / 1000L)
