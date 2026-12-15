package com.techno.kurdtube.frontend.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R

/**
 * A song or playlist that is still downloading/preparing. The row fills from left to
 * right according to [progress]; a circular indicator shows the same progress without
 * printing a percentage. A finished row plays a one-time check animation and, when
 * [onClick] is set, can be opened immediately.
 */
@Composable
fun PendingListItemComponent(
    text: String,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    imageContent: (@Composable () -> Unit)? = null,
    maxLines: Int = 1,
    height: Dp = 64.dp,
    completed: Boolean = false,
    failed: Boolean = false,
    indeterminate: Boolean = false,
    playing: Boolean = false,
    statusSize: Dp = 30.dp,
    onClick: (() -> Unit)? = null,
) {
    val target = progress.coerceIn(0f, 1f)
    val filled by
        animateFloatAsState(
            targetValue = if (completed) 1f else target,
            animationSpec = tween(durationMillis = 450),
            label = "pending-fill",
        )

    val accent = MaterialTheme.colorScheme.primary
    val fill =
        when {
            failed -> {
                Brush.horizontalGradient(
                    listOf(
                        MaterialTheme.colorScheme.error.copy(alpha = 0.08f),
                        MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                    ),
                )
            }

            completed -> {
                Brush.horizontalGradient(listOf(accent.copy(alpha = 0.16f), accent.copy(alpha = 0.16f)))
            }

            else -> {
                Brush.horizontalGradient(listOf(accent.copy(alpha = 0.08f), accent.copy(alpha = 0.24f)))
            }
        }

    Surface(
        shape = CardDefaults.shape,
        tonalElevation = if (playing) 2.dp else 0.dp,
        modifier =
            modifier
                .fillMaxWidth()
                .height(height),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clickable(enabled = onClick != null) { onClick?.invoke() },
        ) {
            // The completed part of the download is painted behind the text.
            Box(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(filled)
                        .background(fill),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(end = 12.dp),
            ) {
                if (imageContent != null) {
                    Box(
                        modifier =
                            Modifier
                                .aspectRatio(1f)
                                .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        imageContent()
                    }
                }

                Text(
                    text = text,
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                    modifier =
                        Modifier
                            .weight(1f)
                            .padding(8.dp),
                )

                PendingStatusIndicator(
                    progress = target,
                    completed = completed,
                    failed = failed,
                    indeterminate = indeterminate,
                    size = statusSize,
                )
            }
        }
    }
}

/** A small ring that fills with the download and turns into a check when it is done. */
@Composable
private fun PendingStatusIndicator(
    progress: Float,
    completed: Boolean,
    failed: Boolean,
    indeterminate: Boolean,
    size: Dp,
) {
    val animatedProgress by
        animateFloatAsState(
            targetValue = progress.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 450),
            label = "pending-ring",
        )
    val checkVisible = remember { MutableTransitionState(false) }
    checkVisible.targetState = completed

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        when {
            failed -> {
                Icon(
                    painter = painterResource(id = R.drawable.icon_close),
                    contentDescription = stringResource(id = R.string.dialog_download_error),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(size * 0.7f),
                )
            }

            completed -> {
                AnimatedVisibility(
                    visibleState = checkVisible,
                    enter =
                        scaleIn(
                            initialScale = 0.45f,
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                        ) + fadeIn(animationSpec = tween(180)),
                    exit = fadeOut(animationSpec = tween(120)),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                    shape = CircleShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.icon_check),
                            contentDescription = stringResource(id = R.string.notification_download_completed_title),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(size * 0.62f),
                        )
                    }
                }
            }

            indeterminate -> {
                CircularProgressIndicator(
                    modifier = Modifier.fillMaxSize(),
                    strokeWidth = 2.5.dp,
                    strokeCap = StrokeCap.Round,
                )
            }

            else -> {
                CircularProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier.fillMaxSize(),
                    strokeWidth = 2.5.dp,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
fun PendingSongComponent(
    fileName: String,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
) {
    PendingListItemComponent(
        text = fileName,
        progress = progress,
        modifier = modifier,
        imageContent = {
            Image(
                painter = painterResource(id = R.drawable.icon_song),
                colorFilter = ColorFilter.tint(color = MaterialTheme.colorScheme.primary),
                contentDescription = stringResource(id = R.string.songs_cover),
                modifier = Modifier.size(32.dp),
            )
        },
    )
}

@Composable
fun PendingPlaylistComponent(
    name: String,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    completed: Boolean = false,
    indeterminate: Boolean = false,
) {
    PendingListItemComponent(
        text = name,
        progress = progress,
        modifier = modifier,
        completed = completed,
        indeterminate = indeterminate,
        imageContent = {
            Image(
                painter = painterResource(id = R.drawable.icon_playlist),
                colorFilter = ColorFilter.tint(color = MaterialTheme.colorScheme.primary),
                contentDescription = stringResource(id = R.string.playlists_cover),
                modifier = Modifier.size(32.dp),
            )
        },
    )
}

/** A stacked song row below the pending playlist row. */
@Composable
fun PendingPlaylistSongComponent(
    title: String,
    progress: Float,
    modifier: Modifier = Modifier,
    completed: Boolean = false,
    failed: Boolean = false,
    indeterminate: Boolean = false,
    playing: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    PendingListItemComponent(
        text = title,
        progress = progress,
        modifier = modifier,
        maxLines = 1,
        height = 44.dp,
        completed = completed,
        failed = failed,
        indeterminate = indeterminate,
        playing = playing,
        statusSize = 24.dp,
        onClick = onClick,
        imageContent = {
            Image(
                painter = painterResource(id = R.drawable.icon_song),
                colorFilter =
                    ColorFilter.tint(
                        color =
                            if (completed) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    ),
                contentDescription = stringResource(id = R.string.songs_cover),
                modifier = Modifier.size(24.dp),
            )
        },
    )
}
