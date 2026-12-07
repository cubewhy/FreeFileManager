package dev.cubewhy.freefilemanager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Environment
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.server.FileServerScreen
import dev.cubewhy.freefilemanager.task.ActiveTaskState
import dev.cubewhy.freefilemanager.task.FileTaskManager
import dev.cubewhy.freefilemanager.ui.components.ArchivePasswordDialog
import dev.cubewhy.freefilemanager.ui.components.ChecksumDialog
import dev.cubewhy.freefilemanager.ui.components.ChmodDialog
import dev.cubewhy.freefilemanager.ui.components.CompressDialog
import dev.cubewhy.freefilemanager.ui.components.ConfirmDeleteDialog
import dev.cubewhy.freefilemanager.ui.components.CreateEntryDialog
import dev.cubewhy.freefilemanager.ui.components.CreateSymlinkDialog
import dev.cubewhy.freefilemanager.ui.components.DirectoryPickerRoot
import dev.cubewhy.freefilemanager.ui.components.ExtractArchiveDialog
import dev.cubewhy.freefilemanager.ui.components.FileConflictDialog
import dev.cubewhy.freefilemanager.ui.components.FileContextBottomSheet
import dev.cubewhy.freefilemanager.ui.components.FilePane
import dev.cubewhy.freefilemanager.ui.components.GoToPathDialog
import dev.cubewhy.freefilemanager.ui.components.HistoryBookmarksBottomSheet
import dev.cubewhy.freefilemanager.ui.components.OpenWithDialog
import dev.cubewhy.freefilemanager.ui.components.PredictiveBackContainer
import dev.cubewhy.freefilemanager.ui.components.RemoteStorageDialog
import dev.cubewhy.freefilemanager.ui.components.RenameDialog
import dev.cubewhy.freefilemanager.ui.components.SortDialog
import dev.cubewhy.freefilemanager.ui.components.SshAuthDialog
import dev.cubewhy.freefilemanager.ui.components.TaskProgressDialog
import dev.cubewhy.freefilemanager.ui.components.UpdateAvailableDialog
import dev.cubewhy.freefilemanager.ui.components.rememberLazyListReorderState
import dev.cubewhy.freefilemanager.ui.components.reorderableDragHandle
import dev.cubewhy.freefilemanager.ui.components.reorderableItemVisual
import dev.cubewhy.freefilemanager.ui.state.ExternalStorageEntry
import dev.cubewhy.freefilemanager.ui.state.FileDialogState
import dev.cubewhy.freefilemanager.ui.state.FileManagerViewModel
import dev.cubewhy.freefilemanager.ui.state.PaneSide
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun FreeFileManagerScreen(
    viewModel: FileManagerViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val activeTask by viewModel.taskState.collectAsState()
    val pendingConflict by viewModel.pendingConflict.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val viewConfiguration = LocalViewConfiguration.current

    var topMenuExpanded by remember { mutableStateOf(false) }
    var drawerMenuExpanded by remember { mutableStateOf(false) }
    val filterFocusRequester = remember { FocusRequester() }

    var isDrawerEditMode by remember { mutableStateOf(false) }
    val drawerListState = rememberLazyListState()
    val drawerReorderState = rememberLazyListReorderState(listState = drawerListState)

    val orderedExternalStorages = uiState.orderedExternalStorages
    var localExternalEntries by remember { mutableStateOf(orderedExternalStorages) }
    var localRemoteStorages by remember { mutableStateOf(uiState.remoteStorages) }
    var localBookmarks by remember { mutableStateOf(uiState.bookmarks) }

    LaunchedEffect(orderedExternalStorages, drawerReorderState.isDragging) {
        if (!drawerReorderState.isDragging) {
            localExternalEntries = orderedExternalStorages
        }
    }
    LaunchedEffect(uiState.remoteStorages, drawerReorderState.isDragging) {
        if (!drawerReorderState.isDragging) {
            localRemoteStorages = uiState.remoteStorages
        }
    }
    LaunchedEffect(uiState.bookmarks, drawerReorderState.isDragging) {
        if (!drawerReorderState.isDragging) {
            localBookmarks = uiState.bookmarks
        }
    }

    val hasEditableDrawerItems = localExternalEntries.isNotEmpty() ||
            localRemoteStorages.isNotEmpty() ||
            localBookmarks.isNotEmpty()

    LaunchedEffect(hasEditableDrawerItems) {
        if (!hasEditableDrawerItems && isDrawerEditMode) {
            isDrawerEditMode = false
        }
    }

    val pendingArchivePassword by viewModel.pendingArchivePassword.collectAsState()
    val sshAuthSession by viewModel.sshAuthSession.collectAsState()

    val grantExternalVolumeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val treeUri = result.data?.data
            if (treeUri != null) {
                viewModel.mountExternalStorage(treeUri)
            }
        }
    }

    val mountExternalLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.mountExternalStorage(treeUri)
        }
    }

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

    LaunchedEffect(uiState.isFilterVisible) {
        if (uiState.isFilterVisible) {
            runCatching { filterFocusRequester.requestFocus() }
        }
    }

    val defaultQuickSheetHeightPx = remember(density) { with(density) { 420.dp.toPx() } }
    val quickSheetFlingVelocityPx = remember(density) { with(density) { 140.dp.toPx() } }
    val dragHandleCenterOffsetPx = remember(density) { with(density) { 24.dp.toPx() } }
    var rootHeightPx by remember { mutableFloatStateOf(0f) }
    var rootTopInRootPx by remember { mutableFloatStateOf(0f) }
    var bottomBarTopInRootPx by remember { mutableFloatStateOf(0f) }
    var lastDragFingerYInRootPx by remember { mutableStateOf<Float?>(null) }
    var quickSheetHeightPx by remember { mutableFloatStateOf(defaultQuickSheetHeightPx) }
    val quickSheetOffsetY = remember { Animatable(defaultQuickSheetHeightPx) }
    var isDraggingQuickSheet by remember { mutableStateOf(false) }

    val computeOffsetForFinger: (Float, Float) -> Float = { fingerYInRoot, sheetHeight ->
        if (rootHeightPx > 0f) {
            val expandedTopY = rootHeightPx - sheetHeight
            (fingerYInRoot - dragHandleCenterOffsetPx - expandedTopY).coerceIn(0f, sheetHeight)
        } else {
            sheetHeight
        }
    }

    val isQuickSheetMounted = uiState.showQuickSheet ||
            isDraggingQuickSheet ||
            quickSheetOffsetY.value < quickSheetHeightPx - 0.5f

    LaunchedEffect(uiState.showQuickSheet, isDraggingQuickSheet) {
        if (isDraggingQuickSheet) return@LaunchedEffect
        if (uiState.showQuickSheet) {
            if (quickSheetOffsetY.value > quickSheetHeightPx) {
                quickSheetOffsetY.snapTo(quickSheetHeightPx)
            }
            quickSheetOffsetY.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } else if (quickSheetOffsetY.value < quickSheetHeightPx) {
            quickSheetOffsetY.animateTo(
                targetValue = quickSheetHeightPx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val dismissQuickSheetAnimated: () -> Unit = {
        scope.launch {
            quickSheetOffsetY.animateTo(
                targetValue = quickSheetHeightPx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            if (uiState.showQuickSheet) {
                viewModel.dismissQuickSheet()
            }
        }
    }

    val activePaneState = uiState.activePaneState
    val editorState by viewModel.textEditorSession.state.collectAsState()
    val hasOverlay = uiState.showSettings ||
            uiState.showSearch ||
            uiState.showServer ||
            uiState.activeViewer != null ||
            editorState.isVisible

    PredictiveBackHandler(enabled = !hasOverlay && isQuickSheetMounted) { events ->
        try {
            events.collect {}
            dismissQuickSheetAnimated()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(enabled = !hasOverlay && !isQuickSheetMounted && drawerState.isOpen) { events ->
        try {
            events.collect {}
            if (isDrawerEditMode) {
                isDrawerEditMode = false
            } else {
                scope.launch { drawerState.close() }
            }
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay && !isQuickSheetMounted && !drawerState.isOpen && uiState.isMultiSelectMode
    ) { events ->
        try {
            events.collect {}
            viewModel.exitMultiSelect()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay && !isQuickSheetMounted && !drawerState.isOpen && !uiState.isMultiSelectMode && uiState.isFilterVisible
    ) { events ->
        try {
            events.collect {}
            viewModel.toggleFilter()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay &&
                !isQuickSheetMounted &&
                !drawerState.isOpen &&
                !uiState.isMultiSelectMode &&
                !uiState.isFilterVisible &&
                (activePaneState.isLoading || activePaneState.isNavigating)
    ) { events ->
        try {
            events.collect {}
            viewModel.cancelPaneLoading()
        } catch (_: CancellationException) {
        }
    }

    PredictiveBackHandler(
        enabled = !hasOverlay &&
                !isQuickSheetMounted &&
                !drawerState.isOpen &&
                !uiState.isMultiSelectMode &&
                !uiState.isFilterVisible &&
                viewModel.canHandleSystemBack()
    ) { events ->
        try {
            events.collect {}
            viewModel.handleSystemBack()
        } catch (_: CancellationException) {
        }
    }

    val storageRoot = Environment.getExternalStorageDirectory().absolutePath
    val internalUri = remember(storageRoot) { VfsUri.local(storageRoot) }
    val rootUri = remember { VfsUri.local("/") }

    val internalLabel = stringResource(R.string.bookmark_internal_storage)
    val rootLabel = stringResource(R.string.bookmark_root)
    val directoryPickerRoots = remember(
        internalUri,
        rootUri,
        internalLabel,
        rootLabel,
        orderedExternalStorages,
        uiState.mountedStorages,
        uiState.remoteStorages
    ) {
        buildList {
            add(
                DirectoryPickerRoot(
                    id = "internal",
                    label = internalLabel,
                    subtitle = internalUri.displayPath(),
                    uri = internalUri,
                    icon = Icons.Default.Folder
                )
            )
            add(
                DirectoryPickerRoot(
                    id = "root",
                    label = rootLabel,
                    subtitle = rootUri.displayPath(),
                    uri = rootUri,
                    icon = Icons.Default.Folder
                )
            )
            orderedExternalStorages.forEach { entry ->
                when (entry) {
                    is ExternalStorageEntry.Detected -> {
                        val storage = entry.storage
                        val boundSaf = uiState.mountedStorages.firstOrNull { mount ->
                            dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
                                .isSafMountForVolumeRoot(storage, mount)
                        }
                        val targetUri = when {
                            storage.canAccessDirectly -> storage.vfsUri
                            boundSaf != null -> boundSaf.rootVfsUri
                            else -> null
                        }
                        if (targetUri != null) {
                            add(
                                DirectoryPickerRoot(
                                    id = entry.orderKey,
                                    label = storage.label,
                                    subtitle = storage.path,
                                    uri = targetUri,
                                    icon = if (storage.kind == dev.cubewhy.freefilemanager.vfs.ExternalStorageKind.USB) {
                                        Icons.Default.Usb
                                    } else {
                                        Icons.Default.SdStorage
                                    }
                                )
                            )
                        }
                    }

                    is ExternalStorageEntry.ManualSaf -> {
                        val storage = entry.storage
                        add(
                            DirectoryPickerRoot(
                                id = entry.orderKey,
                                label = storage.label,
                                subtitle = storage.rootVfsUri.displayPath(),
                                uri = storage.rootVfsUri,
                                icon = Icons.Default.SdStorage
                            )
                        )
                    }
                }
            }
            uiState.remoteStorages.forEach { remote ->
                add(
                    DirectoryPickerRoot(
                        id = "remote:${remote.id}",
                        label = remote.displayName,
                        subtitle = remote.subtitle,
                        uri = remote.rootVfsUri,
                        icon = viewModel.remoteProtocolRegistry
                            .findById(remote.protocolId)?.icon
                            ?: Icons.Default.CloudQueue
                    )
                )
            }
        }
    }

    var activePathScrollState by remember { mutableStateOf<ScrollState?>(null) }
    val statsScrollState = rememberScrollState()

    val openGoToPathDialog = {
        viewModel.openDialog(
            FileDialogState.GoToPath(
                pane = uiState.activePane,
                initialPath = activePaneState.uri.displayPath()
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { rootHeightPx = it.height.toFloat() }
            .onGloballyPositioned { rootTopInRootPx = it.positionInRoot().y }
    ) {
        ModalNavigationDrawer(
            modifier = Modifier.fillMaxSize(),
            drawerState = drawerState,
            gesturesEnabled = !isDrawerEditMode,
            drawerContent = {
                ModalDrawerSheet(modifier = Modifier.width(280.dp)) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isDrawerEditMode) {
                                Text(
                                    text = stringResource(R.string.drawer_edit_mode_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { isDrawerEditMode = false }) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_done))
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.drawer_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Box {
                                    IconButton(onClick = { drawerMenuExpanded = true }) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = stringResource(R.string.cd_drawer_menu)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = drawerMenuExpanded,
                                        onDismissRequest = { drawerMenuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(Icons.Default.Usb, contentDescription = null)
                                            },
                                            text = { Text(stringResource(R.string.action_mount_external)) },
                                            onClick = {
                                                drawerMenuExpanded = false
                                                mountExternalLauncher.launch(null)
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.CloudQueue,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_add_remote_storage)) },
                                            onClick = {
                                                drawerMenuExpanded = false
                                                scope.launch { drawerState.close() }
                                                viewModel.openDialog(
                                                    FileDialogState.RemoteStorageEditor(
                                                        null
                                                    )
                                                )
                                            }
                                        )
                                        if (hasEditableDrawerItems) {
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.SwapVert,
                                                        contentDescription = null
                                                    )
                                                },
                                                text = { Text(stringResource(R.string.action_edit_order)) },
                                                onClick = {
                                                    drawerMenuExpanded = false
                                                    isDrawerEditMode = true
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider()

                        val enterDrawerEditMode = {
                            if (!isDrawerEditMode) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                isDrawerEditMode = true
                            }
                        }

                        LazyColumn(
                            state = drawerListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            item(key = "fixed_home") {
                                Box(modifier = Modifier.alpha(if (isDrawerEditMode) 0.45f else 1f)) {
                                    NavigationDrawerItem(
                                        icon = {
                                            Icon(
                                                Icons.Default.Home,
                                                contentDescription = null
                                            )
                                        },
                                        label = {
                                            Column {
                                                Text(stringResource(R.string.bookmark_home))
                                                Text(
                                                    text = uiState.activeHomeUri.displayPath(),
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        },
                                        selected = false,
                                        onClick = {
                                            if (!isDrawerEditMode) {
                                                viewModel.navigate(
                                                    uiState.activePane,
                                                    uiState.activeHomeUri
                                                )
                                                scope.launch { drawerState.close() }
                                            }
                                        }
                                    )
                                }
                            }

                            item(key = "fixed_internal") {
                                Box(modifier = Modifier.alpha(if (isDrawerEditMode) 0.45f else 1f)) {
                                    NavigationDrawerItem(
                                        icon = {
                                            Icon(
                                                Icons.Default.Folder,
                                                contentDescription = null
                                            )
                                        },
                                        label = {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Text(stringResource(R.string.bookmark_internal_storage))
                                                uiState.partitionUsages[internalUri]?.let { usage ->
                                                    PartitionUsageBar(usage = usage)
                                                }
                                            }
                                        },
                                        selected = false,
                                        onClick = {
                                            if (!isDrawerEditMode) {
                                                viewModel.navigate(uiState.activePane, internalUri)
                                                scope.launch { drawerState.close() }
                                            }
                                        }
                                    )
                                }
                            }

                            item(key = "fixed_root") {
                                Box(modifier = Modifier.alpha(if (isDrawerEditMode) 0.45f else 1f)) {
                                    NavigationDrawerItem(
                                        icon = {
                                            Icon(
                                                Icons.Default.Folder,
                                                contentDescription = null
                                            )
                                        },
                                        label = {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Text(stringResource(R.string.bookmark_root))
                                                uiState.partitionUsages[rootUri]?.let { usage ->
                                                    PartitionUsageBar(usage = usage)
                                                }
                                            }
                                        },
                                        selected = false,
                                        onClick = {
                                            if (!isDrawerEditMode) {
                                                viewModel.navigate(uiState.activePane, rootUri)
                                                scope.launch { drawerState.close() }
                                            }
                                        }
                                    )
                                }
                            }

                            if (localExternalEntries.isNotEmpty()) {
                                item(key = "header_external") {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                    Text(
                                        text = stringResource(R.string.drawer_external_storage_section),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            horizontal = 16.dp,
                                            vertical = 4.dp
                                        )
                                    )
                                }

                                items(
                                    items = localExternalEntries,
                                    key = { "ext:${it.orderKey}" }
                                ) { entry ->
                                    val itemKey = "ext:${entry.orderKey}"
                                    val isDraggingThis = drawerReorderState.isItemDragging(itemKey)
                                    val canReorder = localExternalEntries.size > 1

                                    when (entry) {
                                        is ExternalStorageEntry.Detected -> {
                                            val storage = entry.storage
                                            val boundSaf =
                                                uiState.mountedStorages.firstOrNull { mount ->
                                                    dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
                                                        .isSafMountForVolumeRoot(storage, mount)
                                                }
                                            val needsGrant =
                                                !storage.canAccessDirectly && boundSaf == null
                                            val usage = uiState.partitionUsages[storage.vfsUri]
                                                ?: boundSaf?.let { uiState.partitionUsages[it.rootVfsUri] }

                                            DrawerReorderableRow(
                                                modifier = Modifier
                                                    .animateItem(
                                                        fadeInSpec = null,
                                                        fadeOutSpec = null,
                                                        placementSpec = if (isDraggingThis) null else spring(
                                                            stiffness = Spring.StiffnessMediumLow
                                                        )
                                                    )
                                                    .reorderableItemVisual(
                                                        drawerReorderState,
                                                        itemKey
                                                    ),
                                                isEditMode = isDrawerEditMode,
                                                isDragging = isDraggingThis,
                                                canReorder = canReorder,
                                                dragHandleModifier = Modifier.reorderableDragHandle(
                                                    state = drawerReorderState,
                                                    itemKey = itemKey,
                                                    enabled = isDrawerEditMode && canReorder,
                                                    sectionKeys = {
                                                        localExternalEntries.map { "ext:${it.orderKey}" }
                                                    },
                                                    onSwap = { from, to ->
                                                        localExternalEntries = localExternalEntries
                                                            .toMutableList()
                                                            .apply { add(to, removeAt(from)) }
                                                    },
                                                    onDragEnd = {
                                                        viewModel.reorderExternalStorages(
                                                            localExternalEntries
                                                        )
                                                    }
                                                ),
                                                onClick = {
                                                    val grantIntent =
                                                        viewModel.openDetectedExternalStorage(
                                                            storage
                                                        )
                                                    scope.launch { drawerState.close() }
                                                    if (grantIntent != null) {
                                                        grantExternalVolumeLauncher.launch(
                                                            grantIntent
                                                        )
                                                    }
                                                },
                                                onLongClick = enterDrawerEditMode,
                                                icon = {
                                                    Icon(
                                                        imageVector = if (
                                                            storage.kind == dev.cubewhy.freefilemanager.vfs.ExternalStorageKind.USB
                                                        ) {
                                                            Icons.Default.Usb
                                                        } else {
                                                            Icons.Default.SdStorage
                                                        },
                                                        contentDescription = null,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                },
                                                label = {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        Text(
                                                            text = storage.label,
                                                            style = MaterialTheme.typography.labelLarge,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = if (needsGrant) {
                                                                stringResource(R.string.drawer_external_needs_grant)
                                                            } else {
                                                                storage.path
                                                            },
                                                            fontSize = 10.sp,
                                                            color = if (needsGrant) {
                                                                MaterialTheme.colorScheme.primary
                                                            } else {
                                                                MaterialTheme.colorScheme.onSurfaceVariant
                                                            },
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        usage?.let { PartitionUsageBar(usage = it) }
                                                    }
                                                }
                                            )
                                        }

                                        is ExternalStorageEntry.ManualSaf -> {
                                            val storage = entry.storage
                                            DrawerReorderableRow(
                                                modifier = Modifier
                                                    .animateItem(
                                                        fadeInSpec = null,
                                                        fadeOutSpec = null,
                                                        placementSpec = if (isDraggingThis) null else spring(
                                                            stiffness = Spring.StiffnessMediumLow
                                                        )
                                                    )
                                                    .reorderableItemVisual(
                                                        drawerReorderState,
                                                        itemKey
                                                    ),
                                                isEditMode = isDrawerEditMode,
                                                isDragging = isDraggingThis,
                                                canReorder = canReorder,
                                                dragHandleModifier = Modifier.reorderableDragHandle(
                                                    state = drawerReorderState,
                                                    itemKey = itemKey,
                                                    enabled = isDrawerEditMode && canReorder,
                                                    sectionKeys = {
                                                        localExternalEntries.map { "ext:${it.orderKey}" }
                                                    },
                                                    onSwap = { from, to ->
                                                        localExternalEntries = localExternalEntries
                                                            .toMutableList()
                                                            .apply { add(to, removeAt(from)) }
                                                    },
                                                    onDragEnd = {
                                                        viewModel.reorderExternalStorages(
                                                            localExternalEntries
                                                        )
                                                    }
                                                ),
                                                onClick = {
                                                    viewModel.navigate(
                                                        uiState.activePane,
                                                        storage.rootVfsUri
                                                    )
                                                    scope.launch { drawerState.close() }
                                                },
                                                onLongClick = enterDrawerEditMode,
                                                icon = {
                                                    Icon(
                                                        Icons.Default.SdStorage,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                },
                                                label = {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        Text(
                                                            text = storage.label,
                                                            style = MaterialTheme.typography.labelLarge,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = storage.rootVfsUri.displayPath(),
                                                            fontSize = 10.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        uiState.partitionUsages[storage.rootVfsUri]?.let { usage ->
                                                            PartitionUsageBar(usage = usage)
                                                        }
                                                    }
                                                },
                                                trailingAction = {
                                                    IconButton(
                                                        onClick = {
                                                            viewModel.unmountExternalStorage(
                                                                storage
                                                            )
                                                        },
                                                        modifier = Modifier.size(28.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Default.Close,
                                                            contentDescription = stringResource(R.string.action_unmount),
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            if (localRemoteStorages.isNotEmpty()) {
                                item(key = "header_remote") {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                    Text(
                                        text = stringResource(R.string.drawer_remote_storage_section),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            horizontal = 16.dp,
                                            vertical = 4.dp
                                        )
                                    )
                                }

                                items(
                                    items = localRemoteStorages,
                                    key = { "remote:${it.id}" }
                                ) { remote ->
                                    val itemKey = "remote:${remote.id}"
                                    val isDraggingThis = drawerReorderState.isItemDragging(itemKey)
                                    val canReorder = localRemoteStorages.size > 1

                                    DrawerReorderableRow(
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = null,
                                                fadeOutSpec = null,
                                                placementSpec = if (isDraggingThis) null else spring(
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            )
                                            .reorderableItemVisual(drawerReorderState, itemKey),
                                        isEditMode = isDrawerEditMode,
                                        isDragging = isDraggingThis,
                                        canReorder = canReorder,
                                        dragHandleModifier = Modifier.reorderableDragHandle(
                                            state = drawerReorderState,
                                            itemKey = itemKey,
                                            enabled = isDrawerEditMode && canReorder,
                                            sectionKeys = {
                                                localRemoteStorages.map { "remote:${it.id}" }
                                            },
                                            onSwap = { from, to ->
                                                localRemoteStorages = localRemoteStorages
                                                    .toMutableList()
                                                    .apply { add(to, removeAt(from)) }
                                            },
                                            onDragEnd = {
                                                viewModel.reorderRemoteStorages(localRemoteStorages)
                                            }
                                        ),
                                        onClick = {
                                            viewModel.navigate(
                                                uiState.activePane,
                                                remote.rootVfsUri
                                            )
                                            scope.launch { drawerState.close() }
                                        },
                                        onLongClick = enterDrawerEditMode,
                                        icon = {
                                            Icon(
                                                imageVector = viewModel.remoteProtocolRegistry
                                                    .findById(remote.protocolId)?.icon
                                                    ?: Icons.Default.CloudQueue,
                                                contentDescription = null,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        },
                                        label = {
                                            Column(modifier = Modifier.fillMaxWidth()) {
                                                Text(
                                                    text = remote.displayName,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = remote.subtitle,
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        },
                                        trailingAction = {
                                            IconButton(
                                                onClick = {
                                                    isDrawerEditMode = false
                                                    scope.launch { drawerState.close() }
                                                    viewModel.openDialog(
                                                        FileDialogState.RemoteStorageEditor(remote)
                                                    )
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Edit,
                                                    contentDescription = stringResource(R.string.dialog_remote_edit_title),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }

                            if (localBookmarks.isNotEmpty()) {
                                item(key = "header_bookmarks") {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                    Text(
                                        text = stringResource(R.string.bookmarks_custom_section),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(
                                            horizontal = 16.dp,
                                            vertical = 4.dp
                                        )
                                    )
                                }

                                items(
                                    items = localBookmarks,
                                    key = { "bm:${it.uri.toUriString()}" }
                                ) { bookmark ->
                                    val itemKey = "bm:${bookmark.uri.toUriString()}"
                                    val isDraggingThis = drawerReorderState.isItemDragging(itemKey)
                                    val canReorder = localBookmarks.size > 1

                                    DrawerReorderableRow(
                                        modifier = Modifier
                                            .animateItem(
                                                fadeInSpec = null,
                                                fadeOutSpec = null,
                                                placementSpec = if (isDraggingThis) null else spring(
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            )
                                            .reorderableItemVisual(drawerReorderState, itemKey),
                                        isEditMode = isDrawerEditMode,
                                        isDragging = isDraggingThis,
                                        canReorder = canReorder,
                                        dragHandleModifier = Modifier.reorderableDragHandle(
                                            state = drawerReorderState,
                                            itemKey = itemKey,
                                            enabled = isDrawerEditMode && canReorder,
                                            sectionKeys = {
                                                localBookmarks.map { "bm:${it.uri.toUriString()}" }
                                            },
                                            onSwap = { from, to ->
                                                localBookmarks = localBookmarks
                                                    .toMutableList()
                                                    .apply { add(to, removeAt(from)) }
                                            },
                                            onDragEnd = {
                                                viewModel.reorderBookmarks(localBookmarks)
                                            }
                                        ),
                                        onClick = {
                                            scope.launch { drawerState.close() }
                                            viewModel.openBookmark(bookmark)
                                        },
                                        onLongClick = enterDrawerEditMode,
                                        icon = {
                                            Icon(
                                                imageVector = if (bookmark.isDirectory) {
                                                    Icons.Default.Folder
                                                } else {
                                                    Icons.AutoMirrored.Filled.InsertDriveFile
                                                },
                                                contentDescription = null,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = bookmark.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        trailingAction = {
                                            IconButton(
                                                onClick = { viewModel.removeBookmark(bookmark) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.action_delete),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    )
                                }
                            }

                            item(key = "footer_actions") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .alpha(if (isDrawerEditMode) 0.45f else 1f)
                                ) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                    NavigationDrawerItem(
                                        icon = {
                                            Icon(
                                                Icons.Default.Edit,
                                                contentDescription = null
                                            )
                                        },
                                        label = {
                                            Column {
                                                Text(stringResource(R.string.viewer_text))
                                                editorState.activeBuffer?.let { activeBuf ->
                                                    Text(
                                                        text = if (activeBuf.isModified) "* ${activeBuf.name}" else activeBuf.name,
                                                        fontSize = 10.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        },
                                        badge = if (editorState.hasOpenBuffers) {
                                            {
                                                val hasDirty =
                                                    editorState.buffers.any { it.isModified }
                                                Text(
                                                    text = if (hasDirty) "${editorState.buffers.size}*" else "${editorState.buffers.size}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (hasDirty) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        selected = false,
                                        onClick = {
                                            if (!isDrawerEditMode) {
                                                scope.launch { drawerState.close() }
                                                if (editorState.hasOpenBuffers) {
                                                    viewModel.textEditorSession.resumeEditor()
                                                } else {
                                                    viewModel.textEditorSession.openScratchBuffer(
                                                        uiState.activePaneState.uri
                                                    )
                                                }
                                            }
                                        }
                                    )

                                    val serverState by dev.cubewhy.freefilemanager.server.FileServerManager.state.collectAsState()
                                    NavigationDrawerItem(
                                        icon = {
                                            Icon(
                                                Icons.Default.CloudQueue,
                                                contentDescription = null
                                            )
                                        },
                                        label = { Text(stringResource(R.string.server_title)) },
                                        badge = if (serverState.isAnyRunning) {
                                            {
                                                Text(
                                                    text = stringResource(R.string.server_badge_on),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        } else null,
                                        selected = false,
                                        onClick = {
                                            if (!isDrawerEditMode) {
                                                scope.launch { drawerState.close() }
                                                viewModel.openServer()
                                            }
                                        }
                                    )

                                    NavigationDrawerItem(
                                        icon = {
                                            Icon(
                                                Icons.Default.Settings,
                                                contentDescription = null
                                            )
                                        },
                                        label = { Text(stringResource(R.string.action_settings)) },
                                        selected = false,
                                        onClick = {
                                            if (!isDrawerEditMode) {
                                                scope.launch { drawerState.close() }
                                                viewModel.openSettings()
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                snackbarHost = {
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
                },
                topBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shadowElevation = 2.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .heightIn(min = 52.dp)
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (uiState.isMultiSelectMode) {
                                    IconButton(onClick = { viewModel.exitMultiSelect() }) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_cancel)
                                        )
                                    }
                                    Text(
                                        text = stringResource(
                                            R.string.msg_selected_count,
                                            activePaneState.selectedUris.size
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                } else {
                                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                        Icon(
                                            Icons.Default.Menu,
                                            contentDescription = stringResource(R.string.cd_open_drawer)
                                        )
                                    }
                                    Column(
                                        modifier = Modifier

                                            .weight(1f)
                                            .animateContentSize(
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            )
                                            .combinedClickable(
                                                onClick = openGoToPathDialog,
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    val cm =
                                                        context.getSystemService(ClipboardManager::class.java)
                                                    cm?.setPrimaryClip(
                                                        ClipData.newPlainText(
                                                            "path",
                                                            activePaneState.uri.displayPath()
                                                        )
                                                    )
                                                    viewModel.emitStringMessage(R.string.msg_path_copied)
                                                }
                                            )
                                            .pointerInput(activePathScrollState) {
                                                val targetScroll =
                                                    activePathScrollState ?: return@pointerInput
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val event = awaitPointerEvent()
                                                        if (event.type == PointerEventType.Scroll) {
                                                            val delta =
                                                                event.changes.firstOrNull()?.scrollDelta
                                                            if (delta != null) {
                                                                val offset =
                                                                    if (delta.x != 0f) delta.x else delta.y
                                                                if (offset != 0f) {
                                                                    scope.launch {
                                                                        targetScroll.scrollBy(
                                                                            offset * 48f
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                    ) {
                                        val pathScrollState = rememberScrollState()
                                        val currentPath = activePaneState.uri.displayPath()
                                        val pathDiffHolder = remember { PathDiffHolder(currentPath) }
                                        pathDiffHolder.update(currentPath)
                                        val pathDiff = pathDiffHolder.state

                                        LaunchedEffect(currentPath) {
                                            withFrameNanos { }
                                            pathScrollState.animateScrollTo(pathScrollState.maxValue)
                                        }

                                        Row(
                                            modifier = Modifier.horizontalScroll(pathScrollState),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (pathDiff.commonPrefix.isNotEmpty()) {
                                                Text(
                                                    text = pathDiff.commonPrefix,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            AnimatedContent(
                                                targetState = pathDiff,
                                                contentKey = { it.fullPath },
                                                transitionSpec = {
                                                    (fadeIn(animationSpec = tween(durationMillis = 180)) togetherWith
                                                            fadeOut(animationSpec = tween(durationMillis = 140)))
                                                        .using(SizeTransform(clip = false))
                                                },
                                                label = "cwd_diff_fade"
                                            ) { slotState ->
                                                val segmentText = if (slotState.fullPath == pathDiff.fullPath) {
                                                    pathDiff.newSuffix
                                                } else {
                                                    pathDiff.oldSuffix
                                                }
                                                if (segmentText.isNotEmpty()) {
                                                    Text(
                                                        text = segmentText,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                        }

                                        val statsText = activePaneState.diskUsage?.let { disk ->
                                            stringResource(
                                                R.string.topbar_stats_with_disk,
                                                activePaneState.folderCount,
                                                activePaneState.fileCount,
                                                ByteSizeFormatter.format(disk.usedBytes),
                                                ByteSizeFormatter.format(disk.totalBytes),
                                                disk.usedPercent
                                            )
                                        } ?: stringResource(
                                            R.string.topbar_stats_no_disk,
                                            activePaneState.folderCount,
                                            activePaneState.fileCount
                                        )
                                        AnimatedContent(
                                            targetState = statsText,
                                            transitionSpec = {
                                                fadeIn(animationSpec = tween(durationMillis = 160)) togetherWith
                                                        fadeOut(animationSpec = tween(durationMillis = 120))
                                            },
                                            label = "cwd_stats_fade"
                                        ) { animatedStats ->
                                            Row(
                                                modifier = Modifier.horizontalScroll(statsScrollState),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = animatedStats,
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                Box {
                                    IconButton(onClick = { topMenuExpanded = true }) {
                                        Icon(
                                            Icons.Default.MoreVert,
                                            contentDescription = stringResource(R.string.cd_topbar_menu)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = topMenuExpanded,
                                        onDismissRequest = { topMenuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.Refresh,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_refresh)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.refreshAll(showSpinner = true)
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.Search,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_search)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.openSearch()
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.SelectAll,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_select_all)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.selectAllAndEnterMultiSelect()
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.FilterList,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_filter)) },
                                            trailingIcon = if (uiState.isFilterVisible) {
                                                {
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = null
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.toggleFilter()
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.Sort,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_sort)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.openDialog(FileDialogState.Sort)
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.Visibility,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_hidden_files)) },
                                            trailingIcon = if (uiState.showHidden) {
                                                {
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = null
                                                    )
                                                }
                                            } else null,
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.toggleShowHidden()
                                            }
                                        )
                                        if (viewModel.vfsManager.supportsSymlinks(activePaneState.uri)) {
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.Link,
                                                        contentDescription = null
                                                    )
                                                },
                                                text = { Text(stringResource(R.string.action_create_symlink)) },
                                                onClick = {
                                                    topMenuExpanded = false
                                                    viewModel.openDialog(
                                                        FileDialogState.CreateSymlink(
                                                            pane = uiState.activePane
                                                        )
                                                    )
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.BookmarkAdd,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_add_bookmark)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.bookmarkCurrentDirectory()
                                            }
                                        )
                                        if (activePaneState.uri.scheme == VfsUri.SCHEME_ARCHIVE) {
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.Unarchive,
                                                        contentDescription = null
                                                    )
                                                },
                                                text = { Text(stringResource(R.string.action_extract_archive)) },
                                                onClick = {
                                                    topMenuExpanded = false
                                                    viewModel.openExtractArchiveDialog(uiState.activePane)
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.Home,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_set_home)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.setCurrentAsHome()
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Default.SwapHoriz,
                                                    contentDescription = null
                                                )
                                            },
                                            text = { Text(stringResource(R.string.action_swap_windows)) },
                                            onClick = {
                                                topMenuExpanded = false
                                                viewModel.swapPanes()
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = uiState.isFilterVisible) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                OutlinedTextField(
                                    value = uiState.filterQuery,
                                    onValueChange = { viewModel.updateFilterQuery(it) },
                                    placeholder = { Text(stringResource(R.string.filter_placeholder)) },
                                    singleLine = true,
                                    trailingIcon = {
                                        IconButton(onClick = { viewModel.toggleFilter() }) {
                                            Icon(
                                                Icons.Default.Close,
                                                contentDescription = stringResource(R.string.action_cancel)
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                        .focusRequester(filterFocusRequester)
                                )
                            }
                        }

                        val hiddenTask = activeTask?.takeIf { it.isHidden }
                        if (hiddenTask != null) {
                            BackgroundTaskBanner(
                                task = hiddenTask,
                                onExpand = { viewModel.showTaskDialog() },
                                onCancel = { viewModel.cancelCurrentTask() }
                            )
                        }
                    }
                },
                bottomBar = {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        tonalElevation = 3.dp,
                        modifier = Modifier
                            .onGloballyPositioned { bottomBarTopInRootPx = it.positionInRoot().y }
                            .pointerInput(viewConfiguration.touchSlop, quickSheetFlingVelocityPx) {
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
                                        (bottomBarTopInRootPx - rootTopInRootPx) + down.position.y
                                    velocityTracker.addPosition(
                                        down.uptimeMillis,
                                        Offset(down.position.x, downFingerYInRoot)
                                    )
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: break
                                        val fingerYInRoot =
                                            (bottomBarTopInRootPx - rootTopInRootPx) + change.position.y
                                        velocityTracker.addPosition(
                                            change.uptimeMillis,
                                            Offset(change.position.x, fingerYInRoot)
                                        )
                                        if (!change.pressed) {
                                            if (dragging) {
                                                isDraggingQuickSheet = false
                                                lastDragFingerYInRootPx = null
                                                val velocityY =
                                                    velocityTracker.calculateVelocity().y
                                                val shouldOpen =
                                                    velocityY < -quickSheetFlingVelocityPx ||
                                                            (velocityY <= quickSheetFlingVelocityPx &&
                                                                    quickSheetOffsetY.value < quickSheetHeightPx * 0.78f)
                                                if (shouldOpen) {
                                                    if (!uiState.showQuickSheet) {
                                                        viewModel.openQuickSheet()
                                                    }
                                                    scope.launch {
                                                        quickSheetOffsetY.animateTo(
                                                            targetValue = 0f,
                                                            animationSpec = spring(
                                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                                stiffness = Spring.StiffnessMediumLow
                                                            )
                                                        )
                                                    }
                                                } else {
                                                    scope.launch {
                                                        quickSheetOffsetY.animateTo(
                                                            targetValue = quickSheetHeightPx,
                                                            animationSpec = spring(
                                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                                stiffness = Spring.StiffnessMediumLow
                                                            )
                                                        )
                                                        if (uiState.showQuickSheet) {
                                                            viewModel.dismissQuickSheet()
                                                        }
                                                    }
                                                }
                                            }
                                            break
                                        }
                                        val dx = change.position.x - startPos.x
                                        val dy = change.position.y - startPos.y
                                        if (!dragging) {
                                            if (dy < -viewConfiguration.touchSlop && abs(dy) > abs(
                                                    dx
                                                ) * 1.25f
                                            ) {
                                                dragging = true
                                                isDraggingQuickSheet = true
                                                lastDragFingerYInRootPx = fingerYInRoot
                                                change.consume()
                                                val nextOffset = computeOffsetForFinger(
                                                    fingerYInRoot,
                                                    quickSheetHeightPx
                                                )
                                                scope.launch {
                                                    quickSheetOffsetY.snapTo(nextOffset)
                                                }
                                            }
                                        } else {
                                            lastDragFingerYInRootPx = fingerYInRoot
                                            change.consume()
                                            val nextOffset = computeOffsetForFinger(
                                                fingerYInRoot,
                                                quickSheetHeightPx
                                            )
                                            scope.launch {
                                                quickSheetOffsetY.snapTo(nextOffset)
                                            }
                                        }
                                    }
                                }
                            }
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
                                if (uiState.isMultiSelectMode) {
                                    val selected = viewModel.selectedNodesInActivePane()
                                    val directionIcon = if (uiState.activePane == PaneSide.LEFT) {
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
                                    ) { viewModel.copyToOppositePane(uiState.activePane, selected) }
                                    BottomActionItem(
                                        icon = Icons.AutoMirrored.Filled.DriveFileMove,
                                        badgeIcon = directionIcon,
                                        contentDescription = stringResource(R.string.action_move)
                                    ) { viewModel.moveToOppositePane(uiState.activePane, selected) }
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
                                        contentDescription = stringResource(R.string.action_delete)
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
                                    val oppositePaneUri =
                                        uiState.paneState(uiState.activePane.opposite()).uri
                                    val syncDirectionIcon =
                                        if (uiState.activePane == PaneSide.LEFT) {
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

        if (isQuickSheetMounted) {
            HistoryBookmarksBottomSheet(
                offsetY = quickSheetOffsetY,
                sheetHeightPx = quickSheetHeightPx,
                flingVelocityPx = quickSheetFlingVelocityPx,
                onSheetHeightChanged = { newHeight ->
                    if (newHeight > 0f && abs(newHeight - quickSheetHeightPx) > 0.5f) {
                        val visibleHeight = (quickSheetHeightPx - quickSheetOffsetY.value)
                            .coerceIn(0f, quickSheetHeightPx)
                        val wasClosed = !uiState.showQuickSheet &&
                                !isDraggingQuickSheet &&
                                visibleHeight <= 0.5f
                        quickSheetHeightPx = newHeight
                        val fingerY = lastDragFingerYInRootPx
                        if (wasClosed) {
                            scope.launch { quickSheetOffsetY.snapTo(newHeight) }
                        } else if (isDraggingQuickSheet && fingerY != null) {
                            val adjustedOffset = computeOffsetForFinger(fingerY, newHeight)
                            scope.launch { quickSheetOffsetY.snapTo(adjustedOffset) }
                        } else if (isDraggingQuickSheet) {
                            val adjustedOffset = (newHeight - visibleHeight).coerceIn(0f, newHeight)
                            scope.launch { quickSheetOffsetY.snapTo(adjustedOffset) }
                        }
                    }
                },
                onDragStateChanged = { isDraggingQuickSheet = it },
                initialTab = uiState.quickSheetInitialTab,
                preselectedBookmarkUri = uiState.quickSheetPreselectedBookmark,
                history = uiState.navigationHistory,
                bookmarks = uiState.bookmarks,
                onTabChanged = { viewModel.setQuickSheetTab(it) },
                onDismiss = dismissQuickSheetAnimated,
                onNavigateHistory = { uri -> viewModel.navigate(uiState.activePane, uri) },
                onRemoveHistoryItem = { uri -> viewModel.removeNavigationHistoryItem(uri) },
                onClearHistory = { viewModel.clearNavigationHistory() },
                onOpenBookmark = { bookmark -> viewModel.openBookmark(bookmark) },
                onDeleteBookmarks = { uris -> viewModel.removeBookmarks(uris) },
                onReorderBookmarks = { reordered -> viewModel.reorderBookmarks(reordered) }
            )
        }

        if (uiState.showSettings) {
            PredictiveBackContainer(onBack = { viewModel.closeSettings() }) {
                SettingsScreen(
                    selectedMode = uiState.backendMode,
                    availability = uiState.backendAvailability,
                    customSuPath = uiState.customSuPath,
                    leftHomeUri = uiState.leftHomeUri,
                    rightHomeUri = uiState.rightHomeUri,
                    showHidden = uiState.showHidden,
                    vfsManager = viewModel.vfsManager,
                    calculateChecksumRemotely = uiState.calculateChecksumRemotely,
                    autoCheckUpdates = uiState.autoCheckUpdates,
                    isCheckingUpdate = uiState.isCheckingUpdate,
                    autoBackupOnSave = uiState.autoBackupOnSave,
                    autoBackupOnRemote = uiState.autoBackupOnRemote,
                    backButtonBehavior = uiState.backButtonBehavior,
                    storageRoots = directoryPickerRoots,
                    onSelectMode = { viewModel.selectBackendMode(it) },
                    onSetCustomSuPath = { viewModel.setCustomSuPath(it) },
                    onSetHomeUri = { side, uri -> viewModel.setHomeUri(side, uri) },
                    onToggleRemoteChecksum = { viewModel.setCalculateChecksumRemotely(it) },
                    onToggleAutoCheckUpdates = { viewModel.setAutoCheckUpdates(it) },
                    onToggleAutoBackupOnSave = { viewModel.setAutoBackupOnSave(it) },
                    onToggleAutoBackupOnRemote = { viewModel.setAutoBackupOnRemote(it) },
                    onSelectBackButtonBehavior = { viewModel.setBackButtonBehavior(it) },
                    onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                    onBack = { viewModel.closeSettings() }
                )
            }
        }

        if (uiState.showServer) {
            PredictiveBackContainer(onBack = { viewModel.closeServer() }) {
                FileServerScreen(
                    activePaneUri = uiState.activePaneState.uri,
                    vfsManager = viewModel.vfsManager,
                    showHidden = uiState.showHidden,
                    storageRoots = directoryPickerRoots,
                    onMessage = { viewModel.emitMessage(it) },
                    onBack = { viewModel.closeServer() }
                )
            }
        }

        if (uiState.showSearch) {
            PredictiveBackContainer(
                enabled = uiState.activeViewer == null &&
                        !editorState.isVisible &&
                        uiState.dialog == FileDialogState.None,
                onBack = { viewModel.closeSearch() }
            ) {
                SearchScreen(
                    rootUri = uiState.activePaneState.uri,
                    includeHidden = uiState.showHidden,
                    history = uiState.searchHistory,
                    progress = uiState.searchProgress,
                    openerRegistry = viewModel.fileOpenerRegistry,
                    thumbnailLoader = viewModel.thumbnailLoader,
                    onStartSearch = { viewModel.startSearch(it) },
                    onStopSearch = { viewModel.stopSearch() },
                    onRemoveHistoryItem = { viewModel.removeSearchHistoryItem(it) },
                    onClearHistory = { viewModel.clearSearchHistory() },
                    onOpenHit = { viewModel.openSearchHit(it) },
                    onLocateHit = { viewModel.locateSearchHit(it) },
                    onBack = { viewModel.closeSearch() }
                )
            }
        }

        if (editorState.isVisible) {
            dev.cubewhy.freefilemanager.editor.TextEditorScreen(
                session = viewModel.textEditorSession,
                vfsManager = viewModel.vfsManager,
                openerRegistry = viewModel.fileOpenerRegistry,
                showHidden = uiState.showHidden,
                fallbackSaveDir = uiState.activePaneState.uri
            )
        }

        val activeViewer = uiState.activeViewer
        if (activeViewer != null) {
            PredictiveBackContainer(
                containerColor = if (activeViewer.opener.transparentContainer) {
                    Color.Transparent
                } else {
                    MaterialTheme.colorScheme.background
                },
                onBack = { viewModel.closeViewer() }
            ) {
                activeViewer.opener.Content(
                    node = activeViewer.node,
                    siblings = activeViewer.siblings,
                    vfsManager = viewModel.vfsManager,
                    onClose = { viewModel.closeViewer() },
                    onMessage = { viewModel.emitMessage(it) }
                )
            }
        }
    }

    val visibleSshAuth = sshAuthSession?.takeIf { it.isVisible }
    val archivePasswordPrompt = pendingArchivePassword
    val conflict = pendingConflict
    if (archivePasswordPrompt != null) {
        ArchivePasswordDialog(
            prompt = archivePasswordPrompt,
            onSubmit = { viewModel.submitArchivePassword(it) },
            onCancel = { viewModel.cancelArchivePassword() }
        )
    } else if (conflict != null) {
        FileConflictDialog(
            prompt = conflict,
            onDecision = { viewModel.submitConflictDecision(it) },
            onCancelTask = { viewModel.cancelCurrentTask() }
        )
    } else if (visibleSshAuth == null) {
        val visibleTask = activeTask?.takeIf { !it.isHidden }
        if (visibleTask != null) {
            TaskProgressDialog(
                task = visibleTask,
                onHide = { viewModel.hideTaskDialog() },
                onCancel = { viewModel.cancelCurrentTask() }
            )
        }
    }

    uiState.contextSheet?.let { sheet ->
        val isBookmarked = uiState.bookmarks.any { it.uri == sheet.node.uri }
        val oppositePane = sheet.pane.opposite()
        val oppositeSupportsSymlink =
            viewModel.vfsManager.supportsSymlinks(uiState.paneState(oppositePane).uri)
        val currentSupportsSymlink =
            viewModel.vfsManager.supportsSymlinks(uiState.paneState(sheet.pane).uri)
        val canCreateSymlink = sheet.node.uri.scheme == VfsUri.SCHEME_LOCAL &&
                (oppositeSupportsSymlink || currentSupportsSymlink)
        val dialogPane = if (oppositeSupportsSymlink) oppositePane else sheet.pane

        FileContextBottomSheet(
            pane = sheet.pane,
            node = sheet.node,
            canChangePermissions = viewModel.vfsManager.supportsChmod(sheet.node.uri),
            canCreateSymlink = canCreateSymlink,
            isBookmarked = isBookmarked,
            onDismiss = { viewModel.dismissContextSheet() },
            onCopy = { viewModel.copyToOppositePane(sheet.pane, listOf(sheet.node)) },
            onMove = { viewModel.moveToOppositePane(sheet.pane, listOf(sheet.node)) },
            onRename = {
                viewModel.openDialog(FileDialogState.Rename(sheet.pane, sheet.node))
            },
            onDelete = {
                viewModel.openDialog(FileDialogState.DeleteConfirm(sheet.pane, listOf(sheet.node)))
            },
            onMultiSelect = { viewModel.enterMultiSelect(sheet.pane, sheet.node.uri) },
            onOpenWith = {
                viewModel.openDialog(FileDialogState.OpenWith(sheet.pane, sheet.node))
            },
            onCompress = {
                viewModel.openDialog(FileDialogState.Compress(sheet.pane, listOf(sheet.node)))
            },
            onPermissions = {
                viewModel.openDialog(FileDialogState.Chmod(sheet.node))
            },
            onToggleBookmark = {
                viewModel.dismissContextSheet()
                viewModel.toggleBookmark(sheet.node)
            },
            onShare = { viewModel.shareNode(sheet.node) },
            onChecksum = {
                viewModel.openDialog(FileDialogState.Checksum(sheet.node))
            },
            onGoToTarget = { viewModel.navigateToSymlinkTarget(sheet.pane, sheet.node) },
            onCreateSymlink = {
                viewModel.createSymlinkToOppositePane(sheet.pane, sheet.node)
            },
            onCreateSymlinkCustom = {
                viewModel.openDialog(
                    FileDialogState.CreateSymlink(
                        pane = dialogPane,
                        initialTargetPath = sheet.node.uri.path,
                        initialLinkName = sheet.node.name
                    )
                )
            }
        )
    }

    val resources = LocalResources.current

    when (val dialog = uiState.dialog) {
        FileDialogState.None -> Unit
        is FileDialogState.Create -> CreateEntryDialog(
            existingEntries = uiState.paneState(dialog.pane).entries,
            onValidatePath = { input -> viewModel.validateCreatePath(dialog.pane, input) },
            onDismiss = { viewModel.dismissDialog() },
            onCreate = { name, isDir -> viewModel.createEntry(dialog.pane, name, isDir) }
        )

        is FileDialogState.DeleteConfirm -> ConfirmDeleteDialog(
            targets = dialog.targets,
            openerRegistry = viewModel.fileOpenerRegistry,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { viewModel.deleteEntries(dialog.targets) }
        )

        is FileDialogState.OpenWith -> OpenWithDialog(
            node = dialog.node,
            openers = viewModel.fileOpenerRegistry.openWithOpeners(),
            onDismiss = { viewModel.dismissDialog() },
            onSelectOpener = { opener ->
                viewModel.openWithOpener(
                    dialog.pane,
                    dialog.node,
                    opener
                )
            },
            onOpenWithSystem = { viewModel.openWithSystem(dialog.node) }
        )

        is FileDialogState.Rename -> RenameDialog(
            node = dialog.node,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { newName -> viewModel.renameEntry(dialog.pane, dialog.node, newName) }
        )

        is FileDialogState.Compress -> CompressDialog(
            defaultName = if (dialog.targets.size == 1) dialog.targets.first().name else "archive",
            backends = viewModel.archiveRegistry.compressibleBackends(dialog.targets),
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { backend, name, algorithm, password, splitBytes ->
                viewModel.compressEntries(
                    side = dialog.pane,
                    targets = dialog.targets,
                    backend = backend,
                    name = name,
                    algorithm = algorithm,
                    password = password,
                    splitSizeBytes = splitBytes
                )
            }
        )

        is FileDialogState.CreateSymlink -> CreateSymlinkDialog(
            parentDisplayPath = uiState.paneState(dialog.pane).uri.displayPath(),
            initialLinkName = dialog.initialLinkName,
            initialTargetPath = dialog.initialTargetPath,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { linkName, targetPath ->
                viewModel.createSymlink(dialog.pane, linkName, targetPath)
            }
        )

        is FileDialogState.Chmod -> ChmodDialog(
            node = dialog.node,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { mode, recursive -> viewModel.chmodEntry(dialog.node, mode, recursive) }
        )

        is FileDialogState.GoToPath -> GoToPathDialog(
            initialPath = dialog.initialPath,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { input -> viewModel.goToPath(dialog.pane, input) }
        )

        FileDialogState.Sort -> SortDialog(
            current = uiState.sortMode,
            onDismiss = { viewModel.dismissDialog() },
            onSelect = { viewModel.setSortMode(it) }
        )

        is FileDialogState.RemoteStorageEditor -> RemoteStorageDialog(
            initial = dialog.editing,
            registry = viewModel.remoteProtocolRegistry,
            onDismiss = { viewModel.dismissDialog() },
            onTestConnection = { config -> viewModel.testRemoteStorage(config) },
            onSave = { config -> viewModel.saveRemoteStorage(config) },
            onDelete = if (dialog.editing != null) {
                { config -> viewModel.removeRemoteStorage(config) }
            } else {
                null
            }
        )

        is FileDialogState.Checksum -> ChecksumDialog(
            node = dialog.node,
            onCalculate = { algorithm, onProgress ->
                viewModel.calculateChecksum(dialog.node, algorithm, onProgress)
            },
            onDismiss = { viewModel.dismissDialog() },
            onCopied = { algorithm ->
                viewModel.emitMessage(
                    resources.getString(
                        R.string.msg_checksum_copied,
                        algorithm.displayName
                    )
                )
            }
        )

        is FileDialogState.ExtractArchive -> ExtractArchiveDialog(
            initialDestUri = dialog.initialDestUri,
            showHidden = uiState.showHidden,
            vfsManager = viewModel.vfsManager,
            storageRoots = directoryPickerRoots,
            onResolvePath = { input ->
                viewModel.resolvePathInput(input, dialog.initialDestUri)
            },
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { rawPath, pickedUri ->
                viewModel.extractArchive(
                    sourceSide = dialog.pane,
                    archiveRootUri = dialog.archiveRootUri,
                    rawDestination = rawPath,
                    pickedDestinationUri = pickedUri
                )
            }
        )
    }

    if (visibleSshAuth != null) {
        SshAuthDialog(
            state = visibleSshAuth,
            onSubmitChallenge = { viewModel.submitSshAuthChallenge(it) },
            onCancel = { viewModel.cancelSshAuth() }
        )
    }

    uiState.pendingUpdate?.let { update ->
        UpdateAvailableDialog(
            currentVersion = update.currentVersion,
            release = update.release,
            onDismiss = { viewModel.dismissUpdateDialog() },
            onIgnoreVersion = { viewModel.ignoreUpdateVersion(update.release.tagName) },
            onOpenLinkFailed = { viewModel.emitStringMessage(R.string.about_open_link_failed) }
        )
    }
}

@Composable
private fun PartitionUsageBar(usage: DiskUsage) {
    val fraction = (usage.usedPercent / 100.0).toFloat().coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
    ) {
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(
                R.string.drawer_disk_usage,
                ByteSizeFormatter.format(usage.usedBytes),
                ByteSizeFormatter.format(usage.totalBytes)
            ),
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BackgroundTaskBanner(
    task: ActiveTaskState,
    onExpand: () -> Unit,
    onCancel: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onExpand)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (task.isIndeterminate) {
                        "${task.title}: ${task.currentItem}"
                    } else {
                        "${task.title} (${task.progressPercent}%): ${task.currentItem}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(onClick = onCancel, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_cancel),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            if (task.isIndeterminate) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            } else {
                LinearProgressIndicator(
                    progress = { task.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }
        }
    }
}

@Composable
private fun BottomActionItem(
    icon: ImageVector,
    contentDescription: String,
    badgeIcon: ImageVector? = null,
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
        if (badgeIcon != null) {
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

@Composable
private fun DrawerReorderableRow(
    isEditMode: Boolean,
    isDragging: Boolean,
    canReorder: Boolean,
    dragHandleModifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    icon: @Composable () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    trailingAction: (@Composable () -> Unit)? = null
) {
    val shape = RoundedCornerShape(if (isDragging) 14.dp else 28.dp)
    Surface(
        shape = shape,
        color = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            Color.Transparent
        },
        shadowElevation = if (isDragging) 6.dp else 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    if (!isEditMode) {
                        Modifier.combinedClickable(
                            onClick = onClick,
                            onLongClick = onLongClick
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(
                    start = 14.dp,
                    end = if (isEditMode) 6.dp else 12.dp,
                    top = 10.dp,
                    bottom = 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon()
            Spacer(modifier = Modifier.width(12.dp))
            Box(modifier = Modifier.weight(1f)) {
                label()
            }
            if (trailingAction != null) {
                Spacer(modifier = Modifier.width(4.dp))
                trailingAction()
            }
            if (isEditMode) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .then(dragHandleModifier),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DragHandle,
                        contentDescription = stringResource(R.string.cd_drag_to_reorder),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                            .copy(alpha = if (canReorder) 1f else 0.28f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

private data class PathDiffState(
    val fullPath: String,
    val commonPrefix: String,
    val oldSuffix: String,
    val newSuffix: String
)

private class PathDiffHolder(initialPath: String) {
    var state by mutableStateOf(
        PathDiffState(
            fullPath = initialPath,
            commonPrefix = initialPath,
            oldSuffix = "",
            newSuffix = ""
        )
    )
        private set

    fun update(newPath: String) {
        val prevPath = state.fullPath
        if (prevPath == newPath) return
        val (prefix, oldSuffix, newSuffix) = splitPathCommonPrefix(prevPath, newPath)
        state = PathDiffState(
            fullPath = newPath,
            commonPrefix = prefix,
            oldSuffix = oldSuffix,
            newSuffix = newSuffix
        )
    }
}

private fun splitPathCommonPrefix(oldPath: String, newPath: String): Triple<String, String, String> {
    if (oldPath == newPath) {
        return Triple(newPath, "", "")
    }
    val minLen = minOf(oldPath.length, newPath.length)
    var i = 0
    while (i < minLen && oldPath[i] == newPath[i]) {
        i++
    }
    if (i == oldPath.length && (oldPath.endsWith('/') || newPath[i] == '/' || newPath[i] == '!')) {
        return Triple(oldPath, "", newPath.substring(i))
    }
    if (i == newPath.length && (newPath.endsWith('/') || oldPath[i] == '/' || oldPath[i] == '!')) {
        return Triple(newPath, oldPath.substring(i), "")
    }
    val commonRaw = oldPath.substring(0, i)
    val lastSep = maxOf(commonRaw.lastIndexOf('/'), commonRaw.lastIndexOf('!'))
    val splitIndex = if (lastSep >= 0) lastSep + 1 else 0
    return Triple(
        oldPath.substring(0, splitIndex),
        oldPath.substring(splitIndex),
        newPath.substring(splitIndex)
    )
}