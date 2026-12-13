package dev.cubewhy.freefilemanager.vfs

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import dev.cubewhy.freefilemanager.backend.LocalDiskUsageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

class SafVfsProvider(private val context: Context) : VfsProvider {
    override val scheme: String = VfsUri.SCHEME_SAF

    private val resolver = context.contentResolver
    private val docIdCache = ConcurrentHashMap<String, String>()

    private data class ParsedSafUri(
        val treeUriString: String,
        val treeUri: Uri,
        val relativePath: String
    )

    private fun parse(uri: VfsUri): ParsedSafUri {
        val slash = uri.path.indexOf('/')
        val encodedTree = if (slash >= 0) uri.path.substring(0, slash) else uri.path
        val rel = if (slash >= 0) uri.path.substring(slash + 1).trim('/') else ""
        val decodedTree = Uri.decode(encodedTree)
        return ParsedSafUri(decodedTree, Uri.parse(decodedTree), rel)
    }

    private fun cacheKey(treeUriString: String, relativePath: String): String =
        "$treeUriString|$relativePath"

    private fun invalidateCache(treeUriString: String, relativePath: String) {
        val exact = cacheKey(treeUriString, relativePath)
        docIdCache.remove(exact)
        val prefix = "$exact/"
        docIdCache.keys.removeIf { it.startsWith(prefix) }
    }

    private fun resolveDocumentId(parsed: ParsedSafUri): String? {
        if (parsed.relativePath.isEmpty()) {
            return DocumentsContract.getTreeDocumentId(parsed.treeUri)
        }
        val key = cacheKey(parsed.treeUriString, parsed.relativePath)
        docIdCache[key]?.let { return it }

        var currentDocId = DocumentsContract.getTreeDocumentId(parsed.treeUri)
        val segments = parsed.relativePath.split('/')
        val walked = StringBuilder()

        for (segment in segments) {
            if (walked.isNotEmpty()) walked.append('/')
            walked.append(segment)
            val stepKey = cacheKey(parsed.treeUriString, walked.toString())
            val cached = docIdCache[stepKey]
            if (cached != null) {
                currentDocId = cached
                continue
            }
            val found = findChildDocId(parsed.treeUri, currentDocId, segment) ?: return null
            docIdCache[stepKey] = found
            currentDocId = found
        }
        return currentDocId
    }

    private fun findChildDocId(treeUri: Uri, parentDocId: String, childName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                if (name == childName) return id
            }
        }
        return null
    }

    override fun isWritable(uri: VfsUri): Boolean = true

    override fun supportsChmod(uri: VfsUri): Boolean = false

    override suspend fun list(uri: VfsUri): List<VfsNode> = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val parentDocId = resolveDocumentId(parsed)
            ?: throw FileNotFoundException("Directory not found: ${uri.displayPath()}")
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parsed.treeUri, parentDocId)
        val nodes = mutableListOf<VfsNode>()

        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                // Display names come from arbitrary third-party providers.
                val name = cursor.getString(1)?.let(FileName::ofOrNull) ?: continue
                val mime = cursor.getString(2).orEmpty()
                val size = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                val lastMod = if (cursor.isNull(4)) 0L else cursor.getLong(4)
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val childUri = resolve(uri, name)
                docIdCache[cacheKey(parsed.treeUriString, parse(childUri).relativePath)] = docId
                nodes.add(
                    VfsNode(
                        uri = childUri,
                        name = name.value,
                        isDirectory = isDir,
                        size = if (isDir) 0L else size.coerceAtLeast(0L),
                        lastModified = lastMod.coerceAtLeast(0L)
                    )
                )
            }
        } ?: throw IOException("Cannot list external storage: ${uri.displayPath()}")

        nodes
    }

    /** Counts raw rows: children whose display names [list] rejects still occupy the directory. */
    override suspend fun isDirectoryEmpty(uri: VfsUri): Boolean = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val docId = resolveDocumentId(parsed) ?: return@withContext false
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parsed.treeUri, docId)
        resolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null,
            null,
            null
        )?.use { cursor -> cursor.count == 0 } ?: false
    }

    override suspend fun stat(uri: VfsUri): VfsNode? = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val docId = resolveDocumentId(parsed) ?: return@withContext null
        val docUri = DocumentsContract.buildDocumentUriUsingTree(parsed.treeUri, docId)

        resolver.query(
            docUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getString(0) ?: parsed.relativePath.substringAfterLast('/')
            val mime = cursor.getString(1).orEmpty()
            val size = if (cursor.isNull(2)) 0L else cursor.getLong(2)
            val lastMod = if (cursor.isNull(3)) 0L else cursor.getLong(3)
            val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
            VfsNode(
                uri = uri,
                name = name,
                isDirectory = isDir,
                size = if (isDir) 0L else size.coerceAtLeast(0L),
                lastModified = lastMod.coerceAtLeast(0L)
            )
        }
    }

    override suspend fun exists(uri: VfsUri): Boolean = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        resolveDocumentId(parsed) != null
    }

    override suspend fun openInputStream(uri: VfsUri): InputStream = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val docId = resolveDocumentId(parsed) ?: throw FileNotFoundException(uri.displayPath())
        val docUri = DocumentsContract.buildDocumentUriUsingTree(parsed.treeUri, docId)
        resolver.openInputStream(docUri) ?: throw IOException("Cannot read: ${uri.displayPath()}")
    }

    @SuppressLint("Recycle")
    override suspend fun openOutputStream(uri: VfsUri): OutputStream = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val existingDocId = resolveDocumentId(parsed)
        val targetDocUri = if (existingDocId != null) {
            DocumentsContract.buildDocumentUriUsingTree(parsed.treeUri, existingDocId)
        } else {
            val parentUri = parentOf(uri) ?: throw IOException("Cannot write to mount root")
            val parentParsed = parse(parentUri)
            val parentDocId = resolveDocumentId(parentParsed)
                ?: throw FileNotFoundException("Parent not found: ${parentUri.displayPath()}")
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(parsed.treeUri, parentDocId)
            val fileName = parsed.relativePath.substringAfterLast('/')
            val mime = resolveMimeType(fileName)
            val created = DocumentsContract.createDocument(resolver, parentDocUri, mime, fileName)
                ?: throw IOException("Failed to create file: $fileName")
            val createdDocId = DocumentsContract.getDocumentId(created)
            docIdCache[cacheKey(parsed.treeUriString, parsed.relativePath)] = createdDocId
            created
        }

        resolver.openOutputStream(targetDocUri, "wt")
            ?: resolver.openOutputStream(targetDocUri)
            ?: throw IOException("Cannot write: ${uri.displayPath()}")
    }

    override suspend fun createFile(parent: VfsUri, name: FileName): VfsUri =
        withContext(Dispatchers.IO) {
            val target = resolve(parent, name)
            val parsedTarget = parse(target)
            if (resolveDocumentId(parsedTarget) != null) {
                throw IOException("File already exists: $name")
            }
            val parsedParent = parse(parent)
            val parentDocId = resolveDocumentId(parsedParent)
                ?: throw FileNotFoundException("Parent not found")
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(parsedParent.treeUri, parentDocId)
            val created = DocumentsContract.createDocument(resolver, parentDocUri, resolveMimeType(name.value), name.value)
                ?: throw IOException("Failed to create file: $name")
            val createdDocId = DocumentsContract.getDocumentId(created)
            docIdCache[cacheKey(parsedTarget.treeUriString, parsedTarget.relativePath)] = createdDocId
            target
        }

    override suspend fun createDirectory(parent: VfsUri, name: FileName): VfsUri =
        withContext(Dispatchers.IO) {
            val target = resolve(parent, name)
            val existing = stat(target)
            if (existing != null) {
                if (existing.isDirectory) return@withContext target
                throw IOException("File already exists: $name")
            }
            val parsedParent = parse(parent)
            val parentDocId = resolveDocumentId(parsedParent)
                ?: throw FileNotFoundException("Parent not found")
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(parsedParent.treeUri, parentDocId)
            val created = DocumentsContract.createDocument(
                resolver,
                parentDocUri,
                DocumentsContract.Document.MIME_TYPE_DIR,
                name.value
            ) ?: throw IOException("Failed to create directory: $name")
            val parsedTarget = parse(target)
            docIdCache[cacheKey(parsedTarget.treeUriString, parsedTarget.relativePath)] =
                DocumentsContract.getDocumentId(created)
            target
        }

    override suspend fun delete(uri: VfsUri) = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val docId = resolveDocumentId(parsed) ?: throw FileNotFoundException(uri.displayPath())
        val docUri = DocumentsContract.buildDocumentUriUsingTree(parsed.treeUri, docId)
        val deleted = DocumentsContract.deleteDocument(resolver, docUri)
        if (!deleted) throw IOException("Failed to delete: ${uri.displayPath()}")
        invalidateCache(parsed.treeUriString, parsed.relativePath)
    }

    override suspend fun diskUsage(uri: VfsUri): DiskUsage? = withContext(Dispatchers.IO) {
        val parsed = parse(uri)
        val physicalPath = resolvePhysicalPath(parsed.treeUri) ?: return@withContext null
        LocalDiskUsageHelper.query(physicalPath)
    }

    private fun resolvePhysicalPath(treeUri: Uri): String? {
        if (treeUri.authority != "com.android.externalstorage.documents") return null
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return null
        val parts = treeDocId.split(':', limit = 2)
        val volumeId = parts.firstOrNull().orEmpty()
        if (volumeId.isEmpty()) return null

        if (volumeId.equals("primary", ignoreCase = true)) {
            return Environment.getExternalStorageDirectory().absolutePath
        }

        val directStorage = File("/storage/$volumeId")
        if (directStorage.exists()) return directStorage.absolutePath

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sm = context.getSystemService(StorageManager::class.java)
            sm?.storageVolumes?.firstOrNull { it.uuid.equals(volumeId, ignoreCase = true) }
                ?.directory?.absolutePath
                ?.let { return it }
        }
        return null
    }

    /**
     * Maps external-storage documents to the local path they are backed by, so that two trees
     * granting overlapping folders, or a tree and a `local://` path, compare equal.
     */
    override fun canonicalize(uri: VfsUri): VfsUri = runCatching {
        val parsed = parse(uri)
        val volumeRoot = resolvePhysicalPath(parsed.treeUri) ?: return uri
        val treeSubPath = DocumentsContract.getTreeDocumentId(parsed.treeUri).substringAfter(':', "")
        val physicalPath = listOf(volumeRoot, treeSubPath, parsed.relativePath)
            .filter { it.isNotEmpty() }
            .joinToString("/")
        VfsUri.local(File(physicalPath).canonicalPath)
    }.getOrDefault(uri)

    override fun parentOf(uri: VfsUri): VfsUri? {
        val parsed = parse(uri)
        if (parsed.relativePath.isEmpty()) return null
        val slash = parsed.relativePath.lastIndexOf('/')
        val parentRel = if (slash >= 0) parsed.relativePath.substring(0, slash) else ""
        return VfsUri.saf(parsed.treeUriString, parentRel)
    }

    override fun resolve(parent: VfsUri, childName: FileName): VfsUri {
        val parsed = parse(parent)
        val childRel = if (parsed.relativePath.isEmpty()) childName.value else "${parsed.relativePath}/${childName.value}"
        return VfsUri.saf(parsed.treeUriString, childRel)
    }

    private fun resolveMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    override suspend fun moveDirect(source: VfsUri, targetParent: VfsUri, newName: FileName): Boolean =
        withContext(Dispatchers.IO) {
            if (parentOf(source) != targetParent) return@withContext false
            val parsed = parse(source)
            val docId = resolveDocumentId(parsed) ?: return@withContext false
            val docUri = DocumentsContract.buildDocumentUriUsingTree(parsed.treeUri, docId)
            val renamed = runCatching {
                DocumentsContract.renameDocument(resolver, docUri, newName.value)
            }.getOrNull() ?: return@withContext false

            invalidateCache(parsed.treeUriString, parsed.relativePath)
            val targetRel = parse(resolve(targetParent, newName)).relativePath
            docIdCache[cacheKey(parsed.treeUriString, targetRel)] =
                DocumentsContract.getDocumentId(renamed)
            true
        }

    companion object {
        fun formatDisplayPath(uri: VfsUri): String {
            val slash = uri.path.indexOf('/')
            val encodedTree = if (slash >= 0) uri.path.substring(0, slash) else uri.path
            val rel = if (slash >= 0) uri.path.substring(slash + 1).trim('/') else ""
            val treeUri = Uri.parse(Uri.decode(encodedTree))
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }
                .getOrNull()
                ?.trimEnd(':')
                ?.ifEmpty { "External" }
                ?: "External"
            return if (rel.isEmpty()) "$rootId:/" else "$rootId:/$rel"
        }
    }
}