package dev.cubewhy.freefilemanager.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Shortcut
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.viewer.FileOpenerRegistry
import dev.cubewhy.freefilemanager.viewer.ThumbnailCacheEntry
import dev.cubewhy.freefilemanager.viewer.ThumbnailLoader

@Composable
fun FileNodeIcon(
    node: VfsNode,
    openerRegistry: FileOpenerRegistry,
    thumbnailLoader: ThumbnailLoader,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    showSymlinkBadge: Boolean = true
) {
    val density = LocalDensity.current
    val sizePx = remember(size, density) {
        with(density) { size.roundToPx().coerceAtLeast(1) }
    }

    val matchedOpener = remember(node.uri, node.name, node.isDirectory, openerRegistry) {
        if (node.isDirectory) null else openerRegistry.findDefaultOpener(node)
    }

    val fallbackIcon = when {
        node.isBrokenSymlink -> Icons.Default.LinkOff
        node.isDirectory -> Icons.Default.Folder
        else -> matchedOpener?.fileIcon ?: Icons.AutoMirrored.Filled.InsertDriveFile
    }

    val fallbackTint = when {
        node.isBrokenSymlink -> MaterialTheme.colorScheme.error
        node.isDirectory -> Color(0xFFFFB300)
        else -> matchedOpener?.fileIconTint ?: MaterialTheme.colorScheme.onSurfaceVariant
    }

    val cachedEntry = remember(node.uri, node.size, node.lastModified, sizePx, thumbnailLoader) {
        thumbnailLoader.getCached(node, sizePx)
    }

    var thumbnailBitmap by remember(node.uri, node.size, node.lastModified, sizePx) {
        mutableStateOf((cachedEntry as? ThumbnailCacheEntry.Hit)?.bitmap)
    }

    LaunchedEffect(node.uri, node.size, node.lastModified, sizePx, cachedEntry) {
        if (cachedEntry == null) {
            thumbnailBitmap = thumbnailLoader.loadThumbnail(node, sizePx)
        }
    }

    Box(modifier = modifier.size(size)) {
        val bitmap: Bitmap? = thumbnailBitmap
        if (node.isDirectory) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = fallbackTint,
                modifier = Modifier.fillMaxSize()
            )
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(size * 0.58f)
                        .clip(RoundedCornerShape(4.dp))
                )
            }
        } else if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(4.dp))
            )
        } else {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = fallbackTint,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (showSymlinkBadge && node.isSymlink && !node.isBrokenSymlink) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(11.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Shortcut,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(1.dp)
                )
            }
        }
    }
}