package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.task.ConflictSession
import dev.cubewhy.freefilemanager.task.ResolvedConflict
import dev.cubewhy.freefilemanager.vfs.FileName
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

data class ArchiveEntryInfo(
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long
)

enum class CompressionAlgorithm(val label: String) {
    STORE("Store (No compression)"),
    DEFLATE("Deflate"),
    LZMA2("LZMA2"),
    LZMA("LZMA"),
    GZIP("Gzip"),
    BZIP2("Bzip2"),
    XZ("XZ"),
    ZSTD("Zstandard (zstd)"),
    LZ4("LZ4"),
}

data class CompressionCapabilities(
    val supportsPassword: Boolean,
    val supportsSplit: Boolean,
    val supportsMultipleEntries: Boolean = true,
    val supportedAlgorithms: List<CompressionAlgorithm>,
    val defaultAlgorithm: CompressionAlgorithm = supportedAlgorithms.first()
)

data class ArchiveCapabilities(
    val canRead: Boolean = false,
    val canModifyInPlace: Boolean = false,
    val compression: CompressionCapabilities? = null
) {
    val canCompress: Boolean get() = compression != null
}

data class CompressionRequest(
    val sources: List<VfsNode>,
    val targetDir: VfsUri,
    val baseName: FileName,
    val algorithm: CompressionAlgorithm,
    val password: String? = null,
    val splitSizeBytes: Long? = null,
    /** Asks what to do when the archive already exists; null overwrites it. */
    val conflictSession: ConflictSession? = null
) {
    /** [baseName] with [extension] appended unless the user already typed it. */
    fun archiveName(extension: String): FileName =
        if (baseName.value.lowercase(Locale.US).endsWith(".$extension")) baseName
        else FileName.of("${baseName.value}.$extension")
}

data class OperationProgress(
    val currentItem: String,
    val completedBytes: Long,
    val totalBytes: Long,
    val completedItems: Int = 0,
    val totalItems: Int = 0
)

interface ArchiveBackend {
    val id: String
    val displayName: String
    val supportedExtensions: Set<String>
    val capabilities: ArchiveCapabilities

    suspend fun readEntries(
        archiveFile: File,
        archiveName: String = archiveFile.name,
        password: String? = null
    ): List<ArchiveEntryInfo> {
        throw UnsupportedOperationException("Archive backend '$id' does not support reading")
    }

    fun openEntryStream(
        archiveFile: File,
        innerPath: String,
        password: String? = null
    ): InputStream {
        throw UnsupportedOperationException("Archive backend '$id' does not support reading")
    }

    fun writeEntry(archiveFile: File, innerPath: String, content: ByteArray) {
        throw UnsupportedOperationException("Archive backend '$id' does not support in-place modification")
    }

    fun createDirectory(archiveFile: File, innerPath: String) {
        throw UnsupportedOperationException("Archive backend '$id' does not support in-place modification")
    }

    fun deleteEntry(archiveFile: File, innerPath: String) {
        throw UnsupportedOperationException("Archive backend '$id' does not support in-place modification")
    }

    fun resolveOutputExtension(algorithm: CompressionAlgorithm): String {
        throw UnsupportedOperationException("Archive backend '$id' does not support compression")
    }

    suspend fun compress(
        request: CompressionRequest,
        vfsManager: VfsManager,
        onProgress: (OperationProgress) -> Unit
    ): VfsUri? {
        throw UnsupportedOperationException("Archive backend '$id' does not support compression")
    }

    fun canModify(archiveFile: File): Boolean = capabilities.canModifyInPlace

    fun matchesMagic(header: ByteArray, length: Int, file: File): Boolean = false
}

internal class ProbedEntryInputStream(
    private val prefix: ByteArray,
    private val prefixLength: Int,
    private val delegate: InputStream,
    private val onClose: () -> Unit
) : InputStream() {
    private var prefixOffset = 0
    private var closed = false

    override fun read(): Int {
        if (prefixOffset < prefixLength) {
            return prefix[prefixOffset++].toInt() and 0xFF
        }
        return delegate.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (prefixOffset < prefixLength) {
            val count = minOf(len, prefixLength - prefixOffset)
            System.arraycopy(prefix, prefixOffset, b, off, count)
            prefixOffset += count
            return count
        }
        return delegate.read(b, off, len)
    }

    override fun available(): Int =
        (prefixLength - prefixOffset).coerceAtLeast(0) + delegate.available()

    override fun close() {
        if (closed) return
        closed = true
        try {
            delegate.close()
        } finally {
            runCatching { onClose() }
        }
    }
}

class ArchiveRegistry {
    private val backends = linkedMapOf<String, ArchiveBackend>()

    fun register(backend: ArchiveBackend) {
        backends[backend.id] = backend
    }

    fun unregister(id: String) {
        backends.remove(id)
    }

    fun allBackends(): List<ArchiveBackend> = backends.values.toList()

    fun readableBackends(): List<ArchiveBackend> =
        backends.values.filter { it.capabilities.canRead }

    fun compressibleBackends(sources: List<VfsNode> = emptyList()): List<ArchiveBackend> {
        val isSingleFile = sources.size == 1 && !sources.first().isDirectory
        return backends.values.filter { backend ->
            val comp = backend.capabilities.compression ?: return@filter false
            sources.isEmpty() || isSingleFile || comp.supportsMultipleEntries
        }
    }

    fun allReadableExtensions(): Set<String> =
        readableBackends().flatMapTo(linkedSetOf()) { it.supportedExtensions }

    fun findById(id: String): ArchiveBackend? = backends[id]

    fun findReadableFor(fileNameOrPath: String): ArchiveBackend? {
        val lower = fileNameOrPath.lowercase(Locale.US)
        var bestMatch: ArchiveBackend? = null
        var bestExtLength = -1

        for (backend in backends.values) {
            if (!backend.capabilities.canRead) continue
            for (ext in backend.supportedExtensions) {
                val suffix = ".${ext.lowercase(Locale.US)}"
                if (lower.endsWith(suffix) && ext.length > bestExtLength) {
                    bestMatch = backend
                    bestExtLength = ext.length
                }
            }
        }
        return bestMatch
    }

    fun findReadableFor(uri: VfsUri): ArchiveBackend? = findReadableFor(uri.path)

    fun findReadableByMagic(file: File): ArchiveBackend? {
        if (!file.isFile || !file.canRead()) return null
        val header = ByteArray(512)
        val length = runCatching {
            FileInputStream(file).use { input ->
                var total = 0
                while (total < header.size) {
                    val n = input.read(header, total, header.size - total)
                    if (n == -1) break
                    total += n
                }
                total
            }
        }.getOrDefault(0)
        if (length <= 0) return null

        return backends.values.firstOrNull { backend ->
            backend.capabilities.canRead &&
                    runCatching { backend.matchesMagic(header, length, file) }.getOrDefault(false)
        }
    }

    fun resolveReadable(file: File, fileNameOrPath: String = file.name): ArchiveBackend? =
        findReadableByMagic(file) ?: findReadableFor(fileNameOrPath)

    companion object {
        fun createDefault(cacheDir: File): ArchiveRegistry = ArchiveRegistry().apply {
            register(ZipArchiveBackend(cacheDir))
            register(SevenZArchiveBackend(cacheDir))
            register(TarArchiveBackend(cacheDir))
            register(RarArchiveBackend())
            register(SingleStreamArchiveBackend.gzip(cacheDir))
            register(SingleStreamArchiveBackend.zstd(cacheDir))
            register(SingleStreamArchiveBackend.xz(cacheDir))
            register(SingleStreamArchiveBackend.bzip2(cacheDir))
            register(SingleStreamArchiveBackend.lz4(cacheDir))
            register(SingleStreamArchiveBackend.brotli())
        }
    }
}

internal object ArchiveUtils {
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

    /**
     * Writes [sourceFile] to [targetDir] as [archiveFileName], or as `name.001`, `name.002`, ...
     * when it is larger than [splitSizeBytes].
     *
     * The archive counts as already present when the plain file or any of its split parts exists,
     * because writing one form next to the other leaves a mixed set behind. [conflictSession]
     * decides what happens then; without one the existing archive is overwritten. Either way,
     * once the new archive is written, the parts and plain file of the replaced archive that were
     * not rewritten are deleted, so a re-split into fewer parts leaves no stale `.00N` files.
     *
     * Returns the written file (the first part when split), or null if the user skipped.
     */
    suspend fun writeFileToVfsWithOptionalSplit(
        sourceFile: File,
        targetDir: VfsUri,
        archiveFileName: FileName,
        splitSizeBytes: Long?,
        vfsManager: VfsManager,
        conflictSession: ConflictSession? = null
    ): VfsUri? {
        val sourceLength = sourceFile.length()
        val split = splitSizeBytes != null && splitSizeBytes > 0L && sourceLength > splitSizeBytes
        val target = resolveArchiveOutput(
            sourceFile = sourceFile,
            targetDir = targetDir,
            archiveFileName = archiveFileName,
            split = split,
            vfsManager = vfsManager,
            conflictSession = conflictSession
        ) ?: return null
        val outputName = target.name
        target.replaced.firstOrNull { it.isDirectory }?.let {
            throw IOException("Cannot replace directory '${it.name}' with an archive")
        }

        val written = mutableSetOf<String>()
        val resultUri: VfsUri
        if (!split) {
            val targetUri = vfsManager.resolve(targetDir, outputName)
            withContext(Dispatchers.IO) {
                FileInputStream(sourceFile).use { input ->
                    vfsManager.openOutputStream(targetUri).use { output ->
                        copyStreamCancellable(input, output)
                    }
                }
            }
            written += outputName.value
            resultUri = targetUri
        } else {
            val partSize = splitSizeBytes
            val buffer = ByteArray(64 * 1024)
            var partIndex = 1
            var firstPartUri: VfsUri? = null
            withContext(Dispatchers.IO) {
                FileInputStream(sourceFile).use { input ->
                    var remaining = sourceLength
                    while (remaining > 0L) {
                        currentCoroutineContext().ensureActive()
                        val partName = splitPartName(outputName, partIndex++)
                        val partUri = vfsManager.resolve(targetDir, partName)
                        if (firstPartUri == null) firstPartUri = partUri
                        var partWritten = 0L
                        vfsManager.openOutputStream(partUri).use { out ->
                            while (partWritten < partSize && remaining > 0L) {
                                currentCoroutineContext().ensureActive()
                                val toRead =
                                    minOf(buffer.size.toLong(), partSize - partWritten).toInt()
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
                        written += partName.value
                    }
                }
            }
            resultUri = firstPartUri ?: vfsManager.resolve(targetDir, outputName)
        }

        // Only what existed before the write is removed, so files created concurrently survive.
        for (stale in target.replaced) {
            if (stale.name in written) continue
            currentCoroutineContext().ensureActive()
            if (vfsManager.exists(stale.uri)) vfsManager.delete(stale.uri)
        }
        return resultUri
    }

    private class ArchiveOutput(val name: FileName, val replaced: List<VfsNode>)

    /**
     * Picks the name to write under, asking [conflictSession] while the candidate is taken, the
     * same way [VfsManager] resolves copy targets. Returns null when the user skips.
     */
    private suspend fun resolveArchiveOutput(
        sourceFile: File,
        targetDir: VfsUri,
        archiveFileName: FileName,
        split: Boolean,
        vfsManager: VfsManager,
        conflictSession: ConflictSession?
    ): ArchiveOutput? {
        var candidate = archiveFileName
        while (true) {
            currentCoroutineContext().ensureActive()
            val siblings = listNames(vfsManager, targetDir)
            val existing = existingArchiveOutputs(vfsManager, targetDir, candidate, siblings)
            if (existing.isEmpty() || conflictSession == null) {
                return ArchiveOutput(candidate, existing)
            }

            val destination = existing.first()
            val source = VfsNode(
                uri = VfsUri.local(sourceFile.absolutePath),
                name = candidate.value,
                isDirectory = false,
                size = sourceFile.length(),
                lastModified = sourceFile.lastModified()
            )
            val suggested = generateArchiveAutoRename(vfsManager, targetDir, candidate, siblings)
            val resolved = conflictSession.resolve(
                source = source,
                destination = destination,
                suggestedAutoRename = suggested,
                isIdentical = {
                    // Only a plain archive replaced by a plain archive can be compared byte-wise.
                    !split && existing.size == 1 && destination.name == candidate.value &&
                        !destination.isDirectory &&
                        isSameContent(sourceFile, destination, vfsManager)
                }
            )
            when (resolved) {
                ResolvedConflict.Skip -> return null
                ResolvedConflict.Overwrite -> return ArchiveOutput(candidate, existing)
                is ResolvedConflict.Rename -> candidate = resolved.newName
            }
        }
    }

    /**
     * The plain file [name] and every `name.NNN` split part in [targetDir], plain file first.
     * `name` and `name.001` are also probed directly so case-insensitive filesystems and names
     * a provider hides from listings are still caught.
     */
    private suspend fun existingArchiveOutputs(
        vfsManager: VfsManager,
        targetDir: VfsUri,
        name: FileName,
        siblings: Map<String, VfsNode>
    ): List<VfsNode> {
        val result = linkedMapOf<String, VfsNode>()
        suspend fun probe(probeName: FileName) {
            val uri = vfsManager.resolve(targetDir, probeName)
            val node = siblings[probeName.value]
                ?: if (vfsManager.exists(uri)) {
                    vfsManager.stat(uri) ?: VfsNode(uri = uri, name = probeName.value, isDirectory = false)
                } else {
                    null
                }
            if (node != null) result[node.name] = node
        }
        probe(name)
        probe(splitPartName(name, 1))
        siblings.values
            .filter { splitPartIndex(name, it.name) != null }
            .sortedBy { splitPartIndex(name, it.name) }
            .forEach { result.putIfAbsent(it.name, it) }
        return result.values.toList()
    }

    private suspend fun listNames(vfsManager: VfsManager, dir: VfsUri): Map<String, VfsNode> =
        vfsManager.list(dir).filterNot { it.isParentEntry }.associateBy { it.name }

    /** Like [VfsManager.generateAutoRenameName], but a candidate is only free if no split part uses it either. */
    private suspend fun generateArchiveAutoRename(
        vfsManager: VfsManager,
        targetDir: VfsUri,
        name: FileName,
        siblings: Map<String, VfsNode>
    ): String {
        val original = name.value
        val dot = original.lastIndexOf('.')
        val (stem, ext) = if (dot > 0) original.substring(0, dot) to original.substring(dot) else original to ""
        var index = 1
        while (true) {
            val candidate = FileName.of("$stem ($index)$ext")
            if (existingArchiveOutputs(vfsManager, targetDir, candidate, siblings).isEmpty()) {
                return candidate.value
            }
            index++
        }
    }

    /**
     * Index of [candidate] as a split part of [archiveFileName], or null. Only names exactly as
     * [splitPartName] produces them count, so unrelated files like `name.0001` are never touched.
     */
    fun splitPartIndex(archiveFileName: FileName, candidate: String): Int? {
        val prefix = "${archiveFileName.value}."
        if (!candidate.startsWith(prefix)) return null
        val suffix = candidate.substring(prefix.length)
        if (suffix.length < 3 || suffix.any { it !in '0'..'9' }) return null
        val index = suffix.toIntOrNull()?.takeIf { it >= 1 } ?: return null
        return index.takeIf { splitPartName(archiveFileName, it).value == candidate }
    }

    private suspend fun isSameContent(
        file: File,
        node: VfsNode,
        vfsManager: VfsManager
    ): Boolean = withContext(Dispatchers.IO) {
        if (node.size != file.length()) return@withContext false
        FileInputStream(file).use { a ->
            vfsManager.openInputStream(node.uri).use { b ->
                val bufA = ByteArray(64 * 1024)
                val bufB = ByteArray(64 * 1024)
                var same = true
                while (same) {
                    currentCoroutineContext().ensureActive()
                    val readA = readFully(a, bufA)
                    val readB = readFully(b, bufB)
                    if (readA != readB) {
                        same = false
                    } else if (readA == 0) {
                        break
                    } else {
                        for (i in 0 until readA) {
                            if (bufA[i] != bufB[i]) {
                                same = false
                                break
                            }
                        }
                    }
                }
                same
            }
        }
    }

    /** Fills [buffer] unless the stream ends first; returns the byte count (0 at end of stream). */
    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read == -1) break
            total += read
        }
        return total
    }

    /** `name.001`, `name.002`, ...; ASCII digits regardless of the default locale. */
    fun splitPartName(archiveFileName: FileName, partIndex: Int): FileName =
        FileName.of("${archiveFileName.value}." + String.format(Locale.ROOT, "%03d", partIndex))

    /**
     * Canonical form of an archive entry path: `\` becomes `/` and empty or `.` segments are
     * dropped, so `./a//b` and `a\b` address `a/b`. `..` is deliberately kept so that unsafe
     * entries still fail [FileName.pathOrNull]. Returns null when nothing remains.
     */
    fun normalizeEntryPath(rawPath: String): String? {
        val segments = rawPath
            .replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty()) return null
        return segments.joinToString("/")
    }

    suspend fun copyStreamCancellable(
        input: InputStream,
        output: OutputStream,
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

    fun hasPrefix(header: ByteArray, length: Int, vararg expected: Int): Boolean {
        if (length < expected.size) return false
        for (i in expected.indices) {
            if ((header[i].toInt() and 0xFF) != expected[i]) return false
        }
        return true
    }
}