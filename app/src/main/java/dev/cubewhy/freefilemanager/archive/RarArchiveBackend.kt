package dev.cubewhy.freefilemanager.archive

import android.os.ParcelFileDescriptor
import android.system.OsConstants
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class RarArchiveBackend : ArchiveBackend {
    override val id: String = "rar"
    override val displayName: String = "RAR (.rar)"
    override val supportedExtensions: Set<String> = setOf("rar")
    override val capabilities = ArchiveCapabilities(
        canRead = true,
        canModifyInPlace = false,
        compression = null
    )

    override suspend fun readEntries(
        archiveFile: File,
        archiveName: String,
        password: String?
    ): List<ArchiveEntryInfo> {
        val (pfd, archive) = openRarArchive(archiveFile)
        try {
            val entries = mutableListOf<ArchiveEntryInfo>()
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = Archive.readNextHeader(archive)
                if (entry == 0L) break

                val rawPath = readEntryPath(entry).replace('\\', '/')
                if (rawPath.isBlank()) continue

                val fileType = ArchiveEntry.filetype(entry) and OsConstants.S_IFMT
                val isDir = fileType == OsConstants.S_IFDIR || rawPath.endsWith("/")
                val size = if (isDir) 0L else ArchiveEntry.size(entry).coerceAtLeast(0L)
                val mtimeMs = ArchiveEntry.mtime(entry).coerceAtLeast(0L) * 1000L

                entries.add(
                    ArchiveEntryInfo(
                        path = rawPath,
                        isDirectory = isDir,
                        size = size,
                        lastModified = mtimeMs
                    )
                )
            }
            return entries
        } catch (e: ArchiveException) {
            val msg = e.message.orEmpty()
            if (msg.contains("encrypt", ignoreCase = true) || msg.contains("password", ignoreCase = true)) {
                throw UnsupportedOperationException("Encrypted RAR archives are not supported by libarchive", e)
            }
            throw IOException(msg.ifEmpty { "Failed to read RAR archive" }, e)
        } finally {
            closeNativeArchive(archive, pfd)
        }
    }

    override fun openEntryStream(archiveFile: File, innerPath: String, password: String?): InputStream {
        val (pfd, archive) = openRarArchive(archiveFile)
        try {
            while (true) {
                val entry = Archive.readNextHeader(archive)
                if (entry == 0L) break

                val normalized = readEntryPath(entry).replace('\\', '/').trim('/')
                if (normalized == innerPath) {
                    return LibArchiveEntryInputStream(archive, pfd)
                }
            }
            closeNativeArchive(archive, pfd)
            throw FileNotFoundException(innerPath)
        } catch (e: ArchiveException) {
            closeNativeArchive(archive, pfd)
            throw IOException(e.message ?: "Failed to extract RAR entry: $innerPath", e)
        } catch (t: Throwable) {
            closeNativeArchive(archive, pfd)
            throw t
        }
    }

    private fun openRarArchive(archiveFile: File): Pair<ParcelFileDescriptor, Long> {
        val pfd = ParcelFileDescriptor.open(archiveFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val archive = Archive.readNew()
        if (archive == 0L) {
            runCatching { pfd.close() }
            throw IOException("Failed to allocate libarchive reader")
        }
        try {
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatRar(archive)
            Archive.readSupportFormatRar5(archive)
            Archive.readOpenFd(archive, pfd.fd, BLOCK_SIZE)
            return pfd to archive
        } catch (e: ArchiveException) {
            closeNativeArchive(archive, pfd)
            throw IOException(e.message ?: "Failed to open RAR archive", e)
        } catch (t: Throwable) {
            closeNativeArchive(archive, pfd)
            throw t
        }
    }

    private fun readEntryPath(entry: Long): String {
        ArchiveEntry.pathnameUtf8(entry)?.let { return it }
        val rawBytes = ArchiveEntry.pathname(entry) ?: return ""
        return String(rawBytes, Charsets.UTF_8)
    }

    private fun closeNativeArchive(archive: Long, pfd: ParcelFileDescriptor) {
        if (archive != 0L) {
            runCatching { Archive.readClose(archive) }
            runCatching { Archive.readFree(archive) }
        }
        runCatching { pfd.close() }
    }

    private class LibArchiveEntryInputStream(
        private val archive: Long,
        private val pfd: ParcelFileDescriptor
    ) : InputStream() {
        private val closed = AtomicBoolean(false)
        private val buffer = ByteBuffer.allocateDirect(BUFFER_SIZE).apply { limit(0) }
        private val singleByte = ByteArray(1)

        override fun read(): Int {
            val count = read(singleByte, 0, 1)
            return if (count == -1) -1 else (singleByte[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (closed.get()) throw IOException("Stream closed")

            if (!buffer.hasRemaining()) {
                val filled = refillBuffer()
                if (filled <= 0) return -1
            }

            val toCopy = minOf(len, buffer.remaining())
            buffer.get(b, off, toCopy)
            return toCopy
        }

        private fun refillBuffer(): Int {
            buffer.clear()
            try {
                Archive.readData(archive, buffer)
            } catch (e: ArchiveException) {
                throw IOException(e.message ?: "RAR read error", e)
            }

            buffer.flip()

            val bytesRead = buffer.remaining()
            if (bytesRead <= 0) {
                return -1
            }
            return bytesRead
        }
        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { Archive.readClose(archive) }
            runCatching { Archive.readFree(archive) }
            runCatching { pfd.close() }
        }
    }

    override fun matchesMagic(header: ByteArray, length: Int, file: File): Boolean =
        // RAR4 (52 61 72 21 1A 07 00) & RAR5 (52 61 72 21 1A 07 01 00)
        ArchiveUtils.hasPrefix(header, length, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)

    companion object {
        private const val BLOCK_SIZE = 64L * 1024L
        private const val BUFFER_SIZE = 64 * 1024
    }
}