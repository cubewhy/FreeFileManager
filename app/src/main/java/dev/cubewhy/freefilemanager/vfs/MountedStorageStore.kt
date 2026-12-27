package dev.cubewhy.freefilemanager.vfs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import androidx.core.net.toUri
import androidx.core.content.edit

class MountedStorageStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("ffm_external_mounts", Context.MODE_PRIVATE)

    fun load(): List<MountedStorage> {
        val raw = prefs.getString(KEY_MOUNTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val treeUri = obj.optString("treeUri")
                    val label = obj.optString("label")
                    if (treeUri.isNotEmpty()) {
                        add(MountedStorage(treeUri = treeUri, label = label.ifEmpty { treeUri }))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun add(treeUri: Uri): MountedStorage? {
        val resolver = context.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(treeUri, flags) }
            .onFailure {
                try {
                    resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Throwable) {}
            }

        if (!isMountAlive(treeUri)) return null

        val label = resolveLabel(treeUri)
        val mount = MountedStorage(treeUri = treeUri.toString(), label = label)
        val updated = load().filterNot { it.treeUri == mount.treeUri } + mount
        save(updated)
        return mount
    }

    fun remove(treeUriString: String): List<MountedStorage> {
        releasePermission(treeUriString)
        val updated = load().filterNot { it.treeUri == treeUriString }
        save(updated)
        return updated
    }

    fun reorder(orderedTreeUris: List<String>): List<MountedStorage> {
        val current = load()
        val byUri = current.associateBy { it.treeUri }
        val ordered = buildList {
            val seen = hashSetOf<String>()
            for (uri in orderedTreeUris) {
                val item = byUri[uri] ?: continue
                if (seen.add(uri)) add(item)
            }
            for (item in current) {
                if (seen.add(item.treeUri)) add(item)
            }
        }
        save(ordered)
        return ordered
    }

    fun pruneDeadMounts(): List<MountedStorage> {
        val persistedSet = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri.toString() }
            .toSet()

        val current = load()
        val alive = mutableListOf<MountedStorage>()
        var changed = false

        for (mount in current) {
            val uri = mount.treeUri.toUri()
            val hasPerm = mount.treeUri in persistedSet
            if (hasPerm && isMountAlive(uri)) {
                alive.add(mount)
            } else {
                releasePermission(mount.treeUri)
                changed = true
            }
        }

        if (changed) {
            save(alive)
        }
        return alive
    }

    private fun isMountAlive(treeUri: Uri): Boolean {
        return runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            val exists = context.contentResolver.query(
                rootDocUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { cursor -> cursor.moveToFirst() } == true
            if (!exists) return@runCatching false

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { true } == true
        }.getOrDefault(false)
    }

    private fun resolveLabel(treeUri: Uri): String {
        val queried = runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            context.contentResolver.query(
                rootDocUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()

        if (!queried.isNullOrBlank()) return queried

        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        return docId.substringAfterLast('/').ifEmpty { docId.trimEnd(':') }.ifEmpty { "External" }
    }

    private fun releasePermission(treeUriString: String) {
        try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.releasePersistableUriPermission(treeUriString.toUri(), flags)
        } catch (_: Throwable) {}
    }

    private fun save(mounts: List<MountedStorage>) {
        val array = JSONArray()
        mounts.forEach { mount ->
            array.put(
                JSONObject().apply {
                    put("treeUri", mount.treeUri)
                    put("label", mount.label)
                }
            )
        }
        prefs.edit { putString(KEY_MOUNTS, array.toString()) }
    }

    companion object {
        private const val KEY_MOUNTS = "mounts"
    }
}