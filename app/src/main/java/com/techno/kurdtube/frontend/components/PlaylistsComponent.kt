package com.techno.kurdtube.frontend.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.library.Playlist
import com.techno.kurdtube.backend.library.Song

/** One pending song below the pending playlist row. */
class PendingPlaylistSongUi(
    val title: String,
    val progress: Float,
)

/** The playlist that is being downloaded or created, with its pending songs. */
class PendingPlaylistUi(
    val name: String,
    val progress: Float,
    val songs: List<PendingPlaylistSongUi>,
)

@ExperimentalFoundationApi
@ExperimentalMaterial3Api
@Composable
fun PlaylistsComponent(
    playlists: List<Playlist>,
    selectedPlaylist: Playlist?,
    playingSong: Song?,
    onClickPlaylist: (playlist: Playlist) -> Unit,
    onLongClickPlaylist: (playlist: Playlist) -> Unit,
    onClickCreate: () -> Unit,
    onClickSong: (song: Song) -> Unit,
    onLongClickSong: (song: Song) -> Unit,
    onClickShufflePlay: () -> Unit,
    onClickBack: () -> Unit,
    pendingPlaylist: PendingPlaylistUi? = null,
    onDeleteSelectedPlaylists: (playlists: List<Playlist>) -> Unit = {},
    onDeleteSelectedSongs: (songs: List<Song>) -> Unit = {},
    onShareSelectedSongs: (songs: List<Song>) -> Unit = {},
    onMoveSelectedSongs: (songs: List<Song>) -> Unit = {},
) {
    if (selectedPlaylist == null) {
        PlaylistListComponent(
            playlists = playlists,
            onClickPlaylist = onClickPlaylist,
            onLongClickPlaylist = onLongClickPlaylist,
            onClickCreate = onClickCreate,
            pendingPlaylist = pendingPlaylist,
            onDeleteSelectedPlaylists = onDeleteSelectedPlaylists,
        )
    } else {
        BackHandler(onBack = onClickBack)

        Column {
            Text(
                text = selectedPlaylist.name,
                style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
            )

            SongsComponent(
                songs = selectedPlaylist.songs ?: emptyList(),
                playingSong = playingSong,
                onClickSong = onClickSong,
                onLongClickSong = onLongClickSong,
                onClickShufflePlay = onClickShufflePlay,
                onDeleteSelected = onDeleteSelectedSongs,
                onShareSelected = onShareSelectedSongs,
                onMoveSelected = onMoveSelectedSongs,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@ExperimentalMaterial3Api
@ExperimentalFoundationApi
@Composable
private fun PlaylistListComponent(
    playlists: List<Playlist>,
    onClickPlaylist: (playlist: Playlist) -> Unit,
    onLongClickPlaylist: (playlist: Playlist) -> Unit,
    onClickCreate: () -> Unit,
    pendingPlaylist: PendingPlaylistUi?,
    onDeleteSelectedPlaylists: (playlists: List<Playlist>) -> Unit,
) {
    var selectionActive by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf(emptySet<String>()) }

    val selectedPlaylists =
        playlists.filter { it.uri.toString() in selectedUris }

    LaunchedEffect(playlists) {
        val available = playlists.map { it.uri.toString() }.toSet()
        selectedUris = selectedUris.intersect(available)
        if (playlists.isEmpty()) selectionActive = false
    }

    fun toggle(playlist: Playlist) {
        val uri = playlist.uri.toString()
        selectedUris =
            if (uri in selectedUris) {
                selectedUris - uri
            } else {
                selectedUris + uri
            }
    }

    Column {
        if (playlists.isNotEmpty()) {
            SelectionToolbar(
                title = stringResource(id = R.string.playlists_tab_title),
                selectionActive = selectionActive,
                selectedCount = selectedPlaylists.size,
                onToggleSelection = {
                    selectionActive = true
                    selectedUris = emptySet()
                },
                onSelectAll = {
                    selectedUris =
                        if (selectedPlaylists.size == playlists.size) {
                            emptySet()
                        } else {
                            playlists.map { it.uri.toString() }.toSet()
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
                                val targets = selectedPlaylists
                                selectionActive = false
                                selectedUris = emptySet()
                                onDeleteSelectedPlaylists(targets)
                            },
                        ),
                    ),
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp),
            ) {
                if (pendingPlaylist != null &&
                    playlists.none { it.name == pendingPlaylist.name }
                ) {
                    item(key = "pending-playlist") {
                        Column(modifier = Modifier.padding(4.dp)) {
                            PendingPlaylistComponent(
                                name = pendingPlaylist.name,
                                progress = pendingPlaylist.progress,
                            )

                            // The pending songs belong to the pending playlist and are
                            // deliberately not listed in the Songs tab.
                            pendingPlaylist.songs.forEachIndexed { index, song ->
                                PendingPlaylistSongComponent(
                                    title = song.title,
                                    progress = song.progress,
                                    modifier =
                                        Modifier.padding(
                                            start = 24.dp,
                                            end = 0.dp,
                                            top = 2.dp,
                                        ),
                                )
                                if (index == pendingPlaylist.songs.lastIndex) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                            }
                        }
                    }
                }

                items(playlists, key = { it.uri.toString() }) { playlist ->
                    val isSelected = playlist.uri.toString() in selectedUris

                    PlaylistElementComponent(
                        playlist = playlist,
                        selected = if (selectionActive) isSelected else null,
                        onClick = {
                            if (selectionActive) toggle(playlist) else onClickPlaylist(playlist)
                        },
                        onLongClick = {
                            if (selectionActive) {
                                toggle(playlist)
                            } else {
                                onLongClickPlaylist(playlist)
                            }
                        },
                        onCheckedChange = { toggle(playlist) },
                        modifier = Modifier.padding(4.dp),
                    )
                }
            }

            FloatingActionButton(
                onClick = onClickCreate,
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
                    painter = painterResource(id = R.drawable.icon_create),
                    contentDescription = stringResource(id = R.string.playlists_button_create),
                )
            }

            if (playlists.isEmpty() && pendingPlaylist == null) {
                Text(
                    text = stringResource(id = R.string.playlists_empty),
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
private fun PlaylistElementComponent(
    playlist: Playlist,
    selected: Boolean?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ClickableListItemComponent(
        modifier = modifier,
        text = playlist.name,
        maxLines = 1,
        onClick = onClick,
        onLongClick = onLongClick,
        height = 64.dp,
        imageContent = {
            Image(
                painter = painterResource(id = R.drawable.icon_playlist),
                colorFilter = ColorFilter.tint(color = MaterialTheme.colorScheme.primary),
                contentDescription = stringResource(id = R.string.playlists_cover),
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
