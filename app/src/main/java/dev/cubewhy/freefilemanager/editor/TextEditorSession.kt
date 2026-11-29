package dev.cubewhy.freefilemanager.editor

import dev.cubewhy.freefilemanager.archive.ArchivePasswordCancelledException
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import io.github.rosemoe.sora.text.Content
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

class TextEditorSession(
    private val vfsManager: VfsManager,
    private val scope: CoroutineScope,
    private val onMessage: (String) -> Unit,
    private val onFilesChanged: () -> Unit
) {
    private val _state = MutableStateFlow(TextEditorUiState())
    val state: StateFlow<TextEditorUiState> = _state.asStateFlow()

    fun openFile(node: VfsNode) {
        val existing = _state.value.buffers.firstOrNull { it.uri == node.uri }
        if (existing != null) {
            _state.update {
                it.copy(
                    isVisible = true,
                    activeBufferId = existing.id,
                    dialog = EditorDialogState.None
                )
            }
            return
        }

        val initialSyntax = SyntaxRegistry.detectForFileName(node.name).id
        val buffer = EditorBuffer(
            uri = node.uri,
            name = node.name,
            isLoading = true,
            isWritable = vfsManager.isWritable(node.uri),
            syntaxId = initialSyntax
        )

        _state.update {
            it.copy(
                isVisible = true,
                buffers = it.buffers + buffer,
                activeBufferId = buffer.id,
                isSearchVisible = false,
                dialog = EditorDialogState.None
            )
        }
        loadBufferContent(buffer.id, node.uri, forcedCharset = null)
    }

    fun resumeEditor() {
        if (_state.value.buffers.isEmpty()) return
        _state.update { it.copy(isVisible = true) }
    }

    fun keepInEditor() {
        _state.update {
            it.copy(
                isVisible = false,
                isSearchVisible = false,
                dialog = EditorDialogState.None
            )
        }
    }

    fun switchBuffer(bufferId: String) {
        if (_state.value.buffers.none { it.id == bufferId }) return
        _state.update {
            it.copy(
                activeBufferId = bufferId,
                isSearchVisible = false,
                dialog = EditorDialogState.None
            )
        }
    }

    fun requestCloseBuffer(bufferId: String) {
        val buffer = _state.value.buffers.firstOrNull { it.id == bufferId } ?: return
        if (buffer.isModified) {
            _state.update {
                it.copy(
                    dialog = EditorDialogState.UnsavedPrompt(
                        target = UnsavedCloseTarget.SingleBuffer(bufferId),
                        dirtyBufferIds = listOf(bufferId),
                        singleFileName = buffer.name
                    )
                )
            }
        } else {
            forceCloseBuffer(bufferId)
        }
    }

    fun requestBackExit() {
        val cur = _state.value
        if (cur.isSearchVisible) {
            _state.update { it.copy(isSearchVisible = false) }
            return
        }
        val dirtyUnpinned = cur.buffers.filter { !it.isPinned && it.isModified }
        if (dirtyUnpinned.isEmpty()) {
            closeUnpinnedAndHide()
            return
        }
        _state.update {
            it.copy(
                dialog = EditorDialogState.UnsavedPrompt(
                    target = UnsavedCloseTarget.CloseEditor,
                    dirtyBufferIds = dirtyUnpinned.map { b -> b.id },
                    singleFileName = if (dirtyUnpinned.size == 1) dirtyUnpinned.first().name else null
                )
            )
        }
    }

    fun confirmUnsavedSave() {
        val prompt = _state.value.dialog as? EditorDialogState.UnsavedPrompt ?: return
        dismissDialog()
        scope.launch {
            var allSaved = true
            for (id in prompt.dirtyBufferIds) {
                val ok = saveBufferInternal(id, silent = true)
                if (!ok) {
                    allSaved = false
                    break
                }
            }
            if (!allSaved) return@launch
            when (val target = prompt.target) {
                is UnsavedCloseTarget.SingleBuffer -> forceCloseBuffer(target.bufferId)
                UnsavedCloseTarget.CloseEditor -> closeUnpinnedAndHide()
            }
        }
    }

    fun confirmUnsavedDiscard() {
        val prompt = _state.value.dialog as? EditorDialogState.UnsavedPrompt ?: return
        dismissDialog()
        when (val target = prompt.target) {
            is UnsavedCloseTarget.SingleBuffer -> forceCloseBuffer(target.bufferId)
            UnsavedCloseTarget.CloseEditor -> closeUnpinnedAndHide()
        }
    }

    private fun closeUnpinnedAndHide() {
        _state.update { state ->
            val kept = state.buffers.filter { it.isPinned }
            val nextActive = kept.firstOrNull { it.id == state.activeBufferId }?.id
                ?: kept.lastOrNull()?.id
            state.copy(
                isVisible = false,
                buffers = kept,
                activeBufferId = nextActive,
                isSearchVisible = false,
                dialog = EditorDialogState.None
            )
        }
        onFilesChanged()
    }

    private fun forceCloseBuffer(bufferId: String) {
        _state.update { state ->
            val remaining = state.buffers.filterNot { it.id == bufferId }
            val nextActive = when {
                remaining.isEmpty() -> null
                state.activeBufferId == bufferId -> remaining.last().id
                else -> state.activeBufferId
            }
            state.copy(
                isVisible = remaining.isNotEmpty() && state.isVisible,
                buffers = remaining,
                activeBufferId = nextActive,
                isSearchVisible = false,
                dialog = EditorDialogState.None
            )
        }
        onFilesChanged()
    }

    fun bindEditorContent(bufferId: String, content: Content) {
        updateBuffer(bufferId) { it.copy(content = content) }
    }

    fun onContentModified(bufferId: String, canUndo: Boolean, canRedo: Boolean) {
        updateBuffer(bufferId) {
            it.copy(
                isModified = true,
                canUndo = canUndo,
                canRedo = canRedo
            )
        }
    }

    fun updateUndoRedoState(bufferId: String, canUndo: Boolean, canRedo: Boolean) {
        updateBuffer(bufferId) { it.copy(canUndo = canUndo, canRedo = canRedo) }
    }

    fun updateCursorAndScroll(
        bufferId: String,
        line: Int,
        column: Int,
        leftLine: Int,
        leftColumn: Int,
        rightLine: Int,
        rightColumn: Int,
        selectedChars: Int,
        scrollX: Int,
        scrollY: Int,
        recordJumpIfFar: Boolean = true
    ) {
        updateBuffer(bufferId) { buf ->
            val shouldPushJump = recordJumpIfFar && abs(line - buf.cursorLine) >= 5
            val nextBack = if (shouldPushJump) {
                (buf.jumpBackStack + CursorLocation(buf.cursorLine, buf.cursorColumn)).takeLast(50)
            } else {
                buf.jumpBackStack
            }
            val nextForward = if (shouldPushJump) emptyList() else buf.jumpForwardStack

            buf.copy(
                cursorLine = line,
                cursorColumn = column,
                selectionLeftLine = leftLine,
                selectionLeftColumn = leftColumn,
                selectionRightLine = rightLine,
                selectionRightColumn = rightColumn,
                selectedChars = selectedChars,
                scrollX = scrollX,
                scrollY = scrollY,
                jumpBackStack = nextBack,
                jumpForwardStack = nextForward
            )
        }
    }

    fun recordExplicitJump(bufferId: String) {
        updateBuffer(bufferId) { buf ->
            val loc = CursorLocation(buf.cursorLine, buf.cursorColumn)
            val last = buf.jumpBackStack.lastOrNull()
            if (last == loc) buf
            else buf.copy(
                jumpBackStack = (buf.jumpBackStack + loc).takeLast(50),
                jumpForwardStack = emptyList()
            )
        }
    }

    fun popPreviousPosition(bufferId: String): CursorLocation? {
        val buf = _state.value.buffers.firstOrNull { it.id == bufferId } ?: return null
        val target = buf.jumpBackStack.lastOrNull() ?: return null
        val current = CursorLocation(buf.cursorLine, buf.cursorColumn)
        updateBuffer(bufferId) {
            it.copy(
                jumpBackStack = it.jumpBackStack.dropLast(1),
                jumpForwardStack = (it.jumpForwardStack + current).takeLast(50),
                cursorLine = target.line,
                cursorColumn = target.column
            )
        }
        return target
    }

    fun popNextPosition(bufferId: String): CursorLocation? {
        val buf = _state.value.buffers.firstOrNull { it.id == bufferId } ?: return null
        val target = buf.jumpForwardStack.lastOrNull() ?: return null
        val current = CursorLocation(buf.cursorLine, buf.cursorColumn)
        updateBuffer(bufferId) {
            it.copy(
                jumpForwardStack = it.jumpForwardStack.dropLast(1),
                jumpBackStack = (it.jumpBackStack + current).takeLast(50),
                cursorLine = target.line,
                cursorColumn = target.column
            )
        }
        return target
    }

    fun saveActiveBuffer(savedMessage: String) {
        val active = _state.value.activeBuffer ?: return
        if (active.isUntitled) {
            openDialog(EditorDialogState.SaveAs)
            return
        }
        scope.launch {
            if (saveBufferInternal(active.id, silent = false)) {
                onMessage(savedMessage)
            }
        }
    }

    fun saveAllBuffers(savedAllMessage: String) {
        val targets = _state.value.buffers.filter { it.isModified }
        if (targets.isEmpty()) return
        scope.launch {
            var allOk = true
            for (buf in targets) {
                if (!saveBufferInternal(buf.id, silent = false)) {
                    allOk = false
                }
            }
            if (allOk) onMessage(savedAllMessage)
        }
    }

    fun saveActiveWithCharset(charset: CharsetOption, savedMessage: String) {
        val active = _state.value.activeBuffer ?: return
        dismissDialog()
        updateBuffer(active.id) { it.copy(charset = charset) }
        scope.launch {
            if (saveBufferInternal(active.id, silent = false)) {
                onMessage(savedMessage)
            }
        }
    }

    fun saveActiveAs(targetDir: VfsUri, fileName: String, savedMessage: String) {
        val active = _state.value.activeBuffer ?: return
        val trimmed = fileName.trim()
        if (trimmed.isEmpty()) return
        dismissDialog()
        val targetUri = vfsManager.resolve(targetDir, trimmed)
        scope.launch {
            runCatching {
                TextEncodingDetector.saveDocument(
                    vfsManager = vfsManager,
                    uri = targetUri,
                    content = active.content,
                    charset = active.charset,
                    lineBreak = active.lineBreak
                )
            }.onSuccess {
                val nextSyntax = SyntaxRegistry.detectForFileName(trimmed).id
                updateBuffer(active.id) {
                    it.copy(
                        uri = targetUri,
                        name = trimmed,
                        isModified = false,
                        isUntitled = false,
                        isWritable = vfsManager.isWritable(targetUri),
                        syntaxId = nextSyntax
                    )
                }
                onFilesChanged()
                onMessage(savedMessage)
            }.onFailure { err ->
                onMessage(err.message ?: "Error")
            }
        }
    }

    fun reloadActiveBuffer(forcedCharset: CharsetOption? = null) {
        val active = _state.value.activeBuffer ?: return
        dismissDialog()
        loadBufferContent(active.id, active.uri, forcedCharset = forcedCharset)
    }

    fun setLineBreak(lineBreak: LineBreak) {
        val active = _state.value.activeBuffer ?: return
        dismissDialog()
        updateBuffer(active.id) {
            it.copy(
                lineBreak = lineBreak,
                isModified = if (it.lineBreak != lineBreak) true else it.isModified
            )
        }
    }

    fun setSyntax(syntaxId: String) {
        val active = _state.value.activeBuffer ?: return
        dismissDialog()
        updateBuffer(active.id) { it.copy(syntaxId = syntaxId) }
    }

    fun toggleSoftWrap() {
        val active = _state.value.activeBuffer ?: return
        updateBuffer(active.id) { it.copy(softWrap = !it.softWrap) }
    }

    fun setIndent(indent: IndentConfig) {
        val active = _state.value.activeBuffer ?: return
        dismissDialog()
        updateBuffer(active.id) { it.copy(indent = indent) }
    }

    fun toggleSearch() {
        _state.update { it.copy(isSearchVisible = !it.isSearchVisible) }
    }

    fun closeSearch() {
        _state.update { it.copy(isSearchVisible = false) }
    }

    fun openDialog(dialog: EditorDialogState) {
        _state.update { it.copy(dialog = dialog) }
    }

    fun dismissDialog() {
        _state.update { it.copy(dialog = EditorDialogState.None) }
    }

    private suspend fun saveBufferInternal(bufferId: String, silent: Boolean): Boolean {
        val buf = _state.value.buffers.firstOrNull { it.id == bufferId } ?: return false
        if (buf.isUntitled) {
            _state.update {
                it.copy(
                    activeBufferId = bufferId,
                    dialog = EditorDialogState.SaveAs
                )
            }
            return false
        }
        if (!buf.isWritable) {
            if (!silent) onMessage("File is read-only")
            return false
        }
        return runCatching {
            TextEncodingDetector.saveDocument(
                vfsManager = vfsManager,
                uri = buf.uri,
                content = buf.content,
                charset = buf.charset,
                lineBreak = buf.lineBreak
            )
        }.onSuccess {
            updateBuffer(bufferId) { it.copy(isModified = false) }
            onFilesChanged()
        }.onFailure { err ->
            onMessage(err.message ?: "Error")
        }.isSuccess
    }

    private fun loadBufferContent(
        bufferId: String,
        uri: VfsUri,
        forcedCharset: CharsetOption?
    ) {
        updateBuffer(bufferId) { it.copy(isLoading = true, error = null) }
        scope.launch {
            runCatching {
                TextEncodingDetector.loadDocument(vfsManager, uri, forcedCharset)
            }.onSuccess { loaded ->
                updateBuffer(bufferId) { buf ->
                    buf.copy(
                        content = loaded.content,
                        revision = buf.revision + 1L,
                        isLoading = false,
                        isModified = false,
                        charset = loaded.charset,
                        lineBreak = loaded.lineBreak,
                        indent = loaded.indent,
                        cursorLine = 0,
                        cursorColumn = 0,
                        selectionLeftLine = 0,
                        selectionLeftColumn = 0,
                        selectionRightLine = 0,
                        selectionRightColumn = 0,
                        selectedChars = 0,
                        scrollX = 0,
                        scrollY = 0,
                        canUndo = false,
                        canRedo = false,
                        jumpBackStack = emptyList(),
                        jumpForwardStack = emptyList(),
                        error = null
                    )
                }
            }.onFailure { err ->
                if (err is ArchivePasswordCancelledException) {
                    forceCloseBuffer(bufferId)
                    return@onFailure
                }
                updateBuffer(bufferId) { it.copy(isLoading = false, error = err.message ?: "Error") }
                onMessage(err.message ?: "Error")
            }
        }
    }

    private fun updateBuffer(bufferId: String, transform: (EditorBuffer) -> EditorBuffer) {
        _state.update { state ->
            state.copy(
                buffers = state.buffers.map { if (it.id == bufferId) transform(it) else it }
            )
        }
    }

    fun openScratchBuffer(defaultDir: VfsUri) {
        val scratchName = "untitled.txt"
        val scratchUri = vfsManager.resolve(defaultDir, scratchName)
        val buffer = EditorBuffer(
            uri = scratchUri,
            name = scratchName,
            content = Content().apply { isUndoEnabled = true },
            revision = 1L,
            isLoading = false,
            isModified = false,
            isPinned = false,
            isUntitled = true,
            isWritable = true,
            syntaxId = SyntaxRegistry.PLAIN_ID
        )
        _state.update {
            it.copy(
                isVisible = true,
                buffers = it.buffers + buffer,
                activeBufferId = buffer.id,
                isSearchVisible = false,
                dialog = EditorDialogState.None
            )
        }
    }

    fun togglePinActiveBuffer() {
        val active = _state.value.activeBuffer ?: return
        updateBuffer(active.id) { it.copy(isPinned = !it.isPinned) }
    }
}