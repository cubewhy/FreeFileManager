package dev.cubewhy.freefilemanager.archive

import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveException
import java.io.File
import java.io.IOException
import java.util.Locale

class RarArchiveBackend : LibArchiveReadOnlyBackend() {
    override val id: String = "rar"
    override val displayName: String = "RAR (.rar)"
    override val supportedExtensions: Set<String> = setOf("rar")
    override val formatLabel: String = "RAR archive"

    override fun configureFormat(archive: Long) {
        Archive.readSupportFormatRar(archive)
        Archive.readSupportFormatRar5(archive)
    }

    override fun shouldConcatenateVolumes(volumeFiles: List<File>): Boolean =
        volumeFiles.size > 1 && ArchiveUtils.stripNumericVolumeSuffix(volumeFiles.first().name) != null

    override fun mapReadException(e: ArchiveException): Throwable {
        val msg = e.message.orEmpty()
        if (msg.contains("encrypt", ignoreCase = true) || msg.contains("password", ignoreCase = true)) {
            return UnsupportedOperationException("Encrypted RAR archives are not supported by libarchive", e)
        }
        return super.mapReadException(e)
    }

    override fun matchFileNameScore(fileName: String): Int {
        if (MODERN_PART_RAR_REGEX.matches(fileName) || LEGACY_RAR_PART_REGEX.matches(fileName)) {
            return 3
        }
        return super.matchFileNameScore(fileName)
    }

    override fun isPotentialSplitVolume(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.US)
        return lower.endsWith(".rar") ||
                MODERN_PART_RAR_REGEX.matches(fileName) ||
                LEGACY_RAR_PART_REGEX.matches(fileName) ||
                super.isPotentialSplitVolume(fileName)
    }

    override fun resolveVolumeNames(
        targetFileName: String,
        siblingFileNames: List<String>
    ): List<String> {
        MODERN_PART_RAR_REGEX.matchEntire(targetFileName)?.let { match ->
            return collectModernRarVolumes(match.groupValues[1], siblingFileNames)
        }
        LEGACY_RAR_PART_REGEX.matchEntire(targetFileName)?.let { match ->
            return collectLegacyRarVolumes(match.groupValues[1], siblingFileNames)
        }
        if (targetFileName.lowercase(Locale.US).endsWith(".rar")) {
            val stem = targetFileName.dropLast(4)
            val hasLegacyParts = siblingFileNames.any { sibling ->
                val m = LEGACY_RAR_PART_REGEX.matchEntire(sibling)
                m != null && m.groupValues[1].equals(stem, ignoreCase = true)
            }
            return if (hasLegacyParts) collectLegacyRarVolumes(stem, siblingFileNames) else emptyList()
        }
        return super.resolveVolumeNames(targetFileName, siblingFileNames)
    }

    private fun collectModernRarVolumes(
        stem: String,
        siblingFileNames: List<String>
    ): List<String> {
        val pattern = Regex("^${Regex.escape(stem)}\\.part(\\d+)\\.rar$", RegexOption.IGNORE_CASE)
        val matched = siblingFileNames.mapNotNull { name ->
            val m = pattern.matchEntire(name) ?: return@mapNotNull null
            val digits = m.groupValues[1]
            val index = digits.toIntOrNull() ?: return@mapNotNull null
            Triple(index, digits.length, name)
        }.sortedBy { it.first }

        if (matched.isEmpty()) {
            throw IOException("No RAR split volumes found for: $stem.part1.rar")
        }

        val padWidth = matched.first().second
        val byIndex = matched.associateBy { it.first }
        if (1 !in byIndex) {
            throw IOException("Missing first RAR volume: $stem.part${"1".padStart(padWidth, '0')}.rar")
        }

        val maxIndex = matched.last().first
        return List(maxIndex) { offset ->
            val idx = offset + 1
            byIndex[idx]?.third ?: throw IOException(
                "Missing RAR volume: $stem.part${idx.toString().padStart(padWidth, '0')}.rar"
            )
        }
    }

    private fun collectLegacyRarVolumes(
        stem: String,
        siblingFileNames: List<String>
    ): List<String> {
        val mainName = siblingFileNames.firstOrNull {
            it.equals("$stem.rar", ignoreCase = true)
        } ?: throw IOException("Missing first RAR volume: $stem.rar")

        val partPattern = Regex("^${Regex.escape(stem)}\\.([r-z])(\\d{2,})$", RegexOption.IGNORE_CASE)
        val parts = siblingFileNames.mapNotNull { name ->
            val m = partPattern.matchEntire(name) ?: return@mapNotNull null
            val letter = m.groupValues[1].lowercase(Locale.US)[0]
            val num = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            ((letter - 'r') * 100 + num) to name
        }.sortedBy { it.first }

        val byIndex = parts.associateBy { it.first }
        val maxIndex = parts.lastOrNull()?.first ?: -1
        val ordered = ArrayList<String>(parts.size + 1)
        ordered.add(mainName)
        for (idx in 0..maxIndex) {
            val item = byIndex[idx] ?: run {
                val letter = ('r' + (idx / 100))
                val num = (idx % 100).toString().padStart(2, '0')
                throw IOException("Missing RAR volume: $stem.$letter$num")
            }
            ordered.add(item.second)
        }
        return ordered
    }

    override fun matchesMagic(header: ByteArray, length: Int, file: File): Boolean =
        // RAR4 (52 61 72 21 1A 07 00) & RAR5 (52 61 72 21 1A 07 01 00)
        ArchiveUtils.hasPrefix(header, length, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)

    companion object {
        private val MODERN_PART_RAR_REGEX = Regex("""^(.+)\.part(\d+)\.rar$""", RegexOption.IGNORE_CASE)
        private val LEGACY_RAR_PART_REGEX = Regex("""^(.+)\.([r-z])(\d{2,})$""", RegexOption.IGNORE_CASE)
    }
}