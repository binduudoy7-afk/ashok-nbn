package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.VolumeMute
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AccentPink
import com.example.util.LrcLine
import com.example.util.LrcParser

@Composable
fun LyricsPage(
    lyrics: List<LrcLine>,
    isLoadingLyrics: Boolean = false,
    currentPositionState: State<Long>,
    mediaVolume: Float,
    onVolumeChange: (Float) -> Unit,
    onSeekTo: (Long) -> Unit,
    onTapPage: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeIndex by remember(lyrics) {
        derivedStateOf {
            LrcParser.findActiveLineIndex(lyrics, currentPositionState.value)
        }
    }
    val listState = rememberLazyListState()
    var viewportHeightPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(activeIndex, lyrics.size, viewportHeightPx) {
        if (activeIndex >= 0 && lyrics.isNotEmpty()) {
            val centerOffset = if (viewportHeightPx > 0) -(viewportHeightPx * 0.34f).toInt() else 0
            listState.animateScrollToItem(index = activeIndex, scrollOffset = centerOffset)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapPage
            )
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // System media volume slider at top
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp, start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.VolumeMute,
                contentDescription = "Low volume",
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            ThinThumbSlider(
                value = mediaVolume,
                onValueChange = onVolumeChange,
                activeColor = Color.White.copy(alpha = 0.88f),
                inactiveColor = Color.White.copy(alpha = 0.28f),
                thumbColor = Color.White,
                thumbRadiusDp = 7.dp,
                trackStrokeDp = 2.dp,
                modifier = Modifier
                    .weight(1f)
                    .testTag("lyrics_volume_slider")
            )
            Spacer(modifier = Modifier.width(10.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = "High volume",
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp)
            )
        }

        if (lyrics.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("no_lyrics_container"),
                contentAlignment = Alignment.Center
            ) {
                if (isLoadingLyrics) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.8f),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Searching lyrics...",
                            fontSize = 14.sp,
                            color = Color.White.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Text(
                        text = "No lyrics",
                        fontSize = 17.sp,
                        color = Color.White.copy(alpha = 0.9f),
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val isSyncedList = lyrics.firstOrNull()?.isSynced == true
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { viewportHeightPx = it.height }
                    .testTag("lyrics_lazy_column"),
                contentPadding = PaddingValues(vertical = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                itemsIndexed(
                    items = lyrics,
                    key = { index, line -> "${index}_${line.timeMs}" },
                    contentType = { _, _ -> "lyric_line" }
                ) { index, line ->
                    val isActive = isSyncedList && index == activeIndex
                    val targetScale = when {
                        !isSyncedList -> 0.96f
                        isActive -> 1.18f
                        else -> 0.82f
                    }
                    val animatedScale by animateFloatAsState(
                        targetValue = targetScale,
                        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                        label = "lyric_scale"
                    )
                    val targetColor = when {
                        !isSyncedList -> Color.White.copy(alpha = 0.90f)
                        isActive -> Color.White
                        else -> Color.White.copy(alpha = 0.40f)
                    }
                    val animatedColor by animateColorAsState(
                        targetValue = targetColor,
                        animationSpec = tween(durationMillis = 240),
                        label = "lyric_color"
                    )

                    Text(
                        text = line.text,
                        fontSize = 22.sp,
                        fontWeight = when {
                            isActive -> FontWeight.Bold
                            !isSyncedList -> FontWeight.Medium
                            else -> FontWeight.Normal
                        },
                        color = animatedColor,
                        textAlign = TextAlign.Center,
                        lineHeight = 29.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = animatedScale
                                scaleY = animatedScale
                                transformOrigin = TransformOrigin.Center
                            }
                            .let { mod ->
                                if (line.isSynced && line.timeMs >= 0L) {
                                    mod.clickable { onSeekTo(line.timeMs) }
                                } else {
                                    mod
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun ThinThumbSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = AccentPink,
    inactiveColor: Color = Color.White.copy(alpha = 0.3f),
    thumbColor: Color = Color.White,
    thumbRadiusDp: Dp = 6.5.dp,
    trackStrokeDp: Dp = 2.dp,
    onValueChangeFinished: (() -> Unit)? = null
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val clamped = value.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .height(36.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val fraction = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                    onValueChange(fraction)
                    onValueChangeFinished?.invoke()
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = { onValueChangeFinished?.invoke() },
                    onDragCancel = { onValueChangeFinished?.invoke() }
                ) { change, _ ->
                    change.consume()
                    val fraction = (change.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
                    onValueChange(fraction)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val centerY = size.height / 2f
            val thumbRadius = thumbRadiusDp.toPx()
            val trackStart = thumbRadius
            val trackEnd = (size.width - thumbRadius).coerceAtLeast(trackStart)
            val usableWidth = trackEnd - trackStart
            val thumbX = trackStart + usableWidth * clamped
            val trackStroke = trackStrokeDp.toPx()

            drawLine(
                color = inactiveColor,
                start = Offset(trackStart, centerY),
                end = Offset(trackEnd, centerY),
                strokeWidth = trackStroke,
                cap = StrokeCap.Round
            )
            if (thumbX > trackStart) {
                drawLine(
                    color = activeColor,
                    start = Offset(trackStart, centerY),
                    end = Offset(thumbX, centerY),
                    strokeWidth = trackStroke,
                    cap = StrokeCap.Round
                )
            }
            drawCircle(
                color = thumbColor,
                radius = thumbRadius,
                center = Offset(thumbX, centerY)
            )
        }
    }
}
