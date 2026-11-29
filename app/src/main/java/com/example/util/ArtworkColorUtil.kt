package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.example.data.SongEntity
import com.example.ui.theme.MiniPlayerBackground
import com.example.ui.theme.NowPlayingBgBottom
import com.example.ui.theme.NowPlayingBgTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Immutable
data class SongThemeColors(
    val miniPlayerColor: Color,
    val backgroundTop: Color,
    val backgroundMiddle: Color,
    val backgroundBottom: Color
)

object ArtworkColorUtil {
    fun defaultTheme(): SongThemeColors = SongThemeColors(
        miniPlayerColor = MiniPlayerBackground,
        backgroundTop = NowPlayingBgTop,
        backgroundMiddle = Color(0xFF1A2732),
        backgroundBottom = NowPlayingBgBottom
    )

    private val FALLBACK_MOOD_HUES = floatArrayOf(
        204f, // Deep ocean blue
        340f, // Warm crimson-rose
        265f, // Midnight violet
        168f, // Deep emerald teal
        25f,  // Dark amber bronze
        225f  // Indigo night
    )

    private val themeMemoryCache = java.util.concurrent.ConcurrentHashMap<String, SongThemeColors>()

    suspend fun extractSongTheme(context: Context, song: SongEntity): SongThemeColors {
        val cacheKey = "${song.id}|${song.localArtworkPath.orEmpty()}|${song.albumArtUri.orEmpty()}"
        themeMemoryCache[cacheKey]?.let { return it }

        val computed = withContext(Dispatchers.IO) {
            val bitmap = decodeArtworkBitmap(context, song.localArtworkPath, song.albumArtUri, song.uriString)
            if (bitmap != null) {
                try {
                    return@withContext deriveThemeFromBitmap(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }
            deriveDeterministicTheme(song)
        }
        themeMemoryCache[cacheKey] = computed
        return computed
    }

    private fun decodeArtworkBitmap(
        context: Context,
        localArtworkPath: String?,
        albumArtUri: String?,
        songUriString: String
    ): Bitmap? {
        val options = BitmapFactory.Options().apply { inSampleSize = 8 }
        if (!localArtworkPath.isNullOrBlank()) {
            try {
                val file = java.io.File(localArtworkPath)
                if (file.exists() && file.length() > 0L) {
                    BitmapFactory.decodeFile(file.absolutePath, options)?.let { return it }
                }
            } catch (_: Exception) {
            }
        }

        if (!albumArtUri.isNullOrBlank()) {
            try {
                context.contentResolver.openInputStream(Uri.parse(albumArtUri))?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, options)?.let { return it }
                }
            } catch (_: Exception) {
            }
        }

        // Fallback: embedded cover art from the audio file itself (works reliably on Android 11-14+)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(songUriString))
            val pic = retriever.embeddedPicture
            if (pic != null && pic.isNotEmpty()) {
                BitmapFactory.decodeByteArray(pic, 0, pic.size, options)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun deriveThemeFromBitmap(bitmap: Bitmap): SongThemeColors {
        val bucketWeight = FloatArray(12)
        val bucketHueSum = FloatArray(12)
        val bucketSatSum = FloatArray(12)
        var totalPixels = 0
        var colorfulWeightSum = 0f

        val hsl = FloatArray(3)
        val stepX = (bitmap.width / 12).coerceAtLeast(1)
        val stepY = (bitmap.height / 12).coerceAtLeast(1)

        for (y in 0 until bitmap.height step stepY) {
            for (x in 0 until bitmap.width step stepX) {
                val pixel = bitmap.getPixel(x, y)
                ColorUtils.colorToHSL(pixel, hsl)
                val hue = hsl[0]
                val sat = hsl[1]
                val light = hsl[2]
                totalPixels++

                // Skip near-black and near-white pixels when looking for vibrant theme color
                if (light in 0.08f..0.90f && sat >= 0.12f) {
                    val bucket = ((hue / 30f).toInt()).coerceIn(0, 11)
                    // Favor rich, saturated mid-tone pixels
                    val midLightWeight = 1f - abs(light - 0.48f)
                    val w = (0.3f + sat * 1.8f) * midLightWeight.coerceAtLeast(0.25f)
                    bucketWeight[bucket] += w
                    bucketHueSum[bucket] += hue * w
                    bucketSatSum[bucket] += sat * w
                    colorfulWeightSum += w
                }
            }
        }

        if (totalPixels == 0 || colorfulWeightSum <= 0.1f) {
            // Monochrome / B&W cover art -> sleek dark charcoal gradient
            return SongThemeColors(
                miniPlayerColor = Color(0xFF3A444D),
                backgroundTop = Color(0xFF282E34),
                backgroundMiddle = Color(0xFF1D2227),
                backgroundBottom = Color(0xFF121518)
            )
        }

        val primaryBucket = bucketWeight.indices.maxByOrNull { bucketWeight[it] } ?: 0
        val primaryHue = bucketHueSum[primaryBucket] / bucketWeight[primaryBucket].coerceAtLeast(0.001f)
        val primarySat = (bucketSatSum[primaryBucket] / bucketWeight[primaryBucket].coerceAtLeast(0.001f))
            .coerceIn(0.32f, 0.72f)

        // Pick a complementary/secondary hue bucket at least 2 buckets away if reasonably present
        val secondaryBucket = bucketWeight.indices
            .filter { bucket ->
                val dist = minOf(abs(bucket - primaryBucket), 12 - abs(bucket - primaryBucket))
                dist >= 2 && bucketWeight[bucket] > bucketWeight[primaryBucket] * 0.25f
            }
            .maxByOrNull { bucketWeight[it] }

        val secondaryHue = if (secondaryBucket != null) {
            bucketHueSum[secondaryBucket] / bucketWeight[secondaryBucket].coerceAtLeast(0.001f)
        } else {
            (primaryHue + 22f) % 360f
        }
        val secondarySat = if (secondaryBucket != null) {
            (bucketSatSum[secondaryBucket] / bucketWeight[secondaryBucket].coerceAtLeast(0.001f))
                .coerceIn(0.26f, 0.60f)
        } else {
            (primarySat * 0.85f).coerceIn(0.24f, 0.58f)
        }

        val miniColor = Color(ColorUtils.HSLToColor(floatArrayOf(primaryHue, primarySat.coerceIn(0.35f, 0.65f), 0.31f)))
        val topColor = Color(ColorUtils.HSLToColor(floatArrayOf(primaryHue, primarySat, 0.22f)))
        val midHue = lerpHue(primaryHue, secondaryHue, 0.45f)
        val midColor = Color(ColorUtils.HSLToColor(floatArrayOf(midHue, ((primarySat + secondarySat) / 2f), 0.15f)))
        val bottomColor = Color(ColorUtils.HSLToColor(floatArrayOf(secondaryHue, secondarySat, 0.10f)))

        return SongThemeColors(
            miniPlayerColor = miniColor,
            backgroundTop = topColor,
            backgroundMiddle = midColor,
            backgroundBottom = bottomColor
        )
    }

    private fun deriveDeterministicTheme(song: SongEntity): SongThemeColors {
        val hash = abs((song.title + "|" + song.artist).hashCode())
        val baseHue = FALLBACK_MOOD_HUES[hash % FALLBACK_MOOD_HUES.size]
        val secondHue = (baseHue + 24f) % 360f
        return SongThemeColors(
            miniPlayerColor = Color(ColorUtils.HSLToColor(floatArrayOf(baseHue, 0.46f, 0.31f))),
            backgroundTop = Color(ColorUtils.HSLToColor(floatArrayOf(baseHue, 0.42f, 0.22f))),
            backgroundMiddle = Color(ColorUtils.HSLToColor(floatArrayOf((baseHue + 12f) % 360f, 0.38f, 0.15f))),
            backgroundBottom = Color(ColorUtils.HSLToColor(floatArrayOf(secondHue, 0.34f, 0.10f)))
        )
    }

    private fun lerpHue(h1: Float, h2: Float, t: Float): Float {
        var diff = h2 - h1
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return ((h1 + diff * t) + 360f) % 360f
    }
}
