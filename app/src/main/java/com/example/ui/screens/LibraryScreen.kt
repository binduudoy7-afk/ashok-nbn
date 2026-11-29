package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PlaylistWithCount
import com.example.data.SongEntity
import com.example.ui.components.AlphabetIndexer
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongRow
import com.example.ui.components.TabRow
import com.example.ui.components.TopBar
import com.example.ui.theme.*
import com.example.util.SongArtwork
import com.example.viewmodel.GroupSummaryItem
import com.example.viewmodel.MusicViewModel
import com.example.viewmodel.SongsLibraryState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

sealed class GroupDestination {
    data object RecentlyPlayed : GroupDestination()
    data object RecentlyAdded : GroupDestination()
    data object FolderList : GroupDestination()
    data class FolderSongs(val folderName: String) : GroupDestination()
    data object Favorites : GroupDestination()
    data class PlaylistSongs(val playlistId: Long, val playlistName: String) : GroupDestination()
    data class ArtistSongs(val artistName: String) : GroupDestination()
    data class AlbumSongs(val albumName: String) : GroupDestination()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    viewModel: MusicViewModel,
    hasStoragePermission: Boolean,
    onRequestPermission: () -> Unit,
    onMenuClick: () -> Unit,
    onSearchClick: () -> Unit,
    onOpenGroup: (GroupDestination) -> Unit
) {
    val pagerState = rememberPagerState(
        initialPage = remember { viewModel.persistedUiState.selectedLibraryTab.coerceIn(0, 3) },
        pageCount = { 4 }
    )
    val coroutineScope = rememberCoroutineScope()
    val tabs = listOf("Lists", "Songs", "Artists", "Albums")

    LaunchedEffect(pagerState.currentPage) {
        viewModel.updateLibraryTab(pagerState.currentPage)
    }

    val allSongs by viewModel.allSongs.collectAsState()
    val songsState by viewModel.songsLibraryState.collectAsState()
    val artistsSummary by viewModel.artistsSummary.collectAsState()
    val albumsSummary by viewModel.albumsSummary.collectAsState()
    val favoriteSongs by viewModel.favoriteSongs.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val recentlyPlayed by viewModel.recentlyPlayed.collectAsState()
    val recentlyAdded by viewModel.recentlyAdded.collectAsState()
    val folders by viewModel.allFolders.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()

    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }

    if (showCreatePlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            title = { Text("Create a new song list") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("Enter song list name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPlaylistName.isNotBlank()) {
                        viewModel.createPlaylist(newPlaylistName)
                        newPlaylistName = ""
                        showCreatePlaylistDialog = false
                    }
                }) {
                    Text("OK", color = AccentPink)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) {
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
        TopBar(
            title = "i Music",
            onMenuClick = onMenuClick,
            onSearchClick = onSearchClick
        )

        TabRow(
            tabs = tabs,
            selectedTabIndex = pagerState.currentPage,
            onTabSelected = { index ->
                coroutineScope.launch {
                    pagerState.animateScrollToPage(index)
                }
            }
        )

        if (!hasStoragePermission && allSongs.isEmpty()) {
            PermissionRationaleBanner(onRequestPermission = onRequestPermission)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .widthIn(max = 840.dp)
                    .fillMaxSize()
            ) { page ->
                when (page) {
                    0 -> ListsTabContent(
                        recentlyPlayedCount = recentlyPlayed.size,
                        recentlyAddedCount = recentlyAdded.size,
                        folderCount = folders.size,
                        favoritesCount = favoriteSongs.size,
                        playlists = playlists,
                        initialScroll = remember { viewModel.getSavedTabScroll(0) },
                        onScrollChanged = { idx, offset -> viewModel.updateTabScroll(0, idx, offset) },
                        onRecentlyPlayedClick = { onOpenGroup(GroupDestination.RecentlyPlayed) },
                        onRecentlyAddedClick = { onOpenGroup(GroupDestination.RecentlyAdded) },
                        onFolderListClick = { onOpenGroup(GroupDestination.FolderList) },
                        onCreatePlaylistClick = { showCreatePlaylistDialog = true },
                        onFavoritesClick = { onOpenGroup(GroupDestination.Favorites) },
                        onPlaylistClick = { pl ->
                            onOpenGroup(GroupDestination.PlaylistSongs(pl.id, pl.name))
                        }
                    )
                    1 -> SongsTabContent(
                        viewModel = viewModel,
                        songsState = songsState,
                        isScanning = isScanning,
                        onScanClick = { viewModel.scanMusic() }
                    )
                    2 -> ArtistsTabContent(
                        artists = artistsSummary,
                        initialScroll = remember { viewModel.getSavedTabScroll(2) },
                        onScrollChanged = { idx, offset -> viewModel.updateTabScroll(2, idx, offset) },
                        onArtistClick = { artist -> onOpenGroup(GroupDestination.ArtistSongs(artist)) }
                    )
                    3 -> AlbumsTabContent(
                        albums = albumsSummary,
                        initialScroll = remember { viewModel.getSavedTabScroll(3) },
                        onScrollChanged = { idx, offset -> viewModel.updateTabScroll(3, idx, offset) },
                        onAlbumClick = { album -> onOpenGroup(GroupDestination.AlbumSongs(album)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionRationaleBanner(onRequestPermission: () -> Unit) {
    Surface(
        color = AccentPink.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.LibraryMusic,
                contentDescription = null,
                tint = AccentPink
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Allow audio access",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimaryBlack
                )
                Text(
                    text = "Grant media access to scan songs stored on your device.",
                    fontSize = 12.sp,
                    color = TextSecondaryGrey
                )
            }
            TextButton(
                onClick = onRequestPermission,
                modifier = Modifier.testTag("grant_permission_button")
            ) {
                Text("Allow", color = AccentPink, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ListsTabContent(
    recentlyPlayedCount: Int,
    recentlyAddedCount: Int,
    folderCount: Int,
    favoritesCount: Int,
    playlists: List<PlaylistWithCount>,
    initialScroll: Pair<Int, Int> = 0 to 0,
    onScrollChanged: (Int, Int) -> Unit = { _, _ -> },
    onRecentlyPlayedClick: () -> Unit,
    onRecentlyAddedClick: () -> Unit,
    onFolderListClick: () -> Unit,
    onCreatePlaylistClick: () -> Unit,
    onFavoritesClick: () -> Unit,
    onPlaylistClick: (PlaylistWithCount) -> Unit
) {
    val listState = rememberLazyListState()
    var hasRestoredScroll by remember { mutableStateOf(false) }

    LaunchedEffect(playlists.size) {
        if (!hasRestoredScroll) {
            val totalItems = 5 + playlists.size
            if (initialScroll.first == 0 && initialScroll.second == 0) {
                hasRestoredScroll = true
            } else if (initialScroll.first < 4 || playlists.isNotEmpty()) {
                val target = initialScroll.first.coerceIn(0, (totalItems - 1).coerceAtLeast(0))
                listState.scrollToItem(target, initialScroll.second)
                hasRestoredScroll = true
            }
        }
    }

    LaunchedEffect(listState, hasRestoredScroll) {
        if (!hasRestoredScroll) return@LaunchedEffect
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
            .distinctUntilChanged()
            .collect { (idx, offset) ->
                onScrollChanged(idx, offset)
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(LibraryBackground)
    ) {
        item { Spacer(modifier = Modifier.height(12.dp)) }

        // Group 1
        item {
            Column(modifier = Modifier.background(ListRowBackground)) {
                HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
                ListGroupRow(
                    title = "Recently played",
                    count = recentlyPlayedCount,
                    onClick = onRecentlyPlayedClick,
                    testTag = "list_recently_played"
                )
                HorizontalDivider(
                    color = DividerLine,
                    thickness = Dimens.HairlineThickness,
                    modifier = Modifier.padding(start = Dimens.InsetDividerStart)
                )
                ListGroupRow(
                    title = "Recently added",
                    count = recentlyAddedCount,
                    onClick = onRecentlyAddedClick,
                    testTag = "list_recently_added"
                )
                HorizontalDivider(
                    color = DividerLine,
                    thickness = Dimens.HairlineThickness,
                    modifier = Modifier.padding(start = Dimens.InsetDividerStart)
                )
                ListGroupRow(
                    title = "Folder list",
                    count = folderCount,
                    onClick = onFolderListClick,
                    testTag = "list_folder_list"
                )
                HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
            }
        }

        // 16dp gap
        item { Spacer(modifier = Modifier.height(Dimens.ListGroupGap)) }

        // Group 2
        item {
            Column(modifier = Modifier.background(ListRowBackground)) {
                HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.ListGroupRowHeight)
                        .clickable(onClick = onCreatePlaylistClick)
                        .padding(horizontal = Dimens.HorizontalPadding)
                        .testTag("create_playlist_row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Create a new song list",
                        tint = AccentPink,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = "Create a new song list",
                        fontSize = Dimens.TitleTextSize,
                        fontWeight = FontWeight.Normal,
                        color = TextPrimaryBlack
                    )
                }

                HorizontalDivider(
                    color = DividerLine,
                    thickness = Dimens.HairlineThickness,
                    modifier = Modifier.padding(start = Dimens.InsetDividerStart)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.SongRowHeight)
                        .clickable(onClick = onFavoritesClick)
                        .padding(horizontal = Dimens.HorizontalPadding)
                        .testTag("my_favorites_row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = "My favorites",
                        tint = AccentPink,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "My favorites",
                            fontSize = Dimens.TitleTextSize,
                            fontWeight = FontWeight.Normal,
                            color = TextPrimaryBlack
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = if (favoritesCount == 1) "1 song" else "$favoritesCount songs",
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
            }
        }

        items(playlists, key = { it.id }) { playlist ->
            Column(modifier = Modifier.background(ListRowBackground)) {
                HorizontalDivider(
                    color = DividerLine,
                    thickness = Dimens.HairlineThickness,
                    modifier = Modifier.padding(start = Dimens.InsetDividerStart)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.SongRowHeight)
                        .clickable { onPlaylistClick(playlist) }
                        .padding(horizontal = Dimens.HorizontalPadding)
                        .testTag("playlist_row_${playlist.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.QueueMusic,
                        contentDescription = null,
                        tint = TextSecondaryGrey,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playlist.name,
                            fontSize = Dimens.TitleTextSize,
                            fontWeight = FontWeight.Normal,
                            color = TextPrimaryBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = if (playlist.songCount == 1) "1 song" else "${playlist.songCount} songs",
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
            }
        }

        item {
            HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
        }
    }
}

@Composable
fun ListGroupRow(
    title: String,
    count: Int,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(Dimens.ListGroupRowHeight)
            .clickable(onClick = onClick)
            .padding(horizontal = Dimens.HorizontalPadding)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = Dimens.TitleTextSize,
            color = TextPrimaryBlack,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = count.toString(),
            fontSize = Dimens.CountTextSize,
            color = TextCountGrey
        )
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = TextSecondaryGrey,
            modifier = Modifier.size(20.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongsTabContent(
    viewModel: MusicViewModel,
    songsState: SongsLibraryState,
    isScanning: Boolean,
    onScanClick: () -> Unit
) {
    val currentSong by viewModel.currentSong.collectAsState()
    val loadingArtworkIds by viewModel.loadingArtworkIds.collectAsState()
    val sortedSongs = songsState.sortedSongs
    val groupedSongs = songsState.groupedSongs
    val existingLetters = songsState.letters
    val letterIndexMap = songsState.letterIndexMap

    val savedScroll = remember { viewModel.getSavedTabScroll(1) }
    val listState = rememberLazyListState()
    var hasRestoredScroll by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(sortedSongs.isNotEmpty()) {
        if (sortedSongs.isNotEmpty() && !hasRestoredScroll) {
            if (savedScroll.first > 0 || savedScroll.second > 0) {
                val totalItems = sortedSongs.size + existingLetters.size
                val target = savedScroll.first.coerceIn(0, (totalItems - 1).coerceAtLeast(0))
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
                viewModel.updateTabScroll(1, idx, offset)
            }
    }

    if (sortedSongs.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ListRowBackground),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.MusicOff,
                    contentDescription = null,
                    tint = TextSecondaryGrey,
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "No songs found on device",
                    fontSize = 16.sp,
                    color = TextPrimaryBlack
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Tap below to scan your local audio folders",
                    fontSize = 13.sp,
                    color = TextSecondaryGrey
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onScanClick,
                    enabled = !isScanning,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPink),
                    modifier = Modifier.testTag("scan_music_empty_button")
                ) {
                    Text(if (isScanning) "Scanning..." else "Scan local music", color = Color.White)
                }
            }
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ListRowBackground)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
        ) {
            groupedSongs.forEach { (letter, sectionSongs) ->
                stickyHeader(key = "header_$letter", contentType = "header") {
                    SectionHeader(letter = letter)
                }
                items(
                    items = sectionSongs,
                    key = { it.id },
                    contentType = { "song" }
                ) { song ->
                    SongRow(
                        song = song,
                        isCurrent = currentSong?.id == song.id,
                        endPadding = 32.dp,
                        isLoadingArtwork = loadingArtworkIds.contains(song.id),
                        onClick = { viewModel.playSong(song, sortedSongs) }
                    )
                }
            }
        }

        AlphabetIndexer(
            letters = existingLetters,
            onLetterSelected = { letter ->
                letterIndexMap[letter]?.let { targetIndex ->
                    coroutineScope.launch {
                        listState.scrollToItem(targetIndex)
                    }
                }
            },
            modifier = Modifier.align(Alignment.CenterEnd)
        )
    }
}

@Composable
fun ArtistsTabContent(
    artists: List<GroupSummaryItem>,
    initialScroll: Pair<Int, Int> = 0 to 0,
    onScrollChanged: (Int, Int) -> Unit = { _, _ -> },
    onArtistClick: (String) -> Unit
) {
    val listState = rememberLazyListState()
    var hasRestoredScroll by remember { mutableStateOf(false) }

    LaunchedEffect(artists.isNotEmpty()) {
        if (artists.isNotEmpty() && !hasRestoredScroll) {
            if (initialScroll.first > 0 || initialScroll.second > 0) {
                val target = initialScroll.first.coerceIn(0, (artists.size - 1).coerceAtLeast(0))
                listState.scrollToItem(target, initialScroll.second)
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
                onScrollChanged(idx, offset)
            }
    }

    if (artists.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().background(ListRowBackground),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "No artists", fontSize = 15.sp, color = TextSecondaryGrey)
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(ListRowBackground)
    ) {
        items(artists, key = { it.name }, contentType = { "artist" }) { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onArtistClick(item.name) }
                    .testTag("artist_row_${item.name}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.SongRowHeight)
                        .padding(horizontal = Dimens.HorizontalPadding),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SongArtwork(
                        artworkModel = item.artworkModel,
                        fallbackSeed = "artist|${item.name}",
                        contentDescription = "${item.name} artwork",
                        shape = RoundedCornerShape(8.dp),
                        crossfadeMs = 0,
                        requestSizePx = 144,
                        iconSize = 22.dp,
                        isDarkSurface = false,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            fontSize = Dimens.TitleTextSize,
                            color = TextPrimaryBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (item.songCount == 1) "1 song" else "${item.songCount} songs",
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
                    modifier = Modifier.padding(start = Dimens.HorizontalPadding + 48.dp + 12.dp)
                )
            }
        }
    }
}

@Composable
fun AlbumsTabContent(
    albums: List<GroupSummaryItem>,
    initialScroll: Pair<Int, Int> = 0 to 0,
    onScrollChanged: (Int, Int) -> Unit = { _, _ -> },
    onAlbumClick: (String) -> Unit
) {
    val listState = rememberLazyListState()
    var hasRestoredScroll by remember { mutableStateOf(false) }

    LaunchedEffect(albums.isNotEmpty()) {
        if (albums.isNotEmpty() && !hasRestoredScroll) {
            if (initialScroll.first > 0 || initialScroll.second > 0) {
                val target = initialScroll.first.coerceIn(0, (albums.size - 1).coerceAtLeast(0))
                listState.scrollToItem(target, initialScroll.second)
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
                onScrollChanged(idx, offset)
            }
    }

    if (albums.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().background(ListRowBackground),
            contentAlignment = Alignment.Center
        ) {
            Text(text = "No albums", fontSize = 15.sp, color = TextSecondaryGrey)
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(ListRowBackground)
    ) {
        items(albums, key = { it.name }, contentType = { "album" }) { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAlbumClick(item.name) }
                    .testTag("album_row_${item.name}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.SongRowHeight)
                        .padding(horizontal = Dimens.HorizontalPadding),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SongArtwork(
                        artworkModel = item.artworkModel,
                        fallbackSeed = "album|${item.name}",
                        contentDescription = "${item.name} artwork",
                        shape = RoundedCornerShape(8.dp),
                        crossfadeMs = 0,
                        requestSizePx = 144,
                        iconSize = 22.dp,
                        isDarkSurface = false,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            fontSize = Dimens.TitleTextSize,
                            color = TextPrimaryBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (item.songCount == 1) "1 song" else "${item.songCount} songs",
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
                    modifier = Modifier.padding(start = Dimens.HorizontalPadding + 48.dp + 12.dp)
                )
            }
        }
    }
}
