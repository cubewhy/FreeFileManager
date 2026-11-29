package dev.cubewhy.freefilemanager.editor

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mozilla.universalchardet.UniversalDetector
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter

data class LoadedDocument(
    val content: Content,
    val charset: CharsetOption,
    val lineBreak: LineBreak,
    val indent: IndentConfig
)

object TextEncodingDetector {
    private const val SAMPLE_BYTES = 64 * 1024

    suspend fun loadDocument(
        vfsManager: VfsManager,
        uri: VfsUri,
        forcedCharset: CharsetOption? = null
    ): LoadedDocument = withContext(Dispatchers.IO) {
        val sample = readSampleBytes(vfsManager, uri)
        val (bomCharset, bomLength) = detectBom(sample)

        val resolvedCharset = forcedCharset ?: bomCharset ?: detectCharsetByUniversal(sample)
        val effectiveBomSkip = if (forcedCharset == null) {
            bomLength
        } else if (bomCharset != null &&
            bomCharset.charsetName.equals(forcedCharset.charsetName, ignoreCase = true)
        ) {
            bomLength
        } else {
            0
        }

        val detectedLineBreak = detectLineBreak(sample, resolvedCharset, effectiveBomSkip)

        val content = vfsManager.openInputStream(uri).use { raw ->
            val buffered = BufferedInputStream(raw, 64 * 1024)
            skipFully(buffered, effectiveBomSkip.toLong())
            BufferedReader(InputStreamReader(buffered, resolvedCharset.resolveCharset()), 64 * 1024).use { reader ->
                ContentIO.createFrom(reader)
            }
        }
        content.isUndoEnabled = true
        val detectedIndent = detectIndent(content)

        LoadedDocument(
            content = content,
            charset = resolvedCharset,
            lineBreak = detectedLineBreak,
            indent = detectedIndent
        )
    }

    suspend fun saveDocument(
        vfsManager: VfsManager,
        uri: VfsUri,
        content: Content,
        charset: CharsetOption,
        lineBreak: LineBreak
    ) = withContext(Dispatchers.IO) {
        val javaCharset = charset.resolveCharset()
        val lineSep = lineBreak.sequence
        val lineCount = content.lineCount

        vfsManager.openOutputStream(uri).use { raw ->
            val buffered = BufferedOutputStream(raw, 64 * 1024)
            if (charset.withBom) {
                writeBom(buffered, charset)
            }
            BufferedWriter(OutputStreamWriter(buffered, javaCharset), 64 * 1024).use { writer ->
                for (i in 0 until lineCount) {
                    val line = content.getLine(i)
                    writer.write(line.backingCharArray, 0, line.length)
                    if (i < lineCount - 1) {
                        writer.write(lineSep)
                    }
                }
                writer.flush()
            }
        }
    }

    private suspend fun readSampleBytes(vfsManager: VfsManager, uri: VfsUri): ByteArray {
        return vfsManager.openInputStream(uri).use { input ->
            val buffer = ByteArray(SAMPLE_BYTES)
            var total = 0
            while (total < buffer.size) {
                val n = input.read(buffer, total, buffer.size - total)
                if (n == -1) break
                total += n
            }
            if (total == buffer.size) buffer else buffer.copyOf(total)
        }
    }

    private fun detectBom(sample: ByteArray): Pair<CharsetOption?, Int> {
        if (sample.size >= 3 &&
            sample[0] == 0xEF.toByte() &&
            sample[1] == 0xBB.toByte() &&
            sample[2] == 0xBF.toByte()
        ) {
            return CharsetOption.UTF_8_BOM to 3
        }
        if (sample.size >= 2 &&
            sample[0] == 0xFF.toByte() &&
            sample[1] == 0xFE.toByte()
        ) {
            return CharsetOption.UTF_16LE to 2
        }
        if (sample.size >= 2 &&
            sample[0] == 0xFE.toByte() &&
            sample[1] == 0xFF.toByte()
        ) {
            return CharsetOption.UTF_16BE to 2
        }
        return null to 0
    }

    private fun detectCharsetByUniversal(sample: ByteArray): CharsetOption {
        if (sample.isEmpty()) return CharsetOption.UTF_8
        val detector = UniversalDetector(null)
        detector.handleData(sample, 0, sample.size)
        detector.dataEnd()
        val detected = detector.detectedCharset
        detector.reset()
        return CharsetOption.fromDetectedName(detected)
    }

    private fun detectLineBreak(
        sample: ByteArray,
        charset: CharsetOption,
        bomSkip: Int
    ): LineBreak {
        if (sample.size <= bomSkip) return LineBreak.LF
        val text = runCatching {
            String(sample, bomSkip, sample.size - bomSkip, charset.resolveCharset())
        }.getOrDefault("")

        var crlf = 0
        var lf = 0
        var cr = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '\r' -> {
                    if (i + 1 < text.length && text[i + 1] == '\n') {
                        crlf++
                        i++
                    } else {
                        cr++
                    }
                }
                '\n' -> lf++
            }
            i++
        }
        return when {
            crlf >= lf && crlf >= cr && crlf > 0 -> LineBreak.CRLF
            cr > lf && cr > crlf -> LineBreak.CR
            else -> LineBreak.LF
        }
    }

    fun detectIndent(content: Content): IndentConfig {
        val maxLines = minOf(content.lineCount, 400)
        var tabLines = 0
        var spaceLines = 0
        val diffCounts = mutableMapOf<Int, Int>()
        var prevSpaces = 0

        for (i in 0 until maxLines) {
            val line = content.getLine(i)
            val len = line.length
            if (len == 0) continue

            val first = line[0]
            if (first == '\t') {
                tabLines++
                prevSpaces = 0
            } else if (first == ' ') {
                var spaces = 0
                while (spaces < len && line[spaces] == ' ') spaces++
                if (spaces < len && line[spaces] != '\t') {
                    spaceLines++
                    val diff = spaces - prevSpaces
                    if (diff in 2..8) {
                        diffCounts[diff] = (diffCounts[diff] ?: 0) + 1
                    }
                    if (spaces in setOf(2, 4, 8)) {
                        diffCounts[spaces] = (diffCounts[spaces] ?: 0) + 1
                    }
                    prevSpaces = spaces
                }
            } else {
                prevSpaces = 0
            }
        }

        if (tabLines > spaceLines && tabLines >= 2) {
            return IndentConfig(useTabs = true, size = 4)
        }
        if (spaceLines >= 2) {
            val bestWidth = listOf(2, 3, 4, 6, 8).maxByOrNull { width ->
                val exact = diffCounts[width] ?: 0
                val divisibleBonus = diffCounts.entries
                    .filter { it.key % width == 0 }
                    .sumOf { it.value }
                exact * 3 + divisibleBonus
            } ?: 4
            return IndentConfig(useTabs = false, size = bestWidth)
        }
        return IndentConfig(useTabs = false, size = 4)
    }

    private fun writeBom(output: BufferedOutputStream, charset: CharsetOption) {
        when {
            charset.charsetName.equals("UTF-8", ignoreCase = true) -> {
                output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            }
            charset.charsetName.equals("UTF-16LE", ignoreCase = true) -> {
                output.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
            }
            charset.charsetName.equals("UTF-16BE", ignoreCase = true) -> {
                output.write(byteArrayOf(0xFE.toByte(), 0xFF.toByte()))
            }
        }
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped <= 0L) {
                if (input.read() == -1) break
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }
}