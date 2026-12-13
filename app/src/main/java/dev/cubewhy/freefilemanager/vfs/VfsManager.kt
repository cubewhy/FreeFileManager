package dev.cubewhy.freefilemanager.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

data class AutoBackupPolicy(
    val enabled: Boolean = false,
    val includeRemote: Boolean = false
)

interface VfsProvider {
    val scheme: String
    fun isWritable(uri: VfsUri): Boolean
    fun supportsChmod(uri: VfsUri): Boolean = false
    suspend fun list(uri: VfsUri): List<VfsNode>
    suspend fun stat(uri: VfsUri): VfsNode?
    suspend fun exists(uri: VfsUri): Boolean
    suspend fun openInputStream(uri: VfsUri): InputStream
    suspend fun openOutputStream(uri: VfsUri): OutputStream
    suspend fun createFile(parent: VfsUri, name: FileName): VfsUri
    suspend fun createDirectory(parent: VfsUri, name: FileName): VfsUri
    suspend fun delete(uri: VfsUri)
    suspend fun moveDirect(source: VfsUri, targetParent: VfsUri, newName: FileName): Boolean = false
    suspend fun chmod(uri: VfsUri, mode: Int, recursive: Boolean) {
        throw UnsupportedOperationException("Changing permissions is not supported on this filesystem")
    }

    fun parentOf(uri: VfsUri): VfsUri?
    fun resolve(parent: VfsUri, childName: FileName): VfsUri

    /**
     * The location [uri] really refers to, so that two URIs naming the same entry compare equal.
     * Providers whose URIs cannot alias may keep the identity default.
     */
    fun canonicalize(uri: VfsUri): VfsUri = uri

    suspend fun listLight(uri: VfsUri): List<VfsNode> = list(uri)
    suspend fun diskUsage(uri: VfsUri): DiskUsage? = null
    fun searchFastPath(request: dev.cubewhy.freefilemanager.search.SearchRequest):
            kotlinx.coroutines.flow.Flow<dev.cubewhy.freefilemanager.search.SearchProgressState>? =
        null

    fun supportsSymlinks(uri: VfsUri): Boolean = false

    /**
     * Whether the directory at [uri] has no entries at all. Providers whose [list] hides entries
     * (unsafe names, filtered archive paths, ...) must answer from the unfiltered listing, since a
     * move deletes the source directory recursively once this returns true.
     */
    suspend fun isDirectoryEmpty(uri: VfsUri): Boolean = list(uri).none { !it.isParentEntry }

    suspend fun readLink(uri: VfsUri): String? = null

    suspend fun createSymlink(parent: VfsUri, linkName: FileName, targetPath: String): VfsUri {
        throw UnsupportedOperationException("Symbolic links are not supported on this filesystem")
    }

    suspend fun calculateRemoteChecksum(
        uri: VfsUri,
        algorithm: dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
    ): String? = null

    suspend fun copyDirect(
        source: VfsUri,
        targetParent: VfsUri,
        newName: FileName,
        recursive: Boolean = false
    ): Boolean = false
}

class VfsManager {
    private val providers = mutableMapOf<String, VfsProvider>()

    @Volatile
    var autoBackupPolicy: AutoBackupPolicy = AutoBackupPolicy()

    fun register(provider: VfsProvider) {
        providers[provider.scheme] = provider
    }

    fun providerFor(uri: VfsUri): VfsProvider {
        return providers[uri.scheme]
            ?: throw IllegalArgumentException("No VFS provider registered for scheme: ${uri.scheme}")
    }

    fun isWritable(uri: VfsUri): Boolean = providerFor(uri).isWritable(uri)

    suspend fun list(uri: VfsUri): List<VfsNode> = providerFor(uri).list(uri)

    suspend fun exists(uri: VfsUri): Boolean = providerFor(uri).exists(uri)

    suspend fun openInputStream(uri: VfsUri): InputStream = providerFor(uri).openInputStream(uri)

    suspend fun openOutputStream(uri: VfsUri): OutputStream {
        createBackupIfNeeded(uri)
        return providerFor(uri).openOutputStream(uri)
    }

    private suspend fun createBackupIfNeeded(uri: VfsUri) = withContext(Dispatchers.IO) {
        val policy = autoBackupPolicy
        if (!policy.enabled) return@withContext
        if (uri.scheme == VfsUri.SCHEME_REMOTE && !policy.includeRemote) return@withContext
        if (uri.scheme == VfsUri.SCHEME_ARCHIVE) return@withContext

        val provider = providerFor(uri)
        if (!provider.isWritable(uri)) return@withContext

        val parent = provider.parentOf(uri) ?: return@withContext
        val fileName = runCatching { provider.stat(uri)?.name }.getOrNull()
            ?: uri.displayPath().trimEnd('/').substringAfterLast('/')
        if (fileName.isBlank() || fileName.endsWith(".bak", ignoreCase = true)) return@withContext

        val exists = runCatching { provider.exists(uri) }.getOrDefault(false)
        if (!exists) return@withContext

        val backupName = FileName.ofOrNull("$fileName.bak") ?: return@withContext
        val backupUri = provider.resolve(parent, backupName)

        runCatching {
            if (!provider.copyDirect(uri, parent, backupName, recursive = false)) {
                provider.openInputStream(uri).use { input ->
                    provider.openOutputStream(backupUri).use { output ->
                        input.copyTo(output, 64 * 1024)
                    }
                }
            }
        }
    }

    suspend fun createFile(parent: VfsUri, name: FileName): VfsUri =
        providerFor(parent).createFile(parent, name)

    suspend fun createDirectory(parent: VfsUri, name: FileName): VfsUri =
        providerFor(parent).createDirectory(parent, name)

    suspend fun delete(uri: VfsUri) = providerFor(uri).delete(uri)

    fun parentOf(uri: VfsUri): VfsUri? = providerFor(uri).parentOf(uri)

    fun resolve(parent: VfsUri, childName: FileName): VfsUri =
        providerFor(parent).resolve(parent, childName)

    private fun canonicalize(uri: VfsUri): VfsUri = providerFor(uri).canonicalize(uri)

    private fun isSameEntry(a: VfsUri, b: VfsUri): Boolean =
        a == b || canonicalize(a) == canonicalize(b)

    /** Whether canonical [uri] is [ancestor] itself or lies somewhere beneath it. */
    private fun isAtOrBelow(uri: VfsUri, ancestor: VfsUri): Boolean =
        generateSequence(uri, ::parentOf).any { it == ancestor }

    /** Whether [a] and [b] name the same entry or one contains the other, after resolving aliases. */
    fun overlaps(a: VfsUri, b: VfsUri): Boolean {
        val canonicalA = canonicalize(a)
        val canonicalB = canonicalize(b)
        return isAtOrBelow(canonicalA, canonicalB) || isAtOrBelow(canonicalB, canonicalA)
    }

    /** Copying or moving a directory into its own subtree would recurse until the disk is full. */
    private fun requireNotIntoItself(source: VfsNode, targetDir: VfsUri) {
        if (!source.isDirectory || source.isSymlink) return
        if (isAtOrBelow(canonicalize(targetDir), canonicalize(source.uri))) {
            throw java.io.IOException("Cannot copy or move '${source.name}' into itself")
        }
    }

    /** Replacing an ancestor of the source would delete the source along with it. */
    private fun requireTargetNotAncestor(source: VfsNode, targetUri: VfsUri) {
        // Canonicalize the parent, not the source: a symlink source lives where the link is.
        val sourceParent = parentOf(source.uri)?.let(::canonicalize) ?: return
        if (isAtOrBelow(sourceParent, canonicalize(targetUri))) {
            throw java.io.IOException("Cannot replace '${source.name}' with a directory that contains it")
        }
    }

    /**
     * The directory that [source]'s children should land in: [targetUri] itself when it already is
     * a directory, otherwise a fresh one after removing any non-directory occupying the name.
     */
    private suspend fun prepareDestinationDirectory(
        targetProvider: VfsProvider,
        targetDir: VfsUri,
        targetUri: VfsUri,
        resolvedName: FileName,
        targetExists: Boolean
    ): VfsUri {
        if (targetExists) {
            if (stat(targetUri)?.isDirectory == true) return targetUri
            targetProvider.delete(targetUri)
        }
        return targetProvider.createDirectory(targetDir, resolvedName)
    }

    suspend fun renameWithProgress(
        source: VfsNode,
        requestedName: String,
        conflictSession: dev.cubewhy.freefilemanager.task.ConflictSession,
        onProgress: (currentName: String, bytesDelta: Long) -> Unit
    ): VfsUri? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val newName = FileName.of(requestedName.trim())
        if (newName.value == source.name) return@withContext source.uri

        val parentUri = parentOf(source.uri)
            ?: throw UnsupportedOperationException("Cannot rename root directory")
        val provider = providerFor(parentUri)
        if (!provider.isWritable(parentUri) || !provider.isWritable(source.uri)) {
            throw UnsupportedOperationException("Filesystem is read-only")
        }

        val isCaseOnlySelfRename = newName.value.equals(source.name, ignoreCase = true) &&
                runCatching { listLight(parentUri).none { it.name == newName.value } }.getOrDefault(false)

        if (isCaseOnlySelfRename) {
            val targetUri = provider.resolve(parentUri, newName)
            if (!provider.moveDirect(source.uri, parentUri, newName)) {
                val tempName = FileName.of(".ffm_case_${System.nanoTime()}")
                if (provider.moveDirect(source.uri, parentUri, tempName)) {
                    val tempUri = provider.resolve(parentUri, tempName)
                    if (!provider.moveDirect(tempUri, parentUri, newName)) {
                        provider.moveDirect(tempUri, parentUri, FileName.of(source.name))
                        throw java.io.IOException("Failed to rename: ${source.name}")
                    }
                } else {
                    throw java.io.IOException("Failed to rename: ${source.name}")
                }
            }
            onProgress(newName.value, source.size.coerceAtLeast(1L))
            return@withContext targetUri
        }

        val resolvedName = resolveTargetName(
            source = source,
            targetDir = parentUri,
            conflictSession = conflictSession,
            initialName = newName
        ) ?: return@withContext null

        val targetUri = provider.resolve(parentUri, resolvedName)
        if (isSameEntry(source.uri, targetUri)) return@withContext source.uri

        val targetExists = provider.exists(targetUri)
        val targetIsDir = targetExists && (stat(targetUri)?.isDirectory == true)

        if (!((source.isDirectory && !source.isSymlink) && targetIsDir)) {
            if (targetExists) {
                provider.delete(targetUri)
            }
            if (provider.moveDirect(source.uri, parentUri, resolvedName)) {
                onProgress(resolvedName.value, source.size.coerceAtLeast(1L))
                return@withContext targetUri
            }
        }

        if (source.isSymlink) {
            copySymlink(source, parentUri, provider, resolvedName, onProgress)
            delete(source.uri)
            return@withContext targetUri
        }

        if (source.isDirectory) {
            // A non-directory target was already deleted above, so only a directory remains to merge into.
            val destDir =
                if (targetIsDir) targetUri else provider.createDirectory(parentUri, resolvedName)
            val children = list(source.uri).filterNot { it.isParentEntry }
            for (child in children) {
                moveWithProgress(child, destDir, conflictSession, onProgress)
            }
            if (providerFor(source.uri).isDirectoryEmpty(source.uri)) {
                delete(source.uri)
            }
        } else {
            val buffer = ByteArray(64 * 1024)
            openInputStream(source.uri).use { input ->
                provider.openOutputStream(targetUri).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        onProgress(resolvedName.value, read.toLong())
                    }
                }
            }
            delete(source.uri)
        }
        targetUri
    }

    suspend fun calculateTotalBytes(nodes: List<VfsNode>): Long = withContext(Dispatchers.IO) {
        var total = 0L
        for (node in nodes) {
            currentCoroutineContext().ensureActive()
            if (node.isSymlink) {
                total += 1L
            } else if (node.isDirectory) {
                val children = list(node.uri).filterNot { it.isParentEntry }
                total += calculateTotalBytes(children)
            } else {
                total += node.size.coerceAtLeast(0L)
            }
        }
        total
    }

    fun supportsChmod(uri: VfsUri): Boolean = providerFor(uri).supportsChmod(uri)

    suspend fun stat(uri: VfsUri): VfsNode? = providerFor(uri).stat(uri)

    suspend fun chmod(uri: VfsUri, mode: Int, recursive: Boolean) =
        providerFor(uri).chmod(uri, mode, recursive)

    suspend fun generateAutoRenameName(
        parent: VfsUri,
        originalName: String,
        isDirectory: Boolean
    ): String {
        val (stem, ext) = if (!isDirectory) {
            val dot = originalName.lastIndexOf('.')
            if (dot > 0) {
                originalName.substring(0, dot) to originalName.substring(dot)
            } else {
                originalName to ""
            }
        } else {
            originalName to ""
        }

        var index = 1
        while (true) {
            val candidate = "$stem ($index)$ext"
            if (!exists(resolve(parent, FileName.of(candidate)))) {
                return candidate
            }
            index++
        }
    }

    suspend fun areFilesIdentical(a: VfsNode, b: VfsNode): Boolean = withContext(Dispatchers.IO) {
        if (a.isSymlink || b.isSymlink) {
            if (!a.isSymlink || !b.isSymlink) return@withContext false
            val targetA = a.symlinkTarget ?: readLink(a.uri)
            val targetB = b.symlinkTarget ?: readLink(b.uri)
            return@withContext targetA != null && targetA == targetB
        }
        if (a.isDirectory || b.isDirectory) return@withContext false
        if (a.uri == b.uri) return@withContext true
        if (a.size != b.size) return@withContext false

        val bufA = ByteArray(64 * 1024)
        val bufB = ByteArray(64 * 1024)
        openInputStream(a.uri).use { inA ->
            openInputStream(b.uri).use { inB ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val readA = readFully(inA, bufA)
                    val readB = readFully(inB, bufB)
                    if (readA != readB) return@withContext false
                    if (readA == 0) break
                    for (i in 0 until readA) {
                        if (bufA[i] != bufB[i]) return@withContext false
                    }
                }
            }
        }
        true
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read == -1) break
            offset += read
        }
        return offset
    }

    suspend fun copyWithProgress(
        source: VfsNode,
        targetDir: VfsUri,
        conflictSession: dev.cubewhy.freefilemanager.task.ConflictSession,
        onProgress: (currentName: String, bytesDelta: Long) -> Unit
    ): Unit = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val targetProvider = providerFor(targetDir)
        if (!targetProvider.isWritable(targetDir)) {
            throw UnsupportedOperationException("Target filesystem is read-only")
        }
        requireNotIntoItself(source, targetDir)

        val resolvedName =
            resolveTargetName(source, targetDir, conflictSession) ?: return@withContext
        val targetUri = targetProvider.resolve(targetDir, resolvedName)
        if (isSameEntry(source.uri, targetUri)) {
            onProgress(source.name, source.size.coerceAtLeast(0L))
            return@withContext
        }
        requireTargetNotAncestor(source, targetUri)

        if (source.isSymlink) {
            copySymlink(source, targetDir, targetProvider, resolvedName, onProgress)
            return@withContext
        }

        val targetExists = targetProvider.exists(targetUri)
        if (source.uri.scheme == targetDir.scheme) {
            val canServerCopy = !source.isDirectory || !targetExists
            if (canServerCopy &&
                targetProvider.copyDirect(source.uri, targetDir, resolvedName, source.isDirectory)
            ) {
                onProgress(resolvedName.value, source.size.coerceAtLeast(1L))
                return@withContext
            }
        }

        if (source.isDirectory) {
            val destDir = prepareDestinationDirectory(
                targetProvider, targetDir, targetUri, resolvedName, targetExists
            )
            val children = list(source.uri).filterNot { it.isParentEntry }
            for (child in children) {
                copyWithProgress(child, destDir, conflictSession, onProgress)
            }
        } else {
            val buffer = ByteArray(64 * 1024)
            openInputStream(source.uri).use { input ->
                targetProvider.openOutputStream(targetUri).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        onProgress(resolvedName.value, read.toLong())
                    }
                }
            }
        }
    }

    suspend fun moveWithProgress(
        source: VfsNode,
        targetDir: VfsUri,
        conflictSession: dev.cubewhy.freefilemanager.task.ConflictSession,
        onProgress: (currentName: String, bytesDelta: Long) -> Unit
    ): Unit = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val sourceProvider = providerFor(source.uri)
        val targetProvider = providerFor(targetDir)
        if (!targetProvider.isWritable(targetDir) || !sourceProvider.isWritable(source.uri)) {
            throw UnsupportedOperationException("Filesystem is read-only")
        }
        requireNotIntoItself(source, targetDir)

        val resolvedName =
            resolveTargetName(source, targetDir, conflictSession) ?: return@withContext
        val targetUri = targetProvider.resolve(targetDir, resolvedName)
        if (isSameEntry(source.uri, targetUri)) {
            onProgress(source.name, source.size.coerceAtLeast(0L))
            return@withContext
        }
        requireTargetNotAncestor(source, targetUri)

        val targetExists = targetProvider.exists(targetUri)
        if (source.uri.scheme == targetDir.scheme && !((source.isDirectory && !source.isSymlink) && targetExists)) {
            if (targetExists) {
                targetProvider.delete(targetUri)
            }
            if (sourceProvider.moveDirect(source.uri, targetDir, resolvedName)) {
                onProgress(resolvedName.value, source.size.coerceAtLeast(1L))
                return@withContext
            }
        }

        if (source.isSymlink) {
            copySymlink(source, targetDir, targetProvider, resolvedName, onProgress)
            delete(source.uri)
            return@withContext
        }

        if (source.isDirectory) {
            val destDir = prepareDestinationDirectory(
                targetProvider, targetDir, targetUri, resolvedName, targetExists
            )
            val children = list(source.uri).filterNot { it.isParentEntry }
            for (child in children) {
                moveWithProgress(child, destDir, conflictSession, onProgress)
            }
            // Children the provider hides from list() were not moved; keep the source if any remain.
            if (sourceProvider.isDirectoryEmpty(source.uri)) {
                delete(source.uri)
            }
        } else {
            val buffer = ByteArray(64 * 1024)
            openInputStream(source.uri).use { input ->
                targetProvider.openOutputStream(targetUri).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        onProgress(resolvedName.value, read.toLong())
                    }
                }
            }
            delete(source.uri)
        }
    }

    private suspend fun copySymlink(
        source: VfsNode,
        targetDir: VfsUri,
        targetProvider: VfsProvider,
        resolvedName: FileName,
        onProgress: (currentName: String, bytesDelta: Long) -> Unit
    ) {
        val targetUri = targetProvider.resolve(targetDir, resolvedName)
        if (isSameEntry(source.uri, targetUri)) {
            onProgress(resolvedName.value, 1L)
            return
        }
        val linkTarget = source.symlinkTarget ?: readLink(source.uri)
        if (linkTarget != null && targetProvider.supportsSymlinks(targetDir)) {
            if (targetProvider.exists(targetUri)) {
                targetProvider.delete(targetUri)
            }
            try {
                targetProvider.createSymlink(targetDir, resolvedName, linkTarget)
                onProgress(resolvedName.value, 1L)
                return
            } catch (e: java.io.IOException) {
                if (source.isBrokenSymlink || source.isDirectory) {
                    throw e
                }
            }
        }
        if (source.isBrokenSymlink) {
            throw java.io.IOException("Cannot copy broken symlink to this filesystem: ${source.name}")
        }
        if (source.isDirectory) {
            throw java.io.IOException("Cannot copy directory symlink to a filesystem that does not support symlinks: ${source.name}")
        }
        val buffer = ByteArray(64 * 1024)
        openInputStream(source.uri).use { input ->
            targetProvider.openOutputStream(targetUri).use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    onProgress(resolvedName.value, read.toLong())
                }
            }
        }
    }

    private suspend fun resolveTargetName(
        source: VfsNode,
        targetDir: VfsUri,
        conflictSession: dev.cubewhy.freefilemanager.task.ConflictSession,
        initialName: FileName = FileName.of(source.name)
    ): FileName? {
        var candidateName = initialName
        while (true) {
            val candidateUri = resolve(targetDir, candidateName)
            if (!exists(candidateUri)) return candidateName

            val existingNode = stat(candidateUri) ?: VfsNode(
                uri = candidateUri,
                name = candidateName.value,
                isDirectory = source.isDirectory
            )
            val suggested = generateAutoRenameName(targetDir, candidateName.value, source.isDirectory)
            when (
                val resolved = conflictSession.resolve(
                    source = source,
                    destination = existingNode,
                    suggestedAutoRename = suggested,
                    isIdentical = { areFilesIdentical(source, existingNode) }
                )
            ) {
                dev.cubewhy.freefilemanager.task.ResolvedConflict.Skip -> return null
                dev.cubewhy.freefilemanager.task.ResolvedConflict.Overwrite -> return candidateName
                is dev.cubewhy.freefilemanager.task.ResolvedConflict.Rename -> {
                    candidateName = resolved.newName
                }
            }
        }
    }

    fun supportsSymlinks(uri: VfsUri): Boolean = providerFor(uri).supportsSymlinks(uri)

    suspend fun readLink(uri: VfsUri): String? = providerFor(uri).readLink(uri)

    suspend fun createSymlink(parent: VfsUri, linkName: FileName, targetPath: String): VfsUri =
        providerFor(parent).createSymlink(parent, linkName, targetPath)

    suspend fun resolveSymlinkTarget(node: VfsNode): VfsUri? {
        val rawTarget = node.symlinkTarget ?: readLink(node.uri) ?: return null
        return when (node.uri.scheme) {
            VfsUri.SCHEME_LOCAL -> {
                val combined = if (rawTarget.startsWith("/")) {
                    rawTarget
                } else {
                    val parentPath = java.io.File(node.uri.path).parent ?: "/"
                    if (parentPath == "/") "/$rawTarget" else "$parentPath/$rawTarget"
                }
                VfsUri.local(normalizePosixPath(combined))
            }

            VfsUri.SCHEME_REMOTE -> {
                val slash = node.uri.path.indexOf('/')
                val configId = if (slash >= 0) node.uri.path.substring(0, slash) else node.uri.path
                val currentRel = if (slash >= 0) node.uri.path.substring(slash + 1).trim('/') else ""
                val combined = if (rawTarget.startsWith("/")) {
                    rawTarget
                } else {
                    val parentRel = if ('/' in currentRel) currentRel.substringBeforeLast('/') else ""
                    if (parentRel.isEmpty()) "/$rawTarget" else "/$parentRel/$rawTarget"
                }
                val normalizedRel = normalizePosixPath(combined).trim('/')
                VfsUri.remote(configId, normalizedRel)
            }

            else -> null
        }
    }

    private fun normalizePosixPath(path: String): String {
        val stack = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
    }

    suspend fun listLight(uri: VfsUri): List<VfsNode> = providerFor(uri).listLight(uri)
    suspend fun diskUsage(uri: VfsUri): DiskUsage? = providerFor(uri).diskUsage(uri)

    fun searchFastPath(request: dev.cubewhy.freefilemanager.search.SearchRequest):
            kotlinx.coroutines.flow.Flow<dev.cubewhy.freefilemanager.search.SearchProgressState>? =
        providerFor(request.rootUri).searchFastPath(request)

    fun parseRelativeSegments(rawInput: String): List<FileName>? {
        val trimmed = rawInput.trim()
        if (trimmed.startsWith("/")) return null
        val withoutTrailing = trimmed.trimEnd('/')
        if (withoutTrailing.isEmpty()) return null
        return FileName.pathOrNull(withoutTrailing)
    }

    suspend fun validateCreatePath(parent: VfsUri, rawInput: String): CreatePathCheck {
        if (rawInput.trim().isEmpty()) return CreatePathCheck.Empty
        val segments = parseRelativeSegments(rawInput) ?: return CreatePathCheck.InvalidPath

        var current = parent
        for (i in 0 until segments.lastIndex) {
            val seg = segments[i]
            val next = resolve(current, seg)
            val existing = stat(next)
            if (existing != null) {
                if (!existing.isDirectory) {
                    return CreatePathCheck.IntermediateIsFile(seg.value)
                }
            } else {
                return CreatePathCheck.Available
            }
            current = next
        }

        val targetUri = resolve(current, segments.last())
        val existingTarget = stat(targetUri) ?: return CreatePathCheck.Available
        return if (existingTarget.isDirectory) {
            CreatePathCheck.TargetDirectoryExists
        } else {
            CreatePathCheck.TargetFileExists
        }
    }

    suspend fun createNestedEntry(
        parent: VfsUri,
        rawInput: String,
        isDirectory: Boolean
    ): CreateEntryResult = withContext(Dispatchers.IO) {
        if (!isWritable(parent)) {
            throw UnsupportedOperationException("Target filesystem is read-only")
        }
        val trimmed = rawInput.trim()
        if (!isDirectory && trimmed.endsWith("/")) {
            throw IllegalArgumentException("Invalid file path: $rawInput")
        }
        val segments = parseRelativeSegments(trimmed)
            ?: throw IllegalArgumentException("Invalid path: $rawInput")

        val topLevelUri = resolve(parent, segments.first())
        var current = parent

        for (i in 0 until segments.lastIndex) {
            val seg = segments[i]
            val next = resolve(current, seg)
            val existing = stat(next)
            if (existing != null) {
                if (!existing.isDirectory) {
                    throw java.io.IOException("Cannot create directory over existing file: $seg")
                }
            } else {
                createDirectory(current, seg)
            }
            current = next
        }

        val leafName = segments.last()
        val targetUri = resolve(current, leafName)
        val existingTarget = stat(targetUri)

        if (isDirectory) {
            if (existingTarget != null) {
                if (existingTarget.isDirectory) {
                    return@withContext CreateEntryResult(
                        targetUri = targetUri,
                        topLevelUri = topLevelUri,
                        alreadyExisted = true
                    )
                }
                throw java.io.IOException("File already exists: $leafName")
            }
            val created = createDirectory(current, leafName)
            CreateEntryResult(
                targetUri = created,
                topLevelUri = topLevelUri,
                alreadyExisted = false
            )
        } else {
            if (existingTarget != null) {
                throw java.io.IOException("File already exists: $leafName")
            }
            val created = createFile(current, leafName)
            CreateEntryResult(
                targetUri = created,
                topLevelUri = topLevelUri,
                alreadyExisted = false
            )
        }
    }

    suspend fun calculateRemoteChecksum(
        uri: VfsUri,
        algorithm: dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
    ): String? = providerFor(uri).calculateRemoteChecksum(uri, algorithm)
}
