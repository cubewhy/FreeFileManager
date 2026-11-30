package dev.cubewhy.freefilemanager.archive

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

object ExternalArchiveResolver {
    private const val CACHE_DIR_NAME = "external_archives"
    private val folderCounter = AtomicInteger(0)

    fun cleanupStaleCache(cacheDir: File) {
        val dir = File(cacheDir, CACHE_DIR_NAME)
        if (dir.exists()) {
            runCatching { dir.deleteRecursively() }
        }
    }

    suspend fun resolveToHostUri(
        context: Context,
        uri: Uri,
        mimeTypeHint: String?,
        archiveRegistry: ArchiveRegistry
    ): VfsUri? = withContext(Dispatchers.IO) {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: return@withContext null
            val file = File(path)
            if (!file.exists()) return@withContext null
            val localUri = VfsUri.local(file.absolutePath)
            return@withContext if (archiveRegistry.findReadableFor(localUri) != null) {
                localUri
            } else {
                null
            }
        }

        if (!uri.scheme.equals("content", ignoreCase = true)) {
            return@withContext null
        }

        resolveDirectLocalFile(context, uri)?.let { localFile ->
            if (localFile.exists() && localFile.canRead() &&
                archiveRegistry.findReadableFor(localFile.name) != null
            ) {
                return@withContext VfsUri.local(localFile.absolutePath)
            }
        }

        val rawName = queryDisplayName(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "archive"
        val cleanName = sanitizeFileName(rawName)

        val rootCache = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val sessionDir = File(
            rootCache,
            "${System.currentTimeMillis()}_${folderCounter.incrementAndGet()}"
        ).apply { mkdirs() }

        val tempFile = File(sessionDir, cleanName)
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot open content URI")
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    src.copyTo(dst, 64 * 1024)
                }
            }

            val finalFile = if (archiveRegistry.findReadableFor(tempFile.name) != null) {
                tempFile
            } else {
                val effectiveMime = mimeTypeHint
                    ?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
                    ?: context.contentResolver.getType(uri)
                val inferredExt = extensionFromMime(effectiveMime) ?: sniffExtensionByMagic(tempFile)
                if (inferredExt == null) {
                    sessionDir.deleteRecursively()
                    return@withContext null
                }
                val renamed = File(sessionDir, "${tempFile.name}.$inferredExt")
                if (tempFile.renameTo(renamed)) renamed else tempFile
            }

            if (archiveRegistry.findReadableFor(finalFile.name) == null) {
                sessionDir.deleteRecursively()
                return@withContext null
            }
            VfsUri.local(finalFile.absolutePath)
        } catch (t: Throwable) {
            sessionDir.deleteRecursively()
            throw t
        }
    }

    private fun resolveDirectLocalFile(context: Context, uri: Uri): File? {
        if (uri.authority != "com.android.externalstorage.documents") return null
        if (!DocumentsContract.isDocumentUri(context, uri)) return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val volumeId = parts[0]
        val relPath = parts[1].trimStart('/')

        if (volumeId.equals("primary", ignoreCase = true)) {
            return File(Environment.getExternalStorageDirectory(), relPath)
        }

        val directStorage = File("/storage/$volumeId", relPath)
        if (directStorage.exists()) return directStorage

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sm = context.getSystemService(StorageManager::class.java)
            val volDir = sm?.storageVolumes
                ?.firstOrNull { it.uuid.equals(volumeId, ignoreCase = true) }
                ?.directory
            if (volDir != null) return File(volDir, relPath)
        }
        return null
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                    cursor.getString(0)
                } else {
                    null
                }
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/')
            .substringAfterLast('\\')
            .replace('\u0000', '_')
            .trim()
        return when {
            base.isEmpty() || base == "." || base == ".." -> "archive"
            else -> base
        }
    }

    private fun extensionFromMime(mime: String?): String? = when (mime?.lowercase(Locale.US)) {
        "application/zip", "application/x-zip", "application/x-zip-compressed" -> "zip"
        "application/java-archive" -> "jar"
        "application/x-7z-compressed" -> "7z"
        "application/vnd.rar", "application/x-rar-compressed", "application/rar" -> "rar"
        "application/x-tar" -> "tar"
        "application/x-gtar", "application/x-compressed-tar" -> "tar.gz"
        "application/gzip", "application/x-gzip" -> "gz"
        "application/x-bzip2", "application/bzip2" -> "bz2"
        "application/x-xz" -> "xz"
        "application/zstd", "application/x-zstd" -> "zst"
        "application/x-lz4" -> "lz4"
        "application/x-brotli", "application/brotli" -> "br"
        else -> null
    }

    private fun sniffExtensionByMagic(file: File): String? {
        val magic = ByteArray(8)
        val read = runCatching {
            FileInputStream(file).use { it.read(magic) }
        }.getOrDefault(-1)
        if (read < 2) return null

        return when {
            // ZIP: PK\x03\x04 / PK\x05\x06
            read >= 4 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
                    ((magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()) ||
                            (magic[2] == 0x05.toByte() && magic[3] == 0x06.toByte())) -> "zip"
            // 7z: 37 7A BC AF 27 1C
            read >= 6 &&
                    magic[0] == 0x37.toByte() && magic[1] == 0x7A.toByte() &&
                    magic[2] == 0xBC.toByte() && magic[3] == 0xAF.toByte() &&
                    magic[4] == 0x27.toByte() && magic[5] == 0x1C.toByte() -> "7z"
            // RAR (v4/v5): Rar!\x1A\x07
            read >= 6 &&
                    magic[0] == 0x52.toByte() && magic[1] == 0x61.toByte() &&
                    magic[2] == 0x72.toByte() && magic[3] == 0x21.toByte() &&
                    magic[4] == 0x1A.toByte() && magic[5] == 0x07.toByte() -> "rar"
            // Gzip: 1F 8B
            magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte() -> "gz"
            // Zstandard: 28 B5 2F FD
            read >= 4 &&
                    magic[0] == 0x28.toByte() && magic[1] == 0xB5.toByte() &&
                    magic[2] == 0x2F.toByte() && magic[3] == 0xFD.toByte() -> "zst"
            // LZ4 Frame: 04 22 4D 18
            read >= 4 &&
                    magic[0] == 0x04.toByte() && magic[1] == 0x22.toByte() &&
                    magic[2] == 0x4D.toByte() && magic[3] == 0x18.toByte() -> "lz4"
            // Bzip2: BZh
            read >= 3 &&
                    magic[0] == 0x42.toByte() && magic[1] == 0x5A.toByte() &&
                    magic[2] == 0x68.toByte() -> "bz2"
            // XZ: FD 37 7A 58 5A 00
            read >= 6 &&
                    magic[0] == 0xFD.toByte() && magic[1] == 0x37.toByte() &&
                    magic[2] == 0x7A.toByte() && magic[3] == 0x58.toByte() &&
                    magic[4] == 0x5A.toByte() && magic[5] == 0x00.toByte() -> "xz"
            else -> null
        }
    }
}