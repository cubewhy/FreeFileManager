package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.VfsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import java.io.File

class SevenZCompressionBackend(private val cacheDir: File) : CompressionBackend {
    override val id: String = "7z"
    override val displayName: String = "7-Zip (.7z)"
    override val capabilities = CompressionCapabilities(
        supportsPassword = true,
        supportsSplit = true,
        supportedAlgorithms = listOf(
            CompressionAlgorithm.LZMA2,
            CompressionAlgorithm.LZMA,
            CompressionAlgorithm.DEFLATE,
            CompressionAlgorithm.BZIP2,
            CompressionAlgorithm.STORE
        ),
        defaultAlgorithm = CompressionAlgorithm.LZMA2
    )

    override fun resolveExtension(algorithm: CompressionAlgorithm): String = "7z"

    override suspend fun compress(
        request: CompressionRequest,
        vfsManager: VfsManager,
        onProgress: (OperationProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        val archiveName = if (request.baseName.lowercase().endsWith(".7z")) {
            request.baseName
        } else {
            "${request.baseName}.7z"
        }
        val tempFile = File.createTempFile("compress_", ".7z", cacheDir)
        try {
            val (items, totalBytes) = CompressionUtils.collectFiles(vfsManager, request.sources)
            var processedBytes = 0L
            var processedItems = 0

            val method = when (request.algorithm) {
                CompressionAlgorithm.LZMA2 -> SevenZMethod.LZMA2
                CompressionAlgorithm.LZMA -> SevenZMethod.LZMA
                CompressionAlgorithm.DEFLATE -> SevenZMethod.DEFLATE
                CompressionAlgorithm.BZIP2 -> SevenZMethod.BZIP2
                else -> SevenZMethod.COPY
            }

            val passwordChars = request.password?.takeIf { it.isNotEmpty() }?.toCharArray()
            SevenZOutputFile(tempFile, passwordChars).use { out ->
                out.setContentCompression(method)
                val buffer = ByteArray(64 * 1024)
                for ((node, relPath) in items) {
                    currentCoroutineContext().ensureActive()
                    val entry = SevenZArchiveEntry().apply {
                        name = relPath
                        isDirectory = node.isDirectory
                    }
                    out.putArchiveEntry(entry)
                    if (!node.isDirectory) {
                        vfsManager.openInputStream(node.uri).use { input ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                out.write(buffer, 0, read)
                                processedBytes += read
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
                    }
                    out.closeArchiveEntry()
                    processedItems++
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