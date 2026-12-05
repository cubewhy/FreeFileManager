package dev.cubewhy.freefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import java.util.Locale

sealed interface FileOpener {
    val id: String
    @get:StringRes
    val labelRes: Int
    val icon: ImageVector
    val fileIcon: ImageVector get() = icon
    val fileIconTint: Color? get() = null
    val priority: Int get() = 0
    val showInOpenWith: Boolean get() = true
    val supportedExtensions: Set<String> get() = emptySet()
    val supportsThumbnail: Boolean get() = false

    fun matches(node: VfsNode): Boolean {
        if (node.isDirectory || supportedExtensions.isEmpty()) return false
        val lower = node.name.lowercase(Locale.US)
        val singleExt = lower.substringAfterLast('.', "")
        return supportedExtensions.any { ext ->
            if (ext.contains('.')) lower.endsWith(".$ext") else singleExt == ext
        }
    }

    suspend fun loadThumbnail(
        context: Context,
        node: VfsNode,
        vfsManager: VfsManager,
        sizePx: Int
    ): Bitmap? = null
}

interface ViewerOpener : FileOpener {
    val transparentContainer: Boolean get() = false

    @Composable
    fun Content(
        node: VfsNode,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    )

    @Composable
    fun Content(
        node: VfsNode,
        siblings: List<VfsNode>,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        Content(node, vfsManager, onClose, onMessage)
    }
}

interface NavigationOpener : FileOpener {
    fun targetUri(node: VfsNode): VfsUri
}

interface TextEditorFileOpener : FileOpener

class FileOpenerRegistry {
    private val openers = linkedMapOf<String, FileOpener>()

    fun register(opener: FileOpener) {
        openers[opener.id] = opener
    }

    fun unregister(id: String) {
        openers.remove(id)
    }

    fun allOpeners(): List<FileOpener> = openers.values.toList()

    fun openWithOpeners(): List<FileOpener> = openers.values.filter { it.showInOpenWith }

    fun findById(id: String): FileOpener? = openers[id]

    fun findMatchingOpeners(node: VfsNode): List<FileOpener> {
        if (node.isDirectory) return emptyList()
        return openers.values
            .filter { it.matches(node) }
            .sortedByDescending { it.priority }
    }

    fun findDefaultOpener(node: VfsNode): FileOpener? {
        if (node.isDirectory) return null
        return openers.values
            .filter { it.matches(node) }
            .maxByOrNull { it.priority }
    }
}