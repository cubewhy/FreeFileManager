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

abstract class LibArchiveReadOnlyBackend : ArchiveBackend {
    override val capabilities = ArchiveCapabilities(
        canRead = true,
        canModifyInPlace = false,
        compression = null
    )

    protected abstract val formatLabel: String

    protected abstract fun configureFormat(archive: Long)

    protected open fun shouldConcatenateVolumes(volumeFiles: List<File>): Boolean =
        volumeFiles.size > 1

    protected open fun mapReadException(e: ArchiveException): Throwable =
        IOException(e.message?.ifEmpty { null } ?: "Failed to read $formatLabel", e)

    override fun matchFileNameScore(fileName: String): Int {
        val candidate = ArchiveUtils.stripNumericVolumeSuffix(fileName) ?: fileName
        return super.matchFileNameScore(candidate)
    }

    override fun isPotentialSplitVolume(fileName: String): Boolean =
        ArchiveUtils.stripNumericVolumeSuffix(fileName) != null

    override fun resolveVolumeNames(
        targetFileName: String,
        siblingFileNames: List<String>
    ): List<String> {
        val baseName = ArchiveUtils.stripNumericVolumeSuffix(targetFileName) ?: return emptyList()
        return ArchiveUtils.collectNumericVolumes(baseName, siblingFileNames)
    }

    override suspend fun readEntries(
        archiveFile: File,
        archiveName: String,
        password: String?
    ): List<ArchiveEntryInfo> {
        val [pfd, archive] = openArchive(archiveFile)
        try {
            val entries = mutableListOf<ArchiveEntryInfo>()
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = Archive.readNextHeader(archive)
                if (entry == 0L) break

                val normalizedPath = normalizeEntryPath(readEntryPath(entry))
                if (normalizedPath.isEmpty()) continue

                val fileType = ArchiveEntry.filetype(entry) and OsConstants.S_IFMT
                val isDir = fileType == OsConstants.S_IFDIR || normalizedPath.endsWith("/")
                val size = if (isDir) 0L else ArchiveEntry.size(entry).coerceAtLeast(0L)
                val mtimeMs = ArchiveEntry.mtime(entry).coerceAtLeast(0L) * 1000L

                entries.add(
                    ArchiveEntryInfo(
                        path = normalizedPath,
                        isDirectory = isDir,
                        size = size,
                        lastModified = mtimeMs
                    )
                )
            }
            return entries
        } catch (e: ArchiveException) {
            throw mapReadException(e)
        } finally {
            closeNativeArchive(archive, pfd)
        }
    }

    override fun openEntryStream(
        archiveFile: File,
        innerPath: String,
        password: String?
    ): InputStream {
        val targetPath = innerPath.trim('/')
        val [pfd, archive] = openArchive(archiveFile)
        try {
            while (true) {
                val entry = Archive.readNextHeader(archive)
                if (entry == 0L) break

                val normalized = normalizeEntryPath(readEntryPath(entry)).trim('/')
                if (normalized == targetPath) {
                    return LibArchiveEntryInputStream(archive, pfd, formatLabel)
                }
            }
            closeNativeArchive(archive, pfd)
            throw FileNotFoundException(innerPath)
        } catch (e: ArchiveException) {
            closeNativeArchive(archive, pfd)
            throw IOException(e.message ?: "Failed to extract $formatLabel entry: $innerPath", e)
        } catch (t: Throwable) {
            closeNativeArchive(archive, pfd)
            throw t
        }
    }

    private fun openArchive(archiveFile: File): Pair<ParcelFileDescriptor, Long> {
        val volumeFiles = resolveLocalVolumeFiles(archiveFile)
        val pfd = if (shouldConcatenateVolumes(volumeFiles)) {
            openConcatenatedPipe(volumeFiles)
        } else {
            ParcelFileDescriptor.open(volumeFiles.first(), ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val archive = Archive.readNew()
        if (archive == 0L) {
            try { pfd.close() } catch (_: Throwable) {}
            throw IOException("Failed to allocate libarchive reader")
        }
        try {
            Archive.readSupportFilterAll(archive)
            configureFormat(archive)
            Archive.readOpenFd(archive, pfd.fd, BLOCK_SIZE)
            return pfd to archive
        } catch (e: ArchiveException) {
            closeNativeArchive(archive, pfd)
            throw IOException(e.message ?: "Failed to open $formatLabel", e)
        } catch (t: Throwable) {
            closeNativeArchive(archive, pfd)
            throw t
        }
    }

    private fun openConcatenatedPipe(volumeFiles: List<File>): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        val readFd = pipe[0]
        val writeFd = pipe[1]
        Thread(
            {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { output ->
                        ArchiveUtils.openMultiFileInputStream(volumeFiles).use { input ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                } catch (_: Throwable) {
                    try { writeFd.close() } catch (_: Throwable) {}
                }
            },
            "$id-split-volume-pipe"
        ).apply {
            isDaemon = true
            start()
        }
        return readFd
    }

    private fun readEntryPath(entry: Long): String {
        ArchiveEntry.pathnameUtf8(entry)?.let { return it }
        val rawBytes = ArchiveEntry.pathname(entry) ?: return ""
        return String(rawBytes, Charsets.UTF_8)
    }

    private fun normalizeEntryPath(raw: String): String {
        var path = raw.replace('\\', '/')
        while (path.startsWith("./")) {
            path = path.substring(2)
        }
        if (path == "." || path == "/" || path.isBlank()) return ""
        return path.trimStart('/')
    }

    private fun closeNativeArchive(archive: Long, pfd: ParcelFileDescriptor) {
        if (archive != 0L) {
            try { Archive.readClose(archive) } catch (_: Throwable) {}
            try { Archive.readFree(archive) } catch (_: Throwable) {}
        }
        try { pfd.close() } catch (_: Throwable) {}
    }

    private class LibArchiveEntryInputStream(
        private val archive: Long,
        private val pfd: ParcelFileDescriptor,
        private val formatLabel: String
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
                throw IOException(e.message ?: "$formatLabel read error", e)
            }
            buffer.flip()
            val bytesRead = buffer.remaining()
            return if (bytesRead <= 0) -1 else bytesRead
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try { Archive.readClose(archive) } catch (_: Throwable) {}
            try { Archive.readFree(archive) } catch (_: Throwable) {}
            try { pfd.close() } catch (_: Throwable) {}
        }
    }

    companion object {
        private const val BLOCK_SIZE = 64L * 1024L
        private const val BUFFER_SIZE = 64 * 1024
    }
}