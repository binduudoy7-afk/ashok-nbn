package com.example

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.SongEntity
import com.example.ui.components.MiniPlayer
import com.example.ui.components.QueueBottomSheet
import com.example.ui.screens.DrawerContent
import com.example.ui.screens.GroupDestination
import com.example.ui.screens.GroupDetailScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.theme.IMusicTheme
import com.example.ui.theme.LibraryBackground
import com.example.viewmodel.MusicViewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: MusicViewModel by viewModels()

    @OptIn(ExperimentalPermissionsApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )

        setContent {
            val permissionsList = remember {
                buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        add(Manifest.permission.READ_MEDIA_AUDIO)
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        add(Manifest.permission.READ_EXTERNAL_STORAGE)
                    }
                }
            }
            val permissionsState = rememberMultiplePermissionsState(permissions = permissionsList)
            val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            val hasAudioPermission = permissionsState.permissions
                .firstOrNull { it.permission == audioPermission }
                ?.status?.isGranted == true

            LaunchedEffect(Unit) {
                if (!permissionsState.allPermissionsGranted) {
                    permissionsState.launchMultiplePermissionRequest()
                }
            }

            LaunchedEffect(hasAudioPermission) {
                if (hasAudioPermission) {
                    viewModel.scanMusic()
                }
            }

            var pendingDeleteSong by remember { mutableStateOf<SongEntity?>(null) }
            val deleteSenderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    pendingDeleteSong?.let { viewModel.confirmSongDeletedFromDevice(it) }
                }
                pendingDeleteSong = null
            }

            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
            val coroutineScope = rememberCoroutineScope()
            val snackbarHostState = remember { SnackbarHostState() }

            var groupStack by remember { mutableStateOf(viewModel.persistedUiState.groupStack) }
            var showSearch by remember { mutableStateOf(viewModel.persistedUiState.showSearch) }
            var showNowPlaying by remember { mutableStateOf(viewModel.persistedUiState.showNowPlaying) }
            var showQueueSheet by remember { mutableStateOf(false) }

            LaunchedEffect(groupStack, showSearch, showNowPlaying) {
                viewModel.updateNavigationState(groupStack, showSearch, showNowPlaying)
            }

            val currentSong by viewModel.currentSong.collectAsStateWithLifecycle()
            val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
            val currentPositionState = viewModel.currentPosition.collectAsStateWithLifecycle()
            val duration by viewModel.duration.collectAsStateWithLifecycle()
            val miniPlayerTint by viewModel.miniPlayerTint.collectAsStateWithLifecycle()
            val queue by viewModel.queue.collectAsStateWithLifecycle()

            val isLibraryBarStyle = !showNowPlaying
            val view = LocalView.current
            if (!view.isInEditMode) {
                SideEffect {
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = isLibraryBarStyle
                    controller.isAppearanceLightNavigationBars = isLibraryBarStyle
                }
            }

            IMusicTheme(darkTheme = false) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ModalNavigationDrawer(
                        drawerState = drawerState,
                        gesturesEnabled = groupStack.isEmpty() && !showSearch && !showNowPlaying,
                        drawerContent = {
                            DrawerContent(
                                viewModel = viewModel,
                                onScanFeedback = { msg ->
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                },
                                onCloseDrawer = {
                                    coroutineScope.launch { drawerState.close() }
                                }
                            )
                        }
                    ) {
                        Scaffold(
                            modifier = Modifier.fillMaxSize(),
                            containerColor = LibraryBackground,
                            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                            bottomBar = {
                                if (!showNowPlaying) {
                                    MiniPlayer(
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        positionState = currentPositionState,
                                        durationMs = duration,
                                        backgroundColor = miniPlayerTint,
                                        onPlayPause = { viewModel.togglePlayPause() },
                                        onNext = { viewModel.skipNext() },
                                        onQueueClick = { showQueueSheet = true },
                                        onOpenNowPlaying = { showNowPlaying = true }
                                    )
                                }
                            }
                        ) { innerPadding ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(bottom = innerPadding.calculateBottomPadding())
                            ) {
                                when {
                                    showSearch -> {
                                        SearchScreen(
                                            viewModel = viewModel,
                                            onOpenGroup = { dest ->
                                                showSearch = false
                                                groupStack = listOf(dest)
                                            },
                                            onBack = { showSearch = false }
                                        )
                                    }
                                    groupStack.isNotEmpty() -> {
                                        GroupDetailScreen(
                                            destination = groupStack.last(),
                                            viewModel = viewModel,
                                            onOpenFolder = { folder ->
                                                groupStack = groupStack + GroupDestination.FolderSongs(folder)
                                            },
                                            onBack = {
                                                groupStack = groupStack.dropLast(1)
                                            }
                                        )
                                    }
                                    else -> {
                                        LibraryScreen(
                                            viewModel = viewModel,
                                            hasStoragePermission = hasAudioPermission,
                                            onRequestPermission = {
                                                permissionsState.launchMultiplePermissionRequest()
                                            },
                                            onMenuClick = {
                                                coroutineScope.launch { drawerState.open() }
                                            },
                                            onSearchClick = { showSearch = true },
                                            onOpenGroup = { dest ->
                                                groupStack = listOf(dest)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Slide-up Now Playing overlay in dark theme
                    AnimatedVisibility(
                        visible = showNowPlaying,
                        enter = slideInVertically(
                            initialOffsetY = { it },
                            animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                        ),
                        exit = slideOutVertically(
                            targetOffsetY = { it },
                            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                        )
                    ) {
                        IMusicTheme(darkTheme = true) {
                            NowPlayingScreen(
                                viewModel = viewModel,
                                onQueueClick = { showQueueSheet = true },
                                onDeleteSong = { song ->
                                    pendingDeleteSong = song
                                    viewModel.deleteSong(
                                        song = song,
                                        onNeedPermission = { intentSender ->
                                            deleteSenderLauncher.launch(
                                                IntentSenderRequest.Builder(intentSender).build()
                                            )
                                        },
                                        onDeleted = {
                                            pendingDeleteSong = null
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar("Deleted ${song.title}")
                                            }
                                        }
                                    )
                                },
                                onBack = { showNowPlaying = false }
                            )
                        }
                    }

                    if (showQueueSheet) {
                        QueueBottomSheet(
                            queue = queue,
                            currentSong = currentSong,
                            onSelectSong = { song ->
                                viewModel.playSong(song, queue)
                            },
                            onDismiss = { showQueueSheet = false }
                        )
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.flushPersistedState(commitSync = true)
    }
}
