package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

enum class CompressionAlgorithm(val label: String) {
    STORE("Store (No compression)"),
    DEFLATE("Deflate"),
    LZMA2("LZMA2"),
    LZMA("LZMA"),
    GZIP("Gzip"),
    BZIP2("Bzip2"),
    XZ("XZ")
}

data class CompressionCapabilities(
    val supportsPassword: Boolean,
    val supportsSplit: Boolean,
    val supportedAlgorithms: List<CompressionAlgorithm>,
    val defaultAlgorithm: CompressionAlgorithm = supportedAlgorithms.first()
)

data class CompressionRequest(
    val sources: List<VfsNode>,
    val targetDir: VfsUri,
    val baseName: String,
    val algorithm: CompressionAlgorithm,
    val password: String? = null,
    val splitSizeBytes: Long? = null
)

data class OperationProgress(
    val currentItem: String,
    val completedBytes: Long,
    val totalBytes: Long,
    val completedItems: Int = 0,
    val totalItems: Int = 0
)

interface CompressionBackend {
    val id: String
    val displayName: String
    val capabilities: CompressionCapabilities
    fun resolveExtension(algorithm: CompressionAlgorithm): String
    suspend fun compress(
        request: CompressionRequest,
        vfsManager: VfsManager,
        onProgress: (OperationProgress) -> Unit
    ): VfsUri
}

internal object CompressionUtils {
    suspend fun collectFiles(
        vfsManager: VfsManager,
        sources: List<VfsNode>
    ): Pair<List<Pair<VfsNode, String>>, Long> {
        val result = mutableListOf<Pair<VfsNode, String>>()
        var totalBytes = 0L

        suspend fun walk(node: VfsNode, relativePath: String) {
            currentCoroutineContext().ensureActive()
            if (node.isDirectory) {
                result.add(node to "${relativePath.trimEnd('/')}/")
                val children = vfsManager.list(node.uri).filterNot { it.isParentEntry }
                for (child in children) {
                    walk(child, "${relativePath.trimEnd('/')}/${child.name}")
                }
            } else {
                result.add(node to relativePath)
                totalBytes += node.size.coerceAtLeast(0L)
            }
        }

        for (src in sources) {
            walk(src, src.name)
        }
        return result to totalBytes
    }

    suspend fun writeFileToVfsWithOptionalSplit(
        sourceFile: File,
        targetDir: VfsUri,
        archiveFileName: String,
        splitSizeBytes: Long?,
        vfsManager: VfsManager
    ): VfsUri {
        if (splitSizeBytes == null || splitSizeBytes <= 0L || sourceFile.length() <= splitSizeBytes) {
            val targetUri = vfsManager.resolve(targetDir, archiveFileName)
            withContext(Dispatchers.IO) {
                FileInputStream(sourceFile).use { input ->
                    vfsManager.openOutputStream(targetUri).use { output ->
                        copyStreamCancellable(input, output)
                    }
                }
            }
            return targetUri
        }

        val buffer = ByteArray(64 * 1024)
        var partIndex = 1
        var firstPartUri: VfsUri? = null
        withContext(Dispatchers.IO) {
            FileInputStream(sourceFile).use { input ->
                var remaining = sourceFile.length()
                while (remaining > 0L) {
                    currentCoroutineContext().ensureActive()
                    val partName = "$archiveFileName.%03d".format(partIndex++)
                    val partUri = vfsManager.resolve(targetDir, partName)
                    if (firstPartUri == null) firstPartUri = partUri
                    var partWritten = 0L
                    vfsManager.openOutputStream(partUri).use { out ->
                        while (partWritten < splitSizeBytes && remaining > 0L) {
                            currentCoroutineContext().ensureActive()
                            val toRead =
                                minOf(buffer.size.toLong(), splitSizeBytes - partWritten).toInt()
                            val read = input.read(buffer, 0, toRead)
                            if (read == -1) {
                                remaining = 0L
                                break
                            }
                            out.write(buffer, 0, read)
                            partWritten += read
                            remaining -= read
                        }
                    }
                }
            }
        }
        return firstPartUri ?: vfsManager.resolve(targetDir, archiveFileName)
    }
    suspend fun copyStreamCancellable(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        onBytes: (Long) -> Unit = {}
    ) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            onBytes(read.toLong())
        }
    }
}