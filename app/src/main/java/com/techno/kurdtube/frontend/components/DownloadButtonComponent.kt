package com.techno.kurdtube.frontend.components

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.frontend.modifiers.DraggableState
import com.techno.kurdtube.frontend.modifiers.draggableAfterLongClick
import kotlin.math.roundToInt

@Composable
fun DownloadButtonComponent(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textId: Int = R.string.button_download,
) {
    val draggableState = remember { DraggableState() }
    val downloadText = stringResource(id = textId)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.draggableAfterLongClick(state = draggableState),
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
    ) {
        ExtendedFloatingActionButton(
            icon = {
                Icon(
                    painter = painterResource(id = R.drawable.icon_download),
                    contentDescription = downloadText,
                )
            },
            text = { Text(text = downloadText) },
            onClick = onClick,
            modifier =
                Modifier.border(
                    border =
                        BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        ),
                    shape = RoundedCornerShape(16.dp),
                ),
        )
    }
}

/** Small progress chip shown while the download dialog is hidden. Tap to reopen it. */
@Composable
fun DownloadProgressChipComponent(
    visible: Boolean,
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
    ) {
        ExtendedFloatingActionButton(
            icon = {
                CircularProgressIndicator(
                    progress = progress.coerceIn(0f, 1f),
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            },
            text = { Text(text = "${(progress.coerceIn(0f, 1f) * 100).roundToInt()}%") },
            onClick = onClick,
        )
    }
}
