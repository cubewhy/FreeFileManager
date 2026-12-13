package dev.cubewhy.freefilemanager.vfs

import dev.cubewhy.freefilemanager.archive.ArchiveBackend
import dev.cubewhy.freefilemanager.archive.ArchiveEntryInfo
import dev.cubewhy.freefilemanager.archive.ArchivePasswordCancelledException
import dev.cubewhy.freefilemanager.archive.ArchivePasswordManager
import dev.cubewhy.freefilemanager.archive.ArchivePasswordRequiredException
import dev.cubewhy.freefilemanager.archive.ArchiveRegistry
import dev.cubewhy.freefilemanager.archive.ArchiveUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

class ArchiveVfsProvider(
    private val vfsManager: VfsManager,
    private val archiveRegistry: ArchiveRegistry,
    private val cacheDir: File
) : VfsProvider {

    override val scheme: String = VfsUri.SCHEME_ARCHIVE

    private data class ParsedArchiveUri(
        val hostUri: VfsUri,
        val innerPath: String
    )

    /**
     * [entries] is what the VFS exposes; [rawEntries] also keeps the entries [hasSafePath] hides,
     * so callers that must not mistake a directory for empty can still see them.
     */
    data class CachedArchiveEntries(
        val size: Long,
        val lastModified: Long,
        val rawEntries: List<ArchiveEntryInfo>,
        val entries: List<ArchiveEntryInfo>
    )

    private val entryCache = ConcurrentHashMap<VfsUri, CachedArchiveEntries>()

    private fun parse(uri: VfsUri): ParsedArchiveUri {
        val idx = uri.path.lastIndexOf(VfsUri.ARCHIVE_SEPARATOR)
        if (idx < 0) {
            throw IllegalArgumentException("Invalid archive URI: ${uri.toUriString()}")
        }
        val host = VfsUri.parse(uri.path.substring(0, idx))
        val inner = uri.path.substring(idx + VfsUri.ARCHIVE_SEPARATOR.length).trim('/')
        return ParsedArchiveUri(host, inner)
    }

    private fun requireBackend(hostUri: VfsUri, hostFile: File): ArchiveBackend {
        return archiveRegistry.resolveReadable(hostFile, hostUri.path)
            ?: throw UnsupportedOperationException("Unsupported archive format: ${hostUri.displayPath()}")
    }

    override fun isWritable(uri: VfsUri): Boolean {
        val parsed = parse(uri)
        if (parsed.hostUri.scheme != VfsUri.SCHEME_LOCAL) return false
        val file = File(parsed.hostUri.path)
        return file.canWrite() &&
                archiveRegistry.resolveReadable(file, parsed.hostUri.path)?.canModify(file) == true
    }

    private suspend fun resolveHostFile(hostUri: VfsUri): Pair<File, Boolean> {
        if (hostUri.scheme == VfsUri.SCHEME_LOCAL) {
            val direct = File(hostUri.path)
            if (direct.canRead()) return direct to false
        }
        val temp = withContext(Dispatchers.IO) {
            File.createTempFile("vfs_archive_", ".tmp", cacheDir)
        }
        try {
            vfsManager.openInputStream(hostUri).use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            return temp to true
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private suspend fun readAllEntries(hostUri: VfsUri): List<ArchiveEntryInfo> =
        readEntries(hostUri).entries

    private suspend fun readEntries(hostUri: VfsUri): CachedArchiveEntries {
        val hostStat = runCatching { vfsManager.stat(hostUri) }.getOrNull()
        val cached = entryCache[hostUri]
        if (cached != null &&
            hostStat != null &&
            hostStat.size > 0L &&
            cached.size == hostStat.size &&
            cached.lastModified == hostStat.lastModified
        ) {
            return cached
        }

        val archiveName = hostUri.displayPath().substringAfterLast('/')
        val (file, isTemp) = resolveHostFile(hostUri)
        return try {
            val backend = requireBackend(hostUri, file)
            val rawEntries = withArchivePassword(hostUri, archiveName) { password ->
                backend.readEntries(file, archiveName, password)
            }
            val result = CachedArchiveEntries(
                size = hostStat?.size ?: 0L,
                lastModified = hostStat?.lastModified ?: 0L,
                rawEntries = rawEntries,
                entries = rawEntries.filter { it.hasSafePath() }
            )
            if (hostStat != null && hostStat.size > 0L) {
                entryCache[hostUri] = result
            }
            result
        } finally {
            if (isTemp) file.delete()
        }
    }

    override suspend fun list(uri: VfsUri): List<VfsNode> = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val entries = readAllEntries(parsed.hostUri)
        val prefix = if (parsed.innerPath.isEmpty()) "" else "${parsed.innerPath}/"
        val children = linkedMapOf<String, VfsNode>()

        for ((path, isDirectory, size, lastModified) in entries) {
            val clean = path.trim('/')
            if (clean.isEmpty()) continue
            if (prefix.isNotEmpty() && !clean.startsWith(prefix)) continue

            val relative = clean.removePrefix(prefix)
            if (relative.isEmpty()) continue

            val slashIndex = relative.indexOf('/')
            if (slashIndex >= 0) {
                val dirName = relative.substring(0, slashIndex)
                val childInner = if (prefix.isEmpty()) dirName else "$prefix$dirName"
                children.putIfAbsent(
                    dirName,
                    VfsNode(
                        uri = VfsUri.archive(parsed.hostUri, childInner),
                        name = dirName,
                        isDirectory = true,
                        size = 0L,
                        lastModified = lastModified
                    )
                )
            } else {
                val childInner = if (prefix.isEmpty()) relative else "$prefix$relative"
                val existing = children[relative]
                if (existing == null || !existing.isDirectory) {
                    children[relative] = VfsNode(
                        uri = VfsUri.archive(parsed.hostUri, childInner),
                        name = relative,
                        isDirectory = isDirectory,
                        size = if (isDirectory) 0L else size,
                        lastModified = lastModified
                    )
                }
            }
        }

        children.values.toList()
    }

    /** Consults unfiltered entries, so a directory holding only hidden (unsafe) paths is not empty. */
    override suspend fun isDirectoryEmpty(uri: VfsUri): Boolean = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val prefix = if (parsed.innerPath.isEmpty()) "" else "${parsed.innerPath}/"
        readEntries(parsed.hostUri).rawEntries.none { entry ->
            val clean = ArchiveUtils.normalizeEntryPath(entry.path) ?: return@none false
            clean.startsWith(prefix)
        }
    }

    override suspend fun stat(uri: VfsUri): VfsNode? = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        if (parsed.innerPath.isEmpty()) {
            return@withContext VfsNode(uri = uri, name = "", isDirectory = true)
        }
        val allEntries = readAllEntries(parsed.hostUri)
        val exact = allEntries.firstOrNull { it.path.trim('/') == parsed.innerPath }
        if (exact != null) {
            return@withContext VfsNode(
                uri = uri,
                name = parsed.innerPath.substringAfterLast('/'),
                isDirectory = exact.isDirectory,
                size = if (exact.isDirectory) 0L else exact.size,
                lastModified = exact.lastModified
            )
        }
        val dirPrefix = "${parsed.innerPath}/"
        if (allEntries.any { it.path.trim('/').startsWith(dirPrefix) }) {
            return@withContext VfsNode(
                uri = uri,
                name = parsed.innerPath.substringAfterLast('/'),
                isDirectory = true
            )
        }
        null
    }

    override suspend fun exists(uri: VfsUri): Boolean = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        if (parsed.innerPath.isEmpty()) return@withContext vfsManager.exists(parsed.hostUri)
        val entries = readAllEntries(parsed.hostUri)
        val dirPrefix = "${parsed.innerPath}/"
        entries.any {
            val clean = it.path.trim('/')
            clean == parsed.innerPath || clean.startsWith(dirPrefix)
        }
    }

    override suspend fun openInputStream(uri: VfsUri): InputStream = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val archiveName = parsed.hostUri.displayPath().substringAfterLast('/')
        val (file, isTemp) = resolveHostFile(parsed.hostUri)
        try {
            val backend = requireBackend(parsed.hostUri, file)
            val raw = withArchivePassword(parsed.hostUri, archiveName) { password ->
                backend.openEntryStream(file, parsed.innerPath, password)
            }
            if (!isTemp) return@withContext raw
            object : FilterInputStream(raw) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        file.delete()
                    }
                }
            }
        } catch (t: Throwable) {
            if (isTemp) file.delete()
            throw t
        }
    }

    override suspend fun openOutputStream(uri: VfsUri): OutputStream = withContext(Dispatchers.IO) {
        if (!isWritable(uri)) {
            throw UnsupportedOperationException("Archive format is read-only")
        }
        val parsed = parse(uri)
        val hostFile = File(parsed.hostUri.path)
        val backend = requireBackend(parsed.hostUri, hostFile)
        object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                backend.writeEntry(hostFile, parsed.innerPath, toByteArray())
                entryCache.remove(parsed.hostUri)
            }
        }
    }

    override suspend fun createFile(parent: VfsUri, name: FileName): VfsUri =
        withContext(Dispatchers.IO) {
            if (!isWritable(parent)) throw UnsupportedOperationException("Archive format is read-only")
            val target = resolve(parent, name)
            val parsed = parse(target)
            val hostFile = File(parsed.hostUri.path)
            val backend = requireBackend(parsed.hostUri, hostFile)
            backend.writeEntry(File(parsed.hostUri.path), parsed.innerPath, ByteArray(0))
            entryCache.remove(parsed.hostUri)
            target
        }

    override suspend fun createDirectory(parent: VfsUri, name: FileName): VfsUri =
        withContext(Dispatchers.IO) {
            if (!isWritable(parent)) throw UnsupportedOperationException("Archive format is read-only")
            val target = resolve(parent, name)
            val parsed = parse(target)
            val hostFile = File(parsed.hostUri.path)
            val backend = requireBackend(parsed.hostUri, hostFile)
            backend.createDirectory(File(parsed.hostUri.path), parsed.innerPath)
            entryCache.remove(parsed.hostUri)
            target
        }

    override suspend fun delete(uri: VfsUri) {
        withContext(Dispatchers.IO) {
            if (!isWritable(uri)) throw UnsupportedOperationException("Archive format is read-only")
            val parsed = parse(uri)
            val hostFile = File(parsed.hostUri.path)
            val backend = requireBackend(parsed.hostUri, hostFile)
            backend.deleteEntry(File(parsed.hostUri.path), parsed.innerPath)
            entryCache.remove(parsed.hostUri)
        }
    }

    override suspend fun diskUsage(uri: VfsUri): DiskUsage? =
        vfsManager.diskUsage(parse(uri).hostUri)

    override fun parentOf(uri: VfsUri): VfsUri? {
        val parsed = parse(uri)
        if (parsed.innerPath.isEmpty()) {
            return vfsManager.parentOf(parsed.hostUri)
        }
        val slash = parsed.innerPath.lastIndexOf('/')
        val parentInner = if (slash >= 0) parsed.innerPath.substring(0, slash) else ""
        return VfsUri.archive(parsed.hostUri, parentInner)
    }

    override fun resolve(parent: VfsUri, childName: FileName): VfsUri {
        val parsed = parse(parent)
        val childInner =
            if (parsed.innerPath.isEmpty()) childName.value else "${parsed.innerPath}/${childName.value}"
        return VfsUri.archive(parsed.hostUri, childInner)
    }

    /** Entry paths are attacker-controlled; anything that is not a chain of [FileName]s is hidden. */
    private fun ArchiveEntryInfo.hasSafePath(): Boolean =
        FileName.pathOrNull(path.trim('/')) != null

    private suspend fun <T> withArchivePassword(
        hostUri: VfsUri,
        archiveName: String,
        block: suspend (password: String?) -> T
    ): T {
        var currentPassword = ArchivePasswordManager.getPassword(hostUri)
        var fromCache = currentPassword != null

        while (true) {
            try {
                val result = block(currentPassword)
                if (currentPassword != null && !fromCache) {
                    ArchivePasswordManager.rememberPassword(hostUri, currentPassword)
                }
                return result
            } catch (e: ArchivePasswordRequiredException) {
                val rejected = currentPassword
                if (fromCache) {
                    ArchivePasswordManager.forgetPassword(hostUri)
                    fromCache = false
                }
                val entered = ArchivePasswordManager.requestPassword(
                    hostUri = hostUri,
                    archiveName = archiveName,
                    wrongPassword = e.wrongPassword,
                    rejectedPassword = rejected
                ) ?: throw ArchivePasswordCancelledException()
                currentPassword = entered
                fromCache = false
            }
        }
    }
}