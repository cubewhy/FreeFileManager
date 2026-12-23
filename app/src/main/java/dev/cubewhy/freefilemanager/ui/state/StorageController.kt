package dev.cubewhy.freefilemanager.ui.state

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.backend.BackendManager
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.vfs.DetectedExternalStorage
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.ExternalStorageMonitor
import dev.cubewhy.freefilemanager.vfs.MountedStorage
import dev.cubewhy.freefilemanager.vfs.MountedStorageStore
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.vfs.remote.RemoteStorageConfig
import dev.cubewhy.freefilemanager.vfs.remote.RemoteStorageStore
import dev.cubewhy.freefilemanager.vfs.remote.RemoteVfsProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StorageUiState(
    val detectedExternalStorages: List<DetectedExternalStorage> = emptyList(),
    val mountedStorages: List<MountedStorage> = emptyList(),
    val externalStorageOrder: List<String> = emptyList(),
    val remoteStorages: List<RemoteStorageConfig> = emptyList(),
    val partitionUsages: Map<VfsUri, DiskUsage> = emptyMap()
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
}

class StorageController internal constructor(
    private val application: Application,
    private val vfsManager: VfsManager,
    private val backendManager: BackendManager,
    private val mountedStorageStore: MountedStorageStore,
    private val remoteStorageStore: RemoteStorageStore,
    private val remoteVfsProvider: RemoteVfsProvider,
    private val prefs: FileManagerPrefs,
    private val scope: CoroutineScope,
    private val onDismissDialog: () -> Unit,
    private val onNavigateActivePane: (VfsUri) -> Unit,
    private val onRefreshAll: () -> Unit,
    private val onRefreshTrashIfEnabled: () -> Unit,
    private val onStorageInvalidated: (isInvalid: (VfsUri) -> Boolean) -> Unit,
    private val onEmitMessage: (String) -> Unit,
    private val onEmitString: (Int) -> Unit
) {
    private val externalStorageMonitor = ExternalStorageMonitor(application)

    private val _state = MutableStateFlow(
        StorageUiState(
            mountedStorages = mountedStorageStore.load(),
            externalStorageOrder = prefs.loadExternalStorageOrder(),
            remoteStorages = remoteStorageStore.load()
        )
    )
    val state: StateFlow<StorageUiState> = _state.asStateFlow()

    fun start() {
        externalStorageMonitor.startObserving {
            refreshExternalStorages(notifyChanges = true)
        }
        refreshExternalStorages(notifyChanges = false)
        pruneDeadExternalStorages()
        refreshDrawerDiskUsages()
    }

    fun stop() {
        externalStorageMonitor.stopObserving()
    }

    fun refreshDrawerDiskUsages() {
        val storageRoot = VfsUri.local(Environment.getExternalStorageDirectory().absolutePath)
        val rootFs = VfsUri.local("/")
        val current = _state.value
        val detectedUris = current.detectedExternalStorages.map { it.vfsUri }
        val mountUris = current.mountedStorages.map { it.rootVfsUri }
        val targets = (listOf(storageRoot, rootFs) + detectedUris + mountUris).distinct()

        scope.launch(Dispatchers.IO) {
            val usages = linkedMapOf<VfsUri, DiskUsage>()
            for (uri in targets) {
                runCatching { vfsManager.diskUsage(uri) }.getOrNull()?.let { usages[uri] = it }
            }
            _state.update { it.copy(partitionUsages = usages) }
        }
    }

    fun refreshExternalStorages(notifyChanges: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            val previousDetected = _state.value.detectedExternalStorages
            val isPrivileged = backendManager.currentMode != BackendMode.NO_ROOT
            val currentDetected = externalStorageMonitor.scan(isPrivileged)
            val aliveSafMounts = mountedStorageStore.pruneDeadMounts()

            val prevById = previousDetected.associateBy { it.id }
            val currById = currentDetected.associateBy { it.id }
            val added = currentDetected.filter { it.id !in prevById }
            val removed = previousDetected.filter { it.id !in currById }
            val removedPaths = removed.map { it.path }
            val aliveSafUris = aliveSafMounts.map { it.treeUri }.toSet()

            _state.update {
                it.copy(
                    detectedExternalStorages = currentDetected,
                    mountedStorages = aliveSafMounts
                )
            }
            onStorageInvalidated { isUriUnderRemovedStorage(it, aliveSafUris, removedPaths) }
            refreshDrawerDiskUsages()

            if (added.isNotEmpty() || removed.isNotEmpty()) {
                onRefreshTrashIfEnabled()
            }

            if (notifyChanges) {
                added.forEach { vol ->
                    onEmitMessage(application.getString(R.string.msg_external_storage_connected, vol.label))
                }
                removed.forEach { vol ->
                    onEmitMessage(application.getString(R.string.msg_external_storage_removed, vol.label))
                }
            }
        }
    }

    fun openDetectedExternalStorage(storage: DetectedExternalStorage): Intent? {
        if (storage.canAccessDirectly) {
            onNavigateActivePane(storage.vfsUri)
            return null
        }
        val boundSaf = _state.value.mountedStorages.firstOrNull { mount ->
            ExternalStorageMonitor.isSafMountForVolumeRoot(storage, mount)
        }
        if (boundSaf != null) {
            onNavigateActivePane(boundSaf.rootVfsUri)
            return null
        }
        return externalStorageMonitor.createSafGrantIntent(storage)
    }

    fun pruneDeadExternalStorages() {
        scope.launch(Dispatchers.IO) {
            val alive = mountedStorageStore.pruneDeadMounts()
            val aliveUris = alive.map { it.treeUri }.toSet()
            _state.update { it.copy(mountedStorages = alive) }
            onStorageInvalidated { isUriUnderRemovedMount(it, aliveUris) }
        }
    }

    fun mountExternalStorage(treeUri: Uri) {
        scope.launch(Dispatchers.IO) {
            val mounted = mountedStorageStore.add(treeUri)
            if (mounted == null) {
                onEmitString(R.string.msg_external_mount_failed)
                return@launch
            }
            val updated = mountedStorageStore.load()
            _state.update { it.copy(mountedStorages = updated) }
            onRefreshTrashIfEnabled()
            onEmitString(R.string.msg_external_mounted)
            onNavigateActivePane(mounted.rootVfsUri)
        }
    }

    fun unmountExternalStorage(storage: MountedStorage) {
        scope.launch(Dispatchers.IO) {
            val updated = mountedStorageStore.remove(storage.treeUri)
            val aliveUris = updated.map { it.treeUri }.toSet()
            _state.update { it.copy(mountedStorages = updated) }
            onStorageInvalidated { isUriUnderRemovedMount(it, aliveUris) }
            onRefreshTrashIfEnabled()
            onEmitString(R.string.msg_external_unmounted)
        }
    }

    fun reorderExternalStorages(reordered: List<ExternalStorageEntry>) {
        val activeKeys = reordered.map { it.orderKey }
        val activeKeySet = activeKeys.toSet()
        val existingOrder = _state.value.externalStorageOrder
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
        val currentMounts = _state.value.mountedStorages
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

        _state.update {
            it.copy(
                externalStorageOrder = mergedOrder,
                mountedStorages = reorderedMounts
            )
        }

        if (manualSafUris.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                mountedStorageStore.reorder(reorderedMounts.map { it.treeUri })
            }
        }
    }

    suspend fun testRemoteStorage(config: RemoteStorageConfig): Result<Unit> = runCatching {
        remoteVfsProvider.testConnection(config)
    }

    fun saveRemoteStorage(config: RemoteStorageConfig) {
        val isNew = _state.value.remoteStorages.none { it.id == config.id }
        onDismissDialog()
        scope.launch(Dispatchers.IO) {
            remoteVfsProvider.invalidateClient(config.id)
            val updated = remoteStorageStore.saveOrUpdate(config)
            _state.update { it.copy(remoteStorages = updated) }
            onEmitString(if (isNew) R.string.msg_remote_added else R.string.msg_remote_updated)
            if (isNew) {
                onNavigateActivePane(config.rootVfsUri)
            } else {
                onRefreshAll()
            }
        }
    }

    fun removeRemoteStorage(config: RemoteStorageConfig) {
        onDismissDialog()
        scope.launch(Dispatchers.IO) {
            remoteVfsProvider.invalidateClient(config.id)
            val updated = remoteStorageStore.remove(config.id)
            _state.update { it.copy(remoteStorages = updated) }
            onStorageInvalidated { isUriUnderRemoteConfig(it, config.id) }
            onEmitString(R.string.msg_remote_removed)
        }
    }

    fun reorderRemoteStorages(reordered: List<RemoteStorageConfig>) {
        val orderedIds = reordered.map { it.id }
        if (orderedIds == _state.value.remoteStorages.map { it.id }) return
        _state.update { it.copy(remoteStorages = reordered) }
        scope.launch(Dispatchers.IO) {
            val persisted = remoteStorageStore.reorder(orderedIds)
            _state.update { it.copy(remoteStorages = persisted) }
        }
    }

    private fun isUriUnderRemoteConfig(uri: VfsUri, configId: String): Boolean =
        uri.scheme == VfsUri.SCHEME_REMOTE && uri.path.substringBefore('/') == configId

    private fun isUriUnderRemovedMount(uri: VfsUri, aliveTreeUris: Set<String>): Boolean {
        if (uri.scheme != VfsUri.SCHEME_SAF) return false
        val encodedTree = uri.path.substringBefore('/')
        val decodedTree = Uri.decode(encodedTree)
        return decodedTree !in aliveTreeUris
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
}