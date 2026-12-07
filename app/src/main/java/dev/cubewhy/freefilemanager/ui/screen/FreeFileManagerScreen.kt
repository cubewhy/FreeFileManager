package dev.cubewhy.freefilemanager.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.cubewhy.freefilemanager.task.FileTaskManager
import dev.cubewhy.freefilemanager.ui.components.FilePane
import dev.cubewhy.freefilemanager.ui.components.HistoryBookmarksBottomSheet
import dev.cubewhy.freefilemanager.ui.state.FileManagerViewModel
import dev.cubewhy.freefilemanager.ui.state.PaneSide
import kotlinx.coroutines.launch

@Composable
fun FreeFileManagerScreen(
    viewModel: FileManagerViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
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
        viewModel.refreshExternalStorages(notifyChanges = false)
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
            viewModel.refreshExternalStorages(notifyChanges = false)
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
            uiState.showSearch ||
            uiState.showServer ||
            uiState.activeViewer != null ||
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
        ModalNavigationDrawer(
            modifier = Modifier.fillMaxSize(),
            drawerState = drawerState,
            gesturesEnabled = !isDrawerEditMode,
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
                        onActivate = { viewModel.activatePane(PaneSide.LEFT) },
                        onRefresh = { viewModel.refreshPane(PaneSide.LEFT, showSpinner = true) },
                        onItemClick = { viewModel.onItemClick(PaneSide.LEFT, it) },
                        onItemContextMenu = { viewModel.showContextSheet(PaneSide.LEFT, it) },
                        onSwipeSelect = { viewModel.toggleSelectBySwipe(PaneSide.LEFT, it) },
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
                        onActivate = { viewModel.activatePane(PaneSide.RIGHT) },
                        onRefresh = { viewModel.refreshPane(PaneSide.RIGHT, showSpinner = true) },
                        onItemClick = { viewModel.onItemClick(PaneSide.RIGHT, it) },
                        onItemContextMenu = { viewModel.showContextSheet(PaneSide.RIGHT, it) },
                        onSwipeSelect = { viewModel.toggleSelectBySwipe(PaneSide.RIGHT, it) },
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