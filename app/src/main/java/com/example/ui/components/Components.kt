package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SongEntity
import com.example.ui.theme.*
import com.example.util.SongArtwork
import com.example.util.SongArtworkHelper

@Composable
fun TopBar(
    title: String,
    onMenuClick: () -> Unit,
    onSearchClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth().background(TopBarBackground)) {
        Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.TopBarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onMenuClick,
                modifier = Modifier
                    .size(Dimens.MinTouchTarget)
                    .testTag("top_bar_menu_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Menu",
                    tint = TextPrimaryBlack
                )
            }
            Text(
                text = title,
                fontSize = Dimens.TopBarTitleSize,
                fontWeight = FontWeight.Bold,
                color = TextPrimaryBlack,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            IconButton(
                onClick = onSearchClick,
                modifier = Modifier
                    .size(Dimens.MinTouchTarget)
                    .testTag("top_bar_search_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = TextPrimaryBlack
                )
            }
        }
        HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
    }
}

@Composable
fun TabRow(
    tabs: List<String>,
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth().background(ListRowBackground)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.TabRowHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, title ->
                val selected = selectedTabIndex == index
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable { onTabSelected(index) }
                        .testTag("library_tab_${title.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        color = if (selected) AccentPink else TextSecondaryGrey,
                        maxLines = 1
                    )
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(AccentPink)
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = DividerLine, thickness = Dimens.HairlineThickness)
    }
}

@Composable
fun SectionHeader(
    letter: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(Dimens.SectionHeaderHeight)
            .background(SectionHeaderBg)
            .padding(horizontal = Dimens.HorizontalPadding),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = letter,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = TextSecondaryGrey
        )
    }
}

@Composable
fun SongRow(
    song: SongEntity,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    endPadding: Dp = Dimens.HorizontalPadding,
    isLoadingArtwork: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val artworkModel = remember(song.id, song.localArtworkPath, song.albumArtUri, song.artworkStatus) {
        SongArtworkHelper.effectiveArtworkModel(song)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ListRowBackground)
            .clickable(onClick = onClick)
            .testTag("song_row_${song.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.SongRowHeight)
                .padding(start = Dimens.HorizontalPadding, end = endPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongArtwork(
                artworkModel = artworkModel,
                fallbackSeed = "${song.title}|${song.artist}",
                contentDescription = "${song.title} album art",
                shape = RoundedCornerShape(8.dp),
                isResolving = isLoadingArtwork,
                crossfadeMs = 0,
                requestSizePx = 144,
                iconSize = 22.dp,
                isDarkSurface = false,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("song_row_artwork_${song.id}")
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = song.title,
                    fontSize = Dimens.TitleTextSize,
                    fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                    color = if (isCurrent) AccentPink else TextPrimaryBlack,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = song.artist,
                    fontSize = Dimens.SubtitleTextSize,
                    color = TextSecondaryGrey,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isCurrent) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = "Currently playing",
                    tint = AccentPink,
                    modifier = Modifier.size(18.dp)
                )
            }

            if (trailingContent != null) {
                Spacer(modifier = Modifier.width(4.dp))
                trailingContent()
            }
        }
        HorizontalDivider(
            color = DividerLine,
            thickness = Dimens.HairlineThickness,
            modifier = Modifier.padding(start = Dimens.HorizontalPadding + 48.dp + 12.dp)
        )
    }
}

@Composable
fun AlphabetIndexer(
    letters: List<String>,
    onLetterSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (letters.isEmpty()) return
    var containerHeightPx by remember { mutableIntStateOf(1) }
    var activeLetter by remember { mutableStateOf<String?>(null) }

    fun pickLetter(yOffset: Float, force: Boolean = false) {
        if (letters.isEmpty() || containerHeightPx <= 0) return
        val fraction = (yOffset / containerHeightPx.toFloat()).coerceIn(0f, 0.9999f)
        val index = (fraction * letters.size).toInt().coerceIn(0, letters.lastIndex)
        val letter = letters[index]
        if (force || activeLetter != letter) {
            activeLetter = letter
            onLetterSelected(letter)
        }
    }

    Box(
        modifier = modifier.fillMaxHeight(),
        contentAlignment = Alignment.CenterEnd
    ) {
        if (activeLetter != null) {
            Box(
                modifier = Modifier
                    .padding(end = 36.dp)
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(AccentPink.copy(alpha = 0.88f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = activeLetter ?: "",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        Column(
            modifier = Modifier
                .width(Dimens.AlphabetIndexerWidth)
                .padding(vertical = 12.dp)
                .onSizeChanged { containerHeightPx = it.height }
                .pointerInput(letters) {
                    detectTapGestures { offset ->
                        pickLetter(offset.y, force = true)
                        activeLetter = null
                    }
                }
                .pointerInput(letters) {
                    detectVerticalDragGestures(
                        onDragStart = { offset -> pickLetter(offset.y, force = true) },
                        onDragEnd = { activeLetter = null },
                        onDragCancel = { activeLetter = null },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            pickLetter(change.position.y)
                        }
                    )
                }
                .testTag("alphabet_indexer"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            letters.forEach { letter ->
                Text(
                    text = letter,
                    fontSize = 11.sp,
                    fontWeight = if (activeLetter == letter) FontWeight.Bold else FontWeight.Medium,
                    color = if (activeLetter == letter) AccentPink else TextSecondaryGrey,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 1.dp)
                )
            }
        }
    }
}

@Composable
fun MiniPlayer(
    currentSong: SongEntity?,
    isPlaying: Boolean,
    positionState: State<Long>,
    durationMs: Long,
    backgroundColor: Color,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onQueueClick: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (currentSong == null) return
    val artworkModel = remember(
        currentSong.id,
        currentSong.localArtworkPath,
        currentSong.albumArtUri,
        currentSong.artworkStatus
    ) {
        SongArtworkHelper.effectiveArtworkModel(currentSong)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(backgroundColor)
            .navigationBarsPadding()
            .clickable(onClick = onOpenNowPlaying)
            .testTag("mini_player")
    ) {
        // Draw-phase-only pink-red progress line along top edge (zero recomposition per tick)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.MiniPlayerProgressHeight)
        ) {
            drawRect(color = Color.White.copy(alpha = 0.22f))
            val total = durationMs.coerceAtLeast(currentSong.duration)
            val fraction = if (total > 0L) {
                (positionState.value.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            if (fraction > 0f) {
                drawRect(
                    color = AccentPink,
                    topLeft = Offset.Zero,
                    size = Size(size.width * fraction, size.height)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.MiniPlayerHeight)
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SongArtwork(
                artworkModel = artworkModel,
                fallbackSeed = "${currentSong.title}|${currentSong.artist}",
                contentDescription = "Album art",
                shape = CircleShape,
                crossfadeMs = 0,
                requestSizePx = 120,
                iconSize = 20.dp,
                isDarkSurface = true,
                modifier = Modifier.size(Dimens.MiniPlayerArtworkSize)
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = currentSong.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = currentSong.artist,
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onPlayPause,
                modifier = Modifier
                    .size(Dimens.MinTouchTarget)
                    .testTag("mini_player_play_pause")
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }

            IconButton(
                onClick = onNext,
                modifier = Modifier
                    .size(Dimens.MinTouchTarget)
                    .testTag("mini_player_next")
            ) {
                Icon(
                    imageVector = Icons.Default.FastForward,
                    contentDescription = "Next",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }

            IconButton(
                onClick = onQueueClick,
                modifier = Modifier
                    .size(Dimens.MinTouchTarget)
                    .testTag("mini_player_queue")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = "Queue",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
