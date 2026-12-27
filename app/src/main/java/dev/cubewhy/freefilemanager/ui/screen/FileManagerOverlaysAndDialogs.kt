package dev.cubewhy.freefilemanager.ui.screen

import android.os.Environment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.editor.SaveAsScreen
import dev.cubewhy.freefilemanager.editor.TextEditorScreen
import dev.cubewhy.freefilemanager.server.FileServerScreen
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
import dev.cubewhy.freefilemanager.ui.components.GoToPathDialog
import dev.cubewhy.freefilemanager.ui.components.MultiFileContextBottomSheet
import dev.cubewhy.freefilemanager.ui.components.OpenWithDialog
import dev.cubewhy.freefilemanager.ui.components.PredictiveBackContainer
import dev.cubewhy.freefilemanager.ui.components.RemoteStorageDialog
import dev.cubewhy.freefilemanager.ui.components.RenameDialog
import dev.cubewhy.freefilemanager.ui.components.SortDialog
import dev.cubewhy.freefilemanager.ui.components.SshAuthDialog
import dev.cubewhy.freefilemanager.ui.components.TaskProgressDialog
import dev.cubewhy.freefilemanager.ui.components.UpdateAvailableDialog
import dev.cubewhy.freefilemanager.ui.state.ContextSheetTarget
import dev.cubewhy.freefilemanager.ui.state.ExternalStorageEntry
import dev.cubewhy.freefilemanager.ui.state.FileDialogState
import dev.cubewhy.freefilemanager.ui.state.FileManagerViewModel
import dev.cubewhy.freefilemanager.ui.state.WorkspaceLayoutMode
import dev.cubewhy.freefilemanager.vfs.ExternalStorageKind
import dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.ui.components.CompareChecksumDialog
import dev.cubewhy.freefilemanager.ui.components.BatchRenameDialog

@Composable
internal fun rememberDirectoryPickerRoots(
    viewModel: FileManagerViewModel
): List<DirectoryPickerRoot> {
    val storageState by viewModel.storage.state.collectAsState()
    val storageRoot = Environment.getExternalStorageDirectory().absolutePath
    val internalUri = remember(storageRoot) { VfsUri.local(storageRoot) }
    val rootUri = remember { VfsUri.local("/") }
    val internalLabel = stringResource(R.string.bookmark_internal_storage)
    val rootLabel = stringResource(R.string.bookmark_root)
    val orderedExternalStorages = storageState.orderedExternalStorages

    return remember(
        internalUri,
        rootUri,
        internalLabel,
        rootLabel,
        orderedExternalStorages,
        storageState.mountedStorages,
        storageState.remoteStorages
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
                        val boundSaf = storageState.mountedStorages.firstOrNull { mount ->
                            ExternalStorageMonitor.isSafMountForVolumeRoot(storage, mount)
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
                                    icon = if (storage.kind == ExternalStorageKind.USB) {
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
            storageState.remoteStorages.forEach { remote ->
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
}

@Composable
internal fun FileManagerOverlays(
    viewModel: FileManagerViewModel,
    directoryPickerRoots: List<DirectoryPickerRoot>
) {
    val uiState by viewModel.uiState.collectAsState()
    val trashState by viewModel.trash.state.collectAsState()
    val searchState by viewModel.search.state.collectAsState()
    val editorState by viewModel.textEditorSession.state.collectAsState()
    val knownSshHosts by viewModel.sshKnownHosts.collectAsState()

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
                remoteSearchEnabled = uiState.remoteSearchEnabled,
                multithreadedCompression = uiState.multithreadedCompression,
                compressionThreads = uiState.compressionThreads,
                maxCompressionThreads = uiState.maxCompressionThreads,
                knownSshHosts = knownSshHosts,
                layoutMode = uiState.layoutMode,
                rememberLastPaths = uiState.rememberLastPaths,
                showLongPressHints = uiState.showLongPressHints,
                trashEnabled = trashState.enabled,
                editorThemeSettings = uiState.editorThemeSettings,

                onRemoveKnownSshHost = { viewModel.removeKnownSshHost(it) },
                onClearKnownSshHosts = { viewModel.clearKnownSshHosts() },
                onMessage = { viewModel.emitMessage(it) },
                onSelectMode = { viewModel.selectBackendMode(it) },
                onSetCustomSuPath = { viewModel.setCustomSuPath(it) },
                onSetHomeUri = { side, uri -> viewModel.setHomeUri(side, uri) },
                onToggleRemoteChecksum = { viewModel.setCalculateChecksumRemotely(it) },
                onToggleAutoCheckUpdates = { viewModel.setAutoCheckUpdates(it) },
                onToggleAutoBackupOnSave = { viewModel.setAutoBackupOnSave(it) },
                onToggleAutoBackupOnRemote = { viewModel.setAutoBackupOnRemote(it) },
                onToggleRemoteSearch = { viewModel.setRemoteSearchEnabled(it) },
                onToggleMultithreadedCompression = { viewModel.setMultithreadedCompression(it) },
                onToggleTrash = { viewModel.trash.setEnabled(it) },
                onSetCompressionThreads = { viewModel.setCompressionThreads(it) },
                onSelectBackButtonBehavior = { viewModel.setBackButtonBehavior(it) },
                onSelectLayoutMode = { viewModel.setWorkspaceLayoutMode(it) },
                onToggleRememberLastPaths = { viewModel.setRememberLastPaths(it) },
                onToggleShowLongPressHints = { viewModel.setShowLongPressHints(it) },
                onSetEditorThemeMode = { viewModel.setEditorThemeMode(it) },
                onSetEditorLightTheme = { viewModel.setEditorLightTheme(it) },
                onSetEditorDarkTheme = { viewModel.setEditorDarkTheme(it) },
                onSetEditorFixedTheme = { viewModel.setEditorFixedTheme(it) },
                onSetEditorFollowAppBackground = { viewModel.setEditorFollowAppBackground(it) },
                onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                onBack = { viewModel.closeSettings() }
            )
        }
    }

    if (trashState.isVisible) {
        PredictiveBackContainer(onBack = { viewModel.trash.close() }) {
            TrashScreen(
                entries = trashState.entries,
                isLoading = trashState.isLoading,
                openerRegistry = viewModel.fileOpenerRegistry,
                thumbnailLoader = viewModel.thumbnailLoader,
                onRefresh = { viewModel.trash.refresh() },
                onRestore = { viewModel.trash.restore(it) },
                onDeletePermanently = { viewModel.trash.deletePermanently(it) },
                onEmptyTrash = { viewModel.trash.deletePermanently(it) },
                onBack = { viewModel.trash.close() }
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

    if (searchState.isVisible) {
        PredictiveBackContainer(
            enabled = uiState.activeViewer == null &&
                    uiState.activeDiffViewer == null &&
                    !editorState.isVisible &&
                    uiState.dialog == FileDialogState.None,
            onBack = { viewModel.search.close() }
        ) {
            SearchScreen(
                rootUri = uiState.activePaneState.uri,
                includeHidden = uiState.showHidden,
                history = searchState.history,
                progress = searchState.progress,
                openerRegistry = viewModel.fileOpenerRegistry,
                thumbnailLoader = viewModel.thumbnailLoader,
                onStartSearch = { viewModel.search.start(it) },
                onStopSearch = { viewModel.search.stop() },
                onRemoveHistoryItem = { viewModel.search.removeHistoryItem(it) },
                onClearHistory = { viewModel.search.clearHistory() },
                onOpenHit = { viewModel.search.openHit(it) },
                onLocateHit = { viewModel.search.locateHit(it) },
                onBack = { viewModel.search.close() }
            )
        }
    }

    if (editorState.isVisible) {
        TextEditorScreen(
            session = viewModel.textEditorSession,
            themeSettings = uiState.editorThemeSettings,
            vfsManager = viewModel.vfsManager,
            openerRegistry = viewModel.fileOpenerRegistry,
            thumbnailLoader = viewModel.thumbnailLoader,
            showHidden = uiState.showHidden,
            fallbackSaveDir = uiState.activePaneState.uri,
            storageRoots = directoryPickerRoots,
            initialSortMode = uiState.sortMode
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
    val activeDiffViewer = uiState.activeDiffViewer
    if (activeDiffViewer != null) {
        PredictiveBackContainer(
            containerColor = MaterialTheme.colorScheme.background,
            onBack = { viewModel.closeDiffViewer() }
        ) {
            DiffViewerScreen(
                first = activeDiffViewer.first,
                second = activeDiffViewer.second,
                vfsManager = viewModel.vfsManager,
                onClose = { viewModel.closeDiffViewer() },
                onMessage = { viewModel.emitMessage(it) }
            )
        }
    }
}

@Composable
internal fun FileManagerContextSheet(viewModel: FileManagerViewModel) {
    val uiState by viewModel.uiState.collectAsState()

    when (val sheet = uiState.contextSheet) {
        null -> Unit
        is ContextSheetTarget.Single -> {
            val isTabbed = uiState.layoutMode == WorkspaceLayoutMode.TABBED
            val isBookmarked = uiState.bookmarks.any { it.uri == sheet.node.uri }
            val oppositePane = sheet.pane.opposite()
            val oppositeUri = uiState.paneState(oppositePane).uri
            val currentUri = uiState.paneState(sheet.pane).uri
            val oppositeSupportsSymlink = !isTabbed &&
                    viewModel.vfsManager.isWritable(oppositeUri) &&
                    viewModel.vfsManager.supportsSymlinks(oppositeUri)
            val currentSupportsSymlink =
                viewModel.vfsManager.isWritable(currentUri) &&
                        viewModel.vfsManager.supportsSymlinks(currentUri)
            val canCreateSymlink = sheet.node.uri.scheme == VfsUri.SCHEME_LOCAL &&
                    (oppositeSupportsSymlink || currentSupportsSymlink)
            val dialogPane = if (oppositeSupportsSymlink) oppositePane else sheet.pane

            FileContextBottomSheet(
                pane = sheet.pane,
                layoutMode = uiState.layoutMode,
                node = sheet.node,
                canChangePermissions = viewModel.vfsManager.supportsChmod(sheet.node.uri),
                canCreateSymlink = canCreateSymlink,
                canCreateSymlinkToOpposite = oppositeSupportsSymlink,
                canOpenInNewTab = isTabbed && viewModel.canOpenInNewTab(sheet.node),
                isBookmarked = isBookmarked,
                folderSize = uiState.folderSizes[sheet.node.uri],
                showLongPressHints = uiState.showLongPressHints,
                showFirstTimeLongPressHint = !uiState.longPressHintShown,
                onLongPressHintShown = { viewModel.markLongPressHintShown() },
                onDismiss = { viewModel.dismissContextSheet() },
                onCopy = { viewModel.fileOps.copyAction(sheet.pane, listOf(sheet.node)) },
                onMove = { viewModel.fileOps.moveAction(sheet.pane, listOf(sheet.node)) },
                onRename = {
                    viewModel.openDialog(FileDialogState.Rename(sheet.pane, sheet.node))
                },
                onDelete = {
                    viewModel.openDialog(FileDialogState.DeleteConfirm(sheet.pane, listOf(sheet.node)))
                },
                onDeletePermanently = if (viewModel.trash.canMoveToTrash(listOf(sheet.node))) {
                    {
                        viewModel.openDialog(
                            FileDialogState.DeleteConfirm(
                                pane = sheet.pane,
                                targets = listOf(sheet.node),
                                forcePermanent = true
                            )
                        )
                    }
                } else null,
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
                onShare = { viewModel.fileOps.shareNode(sheet.node) },
                onChecksum = {
                    viewModel.openDialog(FileDialogState.Checksum(sheet.node))
                },
                onGoToTarget = { viewModel.navigateToSymlinkTarget(sheet.pane, sheet.node) },
                onCreateSymlink = {
                    viewModel.fileOps.createSymlinkToOppositePane(sheet.pane, sheet.node)
                },
                onCreateSymlinkCustom = {
                    viewModel.openDialog(
                        FileDialogState.CreateSymlink(
                            pane = dialogPane,
                            initialTargetPath = sheet.node.uri.path,
                            initialLinkName = sheet.node.name
                        )
                    )
                },
                onOpenInNewTab = { viewModel.openInNewTab(sheet.node) },
                onCalculateFolderSize = if (sheet.node.isDirectory && !sheet.node.isBrokenSymlink) {
                    { viewModel.calculateFolderSize(sheet.node) }
                } else null,
                onCancelFolderSize = { viewModel.cancelFolderSizeCalculation(sheet.node.uri) },
            )
        }

        is ContextSheetTarget.Multi -> {
            MultiFileContextBottomSheet(
                pane = sheet.pane,
                nodes = sheet.nodes,
                layoutMode = uiState.layoutMode,
                showLongPressHints = uiState.showLongPressHints,
                showFirstTimeLongPressHint = !uiState.longPressHintShown,
                onLongPressHintShown = { viewModel.markLongPressHintShown() },
                onDismiss = { viewModel.dismissContextSheet() },
                onCopy = { viewModel.fileOps.copyAction(sheet.pane, sheet.nodes) },
                onMove = { viewModel.fileOps.moveAction(sheet.pane, sheet.nodes) },
                onRename = {
                    viewModel.openDialog(FileDialogState.BatchRename(sheet.pane, sheet.nodes))
                },
                onShare = { viewModel.fileOps.shareNodes(sheet.nodes) },
                onCompress = {
                    viewModel.openDialog(FileDialogState.Compress(sheet.pane, sheet.nodes))
                },
                onDelete = {
                    viewModel.openDialog(FileDialogState.DeleteConfirm(sheet.pane, sheet.nodes))
                },
                onDeletePermanently = if (viewModel.trash.canMoveToTrash(sheet.nodes)) {
                    {
                        viewModel.openDialog(
                            FileDialogState.DeleteConfirm(
                                pane = sheet.pane,
                                targets = sheet.nodes,
                                forcePermanent = true
                            )
                        )
                    }
                } else null
                ,
                onCompareChecksum = if (sheet.nodes.size == 2) {
                    {
                        viewModel.openDialog(
                            FileDialogState.CompareChecksum(sheet.nodes[0], sheet.nodes[1])
                        )
                    }
                } else null,
                onCompareDiff = if (sheet.nodes.size == 2) {
                    {
                        viewModel.dismissContextSheet()
                        viewModel.openDiffViewer(sheet.nodes[0], sheet.nodes[1])
                    }
                } else null
            )
        }
    }
}

@Composable
internal fun FileManagerDialogs(
    viewModel: FileManagerViewModel,
    directoryPickerRoots: List<DirectoryPickerRoot>
) {
    val uiState by viewModel.uiState.collectAsState()
    val activeTask by viewModel.taskState.collectAsState()
    val pendingConflict by viewModel.pendingConflict.collectAsState()
    val pendingArchivePassword by viewModel.pendingArchivePassword.collectAsState()
    val sshAuthSession by viewModel.sshAuthSession.collectAsState()
    val resources = LocalResources.current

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
        val visibleTask = activeTask?.takeIf { it.shouldShowDialog }
        if (visibleTask != null) {
            TaskProgressDialog(
                task = visibleTask,
                onHide = { viewModel.hideTaskDialog() },
                onCancel = { viewModel.cancelCurrentTask() }
            )
        }
    }

    when (val dialog = uiState.dialog) {
        FileDialogState.None -> Unit
        is FileDialogState.Create -> CreateEntryDialog(
            existingEntries = uiState.paneState(dialog.pane).entries,
            onValidatePath = { input -> viewModel.fileOps.validateCreatePath(dialog.pane, input) },
            onDismiss = { viewModel.dismissDialog() },
            onCreate = { name, isDir -> viewModel.fileOps.createEntry(dialog.pane, name, isDir) }
        )

        is FileDialogState.DeleteConfirm -> {
            val useTrash = !dialog.forcePermanent && viewModel.trash.canMoveToTrash(dialog.targets)
            ConfirmDeleteDialog(
                targets = dialog.targets,
                openerRegistry = viewModel.fileOpenerRegistry,
                thumbnailLoader = viewModel.thumbnailLoader,
                useTrash = useTrash,
                onDismiss = { viewModel.dismissDialog() },
                onConfirm = {
                    if (useTrash) {
                        viewModel.trash.moveToTrash(dialog.targets)
                    } else {
                        viewModel.fileOps.deleteEntries(dialog.targets)
                    }
                }
            )
        }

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
            onOpenWithSystem = { viewModel.fileOps.openWithSystem(dialog.node) }
        )

        is FileDialogState.Rename -> RenameDialog(
            node = dialog.node,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { newName -> viewModel.fileOps.renameEntry(dialog.pane, dialog.node, newName) }
        )

        is FileDialogState.BatchRename -> BatchRenameDialog(
            nodes = dialog.targets,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { renames -> viewModel.fileOps.batchRenameEntries(dialog.pane, renames) }
        )

        is FileDialogState.Compress -> CompressDialog(
            defaultName = if (dialog.targets.size == 1) dialog.targets.first().name else "archive",
            backends = viewModel.archiveRegistry.compressibleBackends(dialog.targets),
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { backend, name, algorithm, compressionLevel, password, splitBytes ->
                viewModel.fileOps.compressEntries(
                    side = dialog.pane,
                    targets = dialog.targets,
                    backend = backend,
                    name = name,
                    algorithm = algorithm,
                    compressionLevel = compressionLevel,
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
                viewModel.fileOps.createSymlink(dialog.pane, linkName, targetPath)
            }
        )

        is FileDialogState.Chmod -> ChmodDialog(
            node = dialog.node,
            onDismiss = { viewModel.dismissDialog() },
            onConfirm = { mode, recursive -> viewModel.fileOps.chmodEntry(dialog.node, mode, recursive) }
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
            onTestConnection = { config -> viewModel.storage.testRemoteStorage(config) },
            onSave = { config -> viewModel.storage.saveRemoteStorage(config) },
            onDelete = if (dialog.editing != null) {
                { config -> viewModel.storage.removeRemoteStorage(config) }
            } else {
                null
            }
        )

        is FileDialogState.Checksum -> ChecksumDialog(
            node = dialog.node,
            onCalculate = { algorithm, onProgress ->
                viewModel.fileOps.calculateChecksum(dialog.node, algorithm, onProgress)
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
        is FileDialogState.CompareChecksum -> CompareChecksumDialog(
            first = dialog.first,
            second = dialog.second,
            onCalculate = { node, algorithm, onProgress ->
                viewModel.fileOps.calculateChecksum(node, algorithm, onProgress)
            },
            onDismiss = { viewModel.dismissDialog() }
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
                viewModel.fileOps.extractArchive(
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
            onHostKeyDecision = { viewModel.submitSshHostKeyDecision(it) },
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

    uiState.pendingCopyTo?.let { copyTo ->
        PredictiveBackContainer(onBack = { viewModel.dismissCopyTo() }) {
            SaveAsScreen(
                initialDir = copyTo.initialDir,
                initialFileName = copyTo.initialFileName,
                showHidden = uiState.showHidden,
                vfsManager = viewModel.vfsManager,
                openerRegistry = viewModel.fileOpenerRegistry,
                thumbnailLoader = viewModel.thumbnailLoader,
                storageRoots = directoryPickerRoots,
                initialSortMode = uiState.sortMode,
                title = stringResource(R.string.copy_to_label),
                allowFileNameEdit = copyTo.isSingle,
                footerSummary = if (copyTo.isSingle) {
                    null
                } else {
                    stringResource(R.string.copy_to_multiple_summary, copyTo.sourceNodes.size)
                },
                confirmLabel = stringResource(
                    if (copyTo.isSingle) R.string.editor_action_save else R.string.action_copy
                ),
                onDismiss = { viewModel.dismissCopyTo() },
                onConfirm = { targetDir, fileName ->
                    viewModel.confirmCopyTo(targetDir, fileName)
                }
            )
        }
    }
}