package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.player.PlayerAction
import com.techno.kurdtube.backend.player.PlayerState
import com.techno.kurdtube.backend.utils.TimeFormat

@Composable
fun PlayerComponent(
    state: PlayerState,
    onClick: (action: PlayerAction, args: Any?) -> Unit,
    onCut: () -> Unit,
) {
    val songTitle = state.currentSong?.title
    val songArtist = state.currentSong?.artist

    val positionString =
        remember(state.position) {
            TimeFormat.elapsedTime(state.position / 1000L)
        }
    val durationString =
        remember(state.duration) {
            TimeFormat.elapsedTime(state.duration / 1000L)
        }

    val buttonBorder = Modifier

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
    ) {
        Spacer(modifier = Modifier.weight(1f))

        // A fixed-size box keeps a very long file name from pushing the controls
        // off the screen. The title wraps to two lines and is ellipsized after that.
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 140.dp)
                    .padding(horizontal = 20.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = songTitle ?: "",
                    maxLines = 2,
                    softWrap = true,
                    style = MaterialTheme.typography.headlineSmall,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (songArtist != null) {
                    Text(
                        text = songArtist,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleMedium,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .alpha(0.75f),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Column(modifier = Modifier.padding(16.dp)) {
            Slider(
                value = state.position.toFloat(),
                valueRange = 0f..state.duration.toFloat(),
                onValueChange = { onClick(PlayerAction.SEEK, it.toLong()) },
            )

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
            ) {
                Text(text = positionString)
                Text(text = durationString)
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // In RTL languages the row would put "next" on the left and "previous" on
        // the right while the arrow icons keep pointing the other way. Keeping the
        // transport controls LTR makes the arrows match the buttons in every language.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 16.dp),
            ) {
                IconButton(
                    onClick = { onClick(PlayerAction.REPEAT, null) },
                    modifier = buttonBorder,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.icon_player_repeat),
                        contentDescription = stringResource(id = R.string.player_repeat),
                        modifier = Modifier.alpha(if (state.isRepeat) 1f else 0.5f),
                    )
                }

                IconButton(
                    onClick = { onClick(PlayerAction.PREVIOUS, null) },
                    modifier = buttonBorder,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.icon_player_previous),
                        contentDescription = stringResource(id = R.string.player_previous),
                    )
                }

                GradientFloatingActionButton(
                    onClick = { onClick(PlayerAction.PLAY_PAUSE, null) },
                    modifier = buttonBorder,
                ) {
                    val drawable =
                        if (state.isPlaying) {
                            R.drawable.icon_player_pause
                        } else {
                            R.drawable.icon_player_play
                        }
                    Icon(
                        painter = painterResource(id = drawable),
                        contentDescription = stringResource(id = R.string.player_playpause),
                    )
                }

                IconButton(
                    onClick = { onClick(PlayerAction.NEXT, null) },
                    modifier = buttonBorder,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.icon_player_next),
                        contentDescription = stringResource(id = R.string.player_next),
                    )
                }

                IconButton(
                    onClick = { onClick(PlayerAction.SHUFFLE, null) },
                    modifier = buttonBorder,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.icon_player_shuffle),
                        contentDescription = stringResource(id = R.string.player_shuffle),
                        modifier = Modifier.alpha(if (state.isShuffle) 1f else 0.5f),
                    )
                }
            }
        }

        IconButton(
            onClick = onCut,
            enabled = state.currentSong != null && state.duration > 0L,
            modifier = buttonBorder.padding(bottom = 8.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.icon_cut),
                contentDescription = stringResource(id = R.string.player_cut),
            )
        }

        Spacer(modifier = Modifier.weight(1f))
    }
}
