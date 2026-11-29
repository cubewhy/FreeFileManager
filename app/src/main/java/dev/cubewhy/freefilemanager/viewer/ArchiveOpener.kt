package dev.cubewhy.freefilemanager.viewer

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.ui.graphics.Color
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.ArchiveRegistry
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri

class ArchiveOpener(
    private val archiveRegistry: ArchiveRegistry
) : NavigationOpener {
    override val id: String = "archive"
    override val labelRes: Int = R.string.viewer_archive
    override val icon = Icons.Default.FolderZip
    override val fileIconTint = Color(0xFF7E57C2)
    override val priority: Int = 10
    override val supportedExtensions: Set<String>
        get() = archiveRegistry.allReadableExtensions()

    override fun matches(node: VfsNode): Boolean {
        if (node.isDirectory) return false
        return archiveRegistry.findReadableFor(node.name) != null
    }

    override fun targetUri(node: VfsNode): VfsUri = VfsUri.archive(node.uri)
}