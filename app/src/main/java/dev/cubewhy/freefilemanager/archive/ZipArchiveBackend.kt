package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile as Zip4jFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile as CommonsZipFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

class ZipArchiveBackend(private val cacheDir: File) : ArchiveBackend {
    override val id: String = "zip"
    override val displayName: String = "ZIP (.zip)"
    override val supportedExtensions: Set<String> = setOf("zip", "apk", "jar", "aar")
    override val capabilities = ArchiveCapabilities(
        canRead = true,
        canModifyInPlace = true,
        compression = CompressionCapabilities(
            supportsPassword = true,
            supportsSplit = true,
            supportedAlgorithms = listOf(CompressionAlgorithm.DEFLATE, CompressionAlgorithm.STORE),
            defaultAlgorithm = CompressionAlgorithm.DEFLATE
        )
    )

    override fun canModify(archiveFile: File): Boolean {
        if (!capabilities.canModifyInPlace) return false
        return !runCatching { Zip4jFile(archiveFile).use { it.isEncrypted } }.getOrDefault(false)
    }

    override suspend fun readEntries(
        archiveFile: File,
        archiveName: String,
        password: String?
    ): List<ArchiveEntryInfo> {
        val list = mutableListOf<ArchiveEntryInfo>()
        Zip4jFile(archiveFile).use { zip ->
            for (header in zip.fileHeaders) {
                currentCoroutineContext().ensureActive()
                list.add(
                    ArchiveEntryInfo(
                        path = header.fileName,
                        isDirectory = header.isDirectory,
                        size = if (header.isDirectory) 0L else header.uncompressedSize.coerceAtLeast(0L),
                        lastModified = header.lastModifiedTimeEpoch.coerceAtLeast(0L)
                    )
                )
            }
        }
        return list
    }

    override fun openEntryStream(
        archiveFile: File,
        innerPath: String,
        password: String?
    ): InputStream {
        val zip = Zip4jFile(archiveFile)
        try {
            val header = zip.fileHeaders.firstOrNull {
                it.fileName.replace('\\', '/').trim('/') == innerPath
            } ?: run {
                zip.close()
                throw FileNotFoundException(innerPath)
            }

            if (header.isEncrypted) {
                if (password == null) {
                    zip.close()
                    throw ArchivePasswordRequiredException(wrongPassword = false)
                }
                zip.setPassword(password.toCharArray())
            }

            val raw = zip.getInputStream(header)
            if (!header.isEncrypted) {
                return object : FilterInputStream(raw) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            runCatching { zip.close() }
                        }
                    }
                }
            }

            val probe = ByteArray(4096)
            val probeRead = try {
                val n = raw.read(probe)
                if (n < 0) 0 else n
            } catch (e: net.lingala.zip4j.exception.ZipException) {
                runCatching { raw.close() }
                runCatching { zip.close() }
                if (e.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD ||
                    e.type == net.lingala.zip4j.exception.ZipException.Type.CHECKSUM_MISMATCH
                ) {
                    throw ArchivePasswordRequiredException(wrongPassword = true, cause = e)
                }
                throw e
            } catch (e: IOException) {
                runCatching { raw.close() }
                runCatching { zip.close() }
                throw ArchivePasswordRequiredException(wrongPassword = true, cause = e)
            }

            return ProbedEntryInputStream(probe, probeRead, raw) { zip.close() }
        } catch (e: net.lingala.zip4j.exception.ZipException) {
            runCatching { zip.close() }
            if (e.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) {
                throw ArchivePasswordRequiredException(
                    wrongPassword = password != null,
                    cause = e
                )
            }
            throw e
        } catch (t: Throwable) {
            runCatching { zip.close() }
            throw t
        }
    }

    override fun writeEntry(archiveFile: File, innerPath: String, content: ByteArray) {
        modifyZip(archiveFile, putEntry = innerPath to content)
    }

    override fun createDirectory(archiveFile: File, innerPath: String) {
        modifyZip(archiveFile, putEntry = "${innerPath.trimEnd('/')}/" to ByteArray(0))
    }

    override fun deleteEntry(archiveFile: File, innerPath: String) {
        modifyZip(archiveFile, deletePrefix = innerPath)
    }

    override fun resolveOutputExtension(algorithm: CompressionAlgorithm): String = "zip"

    override suspend fun compress(
        request: CompressionRequest,
        vfsManager: VfsManager,
        onProgress: (OperationProgress) -> Unit
    ): VfsUri = withContext(Dispatchers.IO) {
        val ext = resolveOutputExtension(request.algorithm)
        val archiveName = if (request.baseName.lowercase().endsWith(".$ext")) {
            request.baseName
        } else {
            "${request.baseName}.$ext"
        }

        val workDir = File(cacheDir, "zip_work_${System.currentTimeMillis()}").apply { mkdirs() }
        val stagingDir = File(workDir, "stage").apply { mkdirs() }
        val outZipFile = File(workDir, archiveName)

        try {
            val (items, totalBytes) = ArchiveUtils.collectFiles(vfsManager, request.sources)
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
                                ArchiveUtils.copyStreamCancellable(input, output) { delta ->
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

                val zipFile = if (password != null) {
                    Zip4jFile(outZipFile, password.toCharArray())
                } else {
                    Zip4jFile(outZipFile)
                }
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
                            ArchiveUtils.copyStreamCancellable(input, output)
                        }
                    }
                }

                val primaryName = generatedParts.firstOrNull { it.name == archiveName }?.name
                    ?: generatedParts.firstOrNull()?.name
                    ?: archiveName
                vfsManager.resolve(request.targetDir, primaryName)
            } else {
                val zipFile = if (password != null) {
                    Zip4jFile(outZipFile, password.toCharArray())
                } else {
                    Zip4jFile(outZipFile)
                }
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
                        ArchiveUtils.copyStreamCancellable(input, output)
                    }
                }
                destUri
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun modifyZip(
        hostFile: File,
        putEntry: Pair<String, ByteArray>? = null,
        deletePrefix: String? = null
    ) {
        val tempFile = File(hostFile.parentFile, "${hostFile.name}.tmp_${System.currentTimeMillis()}")
        try {
            CommonsZipFile.builder().setFile(hostFile).get().use { sourceZip ->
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

    override fun matchesMagic(header: ByteArray, length: Int, file: File): Boolean =
        ArchiveUtils.hasPrefix(header, length, 0x50, 0x4B, 0x03, 0x04) || // Local file header
                ArchiveUtils.hasPrefix(header, length, 0x50, 0x4B, 0x05, 0x06) || // Empty archive EOCD
                ArchiveUtils.hasPrefix(header, length, 0x50, 0x4B, 0x07, 0x08) // Spanned archive
}

private class CountingInputStream(
    private val delegate: InputStream,
    private val onBytes: (Long) -> Unit
) : InputStream() {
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