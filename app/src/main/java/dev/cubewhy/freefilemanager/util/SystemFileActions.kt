package dev.cubewhy.freefilemanager.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object SystemFileActions {
    private suspend fun materializeForExport(
        context: Context,
        vfsManager: VfsManager,
        node: VfsNode
    ): File = withContext(Dispatchers.IO) {
        if (node.uri.scheme == VfsUri.SCHEME_LOCAL) {
            val direct = File(node.uri.path)
            if (direct.canRead()) return@withContext direct
        }
        val exportDir = File(context.cacheDir, "export").apply { mkdirs() }
        val outFile = File(exportDir, node.name)
        vfsManager.openInputStream(node.uri).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        }
        outFile
    }

    private fun resolveMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    suspend fun share(context: Context, vfsManager: VfsManager, node: VfsNode) {
        val file = materializeForExport(context, vfsManager, node)
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val mime = resolveMimeType(node.name)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, node.name).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun openWithSystem(context: Context, vfsManager: VfsManager, node: VfsNode) {
        val file = materializeForExport(context, vfsManager, node)
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val mime = resolveMimeType(node.name)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, node.name).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    suspend fun shareMultiple(context: Context, vfsManager: VfsManager, nodes: List<VfsNode>) {
        val shareable = nodes.filter { !it.isDirectory && !it.isBrokenSymlink }
        if (shareable.isEmpty()) return
        if (shareable.size == 1) {
            share(context, vfsManager, shareable.first())
            return
        }

        val uris = ArrayList<Uri>(shareable.size)
        val mimeTypes = linkedSetOf<String>()
        for (node in shareable) {
            val file = materializeForExport(context, vfsManager, node)
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            uris.add(contentUri)
            mimeTypes.add(resolveMimeType(node.name))
        }

        val commonMime = resolveCommonMimeType(mimeTypes)
        val clipData = ClipData.newRawUri(null, uris.first()).apply {
            for (i in 1 until uris.size) {
                addItem(ClipData.Item(uris[i]))
            }
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = commonMime
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            this.clipData = clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun resolveCommonMimeType(mimeTypes: Set<String>): String {
        if (mimeTypes.isEmpty()) return "*/*"
        if (mimeTypes.size == 1) return mimeTypes.first()
        val prefixes = mimeTypes.map { it.substringBefore('/') }.toSet()
        return if (prefixes.size == 1 && prefixes.first() != "*") {
            "${prefixes.first()}/*"
        } else {
            "*/*"
        }
    }
}