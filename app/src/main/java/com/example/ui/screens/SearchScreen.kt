package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.SectionHeader
import com.example.ui.components.SongRow
import com.example.ui.theme.*
import com.example.util.SongArtwork
import com.example.util.SongArtworkHelper
import com.example.viewmodel.MusicViewModel

@Composable
fun SearchScreen(
    viewModel: MusicViewModel,
    onOpenGroup: (GroupDestination) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    var query by remember { mutableStateOf(viewModel.persistedUiState.searchQuery) }
    val allSongs by viewModel.allSongs.collectAsState()
    val currentSong by viewModel.currentSong.collectAsState()
    val loadingArtworkIds by viewModel.loadingArtworkIds.collectAsState()

    val trimmed = query.trim()
    val matchedSongs = remember(allSongs, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else allSongs.filter {
            it.title.contains(trimmed, ignoreCase = true) ||
                it.artist.contains(trimmed, ignoreCase = true) ||
                it.album.contains(trimmed, ignoreCase = true)
        }
    }
    val matchedArtists = remember(allSongs, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else allSongs
            .groupBy { it.artist }
            .entries
            .filter { it.key.contains(trimmed, ignoreCase = true) }
            .sortedBy { it.key.lowercase() }
    }
    val matchedAlbums = remember(allSongs, trimmed) {
        if (trimmed.isEmpty()) emptyList()
        else allSongs
            .groupBy { it.album }
            .entries
            .filter { it.key.contains(trimmed, ignoreCase = true) }
            .sortedBy { it.key.lowercase() }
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
                        .testTag("search_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimaryBlack
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search songs, artists, albums",
                            fontSize = 16.sp,
                            color = TextSecondaryGrey
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            viewModel.setSearchQuery(it)
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 16.sp,
                            color = TextPrimaryBlack
                        ),
                        cursorBrush = SolidColor(AccentPink),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_input_field")
                    )
                }

                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            query = ""
                            viewModel.setSearchQuery("")
                        },
                        modifier = Modifier
                            .size(Dimens.MinTouchTarget)
                            .testTag("search_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Clear search",
                            tint = TextSecondaryGrey
                        )
                    }
                }
            }
            HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            if (trimmed.isEmpty()) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxSize()
                        .background(ListRowBackground),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = TextSecondaryGrey.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Search local music library",
                            fontSize = 15.sp,
                            color = TextSecondaryGrey
                        )
                    }
                }
            } else if (matchedSongs.isEmpty() && matchedArtists.isEmpty() && matchedAlbums.isEmpty()) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxSize()
                        .background(ListRowBackground),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No matching results",
                        fontSize = 15.sp,
                        color = TextSecondaryGrey
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxSize()
                        .background(ListRowBackground)
                ) {
                    if (matchedSongs.isNotEmpty()) {
                        item { SectionHeader(letter = "Songs (${matchedSongs.size})") }
                        items(matchedSongs, key = { "song_${it.id}" }) { song ->
                            SongRow(
                                song = song,
                                isCurrent = currentSong?.id == song.id,
                                isLoadingArtwork = loadingArtworkIds.contains(song.id),
                                onClick = { viewModel.playSong(song, matchedSongs) }
                            )
                        }
                    }

                    if (matchedArtists.isNotEmpty()) {
                        item { SectionHeader(letter = "Artists (${matchedArtists.size})") }
                        items(matchedArtists, key = { "artist_${it.key}" }) { (artist, artistSongs) ->
                            GroupSearchRow(
                                title = artist,
                                subtitle = if (artistSongs.size == 1) "1 song" else "${artistSongs.size} songs",
                                artworkModel = SongArtworkHelper.bestGroupArtworkModel(artistSongs),
                                fallbackSeed = "artist|$artist",
                                onClick = { onOpenGroup(GroupDestination.ArtistSongs(artist)) }
                            )
                        }
                    }

                    if (matchedAlbums.isNotEmpty()) {
                        item { SectionHeader(letter = "Albums (${matchedAlbums.size})") }
                        items(matchedAlbums, key = { "album_${it.key}" }) { (album, albumSongs) ->
                            GroupSearchRow(
                                title = album,
                                subtitle = if (albumSongs.size == 1) "1 song" else "${albumSongs.size} songs",
                                artworkModel = SongArtworkHelper.bestGroupArtworkModel(albumSongs),
                                fallbackSeed = "album|$album",
                                onClick = { onOpenGroup(GroupDestination.AlbumSongs(album)) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupSearchRow(
    title: String,
    subtitle: String,
    artworkModel: Any?,
    fallbackSeed: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(ListRowBackground)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.SongRowHeight)
                .padding(horizontal = Dimens.HorizontalPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongArtwork(
                artworkModel = artworkModel,
                fallbackSeed = fallbackSeed,
                contentDescription = "$title artwork",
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
                    text = title,
                    fontSize = Dimens.TitleTextSize,
                    color = TextPrimaryBlack,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = Dimens.SubtitleTextSize,
                    color = TextSecondaryGrey,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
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
