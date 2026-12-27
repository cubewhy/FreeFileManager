package dev.cubewhy.freefilemanager.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButtonDefaults.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.cubewhy.freefilemanager.task.FileTaskManager
import dev.cubewhy.freefilemanager.ui.components.FilePane
import dev.cubewhy.freefilemanager.ui.components.FileTabBar
import dev.cubewhy.freefilemanager.ui.components.HistoryBookmarksBottomSheet
import dev.cubewhy.freefilemanager.ui.components.PendingQueueBottomSheet
import dev.cubewhy.freefilemanager.ui.components.tabEdgeSwipe
import dev.cubewhy.freefilemanager.ui.state.FileManagerViewModel
import dev.cubewhy.freefilemanager.ui.state.PaneSide
import dev.cubewhy.freefilemanager.ui.state.WorkspaceLayoutMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun FreeFileManagerScreen(
    viewModel: FileManagerViewModel,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState()
    val fileOpsState by viewModel.fileOps.state.collectAsState()
    val trashState by viewModel.trash.state.collectAsState()
    val searchState by viewModel.search.state.collectAsState()
    val editorState by viewModel.textEditorSession.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var isDrawerEditMode by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        FileTaskManager.setAppForeground(true)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.textEditorSession.persistNow()
        FileTaskManager.setAppForeground(false)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshBackendAvailability()
        viewModel.storage.refreshExternalStorages(notifyChanges = false)
        viewModel.textEditorSession.pruneDeletedBuffers()
        viewModel.refreshAll(showSpinner = false)
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            viewModel.storage.refreshExternalStorages(notifyChanges = false)
            viewModel.trash.refreshIfEnabled()
        } else {
            isDrawerEditMode = false
        }
    }

    val quickSheetController = rememberQuickSheetController(
        isOpen = uiState.showQuickSheet,
        onOpen = { viewModel.openQuickSheet() },
        onDismiss = { viewModel.dismissQuickSheet() }
    )

    val activePaneState = uiState.activePaneState
    val hasOverlay = uiState.showSettings ||
            searchState.isVisible ||
            uiState.showServer ||
            trashState.isVisible ||
            uiState.activeViewer != null ||
            uiState.activeDiffViewer != null ||
            uiState.pendingCopyTo != null ||
            editorState.isVisible

    FileManagerBackHandlers(
        hasOverlay = hasOverlay,
        isQuickSheetMounted = quickSheetController.isMounted,
        isDrawerOpen = drawerState.isOpen,
        isDrawerEditMode = isDrawerEditMode,
        isMultiSelectMode = uiState.isMultiSelectMode,
        isFilterVisible = uiState.isFilterVisible,
        isPaneBusy = activePaneState.isLoading || activePaneState.isNavigating,
        canHandleSystemBack = viewModel.canHandleSystemBack(),
        onDismissQuickSheet = { quickSheetController.dismissAnimated() },
        onExitDrawerEditMode = { isDrawerEditMode = false },
        onCloseDrawer = { scope.launch { drawerState.close() } },
        onExitMultiSelect = { viewModel.exitMultiSelect() },
        onToggleFilter = { viewModel.toggleFilter() },
        onCancelPaneLoading = { viewModel.cancelPaneLoading() },
        onHandleSystemBack = { viewModel.handleSystemBack() }
    )

    val directoryPickerRoots = rememberDirectoryPickerRoots(viewModel)

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { quickSheetController.rootHeightPx = it.height.toFloat() }
            .onGloballyPositioned { quickSheetController.rootTopInRootPx = it.positionInRoot().y }
    ) {
        val isTabbed = uiState.layoutMode == WorkspaceLayoutMode.TABBED
        val activeTabIndex = uiState.tabs
            .indexOfFirst { it.instanceId == uiState.activeTabId }
            .coerceAtLeast(0)

        ModalNavigationDrawer(
            modifier = Modifier.fillMaxSize(),
            drawerState = drawerState,
            gesturesEnabled = !isDrawerEditMode && (!isTabbed || drawerState.isOpen || (activeTabIndex == 0 && !uiState.isMultiSelectMode)),
            drawerContent = {
                FileManagerDrawerContent(
                    viewModel = viewModel,
                    drawerState = drawerState,
                    isEditMode = isDrawerEditMode,
                    onEditModeChange = { isDrawerEditMode = it }
                )
            }
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                snackbarHost = {
                    SwipeableSnackbarHost(snackbarHostState = snackbarHostState)
                },
                topBar = {
                    FileManagerTopBar(
                        viewModel = viewModel,
                        onOpenDrawer = { scope.launch { drawerState.open() } }
                    )
                },
                bottomBar = {
                    FileManagerBottomBar(
                        viewModel = viewModel,
                        quickSheetController = quickSheetController
                    )
                }
            ) { innerPadding ->
                if (isTabbed) {
                    val pagerState = rememberPagerState(
                        initialPage = activeTabIndex,
                        pageCount = { uiState.tabs.size.coerceAtLeast(1) }
                    )
                    val latestTabs by rememberUpdatedState(uiState.tabs)
                    val latestActiveTabId by rememberUpdatedState(uiState.activeTabId)
                    var newTabPullProgress by remember { mutableFloatStateOf(0f) }

                    LaunchedEffect(uiState.activeTabId, uiState.tabs.size) {
                        val targetIndex = uiState.tabs.indexOfFirst {
                            it.instanceId == uiState.activeTabId
                        }
                        if (targetIndex >= 0 && pagerState.currentPage != targetIndex) {
                            if (abs(targetIndex - pagerState.currentPage) == 1) {
                                pagerState.animateScrollToPage(targetIndex)
                            } else {
                                pagerState.scrollToPage(targetIndex)
                            }
                        }
                    }

                    LaunchedEffect(pagerState) {
                        snapshotFlow { pagerState.settledPage }
                            .distinctUntilChanged()
                            .collect { settledIndex ->
                                val tab = latestTabs.getOrNull(settledIndex) ?: return@collect
                                if (tab.instanceId != latestActiveTabId) {
                                    viewModel.selectTab(tab.instanceId)
                                }
                            }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        FileTabBar(
                            tabs = uiState.tabs,
                            pagePosition = {
                                pagerState.currentPage + pagerState.currentPageOffsetFraction
                            },
                            activeTabId = uiState.activeTabId,
                            onSelectTab = { viewModel.selectTab(it) },
                            onAddTab = { viewModel.addTab() },
                            onCloseTab = { viewModel.closeTab(it) },
                            onCloseOtherTabs = { viewModel.closeOtherTabs(it) },
                            onDuplicateTab = { viewModel.duplicateTab(it) },
                            onSetTabAsHome = { viewModel.setTabAsHome(it) }
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .tabEdgeSwipe(
                                    canSwipeRightOpenDrawer = {
                                        !uiState.isMultiSelectMode &&
                                                !drawerState.isOpen &&
                                                pagerState.currentPage == 0 &&
                                                pagerState.currentPageOffsetFraction <= 0.001f
                                    },
                                    canSwipeLeftNewTab = {
                                        !uiState.isMultiSelectMode &&
                                                !drawerState.isOpen &&
                                                pagerState.currentPage == latestTabs.lastIndex &&
                                                pagerState.currentPageOffsetFraction >= -0.001f
                                    },
                                    isPagerScrolling = { pagerState.isScrollInProgress },
                                    onNewTabPullProgress = { newTabPullProgress = it },
                                    onOpenDrawer = { scope.launch { drawerState.open() } },
                                    onCreateNewTab = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val currentUri = latestTabs
                                            .getOrNull(pagerState.currentPage)?.uri
                                            ?: uiState.activePaneState.uri
                                        viewModel.addTab(uri = currentUri, activate = true)
                                    }
                                )
                        ) {
                            HorizontalPager(
                                state = pagerState,
                                userScrollEnabled = !uiState.isMultiSelectMode && !drawerState.isOpen,
                                key = { index ->
                                    uiState.tabs.getOrNull(index)?.instanceId ?: (-index - 1)
                                },
                                modifier = Modifier.fillMaxSize()
                            ) { pageIndex ->
                                val tab = uiState.tabs.getOrNull(pageIndex) ?: return@HorizontalPager
                                val isCurrentTab = tab.instanceId == uiState.activeTabId
                                FilePane(
                                    modifier = Modifier.fillMaxSize(),
                                    state = uiState.displayedTabState(tab),
                                    isActive = isCurrentTab,
                                    isMultiSelectMode = uiState.isMultiSelectMode,
                                    showActiveIndicator = false,
                                    enableSwipeSelect = false,
                                    openerRegistry = viewModel.fileOpenerRegistry,
                                    thumbnailLoader = viewModel.thumbnailLoader,
                                    folderSizes = uiState.folderSizes,
                                    onActivate = {},
                                    onRefresh = {
                                        viewModel.refreshTab(tab.instanceId, showSpinner = true)
                                    },
                                    onItemClick = {
                                        if (isCurrentTab) viewModel.onItemClick(uiState.activePane, it)
                                    },
                                    onItemContextMenu = {
                                        if (isCurrentTab) viewModel.showContextSheet(uiState.activePane, it)
                                    },
                                    onSwipeSelect = {},
                                    onItemIconClick = {
                                        if (isCurrentTab) viewModel.toggleSelectBySwipe(uiState.activePane, it)
                                    },
                                    onEnterMultiSelect = if (isCurrentTab) {
                                        { viewModel.enterMultiSelect(uiState.activePane) }
                                    } else {
                                        null
                                    },
                                    onSelectionChange = { selected, exitIfEmpty ->
                                        if (isCurrentTab) {
                                            viewModel.setSelection(uiState.activePane, selected, exitIfEmpty)
                                        }
                                    },
                                    onHighlightConsumed = {
                                        viewModel.clearHighlightForId(tab.instanceId)
                                    },
                                    onScrollPositionChanged = { uri, index, offset ->
                                        viewModel.saveScrollPositionForId(tab.instanceId, uri, index, offset)
                                    }
                                )
                            }

                            if (newTabPullProgress > 0.02f) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (newTabPullProgress >= 0.95f) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    },
                                    shadowElevation = 4.dp,
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 16.dp)
                                        .size(40.dp)
                                        .graphicsLayer {
                                            alpha = (newTabPullProgress * 1.4f).coerceIn(0f, 1f)
                                            val scale = 0.7f + 0.35f * newTabPullProgress
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = (1f - newTabPullProgress) * 24f
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = null,
                                            tint = if (newTabPullProgress >= 0.95f) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        FilePane(
                            modifier = Modifier.weight(1f),
                            state = uiState.displayedPaneState(PaneSide.LEFT),
                            isActive = uiState.activePane == PaneSide.LEFT,
                            isMultiSelectMode = uiState.isMultiSelectMode,
                            openerRegistry = viewModel.fileOpenerRegistry,
                            thumbnailLoader = viewModel.thumbnailLoader,
                            folderSizes = uiState.folderSizes,
                            onActivate = { viewModel.activatePane(PaneSide.LEFT) },
                            onRefresh = {
                                viewModel.refreshPane(
                                    PaneSide.LEFT,
                                    showSpinner = true
                                )
                            },
                            onItemClick = { viewModel.onItemClick(PaneSide.LEFT, it) },
                            onItemContextMenu = { viewModel.showContextSheet(PaneSide.LEFT, it) },
                            onSwipeSelect = { viewModel.toggleSelectBySwipe(PaneSide.LEFT, it) },
                            onItemIconClick = { viewModel.toggleSelectBySwipe(PaneSide.LEFT, it) },
                            onEnterMultiSelect = { viewModel.enterMultiSelect(PaneSide.LEFT) },
                            onSelectionChange = { selected, exitIfEmpty ->
                                viewModel.setSelection(PaneSide.LEFT, selected, exitIfEmpty)
                            },
                            onHighlightConsumed = { viewModel.clearHighlight(PaneSide.LEFT) },
                            onScrollPositionChanged = { uri, index, offset ->
                                viewModel.saveScrollPosition(PaneSide.LEFT, uri, index, offset)
                            }
                        )

                        VerticalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )

                        FilePane(
                            modifier = Modifier.weight(1f),
                            state = uiState.displayedPaneState(PaneSide.RIGHT),
                            isActive = uiState.activePane == PaneSide.RIGHT,
                            isMultiSelectMode = uiState.isMultiSelectMode,
                            openerRegistry = viewModel.fileOpenerRegistry,
                            thumbnailLoader = viewModel.thumbnailLoader,
                            folderSizes = uiState.folderSizes,
                            onActivate = { viewModel.activatePane(PaneSide.RIGHT) },
                            onRefresh = {
                                viewModel.refreshPane(
                                    PaneSide.RIGHT,
                                    showSpinner = true
                                )
                            },
                            onItemClick = { viewModel.onItemClick(PaneSide.RIGHT, it) },
                            onItemContextMenu = { viewModel.showContextSheet(PaneSide.RIGHT, it) },
                            onSwipeSelect = { viewModel.toggleSelectBySwipe(PaneSide.RIGHT, it) },
                            onItemIconClick = { viewModel.toggleSelectBySwipe(PaneSide.RIGHT, it) },
                            onEnterMultiSelect = { viewModel.enterMultiSelect(PaneSide.RIGHT) },
                            onSelectionChange = { selected, exitIfEmpty ->
                                viewModel.setSelection(PaneSide.RIGHT, selected, exitIfEmpty)
                            },
                            onHighlightConsumed = { viewModel.clearHighlight(PaneSide.RIGHT) },
                            onScrollPositionChanged = { uri, index, offset ->
                                viewModel.saveScrollPosition(PaneSide.RIGHT, uri, index, offset)
                            }
                        )
                    }
                }
            }
        }

        if (quickSheetController.isMounted) {
            HistoryBookmarksBottomSheet(
                offsetY = quickSheetController.offsetY,
                sheetHeightPx = quickSheetController.sheetHeightPx,
                flingVelocityPx = quickSheetController.flingVelocityPx,
                onSheetHeightChanged = quickSheetController::onSheetHeightChanged,
                onDragStateChanged = { quickSheetController.isDraggingQuickSheet = it },
                initialTab = uiState.quickSheetInitialTab,
                preselectedBookmarkUri = uiState.quickSheetPreselectedBookmark,
                history = uiState.navigationHistory,
                bookmarks = uiState.bookmarks,
                onTabChanged = { viewModel.setQuickSheetTab(it) },
                onDismiss = { quickSheetController.dismissAnimated() },
                onNavigateHistory = { uri -> viewModel.navigate(uiState.activePane, uri) },
                onRemoveHistoryItem = { uri -> viewModel.removeNavigationHistoryItem(uri) },
                onClearHistory = { viewModel.clearNavigationHistory() },
                onOpenBookmark = { bookmark -> viewModel.openBookmark(bookmark) },
                onDeleteBookmarks = { uris -> viewModel.removeBookmarks(uris) },
                onReorderBookmarks = { reordered -> viewModel.reorderBookmarks(reordered) }
            )
        }

        FileManagerOverlays(
            viewModel = viewModel,
            directoryPickerRoots = directoryPickerRoots
        )
    }

    FileManagerContextSheet(viewModel = viewModel)

    if (fileOpsState.showPendingQueueSheet) {
        PendingQueueBottomSheet(
            queue = fileOpsState.pendingQueue,
            destinationUri = uiState.activePaneState.uri,
            openerRegistry = viewModel.fileOpenerRegistry,
            thumbnailLoader = viewModel.thumbnailLoader,
            onDismiss = { viewModel.fileOps.dismissPendingQueueSheet() },
            onRemoveItem = { opId, nodeUri -> viewModel.fileOps.removePendingNode(opId, nodeUri) },
            onClearAll = { viewModel.fileOps.clearPendingQueue() },
            onPasteAll = { viewModel.fileOps.executePendingQueue() }
        )
    }

    FileManagerDialogs(
        viewModel = viewModel,
        directoryPickerRoots = directoryPickerRoots
    )
}

@Composable
private fun SwipeableSnackbarHost(snackbarHostState: SnackbarHostState) {
    SnackbarHost(hostState = snackbarHostState) { data ->
        key(data) {
            val dismissState = rememberSwipeToDismissBoxState()

            LaunchedEffect(dismissState.currentValue) {
                if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                    data.dismiss()
                }
            }

            SwipeToDismissBox(
                state = dismissState,
                backgroundContent = {},
            ) {
                Snackbar(
                    snackbarData = data,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    actionColor = MaterialTheme.colorScheme.primary,
                    dismissActionContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}