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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techno.kurdtube.MainViewModel
import com.techno.kurdtube.R
import com.techno.kurdtube.backend.library.Playlist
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

    // A pending name is only shown while the download/preparation runs. The
    // playlist resolution uses the playlist title as the current file name, so it
    // must not appear as a pending song.
    val pendingSongName =
        downloadState.fileName
            .takeIf {
                (downloadState.active || downloadState.processing) &&
                    it.isNotBlank() &&
                    it != downloadState.playlistName
            }
    val pendingPlaylistName = downloadState.playlistName.takeIf { it.isNotBlank() }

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
                                                downloadState.playlistName.isBlank(),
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
                                                downloadState.playlistName.isBlank(),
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
                                                pendingPlaylistName = pendingPlaylistName,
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
                                                onLongClickSong = {
                                                    val playlist =
                                                        selectedPlaylist ?: return@PlaylistsComponent
                                                    selectedPlaylistState = null
                                                    libraryManager.openEditPlaylistDialog(playlist)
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
            val updateDownloadState = updateManager.getDownloadState()
            val missingPermission = appPermissionManager.getMissingPermission()
            val filePermissionRequest = filePermissionManager.getRequest()
            val editSong = libraryManager.getEditSong()
            val editPlaylist = libraryManager.getEditPlaylist()
            val createPlaylistDialogOpen = libraryManager.isCreatePlaylistDialogOpen()
            when {
                update != null -> {
                    UpdateDialogComponent(
                        update = update,
                        downloadState = updateDownloadState,
                        onCancel = {
                            updateManager.hideUpdate()
                        },
                        onDownload = {
                            updateManager.downloadUpdate(update)
                        },
                        onInstall = {
                            updateManager.installUpdate()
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
