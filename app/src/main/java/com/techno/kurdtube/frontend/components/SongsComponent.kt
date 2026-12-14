package com.techno.kurdtube.frontend.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.library.Song

@ExperimentalMaterial3Api
@ExperimentalFoundationApi
@Composable
fun SongsComponent(
    songs: List<Song>,
    playingSong: Song?,
    onClickSong: (song: Song) -> Unit,
    onLongClickSong: (song: Song) -> Unit,
    onClickShufflePlay: () -> Unit,
    pendingSongName: String? = null,
    pendingSongProgress: Float = 0f,
    onDeleteSelected: (songs: List<Song>) -> Unit = {},
    onShareSelected: (songs: List<Song>) -> Unit = {},
    /** Non-null only inside a playlist: selected songs can be moved to the Songs tab. */
    onMoveSelected: ((songs: List<Song>) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var selectionActive by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf(emptySet<String>()) }

    val selectedSongs = songs.filter { it.contentUri.toString() in selectedUris }

    LaunchedEffect(songs) {
        val available = songs.map { it.contentUri.toString() }.toSet()
        selectedUris = selectedUris.intersect(available)
        if (songs.isEmpty()) selectionActive = false
    }

    fun toggle(song: Song) {
        val uri = song.contentUri.toString()
        selectedUris =
            if (uri in selectedUris) {
                selectedUris - uri
            } else {
                selectedUris + uri
            }
    }

    Column(modifier = modifier) {
        if (songs.isNotEmpty() || pendingSongName != null) {
            SelectionToolbar(
                title = stringResource(id = R.string.songs_tab_title),
                selectionActive = selectionActive,
                selectedCount = selectedSongs.size,
                onToggleSelection = {
                    selectionActive = true
                    selectedUris = emptySet()
                },
                onSelectAll = {
                    selectedUris =
                        if (selectedSongs.size == songs.size) {
                            emptySet()
                        } else {
                            songs.map { it.contentUri.toString() }.toSet()
                        }
                },
                onClearSelection = {
                    selectionActive = false
                    selectedUris = emptySet()
                },
                actions =
                    listOf(
                        SelectionAction(
                            iconId = R.drawable.icon_delete,
                            textId = R.string.selection_delete,
                            onClick = {
                                val targets = selectedSongs
                                selectionActive = false
                                selectedUris = emptySet()
                                onDeleteSelected(targets)
                            },
                        ),
                        SelectionAction(
                            iconId = R.drawable.icon_share,
                            textId = R.string.selection_share,
                            onClick = {
                                val targets = selectedSongs
                                selectedUris = emptySet()
                                onShareSelected(targets)
                            },
                        ),
                    ) +
                        if (onMoveSelected != null) {
                            listOf(
                                SelectionAction(
                                    iconId = R.drawable.icon_move,
                                    textId = R.string.selection_move,
                                    onClick = {
                                        val targets = selectedSongs
                                        selectionActive = false
                                        selectedUris = emptySet()
                                        onMoveSelected(targets)
                                    },
                                ),
                            )
                        } else {
                            emptyList()
                        },
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp),
            ) {
                if (pendingSongName != null && songs.none { it.fileName == pendingSongName }) {
                    item(key = "pending-song") {
                        PendingSongComponent(
                            fileName = pendingSongName,
                            progress = pendingSongProgress,
                            modifier = Modifier.padding(4.dp),
                        )
                    }
                }

                items(songs, key = { it.contentUri.toString() }) { song ->
                    val isPlaying =
                        song.contentUri.toString() == playingSong?.contentUri.toString()
                    val isSelected = song.contentUri.toString() in selectedUris

                    SongComponent(
                        song = song,
                        isPlaying = isPlaying,
                        selected = if (selectionActive) isSelected else null,
                        onClick = {
                            if (selectionActive) toggle(song) else onClickSong(song)
                        },
                        onLongClick = {
                            if (selectionActive) {
                                toggle(song)
                            } else {
                                onLongClickSong(song)
                            }
                        },
                        onCheckedChange = { toggle(song) },
                        modifier = Modifier.padding(4.dp),
                    )
                }
            }

            if (songs.isNotEmpty() && !selectionActive) {
                FloatingActionButton(
                    onClick = onClickShufflePlay,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp)
                            .border(
                                border =
                                    BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                    ),
                                shape = CircleShape,
                            ),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.icon_player_shuffle),
                        contentDescription =
                            stringResource(id = R.string.songs_button_shuffleplay),
                    )
                }
            } else if (songs.isEmpty() && pendingSongName == null) {
                Text(
                    text = stringResource(id = R.string.songs_empty),
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .alpha(0.75f),
                )
            }
        }
    }
}

@ExperimentalFoundationApi
@Composable
private fun SongComponent(
    song: Song,
    isPlaying: Boolean,
    /** null hides the checkbox; true/false show the batch-selection state. */
    selected: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconId = if (isPlaying) R.drawable.icon_player_play else R.drawable.icon_song

    ClickableListItemComponent(
        modifier = modifier,
        text = song.fileName,
        maxLines = 2,
        onClick = onClick,
        onLongClick = onLongClick,
        height = 64.dp,
        imageContent = {
            Image(
                painter = painterResource(id = iconId),
                colorFilter = ColorFilter.tint(color = MaterialTheme.colorScheme.primary),
                contentDescription = stringResource(id = R.string.songs_cover),
                modifier = Modifier.size(32.dp),
            )
        },
        trailingContent =
            if (selected != null) {
                {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = onCheckedChange,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            } else {
                null
            },
    )
}
