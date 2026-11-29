package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SongEntity
import com.example.ui.theme.*
import com.example.util.SongArtwork
import com.example.util.SongArtworkHelper
import com.example.viewmodel.DeepFieldPreset
import com.example.viewmodel.MusicViewModel
import com.example.viewmodel.RepeatMode
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NowPlayingScreen(
    viewModel: MusicViewModel,
    onQueueClick: () -> Unit,
    onDeleteSong: (SongEntity) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val currentSong by viewModel.currentSong.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val currentPositionState = viewModel.currentPosition.collectAsState()
    val duration by viewModel.duration.collectAsState()
    val repeatMode by viewModel.repeatMode.collectAsState()
    val lyrics by viewModel.lyrics.collectAsState()
    val isLoadingLyrics by viewModel.isLoadingLyrics.collectAsState()
    val mediaVolume by viewModel.mediaVolume.collectAsState()
    val deepFieldPreset by viewModel.deepFieldPreset.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val sleepTimerRemainingSec by viewModel.sleepTimerRemainingSec.collectAsState()
    val songTheme by viewModel.songTheme.collectAsState()
    val loadingArtworkIds by viewModel.loadingArtworkIds.collectAsState()

    val currentArtworkModel = remember(
        currentSong?.id,
        currentSong?.localArtworkPath,
        currentSong?.albumArtUri,
        currentSong?.artworkStatus
    ) {
        SongArtworkHelper.effectiveArtworkModel(currentSong)
    }
    val isResolvingCurrentArt = currentSong != null && loadingArtworkIds.contains(currentSong!!.id)

    val pagerState = rememberPagerState(
        initialPage = remember { viewModel.persistedUiState.nowPlayingPage.coerceIn(0, 1) },
        pageCount = { 2 }
    )
    val coroutineScope = rememberCoroutineScope()

    var showDeleteDialog by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }
    var showSongInfoDialog by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showDeepFieldDialog by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }

    val linkFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.linkLyricsFolder(treeUri)
            feedbackMessage = "Lyrics folder linked"
        }
    }

    val importLyricsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { docUri ->
        if (docUri != null) {
            viewModel.importLyricsForCurrentSong(docUri) { ok ->
                feedbackMessage = if (ok) "Lyrics loaded" else "Could not read lyrics file"
            }
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        viewModel.updateNowPlayingPage(pagerState.currentPage)
        if (pagerState.currentPage == 1) {
            viewModel.refreshMediaVolume()
        }
    }

    val totalMs = duration.coerceAtLeast(currentSong?.duration ?: 0L)

    if (showDeleteDialog && currentSong != null) {
        val song = currentSong!!
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete song") },
            text = { Text("Delete '${song.title}' from your device?") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    onDeleteSong(song)
                }) {
                    Text("Delete", color = AccentPink)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel", color = TextSecondaryGrey)
                }
            }
        )
    }

    if (showDeepFieldDialog) {
        AlertDialog(
            onDismissRequest = { showDeepFieldDialog = false },
            title = { Text("DeepField Sound Effect") },
            text = {
                Column {
                    DeepFieldPreset.entries.forEach { preset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.setDeepFieldPreset(preset)
                                    showDeepFieldDialog = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = deepFieldPreset == preset,
                                onClick = {
                                    viewModel.setDeepFieldPreset(preset)
                                    showDeepFieldDialog = false
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = AccentPink)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = preset.label, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDeepFieldDialog = false }) {
                    Text("Close", color = AccentPink)
                }
            }
        )
    }

    if (showAddToPlaylistDialog && currentSong != null) {
        val song = currentSong!!
        var createNewMode by remember { mutableStateOf(false) }
        var newListName by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddToPlaylistDialog = false },
            title = { Text("Add to song list") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (createNewMode) {
                        OutlinedTextField(
                            value = newListName,
                            onValueChange = { newListName = it },
                            placeholder = { Text("New song list name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        TextButton(
                            onClick = { createNewMode = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = AccentPink)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Create a new song list", color = AccentPink)
                        }
                        HorizontalDivider(color = DividerLine)
                        if (playlists.isEmpty()) {
                            Text(
                                text = "No custom song lists yet",
                                color = TextSecondaryGrey,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                                items(playlists, key = { it.id }) { pl ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.addSongToPlaylist(pl.id, song.id)
                                                showAddToPlaylistDialog = false
                                                feedbackMessage = "Added to ${pl.name}"
                                            }
                                            .padding(vertical = 12.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = TextSecondaryGrey)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(text = pl.name, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                        Text(text = "${pl.songCount}", fontSize = 13.sp, color = TextSecondaryGrey)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (createNewMode) {
                    TextButton(onClick = {
                        if (newListName.isNotBlank()) {
                            val name = newListName.trim()
                            viewModel.createPlaylist(name) { newId ->
                                viewModel.addSongToPlaylist(newId, song.id)
                            }
                            showAddToPlaylistDialog = false
                            feedbackMessage = "Added to $name"
                        }
                    }) {
                        Text("Create & Add", color = AccentPink)
                    }
                } else {
                    TextButton(onClick = { showAddToPlaylistDialog = false }) {
                        Text("Close", color = TextSecondaryGrey)
                    }
                }
            },
            dismissButton = {
                if (createNewMode) {
                    TextButton(onClick = { createNewMode = false }) {
                        Text("Back", color = TextSecondaryGrey)
                    }
                }
            }
        )
    }

    if (showSongInfoDialog && currentSong != null) {
        val song = currentSong!!
        val formattedSize = if (song.sizeBytes > 0L) {
            Formatter.formatFileSize(context, song.sizeBytes)
        } else {
            "Unknown"
        }
        val currentArtInfo = remember(song.localArtworkPath, song.metadataSource) {
            SongArtworkHelper.formatResolutionLabel(song.localArtworkPath, song.metadataSource)
        }
        AlertDialog(
            onDismissRequest = { showSongInfoDialog = false },
            title = { Text("Song info") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoLine("Title", song.title)
                    InfoLine("Artist", song.artist)
                    InfoLine("Album", song.album)
                    InfoLine("Duration", formatTime(song.duration))
                    InfoLine("Folder", song.folderName)
                    InfoLine("Size", formattedSize)
                    if (currentArtInfo != null) {
                        InfoLine("Artwork", currentArtInfo)
                    }
                    if (song.filePath.isNotBlank()) {
                        InfoLine("Path", song.filePath)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSongInfoDialog = false }) {
                    Text("OK", color = AccentPink)
                }
            }
        )
    }

    if (showSleepTimerDialog) {
        SleepTimerDialog(
            remainingSec = sleepTimerRemainingSec,
            onSelectMinutes = { mins ->
                viewModel.startSleepTimer(mins)
                showSleepTimerDialog = false
                feedbackMessage = if (mins > 0) "Sleep timer set for $mins min" else "Sleep timer turned off"
            },
            onDismiss = { showSleepTimerDialog = false }
        )
    }

    if (feedbackMessage != null) {
        LaunchedEffect(feedbackMessage) {
            kotlinx.coroutines.delay(2000L)
            feedbackMessage = null
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to songTheme.backgroundTop,
                    0.52f to songTheme.backgroundMiddle,
                    1.0f to songTheme.backgroundBottom
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWideDesktop = maxWidth >= 700.dp && maxWidth > maxHeight
        val headerHeight = 60.dp

        @Composable
        fun HeaderBar(modifier: Modifier = Modifier) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .height(headerHeight)
                    .padding(horizontal = 4.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(Dimens.MinTouchTarget)
                        .testTag("now_playing_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Close",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(start = 52.dp, end = 20.dp)
                ) {
                    Text(
                        text = currentSong?.title ?: "Not Playing",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee()
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = currentSong?.artist ?: "Unknown Artist",
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .border(
                                    width = 0.8.dp,
                                    color = if (deepFieldPreset == DeepFieldPreset.OFF) {
                                        Color.White.copy(alpha = 0.35f)
                                    } else {
                                        Color.White.copy(alpha = 0.55f)
                                    },
                                    shape = RoundedCornerShape(2.dp)
                                )
                                .clickable { showDeepFieldDialog = true }
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                .testTag("deepfield_badge")
                        ) {
                            Text(
                                text = if (deepFieldPreset == DeepFieldPreset.OFF) "DeepField Off" else "DeepField",
                                fontSize = 10.sp,
                                color = if (deepFieldPreset == DeepFieldPreset.OFF) {
                                    Color.White.copy(alpha = 0.45f)
                                } else {
                                    Color.White.copy(alpha = 0.72f)
                                }
                            )
                        }
                    }
                }
            }
        }

        @Composable
        fun ArtworkLyricsPager(modifier: Modifier = Modifier) {
            HorizontalPager(
                state = pagerState,
                modifier = modifier
            ) { page ->
                if (page == 0) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val squareSize = minOf(maxWidth, maxHeight)
                        Box(
                            modifier = Modifier.size(squareSize)
                        ) {
                            SongArtwork(
                                artworkModel = currentArtworkModel,
                                fallbackSeed = "${currentSong?.title ?: ""}|${currentSong?.artist ?: ""}",
                                contentDescription = "Album artwork",
                                shape = RoundedCornerShape(14.dp),
                                isResolving = isResolvingCurrentArt,
                                crossfadeMs = 0,
                                requestSizePx = 1400,
                                iconSize = 96.dp,
                                isDarkSurface = true,
                                elevation = 16.dp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(1)
                                        }
                                    }
                                    .testTag("now_playing_artwork")
                            )
                        }
                    }
                } else {
                    LyricsPage(
                        lyrics = lyrics,
                        isLoadingLyrics = isLoadingLyrics,
                        currentPositionState = currentPositionState,
                        mediaVolume = mediaVolume,
                        onVolumeChange = { viewModel.setMediaVolume(it) },
                        onSeekTo = { viewModel.seekTo(it) },
                        onTapPage = {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(0)
                            }
                        }
                    )
                }
            }
        }

        @Composable
        fun PlaybackControlsRow() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { viewModel.toggleRepeatMode() },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_repeat_button")
                    ) {
                        Icon(
                            imageVector = when (repeatMode) {
                                RepeatMode.ALL -> Icons.Default.Repeat
                                RepeatMode.ONE -> Icons.Default.RepeatOne
                                RepeatMode.SHUFFLE -> Icons.Default.Shuffle
                            },
                            contentDescription = "Repeat mode",
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { viewModel.skipPrevious() },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.FastRewind,
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { viewModel.togglePlayPause() },
                        modifier = Modifier
                            .size(Dimens.PlayPauseButtonSize)
                            .testTag("now_playing_play_pause_button")
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { viewModel.skipNext() },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.FastForward,
                            contentDescription = "Next",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = onQueueClick,
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_queue_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = "Playing queue",
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }

        @Composable
        fun BottomActionsRow() {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isFav = currentSong?.isFavorite == true
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { currentSong?.let { viewModel.toggleFavorite(it) } },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (isFav) "Remove from favorites" else "Add to favorites",
                            tint = if (isFav) AccentPink else Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { if (currentSong != null) showDeleteDialog = true },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete from device",
                            tint = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = {
                            currentSong?.let { song ->
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "audio/*"
                                    putExtra(Intent.EXTRA_STREAM, Uri.parse(song.uriString))
                                    putExtra(Intent.EXTRA_SUBJECT, song.title)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Share song"))
                            }
                        },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_share_button")
                    ) {
                        BranchShareIcon(
                            tint = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("now_playing_more_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreHoriz,
                            contentDescription = "More options",
                            tint = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add to playlist") },
                            onClick = {
                                showMoreMenu = false
                                if (currentSong != null) showAddToPlaylistDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Song info") },
                            onClick = {
                                showMoreMenu = false
                                if (currentSong != null) showSongInfoDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Find higher-res artwork") },
                            onClick = {
                                showMoreMenu = false
                                viewModel.findHigherResArtworkForCurrentSong { upgraded ->
                                    feedbackMessage = if (upgraded) {
                                        "Upgraded to higher-res artwork"
                                    } else {
                                        "Already using best available artwork"
                                    }
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Search online lyrics (LRCLIB)") },
                            onClick = {
                                showMoreMenu = false
                                viewModel.searchOnlineLyricsForCurrentSong { found ->
                                    feedbackMessage = if (found) {
                                        "Lyrics saved for offline use"
                                    } else {
                                        "No lyrics found on LRCLIB"
                                    }
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Load .lrc / .txt lyrics") },
                            onClick = {
                                showMoreMenu = false
                                importLyricsLauncher.launch(arrayOf("*/*"))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Link lyrics folder") },
                            onClick = {
                                showMoreMenu = false
                                linkFolderLauncher.launch(null)
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                val suffix = sleepTimerRemainingSec?.let { " (${formatTime(it * 1000L)})" } ?: ""
                                Text("Sleep timer$suffix")
                            },
                            onClick = {
                                showMoreMenu = false
                                showSleepTimerDialog = true
                            }
                        )
                    }
                }
            }
        }

        if (isWideDesktop) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1040.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkLyricsPager(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                Spacer(modifier = Modifier.width(24.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    HeaderBar()
                    Spacer(modifier = Modifier.height(28.dp))
                    NowPlayingSeekbarSection(
                        currentPositionState = currentPositionState,
                        totalMs = totalMs,
                        onSeekTo = { viewModel.seekTo(it) }
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    PlaybackControlsRow()
                    Spacer(modifier = Modifier.height(24.dp))
                    BottomActionsRow()
                }
            }
        } else {
            val constrainedWidth = minOf(maxWidth, 560.dp)
            val maxPagerHeight = (maxHeight - headerHeight - 210.dp).coerceAtLeast(220.dp)
            val pagerHeight = minOf(constrainedWidth, maxPagerHeight)

            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HeaderBar()

                ArtworkLyricsPager(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(pagerHeight)
                )

                Spacer(modifier = Modifier.weight(1.05f))

                NowPlayingSeekbarSection(
                    currentPositionState = currentPositionState,
                    totalMs = totalMs,
                    onSeekTo = { viewModel.seekTo(it) }
                )

                Spacer(modifier = Modifier.weight(0.7f))

                PlaybackControlsRow()

                Spacer(modifier = Modifier.weight(0.7f))

                BottomActionsRow()

                Spacer(modifier = Modifier.weight(0.4f))
            }
        }

        if (feedbackMessage != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 84.dp)
            ) {
                Text(
                    text = feedbackMessage ?: "",
                    color = Color.White,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun NowPlayingSeekbarSection(
    currentPositionState: State<Long>,
    totalMs: Long,
    onSeekTo: (Long) -> Unit
) {
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val displayedPositionMs = if (isScrubbing) {
        (scrubFraction * totalMs).toLong()
    } else {
        currentPositionState.value
    }
    val progressFraction = if (totalMs > 0L) {
        (displayedPositionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formatTime(displayedPositionMs),
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.width(40.dp)
        )
        ThinThumbSlider(
            value = progressFraction,
            onValueChange = { frac ->
                isScrubbing = true
                scrubFraction = frac
            },
            onValueChangeFinished = {
                onSeekTo((scrubFraction * totalMs).toLong())
                isScrubbing = false
            },
            activeColor = AccentPink,
            inactiveColor = SeekBarTrackGrey,
            thumbColor = Color.White,
            thumbRadiusDp = 6.5.dp,
            trackStrokeDp = 2.dp,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
                .testTag("now_playing_seekbar")
        )
        Text(
            text = formatTime(totalMs),
            fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.width(40.dp),
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun BranchShareIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val r = size.minDimension * 0.13f
        val stroke = 1.4.dp.toPx()
        val topCenter = Offset(size.width * 0.42f, size.height * 0.22f)
        val bottomLeft = Offset(size.width * 0.28f, size.height * 0.78f)
        val midRight = Offset(size.width * 0.78f, size.height * 0.60f)

        val dir1 = topCenter - bottomLeft
        val len1 = dir1.getDistance().coerceAtLeast(1f)
        drawLine(
            color = tint,
            start = bottomLeft + dir1 * (r / len1),
            end = topCenter - dir1 * (r / len1),
            strokeWidth = stroke
        )

        val dir2 = midRight - bottomLeft
        val len2 = dir2.getDistance().coerceAtLeast(1f)
        drawLine(
            color = tint,
            start = bottomLeft + dir2 * (r / len2),
            end = midRight - dir2 * (r / len2),
            strokeWidth = stroke
        )

        drawCircle(color = tint, radius = r, center = topCenter, style = Stroke(width = stroke))
        drawCircle(color = tint, radius = r, center = bottomLeft, style = Stroke(width = stroke))
        drawCircle(color = tint, radius = r, center = midRight, style = Stroke(width = stroke))
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label, fontSize = 12.sp, color = TextSecondaryGrey)
        Text(text = value, fontSize = 14.sp, fontWeight = FontWeight.Normal)
    }
}

@Composable
fun SleepTimerDialog(
    remainingSec: Int?,
    onSelectMinutes: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(0 to "Off", 15 to "15 minutes", 30 to "30 minutes", 45 to "45 minutes", 60 to "60 minutes")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val subtitle = remainingSec?.let { " (${formatTime(it * 1000L)} left)" } ?: ""
            Text("Sleep timer$subtitle")
        },
        text = {
            Column {
                options.forEach { (mins, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectMinutes(mins) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = label, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (mins == 0 && remainingSec == null) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = AccentPink, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondaryGrey)
            }
        }
    )
}

fun formatTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
