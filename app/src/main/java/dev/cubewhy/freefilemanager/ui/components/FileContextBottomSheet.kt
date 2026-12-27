package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Shortcut
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkRemove
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.state.PaneSide
import dev.cubewhy.freefilemanager.ui.state.WorkspaceLayoutMode
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.FolderSizeResult
import dev.cubewhy.freefilemanager.vfs.VfsNode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class TransferLabels(
    val directionIcon: ImageVector?,
    val copyLabel: String,
    val moveLabel: String
)

@Composable
private fun rememberTransferLabels(
    pane: PaneSide,
    layoutMode: WorkspaceLayoutMode
): TransferLabels {
    val isTabbed = layoutMode == WorkspaceLayoutMode.TABBED
    val directionIcon = when {
        isTabbed -> null
        pane == PaneSide.LEFT -> Icons.AutoMirrored.Filled.ArrowForward
        else -> Icons.AutoMirrored.Filled.ArrowBack
    }
    val copyLabel = when {
        isTabbed -> stringResource(R.string.action_copy_to_queue)
        pane == PaneSide.LEFT -> stringResource(R.string.action_copy_to_right)
        else -> stringResource(R.string.action_copy_to_left)
    }
    val moveLabel = when {
        isTabbed -> stringResource(R.string.action_move_to_queue)
        pane == PaneSide.LEFT -> stringResource(R.string.action_move_to_right)
        else -> stringResource(R.string.action_move_to_left)
    }
    return TransferLabels(directionIcon, copyLabel, moveLabel)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextSheetContainer(
    showLongPressHints: Boolean = true,
    showFirstTimeLongPressHint: Boolean = false,
    hasLongPressActions: Boolean = false,
    onLongPressHintShown: () -> Unit = {},
    onDismiss: () -> Unit,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val maxSheetHeight = with(density) {
        (LocalWindowInfo.current.containerSize.height * 0.80f).toDp()
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    val scrollState = rememberScrollState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .navigationBarsPadding()
        ) {
            header()

            if (showFirstTimeLongPressHint && showLongPressHints && hasLongPressActions) {
                LongPressHintBanner(onDismiss = onLongPressHintShown)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
            ) {
                content()
            }
        }
    }
}

@Composable
fun FileContextBottomSheet(
    pane: PaneSide,
    node: VfsNode,
    canChangePermissions: Boolean,
    canCreateSymlink: Boolean,
    canCreateSymlinkToOpposite: Boolean = false,
    isBookmarked: Boolean,
    layoutMode: WorkspaceLayoutMode = WorkspaceLayoutMode.DUAL_PANE,
    canOpenInNewTab: Boolean = false,
    folderSize: FolderSizeResult? = null,
    showLongPressHints: Boolean = true,
    showFirstTimeLongPressHint: Boolean = false,
    onLongPressHintShown: () -> Unit = {},

    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDeletePermanently: (() -> Unit)? = null,
    onMultiSelect: () -> Unit,
    onOpenWith: () -> Unit,
    onCompress: () -> Unit,
    onPermissions: () -> Unit,
    onToggleBookmark: () -> Unit,
    onShare: () -> Unit,
    onChecksum: () -> Unit,
    onGoToTarget: () -> Unit,
    onCreateSymlink: () -> Unit,
    onCreateSymlinkCustom: () -> Unit,
    onOpenInNewTab: (() -> Unit)? = null,
    onCalculateFolderSize: (() -> Unit)? = null,
    onCancelFolderSize: (() -> Unit)? = null,
) {
    val isTabbed = layoutMode == WorkspaceLayoutMode.TABBED
    val transfer = rememberTransferLabels(pane, layoutMode)
    val hasLongPressActions = canCreateSymlink || onDeletePermanently != null

    ContextSheetContainer(
        onDismiss = onDismiss,
        showLongPressHints = showLongPressHints,
        showFirstTimeLongPressHint = showFirstTimeLongPressHint,
        hasLongPressActions = hasLongPressActions,
        onLongPressHintShown = onLongPressHintShown,
        header = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = when {
                        node.isBrokenSymlink -> Icons.Default.LinkOff
                        node.isDirectory -> Icons.Default.Folder
                        else -> Icons.AutoMirrored.Filled.InsertDriveFile
                    },
                    contentDescription = null,
                    tint = when {
                        node.isBrokenSymlink -> MaterialTheme.colorScheme.error
                        node.isDirectory -> Color(0xFFFFB300)
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = node.uri.displayPath(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
    ) {
        if (node.isSymlink) {
            val targetDisplay = when {
                node.isBrokenSymlink && !node.symlinkTarget.isNullOrEmpty() ->
                    stringResource(R.string.meta_symlink_broken_target, node.symlinkTarget)
                !node.symlinkTarget.isNullOrEmpty() -> node.symlinkTarget
                node.isBrokenSymlink -> stringResource(R.string.meta_symlink_broken)
                else -> "-"
            }
            MetadataRow(
                label = stringResource(R.string.meta_symlink_target),
                value = targetDisplay,
                monospace = true
            )
        }

        val permDisplay = when {
            node.permissions.isNotEmpty() && node.octalMode.isNotEmpty() ->
                "${node.permissions} (${node.octalMode})"
            node.permissions.isNotEmpty() -> node.permissions
            else -> "-"
        }
        MetadataRow(
            label = stringResource(R.string.meta_permissions),
            value = permDisplay,
            monospace = true
        )
        if (node.owner.isNotEmpty()) {
            MetadataRow(
                label = stringResource(R.string.meta_owner),
                value = node.owner,
                monospace = true
            )
        }
        val isFolderCalculable = node.isDirectory && !node.isBrokenSymlink && onCalculateFolderSize != null
        val isCalculatingSize = isFolderCalculable && folderSize?.isCalculating == true
        val folderSizeText = if (node.isDirectory && folderSize != null) {
            formatFolderSizeValue(folderSize)
        } else {
            null
        }
        val sizeClickAction: (() -> Unit)? = when {
            isCalculatingSize -> onCancelFolderSize
            isFolderCalculable -> onCalculateFolderSize
            else -> null
        }
        val sizeValueColor = if (isFolderCalculable && folderSize == null) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface
        }
        MetadataRow(
            label = stringResource(R.string.meta_size),
            value = when {
                node.isBrokenSymlink -> stringResource(R.string.meta_symlink_broken)
                node.isDirectory -> folderSizeText ?: if (isFolderCalculable) {
                    stringResource(R.string.meta_folder_size_click_to_calculate)
                } else {
                    stringResource(R.string.meta_directory)
                }
                else -> formatBytes(node.size)
            },
            valueColor = sizeValueColor,
            onValueClick = sizeClickAction,
            trailingValueIcon = if (isCalculatingSize && onCancelFolderSize != null) {
                Icons.Default.Close
            } else {
                null
            },
            trailingValueIconContentDescription = if (isCalculatingSize && onCancelFolderSize != null) {
                stringResource(R.string.action_cancel_folder_size)
            } else {
                null
            }
        )
        MetadataRow(
            label = stringResource(R.string.meta_modified),
            value = if (node.lastModified > 0L) formatDateTime(node.lastModified) else "-"
        )

        Spacer(modifier = Modifier.height(6.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(4.dp))

        if (isTabbed && canOpenInNewTab && onOpenInNewTab != null) {
            SheetActionItem(
                icon = Icons.Default.Tab,
                label = stringResource(R.string.action_open_in_new_tab),
                onClick = onOpenInNewTab
            )
        }
        SheetActionItem(
            icon = Icons.Default.ContentCopy,
            trailingIcon = transfer.directionIcon,
            label = transfer.copyLabel,
            onClick = onCopy
        )
        SheetActionItem(
            icon = Icons.AutoMirrored.Filled.DriveFileMove,
            trailingIcon = transfer.directionIcon,
            label = transfer.moveLabel,
            onClick = onMove
        )
        SheetActionItem(
            icon = Icons.Default.DriveFileRenameOutline,
            label = stringResource(R.string.action_rename),
            onClick = onRename
        )
        SheetActionItem(
            icon = Icons.Default.Checklist,
            label = stringResource(R.string.action_multi_select),
            onClick = onMultiSelect
        )
        if (!node.isDirectory && !node.isBrokenSymlink) {
            SheetActionItem(
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                label = stringResource(R.string.action_open_with),
                onClick = onOpenWith
            )
            SheetActionItem(
                icon = Icons.Default.Share,
                label = stringResource(R.string.action_share),
                onClick = onShare
            )
            SheetActionItem(
                icon = Icons.Default.Fingerprint,
                label = stringResource(R.string.action_checksum),
                onClick = onChecksum
            )
        }
        if (node.isSymlink && !node.isBrokenSymlink) {
            SheetActionItem(
                icon = Icons.AutoMirrored.Filled.Shortcut,
                label = stringResource(R.string.action_go_to_target),
                onClick = onGoToTarget
            )
        }
        if (canCreateSymlink) {
            SheetActionItem(
                icon = Icons.Default.Link,
                trailingIcon = if (canCreateSymlinkToOpposite) transfer.directionIcon else null,
                label = stringResource(R.string.action_create_symlink),
                showLongPressDot = showLongPressHints,
                onClick = if (canCreateSymlinkToOpposite) onCreateSymlink else onCreateSymlinkCustom,
                onLongClick = onCreateSymlinkCustom
            )
        }
        SheetActionItem(
            icon = Icons.Default.FolderZip,
            label = stringResource(R.string.action_compress),
            onClick = onCompress
        )
        if (canChangePermissions) {
            SheetActionItem(
                icon = Icons.Default.AdminPanelSettings,
                label = stringResource(R.string.action_permissions),
                onClick = onPermissions
            )
        }
        SheetActionItem(
            icon = if (isBookmarked) Icons.Default.BookmarkRemove else Icons.Default.BookmarkAdd,
            label = stringResource(
                if (isBookmarked) R.string.action_remove_bookmark else R.string.action_add_bookmark
            ),
            onClick = onToggleBookmark
        )
        SheetActionItem(
            icon = Icons.Default.Delete,
            label = stringResource(R.string.action_delete),
            tint = MaterialTheme.colorScheme.error,
            showLongPressDot = showLongPressHints,
            onClick = onDelete,
            onLongClick = onDeletePermanently
        )
    }
}

@Composable
fun MultiFileContextBottomSheet(
    pane: PaneSide,
    nodes: List<VfsNode>,
    layoutMode: WorkspaceLayoutMode = WorkspaceLayoutMode.DUAL_PANE,
    showLongPressHints: Boolean = true,
    showFirstTimeLongPressHint: Boolean = false,
    onLongPressHintShown: () -> Unit = {},
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onCompress: () -> Unit,
    onDelete: () -> Unit,
    onDeletePermanently: (() -> Unit)? = null,
    onCompareChecksum: (() -> Unit)? = null,
    onCompareDiff: (() -> Unit)? = null
) {
    val transfer = rememberTransferLabels(pane, layoutMode)
    val canShare = nodes.any { !it.isDirectory && !it.isBrokenSymlink }
    val canCompareTwoFiles = nodes.size == 2 && nodes.all { !it.isDirectory && !it.isBrokenSymlink }
    val totalFileBytes = nodes
        .filterNot { it.isDirectory || it.isBrokenSymlink }
        .sumOf { it.size.coerceAtLeast(0L) }

    val hasLongPressActions = onDeletePermanently != null

    ContextSheetContainer(
        onDismiss = onDismiss,
        showLongPressHints = showLongPressHints,
        showFirstTimeLongPressHint = showFirstTimeLongPressHint,
        hasLongPressActions = hasLongPressActions,
        onLongPressHintShown = onLongPressHintShown,
        header = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Checklist,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.msg_selected_count, nodes.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (totalFileBytes > 0L) {
                        Text(
                            text = formatBytes(totalFileBytes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            HorizontalDivider()
            Spacer(modifier = Modifier.height(4.dp))
        }
    ) {
        SheetActionItem(
            icon = Icons.Default.ContentCopy,
            trailingIcon = transfer.directionIcon,
            label = transfer.copyLabel,
            onClick = onCopy
        )
        SheetActionItem(
            icon = Icons.AutoMirrored.Filled.DriveFileMove,
            trailingIcon = transfer.directionIcon,
            label = transfer.moveLabel,
            onClick = onMove
        )
        SheetActionItem(
            icon = Icons.Default.DriveFileRenameOutline,
            label = stringResource(R.string.action_rename),
            onClick = onRename
        )
        if (canShare) {
            SheetActionItem(
                icon = Icons.Default.Share,
                label = stringResource(R.string.action_share),
                onClick = onShare
            )
        }
        if (canCompareTwoFiles) {
            if (onCompareChecksum != null) {
                SheetActionItem(
                    icon = Icons.Default.Fingerprint,
                    label = stringResource(R.string.action_compare_checksum),
                    onClick = onCompareChecksum
                )
            }
            if (onCompareDiff != null) {
                SheetActionItem(
                    icon = Icons.AutoMirrored.Filled.CompareArrows,
                    label = stringResource(R.string.action_compare_diff),
                    onClick = onCompareDiff
                )
            }
        }
        SheetActionItem(
            icon = Icons.Default.FolderZip,
            label = stringResource(R.string.action_compress),
            onClick = onCompress
        )
        SheetActionItem(
            icon = Icons.Default.Delete,
            label = stringResource(R.string.action_delete),
            tint = MaterialTheme.colorScheme.error,
            showLongPressDot = showLongPressHints,
            onClick = onDelete,
            onLongClick = onDeletePermanently
        )
    }
}

@Composable
private fun MetadataRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    onValueClick: (() -> Unit)? = null,
    trailingValueIcon: ImageVector? = null,
    trailingValueIconContentDescription: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp)
        )
        Row(
            modifier = if (onValueClick != null) {
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onValueClick)
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            } else {
                Modifier
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = value,
                fontSize = 12.sp,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                color = valueColor,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (trailingValueIcon != null) {
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = trailingValueIcon,
                    contentDescription = trailingValueIconContentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun LongPressHintBanner(
    onDismiss: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.msg_long_press_hint_banner),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_got_it))
            }
        }
    }
}

@Composable
private fun SheetActionItem(
    icon: ImageVector,
    label: String,
    trailingIcon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    showLongPressDot: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick?.let { callback ->
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        callback()
                    }
                }
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        if (onLongClick != null && showLongPressDot) {
            Box(
                modifier = Modifier
                    .padding(end = if (trailingIcon != null) 8.dp else 0.dp)
                    .size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB (%d B)".format(kb, bytes)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.2f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}

private fun formatDateTime(millis: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
}

@Composable
private fun formatFolderSizeValue(result: FolderSizeResult): String {
    val sizeText = ByteSizeFormatter.format(result.bytes)
    val countText = stringResource(
        R.string.meta_folder_contents_count,
        result.fileCount,
        result.folderCount
    )
    return when {
        result.isCalculating && result.fileCount == 0 && result.folderCount == 0 && result.bytes == 0L ->
            stringResource(R.string.meta_folder_size_calculating)
        result.isCalculating ->
            stringResource(R.string.meta_folder_size_calculating_progress, sizeText, countText)
        result.limitReached ->
            stringResource(R.string.meta_folder_size_partial_limit, sizeText, countText)
        result.skippedCount > 0 ->
            stringResource(R.string.meta_folder_size_partial_skipped, sizeText, countText, result.skippedCount)
        else -> "$sizeText ($countText)"
    }
}
