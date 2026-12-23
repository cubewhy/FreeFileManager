package dev.cubewhy.freefilemanager.archive

import me.zhanghai.android.libarchive.Archive
import java.io.File
import java.io.RandomAccessFile

class IsoArchiveBackend : LibArchiveReadOnlyBackend() {
    override val id: String = "iso"
    override val displayName: String = "ISO Disc Image (.iso)"
    override val supportedExtensions: Set<String> = setOf("iso")
    override val formatLabel: String = "ISO image"

    override fun configureFormat(archive: Long) {
        Archive.readSupportFormatIso9660(archive)
    }

    override fun matchesMagic(header: ByteArray, length: Int, file: File): Boolean {
        if (!file.isFile || !file.canRead() || file.length() < 0x8006L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val sig = ByteArray(5)
                for (offset in ISO_MAGIC_OFFSETS) {
                    if (raf.length() < offset + 5L) break
                    raf.seek(offset)
                    raf.readFully(sig)
                    val tag = String(sig, Charsets.US_ASCII)
                    if (tag == "CD001" || (offset == 0x8001L && (tag == "BEA01" || tag == "NSR02" || tag == "NSR03"))) {
                        return@use true
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    companion object {
        private val ISO_MAGIC_OFFSETS = longArrayOf(0x8001L, 0x8801L, 0x9001L)
    }
}