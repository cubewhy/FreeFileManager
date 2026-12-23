package dev.cubewhy.freefilemanager.ui.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.state.FileDialogState
import dev.cubewhy.freefilemanager.ui.state.FileManagerViewModel
import dev.cubewhy.freefilemanager.ui.state.PaneSide
import dev.cubewhy.freefilemanager.ui.state.WorkspaceLayoutMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

@Stable
internal class QuickSheetController(
    defaultHeightPx: Float,
    val flingVelocityPx: Float,
    private val dragHandleCenterOffsetPx: Float,
    private val scope: CoroutineScope,
    private val isOpenProvider: () -> Boolean,
    private val onOpenCallback: () -> Unit,
    private val onDismissCallback: () -> Unit
) {
    var rootHeightPx by mutableFloatStateOf(0f)
    var rootTopInRootPx by mutableFloatStateOf(0f)
    var bottomBarTopInRootPx by mutableFloatStateOf(0f)
    var lastDragFingerYInRootPx by mutableStateOf<Float?>(null)
    var sheetHeightPx by mutableFloatStateOf(defaultHeightPx)
    val offsetY: Animatable<Float, AnimationVector1D> = Animatable(defaultHeightPx)
    var isDraggingQuickSheet by mutableStateOf(false)
    var isDismissing by mutableStateOf(false)

    val isOpen: Boolean
        get() = isOpenProvider()

    val isMounted: Boolean
        get() = isOpen ||
                isDraggingQuickSheet ||
                offsetY.value < sheetHeightPx - 0.5f

    fun onOpen() {
        isDismissing = false
        onOpenCallback()
    }

    fun onDismiss() = onDismissCallback()

    fun computeOffsetForFinger(fingerYInRoot: Float, sheetHeight: Float): Float {
        return if (rootHeightPx > 0f) {
            val expandedTopY = rootHeightPx - sheetHeight
            (fingerYInRoot - dragHandleCenterOffsetPx - expandedTopY).coerceIn(0f, sheetHeight)
        } else {
            sheetHeight
        }
    }

    fun dismissAnimated() {
        if (isDismissing) return
        isDismissing = true
        if (isOpen) {
            onDismiss()
        }
        scope.launch {
            try {
                if (offsetY.value < sheetHeightPx) {
                    offsetY.animateTo(
                        targetValue = sheetHeightPx,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            } finally {
                isDismissing = false
            }
        }
    }

    fun onSheetHeightChanged(newHeight: Float) {
        if (newHeight > 0f && abs(newHeight - sheetHeightPx) > 0.5f) {
            val visibleHeight = (sheetHeightPx - offsetY.value).coerceIn(0f, sheetHeightPx)
            val wasClosed = !isOpen && !isDraggingQuickSheet && visibleHeight <= 0.5f
            sheetHeightPx = newHeight
            val fingerY = lastDragFingerYInRootPx
            if (wasClosed) {
                scope.launch { offsetY.snapTo(newHeight) }
            } else if (isDraggingQuickSheet && fingerY != null) {
                val adjustedOffset = computeOffsetForFinger(fingerY, newHeight)
                scope.launch { offsetY.snapTo(adjustedOffset) }
            } else if (isDraggingQuickSheet) {
                val adjustedOffset = (newHeight - visibleHeight).coerceIn(0f, newHeight)
                scope.launch { offsetY.snapTo(adjustedOffset) }
            }
        }
    }
}

@Composable
internal fun rememberQuickSheetController(
    isOpen: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit
): QuickSheetController {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentIsOpen by rememberUpdatedState(isOpen)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val defaultQuickSheetHeightPx = remember(density) { with(density) { 420.dp.toPx() } }
    val quickSheetFlingVelocityPx = remember(density) { with(density) { 125.dp.toPx() } }
    val dragHandleCenterOffsetPx = remember(density) { with(density) { 24.dp.toPx() } }

    val controller = remember(
        defaultQuickSheetHeightPx,
        quickSheetFlingVelocityPx,
        dragHandleCenterOffsetPx,
        scope
    ) {
        QuickSheetController(
            defaultHeightPx = defaultQuickSheetHeightPx,
            flingVelocityPx = quickSheetFlingVelocityPx,
            dragHandleCenterOffsetPx = dragHandleCenterOffsetPx,
            scope = scope,
            isOpenProvider = { currentIsOpen },
            onOpenCallback = { currentOnOpen() },
            onDismissCallback = { currentOnDismiss() }
        )
    }

    LaunchedEffect(isOpen, controller.isDraggingQuickSheet, controller.isDismissing) {
        if (controller.isDraggingQuickSheet || controller.isDismissing) return@LaunchedEffect
        if (isOpen) {
            if (controller.offsetY.value > controller.sheetHeightPx) {
                controller.offsetY.snapTo(controller.sheetHeightPx)
            }
            controller.offsetY.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } else if (controller.offsetY.value < controller.sheetHeightPx) {
            controller.offsetY.animateTo(
                targetValue = controller.sheetHeightPx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    return controller
}

private fun Modifier.quickSheetDragTarget(controller: QuickSheetController): Modifier = composed {
    val density = LocalDensity.current
    val viewConfiguration = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()
    val openFlickVelocityPx = remember(density) { with(density) { 60.dp.toPx() } }
    val openDistancePx = remember(density) { with(density) { 36.dp.toPx() } }
    val dragSlopPx = remember(viewConfiguration) { viewConfiguration.touchSlop * 0.75f }

    this
        .onGloballyPositioned { controller.bottomBarTopInRootPx = it.positionInRoot().y }
        .pointerInput(controller, dragSlopPx, controller.flingVelocityPx, openFlickVelocityPx, openDistancePx) {
            val velocityTracker = VelocityTracker()
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial
                )
                val startPos = down.position
                var dragging = false
                velocityTracker.resetTracking()
                val downFingerYInRoot =
                    (controller.bottomBarTopInRootPx - controller.rootTopInRootPx) + down.position.y
                var lastFingerYInRoot: Float
                velocityTracker.addPosition(
                    down.uptimeMillis,
                    Offset(down.position.x, downFingerYInRoot)
                )
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val fingerYInRoot =
                        (controller.bottomBarTopInRootPx - controller.rootTopInRootPx) + change.position.y
                    lastFingerYInRoot = fingerYInRoot
                    velocityTracker.addPosition(
                        change.uptimeMillis,
                        Offset(change.position.x, fingerYInRoot)
                    )
                    if (!change.pressed) {
                        if (dragging) {
                            controller.isDraggingQuickSheet = false
                            controller.lastDragFingerYInRootPx = null
                            val velocityY = velocityTracker.calculateVelocity().y
                            val upwardDragPx = downFingerYInRoot - lastFingerYInRoot
                            val isLightUpwardFlick = velocityY < -openFlickVelocityPx
                            val draggedFarEnough = velocityY <= controller.flingVelocityPx &&
                                    (upwardDragPx >= openDistancePx ||
                                            controller.offsetY.value < controller.sheetHeightPx * 0.85f)
                            val shouldOpen = isLightUpwardFlick || draggedFarEnough
                            if (shouldOpen) {
                                if (!controller.isOpen) {
                                    controller.onOpen()
                                }
                                scope.launch {
                                    controller.offsetY.animateTo(
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        ),
                                        initialVelocity = velocityY.coerceAtMost(0f)
                                    )
                                }
                            } else {
                                scope.launch {
                                    controller.offsetY.animateTo(
                                        targetValue = controller.sheetHeightPx,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        ),
                                        initialVelocity = velocityY.coerceAtLeast(0f)
                                    )
                                    if (controller.isOpen) {
                                        controller.onDismiss()
                                    }
                                }
                            }
                        }
                        break
                    }
                    val dx = change.position.x - startPos.x
                    val dy = change.position.y - startPos.y
                    if (!dragging) {
                        if (dy < -dragSlopPx && abs(dy) > abs(dx)) {
                            dragging = true
                            controller.isDraggingQuickSheet = true
                            controller.lastDragFingerYInRootPx = fingerYInRoot
                            change.consume()
                            val nextOffset = controller.computeOffsetForFinger(
                                fingerYInRoot,
                                controller.sheetHeightPx
                            )
                            scope.launch {
                                controller.offsetY.snapTo(nextOffset)
                            }
                        }
                    } else {
                        controller.lastDragFingerYInRootPx = fingerYInRoot
                        change.consume()
                        val nextOffset = controller.computeOffsetForFinger(
                            fingerYInRoot,
                            controller.sheetHeightPx
                        )
                        scope.launch {
                            controller.offsetY.snapTo(nextOffset)
                        }
                    }
                }
            }
        }
}

@Composable
internal fun FileManagerBottomBar(
    viewModel: FileManagerViewModel,
    quickSheetController: QuickSheetController
) {
    val uiState by viewModel.uiState.collectAsState()
    val fileOpsState by viewModel.fileOps.state.collectAsState()
    val activePaneState = uiState.activePaneState
    val haptic = LocalHapticFeedback.current

    val openGoToPathDialog = {
        viewModel.openDialog(
            FileDialogState.GoToPath(
                pane = uiState.activePane,
                initialPath = activePaneState.uri.displayPath()
            )
        )
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        modifier = Modifier.quickSheetDragTarget(quickSheetController)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .width(28.dp)
                    .height(3.dp)
                    .background(
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        shape = RoundedCornerShape(50)
                    )
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isTabbed = uiState.layoutMode == WorkspaceLayoutMode.TABBED
                if (uiState.isMultiSelectMode) {
                    val selected = viewModel.selectedNodesInActivePane()
                    val directionIcon = if (isTabbed) {
                        null
                    } else if (uiState.activePane == PaneSide.LEFT) {
                        Icons.AutoMirrored.Filled.ArrowForward
                    } else {
                        Icons.AutoMirrored.Filled.ArrowBack
                    }
                    BottomActionItem(
                        icon = Icons.Default.SelectAll,
                        contentDescription = stringResource(R.string.action_select_all)
                    ) { viewModel.selectAllInActivePane() }
                    BottomActionItem(
                        icon = Icons.Default.ContentCopy,
                        badgeIcon = directionIcon,
                        contentDescription = stringResource(R.string.action_copy)
                    ) { viewModel.fileOps.copyAction(uiState.activePane, selected) }
                    BottomActionItem(
                        icon = Icons.AutoMirrored.Filled.DriveFileMove,
                        badgeIcon = directionIcon,
                        contentDescription = stringResource(R.string.action_move)
                    ) { viewModel.fileOps.moveAction(uiState.activePane, selected) }
                    BottomActionItem(
                        icon = Icons.Default.FolderZip,
                        contentDescription = stringResource(R.string.action_compress)
                    ) {
                        if (selected.isNotEmpty()) {
                            viewModel.openDialog(
                                FileDialogState.Compress(
                                    uiState.activePane,
                                    selected
                                )
                            )
                        }
                    }
                    BottomActionItem(
                        icon = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        onLongClick = if (selected.isNotEmpty() && viewModel.trash.canMoveToTrash(selected)) {
                            {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.openDialog(
                                    FileDialogState.DeleteConfirm(
                                        pane = uiState.activePane,
                                        targets = selected,
                                        forcePermanent = true
                                    )
                                )
                            }
                        } else null
                    ) {
                        if (selected.isNotEmpty()) {
                            viewModel.openDialog(
                                FileDialogState.DeleteConfirm(
                                    uiState.activePane,
                                    selected
                                )
                            )
                        }
                    }
                } else {
                    BottomActionItem(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        enabled = activePaneState.canGoBack,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            openGoToPathDialog()
                        }
                    ) { viewModel.navigateBack() }
                    BottomActionItem(
                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.action_forward),
                        enabled = activePaneState.canGoForward
                    ) { viewModel.navigateForward() }
                    BottomActionItem(
                        icon = Icons.Default.CreateNewFolder,
                        contentDescription = stringResource(R.string.action_new),
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.openQuickSheet()
                        }
                    ) { viewModel.openDialog(FileDialogState.Create(uiState.activePane)) }
                    if (isTabbed) {
                        val queuedCount = fileOpsState.pendingQueue.totalNodeCount
                        val hasQueued = queuedCount > 0
                        BottomActionItem(
                            icon = Icons.Default.ContentPaste,
                            badgeText = if (hasQueued) {
                                if (queuedCount > 99) "99+" else queuedCount.toString()
                            } else null,
                            contentDescription = stringResource(R.string.action_paste),
                            enabled = hasQueued,
                            onLongClick = if (hasQueued) {
                                {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.fileOps.openPendingQueueSheet()
                                }
                            } else null
                        ) { viewModel.fileOps.executePendingQueue() }
                    } else {
                        val oppositePaneUri = uiState.paneState(uiState.activePane.opposite()).uri
                        val syncDirectionIcon = if (uiState.activePane == PaneSide.LEFT) {
                            Icons.AutoMirrored.Filled.ArrowBack
                        } else {
                            Icons.AutoMirrored.Filled.ArrowForward
                        }
                        BottomActionItem(
                            icon = Icons.Default.Sync,
                            badgeIcon = syncDirectionIcon,
                            contentDescription = stringResource(R.string.action_sync_pane),
                            enabled = oppositePaneUri != activePaneState.uri,
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.openFilter()
                            }
                        ) { viewModel.syncActivePaneFromOpposite() }
                    }
                    BottomActionItem(
                        icon = Icons.Default.ArrowUpward,
                        contentDescription = stringResource(R.string.action_up),
                        enabled = viewModel.canNavigateUp(),
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            openGoToPathDialog()
                        }
                    ) { viewModel.navigateUp() }
                }
            }
        }
    }
}

@Composable
private fun BottomActionItem(
    icon: ImageVector,
    contentDescription: String,
    badgeIcon: ImageVector? = null,
    badgeText: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.38f)
            .combinedClickable(
                enabled = enabled || onLongClick != null,
                onClick = { if (enabled) onClick() },
                onLongClick = onLongClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(22.dp)
        )
        if (badgeText != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 8.dp, y = (-5).dp)
                    .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary,
                        shape = CircleShape
                    )
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeText,
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        } else if (badgeIcon != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 5.dp, y = 4.dp)
                    .size(13.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = badgeIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}