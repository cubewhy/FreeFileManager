package dev.cubewhy.freefilemanager.ui.state

import android.app.Application
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.ArchiveBackend
import dev.cubewhy.freefilemanager.archive.CompressionAlgorithm
import dev.cubewhy.freefilemanager.archive.CompressionRequest
import dev.cubewhy.freefilemanager.archive.OperationProgress
import dev.cubewhy.freefilemanager.task.ConflictSession
import dev.cubewhy.freefilemanager.task.FileTaskManager
import dev.cubewhy.freefilemanager.ui.components.resolveVfsPathInput
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import dev.cubewhy.freefilemanager.util.ChecksumCalculator
import dev.cubewhy.freefilemanager.util.ChecksumResult
import dev.cubewhy.freefilemanager.util.SystemFileActions
import dev.cubewhy.freefilemanager.vfs.CreatePathCheck
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.Collections

data class FileOpsUiState(
    val pendingQueue: PendingQueueState = PendingQueueState(),
    val showPendingQueueSheet: Boolean = false
)

class FileOpsController internal constructor(
    private val application: Application,
    private val vfsManager: VfsManager,
    private val scope: CoroutineScope,
    private val uiState: () -> FileManagerUiState,
    private val onDismissDialog: () -> Unit,
    private val onDismissContextSheet: () -> Unit,
    private val onOpenDialog: (FileDialogState) -> Unit,
    private val onExitMultiSelect: () -> Unit,
    private val onPruneDeletedBuffers: () -> Unit,
    private val onRefreshAll: () -> Unit,
    private val onRefreshAffectedPanes: (
        affectedDirs: Set<VfsUri>,
        explicitIds: Set<Int>,
        highlightDestUri: VfsUri?,
        highlightUris: Set<VfsUri>
    ) -> Unit,
    private val onEmitMessage: (String) -> Unit,
    private val onEmitString: (Int) -> Unit
) {
    private val _state = MutableStateFlow(FileOpsUiState())
    val state: StateFlow<FileOpsUiState> = _state.asStateFlow()

    // --- Task Queue & Transfers ---

    fun copyAction(sourceSide: PaneSide, targets: List<VfsNode>) {
        if (uiState().layoutMode == WorkspaceLayoutMode.TABBED) {
            enqueueOperation(PendingOpType.COPY, sourceSide, targets)
        } else {
            transferToOppositePane(PendingOpType.COPY, sourceSide, targets)
        }
    }

    fun copyNodesTo(sources: List<VfsNode>, targetDir: VfsUri) {
        if (sources.isEmpty()) return
        if (!vfsManager.isWritable(targetDir)) {
            onEmitString(R.string.msg_read_only)
            return
        }

        val createdUris = Collections.synchronizedSet(linkedSetOf<VfsUri>())
        launchFileTask(
            titleRes = R.string.task_copying,
            onComplete = {
                onRefreshAffectedPanes(
                    setOf(targetDir),
                    emptySet(),
                    targetDir,
                    createdUris.toSet()
                )
            }
        ) { report ->
            val conflictSession = ConflictSession()
            val totalBytes = vfsManager.calculateTotalBytes(sources)
            var completedItems = 0
            val onProgress = byteProgressReporter(totalBytes, sources.size, report) { completedItems }

            for (node in sources) {
                val created = vfsManager.copyWithProgress(
                    source = node,
                    targetDir = targetDir,
                    conflictSession = conflictSession,
                    onProgress = onProgress
                )
                if (created != null) createdUris.add(created)
                completedItems++
            }
        }
    }

    fun copyNodeAs(source: VfsNode, targetDir: VfsUri, targetName: String) {
        val trimmed = targetName.trim()
        if (trimmed.isEmpty()) return
        if (!vfsManager.isWritable(targetDir)) {
            onEmitString(R.string.msg_read_only)
            return
        }

        var createdUri: VfsUri? = null
        launchFileTask(
            titleRes = R.string.task_copying,
            onComplete = {
                onRefreshAffectedPanes(
                    setOf(targetDir),
                    emptySet(),
                    targetDir,
                    setOfNotNull(createdUri)
                )
            }
        ) { report ->
            val totalBytes = if (source.isDirectory) {
                vfsManager.calculateTotalBytes(listOf(source))
            } else {
                source.size.coerceAtLeast(0L)
            }
            val onProgress = byteProgressReporter(totalBytes, 1, report) { 0 }
            createdUri = vfsManager.copyWithProgress(
                source = source,
                targetDir = targetDir,
                conflictSession = ConflictSession(),
                targetName = trimmed,
                overwriteExisting = true,
                onProgress = onProgress
            )
        }
    }

    fun moveAction(sourceSide: PaneSide, targets: List<VfsNode>) {
        if (uiState().layoutMode == WorkspaceLayoutMode.TABBED) {
            enqueueOperation(PendingOpType.MOVE, sourceSide, targets)
        } else {
            transferToOppositePane(PendingOpType.MOVE, sourceSide, targets)
        }
    }

    fun removePendingNode(operationId: Long, nodeUri: VfsUri) {
        _state.update { current ->
            val nextQueue = current.pendingQueue.removeNode(operationId, nodeUri)
            current.copy(
                pendingQueue = nextQueue,
                showPendingQueueSheet = !nextQueue.isEmpty && current.showPendingQueueSheet
            )
        }
    }

    fun clearPendingQueue() {
        _state.update {
            it.copy(
                pendingQueue = it.pendingQueue.clear(),
                showPendingQueueSheet = false
            )
        }
    }

    fun openPendingQueueSheet() {
        _state.update { it.copy(showPendingQueueSheet = true) }
    }

    fun dismissPendingQueueSheet() {
        _state.update { it.copy(showPendingQueueSheet = false) }
    }

    fun executePendingQueue() {
        val operations = _state.value.pendingQueue.items
        if (operations.isEmpty()) return

        val destUri = uiState().activePaneState.uri
        if (!vfsManager.isWritable(destUri)) {
            onEmitString(R.string.msg_read_only)
            return
        }

        _state.update {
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

    private fun enqueueOperation(
        type: PendingOpType,
        sourceSide: PaneSide,
        targets: List<VfsNode>
    ) {
        if (targets.isEmpty()) return
        val sourceDir = uiState().paneState(sourceSide).uri
        onDismissContextSheet()
        onExitMultiSelect()
        _state.update { current ->
            current.copy(pendingQueue = current.pendingQueue.enqueue(type, sourceDir, targets))
        }
        val msgRes = if (type == PendingOpType.COPY) R.string.msg_queued_copy else R.string.msg_queued_move
        onEmitMessage(application.getString(msgRes, targets.size))
    }

    private fun transferToOppositePane(
        type: PendingOpType,
        sourceSide: PaneSide,
        targets: List<VfsNode>
    ) {
        if (targets.isEmpty()) return
        val currentState = uiState()
        val sourcePane = currentState.paneState(sourceSide)
        val destUri = currentState.paneState(sourceSide.opposite()).uri
        onDismissContextSheet()
        onExitMultiSelect()
        if (!vfsManager.isWritable(destUri)) {
            onEmitString(R.string.msg_read_only)
            return
        }
        executeTransferOperations(
            operations = listOf(PendingFileOperation(0L, type, sourcePane.uri, targets)),
            destUri = destUri,
            sourceIdsToRefresh = setOf(sourcePane.instanceId)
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
                if (hasMove) onPruneDeletedBuffers()
                onRefreshAffectedPanes(affectedDirs, sourceIdsToRefresh, destUri, highlightedDestUris.toSet())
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
                            vfsManager.copyWithProgress(node, destUri, conflictSession, onProgress = onProgress)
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

    // --- Create, Rename, Delete, Chmod, Symlink ---

    suspend fun validateCreatePath(side: PaneSide, rawInput: String): CreatePathCheck {
        val parentUri = uiState().paneState(side).uri
        return runCatching { vfsManager.validateCreatePath(parentUri, rawInput) }
            .getOrDefault(CreatePathCheck.Available)
    }

    fun createEntry(side: PaneSide, rawInput: String, isDirectory: Boolean) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        val pane = uiState().paneState(side)
        onDismissDialog()
        scope.launch {
            runCatching {
                vfsManager.createNestedEntry(pane.uri, trimmed, isDirectory)
            }.onSuccess { result ->
                onRefreshAffectedPanes(
                    setOf(pane.uri),
                    setOf(pane.instanceId),
                    pane.uri,
                    setOfNotNull(result.topLevelUri)
                )
            }.onFailure {
                onEmitMessage(it.message ?: "Error")
            }
        }
    }

    fun renameEntry(side: PaneSide, node: VfsNode, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == node.name) {
            onDismissDialog()
            return
        }
        onDismissDialog()
        val pane = uiState().paneState(side)
        var renamedUri: VfsUri? = null

        launchFileTask(
            titleRes = R.string.task_renaming,
            onComplete = {
                onRefreshAffectedPanes(
                    setOf(pane.uri),
                    setOf(pane.instanceId),
                    pane.uri,
                    setOfNotNull(renamedUri)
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

    fun batchRenameEntries(side: PaneSide, renames: List<Pair<VfsNode, String>>) {
        val effective = renames
            .map { (node, name) -> node to name.trim() }
            .filter { (node, trimmed) -> trimmed.isNotEmpty() && trimmed != node.name }
        if (effective.isEmpty()) {
            onDismissDialog()
            return
        }
        onDismissDialog()
        onExitMultiSelect()
        val pane = uiState().paneState(side)
        val affectedDirs = (effective.mapNotNull { vfsManager.parentOf(it.first.uri) } + pane.uri).toSet()
        val renamedUris = mutableSetOf<VfsUri>()

        launchFileTask(
            titleRes = R.string.task_renaming,
            onComplete = {
                onRefreshAffectedPanes(
                    affectedDirs,
                    setOf(pane.instanceId),
                    pane.uri,
                    renamedUris
                )
            }
        ) { report ->
            val conflictSession = ConflictSession()
            val totalItems = effective.size
            val sourceNames = effective.map { it.first.name }.toSet()
            val needsStaging = effective.any { (node, target) ->
                target != node.name && target in sourceNames
            }

            val finalPairs: List<Pair<VfsNode, String>> = if (needsStaging) {
                val stamp = System.nanoTime()
                effective.mapIndexed { index, (node, targetName) ->
                    val tempName = ".ffm_batch_${stamp}_$index"
                    val stagedUri = vfsManager.renameWithProgress(
                        source = node,
                        requestedName = tempName,
                        conflictSession = conflictSession,
                        onProgress = { _, _ -> }
                    )
                    val stagedNode = if (stagedUri != null) {
                        node.copy(uri = stagedUri, name = tempName)
                    } else {
                        node
                    }
                    stagedNode to targetName
                }
            } else {
                effective
            }

            finalPairs.forEachIndexed { index, (node, targetName) ->
                report(
                    OperationProgress(
                        currentItem = targetName,
                        completedBytes = 0L,
                        totalBytes = 0L,
                        completedItems = index,
                        totalItems = totalItems
                    )
                )
                val resultUri = vfsManager.renameWithProgress(
                    source = node,
                    requestedName = targetName,
                    conflictSession = conflictSession,
                    onProgress = { _, _ -> }
                )
                if (resultUri != null) {
                    renamedUris.add(resultUri)
                }
            }
        }
    }

    fun deleteEntries(targets: List<VfsNode>) {
        if (targets.isEmpty()) return
        onDismissDialog()
        onExitMultiSelect()
        val affectedDirs = targets.mapNotNull { vfsManager.parentOf(it.uri) }.toSet()
        launchFileTask(
            titleRes = R.string.task_deleting,
            onComplete = {
                onPruneDeletedBuffers()
                onRefreshAffectedPanes(affectedDirs, emptySet(), null, emptySet())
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

    fun chmodEntry(node: VfsNode, mode: Int, recursive: Boolean) {
        onDismissDialog()
        scope.launch {
            runCatching {
                vfsManager.chmod(node.uri, mode, recursive)
                val updated = vfsManager.stat(node.uri)
                val isSymlink = updated?.permissions?.startsWith("l") == true
                val actualMode = updated?.octalMode?.toIntOrNull(8)
                if (!isSymlink && actualMode != null && (actualMode and 0xFFF) != (mode and 0xFFF)) {
                    onEmitString(R.string.msg_chmod_ignored_by_fs)
                }
            }.onSuccess {
                onRefreshAll()
            }.onFailure {
                onEmitMessage(it.message ?: "Error")
            }
        }
    }

    fun createSymlinkToOppositePane(sourceSide: PaneSide, node: VfsNode) {
        val currentState = uiState()
        if (currentState.layoutMode == WorkspaceLayoutMode.TABBED) {
            onDismissContextSheet()
            onOpenDialog(
                FileDialogState.CreateSymlink(
                    pane = sourceSide,
                    initialTargetPath = node.uri.path,
                    initialLinkName = node.name
                )
            )
            return
        }
        val destSide = sourceSide.opposite()
        val destUri = currentState.paneState(destSide).uri
        onDismissContextSheet()
        onExitMultiSelect()
        if (node.uri.scheme != VfsUri.SCHEME_LOCAL ||
            !vfsManager.isWritable(destUri) ||
            !vfsManager.supportsSymlinks(destUri)
        ) {
            onEmitString(R.string.msg_symlink_not_supported)
            return
        }
        scope.launch {
            runCatching {
                vfsManager.createSymlink(destUri, node.name, node.uri.path)
            }.onSuccess { createdUri ->
                onRefreshAffectedPanes(
                    setOf(destUri),
                    setOf(
                        currentState.paneState(sourceSide).instanceId,
                        currentState.paneState(destSide).instanceId
                    ),
                    destUri,
                    setOf(createdUri)
                )
                onEmitString(R.string.msg_symlink_created)
            }.onFailure { err ->
                onEmitMessage(err.message ?: "Error")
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
            onEmitString(R.string.msg_invalid_symlink_args)
            return
        }

        val [parentUri, linkName] = if (trimmedLink.startsWith("/")) {
            val file = File(trimmedLink).absoluteFile
            val parentPath = file.parent
            val name = file.name
            if (parentPath.isNullOrEmpty() || name.isEmpty() || name == "." || name == "..") {
                onEmitString(R.string.msg_invalid_symlink_args)
                return
            }
            VfsUri.local(parentPath) to name
        } else if (trimmedLink.contains('/')) {
            val segments = vfsManager.parseRelativeSegments(trimmedLink)
            if (segments == null) {
                onEmitString(R.string.msg_invalid_symlink_args)
                return
            }
            val baseUri = uiState().paneState(side).uri
            val resolvedParent = segments.dropLast(1).fold(baseUri) { acc, seg ->
                vfsManager.resolve(acc, seg)
            }
            resolvedParent to segments.last()
        } else {
            uiState().paneState(side).uri to trimmedLink
        }

        onDismissDialog()
        if (!vfsManager.isWritable(parentUri) || !vfsManager.supportsSymlinks(parentUri)) {
            onEmitString(R.string.msg_symlink_not_supported)
            return
        }
        scope.launch {
            runCatching {
                vfsManager.createSymlink(parentUri, linkName, trimmedTarget)
            }.onSuccess { createdUri ->
                onRefreshAffectedPanes(setOf(parentUri), emptySet(), parentUri, setOf(createdUri))
                onEmitString(R.string.msg_symlink_created)
            }.onFailure { err ->
                onEmitMessage(err.message ?: "Error")
            }
        }
    }

    // --- Archive Compression & Extraction ---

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
        val currentState = uiState()
        if (targets.isEmpty() || name.isBlank() || !backend.capabilities.canCompress) return
        val targetPane = currentState.paneState(side)
        val targetDir = targetPane.uri
        onDismissDialog()
        onExitMultiSelect()
        if (!vfsManager.isWritable(targetDir)) {
            onEmitString(R.string.msg_read_only)
            return
        }
        val workers = if (currentState.multithreadedCompression) {
            currentState.compressionThreads.coerceIn(1, currentState.maxCompressionThreads)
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
                onRefreshAffectedPanes(
                    setOf(targetDir),
                    setOf(targetPane.instanceId),
                    targetDir,
                    setOfNotNull(createdArchiveUri)
                )
            }
        ) { report ->
            createdArchiveUri = backend.compress(request, vfsManager, report)
        }
    }

    fun openExtractArchiveDialog(side: PaneSide = uiState().activePane) {
        val currentUri = uiState().paneState(side).uri
        if (currentUri.scheme != VfsUri.SCHEME_ARCHIVE) return
        val split = currentUri.path.lastIndexOf(VfsUri.ARCHIVE_SEPARATOR)
        if (split < 0) return
        val hostUri = VfsUri.parse(currentUri.path.substring(0, split))
        val archiveRootUri = VfsUri.archive(hostUri)
        val defaultDestUri = resolveOutermostArchiveParent(currentUri)
            ?: uiState().paneState(side.opposite()).uri
        onOpenDialog(
            FileDialogState.ExtractArchive(
                pane = side,
                archiveRootUri = archiveRootUri,
                initialDestUri = defaultDestUri
            )
        )
    }

    fun extractArchive(
        sourceSide: PaneSide,
        archiveRootUri: VfsUri,
        rawDestination: String,
        pickedDestinationUri: VfsUri?
    ) {
        val trimmed = rawDestination.trim()
        if (trimmed.isEmpty()) return
        onDismissDialog()

        val baseUri = resolveOutermostArchiveParent(archiveRootUri)
            ?: uiState().paneState(sourceSide.opposite()).uri
        val destUri =
            if (pickedDestinationUri != null && pickedDestinationUri.displayPath() == trimmed) {
                pickedDestinationUri
            } else {
                resolveVfsPathInput(trimmed, baseUri, vfsManager)
            }

        val highlightedDestUris = Collections.synchronizedSet(linkedSetOf<VfsUri>())
        launchFileTask(
            titleRes = R.string.task_extracting,
            onComplete = {
                onRefreshAffectedPanes(setOf(destUri), emptySet(), destUri, highlightedDestUris.toSet())
                onEmitString(R.string.msg_extract_done)
            }
        ) { report ->
            ensureDirectoryExists(destUri)
            if (!vfsManager.isWritable(destUri)) {
                throw UnsupportedOperationException(application.getString(R.string.msg_read_only))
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
                vfsManager.copyWithProgress(entry, destUri, conflictSession, onProgress = onProgress)
            }

            highlightedDestUris.addAll(
                detectChangedDestUris(destUri, archiveRootUri, entries, beforeSnapshot)
            )
        }
    }

    // --- System Actions & Checksum ---

    fun shareNode(node: VfsNode) {
        shareNodes(listOf(node))
    }

    fun shareNodes(nodes: List<VfsNode>) {
        if (nodes.isEmpty()) return
        onDismissDialog()
        onDismissContextSheet()
        onExitMultiSelect()
        scope.launch {
            runCatching { SystemFileActions.shareMultiple(application, vfsManager, nodes) }
                .onFailure { onEmitMessage(it.message ?: "Error") }
        }
    }

    fun openWithSystem(node: VfsNode) {
        onDismissDialog()
        onDismissContextSheet()
        scope.launch {
            runCatching { SystemFileActions.openWithSystem(application, vfsManager, node) }
                .onFailure { onEmitMessage(it.message ?: "Error") }
        }
    }

    suspend fun calculateChecksum(
        node: VfsNode,
        algorithm: ChecksumAlgorithm,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): ChecksumResult = ChecksumCalculator.calculate(
        vfsManager = vfsManager,
        node = node,
        algorithm = algorithm,
        preferRemote = uiState().calculateChecksumRemotely,
        onProgress = onProgress
    )

    // --- Helpers ---

    private fun resolveOutermostArchiveParent(archiveUri: VfsUri): VfsUri? {
        var cursor = archiveUri
        while (cursor.scheme == VfsUri.SCHEME_ARCHIVE) {
            val split = cursor.path.lastIndexOf(VfsUri.ARCHIVE_SEPARATOR)
            if (split < 0) return null
            cursor = VfsUri.parse(cursor.path.substring(0, split))
        }
        return vfsManager.parentOf(cursor)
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
        onComplete: () -> Unit,
        block: suspend ((OperationProgress) -> Unit) -> Unit
    ) {
        FileTaskManager.launchTask(
            context = application,
            title = application.getString(titleRes),
            onComplete = onComplete,
            onError = { err ->
                onRefreshAll()
                onEmitMessage(err.message ?: "Error")
            },
            onCancelled = {
                onRefreshAll()
                onEmitString(R.string.task_cancelled)
            },
            block = block
        )
    }
}