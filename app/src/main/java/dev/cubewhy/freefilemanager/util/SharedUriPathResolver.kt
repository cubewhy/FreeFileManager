package dev.cubewhy.freefilemanager.util

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

sealed interface UriLocateResult {
    /** Real filesystem path resolved and accessible by the active VFS backend. */
    data class Located(val path: String) : UriLocateResult

    /** Real filesystem path resolved, but blocked by current permissions (e.g. Android/data or /data/user/0 in Standard mode). */
    data class AccessDenied(val path: String, val displayName: String?) : UriLocateResult

    /** Source provider streams virtual data (pipe, socket, memfd, FUSE proxy) with no exposed local path. */
    data class VirtualStream(val displayName: String?) : UriLocateResult

    /** Could not map the URI to any local path. */
    data class Unresolvable(val displayName: String?) : UriLocateResult
}

object SharedUriPathResolver {

    private const val META_DATA_FILE_PROVIDER_PATHS = "android.support.FILE_PROVIDER_PATHS"
    private const val TEMP_DIR_NAME = "shared_locate_temp"
    private const val COPY_BUFFER_SIZE = 64 * 1024

    private val ABSOLUTE_FS_ROOTS = listOf(
        "/storage/",
        "/sdcard/",
        "/data/",
        "/mnt/",
        "/system/",
        "/vendor/",
        "/product/",
        "/oem/"
    )

    private val COMMON_EXTERNAL_ALIASES = setOf(
        "external",
        "external_files",
        "external_path",
        "external_storage",
        "external_storage_root",
        "sdcard",
        "primary"
    )

    private val COMMON_ROOT_ALIASES = setOf(
        "root",
        "root_path",
        "root_files",
        "file",
        "files"
    )

    fun tempDir(cacheDir: File): File = File(cacheDir, TEMP_DIR_NAME)

    fun cleanupTempDir(cacheDir: File) {
        val dir = tempDir(cacheDir)
        if (dir.exists()) {
            try { dir.deleteRecursively() } catch (_: Throwable) {}
        }
    }

    fun openSafeInputStream(context: Context, uri: Uri): InputStream {
        val resolver = context.contentResolver
        var lastError: Throwable? = null

        runCatching { resolver.openAssetFileDescriptor(uri, "r") }
            .onSuccess { afd ->
                if (afd != null) {
                    if (afd.parcelFileDescriptor != null) {
                        return afd.createInputStream()
                    }
                    runCatching { afd.close() }
                    lastError = IOException("AssetFileDescriptor has null ParcelFileDescriptor: $uri")
                }
            }
            .onFailure { lastError = it }

        runCatching { resolver.openFileDescriptor(uri, "r") }
            .onSuccess { pfd ->
                if (pfd != null) {
                    return ParcelFileDescriptor.AutoCloseInputStream(pfd)
                }
            }
            .onFailure { if (lastError == null) lastError = it }

        runCatching { resolver.openTypedAssetFileDescriptor(uri, "*/*", null) }
            .onSuccess { afd ->
                if (afd != null) {
                    if (afd.parcelFileDescriptor != null) {
                        return afd.createInputStream()
                    }
                    runCatching { afd.close() }
                }
            }
            .onFailure { if (lastError == null) lastError = it }

        throw IOException("Unable to open input stream for URI: $uri", lastError)
    }

    suspend fun copyToTemp(
        context: Context,
        uri: Uri,
        preferredName: String? = null
    ): File = withContext(Dispatchers.IO) {
        val dir = tempDir(context.cacheDir).apply { mkdirs() }
        val rawName = preferredName?.takeIf { it.isNotBlank() }
            ?: queryDisplayName(context, uri)
            ?: "shared_file"
        val cleanName = appendExtensionIfMissing(
            context = context,
            uri = uri,
            fileName = sanitizeFileName(rawName)
        )
        val targetFile = resolveUniqueFile(dir, cleanName)

        try {
            val input = openSafeInputStream(context, uri)
            input.use { src ->
                FileOutputStream(targetFile).use { dst ->
                    src.copyTo(dst, COPY_BUFFER_SIZE)
                    dst.flush()
                }
            }
            targetFile
        } catch (t: Throwable) {
            try { targetFile.delete() } catch (_: Throwable) {}
            throw t
        }
    }

    suspend fun resolve(
        context: Context,
        uri: Uri,
        existsCheck: suspend (String) -> Boolean
    ): UriLocateResult = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri)

        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path?.let(::normalizeStoragePath)
                ?: return@withContext UriLocateResult.Unresolvable(displayName)
            return@withContext verifyCandidate(path, displayName, existsCheck)
        }

        if (!uri.scheme.equals("content", ignoreCase = true)) {
            return@withContext UriLocateResult.Unresolvable(displayName)
        }

        val candidates = linkedSetOf<String>()
        var detectedVirtualStream = false

        // 1. Standard Android DocumentsContract providers
        resolveDocumentUri(context, uri)?.let { candidates.add(normalizeStoragePath(it)) }

        // 2. MediaStore column lookup
        queryMediaStorePath(context, uri)?.let { candidates.add(normalizeStoragePath(it)) }

        // 3. Embedded absolute path (e.g. AppManager's content://...file/storage/emulated/0/...)
        extractEmbeddedAbsolutePath(uri)?.let { candidates.add(normalizeStoragePath(it)) }

        // 4. Standard AndroidX/Support FileProvider XML metadata parsing
        resolveViaFileProviderMetadata(context, uri)?.let { candidates.add(normalizeStoragePath(it)) }

        // 5. Kernel /proc/self/fd readlink (handles custom FileProviders such as WeChat)
        when (val fdResult = resolveViaProcFd(context, uri)) {
            is ProcFdProbe.RealPath -> candidates.add(normalizeStoragePath(fdResult.path))
            ProcFdProbe.Virtual -> detectedVirtualStream = true
            ProcFdProbe.Unavailable -> Unit
        }

        // 6. Heuristic fallback for common FileProvider alias prefixes
        extractAliasFallbackPath(uri)?.let { candidates.add(normalizeStoragePath(it)) }

        var inaccessibleCandidate: String? = null
        for (candidate in candidates) {
            if (existsCheck(candidate)) {
                return@withContext UriLocateResult.Located(candidate)
            }
            if (inaccessibleCandidate == null && isProtectedPath(candidate)) {
                inaccessibleCandidate = candidate
            }
        }

        if (inaccessibleCandidate != null) {
            return@withContext UriLocateResult.AccessDenied(inaccessibleCandidate, displayName)
        }

        val firstNonExistent = candidates.firstOrNull()
        if (firstNonExistent != null && !detectedVirtualStream) {
            return@withContext UriLocateResult.AccessDenied(firstNonExistent, displayName)
        }

        if (detectedVirtualStream) {
            return@withContext UriLocateResult.VirtualStream(displayName)
        }

        UriLocateResult.Unresolvable(displayName)
    }

    private suspend fun verifyCandidate(
        path: String,
        displayName: String?,
        existsCheck: suspend (String) -> Boolean
    ): UriLocateResult {
        return if (existsCheck(path)) {
            UriLocateResult.Located(path)
        } else {
            UriLocateResult.AccessDenied(path, displayName)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/')
            .substringAfterLast('\\')
            .replace('\u0000', '_')
            .trim()
        return when {
            base.isEmpty() || base == "." || base == ".." -> "shared_file"
            else -> base
        }
    }

    private fun appendExtensionIfMissing(
        context: Context,
        uri: Uri,
        fileName: String
    ): String {
        if (fileName.contains('.') && !fileName.startsWith('.')) return fileName
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
            ?: return fileName
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.takeIf { it.isNotBlank() }
            ?: return fileName
        return "$fileName.$ext"
    }

    private fun resolveUniqueFile(dir: File, fileName: String): File {
        val initial = File(dir, fileName)
        if (!initial.exists()) return initial

        val dotIndex = fileName.lastIndexOf('.')
        val hasExt = dotIndex > 0 && dotIndex < fileName.length - 1
        val stem = if (hasExt) fileName.substring(0, dotIndex) else fileName
        val ext = if (hasExt) fileName.substring(dotIndex) else ""

        var index = 1
        while (true) {
            val candidate = File(dir, "$stem ($index)$ext")
            if (!candidate.exists()) return candidate
            index++
        }
    }

    private sealed interface ProcFdProbe {
        data class RealPath(val path: String) : ProcFdProbe
        data object Virtual : ProcFdProbe
        data object Unavailable : ProcFdProbe
    }

    private fun resolveViaProcFd(context: Context, uri: Uri): ProcFdProbe {
        val pfd: ParcelFileDescriptor = openReadOnlyFd(context, uri)
            ?: return ProcFdProbe.Unavailable

        return pfd.use { descriptor ->
            val target = runCatching { Os.readlink("/proc/self/fd/${descriptor.fd}") }.getOrNull()
                ?: return@use ProcFdProbe.Unavailable

            if (isVirtualFdTarget(target)) {
                ProcFdProbe.Virtual
            } else if (target.startsWith("/")) {
                ProcFdProbe.RealPath(target)
            } else {
                ProcFdProbe.Unavailable
            }
        }
    }

    private fun openReadOnlyFd(context: Context, uri: Uri): ParcelFileDescriptor? {
        runCatching { context.contentResolver.openFileDescriptor(uri, "r") }
            .getOrNull()
            ?.let { return it }

        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.parcelFileDescriptor
        }.getOrNull()
    }

    private fun isVirtualFdTarget(target: String): Boolean {
        return target.startsWith("pipe:") ||
                target.startsWith("socket:") ||
                target.startsWith("anon_inode:") ||
                target.startsWith("memfd:") ||
                target.startsWith("/memfd:") ||
                target.startsWith("/dev/") ||
                target.startsWith("/proc/") ||
                target.endsWith(" (deleted)")
    }

    @Suppress("DEPRECATION")
    private fun resolveViaFileProviderMetadata(context: Context, uri: Uri): String? {
        val authority = uri.authority ?: return null
        val rawPath = uri.path?.trimStart('/') ?: return null
        if (rawPath.isEmpty()) return null

        val slashIndex = rawPath.indexOf('/')
        if (slashIndex <= 0) return null
        val rootName = rawPath.substring(0, slashIndex)
        val relativePart = rawPath.substring(slashIndex + 1).trimStart('/')

        val pm = context.packageManager
        val providerInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveContentProvider(
                    authority,
                    PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong())
                )
            } else {
                pm.resolveContentProvider(authority, PackageManager.GET_META_DATA)
            }
        }.getOrNull() ?: return null

        val parser = runCatching {
            providerInfo.loadXmlMetaData(pm, META_DATA_FILE_PROVIDER_PATHS)
        }.getOrNull() ?: return null

        val targetPackage = providerInfo.packageName
        val userId = currentUserId()
        val primaryExternal = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')

        try {
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    val tag = parser.name
                    val nameAttr = parser.getAttributeValue(null, "name")
                    val pathAttr = parser.getAttributeValue(null, "path").orEmpty()

                    if (nameAttr == rootName) {
                        val baseDir = when (tag) {
                            "root-path" -> "/"
                            "files-path" -> "/data/user/$userId/$targetPackage/files"
                            "cache-path" -> "/data/user/$userId/$targetPackage/cache"
                            "external-path" -> primaryExternal
                            "external-files-path" -> "$primaryExternal/Android/data/$targetPackage/files"
                            "external-cache-path" -> "$primaryExternal/Android/data/$targetPackage/cache"
                            "external-media-path" -> "$primaryExternal/Android/media/$targetPackage"
                            else -> null
                        }
                        if (baseDir != null) {
                            return joinAndCleanPath(baseDir, pathAttr, relativePart)
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (_: Throwable) {
            return null
        } finally {
            try { parser.close() } catch (_: Throwable) {}
        }
        return null
    }

    private fun extractEmbeddedAbsolutePath(uri: Uri): String? {
        val path = uri.path ?: return null
        if (ABSOLUTE_FS_ROOTS.any { path.startsWith(it) }) {
            return cleanPath(path)
        }
        for (root in ABSOLUTE_FS_ROOTS) {
            val index = path.indexOf(root)
            if (index > 0) {
                return cleanPath(path.substring(index))
            }
        }
        return null
    }

    private fun extractAliasFallbackPath(uri: Uri): String? {
        val rawPath = uri.path?.trimStart('/') ?: return null
        val slashIndex = rawPath.indexOf('/')
        if (slashIndex <= 0) return null

        val prefix = rawPath.substring(0, slashIndex).lowercase()
        val remainder = rawPath.substring(slashIndex + 1).trimStart('/')
        if (remainder.isEmpty()) return null

        val primaryExternal = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        return when (prefix) {
            in COMMON_EXTERNAL_ALIASES -> joinAndCleanPath(primaryExternal, remainder)
            in COMMON_ROOT_ALIASES -> joinAndCleanPath("/", remainder)
            else -> null
        }
    }

    private fun resolveDocumentUri(context: Context, uri: Uri): String? {
        if (!DocumentsContract.isDocumentUri(context, uri)) return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null

        return when (uri.authority) {
            "com.android.externalstorage.documents" -> resolveExternalStorageDocId(context, docId)
            "com.android.providers.downloads.documents" -> resolveDownloadsDocId(context, docId)
            "com.android.providers.media.documents" -> resolveMediaDocId(context, docId)
            else -> null
        }
    }

    private fun resolveExternalStorageDocId(context: Context, docId: String): String? {
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val volumeId = parts[0]
        val relPath = parts[1].trimStart('/')

        if (volumeId.equals("primary", ignoreCase = true)) {
            return joinAndCleanPath(Environment.getExternalStorageDirectory().absolutePath, relPath)
        }

        val direct = File("/storage/$volumeId", relPath)
        if (direct.exists()) return direct.absolutePath

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sm = context.getSystemService(StorageManager::class.java)
            val volDir = sm?.storageVolumes
                ?.firstOrNull { it.uuid.equals(volumeId, ignoreCase = true) }
                ?.directory
            if (volDir != null) return joinAndCleanPath(volDir.absolutePath, relPath)
        }
        return joinAndCleanPath("/storage/$volumeId", relPath)
    }

    private fun resolveDownloadsDocId(context: Context, docId: String): String? {
        if (docId.startsWith("raw:")) {
            return docId.removePrefix("raw:")
        }
        val numericId = docId.substringAfter("msf:", docId).toLongOrNull() ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val dlUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, numericId)
            queryMediaStorePath(context, dlUri)?.let { return it }
        }
        val fileUri = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), numericId)
        return queryMediaStorePath(context, fileUri)
    }

    private fun resolveMediaDocId(context: Context, docId: String): String? {
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val type = parts[0]
        val id = parts[1].toLongOrNull() ?: return null

        val baseUri = when (type) {
            "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Files.getContentUri("external")
        }
        val contentUri = ContentUris.withAppendedId(baseUri, id)
        return queryMediaStorePath(context, contentUri)
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStorePath(context: Context, uri: Uri): String? {
        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.VOLUME_NAME
            )
        } else {
            arrayOf(MediaStore.MediaColumns.DATA)
        }

        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                if (dataIdx >= 0 && !cursor.isNull(dataIdx)) {
                    val data = cursor.getString(dataIdx)
                    if (!data.isNullOrBlank()) return@use data
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val relIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val volIdx = cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                    val rel = if (relIdx >= 0 && !cursor.isNull(relIdx)) cursor.getString(relIdx) else null
                    val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                    if (!name.isNullOrBlank()) {
                        val vol = if (volIdx >= 0 && !cursor.isNull(volIdx)) cursor.getString(volIdx) else null
                        val root = if (vol.isNullOrBlank() || vol == MediaStore.VOLUME_EXTERNAL_PRIMARY) {
                            Environment.getExternalStorageDirectory().absolutePath
                        } else {
                            "/storage/$vol"
                        }
                        return@use joinAndCleanPath(root, rel.orEmpty(), name)
                    }
                }
                null
            }
        }.getOrNull()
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
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun normalizeStoragePath(rawPath: String): String {
        val cleaned = cleanPath(rawPath)
        val userId = currentUserId()
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')

        val primaryPrefixes = listOf(
            "/data/media/$userId",
            "/mnt/user/$userId/emulated/$userId",
            "/mnt/pass_through/$userId/emulated/$userId",
            "/mnt/installer/$userId/emulated/$userId",
            "/mnt/androidwritable/$userId/emulated/$userId",
            "/mnt/runtime/default/emulated/$userId",
            "/mnt/runtime/read/emulated/$userId",
            "/mnt/runtime/write/emulated/$userId",
            "/mnt/runtime/full/emulated/$userId",
            "/storage/self/primary",
            "/sdcard"
        )
        for (prefix in primaryPrefixes) {
            if (cleaned == prefix) return primaryRoot
            if (cleaned.startsWith("$prefix/")) {
                return primaryRoot + cleaned.removePrefix(prefix)
            }
        }

        val removablePrefixes = listOf(
            "/mnt/media_rw/",
            "/mnt/user/$userId/",
            "/mnt/pass_through/$userId/",
            "/mnt/installer/$userId/",
            "/mnt/androidwritable/$userId/",
            "/mnt/runtime/default/",
            "/mnt/runtime/read/",
            "/mnt/runtime/write/",
            "/mnt/runtime/full/"
        )
        for (prefix in removablePrefixes) {
            if (cleaned.startsWith(prefix)) {
                val rest = cleaned.removePrefix(prefix)
                val volume = rest.substringBefore('/')
                if (volume.isNotEmpty() && volume != "emulated" && volume != "self") {
                    val candidate = "/storage/$rest"
                    if (File("/storage/$volume").exists()) {
                        return candidate
                    }
                }
            }
        }

        return cleaned
    }

    private fun isProtectedPath(path: String): Boolean {
        return path.startsWith("/data/") ||
                path.contains("/Android/data/") ||
                path.endsWith("/Android/data") ||
                path.contains("/Android/obb/") ||
                path.endsWith("/Android/obb")
    }

    private fun currentUserId(): Int = Process.myUid() / 100_000

    private fun joinAndCleanPath(base: String, vararg segments: String): String {
        val sb = StringBuilder(base.trimEnd('/'))
        for (seg in segments) {
            val trimmed = seg.trim('/')
            if (trimmed.isEmpty() || trimmed == ".") continue
            sb.append('/').append(trimmed)
        }
        return cleanPath(if (sb.isEmpty()) "/" else sb.toString())
    }

    private fun cleanPath(path: String): String {
        val parts = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> continue
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
    }
}