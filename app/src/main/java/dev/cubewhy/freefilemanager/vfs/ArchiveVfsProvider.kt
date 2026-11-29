package dev.cubewhy.freefilemanager.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class ArchiveVfsProvider(
    private val vfsManager: VfsManager,
    private val cacheDir: File
) : VfsProvider {

    override val scheme: String = VfsUri.SCHEME_ARCHIVE

    private data class ParsedArchiveUri(
        val hostUri: VfsUri,
        val innerPath: String
    )

    private data class RawArchiveEntry(
        val path: String,
        val isDirectory: Boolean,
        val size: Long,
        val lastModified: Long
    )

    private enum class ArchiveType { ZIP, TAR, TAR_GZ, SEVEN_Z }

    private fun parse(uri: VfsUri): ParsedArchiveUri {
        val idx = uri.path.lastIndexOf(VfsUri.ARCHIVE_SEPARATOR)
        if (idx < 0) {
            throw IllegalArgumentException("Invalid archive URI: ${uri.toUriString()}")
        }
        val host = VfsUri.parse(uri.path.substring(0, idx))
        val inner = uri.path.substring(idx + VfsUri.ARCHIVE_SEPARATOR.length).trim('/')
        return ParsedArchiveUri(host, inner)
    }

    private fun detectType(hostUri: VfsUri): ArchiveType {
        val lower = hostUri.path.lowercase()
        return when {
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> ArchiveType.TAR_GZ
            lower.endsWith(".tar") -> ArchiveType.TAR
            lower.endsWith(".7z") -> ArchiveType.SEVEN_Z
            else -> ArchiveType.ZIP
        }
    }

    private suspend fun resolveHostFile(hostUri: VfsUri): Pair<File, Boolean> {
        if (hostUri.scheme == VfsUri.SCHEME_LOCAL) {
            return File(hostUri.path) to false
        }
        val temp = File.createTempFile("vfs_archive_", ".tmp", cacheDir)
        vfsManager.openInputStream(hostUri).use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        }
        return temp to true
    }

    override fun isWritable(uri: VfsUri): Boolean {
        val parsed = parse(uri)
        return parsed.hostUri.scheme == VfsUri.SCHEME_LOCAL && detectType(parsed.hostUri) == ArchiveType.ZIP
    }

    override suspend fun list(uri: VfsUri): List<VfsNode> = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val entries = readAllEntries(parsed.hostUri)
        val prefix = if (parsed.innerPath.isEmpty()) "" else "${parsed.innerPath}/"
        val children = linkedMapOf<String, VfsNode>()

        for (entry in entries) {
            val clean = entry.path.trim('/')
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
                        lastModified = entry.lastModified
                    )
                )
            } else {
                val childInner = if (prefix.isEmpty()) relative else "$prefix$relative"
                val existing = children[relative]
                if (existing == null || !existing.isDirectory) {
                    children[relative] = VfsNode(
                        uri = VfsUri.archive(parsed.hostUri, childInner),
                        name = relative,
                        isDirectory = entry.isDirectory,
                        size = if (entry.isDirectory) 0L else entry.size,
                        lastModified = entry.lastModified
                    )
                }
            }
        }

        children.values.toList()
    }

    private suspend fun readAllEntries(hostUri: VfsUri): List<RawArchiveEntry> {
        val (file, isTemp) = resolveHostFile(hostUri)
        val list = mutableListOf<RawArchiveEntry>()
        try {
            when (detectType(hostUri)) {
                ArchiveType.ZIP -> {
                    ZipFile.builder().setFile(file).get().use { zip ->
                        val enumeration = zip.entries
                        while (enumeration.hasMoreElements()) {
                            currentCoroutineContext().ensureActive()
                            val e = enumeration.nextElement()
                            list.add(RawArchiveEntry(e.name, e.isDirectory, e.size.coerceAtLeast(0L), e.time))
                        }
                    }
                }
                ArchiveType.TAR -> {
                    TarArchiveInputStream(BufferedInputStream(FileInputStream(file))).use { tar ->
                        var e = tar.nextEntry
                        while (e != null) {
                            currentCoroutineContext().ensureActive()
                            list.add(RawArchiveEntry(e.name, e.isDirectory, e.size.coerceAtLeast(0L), e.modTime.time))
                            e = tar.nextEntry
                        }
                    }
                }
                ArchiveType.TAR_GZ -> {
                    TarArchiveInputStream(
                        GzipCompressorInputStream(BufferedInputStream(FileInputStream(file)))
                    ).use { tar ->
                        var e = tar.nextEntry
                        while (e != null) {
                            currentCoroutineContext().ensureActive()
                            list.add(RawArchiveEntry(e.name, e.isDirectory, e.size.coerceAtLeast(0L), e.modTime.time))
                            e = tar.nextEntry
                        }
                    }
                }
                ArchiveType.SEVEN_Z -> {
                    SevenZFile.builder().setFile(file).get().use { sevenZ ->
                        for (e in sevenZ.entries) {
                            currentCoroutineContext().ensureActive()
                            val time = if (e.hasLastModifiedDate) e.lastModifiedDate.time else 0L
                            list.add(RawArchiveEntry(e.name, e.isDirectory, e.size.coerceAtLeast(0L), time))
                        }
                    }
                }
            }
        } finally {
            if (isTemp) file.delete()
        }
        return list
    }

    override suspend fun exists(uri: VfsUri): Boolean = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        if (parsed.innerPath.isEmpty()) return@withContext vfsManager.exists(parsed.hostUri)
        readAllEntries(parsed.hostUri).any {
            val clean = it.path.trim('/')
            clean == parsed.innerPath || clean.startsWith("${parsed.innerPath}/")
        }
    }

    override suspend fun openInputStream(uri: VfsUri): InputStream = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val (file, isTemp) = resolveHostFile(parsed.hostUri)
        try {
            when (detectType(parsed.hostUri)) {
                ArchiveType.ZIP -> {
                    val zip = ZipFile.builder().setFile(file).get()
                    val entry = zip.getEntry(parsed.innerPath)
                        ?: zip.entries.toList().firstOrNull { it.name.trim('/') == parsed.innerPath }
                        ?: run {
                            zip.close()
                            throw FileNotFoundException(parsed.innerPath)
                        }
                    val stream = zip.getInputStream(entry)
                    object : FilterInputStream(stream) {
                        override fun close() {
                            try {
                                super.close()
                            } finally {
                                zip.close()
                                if (isTemp) file.delete()
                            }
                        }
                    }
                }
                ArchiveType.TAR, ArchiveType.TAR_GZ -> {
                    val base = BufferedInputStream(FileInputStream(file))
                    val tar = if (detectType(parsed.hostUri) == ArchiveType.TAR_GZ) {
                        TarArchiveInputStream(GzipCompressorInputStream(base))
                    } else {
                        TarArchiveInputStream(base)
                    }
                    var e = tar.nextEntry
                    while (e != null) {
                        if (e.name.trim('/') == parsed.innerPath) {
                            return@withContext object : FilterInputStream(tar) {
                                override fun close() {
                                    try {
                                        super.close()
                                    } finally {
                                        if (isTemp) file.delete()
                                    }
                                }
                            }
                        }
                        e = tar.nextEntry
                    }
                    tar.close()
                    throw FileNotFoundException(parsed.innerPath)
                }
                ArchiveType.SEVEN_Z -> {
                    val sevenZ = SevenZFile.builder().setFile(file).get()
                    var e = sevenZ.nextEntry
                    while (e != null) {
                        if (e.name.trim('/') == parsed.innerPath) {
                            val stream = sevenZ.getInputStream(e)
                            return@withContext object : FilterInputStream(stream) {
                                override fun close() {
                                    try {
                                        super.close()
                                    } finally {
                                        sevenZ.close()
                                        if (isTemp) file.delete()
                                    }
                                }
                            }
                        }
                        e = sevenZ.nextEntry
                    }
                    sevenZ.close()
                    throw FileNotFoundException(parsed.innerPath)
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
        object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                modifyZip(hostFile, putEntry = parsed.innerPath to toByteArray())
            }
        }
    }

    override suspend fun createFile(parent: VfsUri, name: String): VfsUri =
        withContext(Dispatchers.IO) {
            if (!isWritable(parent)) throw UnsupportedOperationException("Archive format is read-only")
            val target = resolve(parent, name)
            val parsed = parse(target)
            modifyZip(File(parsed.hostUri.path), putEntry = parsed.innerPath to ByteArray(0))
            target
        }

    override suspend fun createDirectory(parent: VfsUri, name: String): VfsUri =
        withContext(Dispatchers.IO) {
            if (!isWritable(parent)) throw UnsupportedOperationException("Archive format is read-only")
            val target = resolve(parent, name)
            val parsed = parse(target)
            modifyZip(File(parsed.hostUri.path), putEntry = "${parsed.innerPath.trimEnd('/')}/" to ByteArray(0))
            target
        }

    override suspend fun delete(uri: VfsUri) = withContext(Dispatchers.IO) {
        if (!isWritable(uri)) throw UnsupportedOperationException("Archive format is read-only")
        val parsed = parse(uri)
        modifyZip(File(parsed.hostUri.path), deletePrefix = parsed.innerPath)
    }

    private fun modifyZip(
        hostFile: File,
        putEntry: Pair<String, ByteArray>? = null,
        deletePrefix: String? = null
    ) {
        val tempFile = File(hostFile.parentFile, "${hostFile.name}.tmp_${System.currentTimeMillis()}")
        try {
            ZipFile.builder().setFile(hostFile).get().use { sourceZip ->
                ZipArchiveOutputStream(tempFile).use { out ->
                    val entries = sourceZip.entries
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val clean = entry.name.trim('/')
                        if (deletePrefix != null && (clean == deletePrefix || clean.startsWith("$deletePrefix/"))) {
                            continue
                        }
                        if (putEntry != null && clean == putEntry.first.trim('/')) {
                            continue
                        }
                        val copyEntry = ZipArchiveEntry(entry.name).apply {
                            time = entry.time
                        }
                        out.putArchiveEntry(copyEntry)
                        if (!entry.isDirectory) {
                            sourceZip.getInputStream(entry).use { it.copyTo(out) }
                        }
                        out.closeArchiveEntry()
                    }

                    if (putEntry != null) {
                        val (name, bytes) = putEntry
                        val newEntry = ZipArchiveEntry(name).apply {
                            time = System.currentTimeMillis()
                        }
                        out.putArchiveEntry(newEntry)
                        if (!name.endsWith("/")) {
                            out.write(bytes)
                        }
                        out.closeArchiveEntry()
                    }
                }
            }
            if (!hostFile.delete() || !tempFile.renameTo(hostFile)) {
                throw IOException("Failed to replace archive file")
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    override fun parentOf(uri: VfsUri): VfsUri? {
        val parsed = parse(uri)
        if (parsed.innerPath.isEmpty()) {
            return vfsManager.parentOf(parsed.hostUri)
        }
        val slash = parsed.innerPath.lastIndexOf('/')
        val parentInner = if (slash >= 0) parsed.innerPath.substring(0, slash) else ""
        return VfsUri.archive(parsed.hostUri, parentInner)
    }

    override fun resolve(parent: VfsUri, childName: String): VfsUri {
        val parsed = parse(parent)
        val childInner = if (parsed.innerPath.isEmpty()) childName else "${parsed.innerPath}/$childName"
        return VfsUri.archive(parsed.hostUri, childInner)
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

    override suspend fun diskUsage(uri: VfsUri): DiskUsage? = vfsManager.diskUsage(parse(uri).hostUri)
}