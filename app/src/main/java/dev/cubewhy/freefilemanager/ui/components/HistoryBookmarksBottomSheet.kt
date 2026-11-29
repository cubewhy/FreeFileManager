package dev.cubewhy.freefilemanager.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.Bookmark
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlin.math.abs

enum class QuickSheetTab { HISTORY, BOOKMARKS }

private class BookmarkDragSession {
    var isActive by mutableStateOf(false)
    var autoScrollSpeed by mutableFloatStateOf(0f)
    var pointerY: Float = 0f
    var anchorIndex: Int = -1
    var lastIndex: Int = -1
    var targetSelected: Boolean = true
    var initialSelection: Set<VfsUri> = emptySet()

    fun reset() {
        isActive = false
        autoScrollSpeed = 0f
        anchorIndex = -1
        lastIndex = -1
        initialSelection = emptySet()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryBookmarksBottomSheet(
    initialTab: QuickSheetTab,
    preselectedBookmarkUri: VfsUri?,
    history: List<VfsUri>,
    bookmarks: List<Bookmark>,
    onDismiss: () -> Unit,
    onNavigateHistory: (VfsUri) -> Unit,
    onRemoveHistoryItem: (VfsUri) -> Unit,
    onClearHistory: () -> Unit,
    onOpenBookmark: (Bookmark) -> Unit,
    onDeleteBookmarks: (Set<VfsUri>) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.ordinal) }
    var isBookmarkSelectMode by remember(preselectedBookmarkUri) {
        mutableStateOf(preselectedBookmarkUri != null)
    }
    var selectedBookmarks by remember(preselectedBookmarkUri) {
        mutableStateOf(preselectedBookmarkUri?.let { setOf(it) } ?: emptySet())
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = 320.dp, max = 520.dp)
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == QuickSheetTab.HISTORY.ordinal,
                    onClick = {
                        selectedTab = QuickSheetTab.HISTORY.ordinal
                        isBookmarkSelectMode = false
                        selectedBookmarks = emptySet()
                    },
                    text = { Text(stringResource(R.string.sheet_tab_history)) }
                )
                Tab(
                    selected = selectedTab == QuickSheetTab.BOOKMARKS.ordinal,
                    onClick = { selectedTab = QuickSheetTab.BOOKMARKS.ordinal },
                    text = { Text(stringResource(R.string.sheet_tab_bookmarks)) }
                )
            }

            if (selectedTab == QuickSheetTab.HISTORY.ordinal) {
                HistoryTabContent(
                    history = history,
                    onNavigate = {
                        onDismiss()
                        onNavigateHistory(it)
                    },
                    onRemoveItem = onRemoveHistoryItem,
                    onClearAll = onClearHistory
                )
            } else {
                BookmarksTabContent(
                    bookmarks = bookmarks,
                    isMultiSelectMode = isBookmarkSelectMode,
                    selectedUris = selectedBookmarks,
                    onEnterMultiSelect = { initial ->
                        isBookmarkSelectMode = true
                        selectedBookmarks = initial
                    },
                    onExitMultiSelect = {
                        isBookmarkSelectMode = false
                        selectedBookmarks = emptySet()
                    },
                    onSelectionChange = { selectedBookmarks = it },
                    onOpenBookmark = {
                        onDismiss()
                        onOpenBookmark(it)
                    },
                    onDeleteSelected = { uris ->
                        onDeleteBookmarks(uris)
                        isBookmarkSelectMode = false
                        selectedBookmarks = emptySet()
                    }
                )
            }
        }
    }
}

@Composable
private fun HistoryTabContent(
    history: List<VfsUri>,
    onNavigate: (VfsUri) -> Unit,
    onRemoveItem: (VfsUri) -> Unit,
    onClearAll: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (history.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onClearAll) {
                    Icon(
                        Icons.Default.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_clear_history), fontSize = 12.sp)
                }
            }
            HorizontalDivider()
        }

        if (history.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.sheet_empty_history),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(history, key = { it.toUriString() }) { uri ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onNavigate(uri) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = uri.displayPath(),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onRemoveItem(uri) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_delete),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarksTabContent(
    bookmarks: List<Bookmark>,
    isMultiSelectMode: Boolean,
    selectedUris: Set<VfsUri>,
    onEnterMultiSelect: (Set<VfsUri>) -> Unit,
    onExitMultiSelect: () -> Unit,
    onSelectionChange: (Set<VfsUri>) -> Unit,
    onOpenBookmark: (Bookmark) -> Unit,
    onDeleteSelected: (Set<VfsUri>) -> Unit
) {
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val dragHotzonePx = with(density) { 64.dp.toPx() }
    val autoScrollEdgePx = with(density) { 48.dp.toPx() }
    val maxAutoScrollPxPerSec = with(density) { 480.dp.toPx() }

    val dragSession = remember { BookmarkDragSession() }
    val latestBookmarks by rememberUpdatedState(bookmarks)
    val latestSelected by rememberUpdatedState(selectedUris)
    val latestIsMultiSelect by rememberUpdatedState(isMultiSelectMode)
    val latestOnSelectionChange by rememberUpdatedState(onSelectionChange)
    val latestOnEnterMultiSelect by rememberUpdatedState(onEnterMultiSelect)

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
        val itemsList = latestBookmarks
        if (itemsList.isEmpty()) return
        val currentIdx = itemIndexAtY(y) ?: return
        if (dragSession.anchorIndex < 0) {
            val anchor = itemsList.getOrNull(currentIdx) ?: return
            dragSession.anchorIndex = currentIdx
            dragSession.targetSelected = anchor.uri !in dragSession.initialSelection
        }
        if (currentIdx == dragSession.lastIndex) return
        dragSession.lastIndex = currentIdx
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

        val start = minOf(dragSession.anchorIndex, currentIdx).coerceIn(0, itemsList.lastIndex)
        val end = maxOf(dragSession.anchorIndex, currentIdx).coerceIn(0, itemsList.lastIndex)
        val rangeUris = (start..end).map { itemsList[it].uri }.toSet()

        val next = if (dragSession.targetSelected) {
            dragSession.initialSelection + rangeUris
        } else {
            dragSession.initialSelection - rangeUris
        }
        latestOnSelectionChange(next)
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
                val factor = ((y - (height - autoScrollEdgePx)) / autoScrollEdgePx).coerceIn(0f, 1.5f)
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

    Column(modifier = Modifier.fillMaxWidth()) {
        if (bookmarks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isMultiSelectMode) {
                    IconButton(onClick = onExitMultiSelect) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.action_cancel)
                        )
                    }
                    Text(
                        text = stringResource(R.string.msg_selected_count, selectedUris.size),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            val all = bookmarks.map { it.uri }.toSet()
                            onSelectionChange(if (selectedUris.size == all.size) emptySet() else all)
                        }
                    ) {
                        Icon(
                            Icons.Default.SelectAll,
                            contentDescription = stringResource(R.string.action_select_all)
                        )
                    }
                    IconButton(
                        onClick = { onDeleteSelected(selectedUris) },
                        enabled = selectedUris.isNotEmpty()
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.action_delete),
                            tint = if (selectedUris.isNotEmpty()) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = { onEnterMultiSelect(emptySet()) }) {
                        Icon(
                            Icons.Default.Checklist,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_multi_select), fontSize = 12.sp)
                    }
                }
            }
            HorizontalDivider()
        }

        if (bookmarks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.sheet_empty_bookmarks),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        val touchSlop = viewConfiguration.touchSlop
                        val longPressTimeout = viewConfiguration.longPressTimeoutMillis

                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial
                            )
                            val downPos = down.position
                            val inHotzone = latestIsMultiSelect && downPos.x <= dragHotzonePx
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
                                            startBookmarkDrag(
                                                session = dragSession,
                                                bookmarks = latestBookmarks,
                                                selected = latestSelected,
                                                startIndex = itemIndexAtY(downPos.y),
                                                pointerY = change.position.y
                                            )
                                            applyDragRangeAt(change.position.y)
                                            dragSession.autoScrollSpeed = computeAutoScrollSpeed(change.position.y)
                                            break
                                        } else if (dx > touchSlop && dx > dy) {
                                            break
                                        }
                                    }
                                } else {
                                    val cancelledBeforeTimeout = withTimeoutOrNull(longPressTimeout) {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id }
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
                                        val idx = itemIndexAtY(downPos.y)
                                        val anchor = idx?.let { latestBookmarks.getOrNull(it) }
                                        if (anchor != null) {
                                            started = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val baseSel = if (latestIsMultiSelect) latestSelected else emptySet()
                                            if (!latestIsMultiSelect) {
                                                latestOnEnterMultiSelect(emptySet())
                                            }
                                            startBookmarkDrag(
                                                session = dragSession,
                                                bookmarks = latestBookmarks,
                                                selected = baseSel,
                                                startIndex = idx,
                                                pointerY = downPos.y
                                            )
                                            applyDragRangeAt(downPos.y)
                                        }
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
                                        dragSession.autoScrollSpeed = computeAutoScrollSpeed(change.position.y)
                                    }
                                }
                            } finally {
                                if (started) {
                                    dragSession.reset()
                                }
                            }
                        }
                    }
            ) {
                items(bookmarks, key = { it.uri.toUriString() }) { bookmark ->
                    val isSelected = bookmark.uri in selectedUris
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                else Color.Transparent
                            )
                            .combinedClickable(
                                onClick = {
                                    if (isMultiSelectMode) {
                                        val next = if (isSelected) selectedUris - bookmark.uri else selectedUris + bookmark.uri
                                        onSelectionChange(next)
                                    } else {
                                        onOpenBookmark(bookmark)
                                    }
                                },
                                onLongClick = null
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isMultiSelectMode) {
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                        Icon(
                            imageVector = if (bookmark.isDirectory) Icons.Default.Folder else Icons.AutoMirrored.Filled.InsertDriveFile,
                            contentDescription = null,
                            tint = if (bookmark.isDirectory) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = bookmark.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = bookmark.uri.displayPath(),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun startBookmarkDrag(
    session: BookmarkDragSession,
    bookmarks: List<Bookmark>,
    selected: Set<VfsUri>,
    startIndex: Int?,
    pointerY: Float
) {
    session.initialSelection = selected
    session.pointerY = pointerY
    session.lastIndex = -1
    val anchor = startIndex?.let { bookmarks.getOrNull(it) }
    if (anchor != null) {
        session.anchorIndex = startIndex
        session.targetSelected = anchor.uri !in selected
    } else {
        session.anchorIndex = -1
        session.targetSelected = true
    }
    session.isActive = true
}