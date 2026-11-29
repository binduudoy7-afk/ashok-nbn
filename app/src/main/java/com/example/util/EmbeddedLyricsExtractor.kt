package com.example.util

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

object EmbeddedLyricsExtractor {
    private const val MAX_TAG_BYTES = 4 * 1024 * 1024

    fun extract(context: Context, uri: Uri, filePath: String = ""): List<LrcLine> {
        // Prefer ContentResolver FileDescriptor for Scoped Storage compatibility on Android 11-14+
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                    val parsed = extractFromChannel(channel)
                    if (parsed.isNotEmpty()) return parsed
                }
            }
        } catch (_: Exception) {
            // Fall through to File fallback
        }

        if (filePath.isNotBlank()) {
            try {
                val file = File(filePath)
                if (file.exists() && file.canRead()) {
                    FileInputStream(file).channel.use { channel ->
                        return extractFromChannel(channel)
                    }
                }
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    private fun extractFromChannel(channel: FileChannel): List<LrcLine> {
        val header = readBytes(channel, 0L, 12) ?: return emptyList()
        if (header.size < 4) return emptyList()

        // 1. MP3 with ID3v2 header
        if (header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()) {
            val id3Lyrics = parseId3v2Lyrics(channel, header)
            if (id3Lyrics.isNotEmpty()) return id3Lyrics
        }

        // 2. FLAC
        if (header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
            header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
        ) {
            val flacLyrics = parseFlacLyrics(channel)
            if (flacLyrics.isNotEmpty()) return flacLyrics
        }

        // 3. OGG / OPUS
        if (header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
            header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
        ) {
            val oggLyrics = parseOggLyrics(channel)
            if (oggLyrics.isNotEmpty()) return oggLyrics
        }

        // 4. MP4 / M4A (ftyp box)
        if (header.size >= 8 &&
            header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        ) {
            val mp4Lyrics = parseMp4Lyrics(channel)
            if (mp4Lyrics.isNotEmpty()) return mp4Lyrics
        }

        return emptyList()
    }

    private fun parseId3v2Lyrics(channel: FileChannel, header: ByteArray): List<LrcLine> {
        if (header.size < 10) return emptyList()
        val majorVersion = header[3].toInt() and 0xFF
        if (majorVersion !in 2..4) return emptyList()
        val flags = header[5].toInt() and 0xFF
        val tagSize = synchsafeToInt(header, 6).coerceIn(0, MAX_TAG_BYTES)
        if (tagSize <= 0) return emptyList()

        val tagBytes = readBytes(channel, 10L, tagSize) ?: return emptyList()
        var pos = 0

        // Skip extended header in v2.3 / v2.4
        if ((flags and 0x40) != 0 && pos + 4 <= tagBytes.size) {
            val extSize = if (majorVersion == 4) {
                synchsafeToInt(tagBytes, pos)
            } else {
                bigEndianToInt(tagBytes, pos)
            }
            pos += if (majorVersion == 4) extSize.coerceAtLeast(4) else (4 + extSize).coerceAtLeast(4)
        }

        var fallbackUnsynced: String? = null

        while (pos < tagBytes.size) {
            if (tagBytes[pos] == 0.toByte()) break // padding

            val frameId: String
            val frameSize: Int
            val headerLen: Int

            if (majorVersion == 2) {
                if (pos + 6 > tagBytes.size) break
                frameId = String(tagBytes, pos, 3, StandardCharsets.ISO_8859_1)
                frameSize = ((tagBytes[pos + 3].toInt() and 0xFF) shl 16) or
                    ((tagBytes[pos + 4].toInt() and 0xFF) shl 8) or
                    (tagBytes[pos + 5].toInt() and 0xFF)
                headerLen = 6
            } else {
                if (pos + 10 > tagBytes.size) break
                frameId = String(tagBytes, pos, 4, StandardCharsets.ISO_8859_1)
                frameSize = if (majorVersion == 4) {
                    synchsafeToInt(tagBytes, pos + 4)
                } else {
                    bigEndianToInt(tagBytes, pos + 4)
                }
                headerLen = 10
            }

            if (frameSize <= 0 || pos + headerLen + frameSize > tagBytes.size) break
            val frameStart = pos + headerLen
            val frameData = tagBytes.copyOfRange(frameStart, frameStart + frameSize)
            pos = frameStart + frameSize

            when (frameId) {
                "SYLT", "SLT" -> {
                    val synced = parseSyltFrame(frameData)
                    if (synced.isNotEmpty()) return synced
                }
                "USLT", "ULT" -> {
                    val text = parseUsltFrame(frameData)
                    if (!text.isNullOrBlank()) {
                        val parsed = LrcParser.parse(text)
                        if (parsed.any { it.isSynced }) return parsed
                        if (fallbackUnsynced == null) fallbackUnsynced = text
                    }
                }
                "TXXX", "TXX" -> {
                    val (desc, value) = parseTxxxFrame(frameData)
                    if (desc.equals("LYRICS", ignoreCase = true) ||
                        desc.equals("UNSYNCEDLYRICS", ignoreCase = true) ||
                        desc.equals("SYNCEDLYRICS", ignoreCase = true)
                    ) {
                        if (value.isNotBlank()) {
                            val parsed = LrcParser.parse(value)
                            if (parsed.any { it.isSynced }) return parsed
                            if (fallbackUnsynced == null) fallbackUnsynced = value
                        }
                    }
                }
            }
        }

        return fallbackUnsynced?.let { LrcParser.parse(it) } ?: emptyList()
    }

    private fun parseUsltFrame(data: ByteArray): String? {
        if (data.size < 5) return null
        val encoding = data[0].toInt() and 0xFF
        // Bytes 1..3 = language, byte 4+ = content descriptor (null-terminated) + lyrics
        val descStart = 4
        val textStart = findNullTerminatorEnd(data, descStart, encoding)
        if (textStart >= data.size) return null
        return decodeId3Text(data, textStart, data.size - textStart, encoding).trim()
    }

    private fun parseSyltFrame(data: ByteArray): List<LrcLine> {
        if (data.size < 7) return emptyList()
        val encoding = data[0].toInt() and 0xFF
        val timeFormat = data[4].toInt() and 0xFF
        if (timeFormat != 2) return emptyList() // only millisecond timestamps
        var pos = findNullTerminatorEnd(data, 6, encoding)
        val lines = mutableListOf<LrcLine>()
        while (pos < data.size) {
            val textEnd = findNullTerminatorStart(data, pos, encoding)
            val nullWidth = if (encoding == 1 || encoding == 2) 2 else 1
            val tsPos = textEnd + nullWidth
            if (tsPos + 4 > data.size) break
            val text = decodeId3Text(data, pos, (textEnd - pos).coerceAtLeast(0), encoding)
                .replace("\r", "")
                .replace("\n", " ")
                .trim()
            val timeMs = bigEndianToInt(data, tsPos).toLong() and 0xFFFFFFFFL
            if (text.isNotEmpty()) {
                lines.add(LrcLine(timeMs = timeMs, text = text, isSynced = true))
            }
            pos = tsPos + 4
        }
        return lines.sortedBy { it.timeMs }
    }

    private fun parseTxxxFrame(data: ByteArray): Pair<String, String> {
        if (data.size < 2) return "" to ""
        val encoding = data[0].toInt() and 0xFF
        val descEnd = findNullTerminatorStart(data, 1, encoding)
        val nullWidth = if (encoding == 1 || encoding == 2) 2 else 1
        val desc = decodeId3Text(data, 1, (descEnd - 1).coerceAtLeast(0), encoding).trim()
        val valStart = descEnd + nullWidth
        if (valStart >= data.size) return desc to ""
        val value = decodeId3Text(data, valStart, data.size - valStart, encoding).trim()
        return desc to value
    }

    private fun findNullTerminatorStart(data: ByteArray, start: Int, encoding: Int): Int {
        var i = start
        if (encoding == 1 || encoding == 2) {
            while (i + 1 < data.size) {
                if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) return i
                i += 2
            }
        } else {
            while (i < data.size) {
                if (data[i] == 0.toByte()) return i
                i++
            }
        }
        return data.size
    }

    private fun findNullTerminatorEnd(data: ByteArray, start: Int, encoding: Int): Int {
        val termStart = findNullTerminatorStart(data, start, encoding)
        val nullWidth = if (encoding == 1 || encoding == 2) 2 else 1
        return (termStart + nullWidth).coerceAtMost(data.size)
    }

    private fun decodeId3Text(data: ByteArray, offset: Int, length: Int, encoding: Int): String {
        if (length <= 0 || offset < 0 || offset + length > data.size) return ""
        val charset: Charset = when (encoding) {
            0 -> StandardCharsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> StandardCharsets.UTF_16BE
            3 -> StandardCharsets.UTF_8
            else -> StandardCharsets.UTF_8
        }
        return String(data, offset, length, charset).trimEnd('\u0000')
    }

    private fun parseFlacLyrics(channel: FileChannel): List<LrcLine> {
        var offset = 4L
        val fileSize = channel.size()
        while (offset + 4 <= fileSize) {
            val blockHeader = readBytes(channel, offset, 4) ?: break
            val isLast = (blockHeader[0].toInt() and 0x80) != 0
            val blockType = blockHeader[0].toInt() and 0x7F
            val length = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                ((blockHeader[2].toInt() and 0xFF) shl 8) or
                (blockHeader[3].toInt() and 0xFF)
            offset += 4L
            if (blockType == 4 && length in 8..MAX_TAG_BYTES) {
                val blockData = readBytes(channel, offset, length) ?: break
                val lyrics = parseVorbisCommentBlock(blockData)
                if (lyrics.isNotEmpty()) return lyrics
            }
            offset += length
            if (isLast) break
        }
        return emptyList()
    }

    private fun parseOggLyrics(channel: FileChannel): List<LrcLine> {
        val scanLen = channel.size().coerceAtMost(256 * 1024L).toInt()
        val buf = readBytes(channel, 0L, scanLen) ?: return emptyList()
        val vorbisMarker = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
        val opusMarker = "OpusTags".toByteArray(StandardCharsets.US_ASCII)

        val vorbisIdx = indexOfBytes(buf, vorbisMarker)
        if (vorbisIdx >= 0) {
            val start = vorbisIdx + vorbisMarker.size
            if (start < buf.size) {
                val lyrics = parseVorbisCommentBlock(buf.copyOfRange(start, buf.size))
                if (lyrics.isNotEmpty()) return lyrics
            }
        }
        val opusIdx = indexOfBytes(buf, opusMarker)
        if (opusIdx >= 0) {
            val start = opusIdx + opusMarker.size
            if (start < buf.size) {
                val lyrics = parseVorbisCommentBlock(buf.copyOfRange(start, buf.size))
                if (lyrics.isNotEmpty()) return lyrics
            }
        }
        return emptyList()
    }

    private fun parseVorbisCommentBlock(data: ByteArray): List<LrcLine> {
        if (data.size < 8) return emptyList()
        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val vendorLen = bb.int
        if (vendorLen < 0 || vendorLen > data.size - 8) return emptyList()
        bb.position(bb.position() + vendorLen)
        if (bb.remaining() < 4) return emptyList()
        val count = bb.int.coerceIn(0, 500)
        var fallbackUnsynced: String? = null

        repeat(count) {
            if (bb.remaining() < 4) return@repeat
            val len = bb.int
            if (len <= 0 || len > bb.remaining()) return@repeat
            val entryBytes = ByteArray(len)
            bb.get(entryBytes)
            val entry = String(entryBytes, StandardCharsets.UTF_8)
            val eqIdx = entry.indexOf('=')
            if (eqIdx > 0) {
                val key = entry.substring(0, eqIdx).trim()
                val value = entry.substring(eqIdx + 1).trim()
                if (key.equals("LYRICS", ignoreCase = true) ||
                    key.equals("UNSYNCEDLYRICS", ignoreCase = true) ||
                    key.equals("SYNCEDLYRICS", ignoreCase = true) ||
                    key.equals("SYNCED_LYRICS", ignoreCase = true)
                ) {
                    if (value.isNotBlank()) {
                        val parsed = LrcParser.parse(value)
                        if (parsed.any { it.isSynced }) return parsed
                        if (fallbackUnsynced == null) fallbackUnsynced = value
                    }
                }
            }
        }
        return fallbackUnsynced?.let { LrcParser.parse(it) } ?: emptyList()
    }

    private fun parseMp4Lyrics(channel: FileChannel): List<LrcLine> {
        val fileSize = channel.size()
        val moov = findMp4Box(channel, 0L, fileSize, "moov") ?: return emptyList()
        val udta = findMp4Box(channel, moov.dataStart, moov.end, "udta") ?: return emptyList()
        val meta = findMp4Box(channel, udta.dataStart, udta.end, "meta") ?: return emptyList()
        // 'meta' is a FullBox with 4 bytes version/flags before children
        val ilst = findMp4Box(channel, meta.dataStart + 4L, meta.end, "ilst") ?: return emptyList()

        // ©lyr = 0xA9, 'l', 'y', 'r'
        val lyrType = String(byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte()), StandardCharsets.ISO_8859_1)
        val lyrBox = findMp4Box(channel, ilst.dataStart, ilst.end, lyrType) ?: return emptyList()
        val dataBox = findMp4Box(channel, lyrBox.dataStart, lyrBox.end, "data") ?: return emptyList()
        // 'data' box has 8 bytes header (type + locale) before UTF-8 payload
        val payloadStart = dataBox.dataStart + 8L
        val payloadLen = (dataBox.end - payloadStart).toInt()
        if (payloadLen <= 0 || payloadLen > MAX_TAG_BYTES) return emptyList()
        val bytes = readBytes(channel, payloadStart, payloadLen) ?: return emptyList()
        val raw = String(bytes, StandardCharsets.UTF_8).trim()
        return if (raw.isNotEmpty()) LrcParser.parse(raw) else emptyList()
    }

    private data class Mp4Box(val dataStart: Long, val end: Long)

    private fun findMp4Box(channel: FileChannel, start: Long, end: Long, targetType: String): Mp4Box? {
        var pos = start
        while (pos + 8L <= end) {
            val hdr = readBytes(channel, pos, 8) ?: break
            val size32 = bigEndianToInt(hdr, 0).toLong() and 0xFFFFFFFFL
            val type = String(hdr, 4, 4, StandardCharsets.ISO_8859_1)
            var headerSize = 8L
            var boxSize = size32
            if (size32 == 1L) {
                val ext = readBytes(channel, pos + 8L, 8) ?: break
                boxSize = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).long
                headerSize = 16L
            } else if (size32 == 0L) {
                boxSize = end - pos
            }
            if (boxSize < headerSize || pos + boxSize > end) break
            if (type == targetType) {
                return Mp4Box(dataStart = pos + headerSize, end = pos + boxSize)
            }
            pos += boxSize
        }
        return null
    }

    private fun readBytes(channel: FileChannel, position: Long, length: Int): ByteArray? {
        if (position < 0 || length <= 0) return null
        val fileSize = channel.size()
        if (position >= fileSize) return null
        val toRead = length.toLong().coerceAtMost(fileSize - position).toInt()
        val buffer = ByteBuffer.allocate(toRead)
        channel.position(position)
        var totalRead = 0
        while (totalRead < toRead) {
            val read = channel.read(buffer)
            if (read <= 0) break
            totalRead += read
        }
        return if (totalRead > 0) buffer.array().copyOf(totalRead) else null
    }

    private fun synchsafeToInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun bigEndianToInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
