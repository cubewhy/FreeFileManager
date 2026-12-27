package dev.cubewhy.freefilemanager.hex

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.archive.ArchivePasswordCancelledException
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private sealed interface HexDialogState {
    data object None : HexDialogState
    data object Search : HexDialogState
    data object Goto : HexDialogState
    data object SelectRange : HexDialogState
    data class PasteFrom(val format: PasteFormat, val initialText: String) : HexDialogState
    data class CopyAs(val bytes: ByteArray) : HexDialogState {
        override fun equals(other: Any?): Boolean =
            this === other || (other is CopyAs && bytes.contentEquals(other.bytes))
        override fun hashCode(): Int = bytes.contentHashCode()
    }
    data object UnsavedClose : HexDialogState
}

private data class ActiveSearchState(
    val query: String,
    val format: HexSearchFormat,
    val endianness: HexEndianness,
    val ignoreCase: Boolean,
    val pattern: CompiledSearchPattern,
    val matchStart: Long? = null
) {
    val matchRange: LongRange?
        get() = matchStart?.let { it until (it + pattern.length) }
}

@Composable
fun HexEditorScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val rootFocusRequester = remember { FocusRequester() }

    val savedMsg = stringResource(R.string.msg_saved)
    val copiedMsg = stringResource(R.string.hex_copied)
    val notFoundMsg = stringResource(R.string.hex_search_not_found)
    val readOnlyMsg = stringResource(R.string.hex_read_only)

    var document by remember(node.uri) { mutableStateOf<HexDocument?>(null) }
    var isLoading by remember(node.uri) { mutableStateOf(true) }
    var isSaving by remember(node.uri) { mutableStateOf(false) }
    var loadError by remember(node.uri) { mutableStateOf<String?>(null) }

    var docVersion by remember(node.uri) { mutableLongStateOf(0L) }
    var fileSize by remember(node.uri) { mutableLongStateOf(0L) }
    var isDirty by remember(node.uri) { mutableStateOf(false) }
    var canUndo by remember(node.uri) { mutableStateOf(false) }
    var canRedo by remember(node.uri) { mutableStateOf(false) }

    var cursorOffset by remember(node.uri) { mutableLongStateOf(0L) }
    var activeNibble by remember(node.uri) { mutableIntStateOf(0) }
    var paneFocus by remember(node.uri) { mutableStateOf(HexPaneFocus.HEX) }
    var editMode by remember(node.uri) { mutableStateOf(HexEditMode.OVERWRITE) }
    var selectionAnchor by remember(node.uri) { mutableStateOf<Long?>(null) }
    var selectionEnd by remember(node.uri) { mutableStateOf<Long?>(null) }

    val selectionRange: LongRange? = remember(selectionAnchor, selectionEnd, fileSize) {
        val a = selectionAnchor
        val b = selectionEnd
        if (a != null && b != null && fileSize > 0L) {
            val max = fileSize - 1L
            minOf(a, b).coerceIn(0L, max)..maxOf(a, b).coerceIn(0L, max)
        } else null
    }
    val hasSelection = selectionRange != null

    var keypadUserEnabled by remember(node.uri) { mutableStateOf(true) }
    var imeRequestTick by remember(node.uri) { mutableIntStateOf(0) }
    var asciiImeBridgeRef by remember { mutableStateOf<AsciiImeBridgeView?>(null) }
    var addressFormat by remember { mutableStateOf(AddressFormat.HEX_PREFIX) }
    var bytesPerRowState by remember { mutableIntStateOf(8) }

    var inlineSelectionMenuExpanded by remember { mutableStateOf(false) }
    var inlineMenuAnchorPx by remember { mutableStateOf<Offset?>(null) }
    var bottomSelectionMenuExpanded by remember { mutableStateOf(false) }
    var dialogState by remember { mutableStateOf<HexDialogState>(HexDialogState.None) }

    val isWritable = document?.isWritable == true
    val showHexKeypad = keypadUserEnabled &&
            paneFocus == HexPaneFocus.HEX &&
            !hasSelection &&
            isWritable &&
            !isLoading
    val shouldShowSystemIme = keypadUserEnabled &&
            paneFocus == HexPaneFocus.ASCII &&
            !hasSelection &&
            isWritable &&
            !isLoading &&
            dialogState == HexDialogState.None

    var lastSearchQuery by remember { mutableStateOf("") }
    var lastSearchFormat by remember { mutableStateOf(HexSearchFormat.HEX) }
    var lastSearchEndian by remember { mutableStateOf(HexEndianness.LITTLE) }
    var lastSearchIgnoreCase by remember { mutableStateOf(true) }
    var activeSearch by remember { mutableStateOf<ActiveSearchState?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchProgress by remember { mutableStateOf<Float?>(null) }

    fun maxCursorOffset(size: Long = fileSize, writable: Boolean = isWritable): Long =
        if (writable) size else (size - 1L).coerceAtLeast(0L)

    fun syncDocMeta(doc: HexDocument) {
        fileSize = doc.size
        isDirty = doc.isDirty
        canUndo = doc.canUndo
        canRedo = doc.canRedo
        docVersion++
        if (fileSize == 0L) {
            cursorOffset = 0L
            activeNibble = 0
            selectionAnchor = null
            selectionEnd = null
        } else {
            cursorOffset = cursorOffset.coerceIn(0L, maxCursorOffset(fileSize, doc.isWritable))
            if (cursorOffset >= fileSize) activeNibble = 0
        }
    }

    fun copyToClipboard(label: String, text: String, toast: String = copiedMsg) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onMessage(toast)
    }

    fun readClipboardText(): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        return cm?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }

    fun clearSelection() {
        selectionAnchor = null
        selectionEnd = null
        inlineSelectionMenuExpanded = false
        bottomSelectionMenuExpanded = false
    }

    fun ensureVisible(offset: Long) {
        val bpr = bytesPerRowState.coerceAtLeast(1)
        val row = (offset / bpr).toInt().coerceAtLeast(0)
        scope.launch {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull()?.index ?: 0
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (row < first || row > last) {
                listState.scrollToItem((row - 2).coerceAtLeast(0))
            }
        }
    }

    fun moveCursor(target: Long, extendSelection: Boolean = false) {
        if (extendSelection && fileSize > 0L) {
            val maxSel = fileSize - 1L
            val next = target.coerceIn(0L, maxSel)
            if (selectionAnchor == null) selectionAnchor = cursorOffset.coerceIn(0L, maxSel)
            selectionEnd = next
            cursorOffset = next
            activeNibble = 0
            ensureVisible(next)
            return
        }
        clearSelection()
        val next = target.coerceIn(0L, maxCursorOffset())
        cursorOffset = next
        activeNibble = 0
        ensureVisible(next)
    }

    fun toggleEditMode() {
        if (!isWritable) {
            onMessage(readOnlyMsg)
            return
        }
        editMode = editMode.toggle()
    }

    fun switchPaneFocus(nextFocus: HexPaneFocus, requestInput: Boolean = true) {
        paneFocus = nextFocus
        activeNibble = 0
        if (requestInput) {
            keypadUserEnabled = true
            if (nextFocus == HexPaneFocus.ASCII) imeRequestTick++
        }
    }

    fun writeBytesAt(doc: HexDocument, start: Long, bytes: ByteArray, insertMode: Boolean) {
        if (insertMode || start >= doc.size) {
            doc.insertBytes(start, bytes)
        } else {
            val remaining = doc.size - start
            if (bytes.size.toLong() <= remaining) {
                doc.overwriteBytes(start, bytes)
            } else {
                val overwriteLen = remaining.toInt()
                doc.overwriteBytes(start, bytes.copyOfRange(0, overwriteLen))
                doc.insertBytes(doc.size, bytes.copyOfRange(overwriteLen, bytes.size))
            }
        }
    }

    fun inputHexNibble(nibble: Int) {
        val doc = document ?: return
        if (!doc.isWritable) {
            onMessage(readOnlyMsg)
            return
        }
        clearSelection()
        val maskedNibble = nibble and 0x0F

        if (doc.size == 0L || cursorOffset >= doc.size) {
            val appendPos = doc.size
            doc.insertBytes(appendPos, byteArrayOf((maskedNibble shl 4).toByte()))
            cursorOffset = appendPos
            activeNibble = 1
            syncDocMeta(doc)
            ensureVisible(cursorOffset)
            return
        }

        if (editMode == HexEditMode.INSERT) {
            if (activeNibble == 0) {
                doc.insertBytes(cursorOffset, byteArrayOf((maskedNibble shl 4).toByte()))
                activeNibble = 1
            } else {
                val curByte = doc.readByte(cursorOffset) ?: 0
                doc.overwriteByte(cursorOffset, ((curByte and 0xF0) or maskedNibble).toByte())
                activeNibble = 0
                cursorOffset = (cursorOffset + 1L).coerceAtMost(doc.size)
            }
            syncDocMeta(doc)
            ensureVisible(cursorOffset)
            return
        }

        val curByte = doc.readByte(cursorOffset) ?: 0
        val newByte = if (activeNibble == 0) {
            (maskedNibble shl 4) or (curByte and 0x0F)
        } else {
            (curByte and 0xF0) or maskedNibble
        }
        doc.overwriteByte(cursorOffset, newByte.toByte())
        if (activeNibble == 0) {
            activeNibble = 1
        } else {
            activeNibble = 0
            cursorOffset = (cursorOffset + 1L).coerceAtMost(doc.size)
            ensureVisible(cursorOffset)
        }
        syncDocMeta(doc)
    }

    fun inputAsciiText(text: String) {
        val doc = document ?: return
        if (!doc.isWritable) {
            onMessage(readOnlyMsg)
            return
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return
        clearSelection()
        val start = cursorOffset.coerceIn(0L, doc.size)
        writeBytesAt(doc, start, bytes, insertMode = editMode == HexEditMode.INSERT)
        cursorOffset = (start + bytes.size.toLong()).coerceAtMost(doc.size)
        activeNibble = 0
        syncDocMeta(doc)
        ensureVisible(cursorOffset)
    }

    fun performDelete(backspace: Boolean = false) {
        val doc = document ?: return
        if (!doc.isWritable) {
            onMessage(readOnlyMsg)
            return
        }
        val sel = selectionRange
        if (sel != null) {
            doc.deleteRange(sel.first, sel.last - sel.first + 1L)
            cursorOffset = sel.first.coerceAtMost(maxCursorOffset(doc.size, doc.isWritable))
            activeNibble = 0
            clearSelection()
            syncDocMeta(doc)
            return
        }
        if (doc.size == 0L) return
        if (backspace) {
            if (paneFocus == HexPaneFocus.HEX && activeNibble == 1) {
                if (editMode == HexEditMode.INSERT && cursorOffset < doc.size) {
                    doc.deleteRange(cursorOffset, 1L)
                    activeNibble = 0
                    cursorOffset = cursorOffset.coerceAtMost(doc.size)
                    syncDocMeta(doc)
                } else {
                    activeNibble = 0
                }
                return
            }
            if (cursorOffset > 0L) {
                val target = (cursorOffset - 1L).coerceAtMost(doc.size - 1L)
                doc.deleteRange(target, 1L)
                cursorOffset = target
                activeNibble = 0
                syncDocMeta(doc)
                ensureVisible(cursorOffset)
            }
        } else if (cursorOffset < doc.size) {
            doc.deleteRange(cursorOffset, 1L)
            cursorOffset = cursorOffset.coerceAtMost(maxCursorOffset(doc.size, doc.isWritable))
            activeNibble = 0
            syncDocMeta(doc)
        }
    }

    fun performZeroFill() {
        val doc = document ?: return
        if (!doc.isWritable) {
            onMessage(readOnlyMsg)
            return
        }
        if (doc.size == 0L || (selectionRange == null && cursorOffset >= doc.size)) return
        val start = selectionRange?.first ?: cursorOffset
        val len = selectionRange?.let { it.last - it.first + 1L } ?: 1L
        doc.zeroFill(start, len)
        clearSelection()
        syncDocMeta(doc)
    }

    fun readTargetBytesForCopy(): ByteArray? {
        val doc = document ?: return null
        if (doc.size == 0L) return null
        val sel = selectionRange
        if (sel == null && cursorOffset >= doc.size) return null
        val start = sel?.first ?: cursorOffset
        val len = sel?.let { it.last - it.first + 1L } ?: 1L
        if (len > MAX_CLIPBOARD_BYTES) {
            onMessage("Selection too large for clipboard (> 1 MB)")
            return null
        }
        return doc.readRange(start, len.toInt()).bytes
    }

    fun performUndo() {
        val doc = document ?: return
        val restoredCursor = doc.undo(cursorOffset) ?: return
        clearSelection()
        activeNibble = 0
        cursorOffset = restoredCursor
        syncDocMeta(doc)
        ensureVisible(cursorOffset)
    }

    fun performRedo() {
        val doc = document ?: return
        val restoredCursor = doc.redo(cursorOffset) ?: return
        clearSelection()
        activeNibble = 0
        cursorOffset = restoredCursor
        syncDocMeta(doc)
        ensureVisible(cursorOffset)
    }

    fun performSave(closeAfter: Boolean = false) {
        val doc = document ?: return
        if (!doc.isWritable || isSaving) return
        scope.launch {
            isSaving = true
            runCatching { doc.saveTo(vfsManager, node.uri) }
                .onSuccess {
                    isSaving = false
                    syncDocMeta(doc)
                    onMessage(savedMsg)
                    if (closeAfter) onClose()
                }
                .onFailure { err ->
                    isSaving = false
                    onMessage(err.message ?: "Save failed")
                }
        }
    }

    fun executeSearch(state: ActiveSearchState, forward: Boolean, startOffset: Long) {
        val doc = document ?: return
        searchJob?.cancel()
        searchProgress = 0f
        searchJob = scope.launch {
            val hit = if (forward) {
                doc.searchNext(state.pattern, startOffset) { searchProgress = it }
            } else {
                val safeBackStart = startOffset.coerceAtMost((doc.size - 1L).coerceAtLeast(0L))
                doc.searchPrevious(state.pattern, safeBackStart) { searchProgress = it }
            }
            searchProgress = null
            if (hit != null) {
                activeSearch = state.copy(matchStart = hit)
                cursorOffset = hit
                activeNibble = 0
                selectionAnchor = hit
                selectionEnd = (hit + state.pattern.length - 1L).coerceAtMost((doc.size - 1L).coerceAtLeast(0L))
                ensureVisible(hit)
            } else {
                activeSearch = state.copy(matchStart = null)
                onMessage(notFoundMsg)
            }
        }
    }

    fun copySelectionHex() {
        readTargetBytesForCopy()?.let {
            copyToClipboard("hex", HexFormatCodec.formatBytes(it, CopyAsFormat.HEX_SPACED))
        }
    }

    LaunchedEffect(shouldShowSystemIme, imeRequestTick, dialogState) {
        val bridge = asciiImeBridgeRef ?: return@LaunchedEffect
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (shouldShowSystemIme) {
            bridge.requestFocus()
            bridge.post { imm?.showSoftInput(bridge, 0) }
        } else if (dialogState == HexDialogState.None) {
            imm?.hideSoftInputFromWindow(bridge.windowToken, 0)
            bridge.clearFocus()
            try { rootFocusRequester.requestFocus() } catch (_: Throwable) {}
        } else {
            bridge.clearFocus()
        }
    }

    LaunchedEffect(node.uri) {
        isLoading = true
        loadError = null
        runCatching { HexDocument.open(context.cacheDir, node, vfsManager) }
            .onSuccess { opened ->
                document = opened
                isLoading = false
                syncDocMeta(opened)
            }
            .onFailure { err ->
                isLoading = false
                if (err is ArchivePasswordCancelledException) {
                    onClose()
                } else {
                    loadError = err.message ?: "Failed to open file"
                    onMessage(loadError!!)
                }
            }
    }

    LaunchedEffect(isLoading) {
        if (!isLoading) try { rootFocusRequester.requestFocus() } catch (_: Throwable) {}
    }

    DisposableEffect(node.uri) {
        onDispose {
            asciiImeBridgeRef?.let { bridge ->
                context.getSystemService(InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(bridge.windowToken, 0)
            }
            searchJob?.cancel()
            document?.close()
            document = null
        }
    }

    fun handleBackPressed() {
        when {
            dialogState != HexDialogState.None -> dialogState = HexDialogState.None
            inlineSelectionMenuExpanded || bottomSelectionMenuExpanded -> {
                inlineSelectionMenuExpanded = false
                bottomSelectionMenuExpanded = false
            }
            hasSelection -> clearSelection()
            isDirty -> dialogState = HexDialogState.UnsavedClose
            else -> onClose()
        }
    }

    BackHandler { handleBackPressed() }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(rootFocusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || dialogState != HexDialogState.None || isLoading) {
                    return@onPreviewKeyEvent false
                }
                val ctrl = event.isCtrlPressed
                val shift = event.isShiftPressed
                val bpr = bytesPerRowState.toLong()
                when {
                    ctrl && event.key == Key.Z && shift -> { performRedo(); true }
                    ctrl && event.key == Key.Z -> { performUndo(); true }
                    ctrl && event.key == Key.Y -> { performRedo(); true }
                    ctrl && event.key == Key.S -> { performSave(); true }
                    ctrl && event.key == Key.F -> { dialogState = HexDialogState.Search; true }
                    ctrl && event.key == Key.G -> { dialogState = HexDialogState.Goto; true }
                    ctrl && event.key == Key.C -> { copySelectionHex(); true }
                    ctrl && event.key == Key.V -> {
                        dialogState = HexDialogState.PasteFrom(PasteFormat.HEX, readClipboardText()); true
                    }
                    ctrl && event.key == Key.A -> { dialogState = HexDialogState.SelectRange; true }
                    event.key == Key.Insert -> { toggleEditMode(); true }
                    event.key == Key.F3 -> {
                        activeSearch?.let { st ->
                            executeSearch(
                                st,
                                forward = !shift,
                                startOffset = if (shift) cursorOffset else (cursorOffset + 1L).coerceAtMost(fileSize)
                            )
                        } ?: run { dialogState = HexDialogState.Search }
                        true
                    }
                    event.key == Key.Escape -> {
                        if (hasSelection) clearSelection() else activeSearch = null; true
                    }
                    event.key == Key.Tab -> {
                        switchPaneFocus(
                            if (paneFocus == HexPaneFocus.HEX) HexPaneFocus.ASCII else HexPaneFocus.HEX,
                            requestInput = false
                        )
                        true
                    }
                    event.key == Key.DirectionLeft -> { moveCursor(cursorOffset - 1L, shift); true }
                    event.key == Key.DirectionRight -> { moveCursor(cursorOffset + 1L, shift); true }
                    event.key == Key.DirectionUp -> { moveCursor(cursorOffset - bpr, shift); true }
                    event.key == Key.DirectionDown -> { moveCursor(cursorOffset + bpr, shift); true }
                    event.key == Key.PageUp -> { moveCursor(cursorOffset - bpr * 16L, shift); true }
                    event.key == Key.PageDown -> { moveCursor(cursorOffset + bpr * 16L, shift); true }
                    event.key == Key.MoveHome -> {
                        moveCursor(if (ctrl) 0L else (cursorOffset / bpr) * bpr, shift); true
                    }
                    event.key == Key.MoveEnd -> {
                        val maxOff = maxCursorOffset()
                        val rowEnd = ((cursorOffset / bpr) * bpr + bpr - 1L).coerceAtMost(maxOff)
                        moveCursor(if (ctrl) maxOff else rowEnd, shift)
                        true
                    }
                    event.key == Key.Backspace -> { performDelete(backspace = true); true }
                    event.key == Key.Delete -> { performDelete(backspace = false); true }
                    !ctrl -> {
                        val cp = event.utf16CodePoint
                        if (paneFocus == HexPaneFocus.HEX) {
                            val nibble = when (cp) {
                                in '0'.code..'9'.code -> cp - '0'.code
                                in 'a'.code..'f'.code -> cp - 'a'.code + 10
                                in 'A'.code..'F'.code -> cp - 'A'.code + 10
                                else -> -1
                            }
                            if (nibble >= 0) { inputHexNibble(nibble); true } else false
                        } else if (cp in 0x20..0x7E) {
                            inputAsciiText(cp.toChar().toString()); true
                        } else false
                    }
                    else -> false
                }
            },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                HexEditorTopBar(
                    fileName = node.name,
                    isDirty = isDirty,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    isWritable = isWritable,
                    isLoading = isLoading,
                    isSaving = isSaving,
                    onBack = { handleBackPressed() },
                    onUndo = { performUndo() },
                    onRedo = { performRedo() },
                    onSave = { performSave() },
                    onOpenSearch = { dialogState = HexDialogState.Search },
                    onOpenGoto = { dialogState = HexDialogState.Goto },
                    onOpenPasteFormat = { fmt ->
                        dialogState = HexDialogState.PasteFrom(fmt, readClipboardText())
                    }
                )
                val st = activeSearch
                HexSearchStrip(
                    visible = st != null || searchProgress != null,
                    label = st?.let { "${it.format.label} (${it.endianness.label}): ${it.query}" }.orEmpty(),
                    searchProgress = searchProgress,
                    canNavigate = st != null,
                    onPrevious = { st?.let { executeSearch(it, forward = false, startOffset = cursorOffset) } },
                    onNext = {
                        st?.let {
                            executeSearch(it, forward = true, startOffset = (cursorOffset + 1L).coerceAtMost(fileSize))
                        }
                    },
                    onClose = {
                        searchJob?.cancel()
                        searchProgress = null
                        activeSearch = null
                    }
                )
            }
        },
        bottomBar = {
            HexEditorBottomBar(
                isWritable = isWritable,
                anyKeyboardActive = showHexKeypad || shouldShowSystemIme,
                showHexKeypad = showHexKeypad,
                cursorOffset = cursorOffset,
                fileSize = fileSize,
                addressFormat = addressFormat,
                selectionRange = selectionRange,
                bottomSelectionMenuExpanded = bottomSelectionMenuExpanded,
                editMode = editMode,
                paneFocus = paneFocus,
                onToggleKeyboard = {
                    if (hasSelection) {
                        clearSelection()
                        keypadUserEnabled = true
                        if (paneFocus == HexPaneFocus.ASCII) imeRequestTick++
                    } else {
                        val next = !keypadUserEnabled
                        keypadUserEnabled = next
                        if (next && paneFocus == HexPaneFocus.ASCII) imeRequestTick++
                    }
                },
                onCycleAddressFormat = { addressFormat = addressFormat.next() },
                onCopyAddress = { formatted, toast -> copyToClipboard("hex_address", formatted, toast) },
                onOpenSelectionMenu = { bottomSelectionMenuExpanded = true },
                onDismissSelectionMenu = { bottomSelectionMenuExpanded = false },
                onSelectRange = {
                    bottomSelectionMenuExpanded = false
                    dialogState = HexDialogState.SelectRange
                },
                onCopy = {
                    bottomSelectionMenuExpanded = false
                    copySelectionHex()
                },
                onCopyAs = {
                    bottomSelectionMenuExpanded = false
                    readTargetBytesForCopy()?.let { dialogState = HexDialogState.CopyAs(it) }
                },
                onDelete = {
                    bottomSelectionMenuExpanded = false
                    performDelete(backspace = false)
                },
                onZeroFill = {
                    bottomSelectionMenuExpanded = false
                    performZeroFill()
                },
                onToggleEditMode = { toggleEditMode() },
                onTogglePaneFocus = {
                    switchPaneFocus(
                        if (paneFocus == HexPaneFocus.HEX) HexPaneFocus.ASCII else HexPaneFocus.HEX,
                        requestInput = true
                    )
                },
                keypadContent = {
                    HexKeypad(
                        editMode = editMode,
                        onNibble = { inputHexNibble(it) },
                        onLeft = { moveCursor(cursorOffset - 1L) },
                        onRight = { moveCursor(cursorOffset + 1L) },
                        onUp = { moveCursor(cursorOffset - bytesPerRowState.toLong()) },
                        onDown = { moveCursor(cursorOffset + bytesPerRowState.toLong()) },
                        onBackspace = { performDelete(backspace = true) },
                        onDelete = { performDelete(backspace = false) },
                        onToggleEditMode = { toggleEditMode() },
                        onSwitchToAscii = { switchPaneFocus(HexPaneFocus.ASCII, requestInput = true) }
                    )
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val density = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val monoStyle = remember { TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
            val charWidthDp = remember(textMeasurer, density) {
                val px = textMeasurer.measure("0", monoStyle).size.width
                with(density) { px.toDp().coerceAtLeast(7.5.dp) }
            }
            val metrics = remember(maxWidth, charWidthDp, fileSize) {
                computeAdaptiveMetrics(maxWidth, charWidthDp, fileSize)
            }

            LaunchedEffect(metrics.bytesPerRow) { bytesPerRowState = metrics.bytesPerRow }

            val latestOnAsciiCommit by rememberUpdatedState<(String) -> Unit> { inputAsciiText(it) }
            val latestOnAsciiBackspace by rememberUpdatedState<() -> Unit> { performDelete(backspace = true) }
            AndroidView(
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f),
                factory = { ctx ->
                    AsciiImeBridgeView(ctx).apply {
                        onTextCommit = { latestOnAsciiCommit(it) }
                        onBackspaceKey = { latestOnAsciiBackspace() }
                        asciiImeBridgeRef = this
                    }
                },
                update = { view ->
                    view.onTextCommit = { latestOnAsciiCommit(it) }
                    view.onBackspaceKey = { latestOnAsciiBackspace() }
                }
            )

            Column(modifier = Modifier.fillMaxSize()) {
                HexByteRuler(
                    metrics = metrics,
                    cursorColumn = (cursorOffset % metrics.bytesPerRow).toInt()
                )
                HorizontalDivider()

                var viewportSize by remember { mutableStateOf(IntSize.Zero) }
                var activeDragPos by remember { mutableStateOf<Offset?>(null) }
                var activeDragPane by remember { mutableStateOf<HexPaneFocus?>(null) }

                val latestMetrics by rememberUpdatedState(metrics)
                val latestFileSize by rememberUpdatedState(fileSize)
                val latestIsWritable by rememberUpdatedState(isWritable)
                val latestCursorOffset by rememberUpdatedState(cursorOffset)
                val latestSelectionRange by rememberUpdatedState(selectionRange)
                val latestKeypadEnabled by rememberUpdatedState(keypadUserEnabled)

                fun hitTest(pos: Offset, lockedPane: HexPaneFocus?, allowEof: Boolean): ByteHit? =
                    hitTestHexPointer(
                        pos = pos,
                        lockedPane = lockedPane,
                        allowEof = allowEof,
                        totalSize = latestFileSize,
                        isWritable = latestIsWritable,
                        visibleItems = listState.layoutInfo.visibleItemsInfo,
                        metrics = latestMetrics,
                        density = density
                    )

                LaunchedEffect(activeDragPos != null) {
                    if (activeDragPos == null) return@LaunchedEffect
                    val edgeZonePx = with(density) { 48.dp.toPx() }
                    val maxStepPx = with(density) { 18.dp.toPx() }
                    while (isActive) {
                        val pos = activeDragPos ?: break
                        val height = viewportSize.height.toFloat()
                        if (height > 0f) {
                            val delta = when {
                                pos.y < edgeZonePx -> -maxStepPx * ((edgeZonePx - pos.y) / edgeZonePx).coerceIn(0.15f, 1f)
                                pos.y > height - edgeZonePx -> maxStepPx * ((pos.y - (height - edgeZonePx)) / edgeZonePx).coerceIn(0.15f, 1f)
                                else -> 0f
                            }
                            if (delta != 0f) {
                                listState.scrollBy(delta)
                                hitTest(pos, activeDragPane, allowEof = false)?.let { hit ->
                                    selectionEnd = hit.offset
                                    cursorOffset = hit.offset
                                }
                            }
                        }
                        delay(16L.milliseconds)
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onSizeChanged { viewportSize = it }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { tapPos ->
                                    val hit = hitTest(tapPos, lockedPane = null, allowEof = true)
                                        ?: return@detectTapGestures
                                    if (latestSelectionRange != null) clearSelection()
                                    val previousPane = paneFocus
                                    paneFocus = hit.pane
                                    if (latestCursorOffset == hit.offset &&
                                        hit.pane == HexPaneFocus.HEX &&
                                        previousPane == HexPaneFocus.HEX &&
                                        hit.offset < latestFileSize
                                    ) {
                                        activeNibble = 1 - activeNibble
                                    } else {
                                        cursorOffset = hit.offset
                                        activeNibble = 0
                                    }
                                    if (hit.pane == HexPaneFocus.ASCII && latestKeypadEnabled) imeRequestTick++
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startOffset ->
                                    val hit = hitTest(startOffset, lockedPane = null, allowEof = false)
                                        ?: return@detectDragGesturesAfterLongPress
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    inlineSelectionMenuExpanded = false
                                    bottomSelectionMenuExpanded = false
                                    paneFocus = hit.pane
                                    activeNibble = 0
                                    cursorOffset = hit.offset
                                    selectionAnchor = hit.offset
                                    selectionEnd = hit.offset
                                    activeDragPane = hit.pane
                                    activeDragPos = startOffset
                                },
                                onDrag = { change, _ ->
                                    val locked = activeDragPane ?: return@detectDragGesturesAfterLongPress
                                    change.consume()
                                    activeDragPos = change.position
                                    hitTest(change.position, locked, allowEof = false)?.let { hit ->
                                        if (selectionEnd != hit.offset) {
                                            selectionEnd = hit.offset
                                            cursorOffset = hit.offset
                                        }
                                    }
                                },
                                onDragEnd = {
                                    val releasePos = activeDragPos
                                    activeDragPos = null
                                    activeDragPane = null
                                    if (selectionAnchor != null && selectionEnd != null && releasePos != null) {
                                        inlineMenuAnchorPx = releasePos
                                        inlineSelectionMenuExpanded = true
                                    }
                                },
                                onDragCancel = {
                                    activeDragPos = null
                                    activeDragPane = null
                                }
                            )
                        }
                ) {
                    val doc = document
                    when {
                        isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        loadError != null -> Text(
                            text = loadError!!,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(16.dp)
                        )
                        doc == null || (fileSize == 0L && !isWritable) -> Text(
                            text = stringResource(R.string.hex_empty_file),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                        else -> {
                            val bpr = metrics.bytesPerRow
                            val totalSlots = if (isWritable) fileSize + 1L else fileSize
                            val rowCount = ((totalSlots + bpr - 1L) / bpr)
                                .coerceAtMost(Int.MAX_VALUE.toLong())
                                .toInt()

                            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                                items(count = rowCount, key = { rowIndex -> rowIndex.toLong() * bpr }) { rowIndex ->
                                    val rowOffset = rowIndex.toLong() * bpr
                                    val rowData = remember(docVersion, rowOffset, bpr, fileSize) {
                                        if (rowOffset < fileSize) doc.readRange(rowOffset, bpr) else null
                                    }
                                    HexEditorRow(
                                        rowIndex = rowIndex,
                                        rowOffset = rowOffset,
                                        rowData = rowData,
                                        fileSize = fileSize,
                                        isWritable = isWritable,
                                        metrics = metrics,
                                        cursorOffset = cursorOffset,
                                        activeNibble = activeNibble,
                                        paneFocus = paneFocus,
                                        editMode = editMode,
                                        selectionRange = selectionRange,
                                        searchMatchRange = activeSearch?.matchRange
                                    )
                                }
                            }
                        }
                    }

                    val menuAnchor = inlineMenuAnchorPx
                    if (inlineSelectionMenuExpanded && menuAnchor != null) {
                        Box(
                            modifier = Modifier.offset {
                                IntOffset(
                                    menuAnchor.x.roundToInt().coerceIn(0, viewportSize.width.coerceAtLeast(1)),
                                    menuAnchor.y.roundToInt().coerceIn(0, viewportSize.height.coerceAtLeast(1))
                                )
                            }
                        ) {
                            SelectionActionDropdown(
                                expanded = true,
                                writable = isWritable,
                                onDismiss = { inlineSelectionMenuExpanded = false },
                                onSelectRange = {
                                    inlineSelectionMenuExpanded = false
                                    dialogState = HexDialogState.SelectRange
                                },
                                onCopy = {
                                    inlineSelectionMenuExpanded = false
                                    copySelectionHex()
                                },
                                onCopyAs = {
                                    inlineSelectionMenuExpanded = false
                                    readTargetBytesForCopy()?.let { dialogState = HexDialogState.CopyAs(it) }
                                },
                                onDelete = {
                                    inlineSelectionMenuExpanded = false
                                    performDelete(backspace = false)
                                },
                                onZeroFill = {
                                    inlineSelectionMenuExpanded = false
                                    performZeroFill()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    when (val dlg = dialogState) {
        HexDialogState.None -> Unit
        HexDialogState.Goto -> HexGotoDialog(
            currentOffset = cursorOffset,
            fileSize = fileSize,
            onDismiss = { dialogState = HexDialogState.None },
            onConfirm = { target ->
                dialogState = HexDialogState.None
                moveCursor(target)
            }
        )
        HexDialogState.SelectRange -> HexSelectRangeDialog(
            initialStart = selectionRange?.first ?: cursorOffset.coerceAtMost((fileSize - 1L).coerceAtLeast(0L)),
            initialEnd = selectionRange?.last ?: cursorOffset.coerceAtMost((fileSize - 1L).coerceAtLeast(0L)),
            fileSize = fileSize,
            onDismiss = { dialogState = HexDialogState.None },
            onConfirm = { start, end ->
                dialogState = HexDialogState.None
                if (fileSize <= 0L) return@HexSelectRangeDialog
                val maxSel = fileSize - 1L
                val clampedStart = start.coerceIn(0L, maxSel)
                val clampedEnd = end.coerceIn(0L, maxSel)
                selectionAnchor = clampedStart
                selectionEnd = clampedEnd
                cursorOffset = clampedStart
                activeNibble = 0
                ensureVisible(clampedStart)
            }
        )
        HexDialogState.Search -> HexSearchDialog(
            initialQuery = lastSearchQuery,
            initialFormat = lastSearchFormat,
            initialEndianness = lastSearchEndian,
            initialIgnoreCase = lastSearchIgnoreCase,
            onDismiss = { dialogState = HexDialogState.None },
            onSearch = { query, format, endian, ignoreCase ->
                dialogState = HexDialogState.None
                lastSearchQuery = query
                lastSearchFormat = format
                lastSearchEndian = endian
                lastSearchIgnoreCase = ignoreCase
                HexFormatCodec.compileSearchPattern(query, format, endian, ignoreCase)?.let { compiled ->
                    val state = ActiveSearchState(query, format, endian, ignoreCase, compiled)
                    activeSearch = state
                    executeSearch(state, forward = true, startOffset = cursorOffset)
                }
            }
        )
        is HexDialogState.PasteFrom -> HexPasteFromDialog(
            format = dlg.format,
            initialText = dlg.initialText,
            onDismiss = { dialogState = HexDialogState.None },
            onConfirm = { bytes, insertMode ->
                dialogState = HexDialogState.None
                val doc = document ?: return@HexPasteFromDialog
                if (bytes.isEmpty()) return@HexPasteFromDialog
                val start = (selectionRange?.first ?: cursorOffset).coerceIn(0L, doc.size)
                writeBytesAt(doc, start, bytes, insertMode = insertMode || editMode == HexEditMode.INSERT)
                clearSelection()
                cursorOffset = (start + bytes.size.toLong()).coerceAtMost(maxCursorOffset(doc.size, doc.isWritable))
                activeNibble = 0
                syncDocMeta(doc)
                ensureVisible(cursorOffset)
            }
        )
        is HexDialogState.CopyAs -> HexCopyAsDialog(
            bytes = dlg.bytes,
            onDismiss = { dialogState = HexDialogState.None },
            onCopy = { formatted ->
                dialogState = HexDialogState.None
                copyToClipboard("hex_copy_as", formatted)
            }
        )
        HexDialogState.UnsavedClose -> HexUnsavedDialog(
            fileName = node.name,
            onSave = {
                dialogState = HexDialogState.None
                performSave(closeAfter = true)
            },
            onDiscard = {
                dialogState = HexDialogState.None
                onClose()
            },
            onCancel = { dialogState = HexDialogState.None }
        )
    }
}

private const val MAX_CLIPBOARD_BYTES = 1024L * 1024L