package com.example.metadata

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.example.data.ArtworkStatus
import com.example.data.SongEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

interface MetadataHttpClient {
    fun getString(url: String, headers: Map<String, String> = emptyMap()): String?
    fun getBytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray?
}

class DefaultMetadataHttpClient : MetadataHttpClient {
    companion object {
        private const val CONNECT_TIMEOUT_MS = 6000
        private const val READ_TIMEOUT_MS = 8000
        const val USER_AGENT = "iMusic-Android/1.0 (https://musicbrainz.org)"
    }

    override fun getString(url: String, headers: Map<String, String>): String? {
        val bytes = getBytes(url, headers) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    override fun getBytes(url: String, headers: Map<String, String>): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

data class ResolvedMetadataResult(
    val artist: String,
    val album: String,
    val localArtworkPath: String?,
    val artworkStatus: Int,
    val metadataSource: String?,
    val previousArtworkPath: String? = null,
    val previousMetadataSource: String? = null,
    val hdChecked: Boolean = true
)

internal data class ItunesCandidate(
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val durationMs: Long,
    val artworkUrls: List<String>,
    val score: Int
)

internal data class MusicBrainzCandidate(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val releaseIds: List<String>,
    val releaseGroupId: String?,
    val score: Int
)

class MusicMetadataService(
    private val context: Context,
    private val httpClient: MetadataHttpClient = DefaultMetadataHttpClient(),
    private val cacheRootDir: File = File(context.filesDir, "artwork_cache"),
    private val musicBrainzMinIntervalMs: Long = 1050L
) {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<ResolvedMetadataResult>>()
    private val negativeKeyCache = ConcurrentHashMap.newKeySet<String>()
    private val mbRateMutex = Mutex()
    private var lastMbCallAtMs = 0L

    private val bracketNoiseRegex = Regex(
        """[\[(][^\]\)]*(lyric|lyrics|lyr|audio|video|official|hd|4k|hq|mv|visualizer|explicit|clean|remaster|live|cover|karaoke|cc|sub|music)[^\]\)]*[\])]""",
        RegexOption.IGNORE_CASE
    )
    private val anyBracketsRegex = Regex("""[\[(][^\]\)]*[\])]""")
    private val featRegex = Regex("""\b(feat\.?|ft\.?|featuring|prod\.?\s*by)\b.*$""", RegexOption.IGNORE_CASE)
    private val lyricsSuffixRegex = Regex("""[\s\-|+•_]*(official\s*)?(lyric|lyrics)\s*(video|audio)?\s*$""", RegexOption.IGNORE_CASE)
    private val itunesResRegex = Regex("""\d+x\d+bb""")

    suspend fun resolveMetadataAndArtwork(
        song: SongEntity,
        forceRefresh: Boolean = false
    ): ResolvedMetadataResult = withContext(Dispatchers.IO) {
        // 1. Existing cached file or extracted local embedded/MediaStore artwork
        val existingCachedFile = song.localArtworkPath
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.exists() && it.length() > 0L }

        val localExtractedFile = if (existingCachedFile == null) {
            extractAndCacheLocalArtwork(song)
        } else {
            null
        }

        val currentArtFile = existingCachedFile ?: localExtractedFile
        val currentArtSource = when {
            existingCachedFile != null -> song.metadataSource ?: "Local"
            localExtractedFile != null -> "Local"
            else -> null
        }

        val hasMissingTags = isUnknownArtist(song.artist) || isUnknownAlbum(song.album)
        if (!forceRefresh && currentArtFile != null && !hasMissingTags) {
            if (song.hdChecked) {
                return@withContext ResolvedMetadataResult(
                    artist = song.artist,
                    album = song.album,
                    localArtworkPath = currentArtFile.absolutePath,
                    artworkStatus = if (song.artworkStatus == ArtworkStatus.PENDING) ArtworkStatus.FOUND_LOCAL else song.artworkStatus,
                    metadataSource = currentArtSource,
                    previousArtworkPath = song.previousArtworkPath,
                    previousMetadataSource = song.previousMetadataSource,
                    hdChecked = true
                )
            }
            val (w, h) = measureImageDimensions(currentArtFile)
            val minDim = minOf(w, h)
            val isAlreadyUltraHdSquare = minDim >= MAX_RES_SATISFIED_DIM &&
                abs(w - h) <= maxOf(w, h) * 0.15f
            if (isAlreadyUltraHdSquare) {
                return@withContext ResolvedMetadataResult(
                    artist = song.artist,
                    album = song.album,
                    localArtworkPath = currentArtFile.absolutePath,
                    artworkStatus = if (song.artworkStatus == ArtworkStatus.PENDING) ArtworkStatus.FOUND_LOCAL else song.artworkStatus,
                    metadataSource = currentArtSource,
                    previousArtworkPath = song.previousArtworkPath,
                    previousMetadataSource = song.previousMetadataSource,
                    hdChecked = true
                )
            }
        }

        // 2. Deduplicate concurrent or previously failed lookups by normalized key
        val dedupKey = buildSongLookupKey(song)
        if (!forceRefresh && negativeKeyCache.contains(dedupKey) && currentArtFile == null) {
            return@withContext ResolvedMetadataResult(
                artist = song.artist,
                album = song.album,
                localArtworkPath = null,
                artworkStatus = ArtworkStatus.NOT_FOUND,
                metadataSource = null,
                previousArtworkPath = song.previousArtworkPath,
                previousMetadataSource = song.previousMetadataSource,
                hdChecked = true
            )
        }

        val existingDeferred = if (!forceRefresh) inFlight[dedupKey] else null
        if (existingDeferred != null) {
            return@withContext existingDeferred.await()
        }

        val deferred = CompletableDeferred<ResolvedMetadataResult>()
        if (!forceRefresh) {
            val raceWinner = inFlight.putIfAbsent(dedupKey, deferred)
            if (raceWinner != null) {
                return@withContext raceWinner.await()
            }
        }

        try {
            val result = performLookupPipeline(
                song = song,
                currentArtFile = currentArtFile,
                currentArtSource = currentArtSource,
                existingPrevPath = song.previousArtworkPath,
                existingPrevSource = song.previousMetadataSource
            )
            if (result.artworkStatus == ArtworkStatus.NOT_FOUND) {
                negativeKeyCache.add(dedupKey)
            } else if (forceRefresh) {
                negativeKeyCache.remove(dedupKey)
            }
            deferred.complete(result)
            result
        } catch (_: Throwable) {
            val fallback = ResolvedMetadataResult(
                artist = song.artist,
                album = song.album,
                localArtworkPath = currentArtFile?.absolutePath,
                artworkStatus = if (currentArtFile != null) ArtworkStatus.FOUND_LOCAL else ArtworkStatus.NOT_FOUND,
                metadataSource = currentArtSource,
                previousArtworkPath = song.previousArtworkPath,
                previousMetadataSource = song.previousMetadataSource,
                hdChecked = true
            )
            deferred.complete(fallback)
            fallback
        } finally {
            if (!forceRefresh) {
                inFlight.remove(dedupKey)
            }
        }
    }

    private suspend fun performLookupPipeline(
        song: SongEntity,
        currentArtFile: File?,
        currentArtSource: String?,
        existingPrevPath: String?,
        existingPrevSource: String?
    ): ResolvedMetadataResult {
        var resolvedArtist = song.artist
        var resolvedAlbum = song.album
        var bestArtFile: File? = currentArtFile
        var bestArtPath: String? = currentArtFile?.absolutePath
        var status = if (currentArtFile != null) {
            if (song.artworkStatus == ArtworkStatus.PENDING) ArtworkStatus.FOUND_LOCAL else song.artworkStatus
        } else {
            ArtworkStatus.NOT_FOUND
        }
        var source: String? = currentArtSource
        var prevPath: String? = existingPrevPath
        var prevSource: String? = existingPrevSource

        val hypotheses = buildSearchHypotheses(song)

        // Check album-level disk cache before hitting network (upgrade only if higher resolution)
        if (!isUnknownAlbum(song.album) && !isUnknownArtist(song.artist)) {
            val albumCacheFile = cacheFileForKey("album:${normalize(song.artist)}|${normalize(song.album)}")
            if (albumCacheFile.exists() && albumCacheFile.length() > 128L &&
                albumCacheFile.absolutePath != bestArtPath &&
                isHigherQualityArtwork(bestArtFile, albumCacheFile)
            ) {
                if (bestArtFile != null) {
                    prevPath = bestArtFile.absolutePath
                    prevSource = source ?: "Original"
                }
                return ResolvedMetadataResult(
                    artist = song.artist,
                    album = song.album,
                    localArtworkPath = albumCacheFile.absolutePath,
                    artworkStatus = ArtworkStatus.FOUND_ONLINE,
                    metadataSource = "Cache",
                    previousArtworkPath = prevPath,
                    previousMetadataSource = prevSource,
                    hdChecked = true
                )
            }
        }

        // Step A: iTunes Search API (fast, free, up to 1400x1400bb / 1000x1000bb artwork + metadata)
        val itunesMatch = findBestItunesMatch(hypotheses, song)
        if (itunesMatch != null) {
            if (isUnknownArtist(resolvedArtist) && itunesMatch.artistName.isNotBlank()) {
                resolvedArtist = itunesMatch.artistName
            }
            if (isUnknownAlbum(resolvedAlbum) && itunesMatch.albumName.isNotBlank()) {
                resolvedAlbum = itunesMatch.albumName
            }
            val artCacheKey = buildArtCacheKey(resolvedArtist, resolvedAlbum, itunesMatch.trackName)
            val candidateFile = downloadAndCacheImage(itunesMatch.artworkUrls, artCacheKey)
            if (candidateFile != null && isHigherQualityArtwork(bestArtFile, candidateFile)) {
                if (bestArtFile != null && bestArtFile.absolutePath != candidateFile.absolutePath) {
                    prevPath = bestArtFile.absolutePath
                    prevSource = source ?: "Original"
                }
                bestArtFile = candidateFile
                bestArtPath = candidateFile.absolutePath
                status = ArtworkStatus.FOUND_ONLINE
                source = "iTunes"
            }
        }

        // Step B: MusicBrainz + Cover Art Archive if artwork is still missing, low-res, or tags are missing
        val needMoreMetadata = isUnknownArtist(resolvedArtist) || isUnknownAlbum(resolvedAlbum)
        val currentMinDim = bestArtFile?.let { minOf(measureImageDimensions(it).first, measureImageDimensions(it).second) } ?: 0
        if (bestArtPath == null || currentMinDim < 800 || needMoreMetadata) {
            val mbMatch = findBestMusicBrainzMatch(hypotheses, song)
            if (mbMatch != null) {
                if (isUnknownArtist(resolvedArtist) && mbMatch.artist.isNotBlank()) {
                    resolvedArtist = mbMatch.artist
                }
                if (isUnknownAlbum(resolvedAlbum) && !mbMatch.album.isNullOrBlank()) {
                    resolvedAlbum = mbMatch.album
                }

                // Step C: Cover Art Archive alternative artwork source (1200px / original front cover)
                val caaUrls = fetchCoverArtArchiveUrls(mbMatch.releaseIds, mbMatch.releaseGroupId)
                if (caaUrls.isNotEmpty()) {
                    val artCacheKey = buildArtCacheKey(resolvedArtist, resolvedAlbum, mbMatch.title)
                    val candidateFile = downloadAndCacheImage(caaUrls, artCacheKey)
                    if (candidateFile != null && isHigherQualityArtwork(bestArtFile, candidateFile)) {
                        if (bestArtFile != null && bestArtFile.absolutePath != candidateFile.absolutePath) {
                            prevPath = bestArtFile.absolutePath
                            prevSource = source ?: "Original"
                        }
                        bestArtFile = candidateFile
                        bestArtPath = candidateFile.absolutePath
                        status = ArtworkStatus.FOUND_ONLINE
                        source = "CoverArtArchive"
                    }
                }
            }
        }

        return ResolvedMetadataResult(
            artist = resolvedArtist,
            album = resolvedAlbum,
            localArtworkPath = bestArtPath,
            artworkStatus = status,
            metadataSource = source,
            previousArtworkPath = prevPath,
            previousMetadataSource = prevSource,
            hdChecked = true
        )
    }

    internal fun measureImageDimensions(file: File): Pair<Int, Int> {
        if (!file.exists() || file.length() == 0L) return 0 to 0
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        return opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
    }

    internal fun isHigherQualityArtwork(currentFile: File?, candidateFile: File): Boolean {
        if (!candidateFile.exists() || candidateFile.length() <= 128L) return false
        if (currentFile == null || !currentFile.exists() || currentFile.length() == 0L) return true
        if (currentFile.absolutePath == candidateFile.absolutePath) return false

        val (curW, curH) = measureImageDimensions(currentFile)
        val (candW, candH) = measureImageDimensions(candidateFile)

        if (candW > 0 && candH > 0) {
            if (curW <= 0 || curH <= 0) return true
            val curMin = minOf(curW, curH)
            val candMin = minOf(candW, candH)
            val curIsNonSquare = abs(curW - curH) > maxOf(curW, curH) * 0.22f
            val candIsSquare = abs(candW - candH) <= maxOf(candW, candH) * 0.15f
            if (curIsNonSquare && candIsSquare && candMin >= 600) {
                return true
            }
            if (candMin > curMin) {
                return true
            }
            if (candMin == curMin && (candW.toLong() * candH) > (curW.toLong() * curH)) {
                return true
            }
            return false
        }

        // Fallback for headerless mock bytes in isolated tests
        return (curW <= 0 || curH <= 0) && candidateFile.length() > currentFile.length()
    }

    private fun extractAndCacheLocalArtwork(song: SongEntity): File? {
        cacheRootDir.mkdirs()
        // 1. Try MediaStore albumart URI first
        if (!song.albumArtUri.isNullOrBlank()) {
            try {
                context.contentResolver.openInputStream(Uri.parse(song.albumArtUri))?.use { stream ->
                    val bytes = stream.readBytes()
                    if (bytes.size > 128) {
                        val file = cacheFileForKey("local_song:${song.id}")
                        file.writeBytes(bytes)
                        return file
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 2. Fallback to embedded ID3/MP4/FLAC picture inside the audio file
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(song.uriString))
            val pic = retriever.embeddedPicture
            if (pic != null && pic.size > 128) {
                val file = cacheFileForKey("local_song:${song.id}")
                file.writeBytes(pic)
                return file
            }
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }
        return null
    }

    internal data class SearchHypothesis(
        val title: String,
        val artist: String?,
        val album: String?
    )

    internal fun buildSearchHypotheses(song: SongEntity): List<SearchHypothesis> {
        val out = LinkedHashSet<SearchHypothesis>()
        val cleanArtistTag = song.artist.takeUnless { isUnknownArtist(it) }?.trim()
        val cleanAlbumTag = song.album.takeUnless { isUnknownAlbum(it) }?.trim()

        val rawCandidates = buildList {
            if (song.title.isNotBlank()) add(song.title)
            if (song.filePath.isNotBlank()) {
                val fileBase = File(song.filePath).nameWithoutExtension
                if (fileBase.isNotBlank() && !fileBase.equals(song.title, ignoreCase = true)) {
                    add(fileBase)
                }
            }
        }

        for (raw in rawCandidates) {
            val cleaned = cleanTitle(raw)
            if (cleaned.isBlank()) continue

            // Check "Part1 - Part2" pattern
            val dashParts = cleaned.split(Regex("""\s+[-–—]\s+""")).map { it.trim() }.filter { it.isNotEmpty() }
            if (dashParts.size >= 2) {
                val left = stripNoise(dashParts[0])
                val right = stripNoise(dashParts[1])
                if (left.isNotBlank() && right.isNotBlank()) {
                    // "Artist - Track"
                    out.add(SearchHypothesis(title = right, artist = left, album = cleanAlbumTag))
                    // "Track - Artist"
                    out.add(SearchHypothesis(title = left, artist = right, album = cleanAlbumTag))
                }
            }

            val stripped = stripNoise(cleaned)
            if (stripped.isNotBlank()) {
                out.add(SearchHypothesis(title = stripped, artist = cleanArtistTag, album = cleanAlbumTag))
                if (cleanArtistTag != null) {
                    // Also search without artist tag in case artist tag is a YouTube uploader name
                    out.add(SearchHypothesis(title = stripped, artist = null, album = cleanAlbumTag))
                }
            }
        }
        return out.toList()
    }

    private fun findBestItunesMatch(hypotheses: List<SearchHypothesis>, song: SongEntity): ItunesCandidate? {
        var bestOverall: ItunesCandidate? = null

        for (hyp in hypotheses.take(4)) {
            val term = listOfNotNull(hyp.title, hyp.artist).joinToString(" ").trim()
            if (term.length < 2) continue
            val url = "https://itunes.apple.com/search?term=${encode(term)}&media=music&entity=song&limit=10"
            val jsonStr = httpClient.getString(url) ?: continue
            val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: continue
            val results = root.optJSONArray("results") ?: continue

            for (i in 0 until results.length()) {
                val obj = results.optJSONObject(i) ?: continue
                val trackName = obj.optString("trackName", "").trim()
                val artistName = obj.optString("artistName", "").trim()
                val albumName = obj.optString("collectionName", "").trim()
                val durationMs = obj.optLong("trackTimeMillis", 0L)
                val art100 = obj.optString("artworkUrl100", "").trim()
                val art60 = obj.optString("artworkUrl60", "").trim()
                val baseArt = art100.ifBlank { art60 }
                if (trackName.isBlank() || baseArt.isBlank()) continue

                val score = scoreMatch(
                    queryTitle = hyp.title,
                    queryArtist = hyp.artist,
                    queryAlbum = hyp.album,
                    songDurationMs = song.duration,
                    candTitle = trackName,
                    candArtist = artistName,
                    candAlbum = albumName,
                    candDurationMs = durationMs
                )

                if (score >= MIN_CONFIDENT_SCORE) {
                    val highResUrls = buildItunesArtworkUrls(baseArt)
                    val candidate = ItunesCandidate(
                        trackName = trackName,
                        artistName = artistName,
                        albumName = albumName,
                        durationMs = durationMs,
                        artworkUrls = highResUrls,
                        score = score
                    )
                    if (bestOverall == null || candidate.score > bestOverall.score) {
                        bestOverall = candidate
                    }
                }
            }

            if (bestOverall != null && bestOverall.score >= 85) {
                return bestOverall
            }
        }
        return bestOverall
    }

    private suspend fun findBestMusicBrainzMatch(
        hypotheses: List<SearchHypothesis>,
        song: SongEntity
    ): MusicBrainzCandidate? {
        var bestOverall: MusicBrainzCandidate? = null

        for (hyp in hypotheses.take(2)) {
            val luceneQuery = buildString {
                append("recording:\"")
                append(hyp.title.replace("\"", ""))
                append("\"")
                if (!hyp.artist.isNullOrBlank()) {
                    append(" AND artist:\"")
                    append(hyp.artist.replace("\"", ""))
                    append("\"")
                }
            }
            val url = "https://musicbrainz.org/ws/2/recording/?query=${encode(luceneQuery)}&fmt=json&limit=8"

            mbRateMutex.withLock {
                val elapsed = System.currentTimeMillis() - lastMbCallAtMs
                if (lastMbCallAtMs > 0 && elapsed < musicBrainzMinIntervalMs) {
                    kotlinx.coroutines.delay(musicBrainzMinIntervalMs - elapsed)
                }
                lastMbCallAtMs = System.currentTimeMillis()
            }

            val jsonStr = httpClient.getString(
                url,
                headers = mapOf("Accept" to "application/json")
            ) ?: continue
            val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: continue
            val recordings = root.optJSONArray("recordings") ?: continue

            for (i in 0 until recordings.length()) {
                val rec = recordings.optJSONObject(i) ?: continue
                val title = rec.optString("title", "").trim()
                if (title.isBlank()) continue
                val lengthMs = rec.optLong("length", 0L)

                val artistCredit = rec.optJSONArray("artist-credit")
                val artistName = buildString {
                    if (artistCredit != null) {
                        for (a in 0 until artistCredit.length()) {
                            val item = artistCredit.optJSONObject(a) ?: continue
                            append(item.optString("name", ""))
                            append(item.optString("joinphrase", ""))
                        }
                    }
                }.trim()

                val releasesArr = rec.optJSONArray("releases")
                val releaseIds = mutableListOf<String>()
                var bestAlbumName: String? = null
                var firstReleaseGroupId: String? = null

                if (releasesArr != null) {
                    for (r in 0 until releasesArr.length()) {
                        val rel = releasesArr.optJSONObject(r) ?: continue
                        val relId = rel.optString("id", "").trim()
                        val relTitle = rel.optString("title", "").trim()
                        if (relId.isNotEmpty()) releaseIds.add(relId)
                        if (bestAlbumName == null && relTitle.isNotEmpty()) {
                            bestAlbumName = relTitle
                        }
                        if (firstReleaseGroupId == null) {
                            firstReleaseGroupId = rel.optJSONObject("release-group")?.optString("id", "")?.takeIf { it.isNotBlank() }
                        }
                    }
                }

                val score = scoreMatch(
                    queryTitle = hyp.title,
                    queryArtist = hyp.artist,
                    queryAlbum = hyp.album,
                    songDurationMs = song.duration,
                    candTitle = title,
                    candArtist = artistName,
                    candAlbum = bestAlbumName ?: "",
                    candDurationMs = lengthMs
                )

                if (score >= MIN_CONFIDENT_SCORE) {
                    val candidate = MusicBrainzCandidate(
                        title = title,
                        artist = artistName,
                        album = bestAlbumName,
                        durationMs = lengthMs,
                        releaseIds = releaseIds,
                        releaseGroupId = firstReleaseGroupId,
                        score = score
                    )
                    if (bestOverall == null || candidate.score > bestOverall.score) {
                        bestOverall = candidate
                    }
                }
            }

            if (bestOverall != null && bestOverall.score >= 85) {
                return bestOverall
            }
        }
        return bestOverall
    }

    private fun fetchCoverArtArchiveUrls(releaseIds: List<String>, releaseGroupId: String?): List<String> {
        val urls = LinkedHashSet<String>()
        for (mbid in releaseIds.take(3)) {
            val jsonStr = httpClient.getString("https://coverartarchive.org/release/$mbid")
            if (jsonStr != null) {
                extractCaaThumbnailUrls(jsonStr, urls)
                if (urls.isNotEmpty()) return urls.toList()
            }
        }
        if (!releaseGroupId.isNullOrBlank()) {
            val jsonStr = httpClient.getString("https://coverartarchive.org/release-group/$releaseGroupId")
            if (jsonStr != null) {
                extractCaaThumbnailUrls(jsonStr, urls)
            }
        }
        return urls.toList()
    }

    private fun extractCaaThumbnailUrls(jsonStr: String, out: MutableSet<String>) {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return
        val images = root.optJSONArray("images") ?: return
        var chosenObj: JSONObject? = null
        for (i in 0 until images.length()) {
            val img = images.optJSONObject(i) ?: continue
            if (img.optBoolean("front", false)) {
                chosenObj = img
                break
            }
            if (chosenObj == null) chosenObj = img
        }
        if (chosenObj == null) return

        val thumbs = chosenObj.optJSONObject("thumbnails")
        if (thumbs != null) {
            listOf("1200", "large", "500", "small", "250").forEach { key ->
                val url = thumbs.optString(key, "").trim()
                if (url.isNotEmpty()) out.add(forceHttps(url))
            }
        }
        val original = chosenObj.optString("image", "").trim()
        if (original.isNotEmpty()) out.add(forceHttps(original))
    }

    private fun forceHttps(url: String): String =
        if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    internal fun buildItunesArtworkUrls(artworkUrl100: String): List<String> {
        val urls = LinkedHashSet<String>()
        if (itunesResRegex.containsMatchIn(artworkUrl100)) {
            urls.add(itunesResRegex.replace(artworkUrl100, "1400x1400bb"))
            urls.add(itunesResRegex.replace(artworkUrl100, "1000x1000bb"))
            urls.add(itunesResRegex.replace(artworkUrl100, "600x600bb"))
        }
        urls.add(artworkUrl100)
        return urls.toList()
    }

    internal fun scoreMatch(
        queryTitle: String,
        queryArtist: String?,
        queryAlbum: String?,
        songDurationMs: Long,
        candTitle: String,
        candArtist: String,
        candAlbum: String,
        candDurationMs: Long
    ): Int {
        val qTitleNorm = normalize(queryTitle)
        val cTitleNorm = normalize(candTitle)
        if (qTitleNorm.isEmpty() || cTitleNorm.isEmpty()) return 0

        val titleRatio = tokenSimilarity(qTitleNorm, cTitleNorm)
        if (titleRatio < 0.34f && !cTitleNorm.contains(qTitleNorm) && !qTitleNorm.contains(cTitleNorm)) {
            return 0 // Title doesn't match closely enough -> reject early
        }

        var score = (titleRatio * 60f).toInt()
        if (qTitleNorm == cTitleNorm) {
            score += 20
        } else if (cTitleNorm.contains(qTitleNorm) || qTitleNorm.contains(cTitleNorm)) {
            score += 10
        }

        if (!queryArtist.isNullOrBlank() && candArtist.isNotBlank()) {
            val qArtNorm = normalize(queryArtist)
            val cArtNorm = normalize(candArtist)
            val artRatio = tokenSimilarity(qArtNorm, cArtNorm)
            score += when {
                qArtNorm == cArtNorm -> 35
                cArtNorm.contains(qArtNorm) || qArtNorm.contains(cArtNorm) -> 28
                artRatio >= 0.5f -> (artRatio * 30f).toInt()
                else -> -25 // Artist mismatch penalty avoids picking wrong covers
            }
        }

        if (!queryAlbum.isNullOrBlank() && candAlbum.isNotBlank()) {
            val qAlbNorm = normalize(queryAlbum)
            val cAlbNorm = normalize(candAlbum)
            val albRatio = tokenSimilarity(qAlbNorm, cAlbNorm)
            score += when {
                qAlbNorm == cAlbNorm -> 20
                cAlbNorm.contains(qAlbNorm) || qAlbNorm.contains(cAlbNorm) -> 12
                albRatio >= 0.5f -> 8
                else -> -8
            }
        }

        if (songDurationMs > 0L && candDurationMs > 0L) {
            val diffMs = abs(songDurationMs - candDurationMs)
            score += when {
                diffMs <= 4_000L -> 15
                diffMs <= 12_000L -> 8
                diffMs > 60_000L -> -20
                else -> 0
            }
        }

        return score
    }

    private fun downloadAndCacheImage(urls: List<String>, artCacheKey: String): File? {
        cacheRootDir.mkdirs()
        val destFile = cacheFileForKey(artCacheKey)
        if (destFile.exists() && destFile.length() > 128L) {
            return destFile
        }

        for (url in urls) {
            val bytes = httpClient.getBytes(url)
            if (bytes != null && bytes.size > 128) {
                val tmp = File(cacheRootDir, "${destFile.name}.tmp")
                tmp.writeBytes(bytes)
                if (tmp.renameTo(destFile)) {
                    return destFile
                }
                destFile.writeBytes(bytes)
                tmp.delete()
                return destFile
            }
        }
        return null
    }

    private fun buildSongLookupKey(song: SongEntity): String {
        val t = normalize(cleanTitle(song.title))
        val a = if (isUnknownArtist(song.artist)) "" else normalize(song.artist)
        val al = if (isUnknownAlbum(song.album)) "" else normalize(song.album)
        return "$t|$a|$al"
    }

    private fun buildArtCacheKey(artist: String, album: String, track: String): String {
        return if (!isUnknownAlbum(album) && !isUnknownArtist(artist)) {
            "album:${normalize(artist)}|${normalize(album)}"
        } else {
            "track:${normalize(artist)}|${normalize(track)}"
        }
    }

    private fun cacheFileForKey(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val hex = digest.take(16).joinToString("") { "%02x".format(it) }
        return File(cacheRootDir, "$hex.jpg")
    }

    internal fun cleanTitle(raw: String): String {
        var s = raw.trim()
        s = bracketNoiseRegex.replace(s, " ")
        s = lyricsSuffixRegex.replace(s, "")
        s = s.replace('_', ' ')
        return s.replace(Regex("""\s+"""), " ").trim('-', '|', '+', ' ')
    }

    internal fun stripNoise(raw: String): String {
        var s = cleanTitle(raw)
        s = anyBracketsRegex.replace(s, " ")
        s = featRegex.replace(s, " ")
        s = lyricsSuffixRegex.replace(s, "")
        return s.replace(Regex("""\s+"""), " ").trim('-', '|', '+', ' ')
    }

    private fun normalize(input: String): String {
        return stripNoise(input)
            .lowercase()
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun tokenSimilarity(a: String, b: String): Float {
        val tokensA = a.split(" ").filter { it.isNotEmpty() }.toSet()
        val tokensB = b.split(" ").filter { it.isNotEmpty() }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
        val intersection = tokensA.intersect(tokensB).size.toFloat()
        val union = tokensA.union(tokensB).size.toFloat()
        return if (union > 0f) intersection / union else 0f
    }

    private fun isUnknownArtist(artist: String): Boolean =
        artist.isBlank() || artist.equals("Unknown Artist", ignoreCase = true) || artist.equals("<unknown>", ignoreCase = true)

    private fun isUnknownAlbum(album: String): Boolean =
        album.isBlank() || album.equals("Unknown Album", ignoreCase = true) || album.equals("<unknown>", ignoreCase = true)

    private fun encode(v: String): String = URLEncoder.encode(v, "UTF-8")

    companion object {
        private const val MIN_CONFIDENT_SCORE = 45
        private const val MAX_RES_SATISFIED_DIM = 1400
    }
}
