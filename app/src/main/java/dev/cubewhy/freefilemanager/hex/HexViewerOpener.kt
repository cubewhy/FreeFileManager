package dev.cubewhy.freefilemanager.hex

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Memory
import androidx.compose.runtime.Composable
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.viewer.ViewerOpener

object HexViewerOpener : ViewerOpener {
    override val id: String = "hex"
    override val labelRes: Int = R.string.hex_editor_title
    override val icon = Icons.Default.Memory
    override val fileIcon = Icons.Default.Memory
    override val supportedExtensions: Set<String> = setOf("bin", "so", "dex", "o", "elf", "dat", "img")

    @Composable
    override fun Content(
        node: VfsNode,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        HexEditorScreen(
            node = node,
            vfsManager = vfsManager,
            onClose = onClose,
            onMessage = onMessage
        )
    }
}