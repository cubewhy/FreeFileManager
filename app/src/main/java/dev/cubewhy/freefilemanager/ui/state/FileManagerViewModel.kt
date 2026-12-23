package dev.cubewhy.freefilemanager.ui.state

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.cubewhy.freefilemanager.FreeFileManagerApp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.ArchiveBackend
import dev.cubewhy.freefilemanager.archive.ArchivePasswordCancelledException
import dev.cubewhy.freefilemanager.archive.ArchivePasswordManager
import dev.cubewhy.freefilemanager.archive.ArchiveUtils
import dev.cubewhy.freefilemanager.archive.CompressionAlgorithm
import dev.cubewhy.freefilemanager.archive.CompressionRequest
import dev.cubewhy.freefilemanager.archive.ExternalArchiveResolver
import dev.cubewhy.freefilemanager.archive.OperationProgress
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.editor.EditorSessionStore
import dev.cubewhy.freefilemanager.editor.EditorThemeMode
import dev.cubewhy.freefilemanager.editor.EditorThemeSettings
import dev.cubewhy.freefilemanager.editor.TextEditorOpener
import dev.cubewhy.freefilemanager.editor.TextEditorSession
import dev.cubewhy.freefilemanager.hex.HexViewerOpener
import dev.cubewhy.freefilemanager.search.SearchHistoryStore
import dev.cubewhy.freefilemanager.search.SearchHit
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.search.VfsSearchEngine
import dev.cubewhy.freefilemanager.server.FileServerManager
import dev.cubewhy.freefilemanager.server.FileServerService
import dev.cubewhy.freefilemanager.task.ActiveTaskState
import dev.cubewhy.freefilemanager.task.ConflictDecision
import dev.cubewhy.freefilemanager.task.ConflictSession
import dev.cubewhy.freefilemanager.task.FileTaskManager
import dev.cubewhy.freefilemanager.ui.components.QuickSheetTab
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import dev.cubewhy.freefilemanager.util.ChecksumCalculator
import dev.cubewhy.freefilemanager.util.ChecksumResult
import dev.cubewhy.freefilemanager.util.SharedUriPathResolver
import dev.cubewhy.freefilemanager.util.SystemFileActions
import dev.cubewhy.freefilemanager.util.UpdateCheckResult
import dev.cubewhy.freefilemanager.util.UpdateChecker
import dev.cubewhy.freefilemanager.util.UriLocateResult
import dev.cubewhy.freefilemanager.vfs.ArchiveVfsProvider
import dev.cubewhy.freefilemanager.vfs.AutoBackupPolicy
import dev.cubewhy.freefilemanager.vfs.Bookmark
import dev.cubewhy.freefilemanager.vfs.CreatePathCheck
import dev.cubewhy.freefilemanager.vfs.DetectedExternalStorage
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
import dev.cubewhy.freefilemanager.vfs.LocalVfsProvider
import dev.cubewhy.freefilemanager.vfs.MountedStorage
import dev.cubewhy.freefilemanager.vfs.SafVfsProvider
import dev.cubewhy.freefilemanager.vfs.TrashEntry
import dev.cubewhy.freefilemanager.vfs.TrashManager
import dev.cubewhy.freefilemanager.vfs.TrashStorageRoot
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.vfs.remote.KnownSshHost
import dev.cubewhy.freefilemanager.vfs.remote.RemoteStorageConfig
import dev.cubewhy.freefilemanager.vfs.remote.RemoteVfsProvider
import dev.cubewhy.freefilemanager.vfs.remote.SshAuthCancelledException
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SshAuthInteractionManager
import dev.cubewhy.freefilemanager.viewer.ApkViewerOpener
import dev.cubewhy.freefilemanager.viewer.ArchiveOpener
import dev.cubewhy.freefilemanager.viewer.AudioPlayerOpener
import dev.cubewhy.freefilemanager.viewer.FileOpener
import dev.cubewhy.freefilemanager.viewer.FileOpenerRegistry
import dev.cubewhy.freefilemanager.viewer.ImageViewerOpener
import dev.cubewhy.freefilemanager.viewer.NavigationOpener
import dev.cubewhy.freefilemanager.viewer.TextEditorFileOpener
import dev.cubewhy.freefilemanager.viewer.ThumbnailLoader
import dev.cubewhy.freefilemanager.viewer.VideoPlayerOpener
import dev.cubewhy.freefilemanager.viewer.ViewerOpener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.regex.PatternSyntaxException

class FileManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val container = FreeFileManagerApp.container(application)
    val backendManager = container.backendManager
    val vfsManager = container.vfsManager
    private val trashManager = TrashManager(vfsManager)
    val archiveRegistry = container.archiveRegistry
    val remoteProtocolRegistry = container.remoteProtocolRegistry
    private val remoteStorageStore = container.remoteStorageStore
    private val sshKnownHostsStore = container.sshKnownHostsStore
    val sshKnownHosts: StateFlow<List<KnownSshHost>> = sshKnownHostsStore.hosts
    private val remoteVfsProvider = container.remoteVfsProvider
    private val mountedStorageStore = container.mountedStorageStore
    val fileOpenerRegistry = FileOpenerRegistry()
    val textEditorSession = TextEditorSession(
        context = application,
        vfsManager = vfsManager,
        scope = viewModelScope,
        onMessage = { emitMessage(it) },
        onFilesChanged = { refreshAll(showSpinner = false) },
        store = EditorSessionStore(application)
    )
    private val externalStorageMonitor = ExternalStorageMonitor(application)

    val thumbnailLoader = ThumbnailLoader(
        context = application,
        vfsManager = vfsManager,
        openerRegistry = fileOpenerRegistry
    )

    private val prefs = FileManagerPrefs(application)

    val taskState: StateFlow<ActiveTaskState?> = FileTaskManager.taskState

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _uiState: MutableStateFlow<FileManagerUiState>
    val uiState: StateFlow<FileManagerUiState>

    private val searchEngine = VfsSearchEngine(vfsManager)
    private val searchHistoryStore = SearchHistoryStore(application)
    private var searchJob: Job? = null

    private val refreshJobs = mutableMapOf<Int, Job>()
    private val refreshTokens = mutableMapOf<Int, Long>()
    private val scrollPositions = mutableMapOf<Int, LinkedHashMap<VfsUri, ScrollPosition>>()
    private var nextTabInstanceId = 2

    init {
        val autoBackupOnSave = prefs.autoBackupOnSave
        val autoBackupOnRemote = prefs.autoBackupOnRemote
        vfsManager.autoBackupPolicy = AutoBackupPolicy(
            enabled = autoBackupOnSave,
            includeRemote = autoBackupOnRemote
        )

        vfsManager.register(LocalVfsProvider(backendManager))
        vfsManager.register(ArchiveVfsProvider(vfsManager, archiveRegistry, application.cacheDir))
        vfsManager.register(SafVfsProvider(application))
        vfsManager.register(remoteVfsProvider)

        FileServerManager.attachVfs(vfsManager)

        fileOpenerRegistry.register(TextEditorOpener)
        fileOpenerRegistry.register(HexViewerOpener)
        fileOpenerRegistry.register(ImageViewerOpener)
        fileOpenerRegistry.register(AudioPlayerOpener)
        fileOpenerRegistry.register(VideoPlayerOpener)
        fileOpenerRegistry.register(ArchiveOpener(archiveRegistry))
        fileOpenerRegistry.register(
            ApkViewerOpener(
                backendManager = backendManager,
                isRootAvailable = { _uiState.value.backendAvailability[BackendMode.ROOT] == true },
                isShizukuAvailable = { _uiState.value.backendAvailability[BackendMode.SHIZUKU] == true },
                onOpenAsArchive = { apkNode ->
                    closeViewer()
                    if (_uiState.value.showSearch) closeSearch()
                    navigate(_uiState.value.activePane, VfsUri.archive(apkNode.uri))
                }
            )
        )

        viewModelScope.launch(Dispatchers.IO) {
            ExternalArchiveResolver.cleanupStaleCache(application.cacheDir)
            SharedUriPathResolver.cleanupTempDir(application.cacheDir)
        }

        val storageRoot = Environment.getExternalStorageDirectory().absolutePath
        val downloadDir = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS
        ).absolutePath
        val savedLeftHome = prefs.loadHomeUri(PaneSide.LEFT, VfsUri.local(storageRoot))
        val savedRightHome = prefs.loadHomeUri(PaneSide.RIGHT, VfsUri.local(downloadDir))

        prefs.initDefaultBookmarks()

        val maxThreads = ArchiveUtils.maxWorkerCount()
        val initialTab = PaneState(uri = savedLeftHome, instanceId = nextTabInstanceId++)

        _uiState = MutableStateFlow(
            FileManagerUiState(
                layoutMode = prefs.workspaceLayoutMode,
                leftPane = PaneState(uri = savedLeftHome, instanceId = 0),
                rightPane = PaneState(uri = savedRightHome, instanceId = 1),
                tabs = listOf(initialTab),
                activeTabId = initialTab.instanceId,
                leftHomeUri = savedLeftHome,
                rightHomeUri = savedRightHome,
                backendMode = backendManager.currentMode,
                bookmarks = prefs.loadBookmarks(),
                editorThemeSettings = prefs.loadEditorThemeSettings(),
                backButtonBehavior = prefs.backButtonBehavior,
                mountedStorages = mountedStorageStore.load(),
                externalStorageOrder = prefs.loadExternalStorageOrder(),
                searchHistory = searchHistoryStore.load(),
                navigationHistory = prefs.loadNavigationHistory(),
                remoteStorages = remoteStorageStore.load(),
                calculateChecksumRemotely = prefs.calculateChecksumRemotely,
                autoCheckUpdates = prefs.autoCheckUpdates,
                customSuPath = backendManager.customSuPath,
                autoBackupOnSave = autoBackupOnSave,
                autoBackupOnRemote = autoBackupOnRemote,
                remoteSearchEnabled = prefs.remoteSearchEnabled,
                multithreadedCompression = prefs.multithreadedCompression,
                maxCompressionThreads = maxThreads,
                compressionThreads = prefs.compressionThreads,
                trashEnabled = prefs.trashEnabled,
                quickSheetInitialTab = prefs.quickSheetTab,
                lastQuickSheetTab = prefs.quickSheetTab
            )
        )
        uiState = _uiState.asStateFlow()

        externalStorageMonitor.startObserving {
            refreshExternalStorages(notifyChanges = true)
        }
        refreshExternalStorages(notifyChanges = false)
        pruneDeadExternalStorages()
        refreshBackendAvailability()
        refreshAll()
        refreshDrawerDiskUsages()

        if (_uiState.value.autoCheckUpdates) {
            checkForUpdates(manual = false)
        }
    }

    // --- Task & Progress Helpers ---

    private fun byteProgressReporter(
        totalBytes: Long,
        totalItems: Int,
        report: (OperationProgress) -> Unit,
        completedItemsProvider: () -> Int
    ): (String, Long) -> Unit {
        var doneBytes = 0L
        return { name, delta ->
            doneBytes += delta
            report(
                OperationProgress(
                    currentItem = name,
                    completedBytes = doneBytes,
                    totalBytes = totalBytes,
                    completedItems = completedItemsProvider(),
                    totalItems = totalItems
                )
            )
        }
    }

    private fun launchFileTask(
        titleRes: Int,
        refreshAllOnFailure: Boolean = true,
        refreshTrashOnFailure: Boolean = false,
        onComplete: () -> Unit,
        block: suspend ((OperationProgress) -> Unit) -> Unit
    ) {
        val app = getApplication<Application>()
        FileTaskManager.launchTask(
            context = app,
            title = app.getString(titleRes),
            onComplete = onComplete,
            onError = { err ->
                if (refreshAllOnFailure) refreshAll(showSpinner = false)
                if (refreshTrashOnFailure) refreshTrash()
                emitMessage(err.message ?: "Error")
            },
            onCancelled = {
                if (refreshAllOnFailure) refreshAll(showSpinner = false)
                if (refreshTrashOnFailure) refreshTrash()
                emitString(R.string.task_cancelled)
            },
            block = block
        )
    }

    // --- Editor ---

    private fun updateEditorThemeSettings(transform: (EditorThemeSettings) -> EditorThemeSettings) {
        val updated = transform(_uiState.value.editorThemeSettings)
        prefs.saveEditorThemeSettings(updated)
        _uiState.update { it.copy(editorThemeSettings = updated) }
    }

    fun setEditorFollowAppBackground(enabled: Boolean) =
        updateEditorThemeSettings { it.copy(followAppBackground = enabled) }

    fun setEditorThemeMode(mode: EditorThemeMode) =
        updateEditorThemeSettings { it.copy(mode = mode) }

    fun setEditorLightTheme(themeId: String) =
        updateEditorThemeSettings { it.copy(lightThemeId = themeId) }

    fun setEditorDarkTheme(themeId: String) =
        updateEditorThemeSettings { it.copy(darkThemeId = themeId) }

    fun setEditorFixedTheme(themeId: String) =
        updateEditorThemeSettings { it.copy(fixedThemeId = themeId) }

    // --- Workspace Layout & Tabs ---

    fun setWorkspaceLayoutMode(mode: WorkspaceLayoutMode) {
        if (_uiState.value.layoutMode == mode) return
        prefs.workspaceLayoutMode = mode

        val refreshIds = mutableListOf<Int>()
        _uiState.update { state ->
            val cleared = state.copy(
                layoutMode = mode,
                isMultiSelectMode = false,
                showPendingQueueSheet = false,
                contextSheet = null,
                leftPane = state.leftPane.copy(selectedUris = emptySet()),
                rightPane = state.rightPane.copy(selectedUris = emptySet()),
                tabs = state.tabs.map { it.copy(selectedUris = emptySet()) }
            )
            if (mode == WorkspaceLayoutMode.TABBED) {
                val nextTabs = if (cleared.tabs.size <= 1 &&
                    cleared.tabs.firstOrNull()?.entries.isNullOrEmpty()
                ) {
                    val leftTab = cleared.leftPane.copy(
                        instanceId = nextTabInstanceId++,
                        selectedUris = emptySet()
                    )
                    val rightTab = cleared.rightPane.copy(
                        instanceId = nextTabInstanceId++,
                        selectedUris = emptySet()
                    )
                    copyScrollHistory(cleared.leftPane.instanceId, leftTab.instanceId)
                    copyScrollHistory(cleared.rightPane.instanceId, rightTab.instanceId)
                    listOf(leftTab, rightTab)
                } else {
                    cleared.tabs.ifEmpty {
                        listOf(
                            cleared.activePaneState.copy(
                                instanceId = nextTabInstanceId++,
                                selectedUris = emptySet()
                            )
                        )
                    }
                }
                val targetActiveId = nextTabs.firstOrNull {
                    it.instanceId == cleared.activeTabId
                }?.instanceId ?: when (cleared.activePane) {
                    PaneSide.RIGHT -> nextTabs.getOrNull(1)?.instanceId ?: nextTabs.first().instanceId
                    PaneSide.LEFT -> nextTabs.first().instanceId
                }
                refreshIds.add(targetActiveId)
                cleared.copy(tabs = nextTabs, activeTabId = targetActiveId)
            } else {
                refreshIds.add(cleared.leftPane.instanceId)
                refreshIds.add(cleared.rightPane.instanceId)
                cleared
            }
        }
        refreshIds.forEach { refreshPaneById(it, showSpinner = false) }
    }

    fun addTab(
        uri: VfsUri? = null,
        activate: Boolean = true,
        highlightUri: VfsUri? = null
    ) {
        val targetUri = uri ?: _uiState.value.leftHomeUri
        val newTab = PaneState(
            instanceId = nextTabInstanceId++,
            uri = targetUri,
            isLoading = true
        )
        _uiState.update { state ->
            val existingTabs = if (activate) {
                state.tabs.map { it.copy(selectedUris = emptySet()) }
            } else {
                state.tabs
            }
            state.copy(
                tabs = existingTabs + newTab,
                activeTabId = if (activate) newTab.instanceId else state.activeTabId,
                isMultiSelectMode = !activate && state.isMultiSelectMode
            )
        }
        recordNavigationHistory(targetUri)
        refreshPaneById(
            instanceId = newTab.instanceId,
            showSpinner = false,
            isNavigation = true,
            highlightUris = setOfNotNull(highlightUri)
        )
    }

    fun selectTab(tabId: Int) {
        val state = _uiState.value
        if (state.activeTabId == tabId) return
        val targetTab = state.tabs.firstOrNull { it.instanceId == tabId } ?: return
        _uiState.update { current ->
            current.copy(
                activeTabId = tabId,
                isMultiSelectMode = false,
                tabs = current.tabs.map { it.copy(selectedUris = emptySet()) }
            )
        }
        if (targetTab.entriesUri != targetTab.uri || targetTab.entries.isEmpty()) {
            refreshPaneById(tabId, showSpinner = false)
        }
    }

    fun duplicateTab(tabId: Int) {
        val source = _uiState.value.tabs.firstOrNull { it.instanceId == tabId } ?: return
        addTab(uri = source.uri, activate = true)
    }

    fun closeTab(tabId: Int) {
        val state = _uiState.value
        if (state.tabs.size <= 1) return
        val index = state.tabs.indexOfFirst { it.instanceId == tabId }
        if (index < 0) return

        cancelAndCleanTabResources(tabId)
        val remaining = state.tabs.filterNot { it.instanceId == tabId }
        val nextActiveId = if (state.activeTabId == tabId) {
            remaining[index.coerceAtMost(remaining.lastIndex)].instanceId
        } else {
            state.activeTabId
        }
        _uiState.update { current ->
            current.copy(
                tabs = remaining,
                activeTabId = nextActiveId,
                isMultiSelectMode = current.activeTabId != tabId && current.isMultiSelectMode
            )
        }
        if (state.activeTabId == tabId) {
            refreshPaneById(nextActiveId, showSpinner = false)
        }
    }

    fun canOpenInNewTab(node: VfsNode): Boolean {
        if (node.isBrokenSymlink) return false
        if (node.isDirectory) return true
        return fileOpenerRegistry.findDefaultOpener(node) is NavigationOpener
    }

    fun openInNewTab(node: VfsNode) {
        dismissContextSheet()
        val targetUri = when {
            node.isBrokenSymlink -> return
            node.isDirectory -> node.uri
            else -> {
                val opener = fileOpenerRegistry.findDefaultOpener(node)
                if (opener is NavigationOpener) opener.targetUri(node) else return
            }
        }
        addTab(uri = targetUri, activate = true)
    }

    fun refreshTab(instanceId: Int, showSpinner: Boolean = true) {
        refreshPaneById(instanceId, showSpinner = showSpinner)
    }

    fun clearHighlightForId(instanceId: Int) {
        updatePaneById(instanceId) { it.copy(highlightRequest = null) }
    }

    fun saveScrollPositionForId(instanceId: Int, uri: VfsUri, index: Int, offset: Int) {
        val cache = scrollPositions.getOrPut(instanceId) { createScrollPositionCache() }
        cache[uri] = ScrollPosition(index = index, offset = offset)
    }

    fun closeOtherTabs(keepTabId: Int) {
        val state = _uiState.value
        val kept = state.tabs.firstOrNull { it.instanceId == keepTabId } ?: return
        state.tabs.filterNot { it.instanceId == keepTabId }.forEach {
            cancelAndCleanTabResources(it.instanceId)
        }
        _uiState.update { current ->
            current.copy(
                tabs = listOf(kept),
                activeTabId = kept.instanceId,
                isMultiSelectMode = current.activeTabId == keepTabId && current.isMultiSelectMode
            )
        }
        if (state.activeTabId != keepTabId) {
            refreshPaneById(kept.instanceId, showSpinner = false)
        }
    }

    fun setTabAsHome(tabId: Int) {
        val tab = _uiState.value.tabs.firstOrNull { it.instanceId == tabId } ?: return
        setHomeUri(PaneSide.LEFT, tab.uri)
    }

    private fun cancelAndCleanTabResources(instanceId: Int) {
        refreshJobs.remove(instanceId)?.cancel()
        refreshTokens.remove(instanceId)
        scrollPositions.remove(instanceId)
    }

    private fun copyScrollHistory(fromInstanceId: Int, toInstanceId: Int) {
        val source = scrollPositions[fromInstanceId] ?: return
        scrollPositions[toInstanceId] = createScrollPositionCache().apply { putAll(source) }
    }

    private fun createScrollPositionCache(): LinkedHashMap<VfsUri, ScrollPosition> =
        object : LinkedHashMap<VfsUri, ScrollPosition>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<VfsUri, ScrollPosition>?
            ): Boolean = size > 200
        }

    // --- Task Queue (Tabbed Mode) ---

    fun copyAction(sourceSide: PaneSide, targets: List<VfsNode>) {
        if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) {
            enqueueOperation(PendingOpType.COPY, sourceSide, targets)
        } else {
            copyToOppositePane(sourceSide, targets)
        }
    }

    fun moveAction(sourceSide: PaneSide, targets: List<VfsNode>) {
        if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) {
            enqueueOperation(PendingOpType.MOVE, sourceSide, targets)
        } else {
            moveToOppositePane(sourceSide, targets)
        }
    }

    fun removePendingNode(operationId: Long, nodeUri: VfsUri) {
        _uiState.update { state ->
            val nextQueue = state.pendingQueue.removeNode(operationId, nodeUri)
            state.copy(
                pendingQueue = nextQueue,
                showPendingQueueSheet = !nextQueue.isEmpty && state.showPendingQueueSheet
            )
        }
    }

    private fun enqueueOperation(
        type: PendingOpType,
        sourceSide: PaneSide,
        targets: List<VfsNode>
    ) {
        if (targets.isEmpty()) return
        val sourceDir = _uiState.value.paneState(sourceSide).uri
        dismissContextSheet()
        exitMultiSelect()
        _uiState.update { state ->
            state.copy(pendingQueue = state.pendingQueue.enqueue(type, sourceDir, targets))
        }
        val app = getApplication<Application>()
        val msgRes = if (type == PendingOpType.COPY) R.string.msg_queued_copy else R.string.msg_queued_move
        emitMessage(app.getString(msgRes, targets.size))
    }

    fun clearPendingQueue() {
        _uiState.update {
            it.copy(
                pendingQueue = it.pendingQueue.clear(),
                showPendingQueueSheet = false
            )
        }
    }

    fun openPendingQueueSheet() {
        _uiState.update { it.copy(showPendingQueueSheet = true) }
    }

    fun dismissPendingQueueSheet() {
        _uiState.update { it.copy(showPendingQueueSheet = false) }
    }

    fun executePendingQueue() {
        val state = _uiState.value
        val operations = state.pendingQueue.items
        if (operations.isEmpty()) return

        val destUri = state.activePaneState.uri
        if (!vfsManager.isWritable(destUri)) {
            emitString(R.string.msg_read_only)
            return
        }

        _uiState.update {
            it.copy(
                pendingQueue = it.pendingQueue.clear(),
                showPendingQueueSheet = false
            )
        }
        executeTransferOperations(
            operations = operations,
            destUri = destUri,
            sourceIdsToRefresh = emptySet()
        )
    }

    private fun executeTransferOperations(
        operations: List<PendingFileOperation>,
        destUri: VfsUri,
        sourceIdsToRefresh: Set<Int>
    ) {
        val hasCopy = operations.any { it.type == PendingOpType.COPY }
        val hasMove = operations.any { it.type == PendingOpType.MOVE }
        val titleRes = when {
            hasCopy && hasMove -> R.string.task_processing_queue
            hasMove -> R.string.task_moving
            else -> R.string.task_copying
        }

        val highlightedDestUris = Collections.synchronizedSet(linkedSetOf<VfsUri>())
        val affectedDirs = (operations.map { it.sourceDir } + destUri).toSet()

        launchFileTask(
            titleRes = titleRes,
            onComplete = {
                if (hasMove) textEditorSession.pruneDeletedBuffers()
                refreshAffectedPanes(
                    affectedDirs = affectedDirs,
                    explicitIds = sourceIdsToRefresh,
                    highlightDestUri = destUri,
                    highlightUris = highlightedDestUris.toSet()
                )
            }
        ) { report ->
            val beforeSnapshot = runCatching {
                vfsManager.list(destUri).associate { it.uri to (it.size to it.lastModified) }
            }.getOrDefault(emptyMap())
            val conflictSession = ConflictSession()
            val allNodes = operations.flatMap { it.items }
            val totalBytes = vfsManager.calculateTotalBytes(allNodes)
            var completedItems = 0
            val onProgress = byteProgressReporter(totalBytes, allNodes.size, report) { completedItems }

            for (op in operations) {
                for (node in op.items) {
                    when (op.type) {
                        PendingOpType.COPY ->
                            vfsManager.copyWithProgress(node, destUri, conflictSession, onProgress)
                        PendingOpType.MOVE ->
                            vfsManager.moveWithProgress(node, destUri, conflictSession, onProgress = onProgress)
                    }
                    completedItems++
                }
            }

            val allFromDifferentDir = operations.all { it.sourceDir != destUri }
            val syntheticSource = if (allFromDifferentDir) operations.first().sourceDir else destUri
            highlightedDestUris.addAll(
                detectChangedDestUris(destUri, syntheticSource, allNodes, beforeSnapshot)
            )
        }
    }

    // --- Settings ---

    fun setMultithreadedCompression(enabled: Boolean) {
        prefs.multithreadedCompression = enabled
        _uiState.update { it.copy(multithreadedCompression = enabled) }
    }

    fun setCompressionThreads(threads: Int) {
        val maxThreads = _uiState.value.maxCompressionThreads
        val minThreads = if (maxThreads >= 2) 2 else 1
        val clamped = threads.coerceIn(minThreads, maxThreads)
        prefs.compressionThreads = clamped
        _uiState.update { it.copy(compressionThreads = clamped) }
    }

    fun setRemoteSearchEnabled(enabled: Boolean) {
        prefs.remoteSearchEnabled = enabled
        remoteVfsProvider.remoteSearchEnabled = enabled
        _uiState.update { it.copy(remoteSearchEnabled = enabled) }
    }

    fun cancelPaneLoading(side: PaneSide = _uiState.value.activePane) {
        val pane = _uiState.value.paneState(side)
        if (!pane.isLoading && !pane.isNavigating && !pane.isRefreshing) return
        val id = pane.instanceId

        refreshJobs.remove(id)?.cancel()
        refreshTokens[id] = (refreshTokens[id] ?: 0L) + 1L

        updatePaneById(id) { current ->
            val shouldRevertUri = current.isNavigating && current.uri != current.entriesUri
            val nextBackStack =
                if (shouldRevertUri && current.backStack.lastOrNull() == current.entriesUri) {
                    current.backStack.dropLast(1)
                } else {
                    current.backStack
                }
            current.copy(
                uri = if (shouldRevertUri) current.entriesUri else current.uri,
                backStack = nextBackStack,
                isLoading = false,
                isNavigating = false,
                isRefreshing = false
            )
        }
    }

    fun openServerFromNotification() {
        textEditorSession.hideTemporarily()
        _uiState.update {
            it.copy(
                showServer = true,
                showSettings = false,
                showSearch = false,
                activeViewer = null,
                showQuickSheet = false,
                showPendingQueueSheet = false,
                contextSheet = null,
                dialog = FileDialogState.None
            )
        }
    }

    fun setBackButtonBehavior(behavior: BackButtonBehavior) {
        prefs.backButtonBehavior = behavior
        _uiState.update { it.copy(backButtonBehavior = behavior) }
    }

    fun canHandleSystemBack(side: PaneSide = _uiState.value.activePane): Boolean {
        return when (_uiState.value.backButtonBehavior) {
            BackButtonBehavior.HISTORY_STACK -> _uiState.value.paneState(side).canGoBack
            BackButtonBehavior.PARENT_DIRECTORY -> canNavigateUp(side)
        }
    }

    fun handleSystemBack(side: PaneSide = _uiState.value.activePane) {
        when (_uiState.value.backButtonBehavior) {
            BackButtonBehavior.HISTORY_STACK -> navigateBack(side)
            BackButtonBehavior.PARENT_DIRECTORY -> {
                val pane = _uiState.value.paneState(side)
                val parent = vfsManager.parentOf(pane.uri) ?: return
                if (pane.backStack.lastOrNull() == parent) {
                    navigateBack(side)
                } else {
                    navigate(side, parent, recordHistory = true, restoreScroll = true)
                }
            }
        }
    }

    fun setAutoBackupOnSave(enabled: Boolean) {
        prefs.autoBackupOnSave = enabled
        _uiState.update { it.copy(autoBackupOnSave = enabled) }
        vfsManager.autoBackupPolicy = vfsManager.autoBackupPolicy.copy(enabled = enabled)
    }

    fun setAutoBackupOnRemote(enabled: Boolean) {
        prefs.autoBackupOnRemote = enabled
        _uiState.update { it.copy(autoBackupOnRemote = enabled) }
        vfsManager.autoBackupPolicy = vfsManager.autoBackupPolicy.copy(includeRemote = enabled)
    }

    fun openServer() {
        _uiState.update { it.copy(showServer = true) }
    }

    fun closeServer() {
        _uiState.update { it.copy(showServer = false) }
    }

    fun setCustomSuPath(path: String) {
        val normalized = path.trim()
        backendManager.setCustomSuPath(normalized)
        _uiState.update { it.copy(customSuPath = normalized) }
        refreshBackendAvailability()
        if (_uiState.value.backendMode == BackendMode.ROOT) {
            refreshAll(showSpinner = false)
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        prefs.autoCheckUpdates = enabled
        _uiState.update { it.copy(autoCheckUpdates = enabled) }
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_uiState.value.isCheckingUpdate) return
        _uiState.update { it.copy(isCheckingUpdate = true) }

        viewModelScope.launch {
            val result = UpdateChecker.checkLatestRelease(getApplication())
            _uiState.update { it.copy(isCheckingUpdate = false) }

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    if (manual || result.release.tagName != prefs.ignoredUpdateTag) {
                        _uiState.update {
                            it.copy(
                                pendingUpdate = PendingAppUpdate(
                                    currentVersion = result.currentVersion,
                                    release = result.release
                                )
                            )
                        }
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    if (manual) emitString(R.string.update_msg_up_to_date)
                }
                is UpdateCheckResult.Failed -> {
                    if (manual) {
                        val app = getApplication<Application>()
                        emitMessage(app.getString(R.string.update_msg_failed, result.message))
                    }
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        _uiState.update { it.copy(pendingUpdate = null) }
    }

    fun ignoreUpdateVersion(tagName: String) {
        prefs.ignoredUpdateTag = tagName
        _uiState.update { it.copy(pendingUpdate = null) }
    }

    fun reorderBookmarks(reordered: List<Bookmark>) {
        if (reordered == _uiState.value.bookmarks) return
        prefs.saveBookmarks(reordered)
        _uiState.update { it.copy(bookmarks = reordered) }
    }

    fun reorderRemoteStorages(reordered: List<RemoteStorageConfig>) {
        val orderedIds = reordered.map { it.id }
        if (orderedIds == _uiState.value.remoteStorages.map { it.id }) return
        _uiState.update { it.copy(remoteStorages = reordered) }
        viewModelScope.launch(Dispatchers.IO) {
            val persisted = remoteStorageStore.reorder(orderedIds)
            _uiState.update { it.copy(remoteStorages = persisted) }
        }
    }

    fun reorderExternalStorages(reordered: List<ExternalStorageEntry>) {
        val activeKeys = reordered.map { it.orderKey }
        val activeKeySet = activeKeys.toSet()
        val existingOrder = _uiState.value.externalStorageOrder
        val mergedOrder = buildList {
            var activeIdx = 0
            for (key in existingOrder) {
                if (key in activeKeySet) {
                    if (activeIdx < activeKeys.size) add(activeKeys[activeIdx++])
                } else if (key.startsWith("detected:")) {
                    add(key)
                }
            }
            while (activeIdx < activeKeys.size) {
                add(activeKeys[activeIdx++])
            }
        }.distinct()

        if (mergedOrder == existingOrder) return
        prefs.saveExternalStorageOrder(mergedOrder)

        val manualSafUris = reordered
            .filterIsInstance<ExternalStorageEntry.ManualSaf>()
            .map { it.storage.treeUri }
        val currentMounts = _uiState.value.mountedStorages
        val reorderedMounts = if (manualSafUris.isNotEmpty()) {
            val manualSet = manualSafUris.toSet()
            val byUri = currentMounts.associateBy { it.treeUri }
            buildList {
                var manualIdx = 0
                for (mount in currentMounts) {
                    if (mount.treeUri in manualSet) {
                        byUri[manualSafUris[manualIdx++]]?.let { add(it) }
                    } else {
                        add(mount)
                    }
                }
            }
        } else {
            currentMounts
        }

        _uiState.update {
            it.copy(
                externalStorageOrder = mergedOrder,
                mountedStorages = reorderedMounts
            )
        }

        if (manualSafUris.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                mountedStorageStore.reorder(reorderedMounts.map { it.treeUri })
            }
        }
    }

    fun setCalculateChecksumRemotely(enabled: Boolean) {
        prefs.calculateChecksumRemotely = enabled
        _uiState.update { it.copy(calculateChecksumRemotely = enabled) }
    }

    suspend fun calculateChecksum(
        node: VfsNode,
        algorithm: ChecksumAlgorithm,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): ChecksumResult = ChecksumCalculator.calculate(
        vfsManager = vfsManager,
        node = node,
        algorithm = algorithm,
        preferRemote = _uiState.value.calculateChecksumRemotely,
        onProgress = onProgress
    )

    // --- Intents & External Openers ---

    private fun prepareExternalNavigation(targetSide: PaneSide = PaneSide.RIGHT): Pair<Boolean, Int> {
        val isTabbed = _uiState.value.layoutMode == WorkspaceLayoutMode.TABBED
        val targetId = _uiState.value.paneState(targetSide).instanceId
        if (!isTabbed) {
            refreshJobs.remove(targetId)?.cancel()
            refreshTokens[targetId] = (refreshTokens[targetId] ?: 0L) + 1L
        }
        textEditorSession.hideTemporarily()
        _uiState.update {
            it.copy(
                activePane = if (isTabbed) it.activePane else targetSide,
                showSettings = false,
                showSearch = false,
                activeViewer = null,
                showQuickSheet = false,
                showPendingQueueSheet = false,
                contextSheet = null,
                dialog = FileDialogState.None,
                isMultiSelectMode = false
            )
        }
        if (!isTabbed) {
            updatePaneById(targetId) { it.copy(isLoading = true, isNavigating = true, error = null) }
        }
        return isTabbed to targetId
    }

    private fun clearExternalNavigationLoading(isTabbed: Boolean, targetId: Int) {
        if (isTabbed) return
        updatePaneById(targetId) { it.copy(isLoading = false, isNavigating = false) }
        if (_uiState.value.paneStateById(targetId)?.entries.isNullOrEmpty()) {
            refreshPaneById(targetId, showSpinner = false)
        }
    }

    private fun openUriInWorkspace(
        targetSide: PaneSide,
        uri: VfsUri,
        highlightUri: VfsUri? = null
    ) {
        if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) {
            addTab(uri = uri, activate = true, highlightUri = highlightUri)
        } else {
            navigate(targetSide, uri, recordHistory = true, highlightUri = highlightUri)
        }
    }

    private fun UriLocateResult.fallbackDisplayName(): String? = when (this) {
        is UriLocateResult.Located -> null
        is UriLocateResult.AccessDenied -> displayName ?: File(path).name
        is UriLocateResult.VirtualStream -> displayName
        is UriLocateResult.Unresolvable -> displayName
    }

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return

        when (intent.action) {
            FileServerService.ACTION_OPEN_SERVER -> {
                intent.action = null
                openServerFromNotification()
            }
            Intent.ACTION_SEND,
            Intent.ACTION_SEND_MULTIPLE -> {
                val sharedUri = extractSharedUri(intent)
                intent.action = null
                intent.removeExtra(Intent.EXTRA_STREAM)
                intent.clipData = null
                if (sharedUri != null) locateSharedUri(sharedUri)
            }
            Intent.ACTION_VIEW -> handleViewIntent(intent)
        }
    }

    private fun extractSharedUri(intent: Intent): android.net.Uri? {
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.firstOrNull()
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        }
    }

    fun handleViewIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val dataUri = intent.data ?: return
        val componentClass = intent.component?.className.orEmpty()

        when {
            componentClass.endsWith(".LocateInFfmAlias") -> return locateSharedUri(dataUri)
            componentClass.endsWith(".TextViewerAlias") -> return openExternalFileWith(dataUri, TextEditorOpener)
            componentClass.endsWith(".ImageViewerAlias") -> return openExternalFileWith(dataUri, ImageViewerOpener)
            componentClass.endsWith(".AudioPlayerAlias") -> return openExternalFileWith(dataUri, AudioPlayerOpener)
            componentClass.endsWith(".VideoPlayerAlias") -> return openExternalFileWith(dataUri, VideoPlayerOpener)
        }

        val mimeHint = intent.type
        val targetSide = PaneSide.RIGHT
        val [isTabbed, targetId] = prepareExternalNavigation(targetSide)

        viewModelScope.launch {
            runCatching {
                ExternalArchiveResolver.resolveToHostUri(
                    context = getApplication(),
                    uri = dataUri,
                    mimeTypeHint = mimeHint,
                    archiveRegistry = archiveRegistry
                )
            }.onSuccess { hostUri ->
                if (hostUri == null) {
                    clearExternalNavigationLoading(isTabbed, targetId)
                    emitString(R.string.msg_unsupported_archive)
                    return@onSuccess
                }
                openUriInWorkspace(targetSide, VfsUri.archive(hostUri))
            }.onFailure { err ->
                clearExternalNavigationLoading(isTabbed, targetId)
                emitMessage(
                    err.message
                        ?: getApplication<Application>().getString(R.string.msg_external_archive_failed)
                )
            }
        }
    }

    private fun openExternalFileWith(uri: android.net.Uri, opener: FileOpener) {
        if (opener !is TextEditorFileOpener) {
            textEditorSession.hideTemporarily()
        }
        _uiState.update {
            it.copy(
                showSettings = false,
                showSearch = false,
                activeViewer = null,
                showQuickSheet = false,
                showPendingQueueSheet = false,
                contextSheet = null,
                dialog = FileDialogState.None,
                isMultiSelectMode = false
            )
        }

        viewModelScope.launch {
            val app = getApplication<Application>()
            val result = SharedUriPathResolver.resolve(
                context = app,
                uri = uri,
                existsCheck = { path ->
                    runCatching { vfsManager.exists(VfsUri.local(path)) }.getOrDefault(false)
                }
            )

            val resolvedUri: VfsUri? = when (result) {
                is UriLocateResult.Located -> VfsUri.local(result.path)
                else -> runCatching {
                    val tempFile = SharedUriPathResolver.copyToTemp(
                        context = app,
                        uri = uri,
                        preferredName = result.fallbackDisplayName()
                    )
                    VfsUri.local(tempFile.absolutePath)
                }.getOrNull()
            }

            if (resolvedUri == null) {
                emitString(R.string.msg_external_file_open_failed)
                return@launch
            }

            val localFile = File(resolvedUri.path)
            val node = runCatching { vfsManager.stat(resolvedUri) }.getOrNull() ?: VfsNode(
                uri = resolvedUri,
                name = localFile.name.ifEmpty { "file" },
                isDirectory = false,
                size = localFile.length(),
                lastModified = localFile.lastModified()
            )
            openWithOpener(_uiState.value.activePane, node, opener)
        }
    }

    fun locateSharedUri(uri: android.net.Uri) {
        val targetSide = PaneSide.RIGHT
        val [isTabbed, targetId] = prepareExternalNavigation(targetSide)

        viewModelScope.launch {
            val app = getApplication<Application>()
            val result = SharedUriPathResolver.resolve(
                context = app,
                uri = uri,
                existsCheck = { path ->
                    runCatching { vfsManager.exists(VfsUri.local(path)) }.getOrDefault(false)
                }
            )

            when (result) {
                is UriLocateResult.Located -> {
                    val targetUri = VfsUri.local(result.path)
                    val node = runCatching { vfsManager.stat(targetUri) }.getOrNull()
                    if (node?.isDirectory == true) {
                        openUriInWorkspace(targetSide, targetUri)
                    } else {
                        val parentUri = vfsManager.parentOf(targetUri) ?: VfsUri.local("/")
                        openUriInWorkspace(targetSide, parentUri, highlightUri = targetUri)
                    }
                }
                else -> {
                    runCatching {
                        SharedUriPathResolver.copyToTemp(
                            context = app,
                            uri = uri,
                            preferredName = result.fallbackDisplayName()
                        )
                    }.onSuccess { tempFile ->
                        val tempFileUri = VfsUri.local(tempFile.absolutePath)
                        val tempDirUri = VfsUri.local(tempFile.parentFile!!.absolutePath)
                        openUriInWorkspace(targetSide, tempDirUri, highlightUri = tempFileUri)
                        emitString(R.string.msg_locate_copied_to_temp)
                    }.onFailure { err ->
                        clearExternalNavigationLoading(isTabbed, targetId)
                        emitMessage(err.message ?: app.getString(R.string.msg_locate_failed))
                    }
                }
            }
        }
    }

    // --- Drawer, History & Remote/External Storage ---

    fun refreshDrawerDiskUsages() {
        val storageRoot = VfsUri.local(Environment.getExternalStorageDirectory().absolutePath)
        val rootFs = VfsUri.local("/")
        val detectedUris = _uiState.value.detectedExternalStorages.map { it.vfsUri }
        val mountUris = _uiState.value.mountedStorages.map { it.rootVfsUri }
        val targets = (listOf(storageRoot, rootFs) + detectedUris + mountUris).distinct()

        viewModelScope.launch(Dispatchers.IO) {
            val usages = linkedMapOf<VfsUri, DiskUsage>()
            for (uri in targets) {
                runCatching { vfsManager.diskUsage(uri) }.getOrNull()?.let { usages[uri] = it }
            }
            _uiState.update { it.copy(partitionUsages = usages) }
        }
    }

    fun dismissQuickSheet() {
        _uiState.update {
            it.copy(
                showQuickSheet = false,
                quickSheetPreselectedBookmark = null
            )
        }
    }

    fun removeBookmarks(uris: Set<VfsUri>) {
        if (uris.isEmpty()) return
        val updated = _uiState.value.bookmarks.filterNot { it.uri in uris }
        prefs.saveBookmarks(updated)
        _uiState.update { it.copy(bookmarks = updated) }
    }

    fun removeNavigationHistoryItem(uri: VfsUri) {
        val updated = _uiState.value.navigationHistory.filterNot { it == uri }
        prefs.saveNavigationHistory(updated)
        _uiState.update { it.copy(navigationHistory = updated) }
    }

    fun clearNavigationHistory() {
        prefs.saveNavigationHistory(emptyList())
        _uiState.update { it.copy(navigationHistory = emptyList()) }
    }

    private fun recordNavigationHistory(uri: VfsUri) {
        val updated =
            (listOf(uri) + _uiState.value.navigationHistory.filterNot { it == uri }).take(50)
        prefs.saveNavigationHistory(updated)
        _uiState.update { it.copy(navigationHistory = updated) }
    }

    fun goToPath(side: PaneSide, rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        dismissDialog()

        val targetUri = resolvePathInput(trimmed, _uiState.value.paneState(side).uri)
        viewModelScope.launch {
            val node = runCatching { vfsManager.stat(targetUri) }.getOrNull()
            if (node == null) {
                val exists = runCatching { vfsManager.exists(targetUri) }.getOrDefault(false)
                if (!exists) {
                    emitString(R.string.msg_path_not_found)
                    return@launch
                }
                navigate(side, targetUri, recordHistory = true)
                return@launch
            }

            if (node.isDirectory) {
                navigate(side, targetUri, recordHistory = true)
            } else {
                val parent = vfsManager.parentOf(targetUri)
                if (parent != null) {
                    navigate(side, parent, recordHistory = true, highlightUri = targetUri)
                } else {
                    onItemClick(side, node)
                }
            }
        }
    }

    suspend fun testRemoteStorage(config: RemoteStorageConfig): Result<Unit> = runCatching {
        remoteVfsProvider.testConnection(config)
    }

    fun saveRemoteStorage(config: RemoteStorageConfig) {
        val isNew = _uiState.value.remoteStorages.none { it.id == config.id }
        dismissDialog()
        viewModelScope.launch(Dispatchers.IO) {
            remoteVfsProvider.invalidateClient(config.id)
            val updated = remoteStorageStore.saveOrUpdate(config)
            _uiState.update { it.copy(remoteStorages = updated) }
            emitString(if (isNew) R.string.msg_remote_added else R.string.msg_remote_updated)
            if (isNew) {
                navigate(_uiState.value.activePane, config.rootVfsUri)
            } else {
                refreshAll(showSpinner = false)
            }
        }
    }

    fun removeRemoteStorage(config: RemoteStorageConfig) {
        dismissDialog()
        viewModelScope.launch(Dispatchers.IO) {
            remoteVfsProvider.invalidateClient(config.id)
            val updated = remoteStorageStore.remove(config.id)
            val resetIds = applyStorageFallback(
                updateState = { it.copy(remoteStorages = updated) },
                isInvalid = { isUriUnderRemoteConfig(it, config.id) }
            )
            refreshResetPanes(resetIds)
            emitString(R.string.msg_remote_removed)
        }
    }

    private fun isUriUnderRemoteConfig(uri: VfsUri, configId: String): Boolean =
        uri.scheme == VfsUri.SCHEME_REMOTE && uri.path.substringBefore('/') == configId

    fun emitStringMessage(resId: Int) = emitString(resId)

    fun pruneDeadExternalStorages() {
        viewModelScope.launch(Dispatchers.IO) {
            val alive = mountedStorageStore.pruneDeadMounts()
            val aliveUris = alive.map { it.treeUri }.toSet()
            val resetIds = applyStorageFallback(
                updateState = { it.copy(mountedStorages = alive) },
                isInvalid = { isUriUnderRemovedMount(it, aliveUris) }
            )
            refreshResetPanes(resetIds)
        }
    }

    fun mountExternalStorage(treeUri: android.net.Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val mounted = mountedStorageStore.add(treeUri)
            if (mounted == null) {
                emitString(R.string.msg_external_mount_failed)
                return@launch
            }
            val updated = mountedStorageStore.load()
            _uiState.update { it.copy(mountedStorages = updated) }
            if (_uiState.value.trashEnabled) refreshTrash()
            emitString(R.string.msg_external_mounted)
            navigate(_uiState.value.activePane, mounted.rootVfsUri)
        }
    }

    fun unmountExternalStorage(storage: MountedStorage) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = mountedStorageStore.remove(storage.treeUri)
            val aliveUris = updated.map { it.treeUri }.toSet()
            val resetIds = applyStorageFallback(
                updateState = { it.copy(mountedStorages = updated) },
                isInvalid = { isUriUnderRemovedMount(it, aliveUris) }
            )
            refreshResetPanes(resetIds)
            if (_uiState.value.trashEnabled) refreshTrash()
            emitString(R.string.msg_external_unmounted)
        }
    }

    private fun isUriUnderRemovedMount(uri: VfsUri, aliveTreeUris: Set<String>): Boolean {
        if (uri.scheme != VfsUri.SCHEME_SAF) return false
        val encodedTree = uri.path.substringBefore('/')
        val decodedTree = android.net.Uri.decode(encodedTree)
        return decodedTree !in aliveTreeUris
    }

    private fun applyStorageFallback(
        updateState: (FileManagerUiState) -> FileManagerUiState,
        isInvalid: (VfsUri) -> Boolean
    ): Set<Int> {
        var resetIds: Set<Int> = emptySet()
        _uiState.update { state ->
            val [next, affected] = updateState(state).fallbackRemovedPanes(isInvalid)
            resetIds = affected
            next
        }
        return resetIds
    }

    private fun refreshResetPanes(resetIds: Set<Int>) {
        if (resetIds.isEmpty()) return
        val state = _uiState.value
        val activeId = state.activePaneState.instanceId
        resetIds.forEach { id ->
            if (state.layoutMode == WorkspaceLayoutMode.DUAL_PANE || id == activeId) {
                refreshPaneById(id, showSpinner = false)
            }
        }
    }

    private fun FileManagerUiState.fallbackRemovedPanes(
        isInvalid: (VfsUri) -> Boolean
    ): Pair<FileManagerUiState, Set<Int>> {
        val affectedIds = linkedSetOf<Int>()
        val leftFallback = safeFallbackHome(this, PaneSide.LEFT, isInvalid)
        val rightFallback = safeFallbackHome(this, PaneSide.RIGHT, isInvalid)

        val nextLeft = if (isInvalid(leftPane.uri)) {
            affectedIds.add(leftPane.instanceId)
            leftPane.copy(uri = leftFallback, backStack = emptyList(), forwardStack = emptyList())
        } else leftPane

        val nextRight = if (isInvalid(rightPane.uri)) {
            affectedIds.add(rightPane.instanceId)
            rightPane.copy(uri = rightFallback, backStack = emptyList(), forwardStack = emptyList())
        } else rightPane

        val nextTabs = tabs.map { tab ->
            if (isInvalid(tab.uri)) {
                affectedIds.add(tab.instanceId)
                tab.copy(uri = leftFallback, backStack = emptyList(), forwardStack = emptyList())
            } else tab
        }

        return copy(leftPane = nextLeft, rightPane = nextRight, tabs = nextTabs) to affectedIds
    }

    // --- Navigation & Refresh ---

    fun navigate(
        side: PaneSide,
        uri: VfsUri,
        recordHistory: Boolean = true,
        highlightUri: VfsUri? = null,
        restoreScroll: Boolean = false
    ) {
        val highlights = setOfNotNull(highlightUri)
        val current = _uiState.value.paneState(side).uri
        if (current == uri) {
            refreshPane(side, showSpinner = false, highlightUris = highlights)
            return
        }
        updatePane(side) { pane ->
            val nextBack =
                if (recordHistory) (pane.backStack + current).takeLast(50) else pane.backStack
            val targetScroll = if (restoreScroll && highlightUri == null) {
                savedScrollPositionFor(pane.instanceId, uri)
            } else {
                ScrollPosition()
            }
            pane.copy(
                uri = uri,
                backStack = nextBack,
                forwardStack = if (recordHistory) emptyList() else pane.forwardStack,
                isLoading = true,
                isNavigating = true,
                selectedUris = emptySet(),
                highlightRequest = null,
                initialScroll = targetScroll,
                error = null
            )
        }
        _uiState.update { state ->
            state.copy(
                activePane = if (state.layoutMode == WorkspaceLayoutMode.DUAL_PANE) side else state.activePane,
                isMultiSelectMode = false
            )
        }
        recordNavigationHistory(uri)
        refreshPane(
            side = side,
            showSpinner = false,
            isNavigation = true,
            highlightUris = highlights
        )
    }

    fun navigateBack(side: PaneSide = _uiState.value.activePane) {
        val pane = _uiState.value.paneState(side)
        val prev = pane.backStack.lastOrNull() ?: return
        val targetScroll = savedScrollPositionFor(pane.instanceId, prev)
        updatePane(side) {
            it.copy(
                uri = prev,
                backStack = it.backStack.dropLast(1),
                forwardStack = (it.forwardStack + it.uri).takeLast(50),
                isLoading = true,
                isNavigating = true,
                selectedUris = emptySet(),
                highlightRequest = null,
                initialScroll = targetScroll,
                error = null
            )
        }
        _uiState.update { it.copy(isMultiSelectMode = false) }
        recordNavigationHistory(prev)
        refreshPane(side, showSpinner = false, isNavigation = true)
    }

    fun navigateForward(side: PaneSide = _uiState.value.activePane) {
        val pane = _uiState.value.paneState(side)
        val next = pane.forwardStack.lastOrNull() ?: return
        val targetScroll = savedScrollPositionFor(pane.instanceId, next)
        updatePane(side) {
            it.copy(
                uri = next,
                backStack = (it.backStack + it.uri).takeLast(50),
                forwardStack = it.forwardStack.dropLast(1),
                isLoading = true,
                isNavigating = true,
                selectedUris = emptySet(),
                highlightRequest = null,
                initialScroll = targetScroll,
                error = null
            )
        }
        _uiState.update { it.copy(isMultiSelectMode = false) }
        recordNavigationHistory(next)
        refreshPane(side, showSpinner = false, isNavigation = true)
    }

    fun navigateUp(side: PaneSide = _uiState.value.activePane) {
        val parent = vfsManager.parentOf(_uiState.value.paneState(side).uri) ?: return
        navigate(side, parent, recordHistory = true, restoreScroll = true)
    }

    fun swapPanes() {
        if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) return
        _uiState.update { state ->
            state.copy(
                leftPane = state.rightPane.copy(
                    selectedUris = emptySet(),
                    isLoading = false,
                    isNavigating = false
                ),
                rightPane = state.leftPane.copy(
                    selectedUris = emptySet(),
                    isLoading = false,
                    isNavigating = false
                ),
                isMultiSelectMode = false
            )
        }
        refreshAll(showSpinner = false)
    }

    fun refreshPane(
        side: PaneSide,
        showSpinner: Boolean = true,
        isNavigation: Boolean = false,
        highlightUris: Set<VfsUri> = emptySet()
    ) {
        val id = _uiState.value.paneState(side).instanceId
        refreshPaneById(id, showSpinner, isNavigation, highlightUris)
    }

    private fun refreshPaneById(
        instanceId: Int,
        showSpinner: Boolean = true,
        isNavigation: Boolean = false,
        highlightUris: Set<VfsUri> = emptySet()
    ) {
        val targetUri = _uiState.value.paneStateById(instanceId)?.uri ?: return
        val nextToken = (refreshTokens[instanceId] ?: 0L) + 1L
        refreshTokens[instanceId] = nextToken
        refreshJobs[instanceId]?.cancel()

        updatePaneById(instanceId) { pane ->
            if (pane.uri != targetUri) return@updatePaneById pane
            pane.copy(
                isRefreshing = showSpinner || pane.isRefreshing,
                isLoading = true,
                isNavigating = isNavigation || pane.isNavigating
            )
        }

        refreshJobs[instanceId] = viewModelScope.launch {
            runCatching {
                val raw = vfsManager.list(targetUri)
                val filtered =
                    if (_uiState.value.showHidden) raw else raw.filterNot { it.name.startsWith(".") }
                val folders = filtered.count { it.isDirectory }
                val files = filtered.size - folders
                val disk = runCatching { vfsManager.diskUsage(targetUri) }.getOrNull()
                val sorted = sortEntries(filtered, _uiState.value.sortMode)
                val parentUri = vfsManager.parentOf(targetUri)
                val entries = if (parentUri != null) {
                    listOf(
                        VfsNode(
                            uri = parentUri,
                            name = "..",
                            isDirectory = true,
                            isParentEntry = true
                        )
                    ) + sorted
                } else {
                    sorted
                }
                Triple(entries, folders to files, disk)
            }.onSuccess { [entries, counts, disk] ->
                if (refreshTokens[instanceId] != nextToken) return@onSuccess
                _uiState.update { state ->
                    val pane = state.paneStateById(instanceId) ?: return@update state
                    if (pane.uri != targetUri) return@update state
                    val validUris = entries.map { it.uri }.toSet()
                    val retained = pane.selectedUris.intersect(validUris)
                    val matchedHighlights = highlightUris.intersect(validUris)
                    val updatedPane = pane.copy(
                        entriesUri = targetUri,
                        entries = entries,
                        folderCount = counts.first,
                        fileCount = counts.second,
                        diskUsage = disk,
                        isRefreshing = false,
                        isLoading = false,
                        isNavigating = false,
                        selectedUris = retained,
                        highlightRequest = if (matchedHighlights.isNotEmpty()) {
                            HighlightRequest(matchedHighlights)
                        } else {
                            pane.highlightRequest
                        },
                        error = null
                    )
                    val isActiveSlot = state.activePaneState.instanceId == instanceId
                    val shouldExit = state.isMultiSelectMode && isActiveSlot && retained.isEmpty()
                    state.replacePane(updatedPane).copy(
                        isMultiSelectMode = !shouldExit && state.isMultiSelectMode
                    )
                }
            }.onFailure { err ->
                if (err is ArchivePasswordCancelledException || err is SshAuthCancelledException) {
                    if (refreshTokens[instanceId] != nextToken) return@onFailure
                    val pane = _uiState.value.paneStateById(instanceId) ?: return@onFailure
                    if (isNavigation && pane.uri == targetUri && pane.backStack.isNotEmpty()) {
                        val previousUri = pane.backStack.last()
                        updatePaneById(instanceId) { current ->
                            current.copy(
                                uri = previousUri,
                                backStack = current.backStack.dropLast(1),
                                isRefreshing = false,
                                isLoading = false,
                                isNavigating = false,
                                error = null
                            )
                        }
                        refreshPaneById(instanceId, showSpinner = false)
                    } else {
                        updatePaneById(instanceId) { current ->
                            if (current.uri != targetUri) return@updatePaneById current
                            current.copy(
                                isRefreshing = false,
                                isLoading = false,
                                isNavigating = false
                            )
                        }
                    }
                    return@onFailure
                }
                if (err is CancellationException) throw err
                if (refreshTokens[instanceId] != nextToken) return@onFailure
                val parentUri = vfsManager.parentOf(targetUri)
                val fallbackEntries = if (parentUri != null) {
                    listOf(
                        VfsNode(
                            uri = parentUri,
                            name = "..",
                            isDirectory = true,
                            isParentEntry = true
                        )
                    )
                } else {
                    emptyList()
                }
                updatePaneById(instanceId) { pane ->
                    if (pane.uri != targetUri) return@updatePaneById pane
                    pane.copy(
                        entriesUri = targetUri,
                        entries = fallbackEntries,
                        folderCount = 0,
                        fileCount = 0,
                        isRefreshing = false,
                        isLoading = false,
                        isNavigating = false,
                        selectedUris = emptySet(),
                        error = err.message ?: "Error"
                    )
                }
            }
        }
    }

    private fun safeFallbackHome(
        state: FileManagerUiState,
        side: PaneSide,
        isInvalid: (VfsUri) -> Boolean
    ): VfsUri {
        val candidate = state.homeUri(side)
        return if (isInvalid(candidate)) {
            VfsUri.local(Environment.getExternalStorageDirectory().absolutePath)
        } else {
            candidate
        }
    }

    fun setHomeUri(side: PaneSide, uri: VfsUri) {
        val targetSide = if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) {
            PaneSide.LEFT
        } else {
            side
        }
        prefs.saveHomeUri(targetSide, uri)
        _uiState.update { current ->
            if (targetSide == PaneSide.LEFT) current.copy(leftHomeUri = uri)
            else current.copy(rightHomeUri = uri)
        }
        emitString(R.string.msg_home_updated)
    }

    fun setCurrentAsHome() {
        val state = _uiState.value
        val side = state.activePane
        setHomeUri(side, state.paneState(side).uri)
    }

    fun openSettings() {
        refreshBackendAvailability()
        _uiState.update { it.copy(showSettings = true) }
    }

    fun closeSettings() {
        _uiState.update { it.copy(showSettings = false) }
        refreshAll(showSpinner = false)
    }

    fun syncActivePaneFromOpposite() {
        val state = _uiState.value
        if (state.layoutMode == WorkspaceLayoutMode.TABBED) return
        val activePane = state.activePane
        val targetUri = state.paneState(activePane.opposite()).uri
        if (targetUri != state.paneState(activePane).uri) {
            navigate(activePane, targetUri)
        }
    }

    fun selectBackendMode(mode: BackendMode) {
        backendManager.setMode(mode)
        _uiState.update { it.copy(backendMode = mode) }
        viewModelScope.launch {
            val granted = runCatching {
                backendManager.backendFor(mode).requestPermission()
            }.getOrDefault(false)
            refreshBackendAvailability()
            if (!granted && mode != BackendMode.NO_ROOT) {
                emitString(R.string.backend_permission_denied)
            }
            refreshExternalStorages(notifyChanges = false)
            refreshAll(showSpinner = false)
        }
    }

    fun refreshBackendAvailability() {
        viewModelScope.launch {
            val map = BackendMode.entries.associateWith { mode ->
                runCatching { backendManager.backendFor(mode).isAvailable() }.getOrDefault(false)
            }
            _uiState.update { it.copy(backendAvailability = map) }
        }
    }

    fun refreshExternalStorages(notifyChanges: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val previousDetected = _uiState.value.detectedExternalStorages
            val isPrivileged = backendManager.currentMode != BackendMode.NO_ROOT
            val currentDetected = externalStorageMonitor.scan(isPrivileged)
            val aliveSafMounts = mountedStorageStore.pruneDeadMounts()

            val prevById = previousDetected.associateBy { it.id }
            val currById = currentDetected.associateBy { it.id }
            val added = currentDetected.filter { it.id !in prevById }
            val removed = previousDetected.filter { it.id !in currById }
            val removedPaths = removed.map { it.path }
            val aliveSafUris = aliveSafMounts.map { it.treeUri }.toSet()

            val resetIds = applyStorageFallback(
                updateState = {
                    it.copy(
                        detectedExternalStorages = currentDetected,
                        mountedStorages = aliveSafMounts
                    )
                },
                isInvalid = { isUriUnderRemovedStorage(it, aliveSafUris, removedPaths) }
            )
            refreshResetPanes(resetIds)
            refreshDrawerDiskUsages()

            if ((added.isNotEmpty() || removed.isNotEmpty()) && _uiState.value.trashEnabled) {
                refreshTrash()
            }

            if (notifyChanges) {
                val app = getApplication<Application>()
                added.forEach { vol ->
                    emitMessage(app.getString(R.string.msg_external_storage_connected, vol.label))
                }
                removed.forEach { vol ->
                    emitMessage(app.getString(R.string.msg_external_storage_removed, vol.label))
                }
            }
        }
    }

    fun openDetectedExternalStorage(storage: DetectedExternalStorage): Intent? {
        if (storage.canAccessDirectly) {
            navigate(_uiState.value.activePane, storage.vfsUri)
            return null
        }
        val boundSaf = _uiState.value.mountedStorages.firstOrNull { mount ->
            ExternalStorageMonitor.isSafMountForVolumeRoot(storage, mount)
        }
        if (boundSaf != null) {
            navigate(_uiState.value.activePane, boundSaf.rootVfsUri)
            return null
        }
        return externalStorageMonitor.createSafGrantIntent(storage)
    }

    private fun isUriUnderRemovedStorage(
        uri: VfsUri,
        aliveSafTreeUris: Set<String>,
        removedLocalPaths: List<String>
    ): Boolean {
        if (isUriUnderRemovedMount(uri, aliveSafTreeUris)) return true
        if (uri.scheme == VfsUri.SCHEME_LOCAL) {
            return removedLocalPaths.any { root ->
                uri.path == root || uri.path.startsWith("$root/")
            }
        }
        return false
    }

    val pendingConflict = FileTaskManager.pendingConflict

    fun submitConflictDecision(decision: ConflictDecision) {
        FileTaskManager.submitConflictDecision(decision)
    }

    fun chmodEntry(node: VfsNode, mode: Int, recursive: Boolean) {
        dismissDialog()
        viewModelScope.launch {
            runCatching {
                vfsManager.chmod(node.uri, mode, recursive)
                val updated = vfsManager.stat(node.uri)
                val isSymlink = updated?.permissions?.startsWith("l") == true
                val actualMode = updated?.octalMode?.toIntOrNull(8)
                if (!isSymlink && actualMode != null && (actualMode and 0xFFF) != (mode and 0xFFF)) {
                    emitString(R.string.msg_chmod_ignored_by_fs)
                }
            }.onSuccess {
                refreshAll(showSpinner = false)
            }.onFailure {
                emitMessage(it.message ?: "Error")
            }
        }
    }

    fun saveScrollPosition(side: PaneSide, uri: VfsUri, index: Int, offset: Int) {
        saveScrollPositionForId(_uiState.value.paneState(side).instanceId, uri, index, offset)
    }

    private fun savedScrollPositionFor(instanceId: Int, uri: VfsUri): ScrollPosition =
        scrollPositions[instanceId]?.get(uri) ?: ScrollPosition()

    fun toggleSelectBySwipe(side: PaneSide, node: VfsNode) {
        if (node.isParentEntry) return
        val state = _uiState.value
        val isActiveSlot =
            state.layoutMode == WorkspaceLayoutMode.TABBED || state.activePane == side
        if (!state.isMultiSelectMode || !isActiveSlot) {
            enterMultiSelect(side, node.uri)
        } else {
            toggleSelection(side, node.uri)
        }
    }

    fun toggleBookmark(node: VfsNode) {
        val existing = _uiState.value.bookmarks.firstOrNull { it.uri == node.uri }
        if (existing != null) {
            removeBookmark(existing)
            emitString(R.string.msg_bookmark_removed)
        } else {
            addBookmark(node)
        }
    }

    fun setQuickSheetTab(tab: QuickSheetTab) {
        prefs.quickSheetTab = tab
        _uiState.update {
            it.copy(
                lastQuickSheetTab = tab,
                quickSheetInitialTab = tab
            )
        }
    }

    fun openQuickSheet(
        tab: QuickSheetTab? = null,
        preselectedBookmark: VfsUri? = null
    ) {
        val resolvedTab = tab ?: _uiState.value.lastQuickSheetTab
        if (tab != null) prefs.quickSheetTab = tab
        _uiState.update {
            it.copy(
                showQuickSheet = true,
                lastQuickSheetTab = resolvedTab,
                quickSheetInitialTab = resolvedTab,
                quickSheetPreselectedBookmark = preselectedBookmark
            )
        }
    }

    fun renameEntry(side: PaneSide, node: VfsNode, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == node.name) {
            dismissDialog()
            return
        }
        dismissDialog()
        val sourceDir = _uiState.value.paneState(side).uri
        val sourcePaneId = _uiState.value.paneState(side).instanceId
        var renamedUri: VfsUri? = null

        launchFileTask(
            titleRes = R.string.task_renaming,
            onComplete = {
                refreshAffectedPanes(
                    affectedDirs = setOf(sourceDir),
                    explicitIds = setOf(sourcePaneId),
                    highlightDestUri = sourceDir,
                    highlightUris = setOfNotNull(renamedUri)
                )
            }
        ) { report ->
            val conflictSession = ConflictSession()
            val totalBytes = if (node.isDirectory) vfsManager.calculateTotalBytes(listOf(node)) else node.size
            val onProgress = byteProgressReporter(totalBytes, 1, report) { 0 }
            renamedUri = vfsManager.renameWithProgress(
                source = node,
                requestedName = trimmed,
                conflictSession = conflictSession,
                onProgress = onProgress
            )
        }
    }

    fun addBookmark(node: VfsNode) {
        val bookmark = Bookmark(
            label = node.name,
            uri = node.uri,
            isDirectory = node.isDirectory
        )
        val updated = (_uiState.value.bookmarks.filterNot { it.uri == bookmark.uri }) + bookmark
        prefs.saveBookmarks(updated)
        _uiState.update { it.copy(bookmarks = updated) }
        emitString(R.string.msg_bookmark_added)
    }

    fun openBookmark(bookmark: Bookmark) {
        val side = _uiState.value.activePane
        if (bookmark.isDirectory) {
            navigate(side, bookmark.uri)
            return
        }
        onItemClick(
            side,
            VfsNode(uri = bookmark.uri, name = bookmark.label, isDirectory = false)
        )
    }

    fun removeBookmark(bookmark: Bookmark) {
        val updated = _uiState.value.bookmarks.filterNot { it.uri == bookmark.uri }
        prefs.saveBookmarks(updated)
        _uiState.update { it.copy(bookmarks = updated) }
    }

    fun showContextSheet(pane: PaneSide, node: VfsNode) {
        if (node.isParentEntry) return
        _uiState.update { it.copy(contextSheet = ContextSheetTarget(pane, node)) }
    }

    fun dismissContextSheet() {
        _uiState.update { it.copy(contextSheet = null) }
    }

    private fun resolveOutermostArchiveParent(archiveUri: VfsUri): VfsUri? {
        var cursor = archiveUri
        while (cursor.scheme == VfsUri.SCHEME_ARCHIVE) {
            val split = cursor.path.lastIndexOf(VfsUri.ARCHIVE_SEPARATOR)
            if (split < 0) return null
            cursor = VfsUri.parse(cursor.path.substring(0, split))
        }
        return vfsManager.parentOf(cursor)
    }

    fun openExtractArchiveDialog(side: PaneSide = _uiState.value.activePane) {
        val currentUri = _uiState.value.paneState(side).uri
        if (currentUri.scheme != VfsUri.SCHEME_ARCHIVE) return
        val split = currentUri.path.lastIndexOf(VfsUri.ARCHIVE_SEPARATOR)
        if (split < 0) return
        val hostUri = VfsUri.parse(currentUri.path.substring(0, split))
        val archiveRootUri = VfsUri.archive(hostUri)
        val defaultDestUri = resolveOutermostArchiveParent(currentUri)
            ?: _uiState.value.paneState(side.opposite()).uri
        openDialog(
            FileDialogState.ExtractArchive(
                pane = side,
                archiveRootUri = archiveRootUri,
                initialDestUri = defaultDestUri
            )
        )
    }

    fun resolvePathInput(rawInput: String, baseUri: VfsUri): VfsUri {
        val trimmed = rawInput.trim()
        val storageRoot = Environment.getExternalStorageDirectory().absolutePath
        return when {
            trimmed.contains("://") -> VfsUri.parse(trimmed)
            trimmed == "~" -> VfsUri.local(storageRoot)
            RemoteVfsProvider.tryResolveDisplayPath(trimmed, baseUri) != null ->
                RemoteVfsProvider.tryResolveDisplayPath(trimmed, baseUri)!!
            trimmed.startsWith("~/") -> VfsUri.local("$storageRoot/${trimmed.removePrefix("~/")}")
            trimmed.startsWith("/") -> VfsUri.local(File(trimmed).absolutePath)
            baseUri.scheme == VfsUri.SCHEME_LOCAL ->
                VfsUri.local(File(baseUri.path, trimmed).absolutePath)
            else -> {
                val segments = vfsManager.parseRelativeSegments(trimmed)
                segments?.fold(baseUri) { acc, seg -> vfsManager.resolve(acc, seg) }
                    ?: VfsUri.local(trimmed)
            }
        }
    }

    fun extractArchive(
        sourceSide: PaneSide,
        archiveRootUri: VfsUri,
        rawDestination: String,
        pickedDestinationUri: VfsUri?
    ) {
        val trimmed = rawDestination.trim()
        if (trimmed.isEmpty()) return
        dismissDialog()

        val baseUri = resolveOutermostArchiveParent(archiveRootUri)
            ?: _uiState.value.paneState(sourceSide.opposite()).uri
        val destUri =
            if (pickedDestinationUri != null && pickedDestinationUri.displayPath() == trimmed) {
                pickedDestinationUri
            } else {
                resolvePathInput(trimmed, baseUri)
            }

        val app = getApplication<Application>()
        val highlightedDestUris = Collections.synchronizedSet(linkedSetOf<VfsUri>())

        launchFileTask(
            titleRes = R.string.task_extracting,
            onComplete = {
                refreshAffectedPanes(
                    affectedDirs = setOf(destUri),
                    highlightDestUri = destUri,
                    highlightUris = highlightedDestUris.toSet()
                )
                emitString(R.string.msg_extract_done)
            }
        ) { report ->
            ensureDirectoryExists(destUri)
            if (!vfsManager.isWritable(destUri)) {
                throw UnsupportedOperationException(app.getString(R.string.msg_read_only))
            }

            val entries = vfsManager.list(archiveRootUri).filterNot { it.isParentEntry }
            if (entries.isEmpty()) return@launchFileTask

            val beforeSnapshot = runCatching {
                vfsManager.list(destUri).associate { it.uri to (it.size to it.lastModified) }
            }.getOrDefault(emptyMap())

            val conflictSession = ConflictSession()
            val totalBytes = vfsManager.calculateTotalBytes(entries)
            var currentIndex = 0
            val onProgress = byteProgressReporter(totalBytes, entries.size, report) { currentIndex }

            for ([index, entry] in entries.withIndex()) {
                currentIndex = index
                vfsManager.copyWithProgress(entry, destUri, conflictSession, onProgress)
            }

            highlightedDestUris.addAll(
                detectChangedDestUris(destUri, archiveRootUri, entries, beforeSnapshot)
            )
        }
    }

    private suspend fun ensureDirectoryExists(targetDir: VfsUri) {
        val existing = runCatching { vfsManager.stat(targetDir) }.getOrNull()
        if (existing != null) {
            if (!existing.isDirectory) {
                throw IOException("Destination is an existing file: ${targetDir.displayPath()}")
            }
            return
        }

        val missingChain = ArrayDeque<Pair<VfsUri, String>>()
        var cursor = targetDir
        while (true) {
            val parent = vfsManager.parentOf(cursor)
                ?: throw IOException("Destination parent does not exist: ${targetDir.displayPath()}")
            val name = cursor.displayPath().trimEnd('/').substringAfterLast('/')
            if (name.isEmpty()) {
                throw IOException("Invalid destination directory: ${targetDir.displayPath()}")
            }
            missingChain.addFirst(parent to name)
            val parentStat = runCatching { vfsManager.stat(parent) }.getOrNull()
            if (parentStat != null) {
                if (!parentStat.isDirectory) {
                    throw IOException("Cannot create directory over existing file: ${parent.displayPath()}")
                }
                break
            }
            cursor = parent
        }

        for ([parent, name] in missingChain) {
            vfsManager.createDirectory(parent, name)
        }
    }

    fun shareNode(node: VfsNode) {
        dismissDialog()
        dismissContextSheet()
        viewModelScope.launch {
            runCatching { SystemFileActions.share(getApplication(), vfsManager, node) }
                .onFailure { emitMessage(it.message ?: "Error") }
        }
    }

    fun openWithSystem(node: VfsNode) {
        dismissDialog()
        dismissContextSheet()
        viewModelScope.launch {
            runCatching { SystemFileActions.openWithSystem(getApplication(), vfsManager, node) }
                .onFailure { emitMessage(it.message ?: "Error") }
        }
    }

    fun activatePane(side: PaneSide) {
        if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) return
        val changed = _uiState.value.activePane != side
        _uiState.update {
            it.copy(
                activePane = side,
                isMultiSelectMode = !changed && it.isMultiSelectMode,
                leftPane = if (changed) it.leftPane.copy(selectedUris = emptySet()) else it.leftPane,
                rightPane = if (changed) it.rightPane.copy(selectedUris = emptySet()) else it.rightPane
            )
        }
        if (changed) refreshPane(side, showSpinner = false)
    }

    fun refreshAll(showSpinner: Boolean = false) {
        val state = _uiState.value
        if (state.layoutMode == WorkspaceLayoutMode.TABBED) {
            refreshPaneById(state.activePaneState.instanceId, showSpinner)
        } else {
            refreshPaneById(state.leftPane.instanceId, showSpinner)
            refreshPaneById(state.rightPane.instanceId, showSpinner)
        }
    }

    private fun refreshAffectedPanes(
        affectedDirs: Set<VfsUri>,
        explicitIds: Set<Int> = emptySet(),
        highlightDestUri: VfsUri? = null,
        highlightUris: Set<VfsUri> = emptySet()
    ) {
        val state = _uiState.value
        val targets = if (state.layoutMode == WorkspaceLayoutMode.TABBED) {
            buildSet {
                add(state.activePaneState.instanceId)
                addAll(explicitIds)
                state.tabs.filter { it.uri in affectedDirs }.forEach { add(it.instanceId) }
            }
        } else {
            setOf(state.leftPane.instanceId, state.rightPane.instanceId)
        }
        targets.forEach { id ->
            val pane = state.paneStateById(id) ?: return@forEach
            val highlights = if (highlightDestUri != null && pane.uri == highlightDestUri) {
                highlightUris
            } else {
                emptySet()
            }
            refreshPaneById(id, showSpinner = false, highlightUris = highlights)
        }
    }

    fun clearHighlight(side: PaneSide) {
        updatePane(side) { it.copy(highlightRequest = null) }
    }

    fun removeSearchHistoryItem(query: String) {
        val updated = searchHistoryStore.remove(query)
        _uiState.update { it.copy(searchHistory = updated) }
    }

    suspend fun validateCreatePath(side: PaneSide, rawInput: String): CreatePathCheck {
        val parentUri = _uiState.value.paneState(side).uri
        return runCatching { vfsManager.validateCreatePath(parentUri, rawInput) }
            .getOrDefault(CreatePathCheck.Available)
    }

    fun createEntry(side: PaneSide, rawInput: String, isDirectory: Boolean) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        val parentUri = _uiState.value.paneState(side).uri
        val paneId = _uiState.value.paneState(side).instanceId
        dismissDialog()
        viewModelScope.launch {
            runCatching {
                vfsManager.createNestedEntry(parentUri, trimmed, isDirectory)
            }.onSuccess { result ->
                refreshAffectedPanes(
                    affectedDirs = setOf(parentUri),
                    explicitIds = setOf(paneId),
                    highlightDestUri = parentUri,
                    highlightUris = setOfNotNull(result.topLevelUri)
                )
            }.onFailure {
                emitMessage(it.message ?: "Error")
            }
        }
    }

    fun locateSearchHit(hit: SearchHit) {
        stopSearch()
        val side = _uiState.value.activePane
        val targetDir = vfsManager.parentOf(hit.node.uri) ?: hit.node.uri
        _uiState.update {
            it.copy(
                showSearch = false,
                isFilterVisible = false,
                filterQuery = ""
            )
        }
        navigate(side, targetDir, recordHistory = true, highlightUri = hit.node.uri)
    }

    fun onItemClick(side: PaneSide, node: VfsNode) {
        val state = _uiState.value
        val isActiveSlot =
            state.layoutMode == WorkspaceLayoutMode.TABBED || state.activePane == side
        if (state.isMultiSelectMode && isActiveSlot) {
            if (!node.isParentEntry) toggleSelection(side, node.uri)
            return
        }

        if (state.layoutMode == WorkspaceLayoutMode.DUAL_PANE && state.activePane != side) {
            activatePane(side)
        }

        if (node.isBrokenSymlink) {
            emitString(R.string.msg_broken_symlink)
            return
        }

        if (node.isDirectory || node.isParentEntry) {
            navigate(side, node.uri, restoreScroll = node.isParentEntry)
            return
        }

        val opener = fileOpenerRegistry.findDefaultOpener(node)
        if (opener != null) {
            openWithOpener(side, node, opener)
            return
        }

        if (node.uri.scheme == VfsUri.SCHEME_LOCAL) {
            val magicBackend = archiveRegistry.findReadableByMagic(File(node.uri.path))
            if (magicBackend != null) {
                navigate(side, VfsUri.archive(node.uri))
                return
            }
        }

        _uiState.update { it.copy(dialog = FileDialogState.OpenWith(side, node)) }
    }

    fun createSymlinkToOppositePane(sourceSide: PaneSide, node: VfsNode) {
        if (_uiState.value.layoutMode == WorkspaceLayoutMode.TABBED) {
            dismissContextSheet()
            openDialog(
                FileDialogState.CreateSymlink(
                    pane = sourceSide,
                    initialTargetPath = node.uri.path,
                    initialLinkName = node.name
                )
            )
            return
        }
        val destSide = sourceSide.opposite()
        val destUri = _uiState.value.paneState(destSide).uri
        dismissContextSheet()
        exitMultiSelect()
        if (node.uri.scheme != VfsUri.SCHEME_LOCAL ||
            !vfsManager.isWritable(destUri) ||
            !vfsManager.supportsSymlinks(destUri)
        ) {
            emitString(R.string.msg_symlink_not_supported)
            return
        }
        viewModelScope.launch {
            runCatching {
                vfsManager.createSymlink(destUri, node.name, node.uri.path)
            }.onSuccess { createdUri ->
                refreshAffectedPanes(
                    affectedDirs = setOf(destUri),
                    explicitIds = setOf(
                        _uiState.value.paneState(sourceSide).instanceId,
                        _uiState.value.paneState(destSide).instanceId
                    ),
                    highlightDestUri = destUri,
                    highlightUris = setOf(createdUri)
                )
                emitString(R.string.msg_symlink_created)
            }.onFailure { err ->
                emitMessage(err.message ?: "Error")
            }
        }
    }

    fun createSymlink(side: PaneSide, rawLinkInput: String, targetPath: String) {
        val trimmedLink = rawLinkInput.trim()
        val trimmedTarget = targetPath.trim()
        if (trimmedLink.isEmpty() ||
            trimmedLink == "." ||
            trimmedLink == ".." ||
            trimmedLink == "/" ||
            trimmedLink.endsWith("/") ||
            trimmedLink.contains('\\') ||
            trimmedLink.contains('\u0000') ||
            trimmedTarget.isEmpty() ||
            trimmedTarget.contains('\u0000')
        ) {
            emitString(R.string.msg_invalid_symlink_args)
            return
        }

        val [parentUri, linkName] = if (trimmedLink.startsWith("/")) {
            val file = File(trimmedLink).absoluteFile
            val parentPath = file.parent
            val name = file.name
            if (parentPath.isNullOrEmpty() || name.isEmpty() || name == "." || name == "..") {
                emitString(R.string.msg_invalid_symlink_args)
                return
            }
            VfsUri.local(parentPath) to name
        } else if (trimmedLink.contains('/')) {
            val segments = vfsManager.parseRelativeSegments(trimmedLink)
            if (segments == null) {
                emitString(R.string.msg_invalid_symlink_args)
                return
            }
            val baseUri = _uiState.value.paneState(side).uri
            val resolvedParent = segments.dropLast(1).fold(baseUri) { acc, seg ->
                vfsManager.resolve(acc, seg)
            }
            resolvedParent to segments.last()
        } else {
            _uiState.value.paneState(side).uri to trimmedLink
        }

        dismissDialog()
        if (!vfsManager.isWritable(parentUri) || !vfsManager.supportsSymlinks(parentUri)) {
            emitString(R.string.msg_symlink_not_supported)
            return
        }
        viewModelScope.launch {
            runCatching {
                vfsManager.createSymlink(parentUri, linkName, trimmedTarget)
            }.onSuccess { createdUri ->
                refreshAffectedPanes(
                    affectedDirs = setOf(parentUri),
                    highlightDestUri = parentUri,
                    highlightUris = setOf(createdUri)
                )
                emitString(R.string.msg_symlink_created)
            }.onFailure { err ->
                emitMessage(err.message ?: "Error")
            }
        }
    }

    fun navigateToSymlinkTarget(side: PaneSide, node: VfsNode) {
        dismissContextSheet()
        viewModelScope.launch {
            val targetUri = runCatching { vfsManager.resolveSymlinkTarget(node) }.getOrNull()
            if (targetUri == null) {
                emitString(R.string.msg_broken_symlink)
                return@launch
            }
            val targetNode = runCatching { vfsManager.stat(targetUri) }.getOrNull()
            if (targetNode == null || targetNode.isBrokenSymlink) {
                emitString(R.string.msg_broken_symlink)
                return@launch
            }
            if (targetNode.isDirectory) {
                navigate(side, targetUri, recordHistory = true)
            } else {
                val parentUri = vfsManager.parentOf(targetUri)
                if (parentUri != null) {
                    navigate(side, parentUri, recordHistory = true, highlightUri = targetUri)
                } else {
                    emitString(R.string.msg_broken_symlink)
                }
            }
        }
    }

    fun openWithOpener(side: PaneSide, node: VfsNode, opener: FileOpener) {
        dismissDialog()
        dismissContextSheet()
        when (opener) {
            is NavigationOpener -> {
                if (_uiState.value.showSearch) closeSearch()
                navigate(side, opener.targetUri(node))
            }
            is TextEditorFileOpener -> textEditorSession.openFile(node)
            is ViewerOpener -> {
                val paneEntries = _uiState.value.displayedPaneState(side).entries
                val siblings = if (paneEntries.any { it.uri == node.uri }) {
                    paneEntries.filter {
                        !it.isDirectory && !it.isParentEntry && !it.isBrokenSymlink &&
                                (it.uri == node.uri || opener.matches(it))
                    }
                } else {
                    listOf(node)
                }
                _uiState.update {
                    it.copy(activeViewer = ActiveViewer(node, opener, siblings))
                }
            }
        }
    }

    fun closeViewer() {
        _uiState.update { it.copy(activeViewer = null) }
        refreshAll(showSpinner = false)
    }

    // --- Selection ---

    fun enterMultiSelect(side: PaneSide, initialUri: VfsUri? = null) {
        dismissContextSheet()
        val targetId = _uiState.value.paneState(side).instanceId
        _uiState.update { state ->
            val selection = initialUri?.let { setOf(it) } ?: emptySet()
            state.copy(
                activePane = if (state.layoutMode == WorkspaceLayoutMode.DUAL_PANE) side else state.activePane,
                isMultiSelectMode = true,
                leftPane = state.leftPane.copy(
                    selectedUris = if (state.leftPane.instanceId == targetId) selection else emptySet()
                ),
                rightPane = state.rightPane.copy(
                    selectedUris = if (state.rightPane.instanceId == targetId) selection else emptySet()
                ),
                tabs = state.tabs.map { tab ->
                    tab.copy(selectedUris = if (tab.instanceId == targetId) selection else emptySet())
                }
            )
        }
    }

    fun exitMultiSelect() {
        _uiState.update { state ->
            state.copy(
                isMultiSelectMode = false,
                leftPane = state.leftPane.copy(selectedUris = emptySet()),
                rightPane = state.rightPane.copy(selectedUris = emptySet()),
                tabs = state.tabs.map { it.copy(selectedUris = emptySet()) }
            )
        }
    }

    fun setSelection(
        side: PaneSide,
        selectedUris: Set<VfsUri>,
        exitIfEmpty: Boolean = true
    ) {
        val targetId = _uiState.value.paneState(side).instanceId
        _uiState.update { state ->
            val current = state.paneStateById(targetId) ?: return@update state
            val updated = current.copy(selectedUris = selectedUris)
            val shouldExit = exitIfEmpty &&
                    state.isMultiSelectMode &&
                    state.activePaneState.instanceId == targetId &&
                    selectedUris.isEmpty()
            state.replacePane(updated).copy(
                isMultiSelectMode = !shouldExit && state.isMultiSelectMode
            )
        }
    }

    fun toggleSelection(side: PaneSide, uri: VfsUri) {
        val current = _uiState.value.paneState(side).selectedUris
        val next = if (uri in current) current - uri else current + uri
        setSelection(side, next, exitIfEmpty = true)
    }

    fun selectAllAndEnterMultiSelect() {
        val side = _uiState.value.activePane
        val pane = _uiState.value.displayedPaneState(side)
        val selectable = pane.entries.filterNot { it.isParentEntry }.map { it.uri }.toSet()
        if (selectable.isEmpty()) return
        val targetId = pane.instanceId
        _uiState.update { state ->
            state.copy(
                isMultiSelectMode = true,
                leftPane = state.leftPane.copy(
                    selectedUris = if (state.leftPane.instanceId == targetId) selectable else emptySet()
                ),
                rightPane = state.rightPane.copy(
                    selectedUris = if (state.rightPane.instanceId == targetId) selectable else emptySet()
                ),
                tabs = state.tabs.map { tab ->
                    tab.copy(selectedUris = if (tab.instanceId == targetId) selectable else emptySet())
                }
            )
        }
    }

    fun selectAllInActivePane() {
        val side = _uiState.value.activePane
        val pane = _uiState.value.displayedPaneState(side)
        val selectable = pane.entries.filterNot { it.isParentEntry }.map { it.uri }.toSet()
        val currentSelected = _uiState.value.paneState(side).selectedUris
        val next = if (selectable.isNotEmpty() && currentSelected.size >= selectable.size) {
            emptySet()
        } else {
            selectable
        }
        setSelection(side, next, exitIfEmpty = true)
    }

    fun selectedNodesInActivePane(): List<VfsNode> {
        val pane = _uiState.value.activePaneState
        return pane.entries.filter { it.uri in pane.selectedUris }
    }

    // --- Dialogs & File Operations ---

    fun openDialog(dialog: FileDialogState) {
        _uiState.update { it.copy(contextSheet = null, dialog = dialog) }
    }

    fun dismissDialog() {
        _uiState.update { it.copy(dialog = FileDialogState.None) }
    }

    fun setSortMode(mode: SortMode) {
        _uiState.update { it.copy(sortMode = mode, dialog = FileDialogState.None) }
        refreshAll(showSpinner = false)
    }

    fun toggleShowHidden() {
        _uiState.update { it.copy(showHidden = !it.showHidden) }
        refreshAll(showSpinner = false)
    }

    fun deleteEntries(targets: List<VfsNode>) {
        if (targets.isEmpty()) return
        dismissDialog()
        exitMultiSelect()
        val affectedDirs = targets.mapNotNull { vfsManager.parentOf(it.uri) }.toSet()
        launchFileTask(
            titleRes = R.string.task_deleting,
            onComplete = {
                textEditorSession.pruneDeletedBuffers()
                refreshAffectedPanes(affectedDirs = affectedDirs)
            }
        ) { report ->
            targets.forEachIndexed { index, node ->
                report(
                    OperationProgress(
                        currentItem = node.name,
                        completedBytes = 0L,
                        totalBytes = 0L,
                        completedItems = index,
                        totalItems = targets.size
                    )
                )
                vfsManager.delete(node.uri)
            }
        }
    }

    fun copyToOppositePane(sourceSide: PaneSide, targets: List<VfsNode>) =
        transferToOppositePane(PendingOpType.COPY, sourceSide, targets)

    fun moveToOppositePane(sourceSide: PaneSide, targets: List<VfsNode>) =
        transferToOppositePane(PendingOpType.MOVE, sourceSide, targets)

    private fun transferToOppositePane(
        type: PendingOpType,
        sourceSide: PaneSide,
        targets: List<VfsNode>
    ) {
        if (targets.isEmpty()) return
        val state = _uiState.value
        val sourcePane = state.paneState(sourceSide)
        val destUri = state.paneState(sourceSide.opposite()).uri
        dismissContextSheet()
        exitMultiSelect()
        if (!vfsManager.isWritable(destUri)) {
            emitString(R.string.msg_read_only)
            return
        }
        executeTransferOperations(
            operations = listOf(PendingFileOperation(0L, type, sourcePane.uri, targets)),
            destUri = destUri,
            sourceIdsToRefresh = setOf(sourcePane.instanceId)
        )
    }

    private suspend fun detectChangedDestUris(
        destUri: VfsUri,
        sourceDir: VfsUri,
        targets: List<VfsNode>,
        beforeSnapshot: Map<VfsUri, Pair<Long, Long>>
    ): Set<VfsUri> {
        val afterEntries = runCatching { vfsManager.list(destUri) }.getOrDefault(emptyList())
        val afterByUri = afterEntries.associateBy { it.uri }
        val expectedUris = targets.map { vfsManager.resolve(destUri, it.name) }.toSet()

        val result = linkedSetOf<VfsUri>()
        for ((uri, _, _, size, lastModified) in afterEntries) {
            val prev = beforeSnapshot[uri]
            if (prev == null) {
                result.add(uri)
            } else if (uri in expectedUris &&
                (size != prev.first || lastModified != prev.second)
            ) {
                result.add(uri)
            }
        }
        if (result.isEmpty() && destUri != sourceDir) {
            result.addAll(expectedUris.filter { it in afterByUri })
        }
        return result
    }

    fun compressEntries(
        side: PaneSide,
        targets: List<VfsNode>,
        backend: ArchiveBackend,
        name: String,
        algorithm: CompressionAlgorithm,
        compressionLevel: Int? = null,
        password: String?,
        splitSizeBytes: Long?
    ) {
        val state = _uiState.value
        if (targets.isEmpty() || name.isBlank() || !backend.capabilities.canCompress) return
        val targetPane = state.paneState(side)
        val targetDir = targetPane.uri
        dismissDialog()
        exitMultiSelect()
        if (!vfsManager.isWritable(targetDir)) {
            emitString(R.string.msg_read_only)
            return
        }
        val workers = if (state.multithreadedCompression) {
            state.compressionThreads.coerceIn(1, state.maxCompressionThreads)
        } else {
            1
        }
        val request = CompressionRequest(
            sources = targets,
            targetDir = targetDir,
            baseName = name.trim(),
            algorithm = algorithm,
            compressionLevel = compressionLevel,
            workerThreads = workers,
            password = password,
            splitSizeBytes = splitSizeBytes,
            conflictSession = ConflictSession()
        )
        var createdArchiveUri: VfsUri? = null
        launchFileTask(
            titleRes = R.string.task_compressing,
            onComplete = {
                refreshAffectedPanes(
                    affectedDirs = setOf(targetDir),
                    explicitIds = setOf(targetPane.instanceId),
                    highlightDestUri = targetDir,
                    highlightUris = setOfNotNull(createdArchiveUri)
                )
            }
        ) { report ->
            createdArchiveUri = backend.compress(request, vfsManager, report)
        }
    }

    fun hideTaskDialog() = FileTaskManager.hideDialog()
    fun showTaskDialog() = FileTaskManager.showDialog()
    fun cancelCurrentTask() = FileTaskManager.cancelCurrentTask()

    fun emitMessage(text: String) {
        _messages.tryEmit(text)
    }

    private fun emitString(resId: Int) {
        _messages.tryEmit(getApplication<Application>().getString(resId))
    }

    private fun updatePaneById(instanceId: Int, transform: (PaneState) -> PaneState) {
        _uiState.update { state ->
            val current = state.paneStateById(instanceId) ?: return@update state
            state.replacePane(transform(current))
        }
    }

    private fun updatePane(side: PaneSide, transform: (PaneState) -> PaneState) {
        val targetId = _uiState.value.paneState(side).instanceId
        updatePaneById(targetId, transform)
    }

    private fun sortEntries(entries: List<VfsNode>, mode: SortMode): List<VfsNode> {
        val comparator = when (mode) {
            SortMode.NAME_ASC -> compareBy<VfsNode> { !it.isDirectory }.thenBy { it.name.lowercase() }
            SortMode.NAME_DESC -> compareBy<VfsNode> { !it.isDirectory }.thenByDescending { it.name.lowercase() }
            SortMode.SIZE_DESC -> compareBy<VfsNode> { !it.isDirectory }.thenByDescending { it.size }
            SortMode.DATE_DESC -> compareBy<VfsNode> { !it.isDirectory }.thenByDescending { it.lastModified }
        }
        return entries.sortedWith(comparator)
    }

    fun canNavigateUp(side: PaneSide = _uiState.value.activePane): Boolean =
        vfsManager.parentOf(_uiState.value.paneState(side).uri) != null

    fun toggleFilter() {
        _uiState.update {
            val nextVisible = !it.isFilterVisible
            it.copy(
                isFilterVisible = nextVisible,
                filterQuery = if (nextVisible) it.filterQuery else ""
            )
        }
    }

    fun openFilter() {
        _uiState.update { it.copy(isFilterVisible = true) }
    }

    fun updateFilterQuery(query: String) {
        _uiState.update { it.copy(filterQuery = query) }
    }

    fun bookmarkCurrentDirectory() {
        val currentUri = _uiState.value.activePaneState.uri
        val name = currentUri.displayPath().trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        addBookmark(VfsNode(uri = currentUri, name = name, isDirectory = true))
    }

    // --- Search ---

    fun openSearch() {
        _uiState.update {
            it.copy(
                showSearch = true,
                searchHistory = searchHistoryStore.load()
            )
        }
    }

    fun closeSearch() {
        stopSearch()
        _uiState.update { it.copy(showSearch = false) }
    }

    fun startSearch(request: SearchRequest) {
        stopSearch()
        val recordedQuery = request.nameQuery.ifBlank { request.contentQuery }
        val updatedHistory = searchHistoryStore.record(recordedQuery)
        _uiState.update {
            it.copy(
                searchHistory = updatedHistory,
                searchProgress = SearchProgressState(isRunning = true)
            )
        }
        searchJob = viewModelScope.launch {
            runCatching {
                searchEngine.search(request).collect { progress ->
                    _uiState.update { it.copy(searchProgress = progress) }
                }
            }.onFailure { err ->
                val msg = if (err is PatternSyntaxException) {
                    getApplication<Application>().getString(R.string.search_invalid_regex)
                } else {
                    err.message ?: "Error"
                }
                _uiState.update {
                    it.copy(searchProgress = it.searchProgress.copy(isRunning = false, error = msg))
                }
            }
        }
    }

    fun stopSearch() {
        searchJob?.cancel()
        searchJob = null
        _uiState.update {
            it.copy(searchProgress = it.searchProgress.copy(isRunning = false))
        }
    }

    fun clearSearchHistory() {
        searchHistoryStore.clear()
        _uiState.update { it.copy(searchHistory = emptyList()) }
    }

    fun openSearchHit(hit: SearchHit) {
        val side = _uiState.value.activePane
        val node = hit.node

        if (node.isBrokenSymlink) {
            emitString(R.string.msg_broken_symlink)
            return
        }

        if (node.isDirectory || node.isParentEntry) {
            closeSearch()
            navigate(side, node.uri)
            return
        }

        val opener = fileOpenerRegistry.findDefaultOpener(node)
        if (opener != null) {
            openWithOpener(side, node, opener)
        } else {
            _uiState.update { it.copy(dialog = FileDialogState.OpenWith(side, node)) }
        }
    }

    // --- Archive Password & SSH Auth ---

    val pendingArchivePassword = ArchivePasswordManager.pendingPrompt

    fun submitArchivePassword(password: String) = ArchivePasswordManager.submitPassword(password)
    fun cancelArchivePassword() = ArchivePasswordManager.cancelPrompt()

    val sshAuthSession = SshAuthInteractionManager.session

    fun submitSshHostKeyDecision(trust: Boolean) = SshAuthInteractionManager.submitHostKeyDecision(trust)
    fun submitSshAuthChallenge(answers: Array<String>) = SshAuthInteractionManager.submitChallenge(answers)
    fun cancelSshAuth() = SshAuthInteractionManager.cancelCurrent()
    fun removeKnownSshHost(hostKeyId: String) = sshKnownHostsStore.remove(hostKeyId)
    fun clearKnownSshHosts() = sshKnownHostsStore.clear()

    // --- Recycle Bin / Trash ---

    fun setTrashEnabled(enabled: Boolean) {
        prefs.trashEnabled = enabled
        _uiState.update {
            it.copy(
                trashEnabled = enabled,
                showTrash = enabled && it.showTrash
            )
        }
        if (enabled) refreshTrash()
    }

    fun openTrash() {
        if (!_uiState.value.trashEnabled) return
        _uiState.update { it.copy(showTrash = true) }
        refreshTrash()
    }

    fun closeTrash() {
        _uiState.update { it.copy(showTrash = false) }
        refreshAll(showSpinner = false)
    }

    fun buildTrashStorageRoots(): List<TrashStorageRoot> {
        val state = _uiState.value
        val app = getApplication<Application>()
        val internalLabel = app.getString(R.string.bookmark_internal_storage)
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath

        return buildList {
            add(
                TrashStorageRoot(
                    id = "internal",
                    label = internalLabel,
                    rootUri = VfsUri.local(primaryRoot)
                )
            )
            state.detectedExternalStorages.forEach { storage ->
                val boundSaf = state.mountedStorages.firstOrNull { mount ->
                    ExternalStorageMonitor.isSafMountForVolumeRoot(storage, mount)
                }
                when {
                    storage.canAccessDirectly -> add(
                        TrashStorageRoot(
                            id = "ext:${storage.id}",
                            label = storage.label,
                            rootUri = storage.vfsUri
                        )
                    )
                    boundSaf != null -> add(
                        TrashStorageRoot(
                            id = "saf:${boundSaf.treeUri}",
                            label = storage.label,
                            rootUri = boundSaf.rootVfsUri
                        )
                    )
                }
            }
            state.mountedStorages.forEach { mount ->
                val alreadyBound = state.detectedExternalStorages.any { detected ->
                    ExternalStorageMonitor.isSafMountForVolumeRoot(detected, mount)
                }
                if (!alreadyBound) {
                    add(
                        TrashStorageRoot(
                            id = "saf:${mount.treeUri}",
                            label = mount.label,
                            rootUri = mount.rootVfsUri
                        )
                    )
                }
            }
            // Support local /data partitions when running with Root backend (remote is never added)
            if (backendManager.currentMode == BackendMode.ROOT) {
                add(
                    TrashStorageRoot(
                        id = "data",
                        label = "/data",
                        rootUri = VfsUri.local("/data")
                    )
                )
            }
        }
    }

    fun canMoveToTrash(targets: List<VfsNode>): Boolean =
        _uiState.value.trashEnabled && trashManager.canUseTrash(targets, buildTrashStorageRoots())

    fun refreshTrash() {
        if (!_uiState.value.trashEnabled) return
        val roots = buildTrashStorageRoots()
        _uiState.update { it.copy(isTrashLoading = true) }
        viewModelScope.launch {
            val entries = runCatching { trashManager.listEntries(roots) }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    trashEntries = entries,
                    isTrashLoading = false
                )
            }
        }
    }

    fun moveToTrash(targets: List<VfsNode>) {
        if (targets.isEmpty()) return
        dismissDialog()
        exitMultiSelect()
        val roots = buildTrashStorageRoots()
        if (!trashManager.canUseTrash(targets, roots)) {
            deleteEntries(targets)
            return
        }
        launchFileTask(
            titleRes = R.string.trash_task_moving,
            refreshTrashOnFailure = true,
            onComplete = {
                textEditorSession.pruneDeletedBuffers()
                refreshAll(showSpinner = false)
                refreshTrash()
                emitString(R.string.trash_msg_moved)
            }
        ) { report ->
            val totalBytes = vfsManager.calculateTotalBytes(targets)
            var currentIndex = 0
            val onProgress = byteProgressReporter(totalBytes, targets.size, report) { currentIndex }
            for ([index, node] in targets.withIndex()) {
                currentIndex = index
                trashManager.moveToTrash(node, roots, onProgress)
            }
        }
    }

    fun restoreTrashEntries(entries: List<TrashEntry>) {
        if (entries.isEmpty()) return
        launchFileTask(
            titleRes = R.string.trash_task_restoring,
            refreshAllOnFailure = false,
            refreshTrashOnFailure = true,
            onComplete = {
                refreshTrash()
                refreshAll(showSpinner = false)
                emitString(R.string.trash_msg_restored)
            }
        ) { report ->
            val conflictSession = ConflictSession()
            val totalBytes = entries.sumOf { it.size.coerceAtLeast(0L) }
            var currentIndex = 0
            val onProgress = byteProgressReporter(totalBytes, entries.size, report) { currentIndex }
            for ([index, entry] in entries.withIndex()) {
                currentIndex = index
                trashManager.restore(entry, conflictSession, onProgress)
            }
        }
    }

    fun deleteTrashEntriesPermanently(entries: List<TrashEntry>) {
        if (entries.isEmpty()) return
        launchFileTask(
            titleRes = R.string.task_deleting,
            refreshAllOnFailure = false,
            refreshTrashOnFailure = true,
            onComplete = {
                textEditorSession.pruneDeletedBuffers()
                refreshTrash()
            }
        ) { report ->
            entries.forEachIndexed { index, entry ->
                report(
                    OperationProgress(
                        currentItem = entry.name,
                        completedBytes = 0L,
                        totalBytes = 0L,
                        completedItems = index,
                        totalItems = entries.size
                    )
                )
                trashManager.deletePermanently(entry)
            }
        }
    }

    override fun onCleared() {
        thumbnailLoader.clear()
        externalStorageMonitor.stopObserving()
        stopSearch()
        textEditorSession.persistNow()
        SshAuthInteractionManager.cancelCurrent()
        ArchivePasswordManager.clearSession()
        val cacheDir = getApplication<Application>().cacheDir
        Thread {
            SharedUriPathResolver.cleanupTempDir(cacheDir)
        }.start()
    }
}