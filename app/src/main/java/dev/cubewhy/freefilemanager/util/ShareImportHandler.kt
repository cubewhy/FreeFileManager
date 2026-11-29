package dev.cubewhy.freefilemanager.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import dev.cubewhy.freefilemanager.archive.OperationProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class IncomingSharePayload(
    val uris: List<Uri>,
    val sharedText: String?
)

object ShareImportHandler {
    private const val SHARED_DIR_NAME = "shared_inbox"

    fun sharedTempDir(context: Context): File {
        val base = context.externalCacheDir ?: context.cacheDir
        return File(base, SHARED_DIR_NAME).apply { mkdirs() }
    }

    fun extractPayload(intent: Intent?): IncomingSharePayload? {
        if (intent == null) return null
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null

        val uris = linkedSetOf<Uri>()
        if (action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.let { uris.add(it) }
        } else {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.forEach { uris.add(it) }
        }

        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        }

        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        if (uris.isEmpty() && text == null) return null

        return IncomingSharePayload(uris = uris.toList(), sharedText = text)
    }

    suspend fun importPayload(
        context: Context,
        payload: IncomingSharePayload,
        onProgress: (OperationProgress) -> Unit
    ): List<File> = withContext(Dispatchers.IO) {
        val destDir = sharedTempDir(context)
        val resolver = context.contentResolver
        val imported = mutableListOf<File>()

        if (payload.uris.isEmpty() && payload.sharedText != null) {
            val file = uniqueTargetFile(destDir, "shared_${System.currentTimeMillis()}.txt")
            file.writeText(payload.sharedText, Charsets.UTF_8)
            imported.add(file)
            return@withContext imported
        }

        val metas = payload.uris.map { uri -> queryMeta(context, uri) }
        val totalBytes = metas.sumOf { it.second.coerceAtLeast(0L) }
        var completedBytes = 0L
        val buffer = ByteArray(64 * 1024)

        payload.uris.forEachIndexed { index, uri ->
            currentCoroutineContext().ensureActive()
            val (rawName, _) = metas[index]
            val targetFile = uniqueTargetFile(destDir, sanitizeFileName(rawName))

            val input = resolver.openInputStream(uri)
                ?: throw IOException("Cannot open shared URI: $uri")
            input.use { stream ->
                FileOutputStream(targetFile).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = stream.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        completedBytes += read
                        onProgress(
                            OperationProgress(
                                currentItem = targetFile.name,
                                completedBytes = completedBytes,
                                totalBytes = totalBytes,
                                completedItems = index,
                                totalItems = payload.uris.size
                            )
                        )
                    }
                }
            }
            imported.add(targetFile)
        }

        imported
    }

    private fun queryMeta(context: Context, uri: Uri): Pair<String, Long> {
        val resolver = context.contentResolver
        var displayName: String? = null
        var size = -1L

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }

        if (displayName.isNullOrBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')
        }
        if (displayName.isNullOrBlank()) {
            val mime = resolver.getType(uri)
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            val suffix = if (!ext.isNullOrBlank()) ".$ext" else ""
            displayName = "shared_${System.currentTimeMillis()}$suffix"
        }
        return displayName!! to size
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace('/', '_')
            .replace('\\', '_')
            .replace('\u0000', '_')
            .trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            "shared_${System.currentTimeMillis()}"
        } else {
            cleaned
        }
    }

    private fun uniqueTargetFile(dir: File, originalName: String): File {
        val initial = File(dir, originalName)
        if (!initial.exists()) return initial

        val dot = originalName.lastIndexOf('.')
        val (stem, ext) = if (dot > 0) {
            originalName.substring(0, dot) to originalName.substring(dot)
        } else {
            originalName to ""
        }

        var index = 1
        while (true) {
            val candidate = File(dir, "$stem ($index)$ext")
            if (!candidate.exists()) return candidate
            index++
        }
    }
}