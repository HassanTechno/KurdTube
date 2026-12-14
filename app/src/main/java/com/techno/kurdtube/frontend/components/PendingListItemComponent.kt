package com.techno.kurdtube.frontend.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import kotlin.math.roundToInt

/**
 * A song or playlist that is still downloading/preparing. The row fills from left to
 * right according to [progress] and never animates on its own, so a finished download
 * does not keep a moving animation on screen. The row is intentionally not clickable,
 * so a pending entry can never be opened before its file is complete.
 */
@Composable
fun PendingListItemComponent(
    text: String,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    imageContent: (@Composable () -> Unit)? = null,
    maxLines: Int = 1,
    height: androidx.compose.ui.unit.Dp = 64.dp,
) {
    val target = progress.coerceIn(0f, 1f)
    val filled by
        animateFloatAsState(
            targetValue = target,
            animationSpec = tween(durationMillis = 300),
            label = "pending-fill",
        )

    Surface(
        shape = CardDefaults.shape,
        modifier =
            modifier
                .fillMaxWidth()
                .height(height),
    ) {
        Box {
            // The completed part of the download is painted behind the text.
            Box(
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(filled)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize(),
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
                    modifier =
                        Modifier
                            .weight(1f)
                            .padding(8.dp),
                )

                Text(
                    text = "${(target * 100).roundToInt()}%",
                    maxLines = 1,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 12.dp),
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
) {
    PendingListItemComponent(
        text = name,
        progress = progress,
        modifier = modifier,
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
) {
    PendingListItemComponent(
        text = title,
        progress = progress,
        modifier = modifier,
        maxLines = 1,
        height = 44.dp,
        imageContent = {
            Image(
                painter = painterResource(id = R.drawable.icon_song),
                colorFilter = ColorFilter.tint(color = MaterialTheme.colorScheme.primary),
                contentDescription = stringResource(id = R.string.songs_cover),
                modifier = Modifier.size(24.dp),
            )
        },
    )
}
