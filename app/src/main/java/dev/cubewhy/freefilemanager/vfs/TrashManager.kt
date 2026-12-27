package dev.cubewhy.freefilemanager.vfs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class TrashStorageRoot(
    val id: String,
    val label: String,
    val rootUri: VfsUri
)

data class TrashEntry(
    val id: String,
    val storageId: String,
    val storageLabel: String,
    val name: String,
    val originalUri: VfsUri,
    val originalParentUri: VfsUri,
    val trashedUri: VfsUri,
    val metadataUri: VfsUri,
    val isDirectory: Boolean,
    val size: Long,
    val trashedAt: Long
) {
    fun toVfsNode(): VfsNode = VfsNode(
        uri = trashedUri,
        name = name,
        isDirectory = isDirectory,
        size = size,
        lastModified = trashedAt
    )
}

class TrashManager(
    private val vfsManager: VfsManager
) {
    fun isInsideTrash(uri: VfsUri): Boolean {
        val path = uri.path
        return path.contains("/$TRASH_DIR_NAME/") || path.endsWith("/$TRASH_DIR_NAME")
    }

    fun canUseTrash(uri: VfsUri, knownRoots: List<TrashStorageRoot>): Boolean {
        if (uri.scheme == VfsUri.SCHEME_REMOTE || uri.scheme == VfsUri.SCHEME_ARCHIVE) {
            return false
        }
        if (isInsideTrash(uri)) return false
        return resolveStorageRoot(uri, knownRoots) != null
    }

    fun canUseTrash(nodes: List<VfsNode>, knownRoots: List<TrashStorageRoot>): Boolean {
        if (nodes.isEmpty()) return false
        return nodes.all { canUseTrash(it.uri, knownRoots) }
    }

    fun resolveStorageRoot(
        uri: VfsUri,
        knownRoots: List<TrashStorageRoot>
    ): TrashStorageRoot? {
        if (uri.scheme == VfsUri.SCHEME_REMOTE || uri.scheme == VfsUri.SCHEME_ARCHIVE) {
            return null
        }

        val normalizedTarget = normalizeLocalPath(uri)

        return when (uri.scheme) {
            VfsUri.SCHEME_LOCAL -> {
                val targetPath = normalizedTarget ?: return null
                knownRoots
                    .filter { it.rootUri.scheme == VfsUri.SCHEME_LOCAL }
                    .sortedByDescending { normalizeRawPath(it.rootUri.path).length }
                    .firstOrNull { root ->
                        val rootPath = normalizeRawPath(root.rootUri.path)
                        targetPath == rootPath ||
                                targetPath.startsWith(if (rootPath == "/") "/" else "$rootPath/")
                    }
                    ?.takeIf { root ->
                        // Never allow trashing a storage root itself
                        normalizeRawPath(root.rootUri.path) != targetPath
                    }
            }

            VfsUri.SCHEME_SAF -> {
                val targetTree = uri.path.substringBefore('/')
                knownRoots.firstOrNull { root ->
                    root.rootUri.scheme == VfsUri.SCHEME_SAF &&
                            root.rootUri.path.substringBefore('/') == targetTree &&
                            uri.path.substringAfter('/', "").isNotEmpty()
                }
            }

            else -> null
        }
    }

    suspend fun moveToTrash(
        node: VfsNode,
        knownRoots: List<TrashStorageRoot>,
        onProgress: (currentName: String, bytesDelta: Long) -> Unit
    ): TrashEntry = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val storageRoot = resolveStorageRoot(node.uri, knownRoots)
            ?: throw UnsupportedOperationException("Trash is not supported for this location")
        val parentUri = vfsManager.parentOf(node.uri)
            ?: throw UnsupportedOperationException("Cannot move root directory to trash")

        if (!vfsManager.isWritable(storageRoot.rootUri)) {
            throw IOException("Storage is read-only: ${storageRoot.label}")
        }

        val trashDir = vfsManager.resolve(storageRoot.rootUri, TRASH_DIR_NAME)
        val filesDir = vfsManager.resolve(trashDir, FILES_SUBDIR)
        val infoDir = vfsManager.resolve(trashDir, INFO_SUBDIR)

        ensureDirectory(trashDir)
        ensureDirectory(filesDir)
        ensureDirectory(infoDir)

        val id = UUID.randomUUID().toString()
        val metaUri = vfsManager.resolve(infoDir, "$id.json")
        val conflictSession = dev.cubewhy.freefilemanager.task.ConflictSession()

        val movedUri = vfsManager.moveWithProgress(
            source = node,
            targetDir = filesDir,
            conflictSession = conflictSession,
            targetName = id,
            onProgress = onProgress
        ) ?: throw IOException("Failed to move item to trash: ${node.name}")

        val entry = TrashEntry(
            id = id,
            storageId = storageRoot.id,
            storageLabel = storageRoot.label,
            name = node.name,
            originalUri = node.uri,
            originalParentUri = parentUri,
            trashedUri = movedUri,
            metadataUri = metaUri,
            isDirectory = node.isDirectory,
            size = if (node.isDirectory) 0L else node.size.coerceAtLeast(0L),
            trashedAt = System.currentTimeMillis()
        )

        writeMetadata(entry)
        entry
    }

    suspend fun listEntries(knownRoots: List<TrashStorageRoot>): List<TrashEntry> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<TrashEntry>()
            for (root in knownRoots) {
                currentCoroutineContext().ensureActive()
                val trashDir = vfsManager.resolve(root.rootUri, TRASH_DIR_NAME)
                val infoDir = vfsManager.resolve(trashDir, INFO_SUBDIR)
                if (!runCatching { vfsManager.exists(infoDir) }.getOrDefault(false)) {
                    continue
                }
                val metaNodes = runCatching { vfsManager.list(infoDir) }.getOrDefault(emptyList())
                for (metaNode in metaNodes) {
                    currentCoroutineContext().ensureActive()
                    if (metaNode.isDirectory || !metaNode.name.endsWith(".json")) continue
                    val parsed = readMetadata(root, metaNode.uri) ?: continue
                    val payloadExists = runCatching { vfsManager.exists(parsed.trashedUri) }
                        .getOrDefault(false)
                    if (!payloadExists) {
                        try { vfsManager.delete(metaNode.uri) } catch (_: Throwable) {}
                        continue
                    }
                    result.add(parsed)
                }
            }
            result.sortedByDescending { it.trashedAt }
        }

    suspend fun restore(
        entry: TrashEntry,
        conflictSession: dev.cubewhy.freefilemanager.task.ConflictSession,
        onProgress: (currentName: String, bytesDelta: Long) -> Unit
    ): VfsUri? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (!vfsManager.exists(entry.trashedUri)) {
            try { vfsManager.delete(entry.metadataUri) } catch (_: Throwable) {}
            throw IOException("Trashed item no longer exists: ${entry.name}")
        }

        ensureDirectoryChain(entry.originalParentUri)

        val restoredUri = vfsManager.moveWithProgress(
            source = entry.toVfsNode(),
            targetDir = entry.originalParentUri,
            conflictSession = conflictSession,
            targetName = entry.name,
            onProgress = onProgress
        )

        if (restoredUri != null) {
            try { vfsManager.delete(entry.metadataUri) } catch (_: Throwable) {}
        }
        restoredUri
    }

    suspend fun deletePermanently(entry: TrashEntry) = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (runCatching { vfsManager.exists(entry.trashedUri) }.getOrDefault(false)) {
            vfsManager.delete(entry.trashedUri)
        }
        if (runCatching { vfsManager.exists(entry.metadataUri) }.getOrDefault(false)) {
            vfsManager.delete(entry.metadataUri)
        }
    }

    private suspend fun ensureDirectory(dirUri: VfsUri) {
        if (runCatching { vfsManager.exists(dirUri) }.getOrDefault(false)) return
        val parent = vfsManager.parentOf(dirUri)
            ?: throw IOException("Invalid trash directory: ${dirUri.displayPath()}")
        val name = dirUri.displayPath().trimEnd('/').substringAfterLast('/')
        vfsManager.createDirectory(parent, name)
    }

    private suspend fun ensureDirectoryChain(targetDir: VfsUri) {
        val existing = runCatching { vfsManager.stat(targetDir) }.getOrNull()
        if (existing != null) {
            if (!existing.isDirectory) {
                throw IOException("Restore destination is a file: ${targetDir.displayPath()}")
            }
            return
        }

        val missing = ArrayDeque<Pair<VfsUri, String>>()
        var cursor = targetDir
        while (true) {
            val parent = vfsManager.parentOf(cursor)
                ?: throw IOException("Destination parent not found: ${targetDir.displayPath()}")
            val name = cursor.displayPath().trimEnd('/').substringAfterLast('/')
            if (name.isEmpty()) {
                throw IOException("Invalid destination path: ${targetDir.displayPath()}")
            }
            missing.addFirst(parent to name)
            val parentStat = runCatching { vfsManager.stat(parent) }.getOrNull()
            if (parentStat != null) {
                if (!parentStat.isDirectory) {
                    throw IOException("Parent path is a file: ${parent.displayPath()}")
                }
                break
            }
            cursor = parent
        }

        for ((parent, name) in missing) {
            vfsManager.createDirectory(parent, name)
        }
    }

    private suspend fun writeMetadata(entry: TrashEntry) {
        val json = JSONObject().apply {
            put("id", entry.id)
            put("name", entry.name)
            put("originalUri", entry.originalUri.toUriString())
            put("originalParentUri", entry.originalParentUri.toUriString())
            put("trashedUri", entry.trashedUri.toUriString())
            put("isDirectory", entry.isDirectory)
            put("size", entry.size)
            put("trashedAt", entry.trashedAt)
        }.toString()

        vfsManager.openOutputStream(entry.metadataUri).use { out ->
            out.write(json.toByteArray(Charsets.UTF_8))
        }
    }

    private suspend fun readMetadata(root: TrashStorageRoot, metadataUri: VfsUri): TrashEntry? {
        return runCatching {
            val text = vfsManager.openInputStream(metadataUri).use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            }
            val obj = JSONObject(text)
            val id = obj.getString("id")
            val name = obj.getString("name")
            val originalUri = VfsUri.parse(obj.getString("originalUri"))
            val originalParentUri = VfsUri.parse(obj.getString("originalParentUri"))
            val trashedUri = VfsUri.parse(obj.getString("trashedUri"))
            TrashEntry(
                id = id,
                storageId = root.id,
                storageLabel = root.label,
                name = name,
                originalUri = originalUri,
                originalParentUri = originalParentUri,
                trashedUri = trashedUri,
                metadataUri = metadataUri,
                isDirectory = obj.optBoolean("isDirectory", false),
                size = obj.optLong("size", 0L),
                trashedAt = obj.optLong("trashedAt", 0L)
            )
        }.getOrNull()
    }

    private fun normalizeLocalPath(uri: VfsUri): String? {
        if (uri.scheme != VfsUri.SCHEME_LOCAL) return null
        val path = normalizeRawPath(uri.path)
        return when {
            path == "/sdcard" -> PRIMARY_EMULATED_ROOT
            path.startsWith("/sdcard/") -> "$PRIMARY_EMULATED_ROOT/${path.removePrefix("/sdcard/")}"
            else -> path
        }
    }

    private fun normalizeRawPath(raw: String): String {
        val abs = runCatching { File(raw).absolutePath }.getOrDefault(raw)
        return if (abs.length > 1) abs.trimEnd('/') else abs
    }

    companion object {
        const val TRASH_DIR_NAME = ".ffm_trash"
        private const val FILES_SUBDIR = "files"
        private const val INFO_SUBDIR = "info"
        private const val PRIMARY_EMULATED_ROOT = "/storage/emulated/0"
    }
}