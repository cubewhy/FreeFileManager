package dev.cubewhy.freefilemanager.archive

import me.zhanghai.android.libarchive.Archive
import java.io.File

class CabArchiveBackend : LibArchiveReadOnlyBackend() {
    override val id: String = "cab"
    override val displayName: String = "Windows Cabinet (.cab)"
    override val supportedExtensions: Set<String> = setOf("cab")
    override val formatLabel: String = "CAB archive"

    override fun configureFormat(archive: Long) {
        Archive.readSupportFormatCab(archive)
    }

    override fun matchesMagic(header: ByteArray, length: Int, file: File): Boolean =
        // Microsoft Cabinet signature: "MSCF\0\0\0\0"
        ArchiveUtils.hasPrefix(header, length, 0x4D, 0x53, 0x43, 0x46, 0x00, 0x00, 0x00, 0x00)
}