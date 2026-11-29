package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.VfsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Date

class TarCompressionBackend(private val cacheDir: File) : CompressionBackend {
    override val id: String = "tar"
    override val displayName: String = "TAR Archive (.tar.*)"
    override val capabilities = CompressionCapabilities(
        supportsPassword = false,
        supportsSplit = true,
        supportedAlgorithms = listOf(
            CompressionAlgorithm.GZIP,
            CompressionAlgorithm.XZ,
            CompressionAlgorithm.BZIP2,
            CompressionAlgorithm.STORE
        ),
        defaultAlgorithm = CompressionAlgorithm.GZIP
    )

    override fun resolveExtension(algorithm: CompressionAlgorithm): String = when (algorithm) {
        CompressionAlgorithm.GZIP -> "tar.gz"
        CompressionAlgorithm.XZ -> "tar.xz"
        CompressionAlgorithm.BZIP2 -> "tar.bz2"
        else -> "tar"
    }

    override suspend fun compress(
        request: CompressionRequest,
        vfsManager: VfsManager,
        onProgress: (OperationProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        val ext = resolveExtension(request.algorithm)
        val archiveName = if (request.baseName.lowercase().endsWith(".$ext")) {
            request.baseName
        } else {
            "${request.baseName}.$ext"
        }

        val tempFile = File.createTempFile("compress_", ".$ext", cacheDir)
        try {
            val (items, totalBytes) = CompressionUtils.collectFiles(vfsManager, request.sources)
            var processedBytes = 0L
            var processedItems = 0

            FileOutputStream(tempFile).use { fos ->
                val buffered = BufferedOutputStream(fos)
                val compressed = when (request.algorithm) {
                    CompressionAlgorithm.GZIP -> GzipCompressorOutputStream(buffered)
                    CompressionAlgorithm.BZIP2 -> BZip2CompressorOutputStream(buffered)
                    CompressionAlgorithm.XZ -> XZCompressorOutputStream(buffered)
                    else -> buffered
                }
                TarArchiveOutputStream(compressed).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                    for ((node, relPath) in items) {
                        currentCoroutineContext().ensureActive()
                        if (node.isDirectory) {
                            tar.putArchiveEntry(TarArchiveEntry(relPath))
                            tar.closeArchiveEntry()
                        } else {
                            val entry = TarArchiveEntry(relPath).apply {
                                size = node.size.coerceAtLeast(0L)
                                modTime = Date(node.lastModified.takeIf { it > 0 } ?: System.currentTimeMillis())
                            }
                            tar.putArchiveEntry(entry)
                            vfsManager.openInputStream(node.uri).use { input ->
                                CompressionUtils.copyStreamCancellable(input, tar) { delta ->
                                    processedBytes += delta
                                    onProgress(
                                        OperationProgress(
                                            currentItem = node.name,
                                            completedBytes = processedBytes,
                                            totalBytes = totalBytes.coerceAtLeast(1L),
                                            completedItems = processedItems,
                                            totalItems = items.size
                                        )
                                    )
                                }
                            }
                            tar.closeArchiveEntry()
                        }
                        processedItems++
                    }
                }
            }

            return@withContext CompressionUtils.writeFileToVfsWithOptionalSplit(
                sourceFile = tempFile,
                targetDir = request.targetDir,
                archiveFileName = archiveName,
                splitSizeBytes = request.splitSizeBytes,
                vfsManager = vfsManager
            )
        } finally {
            tempFile.delete()
        }
    }
}