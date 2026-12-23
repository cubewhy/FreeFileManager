package dev.cubewhy.freefilemanager.ui.screen

import android.app.Activity
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.editor.TextEditorUiState
import dev.cubewhy.freefilemanager.server.FileServerManager
import dev.cubewhy.freefilemanager.ui.components.rememberLazyListReorderState
import dev.cubewhy.freefilemanager.ui.components.reorderableDragHandle
import dev.cubewhy.freefilemanager.ui.components.reorderableItemVisual
import dev.cubewhy.freefilemanager.ui.state.ExternalStorageEntry
import dev.cubewhy.freefilemanager.ui.state.FileDialogState
import dev.cubewhy.freefilemanager.ui.state.FileManagerUiState
import dev.cubewhy.freefilemanager.ui.state.FileManagerViewModel
import dev.cubewhy.freefilemanager.ui.state.TrashUiState
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.ExternalStorageKind
import dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.launch

@Composable
internal fun FileManagerDrawerContent(
    viewModel: FileManagerViewModel,
    drawerState: DrawerState,
    isEditMode: Boolean,
    onEditModeChange: (Boolean) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val trashState by viewModel.trash.state.collectAsState()
    val storageState by viewModel.storage.state.collectAsState()
    val editorState by viewModel.textEditorSession.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val drawerListState = rememberLazyListState()
    val drawerReorderState = rememberLazyListReorderState(listState = drawerListState)

    var localExternalEntries by rememberSyncedReorderList(
        storageState.orderedExternalStorages,
        drawerReorderState.isDragging
    )
    var localRemoteStorages by rememberSyncedReorderList(
        storageState.remoteStorages,
        drawerReorderState.isDragging
    )
    var localBookmarks by rememberSyncedReorderList(
        uiState.bookmarks,
        drawerReorderState.isDragging
    )

    val hasEditableDrawerItems = localExternalEntries.isNotEmpty() ||
            localRemoteStorages.isNotEmpty() ||
            localBookmarks.isNotEmpty()

    LaunchedEffect(hasEditableDrawerItems) {
        if (!hasEditableDrawerItems && isEditMode) {
            onEditModeChange(false)
        }
    }

    val grantExternalVolumeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let(viewModel.storage::mountExternalStorage)
        }
    }

    val mountExternalLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        treeUri?.let(viewModel.storage::mountExternalStorage)
    }

    val storageRoot = Environment.getExternalStorageDirectory().absolutePath
    val internalUri = remember(storageRoot) { VfsUri.local(storageRoot) }
    val rootUri = remember { VfsUri.local("/") }

    val closeDrawer = { scope.launch { drawerState.close() }; Unit }
    val navigateAndClose: (VfsUri) -> Unit = { uri ->
        viewModel.navigate(uiState.activePane, uri)
        closeDrawer()
    }
    val enterDrawerEditMode = {
        if (!isEditMode) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onEditModeChange(true)
        }
    }

    ModalDrawerSheet(modifier = Modifier.width(280.dp)) {
        Column(modifier = Modifier.fillMaxSize()) {
            DrawerHeader(
                isEditMode = isEditMode,
                hasEditableItems = hasEditableDrawerItems,
                onDoneEditMode = { onEditModeChange(false) },
                onEnterEditMode = { onEditModeChange(true) },
                onMountExternal = { mountExternalLauncher.launch(null) },
                onAddRemote = {
                    closeDrawer()
                    viewModel.openDialog(FileDialogState.RemoteStorageEditor(null))
                }
            )

            HorizontalDivider()

            LazyColumn(
                state = drawerListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                item(key = "fixed_home") {
                    FixedDrawerItem(
                        icon = Icons.Default.Home,
                        isEditMode = isEditMode,
                        onClick = { navigateAndClose(uiState.activeHomeUri) }
                    ) {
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
                    }
                }

                item(key = "fixed_internal") {
                    FixedDrawerItem(
                        icon = Icons.Default.Folder,
                        isEditMode = isEditMode,
                        onClick = { navigateAndClose(internalUri) }
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.bookmark_internal_storage))
                            storageState.partitionUsages[internalUri]?.let { PartitionUsageBar(it) }
                        }
                    }
                }

                item(key = "fixed_root") {
                    FixedDrawerItem(
                        icon = Icons.Default.Folder,
                        isEditMode = isEditMode,
                        onClick = { navigateAndClose(rootUri) }
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.bookmark_root))
                            storageState.partitionUsages[rootUri]?.let { PartitionUsageBar(it) }
                        }
                    }
                }

                if (localExternalEntries.isNotEmpty()) {
                    item(key = "header_external") {
                        DrawerSectionHeader(R.string.drawer_external_storage_section)
                    }

                    items(
                        items = localExternalEntries,
                        key = { "ext:${it.orderKey}" }
                    ) { entry ->
                        val itemKey = "ext:${entry.orderKey}"
                        val isDraggingThis = drawerReorderState.isItemDragging(itemKey)
                        val canReorder = localExternalEntries.size > 1
                        val itemModifier = Modifier
                            .animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = null,
                                placementSpec = if (isDraggingThis) null else spring(
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                            .reorderableItemVisual(drawerReorderState, itemKey)
                        val dragHandleModifier = Modifier.reorderableDragHandle(
                            state = drawerReorderState,
                            itemKey = itemKey,
                            enabled = isEditMode && canReorder,
                            sectionKeys = { localExternalEntries.map { "ext:${it.orderKey}" } },
                            onSwap = { from, to ->
                                localExternalEntries = localExternalEntries.swapped(from, to)
                            },
                            onDragEnd = {
                                viewModel.storage.reorderExternalStorages(localExternalEntries)
                            }
                        )

                        when (entry) {
                            is ExternalStorageEntry.Detected -> {
                                val storage = entry.storage
                                val boundSaf = storageState.mountedStorages.firstOrNull { mount ->
                                    ExternalStorageMonitor.isSafMountForVolumeRoot(storage, mount)
                                }
                                val needsGrant = !storage.canAccessDirectly && boundSaf == null
                                val usage = storageState.partitionUsages[storage.vfsUri]
                                    ?: boundSaf?.let { storageState.partitionUsages[it.rootVfsUri] }

                                DrawerReorderableRow(
                                    modifier = itemModifier,
                                    isEditMode = isEditMode,
                                    isDragging = isDraggingThis,
                                    canReorder = canReorder,
                                    dragHandleModifier = dragHandleModifier,
                                    onClick = {
                                        val grantIntent =
                                            viewModel.storage.openDetectedExternalStorage(storage)
                                        closeDrawer()
                                        grantIntent?.let(grantExternalVolumeLauncher::launch)
                                    },
                                    onLongClick = enterDrawerEditMode,
                                    icon = {
                                        Icon(
                                            imageVector = if (storage.kind == ExternalStorageKind.USB) {
                                                Icons.Default.Usb
                                            } else {
                                                Icons.Default.SdStorage
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    label = {
                                        DrawerTwoLineLabel(
                                            title = storage.label,
                                            subtitle = if (needsGrant) {
                                                stringResource(R.string.drawer_external_needs_grant)
                                            } else {
                                                storage.path
                                            },
                                            subtitleColor = if (needsGrant) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            usage = usage
                                        )
                                    }
                                )
                            }

                            is ExternalStorageEntry.ManualSaf -> {
                                val storage = entry.storage
                                DrawerReorderableRow(
                                    modifier = itemModifier,
                                    isEditMode = isEditMode,
                                    isDragging = isDraggingThis,
                                    canReorder = canReorder,
                                    dragHandleModifier = dragHandleModifier,
                                    onClick = { navigateAndClose(storage.rootVfsUri) },
                                    onLongClick = enterDrawerEditMode,
                                    icon = {
                                        Icon(
                                            Icons.Default.SdStorage,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    label = {
                                        DrawerTwoLineLabel(
                                            title = storage.label,
                                            subtitle = storage.rootVfsUri.displayPath(),
                                            usage = storageState.partitionUsages[storage.rootVfsUri]
                                        )
                                    },
                                    trailingAction = {
                                        SmallDrawerActionButton(
                                            icon = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_unmount),
                                            onClick = { viewModel.storage.unmountExternalStorage(storage) }
                                        )
                                    },
                                    alwaysShowTrailingAction = false
                                )
                            }
                        }
                    }
                }

                if (localRemoteStorages.isNotEmpty()) {
                    item(key = "header_remote") {
                        DrawerSectionHeader(R.string.drawer_remote_storage_section)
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
                            isEditMode = isEditMode,
                            isDragging = isDraggingThis,
                            canReorder = canReorder,
                            dragHandleModifier = Modifier.reorderableDragHandle(
                                state = drawerReorderState,
                                itemKey = itemKey,
                                enabled = isEditMode && canReorder,
                                sectionKeys = { localRemoteStorages.map { "remote:${it.id}" } },
                                onSwap = { from, to ->
                                    localRemoteStorages = localRemoteStorages.swapped(from, to)
                                },
                                onDragEnd = { viewModel.storage.reorderRemoteStorages(localRemoteStorages) }
                            ),
                            onClick = { navigateAndClose(remote.rootVfsUri) },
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
                                DrawerTwoLineLabel(
                                    title = remote.displayName,
                                    subtitle = remote.subtitle
                                )
                            },
                            trailingAction = {
                                SmallDrawerActionButton(
                                    icon = Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.dialog_remote_edit_title),
                                    onClick = {
                                        onEditModeChange(false)
                                        closeDrawer()
                                        viewModel.openDialog(
                                            FileDialogState.RemoteStorageEditor(remote)
                                        )
                                    }
                                )
                            }
                        )
                    }
                }

                if (localBookmarks.isNotEmpty()) {
                    item(key = "header_bookmarks") {
                        DrawerSectionHeader(R.string.bookmarks_custom_section)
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
                            isEditMode = isEditMode,
                            isDragging = isDraggingThis,
                            canReorder = canReorder,
                            dragHandleModifier = Modifier.reorderableDragHandle(
                                state = drawerReorderState,
                                itemKey = itemKey,
                                enabled = isEditMode && canReorder,
                                sectionKeys = { localBookmarks.map { "bm:${it.uri.toUriString()}" } },
                                onSwap = { from, to ->
                                    localBookmarks = localBookmarks.swapped(from, to)
                                },
                                onDragEnd = { viewModel.reorderBookmarks(localBookmarks) }
                            ),
                            onClick = {
                                closeDrawer()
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
                                SmallDrawerActionButton(
                                    icon = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_delete),
                                    onClick = { viewModel.removeBookmark(bookmark) }
                                )
                            },
                            alwaysShowTrailingAction = false
                        )
                    }
                }

                item(key = "footer_actions") {
                    DrawerFooterActions(
                        trashState = trashState,
                        editorState = editorState,
                        isEditMode = isEditMode,
                        onOpenTrash = {
                            closeDrawer()
                            viewModel.trash.open()
                        },
                        onOpenEditor = {
                            closeDrawer()
                            if (editorState.hasOpenBuffers) {
                                viewModel.textEditorSession.resumeEditor()
                            } else {
                                viewModel.textEditorSession.openScratchBuffer(
                                    uiState.activePaneState.uri
                                )
                            }
                        },
                        onOpenServer = {
                            closeDrawer()
                            viewModel.openServer()
                        },
                        onOpenSettings = {
                            closeDrawer()
                            viewModel.openSettings()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> rememberSyncedReorderList(
    source: List<T>,
    isDragging: Boolean
): MutableState<List<T>> {
    val state = remember { mutableStateOf(source) }
    LaunchedEffect(source, isDragging) {
        if (!isDragging) state.value = source
    }
    return state
}

private fun <T> List<T>.swapped(from: Int, to: Int): List<T> =
    toMutableList().apply { add(to, removeAt(from)) }

@Composable
private fun DrawerHeader(
    isEditMode: Boolean,
    hasEditableItems: Boolean,
    onDoneEditMode: () -> Unit,
    onEnterEditMode: () -> Unit,
    onMountExternal: () -> Unit,
    onAddRemote: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isEditMode) {
            Text(
                text = stringResource(R.string.drawer_edit_mode_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDoneEditMode) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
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
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.cd_drawer_menu)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Usb, contentDescription = null) },
                        text = { Text(stringResource(R.string.action_mount_external)) },
                        onClick = {
                            menuExpanded = false
                            onMountExternal()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.CloudQueue, contentDescription = null) },
                        text = { Text(stringResource(R.string.action_add_remote_storage)) },
                        onClick = {
                            menuExpanded = false
                            onAddRemote()
                        }
                    )
                    if (hasEditableItems) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null) },
                            text = { Text(stringResource(R.string.action_edit_order)) },
                            onClick = {
                                menuExpanded = false
                                onEnterEditMode()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerSectionHeader(@StringRes titleRes: Int) {
    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
    Text(
        text = stringResource(titleRes),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun FixedDrawerItem(
    icon: ImageVector,
    isEditMode: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit
) {
    Box(modifier = Modifier.alpha(if (isEditMode) 0.45f else 1f)) {
        NavigationDrawerItem(
            icon = { Icon(icon, contentDescription = null) },
            label = label,
            selected = false,
            onClick = { if (!isEditMode) onClick() }
        )
    }
}

@Composable
private fun DrawerTwoLineLabel(
    title: String,
    subtitle: String,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    usage: DiskUsage? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            fontSize = 10.sp,
            color = subtitleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        usage?.let { PartitionUsageBar(usage = it) }
    }
}

@Composable
private fun SmallDrawerActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(28.dp)) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun DrawerFooterActions(
    trashState: TrashUiState,
    editorState: TextEditorUiState,
    isEditMode: Boolean,
    onOpenTrash: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenServer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val serverState by FileServerManager.state.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isEditMode) 0.45f else 1f)
    ) {
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        if (trashState.enabled) {
            NavigationDrawerItem(
                icon = {
                    Icon(
                        if (trashState.entries.isNotEmpty()) Icons.Default.Delete else Icons.Default.DeleteOutline,
                        contentDescription = null
                    )
                },
                label = { Text(stringResource(R.string.trash_title)) },
                badge = if (trashState.entries.isNotEmpty()) {
                    {
                        Text(
                            text = trashState.entries.size.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else null,
                selected = false,
                onClick = { if (!isEditMode) onOpenTrash() }
            )
        }

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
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
                    val hasDirty = editorState.buffers.any { it.isModified }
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
            } else null,
            selected = false,
            onClick = { if (!isEditMode) onOpenEditor() }
        )

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.CloudQueue, contentDescription = null) },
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
            onClick = { if (!isEditMode) onOpenServer() }
        )

        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
            label = { Text(stringResource(R.string.action_settings)) },
            selected = false,
            onClick = { if (!isEditMode) onOpenSettings() }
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
    trailingAction: (@Composable () -> Unit)? = null,
    alwaysShowTrailingAction: Boolean = true,
) {
    val shape = RoundedCornerShape(if (isDragging) 14.dp else 28.dp)
    Surface(
        shape = shape,
        color = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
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
                        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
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
            if (trailingAction != null && (isEditMode || alwaysShowTrailingAction)) {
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