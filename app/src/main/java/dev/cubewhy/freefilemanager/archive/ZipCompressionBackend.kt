package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class ZipCompressionBackend(private val cacheDir: File) : CompressionBackend {
    override val id: String = "zip"
    override val displayName: String = "ZIP (.zip)"
    override val capabilities = CompressionCapabilities(
        supportsPassword = true,
        supportsSplit = true,
        supportedAlgorithms = listOf(CompressionAlgorithm.DEFLATE, CompressionAlgorithm.STORE),
        defaultAlgorithm = CompressionAlgorithm.DEFLATE
    )

    override fun resolveExtension(algorithm: CompressionAlgorithm): String = "zip"

    override suspend fun compress(
        request: CompressionRequest,
        vfsManager: VfsManager,
        onProgress: (OperationProgress) -> Unit
    ): VfsUri = withContext(Dispatchers.IO) {
        val ext = resolveExtension(request.algorithm)
        val archiveName = if (request.baseName.lowercase().endsWith(".$ext")) {
            request.baseName
        } else {
            "${request.baseName}.$ext"
        }

        val workDir = File(cacheDir, "zip_work_${System.currentTimeMillis()}").apply { mkdirs() }
        val stagingDir = File(workDir, "stage").apply { mkdirs() }
        val outZipFile = File(workDir, archiveName)

        try {
            val (items, totalBytes) = CompressionUtils.collectFiles(vfsManager, request.sources)
            var processedBytes = 0L
            var processedItems = 0

            val method = when (request.algorithm) {
                CompressionAlgorithm.STORE -> CompressionMethod.STORE
                else -> CompressionMethod.DEFLATE
            }

            val password = request.password?.takeIf { it.isNotEmpty() }
            val splitSize = request.splitSizeBytes?.coerceAtLeast(64L * 1024L)

            if (splitSize != null) {
                for ((node, relPath) in items) {
                    currentCoroutineContext().ensureActive()
                    val staged = File(stagingDir, relPath)
                    if (node.isDirectory) {
                        staged.mkdirs()
                    } else {
                        staged.parentFile?.mkdirs()
                        vfsManager.openInputStream(node.uri).use { input ->
                            FileOutputStream(staged).use { output ->
                                CompressionUtils.copyStreamCancellable(input, output) { delta ->
                                    processedBytes += delta
                                    onProgress(
                                        OperationProgress(
                                            currentItem = node.name,
                                            completedBytes = processedBytes / 2,
                                            totalBytes = totalBytes.coerceAtLeast(1L),
                                            completedItems = processedItems,
                                            totalItems = items.size
                                        )
                                    )
                                }
                            }
                        }
                    }
                    processedItems++
                }

                val zipFile = if (password != null) ZipFile(outZipFile, password.toCharArray()) else ZipFile(outZipFile)
                val params = ZipParameters().apply {
                    compressionMethod = method
                    isIncludeRootFolder = false
                    if (password != null) {
                        isEncryptFiles = true
                        encryptionMethod = EncryptionMethod.AES
                        aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    }
                }
                zipFile.createSplitZipFileFromFolder(stagingDir, params, true, splitSize)

                val generatedParts = workDir.listFiles { f ->
                    f.isFile && (f.name == archiveName || f.name.startsWith("${archiveName.removeSuffix(".zip")}.z"))
                }.orEmpty().sortedBy { it.name }

                for (part in generatedParts) {
                    currentCoroutineContext().ensureActive()
                    val destUri = vfsManager.resolve(request.targetDir, part.name)
                    FileInputStream(part).use { input ->
                        vfsManager.openOutputStream(destUri).use { output ->
                            CompressionUtils.copyStreamCancellable(input, output)
                        }
                    }
                }

                val primaryName = generatedParts.firstOrNull { it.name == archiveName }?.name
                     ?: generatedParts.first().name
                 vfsManager.resolve(request.targetDir, primaryName)
            } else {
                val zipFile = if (password != null) ZipFile(outZipFile, password.toCharArray()) else ZipFile(outZipFile)
                for ((node, relPath) in items) {
                    currentCoroutineContext().ensureActive()
                    val params = ZipParameters().apply {
                        fileNameInZip = relPath
                        compressionMethod = method
                        if (password != null && !node.isDirectory) {
                            isEncryptFiles = true
                            encryptionMethod = EncryptionMethod.AES
                            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                        }
                    }
                    if (node.isDirectory) {
                        zipFile.addStream(ByteArrayInputStream(ByteArray(0)), params)
                    } else {
                        vfsManager.openInputStream(node.uri).use { raw ->
                            val tracked = CountingInputStream(raw) { delta ->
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
                            zipFile.addStream(tracked, params)
                        }
                    }
                    processedItems++
                }

                val destUri = vfsManager.resolve(request.targetDir, archiveName)
                FileInputStream(outZipFile).use { input ->
                    vfsManager.openOutputStream(destUri).use { output ->
                        CompressionUtils.copyStreamCancellable(input, output)
                    }
                }

                return@withContext destUri
            }
        } finally {
            workDir.deleteRecursively()
        }
    }
}

private class CountingInputStream(
    private val delegate: java.io.InputStream,
    private val onBytes: (Long) -> Unit
) : java.io.InputStream() {
    override fun read(): Int {
        val v = delegate.read()
        if (v != -1) onBytes(1L)
        return v
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = delegate.read(b, off, len)
        if (count > 0) onBytes(count.toLong())
        return count
    }

    override fun close() = delegate.close()
}