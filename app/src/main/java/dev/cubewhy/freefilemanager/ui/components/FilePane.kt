package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.state.PaneState
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.viewer.FileTypeResolver
import dev.cubewhy.freefilemanager.viewer.ViewerType
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private class DragSelectSession {
    var isActive by mutableStateOf(false)
    var autoScrollSpeed by mutableFloatStateOf(0f)
    var pointerY: Float = 0f
    var anchorIndex: Int = -1
    var lastIndex: Int = -1
    var targetSelected: Boolean = true
    var initialSelection: Set<VfsUri> = emptySet()
    var currentSelection: Set<VfsUri> = emptySet()

    fun reset() {
        isActive = false
        autoScrollSpeed = 0f
        anchorIndex = -1
        lastIndex = -1
        initialSelection = emptySet()
    }
}

@Composable
fun FilePane(
    modifier: Modifier = Modifier,
    state: PaneState,
    listState: LazyListState,
    isActive: Boolean,
    isMultiSelectMode: Boolean,
    onActivate: () -> Unit,
    onRefresh: () -> Unit,
    onItemClick: (VfsNode) -> Unit,
    onItemContextMenu: (VfsNode) -> Unit,
    onSwipeSelect: (VfsNode) -> Unit,
    onSelectionChange: (selected: Set<VfsUri>, commitExitIfEmpty: Boolean) -> Unit,
    onHighlightConsumed: () -> Unit,
    onScrollToTopConsumed: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val dragHotzonePx = with(density) { 64.dp.toPx() }
    val autoScrollEdgePx = with(density) { 56.dp.toPx() }
    val maxAutoScrollPxPerSec = with(density) { 520.dp.toPx() }

    val dragSession = remember { DragSelectSession() }
    val latestEntries by rememberUpdatedState(state.entries)
    val latestSelected by rememberUpdatedState(state.selectedUris)
    val latestOnSelectionChange by rememberUpdatedState(onSelectionChange)
    val latestOnHighlightConsumed by rememberUpdatedState(onHighlightConsumed)
    val latestIsActive by rememberUpdatedState(isActive)
    val latestOnActivate by rememberUpdatedState(onActivate)

    val latestOnScrollToTopConsumed by rememberUpdatedState(onScrollToTopConsumed)

    LaunchedEffect(listState, state.pendingScrollToTop) {
        if (state.pendingScrollToTop) {
            listState.scrollToItem(0)
            latestOnScrollToTopConsumed()
        }
    }

    var flashingUri by remember { mutableStateOf<VfsUri?>(null) }
    val flashAlpha = remember { Animatable(0f) }

    fun itemIndexAtY(y: Float): Int? {
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo
        if (visible.isEmpty()) return null
        val adjustedY = y + info.viewportStartOffset
        visible.firstOrNull { adjustedY >= it.offset && adjustedY < it.offset + it.size }
            ?.let { return it.index }
        return if (adjustedY < visible.first().offset) visible.first().index else visible.last().index
    }

    fun applyDragRangeAt(y: Float) {
        val entries = latestEntries
        if (entries.isEmpty()) return
        val currentIdx = itemIndexAtY(y) ?: return
        if (dragSession.anchorIndex < 0) {
            val anchorNode = entries.getOrNull(currentIdx) ?: return
            if (anchorNode.isParentEntry) return
            dragSession.anchorIndex = currentIdx
            dragSession.targetSelected = anchorNode.uri !in dragSession.initialSelection
        }
        if (currentIdx == dragSession.lastIndex) return
        dragSession.lastIndex = currentIdx
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

        val start = minOf(dragSession.anchorIndex, currentIdx).coerceIn(0, entries.lastIndex)
        val end = maxOf(dragSession.anchorIndex, currentIdx).coerceIn(0, entries.lastIndex)
        val rangeUris = (start..end)
            .map { entries[it] }
            .filterNot { it.isParentEntry }
            .map { it.uri }
            .toSet()

        val nextSelection = if (dragSession.targetSelected) {
            dragSession.initialSelection + rangeUris
        } else {
            dragSession.initialSelection - rangeUris
        }
        dragSession.currentSelection = nextSelection
        latestOnSelectionChange(nextSelection, false)
    }

    fun computeAutoScrollSpeed(y: Float): Float {
        val height = listState.layoutInfo.viewportSize.height.toFloat()
        if (height <= 0f) return 0f
        return when {
            y < autoScrollEdgePx -> {
                val factor = ((autoScrollEdgePx - y) / autoScrollEdgePx).coerceIn(0f, 1.5f)
                -maxAutoScrollPxPerSec * factor
            }

            y > height - autoScrollEdgePx -> {
                val factor =
                    ((y - (height - autoScrollEdgePx)) / autoScrollEdgePx).coerceIn(0f, 1.5f)
                maxAutoScrollPxPerSec * factor
            }

            else -> 0f
        }
    }

    LaunchedEffect(dragSession.isActive) {
        if (!dragSession.isActive) return@LaunchedEffect
        var lastFrameMs = withFrameMillis { it }
        while (dragSession.isActive) {
            val frameMs = withFrameMillis { it }
            val dtSec = ((frameMs - lastFrameMs).coerceIn(0L, 64L)) / 1000f
            lastFrameMs = frameMs
            val speed = dragSession.autoScrollSpeed
            if (speed != 0f) {
                val scrolled = listState.scrollBy(speed * dtSec)
                if (scrolled != 0f) {
                    applyDragRangeAt(dragSession.pointerY)
                }
            }
        }
    }

    LaunchedEffect(state.highlightRequest) {
        val req = state.highlightRequest ?: return@LaunchedEffect
        val index = state.entries.indexOfFirst { it.uri == req.uri }
        if (index >= 0) {
            val viewportHeight = listState.layoutInfo.viewportSize.height
            val offset = if (viewportHeight > 0) -(viewportHeight / 3) else 0
            listState.animateScrollToItem(index = index, scrollOffset = offset)
            flashingUri = req.uri
            flashAlpha.snapTo(0f)
            repeat(3) {
                flashAlpha.animateTo(0.45f, animationSpec = tween(180))
                flashAlpha.animateTo(0.06f, animationSpec = tween(180))
            }
            flashAlpha.animateTo(0f, animationSpec = tween(220))
            flashingUri = null
        }
        latestOnHighlightConsumed()
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(
                if (isActive) MaterialTheme.colorScheme.surface
                else MaterialTheme.colorScheme.surfaceContainerLowest
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    if (!latestIsActive) {
                        latestOnActivate()
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    if (isActive) MaterialTheme.colorScheme.primary
                    else Color.Transparent
                )
        )

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize()
        ) {
            if (state.error != null) {
                Text(
                    text = state.error,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isMultiSelectMode, isActive) {
                        if (!isMultiSelectMode || !isActive) return@pointerInput
                        val touchSlop = viewConfiguration.touchSlop
                        val longPressTimeout = viewConfiguration.longPressTimeoutMillis

                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            val downPos = down.position
                            val inHotzone = downPos.x <= dragHotzonePx
                            var started = false

                            try {
                                if (inHotzone) {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: break
                                        if (!change.pressed) break

                                        val dx = abs(change.position.x - downPos.x)
                                        val dy = abs(change.position.y - downPos.y)
                                        if (dy > touchSlop && dy >= dx) {
                                            started = true
                                            change.consume()
                                            beginDragSelect(
                                                session = dragSession,
                                                entries = latestEntries,
                                                selected = latestSelected,
                                                startIndex = itemIndexAtY(downPos.y),
                                                pointerY = change.position.y
                                            )
                                            applyDragRangeAt(change.position.y)
                                            dragSession.autoScrollSpeed =
                                                computeAutoScrollSpeed(change.position.y)
                                            break
                                        } else if (dx > touchSlop && dx > dy) {
                                            break
                                        }
                                    }
                                } else {
                                    val cancelledBeforeTimeout =
                                        withTimeoutOrNull(longPressTimeout) {
                                            while (true) {
                                                val event =
                                                    awaitPointerEvent(PointerEventPass.Initial)
                                                val change =
                                                    event.changes.firstOrNull { it.id == down.id }
                                                        ?: return@withTimeoutOrNull true
                                                if (!change.pressed) return@withTimeoutOrNull true
                                                val dx = abs(change.position.x - downPos.x)
                                                val dy = abs(change.position.y - downPos.y)
                                                if (dx > touchSlop || dy > touchSlop) {
                                                    return@withTimeoutOrNull true
                                                }
                                            }
                                        }
                                    val stillPressed = currentEvent.changes.any {
                                        it.id == down.id && it.pressed
                                    }
                                    if (cancelledBeforeTimeout == null && stillPressed) {
                                        started = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        beginDragSelect(
                                            session = dragSession,
                                            entries = latestEntries,
                                            selected = latestSelected,
                                            startIndex = itemIndexAtY(downPos.y),
                                            pointerY = downPos.y
                                        )
                                        applyDragRangeAt(downPos.y)
                                    }
                                }

                                if (started) {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        change.consume()
                                        dragSession.pointerY = change.position.y
                                        applyDragRangeAt(change.position.y)
                                        dragSession.autoScrollSpeed =
                                            computeAutoScrollSpeed(change.position.y)
                                    }
                                }
                            } finally {
                                if (started) {
                                    val finalSelection = dragSession.currentSelection
                                    dragSession.reset()
                                    latestOnSelectionChange(finalSelection, true)
                                }
                            }
                        }
                    }
                    .pointerInput(listState) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                                if (event.type == PointerEventType.Scroll) {
                                    val change = event.changes.firstOrNull()
                                    if (change != null && !change.isConsumed && change.scrollDelta.y != 0f) {
                                        scope.launch {
                                            listState.scrollBy(change.scrollDelta.y * 64f)
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                items(state.entries, key = { it.uri.toUriString() }) { node ->
                    FileRowItem(
                        node = node,
                        isSelected = node.uri in state.selectedUris,
                        showSelectionControl = isMultiSelectMode && isActive && !node.isParentEntry,
                        allowContextMenu = !(isMultiSelectMode && isActive),
                        highlightAlpha = if (node.uri == flashingUri) flashAlpha.value else 0f,
                        onClick = { onItemClick(node) },
                        onContextMenu = { onItemContextMenu(node) },
                        onSwipeSelect = { onSwipeSelect(node) }
                    )
                }
            }
        }
    }
}

private fun beginDragSelect(
    session: DragSelectSession,
    entries: List<VfsNode>,
    selected: Set<VfsUri>,
    startIndex: Int?,
    pointerY: Float
) {
    session.initialSelection = selected
    session.currentSelection = selected
    session.pointerY = pointerY
    session.lastIndex = -1
    val anchorNode = startIndex?.let { entries.getOrNull(it) }
    if (anchorNode != null && !anchorNode.isParentEntry) {
        session.anchorIndex = startIndex
        session.targetSelected = anchorNode.uri !in selected
    } else {
        session.anchorIndex = -1
        session.targetSelected = true
    }
    session.isActive = true
}

@Composable
private fun FileRowItem(
    node: VfsNode,
    isSelected: Boolean,
    showSelectionControl: Boolean,
    allowContextMenu: Boolean,
    highlightAlpha: Float,
    onClick: () -> Unit,
    onContextMenu: () -> Unit,
    onSwipeSelect: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val maxSwipePx = with(density) { 56.dp.toPx() }
    val triggerThresholdPx = with(density) { 40.dp.toPx() }
    val swipeOffsetX = remember(node.uri) { Animatable(0f) }
    val latestOnSwipeSelect by rememberUpdatedState(onSwipeSelect)

    val baseBackground = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
    } else {
        Color.Transparent
    }
    val rowBackground = if (highlightAlpha > 0f) {
        MaterialTheme.colorScheme.primary.copy(alpha = highlightAlpha).compositeOver(baseBackground)
    } else {
        baseBackground
    }

    val icon = when {
        node.isDirectory -> Icons.Default.Folder
        FileTypeResolver.resolve(node.name) == ViewerType.ARCHIVE -> Icons.Default.FolderZip
        FileTypeResolver.resolve(node.name) == ViewerType.IMAGE -> Icons.Default.Image
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }

    val iconTint = when {
        node.isDirectory -> Color(0xFFFFB300)
        FileTypeResolver.resolve(node.name) == ViewerType.ARCHIVE -> Color(0xFF7E57C2)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        if (swipeOffsetX.value < -4f) {
            val progress = (-swipeOffsetX.value / triggerThresholdPx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f * progress))
                    .padding(end = 14.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = progress),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(swipeOffsetX.value.roundToInt(), 0) }
                .background(rowBackground)
                .pointerInput(node.uri, node.isParentEntry) {
                    if (node.isParentEntry) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial
                        )
                        val startPos = down.position
                        var isSwipingLeft = false
                        var thresholdCrossed = false

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (isSwipingLeft) change.consume()
                                    break
                                }

                                val dx = change.position.x - startPos.x
                                val dy = change.position.y - startPos.y

                                if (!isSwipingLeft) {
                                    if (abs(dy) > touchSlop || dx > touchSlop) {
                                        break
                                    }
                                    if (dx < -touchSlop && abs(dx) > abs(dy) * 1.5f) {
                                        isSwipingLeft = true
                                    }
                                }

                                if (isSwipingLeft) {
                                    change.consume()
                                    val clamped = (dx + touchSlop).coerceIn(-maxSwipePx, 0f)
                                    scope.launch { swipeOffsetX.snapTo(clamped) }
                                    val nowCrossed = clamped <= -triggerThresholdPx
                                    if (nowCrossed && !thresholdCrossed) {
                                        thresholdCrossed = true
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else if (!nowCrossed) {
                                        thresholdCrossed = false
                                    }
                                }
                            }
                        } finally {
                            if (isSwipingLeft) {
                                val shouldToggle = swipeOffsetX.value <= -triggerThresholdPx
                                scope.launch {
                                    swipeOffsetX.animateTo(0f, animationSpec = spring())
                                }
                                if (shouldToggle) {
                                    latestOnSwipeSelect()
                                }
                            }
                        }
                    }
                }
                .pointerInput(node.uri, node.isParentEntry, allowContextMenu) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press &&
                                event.buttons.isSecondaryPressed &&
                                !node.isParentEntry &&
                                allowContextMenu
                            ) {
                                event.changes.forEach { it.consume() }
                                onContextMenu()
                            }
                        }
                    }
                }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (allowContextMenu && !node.isParentEntry) {
                        { onContextMenu() }
                    } else {
                        null
                    }
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showSelectionControl) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.name,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = formatMeta(node),
                    fontSize = 10.sp,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun formatMeta(node: VfsNode): String {
    if (node.isParentEntry) return stringResource(R.string.parent_directory)
    if (node.isDirectory) {
        return buildString {
            if (node.permissions.isNotEmpty()) append("${node.permissions} ")
            if (node.lastModified > 0L) append(formatDate(node.lastModified))
        }.trim()
    }
    val sizeText = formatSize(node.size)
    return if (node.lastModified > 0L) "$sizeText · ${formatDate(node.lastModified)}" else sizeText
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.2f MB".format(mb)
    return "%.2f GB".format(mb / 1024.0)
}

private fun formatDate(millis: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}