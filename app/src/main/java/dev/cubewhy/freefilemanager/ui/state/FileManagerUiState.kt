package dev.cubewhy.freefilemanager.ui.state

import dev.cubewhy.freefilemanager.archive.ArchiveUtils
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.editor.EditorThemeSettings
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.ui.components.QuickSheetTab
import dev.cubewhy.freefilemanager.util.GitHubRelease
import dev.cubewhy.freefilemanager.vfs.Bookmark
import dev.cubewhy.freefilemanager.vfs.DetectedExternalStorage
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
import dev.cubewhy.freefilemanager.vfs.MountedStorage
import dev.cubewhy.freefilemanager.vfs.TrashEntry
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.vfs.remote.RemoteStorageConfig
import dev.cubewhy.freefilemanager.viewer.ViewerOpener


enum class PaneSide {
    LEFT, RIGHT;

    fun opposite(): PaneSide = if (this == LEFT) RIGHT else LEFT
}

enum class SortMode {
    NAME_ASC, NAME_DESC, SIZE_DESC, DATE_DESC
}

data class HighlightRequest(
    val uris: Set<VfsUri>,
    val token: Long = System.nanoTime()
)

data class ScrollPosition(
    val index: Int = 0,
    val offset: Int = 0
)

data class PaneState(
    val instanceId: Int,
    val uri: VfsUri,
    val entriesUri: VfsUri = uri,
    val entries: List<VfsNode> = emptyList(),
    val backStack: List<VfsUri> = emptyList(),
    val forwardStack: List<VfsUri> = emptyList(),
    val folderCount: Int = 0,
    val fileCount: Int = 0,
    val diskUsage: DiskUsage? = null,
    val isRefreshing: Boolean = false,
    val isLoading: Boolean = false,
    val isNavigating: Boolean = false,
    val selectedUris: Set<VfsUri> = emptySet(),
    val highlightRequest: HighlightRequest? = null,
    val initialScroll: ScrollPosition = ScrollPosition(),
    val error: String? = null
) {
    val canGoBack: Boolean get() = backStack.isNotEmpty()
    val canGoForward: Boolean get() = forwardStack.isNotEmpty()
}

data class ActiveViewer(
    val node: VfsNode,
    val opener: ViewerOpener,
    val siblings: List<VfsNode> = emptyList()
)

data class ContextSheetTarget(
    val pane: PaneSide,
    val node: VfsNode
)

sealed interface ExternalStorageEntry {
    val orderKey: String

    data class Detected(val storage: DetectedExternalStorage) : ExternalStorageEntry {
        override val orderKey: String get() = "detected:${storage.id}"
    }

    data class ManualSaf(val storage: MountedStorage) : ExternalStorageEntry {
        override val orderKey: String get() = "saf:${storage.treeUri}"
    }
}

sealed interface FileDialogState {
    data object None : FileDialogState
    data class Create(val pane: PaneSide) : FileDialogState
    data class DeleteConfirm(
        val pane: PaneSide,
        val targets: List<VfsNode>,
        val forcePermanent: Boolean = false
    ) : FileDialogState
    data class OpenWith(val pane: PaneSide, val node: VfsNode) : FileDialogState
    data class Compress(val pane: PaneSide, val targets: List<VfsNode>) : FileDialogState
    data object Sort : FileDialogState
    data class Chmod(val node: VfsNode) : FileDialogState
    data class GoToPath(val pane: PaneSide, val initialPath: String) : FileDialogState
    data class Rename(val pane: PaneSide, val node: VfsNode) : FileDialogState
    data class CreateSymlink(
        val pane: PaneSide,
        val initialTargetPath: String = "",
        val initialLinkName: String = ""
    ) : FileDialogState

    data class RemoteStorageEditor(val editing: RemoteStorageConfig? = null) : FileDialogState
    data class Checksum(val node: VfsNode) : FileDialogState
    data class ExtractArchive(
        val pane: PaneSide,
        val archiveRootUri: VfsUri,
        val initialDestUri: VfsUri
    ) : FileDialogState
}

data class PendingAppUpdate(
    val currentVersion: String,
    val release: GitHubRelease
)

enum class BackButtonBehavior {
    HISTORY_STACK,
    PARENT_DIRECTORY
}

data class FileManagerUiState(
    val layoutMode: WorkspaceLayoutMode = WorkspaceLayoutMode.DUAL_PANE,
    val activePane: PaneSide = PaneSide.LEFT,
    val leftPane: PaneState,
    val rightPane: PaneState,
    val tabs: List<PaneState> = emptyList(),
    val activeTabId: Int = -1,
    val pendingQueue: PendingQueueState = PendingQueueState(),
    val showPendingQueueSheet: Boolean = false,
    val leftHomeUri: VfsUri,
    val rightHomeUri: VfsUri,
    val sortMode: SortMode = SortMode.NAME_ASC,
    val showHidden: Boolean = false,
    val isMultiSelectMode: Boolean = false,
    val isFilterVisible: Boolean = false,
    val filterQuery: String = "",
    val backendMode: BackendMode = BackendMode.NO_ROOT,
    val backendAvailability: Map<BackendMode, Boolean> = emptyMap(),
    val bookmarks: List<Bookmark> = emptyList(),
    val backButtonBehavior: BackButtonBehavior = BackButtonBehavior.HISTORY_STACK,
    val contextSheet: ContextSheetTarget? = null,
    val dialog: FileDialogState = FileDialogState.None,
    val activeViewer: ActiveViewer? = null,
    val showSettings: Boolean = false,
    val showSearch: Boolean = false,
    val searchHistory: List<String> = emptyList(),
    val searchProgress: SearchProgressState = SearchProgressState(),
    val editorThemeSettings: EditorThemeSettings = EditorThemeSettings(),
    val mountedStorages: List<MountedStorage> = emptyList(),
    val partitionUsages: Map<VfsUri, DiskUsage> = emptyMap(),
    val navigationHistory: List<VfsUri> = emptyList(),
    val showQuickSheet: Boolean = false,
    val quickSheetInitialTab: QuickSheetTab = QuickSheetTab.HISTORY,
    val quickSheetPreselectedBookmark: VfsUri? = null,
    val lastQuickSheetTab: QuickSheetTab = QuickSheetTab.HISTORY,
    val detectedExternalStorages: List<DetectedExternalStorage> = emptyList(),
    val externalStorageOrder: List<String> = emptyList(),
    val remoteStorages: List<RemoteStorageConfig> = emptyList(),
    val calculateChecksumRemotely: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val isCheckingUpdate: Boolean = false,
    val pendingUpdate: PendingAppUpdate? = null,
    val showServer: Boolean = false,
    val customSuPath: String = "",
    val autoBackupOnSave: Boolean = false,
    val autoBackupOnRemote: Boolean = false,
    val remoteSearchEnabled: Boolean = true,
    val multithreadedCompression: Boolean = true,
    val maxCompressionThreads: Int = ArchiveUtils.maxWorkerCount(),
    val compressionThreads: Int = ArchiveUtils.defaultWorkerCount(),
    val trashEnabled: Boolean = false,
    val showTrash: Boolean = false,
    val trashEntries: List<TrashEntry> = emptyList(),
    val isTrashLoading: Boolean = false,
) {
    val orderedExternalStorages: List<ExternalStorageEntry>
        get() {
            val manualOnlySafMounts = mountedStorages.filterNot { mount ->
                detectedExternalStorages.any { detected ->
                    ExternalStorageMonitor.isSafMountForVolumeRoot(detected, mount)
                }
            }
            val entries: List<ExternalStorageEntry> =
                detectedExternalStorages.map { ExternalStorageEntry.Detected(it) } +
                        manualOnlySafMounts.map { ExternalStorageEntry.ManualSaf(it) }
            if (externalStorageOrder.isEmpty()) return entries
            val rankMap = externalStorageOrder.withIndex().associate { it.value to it.index }
            return entries.withIndex()
                .sortedWith(
                    compareBy<IndexedValue<ExternalStorageEntry>> {
                        rankMap[it.value.orderKey] ?: Int.MAX_VALUE
                    }.thenBy { it.index }
                )
                .map { it.value }
        }

    val activeTabState: PaneState?
        get() = tabs.firstOrNull { it.instanceId == activeTabId } ?: tabs.firstOrNull()

    fun paneStateById(instanceId: Int): PaneState? = when {
        leftPane.instanceId == instanceId -> leftPane
        rightPane.instanceId == instanceId -> rightPane
        else -> tabs.firstOrNull { it.instanceId == instanceId }
    }

    fun paneState(side: PaneSide): PaneState {
        if (layoutMode == WorkspaceLayoutMode.TABBED) {
            return activeTabState ?: leftPane
        }
        return if (side == PaneSide.LEFT) leftPane else rightPane
    }

    val activePaneState: PaneState get() = paneState(activePane)

    fun homeUri(side: PaneSide): VfsUri {
        if (layoutMode == WorkspaceLayoutMode.TABBED) return leftHomeUri
        return if (side == PaneSide.LEFT) leftHomeUri else rightHomeUri
    }

    val activeHomeUri: VfsUri get() = homeUri(activePane)

    fun replacePane(updated: PaneState): FileManagerUiState = when {
        leftPane.instanceId == updated.instanceId -> copy(leftPane = updated)
        rightPane.instanceId == updated.instanceId -> copy(rightPane = updated)
        tabs.any { it.instanceId == updated.instanceId } -> copy(
            tabs = tabs.map { if (it.instanceId == updated.instanceId) updated else it }
        )

        else -> this
    }

    fun displayedPaneState(side: PaneSide): PaneState {
        val raw = paneState(side)
        if (!isFilterVisible || filterQuery.isBlank()) return raw
        if (layoutMode == WorkspaceLayoutMode.DUAL_PANE && side != activePane) return raw
        val q = filterQuery.trim()
        return raw.copy(
            entries = raw.entries.filter {
                it.isParentEntry || it.name.contains(q, ignoreCase = true)
            }
        )
    }

    fun displayedTabState(tab: PaneState): PaneState {
        if (!isFilterVisible || filterQuery.isBlank() || tab.instanceId != activeTabId) return tab
        val q = filterQuery.trim()
        return tab.copy(
            entries = tab.entries.filter {
                it.isParentEntry || it.name.contains(q, ignoreCase = true)
            }
        )
    }
}