package dev.cubewhy.freefilemanager.viewer

import dev.cubewhy.freefilemanager.vfs.FileName
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val secondaryText: String? = null
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val isSynced: Boolean
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    fun findActiveLineIndex(positionMs: Long): Int {
        if (!isSynced || lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }
}

object LyricsParser {
    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[[a-zA-Z]+:.*]$""")

    suspend fun loadLyrics(
        node: VfsNode,
        sourceFile: File,
        vfsManager: VfsManager
    ): ParsedLyrics? {
        val externalRaw = loadExternalLrc(node, vfsManager)
        if (!externalRaw.isNullOrBlank()) {
            val parsed = parse(externalRaw)
            if (!parsed.isEmpty) return parsed
        }

        val embeddedRaw = extractEmbeddedLyrics(sourceFile)
        if (!embeddedRaw.isNullOrBlank()) {
            val parsed = parse(embeddedRaw)
            if (!parsed.isEmpty) return parsed
        }

        return null
    }

    private suspend fun loadExternalLrc(node: VfsNode, vfsManager: VfsManager): String? {
        val parentUri = vfsManager.parentOf(node.uri) ?: return null
        val baseName = node.name.substringBeforeLast('.', node.name)
        if (baseName.isBlank()) return null

        val lrcUri = vfsManager.resolve(parentUri, FileName.ofOrNull("$baseName.lrc") ?: return null)
        val exists = runCatching { vfsManager.exists(lrcUri) }.getOrDefault(false)
        if (!exists) return null

        return runCatching {
            val bytes = vfsManager.openInputStream(lrcUri).use { it.readBytes() }
            decodeTextBytes(bytes)
        }.getOrNull()
    }

    fun parse(raw: String): ParsedLyrics {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val offsetMs = OFFSET_REGEX.find(normalized)
            ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L

        val timedEntries = mutableListOf<Pair<Long, String>>()
        val plainLines = mutableListOf<String>()

        for (rawLine in normalized.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val matches = TIMESTAMP_REGEX.findAll(line).toList()
            if (matches.isNotEmpty()) {
                val text = TIMESTAMP_REGEX.replace(line, "").trim()
                if (text.isEmpty()) continue
                for (match in matches) {
                    val min = match.groupValues[1].toLongOrNull() ?: continue
                    val sec = match.groupValues[2].toLongOrNull() ?: continue
                    val fracRaw = match.groupValues[3]
                    val ms = when (fracRaw.length) {
                        0 -> 0L
                        1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                        else -> fracRaw.take(3).toLongOrNull() ?: 0L
                    }
                    val totalMs = (min * 60_000L + sec * 1_000L + ms + offsetMs).coerceAtLeast(0L)
                    timedEntries.add(totalMs to text)
                }
            } else if (!METADATA_TAG_REGEX.matches(line)) {
                plainLines.add(line)
            }
        }

        if (timedEntries.isNotEmpty()) {
            timedEntries.sortBy { it.first }
            val merged = mutableListOf<LyricLine>()
            for ((timeMs, text) in timedEntries) {
                val last = merged.lastOrNull()
                if (last != null && last.timeMs == timeMs && last.secondaryText == null) {
                    merged[merged.lastIndex] = last.copy(secondaryText = text)
                } else {
                    merged.add(LyricLine(timeMs = timeMs, text = text))
                }
            }
            return ParsedLyrics(lines = merged, isSynced = true)
        }

        val unsynced = plainLines.mapIndexed { idx, text ->
            LyricLine(timeMs = idx.toLong(), text = text)
        }
        return ParsedLyrics(lines = unsynced, isSynced = false)
    }

    private fun decodeTextBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            }
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            }
        }
        val utf8 = String(bytes, StandardCharsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        return runCatching { String(bytes, Charset.forName("GB18030")) }.getOrDefault(utf8)
    }

    private fun extractEmbeddedLyrics(file: File): String? {
        if (!file.isFile || !file.canRead()) return null
        return runCatching {
            extractId3v2Uslt(file) ?: extractFlacVorbisLyrics(file)
        }.getOrNull()
    }

    private fun extractId3v2Uslt(file: File): String? {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 10) return null
            val header = ByteArray(10)
            raf.readFully(header)
            if (header[0] != 'I'.code.toByte() ||
                header[1] != 'D'.code.toByte() ||
                header[2] != '3'.code.toByte()
            ) return null

            val version = header[3].toInt() and 0xFF
            if (version != 3 && version != 4) return null
            val tagSize = syncSafeInt(header, 6)
            val limit = minOf(raf.length(), 10L + tagSize.toLong())

            while (raf.filePointer + 10 <= limit) {
                val frameHeader = ByteArray(10)
                raf.readFully(frameHeader)
                val frameId = String(frameHeader, 0, 4, StandardCharsets.ISO_8859_1)
                if (frameId.all { it == '\u0000' }) break

                val frameSize = if (version == 4) {
                    syncSafeInt(frameHeader, 4)
                } else {
                    ByteBuffer.wrap(frameHeader, 4, 4).order(ByteOrder.BIG_ENDIAN).int
                }
                if (frameSize <= 0 || raf.filePointer + frameSize > limit) break

                if (frameId == "USLT") {
                    val payload = ByteArray(frameSize)
                    raf.readFully(payload)
                    return parseUsltPayload(payload)
                } else {
                    raf.seek(raf.filePointer + frameSize)
                }
            }
        }
        return null
    }

    private fun parseUsltPayload(payload: ByteArray): String? {
        if (payload.size < 5) return null
        val encoding = payload[0].toInt() and 0xFF
        val start = 4 // skip encoding (1) + language (3)
        val isTwoByteNull = encoding == 1 || encoding == 2
        var descEnd = start
        if (isTwoByteNull) {
            while (descEnd + 1 < payload.size) {
                if (payload[descEnd] == 0.toByte() && payload[descEnd + 1] == 0.toByte()) {
                    descEnd += 2
                    break
                }
                descEnd += 2
            }
        } else {
            while (descEnd < payload.size) {
                if (payload[descEnd] == 0.toByte()) {
                    descEnd += 1
                    break
                }
                descEnd++
            }
        }
        if (descEnd >= payload.size) return null
        val textBytes = payload.copyOfRange(descEnd, payload.size)
        val charset = when (encoding) {
            0 -> StandardCharsets.ISO_8859_1
            1 -> StandardCharsets.UTF_16
            2 -> StandardCharsets.UTF_16BE
            3 -> StandardCharsets.UTF_8
            else -> StandardCharsets.UTF_8
        }
        return String(textBytes, charset).trim().takeIf { it.isNotEmpty() }
    }

    private fun extractFlacVorbisLyrics(file: File): String? {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 8) return null
            val magic = ByteArray(4)
            raf.readFully(magic)
            if (String(magic, StandardCharsets.ISO_8859_1) != "fLaC") return null

            while (raf.filePointer + 4 <= raf.length()) {
                val blockHeader = ByteArray(4)
                raf.readFully(blockHeader)
                val isLast = (blockHeader[0].toInt() and 0x80) != 0
                val blockType = blockHeader[0].toInt() and 0x7F
                val blockLen = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                        ((blockHeader[2].toInt() and 0xFF) shl 8) or
                        (blockHeader[3].toInt() and 0xFF)
                if (raf.filePointer + blockLen > raf.length()) break

                if (blockType == 4) { // VORBIS_COMMENT
                    val payload = ByteArray(blockLen)
                    raf.readFully(payload)
                    return parseVorbisCommentLyrics(payload)
                } else {
                    raf.seek(raf.filePointer + blockLen)
                }
                if (isLast) break
            }
        }
        return null
    }

    private fun parseVorbisCommentLyrics(payload: ByteArray): String? {
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 4) return null
        val vendorLen = buf.int
        if (vendorLen < 0 || vendorLen > buf.remaining()) return null
        buf.position(buf.position() + vendorLen)
        if (buf.remaining() < 4) return null
        val count = buf.int
        repeat(count) {
            if (buf.remaining() < 4) return null
            val len = buf.int
            if (len < 0 || len > buf.remaining()) return null
            val entryBytes = ByteArray(len)
            buf.get(entryBytes)
            val entry = String(entryBytes, StandardCharsets.UTF_8)
            val sep = entry.indexOf('=')
            if (sep > 0) {
                val key = entry.substring(0, sep).uppercase()
                if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "SYNCEDLYRICS") {
                    return entry.substring(sep + 1).trim().takeIf { it.isNotEmpty() }
                }
            }
        }
        return null
    }

    private fun syncSafeInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
                ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
                ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
                (bytes[offset + 3].toInt() and 0x7F)
    }
}