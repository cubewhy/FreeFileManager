package dev.cubewhy.freefilemanager.ui.state

import android.app.Application
import android.os.Environment
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.OperationProgress
import dev.cubewhy.freefilemanager.backend.BackendManager
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.task.ConflictSession
import dev.cubewhy.freefilemanager.task.FileTaskManager
import dev.cubewhy.freefilemanager.vfs.DetectedExternalStorage
import dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
import dev.cubewhy.freefilemanager.vfs.MountedStorage
import dev.cubewhy.freefilemanager.vfs.TrashEntry
import dev.cubewhy.freefilemanager.vfs.TrashManager
import dev.cubewhy.freefilemanager.vfs.TrashStorageRoot
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrashUiState(
    val enabled: Boolean = false,
    val isVisible: Boolean = false,
    val entries: List<TrashEntry> = emptyList(),
    val isLoading: Boolean = false
)

class TrashController internal constructor(
    private val application: Application,
    private val vfsManager: VfsManager,
    private val backendManager: BackendManager,
    private val prefs: FileManagerPrefs,
    private val scope: CoroutineScope,
    private val detectedExternalStorages: () -> List<DetectedExternalStorage>,
    private val mountedStorages: () -> List<MountedStorage>,
    private val onDismissDialog: () -> Unit,
    private val onExitMultiSelect: () -> Unit,
    private val onPruneDeletedBuffers: () -> Unit,
    private val onRefreshPanes: () -> Unit,
    private val onFallbackDelete: (List<VfsNode>) -> Unit,
    private val onEmitMessage: (String) -> Unit,
    private val onEmitString: (Int) -> Unit
) {
    private val trashManager = TrashManager(vfsManager)

    private val _state = MutableStateFlow(TrashUiState(enabled = prefs.trashEnabled))
    val state: StateFlow<TrashUiState> = _state.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.trashEnabled = enabled
        _state.update {
            it.copy(
                enabled = enabled,
                isVisible = enabled && it.isVisible
            )
        }
        if (enabled) refresh()
    }

    fun open() {
        if (!_state.value.enabled) return
        _state.update { it.copy(isVisible = true) }
        refresh()
    }

    fun close() {
        _state.update { it.copy(isVisible = false) }
        onRefreshPanes()
    }

    fun refreshIfEnabled() {
        if (_state.value.enabled) refresh()
    }

    fun refresh() {
        if (!_state.value.enabled) return
        val roots = buildStorageRoots()
        _state.update { it.copy(isLoading = true) }
        scope.launch {
            val entries = runCatching { trashManager.listEntries(roots) }.getOrDefault(emptyList())
            _state.update { it.copy(entries = entries, isLoading = false) }
        }
    }

    fun buildStorageRoots(): List<TrashStorageRoot> {
        val detected = detectedExternalStorages()
        val mounted = mountedStorages()
        val internalLabel = application.getString(R.string.bookmark_internal_storage)
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath

        return buildList {
            add(
                TrashStorageRoot(
                    id = "internal",
                    label = internalLabel,
                    rootUri = VfsUri.local(primaryRoot)
                )
            )
            detected.forEach { storage ->
                val boundSaf = mounted.firstOrNull { mount ->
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
            mounted.forEach { mount ->
                val alreadyBound = detected.any { storage ->
                    ExternalStorageMonitor.isSafMountForVolumeRoot(storage, mount)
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
        _state.value.enabled && trashManager.canUseTrash(targets, buildStorageRoots())

    fun moveToTrash(targets: List<VfsNode>) {
        if (targets.isEmpty()) return
        onDismissDialog()
        onExitMultiSelect()
        val roots = buildStorageRoots()
        if (!trashManager.canUseTrash(targets, roots)) {
            onFallbackDelete(targets)
            return
        }
        launchTrashTask(
            titleRes = R.string.trash_task_moving,
            refreshPanesOnFailure = true,
            onComplete = {
                onPruneDeletedBuffers()
                onRefreshPanes()
                refresh()
                onEmitString(R.string.trash_msg_moved)
            }
        ) { report ->
            val totalBytes = vfsManager.calculateTotalBytes(targets)
            var doneBytes = 0L
            for ((index, node) in targets.withIndex()) {
                trashManager.moveToTrash(node, roots) { name, delta ->
                    doneBytes += delta
                    report(
                        OperationProgress(
                            currentItem = name,
                            completedBytes = doneBytes,
                            totalBytes = totalBytes,
                            completedItems = index,
                            totalItems = targets.size
                        )
                    )
                }
            }
        }
    }

    fun restore(entries: List<TrashEntry>) {
        if (entries.isEmpty()) return
        launchTrashTask(
            titleRes = R.string.trash_task_restoring,
            refreshPanesOnFailure = false,
            onComplete = {
                refresh()
                onRefreshPanes()
                onEmitString(R.string.trash_msg_restored)
            }
        ) { report ->
            val conflictSession = ConflictSession()
            val totalBytes = entries.sumOf { it.size.coerceAtLeast(0L) }
            var doneBytes = 0L
            for ((index, entry) in entries.withIndex()) {
                trashManager.restore(entry, conflictSession) { name, delta ->
                    doneBytes += delta
                    report(
                        OperationProgress(
                            currentItem = name,
                            completedBytes = doneBytes,
                            totalBytes = totalBytes,
                            completedItems = index,
                            totalItems = entries.size
                        )
                    )
                }
            }
        }
    }

    fun deletePermanently(entries: List<TrashEntry>) {
        if (entries.isEmpty()) return
        launchTrashTask(
            titleRes = R.string.task_deleting,
            refreshPanesOnFailure = false,
            onComplete = {
                onPruneDeletedBuffers()
                refresh()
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

    private fun launchTrashTask(
        titleRes: Int,
        refreshPanesOnFailure: Boolean,
        onComplete: () -> Unit,
        block: suspend ((OperationProgress) -> Unit) -> Unit
    ) {
        FileTaskManager.launchTask(
            context = application,
            title = application.getString(titleRes),
            onComplete = onComplete,
            onError = { err ->
                if (refreshPanesOnFailure) onRefreshPanes()
                refresh()
                onEmitMessage(err.message ?: "Error")
            },
            onCancelled = {
                if (refreshPanesOnFailure) onRefreshPanes()
                refresh()
                onEmitString(R.string.task_cancelled)
            },
            block = block
        )
    }
}