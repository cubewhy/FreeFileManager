package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.state.PendingOpType
import dev.cubewhy.freefilemanager.ui.state.PendingQueueState
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.viewer.FileOpenerRegistry
import dev.cubewhy.freefilemanager.viewer.ThumbnailLoader

private data class QueuedNodeEntry(
    val operationId: Long,
    val type: PendingOpType,
    val sourceDir: VfsUri,
    val node: VfsNode
) {
    val key: String get() = "$operationId:${node.uri.toUriString()}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PendingQueueBottomSheet(
    queue: PendingQueueState,
    destinationUri: VfsUri,
    openerRegistry: FileOpenerRegistry,
    thumbnailLoader: ThumbnailLoader,
    onDismiss: () -> Unit,
    onRemoveItem: (operationId: Long, nodeUri: VfsUri) -> Unit,
    onClearAll: () -> Unit,
    onPasteAll: () -> Unit
) {
    val density = LocalDensity.current
    val maxSheetHeight = with(density) {
        (LocalWindowInfo.current.containerSize.height * 0.72f).toDp()
    }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )

    val flattenedEntries = remember(queue.items) {
        queue.items.flatMap { op ->
            op.items.map { node ->
                QueuedNodeEntry(
                    operationId = op.id,
                    type = op.type,
                    sourceDir = op.sourceDir,
                    node = node
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.queue_sheet_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.queue_sheet_summary, flattenedEntries.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (flattenedEntries.isNotEmpty()) {
                    TextButton(onClick = onClearAll) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.queue_action_clear))
                    }
                }
            }

            HorizontalDivider()

            if (flattenedEntries.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp, horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = stringResource(R.string.queue_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .animateContentSize(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                ) {
                    items(
                        items = flattenedEntries,
                        key = { it.key }
                    ) { entry ->
                        PendingNodeRow(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(durationMillis = 150),
                                fadeOutSpec = tween(durationMillis = 150),
                                placementSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ),
                            entry = entry,
                            openerRegistry = openerRegistry,
                            thumbnailLoader = thumbnailLoader,
                            onRemove = { onRemoveItem(entry.operationId, entry.node.uri) }
                        )
                    }
                }

                HorizontalDivider()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.queue_destination,
                            destinationUri.displayPath()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onPasteAll,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentPaste,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.queue_action_paste_all))
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingNodeRow(
    entry: QueuedNodeEntry,
    openerRegistry: FileOpenerRegistry,
    thumbnailLoader: ThumbnailLoader,
    modifier: Modifier = Modifier,
    onRemove: () -> Unit
) {
    val isCopy = entry.type == PendingOpType.COPY
    val subtitle = stringResource(
        if (isCopy) R.string.queue_copy_from else R.string.queue_move_from,
        entry.sourceDir.displayPath()
    )
    val badgeColor = if (isCopy) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.tertiary
    }
    val badgeContentColor = if (isCopy) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onTertiary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(40.dp)) {
            FileNodeIcon(
                node = entry.node,
                openerRegistry = openerRegistry,
                thumbnailLoader = thumbnailLoader,
                size = 36.dp,
                showSymlinkBadge = false,
                modifier = Modifier.align(Alignment.Center)
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(18.dp)
            ) {
                Box(
                    modifier = Modifier
                        .padding(1.5.dp)
                        .background(badgeColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isCopy) {
                            Icons.Default.ContentCopy
                        } else {
                            Icons.AutoMirrored.Filled.DriveFileMove
                        },
                        contentDescription = null,
                        tint = badgeContentColor,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.node.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.queue_action_remove),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}