package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.state.PaneState
import dev.cubewhy.freefilemanager.ui.state.tabDisplayTitle
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlin.math.abs
import kotlin.math.floor

@Composable
fun FileTabBar(
    tabs: List<PaneState>,
    activeTabId: Int,
    pagePosition: () -> Float,
    onSelectTab: (Int) -> Unit,
    onAddTab: () -> Unit,
    onCloseTab: (Int) -> Unit,
    onCloseOtherTabs: (Int) -> Unit,
    onDuplicateTab: (Int) -> Unit,
    onSetTabAsHome: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val activeIndex = tabs.indexOfFirst { it.instanceId == activeTabId }
    val latestPagePosition by rememberUpdatedState(pagePosition)
    val latestTabs by rememberUpdatedState(tabs)
    val indicatorColor = MaterialTheme.colorScheme.primary

    LaunchedEffect(activeTabId, tabs.size) {
        if (activeIndex < 0) return@LaunchedEffect
        val layoutInfo = listState.layoutInfo
        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
        val isFullyVisible = itemInfo != null &&
                itemInfo.offset >= layoutInfo.viewportStartOffset &&
                itemInfo.offset + itemInfo.size <= layoutInfo.viewportEndOffset
        if (!isFullyVisible) {
            listState.animateScrollToItem(activeIndex)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LazyRow(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds()
                        .drawWithContent {
                            drawContent()
                            val currentTabs = latestTabs
                            if (currentTabs.isEmpty()) return@drawWithContent
                            val visibleItems = listState.layoutInfo.visibleItemsInfo
                            if (visibleItems.isEmpty()) return@drawWithContent

                            val maxIndex = (currentTabs.size - 1).coerceAtLeast(0)
                            val rawPos = latestPagePosition().coerceIn(0f, maxIndex.toFloat())
                            val fromIndex = floor(rawPos).toInt().coerceIn(0, maxIndex)
                            val toIndex = (fromIndex + 1).coerceIn(0, maxIndex)
                            val fraction = rawPos - fromIndex

                            // Skip static underline when resting on a tab that is showing its loading bar
                            if (fraction == 0f && currentTabs.getOrNull(fromIndex)?.isLoading == true) {
                                return@drawWithContent
                            }

                            val fromInfo = visibleItems.firstOrNull { it.index == fromIndex }
                            val toInfo = visibleItems.firstOrNull { it.index == toIndex }

                            val [left, width] = when {
                                fromInfo != null && toInfo != null -> {
                                    val x = lerpFloat(fromInfo.offset.toFloat(), toInfo.offset.toFloat(), fraction)
                                    val w = lerpFloat(fromInfo.size.toFloat(), toInfo.size.toFloat(), fraction)
                                    x to w
                                }
                                fromInfo != null -> {
                                    val estNext = (fromInfo.offset + fromInfo.size).toFloat()
                                    val x = lerpFloat(fromInfo.offset.toFloat(), estNext, fraction)
                                    x to fromInfo.size.toFloat()
                                }
                                toInfo != null -> {
                                    val estPrev = (toInfo.offset - toInfo.size).toFloat()
                                    val x = lerpFloat(estPrev, toInfo.offset.toFloat(), fraction)
                                    x to toInfo.size.toFloat()
                                }
                                else -> return@drawWithContent
                            }

                            val indicatorHeightPx = 2.5.dp.toPx()
                            drawRect(
                                color = indicatorColor,
                                topLeft = Offset(left, size.height - indicatorHeightPx),
                                size = Size(width, indicatorHeightPx)
                            )
                        }
                ) {
                    items(
                        items = tabs,
                        key = { it.instanceId }
                    ) { tab ->
                        FileTabItem(
                            tab = tab,
                            isActive = tab.instanceId == activeTabId,
                            canClose = tabs.size > 1,
                            onSelect = { onSelectTab(tab.instanceId) },
                            onAddTab = onAddTab,
                            onClose = { onCloseTab(tab.instanceId) },
                            onCloseOthers = { onCloseOtherTabs(tab.instanceId) },
                            onDuplicate = { onDuplicateTab(tab.instanceId) },
                            onSetAsHome = { onSetTabAsHome(tab.instanceId) }
                        )
                    }
                }

                VerticalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    modifier = Modifier.height(26.dp)
                )

                IconButton(
                    onClick = onAddTab,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.action_new_tab),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )
        }
    }
}


private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

@Composable
private fun FileTabItem(
    tab: PaneState,
    isActive: Boolean,
    canClose: Boolean,
    onSelect: () -> Unit,
    onAddTab: () -> Unit,
    onClose: () -> Unit,
    onCloseOthers: () -> Unit,
    onDuplicate: () -> Unit,
    onSetAsHome: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var menuExpanded by remember { mutableStateOf(false) }

    val icon = when (tab.uri.scheme) {
        VfsUri.SCHEME_ARCHIVE -> Icons.Default.FolderZip
        VfsUri.SCHEME_REMOTE -> Icons.Default.CloudQueue
        VfsUri.SCHEME_SAF -> Icons.Default.SdStorage
        else -> Icons.Default.Folder
    }

    val contentColor = if (isActive) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .fillMaxHeight()
            .combinedClickable(
                onClick = onSelect,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuExpanded = true
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 128.dp, max = 210.dp)
                .padding(start = 12.dp, end = if (canClose) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isActive) MaterialTheme.colorScheme.primary else contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = tab.uri.tabDisplayTitle(),
                    fontSize = 13.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (canClose) {
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .combinedClickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_close_tab),
                        tint = contentColor.copy(alpha = 0.72f),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }

        Box(modifier = Modifier.matchParentSize()) {
            if (tab.isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp),
                    trackColor = Color.Transparent
                )
            }

            VerticalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .height(22.dp)
            )
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.action_new_tab)) },
                onClick = {
                    menuExpanded = false
                    onAddTab()
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                text = { Text(stringResource(R.string.action_duplicate_tab)) },
                onClick = {
                    menuExpanded = false
                    onDuplicate()
                }
            )
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.Home, contentDescription = null) },
                text = { Text(stringResource(R.string.action_set_home)) },
                onClick = {
                    menuExpanded = false
                    onSetAsHome()
                }
            )
            if (canClose) {
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Default.Close, contentDescription = null) },
                    text = { Text(stringResource(R.string.action_close_tab)) },
                    onClick = {
                        menuExpanded = false
                        onClose()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_close_other_tabs)) },
                    onClick = {
                        menuExpanded = false
                        onCloseOthers()
                    }
                )
            }
        }
    }
}

/**
 * Intercepts horizontal edge-overscroll gestures on the first/last tab:
 * - Right swipe on the leftmost tab opens the navigation drawer (leaving the
 *   outer 24dp system/drawer edge for ModalNavigationDrawer itself).
 * - Left swipe on the rightmost tab creates a new tab with the current cwd.
 */
fun Modifier.tabEdgeSwipe(
    canSwipeRightOpenDrawer: () -> Boolean,
    canSwipeLeftNewTab: () -> Boolean,
    isPagerScrolling: () -> Boolean,
    onNewTabPullProgress: (Float) -> Unit,
    onOpenDrawer: () -> Unit,
    onCreateNewTab: () -> Unit
): Modifier = composed {
    val viewConfiguration = LocalViewConfiguration.current
    val density = LocalDensity.current
    val triggerPx = remember(density) { with(density) { 64.dp.toPx() } }
    val drawerEdgePx = remember(density) { with(density) { 24.dp.toPx() } }

    val latestCanRight by rememberUpdatedState(canSwipeRightOpenDrawer)
    val latestCanLeft by rememberUpdatedState(canSwipeLeftNewTab)
    val latestIsScrolling by rememberUpdatedState(isPagerScrolling)
    val latestOnProgress by rememberUpdatedState(onNewTabPullProgress)
    val latestOnOpenDrawer by rememberUpdatedState(onOpenDrawer)
    val latestOnCreateNewTab by rememberUpdatedState(onCreateNewTab)

    this.pointerInput(viewConfiguration.touchSlop, triggerPx, drawerEdgePx) {
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial
            )
            if (latestIsScrolling()) return@awaitEachGesture

            val startX = down.position.x
            val startY = down.position.y
            var triggered = false
            var cancelled = false
            var capturedDirection = 0 // 1 = right (drawer), -1 = left (new tab)

            try {
                while (!cancelled && !triggered) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        if (capturedDirection == -1) {
                            latestOnProgress(0f)
                        }
                        break
                    }

                    val dx = change.position.x - startX
                    val dy = change.position.y - startY

                    if (capturedDirection == 0) {
                        if (abs(dy) > viewConfiguration.touchSlop && abs(dy) > abs(dx)) {
                            cancelled = true
                            break
                        }
                        if (abs(dx) > viewConfiguration.touchSlop && abs(dx) > abs(dy) * 1.4f) {
                            when {
                                dx > 0f && latestCanRight() && startX >= drawerEdgePx -> {
                                    capturedDirection = 1
                                }
                                dx < 0f && latestCanLeft() -> {
                                    capturedDirection = -1
                                }
                                else -> {
                                    cancelled = true
                                    break
                                }
                            }
                        }
                    } else {
                        if ((capturedDirection == 1 && dx < -viewConfiguration.touchSlop) ||
                            (capturedDirection == -1 && dx > viewConfiguration.touchSlop)
                        ) {
                            cancelled = true
                            break
                        }
                        change.consume()
                        if (capturedDirection == 1) {
                            if (dx >= triggerPx) {
                                triggered = true
                                latestOnOpenDrawer()
                            }
                        } else {
                            val progress = (-dx / triggerPx).coerceIn(0f, 1f)
                            latestOnProgress(progress)
                            if (-dx >= triggerPx) {
                                triggered = true
                                latestOnCreateNewTab()
                            }
                        }
                    }
                }
            } finally {
                if (capturedDirection == -1) {
                    latestOnProgress(0f)
                }
            }
        }
    }
}