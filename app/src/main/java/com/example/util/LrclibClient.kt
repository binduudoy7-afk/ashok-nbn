package com.example.util

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

data class LrclibTrack(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val durationSec: Double,
    val instrumental: Boolean,
    val plainLyrics: String?,
    val syncedLyrics: String?
) {
    val bestLyricsText: String?
        get() = syncedLyrics?.takeIf { it.isNotBlank() } ?: plainLyrics?.takeIf { it.isNotBlank() }
}

object LrclibClient {
    private const val BASE_URL = "https://lrclib.net/api"
    private const val USER_AGENT = "iMusic-Android/1.0 (https://lrclib.net)"
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 8000

    private val BRACKET_NOISE_REGEX = Regex(
        """[\[(][^\]\)]*(lyric|lyrics|lyr|audio|video|official|hd|4k|hq|mv|visualizer|explicit|clean|remaster|live|cover|karaoke|cc|sub|music)[^\]\)]*[\])]""",
        RegexOption.IGNORE_CASE
    )
    private val ANY_BRACKETS_REGEX = Regex("""[\[(][^\]\)]*[\])]""")
    private val FEAT_TAIL_REGEX = Regex("""\b(feat\.?|ft\.?|featuring|prod\.?\s*by)\b.*$""", RegexOption.IGNORE_CASE)
    private val LYRICS_WORD_SUFFIX_REGEX = Regex("""[\s\-|+•_]*(official\s*)?(lyric|lyrics)\s*(video|audio)?\s*$""", RegexOption.IGNORE_CASE)
    private val FILE_EXT_REGEX = Regex("""\.(mp3|flac|m4a|wav|ogg|opus|aac|wma)$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    fun fetchLyricsWithFallback(
        rawTitle: String,
        rawArtist: String,
        rawAlbum: String,
        durationMs: Long,
        filePath: String
    ): LrclibTrack? {
        val durationSec = (durationMs / 1000L).toInt().coerceAtLeast(0)
        val fileBaseName = if (filePath.isNotBlank()) File(filePath).nameWithoutExtension else ""

        val cleanArtist = sanitizeArtist(rawArtist)
        val cleanAlbum = sanitizeAlbum(rawAlbum)

        // Build candidate title strings (from song tag and filename if different)
        val rawTitles = buildList {
            if (rawTitle.isNotBlank()) add(rawTitle)
            if (fileBaseName.isNotBlank() && !fileBaseName.equals(rawTitle, ignoreCase = true)) {
                add(fileBaseName)
            }
        }

        // 1. Try exact /api/get when artist is known and title is cleaned
        for (candidateRaw in rawTitles) {
            val cleaned = cleanTitleBasic(candidateRaw)
            if (cleaned.isBlank()) continue
            if (cleanArtist != null) {
                getExact(cleaned, cleanArtist, cleanAlbum, durationSec)?.let { return it }
            }
        }

        // 2. Try splitting "PartA - PartB" titles (very common in downloaded music like "Artist - Song" or "Song - Artist")
        for (candidateRaw in rawTitles) {
            val cleaned = cleanTitleBasic(candidateRaw)
            val parts = splitByDash(cleaned)
            if (parts.size >= 2) {
                val first = stripAllBracketsAndNoise(parts[0])
                val second = stripAllBracketsAndNoise(parts[1])
                if (first.isNotBlank() && second.isNotBlank()) {
                    // Try second as track, first as artist (e.g. "Shawn Mendes - Memories")
                    getExact(second, first, null, durationSec)?.let { return it }
                    searchAndPickBest(trackName = second, artistName = first, targetDurationSec = durationSec, refTitle = second, refArtist = first)?.let { return it }

                    // Try first as track, second as artist (e.g. "Supermarket Flowers - Ed Sheeran")
                    getExact(first, second, null, durationSec)?.let { return it }
                    searchAndPickBest(trackName = first, artistName = second, targetDurationSec = durationSec, refTitle = first, refArtist = second)?.let { return it }

                    // Combined free-text query
                    searchAndPickBest(query = "$first $second", targetDurationSec = durationSec, refTitle = cleaned, refArtist = cleanArtist)?.let { return it }
                }
            }
        }

        // 3. Search cleaned title (with and without artist, in case artist is a YouTube uploader name like "Vincent Gap")
        for (candidateRaw in rawTitles) {
            val cleaned = cleanTitleBasic(candidateRaw)
            if (cleaned.isBlank()) continue
            if (cleanArtist != null) {
                searchAndPickBest(query = "$cleaned $cleanArtist", targetDurationSec = durationSec, refTitle = cleaned, refArtist = cleanArtist)?.let { return it }
            }
            searchAndPickBest(query = cleaned, targetDurationSec = durationSec, refTitle = cleaned, refArtist = cleanArtist)?.let { return it }
        }

        // 4. Progressive reduction of the song name when exact/full title didn't match
        val triedQueries = HashSet<String>()
        for (candidateRaw in rawTitles) {
            val reducedQueries = generateReducedQueries(candidateRaw)
            for (q in reducedQueries) {
                val key = q.lowercase()
                if (!triedQueries.add(key)) continue
                searchAndPickBest(
                    query = q,
                    targetDurationSec = durationSec,
                    refTitle = stripAllBracketsAndNoise(candidateRaw),
                    refArtist = cleanArtist
                )?.let { return it }
            }
        }

        return null
    }

    internal fun cleanTitleBasic(raw: String): String {
        var s = raw.trim()
        s = FILE_EXT_REGEX.replace(s, "")
        s = BRACKET_NOISE_REGEX.replace(s, " ")
        s = LYRICS_WORD_SUFFIX_REGEX.replace(s, "")
        s = s.replace('_', ' ')
        s = MULTI_SPACE_REGEX.replace(s, " ").trim()
        s = s.trim('-', '|', '+', ' ')
        return s
    }

    internal fun stripAllBracketsAndNoise(raw: String): String {
        var s = cleanTitleBasic(raw)
        s = ANY_BRACKETS_REGEX.replace(s, " ")
        s = FEAT_TAIL_REGEX.replace(s, " ")
        s = LYRICS_WORD_SUFFIX_REGEX.replace(s, "")
        s = MULTI_SPACE_REGEX.replace(s, " ").trim()
        s = s.trim('-', '|', '+', ' ')
        return s
    }

    internal fun generateReducedQueries(rawTitle: String): List<String> {
        val queries = LinkedHashSet<String>()
        val noBrackets = stripAllBracketsAndNoise(rawTitle)
        if (noBrackets.isNotBlank()) queries.add(noBrackets)

        // Split on '-', '|', '/' and test segments individually
        val segments = noBrackets.split(Regex("""\s+[-|/]\s+"""))
            .map { it.trim() }
            .filter { it.length >= 2 }
        segments.forEach { seg ->
            queries.add(seg)
        }

        // Clean punctuation
        val alphaNum = noBrackets.replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .let { MULTI_SPACE_REGEX.replace(it, " ").trim() }
        if (alphaNum.isNotBlank()) queries.add(alphaNum)

        // Word-by-word progressive reduction from right (keeping at least 2 words, or 1 if short)
        val basesToReduce = (listOf(alphaNum) + segments.map {
            MULTI_SPACE_REGEX.replace(it.replace(Regex("""[^\p{L}\p{N}\s]"""), " "), " ").trim()
        }).distinct()

        for (base in basesToReduce) {
            val words = base.split(" ").filter { it.isNotBlank() }
            if (words.size >= 3) {
                for (len in (words.size - 1) downTo 2) {
                    queries.add(words.take(len).joinToString(" "))
                }
                // Also try trailing 2-3 words (e.g. if uploader put prefix at start)
                if (words.size >= 4) {
                    queries.add(words.takeLast(3).joinToString(" "))
                }
                queries.add(words.takeLast(2).joinToString(" "))
            } else if (words.size == 2) {
                // If 2 words failed, try the longer single word (>= 4 chars)
                words.filter { it.length >= 4 }.forEach { queries.add(it) }
            }
        }

        return queries.filter { it.length >= 2 }.toList()
    }

    private fun splitByDash(text: String): List<String> {
        return text.split(Regex("""\s+[-–—]\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun sanitizeArtist(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("Unknown Artist", ignoreCase = true) || trimmed.equals("<unknown>", ignoreCase = true)) {
            return null
        }
        return trimmed
    }

    private fun sanitizeAlbum(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("Unknown Album", ignoreCase = true) || trimmed.equals("<unknown>", ignoreCase = true)) {
            return null
        }
        return trimmed
    }

    private fun getExact(
        trackName: String,
        artistName: String,
        albumName: String?,
        durationSec: Int
    ): LrclibTrack? {
        val params = buildList {
            add("track_name=${encode(trackName)}")
            add("artist_name=${encode(artistName)}")
            if (!albumName.isNullOrBlank()) add("album_name=${encode(albumName)}")
            if (durationSec > 0) add("duration=$durationSec")
        }.joinToString("&")

        val body = httpGet("$BASE_URL/get?$params") ?: return null
        val track = parseTrackJson(JSONObject(body))
        return if (track?.bestLyricsText != null && !track.instrumental) track else null
    }

    private fun searchAndPickBest(
        query: String? = null,
        trackName: String? = null,
        artistName: String? = null,
        targetDurationSec: Int,
        refTitle: String,
        refArtist: String?
    ): LrclibTrack? {
        val params = buildList {
            if (!query.isNullOrBlank()) add("q=${encode(query)}")
            if (!trackName.isNullOrBlank()) add("track_name=${encode(trackName)}")
            if (!artistName.isNullOrBlank()) add("artist_name=${encode(artistName)}")
        }.joinToString("&")
        if (params.isBlank()) return null

        val body = httpGet("$BASE_URL/search?$params") ?: return null
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return null
        if (array.length() == 0) return null

        val candidates = mutableListOf<LrclibTrack>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val track = parseTrackJson(obj) ?: continue
            if (!track.instrumental && track.bestLyricsText != null) {
                candidates.add(track)
            }
        }
        if (candidates.isEmpty()) return null

        val refWords = (refTitle + " " + (refArtist ?: ""))
            .lowercase()
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 2 }
            .toSet()

        return candidates.maxByOrNull { c ->
            var score = 0
            if (!c.syncedLyrics.isNullOrBlank()) score += 50
            if (targetDurationSec > 0 && c.durationSec > 0) {
                val diff = abs(c.durationSec - targetDurationSec)
                score += when {
                    diff <= 3.0 -> 45
                    diff <= 8.0 -> 30
                    diff <= 15.0 -> 15
                    diff > 45.0 -> -40
                    else -> 0
                }
            }
            val candidateWords = (c.trackName + " " + c.artistName)
                .lowercase()
                .split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.length >= 2 }
                .toSet()
            score += refWords.intersect(candidateWords).size * 10
            score
        }
    }

    private fun parseTrackJson(obj: JSONObject): LrclibTrack? {
        val id = obj.optLong("id", -1L)
        if (id < 0) return null
        val plain = if (obj.isNull("plainLyrics")) null else obj.optString("plainLyrics").takeIf { it.isNotBlank() }
        val synced = if (obj.isNull("syncedLyrics")) null else obj.optString("syncedLyrics").takeIf { it.isNotBlank() }
        return LrclibTrack(
            id = id,
            trackName = obj.optString("trackName", ""),
            artistName = obj.optString("artistName", ""),
            albumName = obj.optString("albumName", ""),
            durationSec = obj.optDouble("duration", 0.0),
            instrumental = obj.optBoolean("instrumental", false),
            plainLyrics = plain,
            syncedLyrics = synced
        )
    }

    private fun httpGet(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
