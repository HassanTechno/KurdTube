package com.techno.kurdtube.frontend.components

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.MainViewModel
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.download.PlaylistItemState
import com.techno.kurdtube.backend.download.PlaylistStage
import com.techno.kurdtube.backend.library.Playlist
import com.techno.kurdtube.backend.library.Song
import com.techno.kurdtube.backend.screen.Screen
import com.techno.kurdtube.backend.setting.Setting
import com.techno.kurdtube.backend.theme.ThemeManager

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
)
@Composable
fun MainComponent(
    viewModel: MainViewModel,
    onLanguageChange: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val screenManager = viewModel.screenManager
    val libraryManager = viewModel.libraryManager
    val playerManager = viewModel.playerManager
    val downloadManager = viewModel.downloadManager
    val updateManager = viewModel.updateManager
    val settingManager = viewModel.settingManager
    val appPermissionManager = viewModel.permissionManager
    val filePermissionManager = viewModel.libraryManager.filePermissionManager
    val downloadState = downloadManager.getDownloadState()
    val shareDownloadPrompt = viewModel.shareDownloadPrompt
    val sharedPlaylistUiState = viewModel.sharedPlaylistUiState

    // While a playlist is resolved/downloaded/created, its songs belong to the
    // pending playlist row. Showing them in the Songs tab as well would duplicate
    // every entry and make the list jump between songs.
    val isPlaylistDownload =
        downloadState.playlistStage != PlaylistStage.NONE ||
            downloadState.playlistName.isNotBlank()
    val pendingSongName =
        downloadState.fileName
            .takeIf {
                !isPlaylistDownload &&
                    (downloadState.active || downloadState.processing) &&
                    it.isNotBlank() &&
                    it != downloadState.playlistName
            }
    val playingSong = playerManager.getPlayerState().currentSong
    val pendingPlaylist =
        if (isPlaylistDownload) {
            PendingPlaylistUi(
                name = downloadState.playlistName.ifBlank { downloadState.fileName },
                progress = downloadState.playlistOverallProgress,
                completed = downloadState.playlistStage == PlaylistStage.COMPLETED,
                indeterminate =
                    downloadState.playlistStage == PlaylistStage.RESOLVING ||
                        downloadState.playlistStage == PlaylistStage.CREATING,
                songs =
                    downloadState.playlistItems.mapIndexed { index, item ->
                        PendingPlaylistSongUi(
                            title = item.title,
                            progress = downloadState.playlistItemProgress(index),
                            completed = item.state == PlaylistItemState.COMPLETED,
                            failed = item.state == PlaylistItemState.FAILED,
                            indeterminate =
                                item.state == PlaylistItemState.DOWNLOADING &&
                                    index + 1 == downloadState.playlistIndex &&
                                    downloadState.processing,
                            playing = item.song?.contentUri == playingSong?.contentUri,
                            song = item.song,
                        )
                    },
            )
        } else {
            null
        }

    // batch/share/cut dialog state
    var songsToDelete by remember { mutableStateOf(null as List<Song>?) }
    var playlistToUpdateForDelete by remember { mutableStateOf(null as Playlist?) }
    var playlistsToDelete by remember { mutableStateOf(null as List<Playlist>?) }
    var songsToMove by remember {
        mutableStateOf(null as Pair<Playlist, List<Song>>?)
    }

    val currentScreen = screenManager.getScreen()

    LaunchedEffect(currentScreen) {
        viewModel.analyticsManager.logScreenView(currentScreen.name)
    }

    LaunchedEffect(downloadState.error) {
        if (downloadState.error) viewModel.showToast(R.string.dialog_download_error)
    }

    LaunchedEffect(downloadState.processing, downloadState.playlistCount) {
        if (downloadState.processing && downloadState.playlistCount == 0) {
            viewModel.showToast(R.string.toast_download_preparing)
        }
    }

    Scaffold(
        topBar = {
            if (!screenManager.isLandscapeOrientation()) {
                TopBarComponent()
            }
        },
        bottomBar = {
            if (!screenManager.isLandscapeOrientation()) {
                BottomNavigationComponent(
                    selectedScreen = screenManager.getScreen(),
                    onClick = { screen -> screenManager.openScreen(screen) },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (screenManager.isLandscapeOrientation()) {
                    SideNavigationComponent(
                        selectedScreen = screenManager.getScreen(),
                        onClick = { screen -> screenManager.openScreen(screen) },
                    )
                }

                // screens

                Crossfade(
                    targetState = screenManager.getScreen(),
                    modifier = Modifier.weight(1f),
                ) { screen ->

                    when (screen) {
                        Screen.SEARCH -> {
                            Box {
                                BrowserComponent(
                                    onLoad = { browser, isFirst ->
                                        if (isFirst) {
                                            val sharedUrl = viewModel.consumePendingUrl()
                                            when {
                                                sharedUrl != null -> {
                                                    browser.loadUrl(sharedUrl)
                                                }

                                                viewModel.isKurdishOnlySearchEnabled() -> {
                                                    browser.loadUrl(viewModel.getKurdishMusicSearchUrl())
                                                }

                                                else -> {
                                                    browser.loadUrl("https://youtube.com")
                                                }
                                            }
                                        }
                                        if (viewModel.isResetBrowserEnabled()) {
                                            browser.reset()
                                        }
                                    },
                                    onFindDownload = { downloadInfo ->
                                        viewModel.updateDownloadInfo(downloadInfo = downloadInfo)
                                    },
                                    onFindPlaylist = { playlistInfo ->
                                        viewModel.updatePlaylistInfo(playlistInfo = playlistInfo)
                                    },
                                    onResolveError = {
                                        viewModel.showDownloadUnavailableToast()
                                    },
                                    proxyEnabled = viewModel.isPublicProxyEnabled(),
                                    proxyLoading = viewModel.isProxyLoading(),
                                    proxyReady = viewModel.isSearchReady(),
                                    onEnableProxy = { viewModel.setPublicProxyEnabled(true) },
                                    onDisableProxy = { viewModel.setPublicProxyEnabled(false) },
                                    onOpenInBrowser = { url ->
                                        viewModel.openUrlInStandardBrowser(url)
                                    },
                                )

                                androidx.compose.foundation.layout.Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement =
                                        androidx.compose.foundation.layout.Arrangement
                                            .spacedBy(8.dp),
                                    modifier =
                                        Modifier
                                            .padding(16.dp)
                                            .align(Alignment.BottomCenter),
                                ) {
                                    DownloadButtonComponent(
                                        visible =
                                            viewModel.hasFoundPlaylistInfo() &&
                                                !downloadState.active &&
                                                !downloadState.processing &&
                                                !isPlaylistDownload,
                                        onClick = {
                                            viewModel.startPlaylistDownload()
                                        },
                                        textId = R.string.button_download_playlist,
                                    )

                                    DownloadButtonComponent(
                                        visible =
                                            viewModel.hasFoundDownloadInfo() &&
                                                !downloadState.active &&
                                                !downloadState.processing &&
                                                !isPlaylistDownload,
                                        onClick = {
                                            viewModel.startDownload()
                                        },
                                    )
                                }

                                DownloadProgressChipComponent(
                                    visible = downloadState.active && downloadState.hidden,
                                    progress = downloadState.progressPercent,
                                    onClick = {
                                        viewModel.showDownloadDialog()
                                    },
                                    modifier =
                                        Modifier
                                            .padding(16.dp)
                                            .align(Alignment.BottomCenter),
                                )
                            }
                        }

                        Screen.LIBRARY -> {
                            val tabs =
                                listOf(
                                    TabContent(R.string.songs_tab_title) {
                                        SongsComponent(
                                            songs = libraryManager.getSongs(),
                                            playingSong = playerManager.getPlayerState().currentSong,
                                            pendingSongName = pendingSongName,
                                            pendingSongProgress = downloadState.progressPercent,
                                            onClickSong = { song ->
                                                playerManager.play(
                                                    songList = libraryManager.getSongs(),
                                                    song = song,
                                                    shuffle = false,
                                                )
                                                screenManager.openScreen(Screen.PLAYER)
                                            },
                                            onLongClickSong = { song ->
                                                libraryManager.openEditSongDialog(song)
                                            },
                                            onDeleteSelected = { songs ->
                                                playlistToUpdateForDelete = null
                                                songsToDelete = songs
                                            },
                                            onShareSelected = { songs ->
                                                viewModel.shareSongs(songs)
                                            },
                                            onClickShufflePlay = {
                                                playerManager.play(
                                                    songList = libraryManager.getSongs(),
                                                    shuffle = true,
                                                )
                                                screenManager.openScreen(Screen.PLAYER)
                                            },
                                        )
                                    },
                                    TabContent(R.string.playlists_tab_title) {
                                        var selectedPlaylistState by remember { mutableStateOf(null as Playlist?) }

                                        Crossfade(targetState = selectedPlaylistState) { selectedPlaylist ->

                                            PlaylistsComponent(
                                                playlists = libraryManager.getPlaylists(),
                                                selectedPlaylist = selectedPlaylist,
                                                playingSong = playerManager.getPlayerState().currentSong,
                                                pendingPlaylist = pendingPlaylist,
                                                onClickPlaylist = { playlistFile ->
                                                    libraryManager.loadPlaylistSongs(playlistFile) {
                                                        playlistFile.songs = it
                                                        selectedPlaylistState = playlistFile
                                                    }
                                                },
                                                onLongClickPlaylist = { playlistFile ->
                                                    libraryManager.openEditPlaylistDialog(playlistFile)
                                                },
                                                onClickCreate = {
                                                    libraryManager.openCreatePlaylistDialog()
                                                },
                                                onClickSong = { song ->
                                                    playerManager.play(
                                                        songList =
                                                            selectedPlaylist?.songs
                                                                ?: emptyList(),
                                                        song = song,
                                                        shuffle = false,
                                                    )
                                                    screenManager.openScreen(Screen.PLAYER)
                                                },
                                                onLongClickSong = { song ->
                                                    val playlist =
                                                        selectedPlaylist ?: return@PlaylistsComponent
                                                    songsToMove = playlist to listOf(song)
                                                },
                                                onClickShufflePlay = {
                                                    playerManager.play(
                                                        songList =
                                                            selectedPlaylist?.songs
                                                                ?: emptyList(),
                                                        shuffle = true,
                                                    )
                                                    screenManager.openScreen(Screen.PLAYER)
                                                },
                                                onClickBack = {
                                                    selectedPlaylistState = null
                                                },
                                                onClickPendingSong = { song ->
                                                    playerManager.play(
                                                        songList = listOf(song),
                                                        song = song,
                                                        shuffle = false,
                                                    )
                                                    screenManager.openScreen(Screen.PLAYER)
                                                },
                                                onDeleteSelectedPlaylists = { playlists ->
                                                    playlistsToDelete = playlists
                                                },
                                                onDeleteSelectedSongs = { songs ->
                                                    playlistToUpdateForDelete = selectedPlaylist
                                                    songsToDelete = songs
                                                },
                                                onShareSelectedSongs = { songs ->
                                                    viewModel.shareSongs(songs)
                                                },
                                                onMoveSelectedSongs = { songs ->
                                                    val playlist =
                                                        selectedPlaylist ?: return@PlaylistsComponent
                                                    songsToMove = playlist to songs
                                                },
                                            )
                                        }
                                    },
                                )

                            TabsComponent(tabs = tabs)
                        }

                        Screen.PLAYER -> {
                            PlayerComponent(
                                state = playerManager.getPlayerState(),
                                onClick = { action, args ->
                                    playerManager.handlePlayerAction(action, args)
                                },
                                onCut = {
                                    val playerState = playerManager.getPlayerState()
                                    val song = playerState.currentSong
                                    if (song != null) {
                                        viewModel.openCutDialog(
                                            song = song,
                                            durationMs = playerState.duration,
                                        )
                                    }
                                },
                            )
                        }

                        Screen.SETTINGS -> {
                            SettingsComponent(
                                settings = settingManager.getSettings(),
                                onSettingChange = { key, value ->
                                    settingManager.setSetting(key, value)
                                    if (key == Setting.LANGUAGE.name) {
                                        onLanguageChange(value)
                                    }
                                    if (key == Setting.THEME.name) {
                                        // store the new mode for the next cold-start splash
                                        ThemeManager.applyNightMode(context, value)
                                    }
                                    if (key == Setting.USE_PUBLIC_PROXY.name) {
                                        viewModel.setPublicProxyEnabled(value.toBoolean())
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // dialogs

            val update = updateManager.isUpdateAvailable()
            val missingPermission = appPermissionManager.getMissingPermission()
            val filePermissionRequest = filePermissionManager.getRequest()
            val editSong = libraryManager.getEditSong()
            val editPlaylist = libraryManager.getEditPlaylist()
            val createPlaylistDialogOpen = libraryManager.isCreatePlaylistDialogOpen()
            when {
                update != null -> {
                    UpdateDialogComponent(
                        update = update,
                        onCancel = {
                            updateManager.hideUpdate()
                        },
                        onDownload = {
                            updateManager.downloadUpdate(update)
                            updateManager.hideUpdate()
                        },
                        onOpen = {
                            updateManager.hideUpdate()
                            viewModel.openUrlInStandardBrowser(update.githubUrl)
                        },
                    )
                }

                missingPermission != null -> {
                    AppPermissionHandler(
                        missingPermission = missingPermission,
                        onResult = { appPermissionManager.updateMissingPermission() },
                        onDeny = {
                            viewModel.showToast(R.string.toast_app_permission_request_denied)
                            viewModel.hasRequestedFinish = true
                        },
                    )
                }

                filePermissionRequest != null -> {
                    FilePermissionHandler(
                        filePermissionRequest = filePermissionRequest,
                        onResult = { success ->
                            val request =
                                filePermissionManager.getRequest() ?: return@FilePermissionHandler
                            request.onResult(success)
                            filePermissionManager.clearRequest()
                        },
                        onDeny = {
                            viewModel.showToast(R.string.toast_file_permission_request_denied)
                            filePermissionManager.clearRequest()
                        },
                    )
                }

                downloadState.active && !downloadState.hidden -> {
                    DownloadDialogComponent(
                        downloadState = downloadState,
                        onClickHide = {
                            viewModel.hideDownloadDialog()
                        },
                        onClickCancel = {
                            downloadManager.cancel()
                        },
                    )
                }

                shareDownloadPrompt != null -> {
                    DialogComponent(
                        titleId = R.string.dialog_share_download_title,
                        iconId = R.drawable.icon_download,
                        buttons =
                            listOf(
                                DialogButton(
                                    textId = R.string.button_download,
                                    onClick = { viewModel.startDownload() },
                                    enabled = !downloadState.active && !downloadState.processing,
                                ),
                                DialogButton(
                                    textId = R.string.dialog_button_cancel,
                                    onClick = { viewModel.clearShareDownloadPrompt() },
                                ),
                            ),
                        onDismiss = { viewModel.clearShareDownloadPrompt() },
                    ) {
                        Text(
                            text = shareDownloadPrompt.videoTitle,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                sharedPlaylistUiState != null -> {
                    SharedPlaylistDialogComponent(
                        state = sharedPlaylistUiState,
                        onToggleVideo = { viewModel.toggleSharedPlaylistVideo(it) },
                        onToggleAll = { viewModel.toggleAllSharedPlaylistVideos() },
                        onRetry = { viewModel.retrySharedPlaylistResolution() },
                        onDownload = { viewModel.startSharedPlaylistDownload() },
                        onDismiss = { viewModel.clearSharePlaylistPrompt() },
                        downloadEnabled =
                            !downloadState.active &&
                                !downloadState.processing &&
                                !isPlaylistDownload,
                    )
                }

                viewModel.cutState != null -> {
                    CutDialogComponent(
                        state = viewModel.cutState!!,
                        onCut = { startMs, endMs ->
                            viewModel.startCut(startMs = startMs, endMs = endMs)
                        },
                        onRename = { name -> viewModel.renameCut(name) },
                        onDone = { viewModel.dismissCutAfterSave() },
                        onDismiss = { viewModel.closeCutDialog() },
                    )
                }

                songsToDelete != null -> {
                    val songs = songsToDelete.orEmpty()
                    DialogComponent(
                        titleId = R.string.dialog_delete_songs_title,
                        iconId = R.drawable.icon_delete,
                        buttons =
                            listOf(
                                DialogButton(
                                    textId = R.string.selection_delete,
                                    onClick = {
                                        libraryManager.deleteSongs(
                                            songs = songs,
                                            playlistToUpdate = playlistToUpdateForDelete,
                                        ) { count ->
                                            viewModel.showToast(R.string.toast_songs_deleted, count)
                                        }
                                        songsToDelete = null
                                        playlistToUpdateForDelete = null
                                    },
                                ),
                                DialogButton(
                                    textId = R.string.dialog_button_cancel,
                                    onClick = {
                                        songsToDelete = null
                                        playlistToUpdateForDelete = null
                                    },
                                ),
                            ),
                        onDismiss = {
                            songsToDelete = null
                            playlistToUpdateForDelete = null
                        },
                    ) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.dialog_delete_songs_description,
                                    songs.size,
                                ),
                        )
                    }
                }

                playlistsToDelete != null -> {
                    val playlists = playlistsToDelete.orEmpty()
                    DialogComponent(
                        titleId = R.string.dialog_delete_playlists_title,
                        iconId = R.drawable.icon_delete,
                        buttons =
                            listOf(
                                DialogButton(
                                    textId = R.string.selection_delete,
                                    onClick = {
                                        libraryManager.deletePlaylists(playlists) { count ->
                                            viewModel.showToast(
                                                R.string.toast_playlists_deleted,
                                                count,
                                            )
                                        }
                                        playlistsToDelete = null
                                    },
                                ),
                                DialogButton(
                                    textId = R.string.dialog_button_cancel,
                                    onClick = { playlistsToDelete = null },
                                ),
                            ),
                        onDismiss = { playlistsToDelete = null },
                    ) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.dialog_delete_playlists_description,
                                    playlists.size,
                                ),
                        )
                    }
                }

                songsToMove != null -> {
                    val (playlist, songs) = songsToMove!!
                    DialogComponent(
                        titleId = R.string.dialog_move_songs_title,
                        iconId = R.drawable.icon_move,
                        buttons =
                            listOf(
                                DialogButton(
                                    textId = R.string.selection_move,
                                    onClick = {
                                        libraryManager.moveSongsToSongs(playlist, songs) {
                                            viewModel.showToast(
                                                R.string.toast_songs_moved,
                                                songs.size,
                                            )
                                        }
                                        songsToMove = null
                                    },
                                ),
                                DialogButton(
                                    textId = R.string.dialog_button_cancel,
                                    onClick = { songsToMove = null },
                                ),
                            ),
                        onDismiss = { songsToMove = null },
                    ) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.dialog_move_songs_description,
                                    songs.size,
                                ),
                        )
                    }
                }

                editSong != null -> {
                    EditSongDialogComponent(
                        song = editSong,
                        onClickEdit = { artist, title ->
                            val newFileName =
                                if (artist.isBlank()) {
                                    title
                                } else {
                                    "$artist - $title"
                                }
                            libraryManager.renameSong(song = editSong, newFileName = newFileName)
                            libraryManager.closeEditSongDialog()
                        },
                        onClickDelete = {
                            libraryManager.deleteSong(song = editSong)
                            libraryManager.closeEditSongDialog()
                        },
                        onDismiss = {
                            libraryManager.closeEditSongDialog()
                        },
                    )
                }

                editPlaylist != null -> {
                    val songContentUris = editPlaylist.songs?.map { it.contentUri.toString() }
                    EditPlaylistDialogComponent(
                        playlistFile = editPlaylist,
                        playlistSongUris = songContentUris ?: emptyList(),
                        songs = libraryManager.getAllSongs(),
                        onClickDelete = {
                            libraryManager.deletePlaylist(editPlaylist)
                            libraryManager.closeEditPlaylistDialog()
                        },
                        onClickEdit = { name, playlist ->
                            // todo edit instead of create
                            libraryManager.createPlaylist(name, playlist)
                            libraryManager.closeEditPlaylistDialog()
                        },
                        onDismiss = {
                            libraryManager.closeEditPlaylistDialog()
                        },
                    )
                }

                createPlaylistDialogOpen -> {
                    CreatePlaylistDialogComponent(
                        songs = libraryManager.getSongs(),
                        onClickCreate = { name, playlist ->
                            libraryManager.createPlaylist(name, playlist)
                            viewModel.analyticsManager.logPlaylistCreated()
                            libraryManager.closeCreatePlaylistDialog()
                        },
                        onDismiss = {
                            libraryManager.closeCreatePlaylistDialog()
                        },
                    )
                }
            }
        }
    }
}
