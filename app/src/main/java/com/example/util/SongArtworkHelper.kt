package com.example.util

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import android.graphics.BitmapFactory
import com.example.data.ArtworkStatus
import com.example.data.SongEntity
import com.example.ui.theme.AccentPink
import java.io.File
import kotlin.math.abs

object SongArtworkHelper {
    fun effectiveArtworkModel(song: SongEntity?): Any? {
        if (song == null) return null
        val localPath = song.localArtworkPath
        if (!localPath.isNullOrBlank()) {
            val file = File(localPath)
            if (file.exists() && file.length() > 0L) {
                return file
            }
        }
        if (song.artworkStatus != ArtworkStatus.NOT_FOUND && !song.albumArtUri.isNullOrBlank()) {
            return song.albumArtUri
        }
        return null
    }

    fun readDimensions(path: String?): Pair<Int, Int> {
        if (path.isNullOrBlank()) return 0 to 0
        val file = File(path)
        if (!file.exists() || file.length() == 0L) return 0 to 0
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        return opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
    }

    fun formatResolutionLabel(path: String?, source: String?): String? {
        val (w, h) = readDimensions(path)
        val resText = if (w > 0 && h > 0) "${w}x${h} px" else null
        return listOfNotNull(resText, source?.takeIf { it.isNotBlank() }).joinToString(" • ").ifBlank { null }
    }

    fun bestGroupArtworkModel(songs: List<SongEntity>): Any? {
        for (song in songs) {
            val localPath = song.localArtworkPath
            if (!localPath.isNullOrBlank()) {
                val file = File(localPath)
                if (file.exists() && file.length() > 0L) {
                    return file
                }
            }
        }
        for (song in songs) {
            val model = effectiveArtworkModel(song)
            if (model != null) return model
        }
        return null
    }

    private val lightPalettes = listOf(
        Color(0xFFECEFF4) to Color(0xFFD8DEE9),
        Color(0xFFF3E8EE) to Color(0xFFE5D4DF),
        Color(0xFFE6EFF6) to Color(0xFFD0E1EE),
        Color(0xFFEAE8F4) to Color(0xFFD6D2EA),
        Color(0xFFEEECE4) to Color(0xFFE0DDD0),
        Color(0xFFE7F2EE) to Color(0xFFD1E5DE)
    )

    private val darkPalettes = listOf(
        Color(0xFF283644) to Color(0xFF1A242F),
        Color(0xFF342A3E) to Color(0xFF221A2B),
        Color(0xFF263B3A) to Color(0xFF172726),
        Color(0xFF3A2D2C) to Color(0xFF241B1A),
        Color(0xFF2B3246) to Color(0xFF1B2030),
        Color(0xFF2D343B) to Color(0xFF1D2227)
    )

    fun placeholderColors(seed: String, isDarkSurface: Boolean): Pair<Color, Color> {
        val palettes = if (isDarkSurface) darkPalettes else lightPalettes
        val idx = abs(seed.hashCode()) % palettes.size
        return palettes[idx]
    }
}

@Composable
fun SongArtwork(
    artworkModel: Any?,
    fallbackSeed: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    isResolving: Boolean = false,
    crossfadeMs: Int = 0,
    requestSizePx: Int = 256,
    iconSize: Dp = 22.dp,
    isDarkSurface: Boolean = false,
    elevation: Dp = 0.dp
) {
    val context = LocalContext.current
    val (c1, c2) = remember(fallbackSeed, isDarkSurface) {
        SongArtworkHelper.placeholderColors(fallbackSeed, isDarkSurface)
    }

    var loadState by remember(artworkModel) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    val containerModifier = if (elevation > 0.dp) {
        modifier
            .shadow(elevation = elevation, shape = shape, clip = false)
            .clip(shape)
    } else {
        modifier.clip(shape)
    }

    Box(
        modifier = containerModifier.background(Brush.linearGradient(listOf(c1, c2))),
        contentAlignment = Alignment.Center
    ) {
        if (artworkModel != null) {
            val request = remember(artworkModel, crossfadeMs, requestSizePx) {
                ImageRequest.Builder(context)
                    .data(artworkModel)
                    .apply {
                        if (requestSizePx > 0) size(requestSizePx)
                        if (crossfadeMs > 0) crossfade(crossfadeMs) else crossfade(false)
                    }
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onState = { loadState = it },
                modifier = Modifier.fillMaxSize()
            )
        }

        val showPlaceholder = artworkModel == null ||
            loadState is AsyncImagePainter.State.Error ||
            loadState is AsyncImagePainter.State.Loading ||
            loadState is AsyncImagePainter.State.Empty

        if (showPlaceholder) {
            val iconTint = if (isDarkSurface) {
                Color.White.copy(alpha = 0.40f)
            } else {
                Color(0xFF7D8590)
            }
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = if (artworkModel == null) contentDescription else null,
                tint = iconTint,
                modifier = Modifier
                    .size(iconSize)
                    .testTag("artwork_placeholder_icon")
            )
        }

        val showLoadingSpinner = isResolving &&
            (artworkModel == null || loadState is AsyncImagePainter.State.Error || loadState is AsyncImagePainter.State.Loading)
        if (showLoadingSpinner) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = AccentPink.copy(alpha = 0.75f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(if (iconSize >= 48.dp) 10.dp else 4.dp)
                    .size(if (iconSize >= 48.dp) 22.dp else 14.dp)
            )
        }
    }
}
