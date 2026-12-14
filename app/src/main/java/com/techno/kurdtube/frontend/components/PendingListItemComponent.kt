package com.techno.kurdtube.frontend.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R

/**
 * A song or playlist that is still downloading/preparing. The name fills from dim to
 * bright from left to right and the row is intentionally not clickable, so a pending
 * entry can never be opened before its file is complete.
 */
@Composable
fun PendingListItemComponent(
    text: String,
    modifier: Modifier = Modifier,
    imageContent: (@Composable () -> Unit)? = null,
    maxLines: Int = 1,
) {
    Surface(
        shape = CardDefaults.shape,
        modifier =
            modifier
                .fillMaxWidth()
                .height(64.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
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

            PendingAnimatedText(
                text = text,
                maxLines = maxLines,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(8.dp),
            )

            CircularProgressIndicator(
                modifier =
                    Modifier
                        .padding(end = 12.dp)
                        .size(18.dp),
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
fun PendingSongComponent(
    fileName: String,
    modifier: Modifier = Modifier,
) {
    PendingListItemComponent(
        text = fileName,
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
) {
    PendingListItemComponent(
        text = name,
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

@Composable
private fun PendingAnimatedText(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    val transition = rememberInfiniteTransition(label = "pending")
    val progress by
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 1_400, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "pending-fill",
        )

    // The bright part travels from the left edge of the text to its right edge.
    var textWidth by remember { mutableFloatStateOf(0f) }
    val width = textWidth.coerceAtLeast(1f)
    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    val bright = MaterialTheme.colorScheme.onSurface
    val start = progress * (width * 2f) - width
    val brush =
        Brush.linearGradient(
            colors = listOf(dim, bright, dim),
            start = Offset(start, 0f),
            end = Offset(start + width, 0f),
        )

    Text(
        text = text,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyLarge.copy(brush = brush),
        modifier =
            modifier.onSizeChanged { size ->
                textWidth = size.width.toFloat()
            },
    )
}
