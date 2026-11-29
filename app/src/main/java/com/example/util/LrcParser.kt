package com.example.util

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import com.example.data.SongEntity
import java.io.File

@Immutable
data class LrcLine(
    val timeMs: Long,
    val text: String,
    val isSynced: Boolean = true
)

object LrcParser {
    private val TIMESTAMP_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val METADATA_TAG_REGEX = Regex("^\\[(ti|ar|al|by|offset|re|ve|length):.*]$", RegexOption.IGNORE_CASE)

    fun loadLyricsForSong(
        context: Context,
        song: SongEntity,
        linkedTreeUris: Set<String> = emptySet()
    ): List<LrcLine> {
        // 1. User-imported cached lyrics for this song
        val cachedFile = File(File(context.filesDir, "lyrics"), "${song.id}.lrc")
        if (cachedFile.exists() && cachedFile.canRead()) {
            val parsed = parse(cachedFile.readText())
            if (parsed.isNotEmpty()) return parsed
        }

        val candidates = buildCandidateBaseNames(song.title, song.artist, song.filePath)

        // 2. Direct sidecar .lrc files (same folder, Music/, Download/, OtoMusic/Lyrics/)
        val directDirs = buildSearchDirectories(song.filePath)
        findInDirectories(directDirs, candidates, listOf("lrc"))?.let { return it }

        // 3. SAF persisted folders (Music / Download / Lyrics linked by user on Android 11+)
        if (linkedTreeUris.isNotEmpty()) {
            findInLinkedTreeFolders(context, linkedTreeUris, candidates, listOf("lrc"))?.let { return it }
        }

        // 4. MediaStore.Files lookup for .lrc files
        findInMediaStoreFiles(context, candidates, listOf("lrc"))?.let { return it }

        // 5. Embedded lyrics inside audio tags (ID3v2 USLT/SYLT, FLAC/OGG Vorbis, M4A ©lyr)
        val embedded = EmbeddedLyricsExtractor.extract(context, Uri.parse(song.uriString), song.filePath)
        if (embedded.isNotEmpty()) return embedded

        // 6. Fallback to .txt sidecar lyrics if no synced .lrc or embedded lyrics found
        findInDirectories(directDirs, candidates, listOf("txt"))?.let { return it }
        if (linkedTreeUris.isNotEmpty()) {
            findInLinkedTreeFolders(context, linkedTreeUris, candidates, listOf("txt"))?.let { return it }
        }
        findInMediaStoreFiles(context, candidates, listOf("txt"))?.let { return it }

        return emptyList()
    }

    private fun buildCandidateBaseNames(title: String, artist: String, filePath: String): List<String> {
        val list = LinkedHashSet<String>()
        if (filePath.isNotBlank()) {
            val base = File(filePath).nameWithoutExtension.trim()
            if (base.isNotEmpty()) list.add(base)
        }
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        val hasArtist = cleanArtist.isNotEmpty() && !cleanArtist.equals("Unknown Artist", ignoreCase = true)
        if (cleanTitle.isNotEmpty() && hasArtist) {
            list.add("$cleanArtist - $cleanTitle")
            list.add("$cleanTitle - $cleanArtist")
        }
        if (cleanTitle.isNotEmpty()) {
            list.add(cleanTitle)
        }
        return list.toList()
    }

    @Suppress("DEPRECATION")
    private fun buildSearchDirectories(audioFilePath: String): List<File> {
        val dirs = LinkedHashSet<File>()
        if (audioFilePath.isNotBlank()) {
            File(audioFilePath).parentFile?.let { parent ->
                dirs.add(parent)
                dirs.add(File(parent, "Lyrics"))
                dirs.add(File(parent, "lyrics"))
            }
        }
        val extRoot = Environment.getExternalStorageDirectory()
        if (extRoot != null) {
            dirs.add(File(extRoot, "Music"))
            dirs.add(File(extRoot, "Music/Lyrics"))
            dirs.add(File(extRoot, "Download"))
            dirs.add(File(extRoot, "Download/Lyrics"))
            dirs.add(File(extRoot, "Lyrics"))
            dirs.add(File(extRoot, "OtoMusic/Lyrics"))
        }
        return dirs.filter { it.exists() && it.isDirectory }
    }

    private fun findInDirectories(
        dirs: List<File>,
        candidateBases: List<String>,
        extensions: List<String>
    ): List<LrcLine>? {
        val targetNames = candidateBases.flatMap { base ->
            extensions.map { ext -> "$base.$ext" }
        }
        val targetLowerSet = targetNames.map { it.lowercase() }.toSet()

        for (dir in dirs) {
            // Fast direct path check
            for (name in targetNames) {
                val f = File(dir, name)
                if (f.exists() && f.canRead()) {
                    val parsed = runCatching { parse(f.readText()) }.getOrNull()
                    if (!parsed.isNullOrEmpty()) return parsed
                }
            }
            // Case-insensitive directory listing fallback
            val children = dir.listFiles() ?: continue
            val match = children.firstOrNull { it.isFile && it.canRead() && it.name.lowercase() in targetLowerSet }
            if (match != null) {
                val parsed = runCatching { parse(match.readText()) }.getOrNull()
                if (!parsed.isNullOrEmpty()) return parsed
            }
        }
        return null
    }

    private fun findInLinkedTreeFolders(
        context: Context,
        treeUris: Set<String>,
        candidateBases: List<String>,
        extensions: List<String>
    ): List<LrcLine>? {
        val targetLowerSet = candidateBases.flatMap { base ->
            extensions.map { ext -> "$base.$ext".lowercase() }
        }.toSet()

        for (uriStr in treeUris) {
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val matchedDocUri = searchTreeRecursive(context, treeUri, rootDocId, targetLowerSet, depth = 0)
            if (matchedDocUri != null) {
                val raw = runCatching {
                    context.contentResolver.openInputStream(matchedDocUri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    val parsed = parse(raw)
                    if (parsed.isNotEmpty()) return parsed
                }
            }
        }
        return null
    }

    private fun searchTreeRecursive(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        targetLowerNames: Set<String>,
        depth: Int
    ): Uri? {
        if (depth > 3) return null
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val subDirs = mutableListOf<String>()
        try {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val docId = if (idCol >= 0) cursor.getString(idCol) else continue
                    val name = if (nameCol >= 0) cursor.getString(nameCol) ?: "" else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "" else ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subDirs.add(docId)
                    } else if (name.lowercase() in targetLowerNames) {
                        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
            }
        } catch (_: Exception) {
            return null
        }

        for (subDocId in subDirs) {
            val found = searchTreeRecursive(context, treeUri, subDocId, targetLowerNames, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun findInMediaStoreFiles(
        context: Context,
        candidateBases: List<String>,
        extensions: List<String>
    ): List<LrcLine>? {
        val targetLowerSet = candidateBases.flatMap { base ->
            extensions.map { ext -> "$base.$ext".lowercase() }
        }.toSet()
        val filesUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME
        )
        val extSelection = extensions.joinToString(" OR ") {
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE '%.$it'"
        }
        try {
            context.contentResolver.query(filesUri, projection, extSelection, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    if (name.lowercase() in targetLowerSet) {
                        val id = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(filesUri, id)
                        val raw = runCatching {
                            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        }.getOrNull()
                        if (!raw.isNullOrBlank()) {
                            val parsed = parse(raw)
                            if (parsed.isNotEmpty()) return parsed
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    fun parse(rawLrc: String): List<LrcLine> {
        val syncedResult = mutableListOf<LrcLine>()
        val plainResult = mutableListOf<LrcLine>()

        rawLrc.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val matches = TIMESTAMP_REGEX.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val lastEnd = matches.last().range.last + 1
                val lyricText = line.substring(lastEnd).trim()
                if (lyricText.isNotEmpty()) {
                    matches.forEach { match ->
                        val min = match.groupValues[1].toLongOrNull() ?: 0L
                        val sec = match.groupValues[2].toLongOrNull() ?: 0L
                        val fracStr = match.groupValues[3]
                        val ms = when (fracStr.length) {
                            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                            3 -> fracStr.toLongOrNull() ?: 0L
                            else -> 0L
                        }
                        val totalMs = min * 60_000L + sec * 1_000L + ms
                        syncedResult.add(LrcLine(timeMs = totalMs, text = lyricText, isSynced = true))
                    }
                }
            } else if (!METADATA_TAG_REGEX.matches(line)) {
                plainResult.add(LrcLine(timeMs = -1L, text = line, isSynced = false))
            }
        }

        return if (syncedResult.isNotEmpty()) {
            syncedResult.sortedBy { it.timeMs }
        } else {
            plainResult
        }
    }

    fun findActiveLineIndex(lines: List<LrcLine>, positionMs: Long): Int {
        if (lines.isEmpty() || !lines.first().isSynced) return -1
        var active = 0
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) {
                active = i
            } else {
                break
            }
        }
        return active
    }
}
