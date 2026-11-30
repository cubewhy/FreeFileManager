package dev.cubewhy.freefilemanager.editor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Description
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.viewer.TextEditorFileOpener

object TextEditorOpener : TextEditorFileOpener {
    override val id: String = "text"
    override val labelRes: Int = R.string.viewer_text
    override val icon = Icons.Default.Description
    override val fileIcon = Icons.AutoMirrored.Filled.InsertDriveFile
    override val supportedExtensions: Set<String> =
        SyntaxRegistry.ALL
            .flatMapTo(linkedSetOf()) { it.extensions }
            .apply { addAll(setOf("gitignore", "mk", "cmake")) }
}