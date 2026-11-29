package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppStateStore
import com.example.data.SongEntity
import com.example.ui.components.SongRow
import com.example.ui.theme.*
import com.example.viewmodel.MusicViewModel
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun GroupDetailScreen(
    destination: GroupDestination,
    viewModel: MusicViewModel,
    onOpenFolder: (String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val allSongs by viewModel.allSongs.collectAsState()
    val favoriteSongs by viewModel.favoriteSongs.collectAsState()
    val recentlyPlayed by viewModel.recentlyPlayed.collectAsState()
    val recentlyAdded by viewModel.recentlyAdded.collectAsState()
    val folders by viewModel.allFolders.collectAsState()
    val currentSong by viewModel.currentSong.collectAsState()
    val loadingArtworkIds by viewModel.loadingArtworkIds.collectAsState()

    var showDeletePlaylistDialog by remember { mutableStateOf(false) }

    val title = when (destination) {
        is GroupDestination.RecentlyPlayed -> "Recently played"
        is GroupDestination.RecentlyAdded -> "Recently added"
        is GroupDestination.FolderList -> "Folder list"
        is GroupDestination.FolderSongs -> destination.folderName
        is GroupDestination.Favorites -> "My favorites"
        is GroupDestination.PlaylistSongs -> destination.playlistName
        is GroupDestination.ArtistSongs -> destination.artistName
        is GroupDestination.AlbumSongs -> destination.albumName
    }

    val playlistSongs by if (destination is GroupDestination.PlaylistSongs) {
        viewModel.getSongsForPlaylist(destination.playlistId).collectAsState(initial = emptyList())
    } else {
        remember { mutableStateOf(emptyList()) }
    }

    val folderSongs by if (destination is GroupDestination.FolderSongs) {
        viewModel.getSongsByFolder(destination.folderName).collectAsState(initial = emptyList())
    } else {
        remember { mutableStateOf(emptyList()) }
    }

    val displayedSongs: List<SongEntity> = remember(
        destination,
        recentlyPlayed,
        recentlyAdded,
        favoriteSongs,
        playlistSongs,
        folderSongs,
        allSongs
    ) {
        when (destination) {
            is GroupDestination.RecentlyPlayed -> recentlyPlayed
            is GroupDestination.RecentlyAdded -> recentlyAdded
            is GroupDestination.Favorites -> favoriteSongs
            is GroupDestination.PlaylistSongs -> playlistSongs
            is GroupDestination.FolderSongs -> folderSongs
            is GroupDestination.ArtistSongs -> allSongs.filter { it.artist == destination.artistName }
            is GroupDestination.AlbumSongs -> allSongs.filter { it.album == destination.albumName }
            is GroupDestination.FolderList -> emptyList()
        }
    }

    if (showDeletePlaylistDialog && destination is GroupDestination.PlaylistSongs) {
        AlertDialog(
            onDismissRequest = { showDeletePlaylistDialog = false },
            title = { Text("Delete song list") },
            text = { Text("Delete '${destination.playlistName}'?") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePlaylist(destination.playlistId)
                    showDeletePlaylistDialog = false
                    onBack()
                }) {
                    Text("Delete", color = AccentPink)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePlaylistDialog = false }) {
                    Text("Cancel", color = TextSecondaryGrey)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LibraryBackground)
    ) {
        Column(modifier = Modifier.fillMaxWidth().background(TopBarBackground)) {
            Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Dimens.TopBarHeight)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(Dimens.MinTouchTarget)
                        .testTag("group_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimaryBlack
                    )
                }
                Text(
                    text = title,
                    fontSize = Dimens.TopBarTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryBlack,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                if (destination is GroupDestination.PlaylistSongs) {
                    IconButton(
                        onClick = { showDeletePlaylistDialog = true },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("delete_playlist_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete playlist",
                            tint = TextPrimaryBlack
                        )
                    }
                }
            }
            HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
        }

        val scrollKey = remember(destination) { AppStateStore.groupKey(destination) }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            key(scrollKey) {
                val savedScroll = remember(scrollKey) { viewModel.getSavedGroupScroll(scrollKey) }
                val listState = rememberLazyListState()
                var hasRestoredScroll by remember { mutableStateOf(false) }

                if (destination is GroupDestination.FolderList) {
                    LaunchedEffect(folders.isNotEmpty()) {
                        if (folders.isNotEmpty() && !hasRestoredScroll) {
                            if (savedScroll.first > 0 || savedScroll.second > 0) {
                                val target = savedScroll.first.coerceIn(0, (folders.size - 1).coerceAtLeast(0))
                                listState.scrollToItem(target, savedScroll.second)
                            }
                            hasRestoredScroll = true
                        }
                    }
                    LaunchedEffect(listState, hasRestoredScroll) {
                        if (!hasRestoredScroll) return@LaunchedEffect
                        snapshotFlow {
                            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                        }
                            .distinctUntilChanged()
                            .collect { (idx, offset) ->
                                viewModel.updateGroupScroll(scrollKey, idx, offset)
                            }
                    }

                    if (folders.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 840.dp)
                                .fillMaxSize()
                                .background(ListRowBackground),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "No folders found", fontSize = 15.sp, color = TextSecondaryGrey)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .widthIn(max = 840.dp)
                                .fillMaxSize()
                                .background(ListRowBackground)
                        ) {
                            items(folders, key = { it }) { folder ->
                                val count = allSongs.count { it.folderName == folder }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenFolder(folder) }
                                        .testTag("folder_row_$folder")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(Dimens.SongRowHeight)
                                            .padding(horizontal = Dimens.HorizontalPadding),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Folder,
                                            contentDescription = null,
                                            tint = TextSecondaryGrey,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Spacer(modifier = Modifier.width(14.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = folder,
                                                fontSize = Dimens.TitleTextSize,
                                                color = TextPrimaryBlack,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = if (count == 1) "1 song" else "$count songs",
                                                fontSize = Dimens.SubtitleTextSize,
                                                color = TextSecondaryGrey
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = TextSecondaryGrey
                                        )
                                    }
                                    HorizontalDivider(
                                        color = DividerLine,
                                        thickness = Dimens.HairlineThickness,
                                        modifier = Modifier.padding(start = Dimens.InsetDividerStart)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LaunchedEffect(displayedSongs.isNotEmpty()) {
                        if (displayedSongs.isNotEmpty() && !hasRestoredScroll) {
                            if (savedScroll.first > 0 || savedScroll.second > 0) {
                                val target = savedScroll.first.coerceIn(0, (displayedSongs.size - 1).coerceAtLeast(0))
                                listState.scrollToItem(target, savedScroll.second)
                            }
                            hasRestoredScroll = true
                        }
                    }
                    LaunchedEffect(listState, hasRestoredScroll) {
                        if (!hasRestoredScroll) return@LaunchedEffect
                        snapshotFlow {
                            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                        }
                            .distinctUntilChanged()
                            .collect { (idx, offset) ->
                                viewModel.updateGroupScroll(scrollKey, idx, offset)
                            }
                    }

                    if (displayedSongs.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 840.dp)
                                .fillMaxSize()
                                .background(ListRowBackground),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "No songs in this list", fontSize = 15.sp, color = TextSecondaryGrey)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .widthIn(max = 840.dp)
                                .fillMaxSize()
                                .background(ListRowBackground)
                        ) {
                            items(displayedSongs, key = { it.id }) { song ->
                                SongRow(
                                    song = song,
                                    isCurrent = currentSong?.id == song.id,
                                    isLoadingArtwork = loadingArtworkIds.contains(song.id),
                                    onClick = { viewModel.playSong(song, displayedSongs) },
                                    trailingContent = if (destination is GroupDestination.PlaylistSongs) {
                                        {
                                            IconButton(
                                                onClick = {
                                                    viewModel.removeSongFromPlaylist(destination.playlistId, song.id)
                                                },
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.RemoveCircleOutline,
                                                    contentDescription = "Remove from playlist",
                                                    tint = TextSecondaryGrey,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
