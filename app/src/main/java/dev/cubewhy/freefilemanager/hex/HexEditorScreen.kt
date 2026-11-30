package dev.cubewhy.freefilemanager.hex

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private enum class HexEditMode {
    OVERWRITE,
    INSERT;

    fun toggle(): HexEditMode = when (this) {
        OVERWRITE -> INSERT
        INSERT -> OVERWRITE
    }

    val shortLabel: String
        get() = when (this) {
            OVERWRITE -> "OVR"
            INSERT -> "INS"
        }
}

private sealed interface HexDialogState {
    data object None : HexDialogState
    data object Search : HexDialogState
    data object Goto : HexDialogState
    data object SelectRange : HexDialogState
    data class PasteFrom(val format: PasteFormat, val initialText: String) : HexDialogState
    data class CopyAs(val bytes: ByteArray) : HexDialogState {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as CopyAs

            return bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int {
            return bytes.contentHashCode()
        }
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

private data class HexLayoutMetrics(
    val bytesPerRow: Int,
    val addrDigits: Int,
    val outerPad: Dp,
    val paneGap: Dp,
    val addrWidth: Dp,
    val hexCellWidth: Dp,
    val hexGap: Dp,
    val groupGap: Dp,
    val asciiCellWidth: Dp
)

private data class ByteHit(
    val offset: Long,
    val pane: HexPaneFocus
)

private class AsciiImeBridgeView(context: Context) : View(context) {
    var onTextCommit: (String) -> Unit = {}
    var onBackspaceKey: () -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) {
                    onTextCommit(text.toString())
                }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) {
                    onTextCommit(text.toString())
                }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) {
                    repeat(beforeLength) { onBackspaceKey() }
                }
                return true
            }

            override fun sendKeyEvent(event: android.view.KeyEvent): Boolean {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    if (event.keyCode == android.view.KeyEvent.KEYCODE_DEL) {
                        onBackspaceKey()
                        return true
                    }
                    if (!event.isCtrlPressed && !event.isAltPressed) {
                        val cp = event.unicodeChar
                        if (cp in 0x20..0x7E) {
                            onTextCommit(cp.toChar().toString())
                            return true
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }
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

    // Cursor, edit mode & synchronized selection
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
            val lo = minOf(a, b).coerceIn(0L, max)
            val hi = maxOf(a, b).coerceIn(0L, max)
            lo..hi
        } else {
            null
        }
    }
    val hasSelection = selectionRange != null

    // Keyboard & IME coordination
    var keypadUserEnabled by remember(node.uri) { mutableStateOf(true) }
    var imeRequestTick by remember(node.uri) { mutableIntStateOf(0) }
    var asciiImeBridgeRef by remember { mutableStateOf<AsciiImeBridgeView?>(null) }
    var addressFormat by remember { mutableStateOf(AddressFormat.HEX_PREFIX) }
    var bytesPerRowState by remember { mutableIntStateOf(8) }

    // Menus & dialogs
    var toolbarMenuExpanded by remember { mutableStateOf(false) }
    var pasteSubmenuExpanded by remember { mutableStateOf(false) }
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

    // Search state
    var lastSearchQuery by remember { mutableStateOf("") }
    var lastSearchFormat by remember { mutableStateOf(HexSearchFormat.HEX) }
    var lastSearchEndian by remember { mutableStateOf(HexEndianness.LITTLE) }
    var lastSearchIgnoreCase by remember { mutableStateOf(true) }
    var activeSearch by remember { mutableStateOf<ActiveSearchState?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchProgress by remember { mutableStateOf<Float?>(null) }

    // When writable, cursorOffset == size represents the virtual EOF append position.
    fun maxCursorOffset(size: Long = fileSize, writable: Boolean = isWritable): Long {
        return if (writable) size else (size - 1L).coerceAtLeast(0L)
    }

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
            val maxOff = maxCursorOffset(fileSize, doc.isWritable)
            cursorOffset = cursorOffset.coerceIn(0L, maxOff)
            if (cursorOffset >= fileSize) {
                activeNibble = 0
            }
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
            if (selectionAnchor == null) {
                selectionAnchor = cursorOffset.coerceIn(0L, maxSel)
            }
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
            if (nextFocus == HexPaneFocus.ASCII) {
                imeRequestTick++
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

        // Append a new byte when the file is empty or the cursor is at EOF (in either mode).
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
                // Insert a new byte at cursorOffset with the typed high nibble; stay to fill low nibble.
                doc.insertBytes(cursorOffset, byteArrayOf((maskedNibble shl 4).toByte()))
                activeNibble = 1
                syncDocMeta(doc)
                ensureVisible(cursorOffset)
            } else {
                val curByte = doc.readByte(cursorOffset) ?: 0
                val newByte = (curByte and 0xF0) or maskedNibble
                doc.overwriteByte(cursorOffset, newByte.toByte())
                activeNibble = 0
                cursorOffset = (cursorOffset + 1L).coerceAtMost(doc.size)
                syncDocMeta(doc)
                ensureVisible(cursorOffset)
            }
            return
        }

        // Overwrite mode on an existing byte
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
            // Advance past the last byte into EOF so continued typing appends seamlessly.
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

        if (editMode == HexEditMode.INSERT || start >= doc.size) {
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
            val len = sel.last - sel.first + 1L
            doc.deleteRange(sel.first, len)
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
                    // Remove the half-entered newly inserted byte.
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
        } else {
            // Forward delete does nothing when cursor is at EOF.
            if (cursorOffset >= doc.size) return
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
        if (doc.size == 0L) return
        if (selectionRange == null && cursorOffset >= doc.size) return
        val start = selectionRange?.first ?: cursorOffset
        val len = if (selectionRange != null) (selectionRange.last - selectionRange.first + 1L) else 1L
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
        val len = if (sel != null) (sel.last - sel.first + 1L) else 1L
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
            runCatching {
                doc.saveTo(vfsManager, node.uri)
            }.onSuccess {
                isSaving = false
                syncDocMeta(doc)
                onMessage(savedMsg)
                if (closeAfter) onClose()
            }.onFailure { err ->
                isSaving = false
                onMessage(err.message ?: "Save failed")
            }
        }
    }

    fun executeSearch(
        state: ActiveSearchState,
        forward: Boolean,
        startOffset: Long
    ) {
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
                selectionEnd =
                    (hit + state.pattern.length - 1L).coerceAtMost((doc.size - 1L).coerceAtLeast(0L))
                ensureVisible(hit)
            } else {
                activeSearch = state.copy(matchStart = null)
                onMessage(notFoundMsg)
            }
        }
    }

    // Show / hide system soft keyboard strictly according to ASCII mode & selection state
    LaunchedEffect(shouldShowSystemIme, imeRequestTick, dialogState) {
        val bridge = asciiImeBridgeRef ?: return@LaunchedEffect
        val imm = context.getSystemService(InputMethodManager::class.java)
        if (shouldShowSystemIme) {
            bridge.requestFocus()
            bridge.post {
                imm?.showSoftInput(bridge, InputMethodManager.SHOW_IMPLICIT)
            }
        } else if (dialogState == HexDialogState.None) {
            imm?.hideSoftInputFromWindow(bridge.windowToken, 0)
            bridge.clearFocus()
            runCatching { rootFocusRequester.requestFocus() }
        } else {
            bridge.clearFocus()
        }
    }

    // Load backing file
    LaunchedEffect(node.uri) {
        isLoading = true
        loadError = null
        runCatching {
            HexDocument.open(context.cacheDir, node, vfsManager)
        }.onSuccess { opened ->
            document = opened
            isLoading = false
            syncDocMeta(opened)
        }.onFailure { err ->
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
        if (!isLoading) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    DisposableEffect(node.uri) {
        onDispose {
            asciiImeBridgeRef?.let { bridge ->
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm?.hideSoftInputFromWindow(bridge.windowToken, 0)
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
                    ctrl && event.key == Key.Z && shift -> {
                        performRedo(); true
                    }

                    ctrl && event.key == Key.Z -> {
                        performUndo(); true
                    }

                    ctrl && event.key == Key.Y -> {
                        performRedo(); true
                    }

                    ctrl && event.key == Key.S -> {
                        performSave(); true
                    }

                    ctrl && event.key == Key.F -> {
                        dialogState = HexDialogState.Search; true
                    }

                    ctrl && event.key == Key.G -> {
                        dialogState = HexDialogState.Goto; true
                    }

                    ctrl && event.key == Key.C -> {
                        readTargetBytesForCopy()?.let {
                            copyToClipboard(
                                "hex",
                                HexFormatCodec.formatBytes(it, CopyAsFormat.HEX_SPACED)
                            )
                        }
                        true
                    }

                    ctrl && event.key == Key.V -> {
                        dialogState = HexDialogState.PasteFrom(PasteFormat.HEX, readClipboardText())
                        true
                    }

                    ctrl && event.key == Key.A -> {
                        dialogState = HexDialogState.SelectRange
                        true
                    }

                    event.key == Key.Insert -> {
                        toggleEditMode()
                        true
                    }

                    event.key == Key.F3 -> {
                        activeSearch?.let { st ->
                            if (shift) {
                                executeSearch(st, forward = false, startOffset = cursorOffset)
                            } else {
                                executeSearch(
                                    st,
                                    forward = true,
                                    startOffset = (cursorOffset + 1L).coerceAtMost(fileSize)
                                )
                            }
                        } ?: run { dialogState = HexDialogState.Search }
                        true
                    }

                    event.key == Key.Escape -> {
                        if (hasSelection) clearSelection() else activeSearch = null
                        true
                    }

                    event.key == Key.Tab -> {
                        switchPaneFocus(
                            if (paneFocus == HexPaneFocus.HEX) HexPaneFocus.ASCII else HexPaneFocus.HEX,
                            requestInput = false
                        )
                        true
                    }

                    event.key == Key.DirectionLeft -> {
                        moveCursor(cursorOffset - 1L, shift); true
                    }

                    event.key == Key.DirectionRight -> {
                        moveCursor(cursorOffset + 1L, shift); true
                    }

                    event.key == Key.DirectionUp -> {
                        moveCursor(cursorOffset - bpr, shift); true
                    }

                    event.key == Key.DirectionDown -> {
                        moveCursor(cursorOffset + bpr, shift); true
                    }

                    event.key == Key.PageUp -> {
                        moveCursor(cursorOffset - bpr * 16L, shift); true
                    }

                    event.key == Key.PageDown -> {
                        moveCursor(cursorOffset + bpr * 16L, shift); true
                    }

                    event.key == Key.MoveHome -> {
                        val rowStart = (cursorOffset / bpr) * bpr
                        moveCursor(if (ctrl) 0L else rowStart, shift)
                        true
                    }

                    event.key == Key.MoveEnd -> {
                        val maxOff = maxCursorOffset()
                        val rowEnd = ((cursorOffset / bpr) * bpr + bpr - 1L).coerceAtMost(maxOff)
                        moveCursor(if (ctrl) maxOff else rowEnd, shift)
                        true
                    }

                    event.key == Key.Backspace -> {
                        performDelete(backspace = true); true
                    }

                    event.key == Key.Delete -> {
                        performDelete(backspace = false); true
                    }

                    !ctrl -> {
                        val cp = event.utf16CodePoint
                        if (paneFocus == HexPaneFocus.HEX) {
                            val nibble = when (cp) {
                                in '0'.code..'9'.code -> cp - '0'.code
                                in 'a'.code..'f'.code -> cp - 'a'.code + 10
                                in 'A'.code..'F'.code -> cp - 'A'.code + 10
                                else -> -1
                            }
                            if (nibble >= 0) {
                                inputHexNibble(nibble)
                                true
                            } else false
                        } else {
                            if (cp in 0x20..0x7E) {
                                inputAsciiText(cp.toChar().toString())
                                true
                            } else false
                        }
                    }

                    else -> false
                }
            },
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Toolbar: Back, Filename, Undo, Redo, Save, Hamburger Menu
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .height(50.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { handleBackPressed() }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back)
                            )
                        }

                        Text(
                            text = if (isDirty) "* ${node.name}" else node.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (isDirty) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )

                        IconButton(onClick = { performUndo() }, enabled = canUndo && !isSaving) {
                            Icon(
                                Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.cd_undo)
                            )
                        }

                        IconButton(onClick = { performRedo() }, enabled = canRedo && !isSaving) {
                            Icon(
                                Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.cd_redo)
                            )
                        }

                        IconButton(
                            onClick = { performSave() },
                            enabled = isWritable && !isLoading && !isSaving
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.Default.Save,
                                    contentDescription = stringResource(R.string.cd_save),
                                    tint = if (isDirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Box {
                            IconButton(
                                onClick = {
                                    pasteSubmenuExpanded = false
                                    toolbarMenuExpanded = true
                                }
                            ) {
                                Icon(
                                    Icons.Default.Menu,
                                    contentDescription = stringResource(R.string.cd_editor_menu)
                                )
                            }

                            DropdownMenu(
                                expanded = toolbarMenuExpanded,
                                onDismissRequest = {
                                    toolbarMenuExpanded = false
                                    pasteSubmenuExpanded = false
                                }
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Search,
                                            contentDescription = null
                                        )
                                    },
                                    text = { Text(stringResource(R.string.hex_menu_search)) },
                                    onClick = {
                                        toolbarMenuExpanded = false
                                        dialogState = HexDialogState.Search
                                    }
                                )
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.MyLocation,
                                            contentDescription = null
                                        )
                                    },
                                    text = { Text(stringResource(R.string.hex_menu_goto)) },
                                    onClick = {
                                        toolbarMenuExpanded = false
                                        dialogState = HexDialogState.Goto
                                    }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.ContentPaste,
                                            contentDescription = null
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            Icons.Default.ExpandMore,
                                            contentDescription = null
                                        )
                                    },
                                    text = { Text(stringResource(R.string.hex_menu_paste_from)) },
                                    enabled = isWritable,
                                    onClick = { pasteSubmenuExpanded = !pasteSubmenuExpanded }
                                )
                                if (pasteSubmenuExpanded) {
                                    val pasteItems = listOf(
                                        PasteFormat.HEX to R.string.hex_paste_hex,
                                        PasteFormat.DECIMAL to R.string.hex_paste_decimal,
                                        PasteFormat.BINARY to R.string.hex_paste_binary,
                                        PasteFormat.ASCII to R.string.hex_paste_ascii,
                                        PasteFormat.BASE64 to R.string.hex_paste_base64
                                    )
                                    pasteItems.forEach { (fmt, labelRes) ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = stringResource(labelRes),
                                                    modifier = Modifier.padding(start = 24.dp),
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                            },
                                            onClick = {
                                                toolbarMenuExpanded = false
                                                pasteSubmenuExpanded = false
                                                dialogState = HexDialogState.PasteFrom(
                                                    fmt,
                                                    readClipboardText()
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Active search navigation strip
                AnimatedVisibility(visible = activeSearch != null || searchProgress != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(36.dp)
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val st = activeSearch
                                Text(
                                    text = if (searchProgress != null) {
                                        stringResource(R.string.hex_search_searching)
                                    } else if (st != null) {
                                        "${st.format.label} (${st.endianness.label}): ${st.query}"
                                    } else "",
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        st?.let {
                                            executeSearch(
                                                it,
                                                forward = false,
                                                startOffset = cursorOffset
                                            )
                                        }
                                    },
                                    enabled = st != null && searchProgress == null,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.KeyboardArrowUp,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        st?.let {
                                            executeSearch(
                                                it,
                                                forward = true,
                                                startOffset = (cursorOffset + 1L).coerceAtMost(
                                                    fileSize
                                                )
                                            )
                                        }
                                    },
                                    enabled = st != null && searchProgress == null,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        searchJob?.cancel()
                                        searchProgress = null
                                        activeSearch = null
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            searchProgress?.let { p ->
                                LinearProgressIndicator(
                                    progress = { p },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(2.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val anyKeyboardActive = showHexKeypad || shouldShowSystemIme
                        IconButton(
                            onClick = {
                                if (hasSelection) {
                                    clearSelection()
                                    keypadUserEnabled = true
                                    if (paneFocus == HexPaneFocus.ASCII) imeRequestTick++
                                } else {
                                    val next = !keypadUserEnabled
                                    keypadUserEnabled = next
                                    if (next && paneFocus == HexPaneFocus.ASCII) {
                                        imeRequestTick++
                                    }
                                }
                            },
                            enabled = isWritable
                        ) {
                            Icon(
                                imageVector = if (anyKeyboardActive) Icons.Default.KeyboardHide else Icons.Default.Keyboard,
                                contentDescription = stringResource(R.string.hex_cd_toggle_keypad),
                                tint = if (anyKeyboardActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }

                        val formattedAddress = remember(cursorOffset, fileSize, addressFormat) {
                            addressFormat.format(cursorOffset, fileSize)
                        }

                        val copiedToastMessage =
                            stringResource(R.string.hex_address_copied, formattedAddress)

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .combinedClickable(
                                    onClick = { addressFormat = addressFormat.next() },
                                    onLongClick = {
                                        copyToClipboard(
                                            label = "hex_address",
                                            text = formattedAddress,
                                            toast = copiedToastMessage
                                        )
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (isWritable && cursorOffset >= fileSize) {
                                    "$formattedAddress (EOF)"
                                } else {
                                    formattedAddress
                                },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        if (selectionRange != null) {
                            Box {
                                TextButton(onClick = { bottomSelectionMenuExpanded = true }) {
                                    Text(
                                        text = stringResource(
                                            R.string.hex_selected_bytes,
                                            selectionRange.last - selectionRange.first + 1L
                                        ),
                                        fontSize = 12.sp
                                    )
                                }
                                SelectionActionDropdown(
                                    expanded = bottomSelectionMenuExpanded,
                                    writable = isWritable,
                                    onDismiss = { bottomSelectionMenuExpanded = false },
                                    onSelectRange = {
                                        bottomSelectionMenuExpanded = false
                                        dialogState = HexDialogState.SelectRange
                                    },
                                    onCopy = {
                                        bottomSelectionMenuExpanded = false
                                        readTargetBytesForCopy()?.let {
                                            copyToClipboard(
                                                "hex",
                                                HexFormatCodec.formatBytes(
                                                    it,
                                                    CopyAsFormat.HEX_SPACED
                                                )
                                            )
                                        }
                                    },
                                    onCopyAs = {
                                        bottomSelectionMenuExpanded = false
                                        readTargetBytesForCopy()?.let {
                                            dialogState = HexDialogState.CopyAs(it)
                                        }
                                    },
                                    onDelete = {
                                        bottomSelectionMenuExpanded = false
                                        performDelete(backspace = false)
                                    },
                                    onZeroFill = {
                                        bottomSelectionMenuExpanded = false
                                        performZeroFill()
                                    }
                                )
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Edit mode toggle pill: Overwrite (OVR) vs Insert (INS)
                                if (isWritable) {
                                    val isInsert = editMode == HexEditMode.INSERT
                                    Surface(
                                        color = if (isInsert) {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        },
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { toggleEditMode() }
                                    ) {
                                        Text(
                                            text = editMode.shortLabel,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isInsert) {
                                                MaterialTheme.colorScheme.onTertiaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                        )
                                    }
                                }

                                // Pane switch pill: switches between built-in Hex keypad & system IME for ASCII
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            switchPaneFocus(
                                                if (paneFocus == HexPaneFocus.HEX) HexPaneFocus.ASCII else HexPaneFocus.HEX,
                                                requestInput = true
                                            )
                                        }
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (paneFocus == HexPaneFocus.HEX) R.string.hex_mode_hex else R.string.hex_mode_ascii
                                        ),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Built-in Hex Keypad (only in HEX mode, auto-hidden when selection is active or in ASCII mode)
                    AnimatedVisibility(visible = showHexKeypad) {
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
                            onSwitchToAscii = {
                                switchPaneFocus(HexPaneFocus.ASCII, requestInput = true)
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val density = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val monoStyle = remember {
                TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp
                )
            }
            val charWidthDp = remember(textMeasurer, density) {
                val px = textMeasurer.measure("0", monoStyle).size.width
                with(density) { px.toDp().coerceAtLeast(7.5.dp) }
            }

            val metrics = remember(maxWidth, charWidthDp, fileSize) {
                computeAdaptiveMetrics(maxWidth, charWidthDp, fileSize)
            }

            LaunchedEffect(metrics.bytesPerRow) {
                bytesPerRowState = metrics.bytesPerRow
            }

            // Invisible 1dp native InputConnection bridge for system soft keyboard in ASCII mode
            val latestOnAsciiCommit by rememberUpdatedState<(String) -> Unit> { inputAsciiText(it) }
            val latestOnAsciiBackspace by rememberUpdatedState<() -> Unit> { performDelete(backspace = true) }
            AndroidView(
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f),
                factory = { ctx ->
                    AsciiImeBridgeView(ctx).apply {
                        onTextCommit = { text -> latestOnAsciiCommit(text) }
                        onBackspaceKey = { latestOnAsciiBackspace() }
                        asciiImeBridgeRef = this
                    }
                },
                update = { view ->
                    view.onTextCommit = { text -> latestOnAsciiCommit(text) }
                    view.onBackspaceKey = { latestOnAsciiBackspace() }
                }
            )

            Column(modifier = Modifier.fillMaxSize()) {
                // Topbar below toolbar: aligned byte ruler
                HexByteRuler(
                    metrics = metrics,
                    cursorColumn = (cursorOffset % metrics.bytesPerRow).toInt()
                )
                HorizontalDivider()

                // Viewport container handling tap + long-press-drag selection & anchored context menu
                var viewportSize by remember { mutableStateOf(IntSize.Zero) }
                var activeDragPos by remember { mutableStateOf<Offset?>(null) }
                var activeDragPane by remember { mutableStateOf<HexPaneFocus?>(null) }

                val latestMetrics by rememberUpdatedState(metrics)
                val latestFileSize by rememberUpdatedState(fileSize)
                val latestIsWritable by rememberUpdatedState(isWritable)
                val latestCursorOffset by rememberUpdatedState(cursorOffset)
                val latestSelectionRange by rememberUpdatedState(selectionRange)
                val latestKeypadEnabled by rememberUpdatedState(keypadUserEnabled)

                fun hitTestPointer(
                    pos: Offset,
                    lockedPane: HexPaneFocus?,
                    allowEof: Boolean
                ): ByteHit? {
                    val totalSize = latestFileSize
                    val writable = latestIsWritable
                    if (!allowEof && totalSize <= 0L) return null
                    if (allowEof && !writable && totalSize <= 0L) return null
                    val visible = listState.layoutInfo.visibleItemsInfo
                    if (visible.isEmpty()) return null

                    val y = pos.y
                    val matchedItem =
                        visible.firstOrNull { y >= it.offset && y < it.offset + it.size }
                            ?: if (y < visible.first().offset) visible.first() else visible.last()

                    val m = latestMetrics
                    val bpr = m.bytesPerRow
                    val outerPx = with(density) { m.outerPad.toPx() }
                    val addrPx = with(density) { m.addrWidth.toPx() }
                    val paneGapPx = with(density) { m.paneGap.toPx() }
                    val hexCellPx = with(density) { m.hexCellWidth.toPx() }
                    val hexGapPx = with(density) { m.hexGap.toPx() }
                    val groupGapPx = with(density) { m.groupGap.toPx() }
                    val asciiCellPx = with(density) { m.asciiCellWidth.toPx() }

                    val hexStartPx = outerPx + addrPx + paneGapPx
                    val groupsCount = (bpr - 1) / 4
                    val hexTotalPx =
                        hexCellPx * bpr + hexGapPx * (bpr - 1) + groupGapPx * groupsCount
                    val asciiStartPx = hexStartPx + hexTotalPx + paneGapPx

                    val targetPane = lockedPane ?: when {
                        pos.x >= asciiStartPx - paneGapPx * 0.5f -> HexPaneFocus.ASCII
                        pos.x >= hexStartPx - paneGapPx * 0.5f -> HexPaneFocus.HEX
                        else -> return null
                    }

                    val col = when (targetPane) {
                        HexPaneFocus.HEX -> {
                            var bestCol = 0
                            var bestDist = Float.MAX_VALUE
                            var curX = hexStartPx
                            for (c in 0 until bpr) {
                                if (c > 0) {
                                    curX += hexGapPx
                                    if (c % 4 == 0) curX += groupGapPx
                                }
                                val center = curX + hexCellPx * 0.5f
                                val dist = abs(pos.x - center)
                                if (dist < bestDist) {
                                    bestDist = dist
                                    bestCol = c
                                }
                                curX += hexCellPx
                            }
                            bestCol
                        }

                        HexPaneFocus.ASCII -> {
                            ((pos.x - asciiStartPx) / asciiCellPx).toInt().coerceIn(0, bpr - 1)
                        }
                    }

                    val rawOffset = matchedItem.index.toLong() * bpr + col
                    val maxOffset = if (allowEof && writable) totalSize else (totalSize - 1L)
                    val clampedOffset = rawOffset.coerceIn(0L, maxOffset.coerceAtLeast(0L))
                    return ByteHit(clampedOffset, targetPane)
                }

                // Auto-scroll when dragging near top/bottom edge during selection
                LaunchedEffect(activeDragPos != null) {
                    if (activeDragPos == null) return@LaunchedEffect
                    val edgeZonePx = with(density) { 48.dp.toPx() }
                    val maxStepPx = with(density) { 18.dp.toPx() }
                    while (isActive) {
                        val pos = activeDragPos ?: break
                        val height = viewportSize.height.toFloat()
                        if (height > 0f) {
                            val delta = when {
                                pos.y < edgeZonePx -> {
                                    val ratio =
                                        ((edgeZonePx - pos.y) / edgeZonePx).coerceIn(0.15f, 1f)
                                    -maxStepPx * ratio
                                }

                                pos.y > height - edgeZonePx -> {
                                    val ratio =
                                        ((pos.y - (height - edgeZonePx)) / edgeZonePx).coerceIn(
                                            0.15f,
                                            1f
                                        )
                                    maxStepPx * ratio
                                }

                                else -> 0f
                            }
                            if (delta != 0f) {
                                listState.scrollBy(delta)
                                hitTestPointer(pos, activeDragPane, allowEof = false)?.let { hit ->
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
                                    val hit = hitTestPointer(
                                        tapPos,
                                        lockedPane = null,
                                        allowEof = true
                                    ) ?: return@detectTapGestures
                                    if (latestSelectionRange != null) {
                                        clearSelection()
                                    }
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
                                    if (hit.pane == HexPaneFocus.ASCII && latestKeypadEnabled) {
                                        imeRequestTick++
                                    }
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startOffset ->
                                    val hit = hitTestPointer(
                                        startOffset,
                                        lockedPane = null,
                                        allowEof = false
                                    ) ?: return@detectDragGesturesAfterLongPress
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
                                    val locked =
                                        activeDragPane ?: return@detectDragGesturesAfterLongPress
                                    change.consume()
                                    activeDragPos = change.position
                                    hitTestPointer(
                                        change.position,
                                        locked,
                                        allowEof = false
                                    )?.let { hit ->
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
                        isLoading -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        loadError != null -> {
                            Text(
                                text = loadError!!,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(16.dp)
                            )
                        }

                        doc == null || (fileSize == 0L && !isWritable) -> {
                            Text(
                                text = stringResource(R.string.hex_empty_file),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }

                        else -> {
                            val bpr = metrics.bytesPerRow
                            val totalSlots = if (isWritable) fileSize + 1L else fileSize
                            val rowCount = ((totalSlots + bpr - 1L) / bpr)
                                .coerceAtMost(Int.MAX_VALUE.toLong())
                                .toInt()

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(
                                    count = rowCount,
                                    key = { rowIndex -> rowIndex.toLong() * bpr }
                                ) { rowIndex ->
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

                    // Context menu anchored directly at the drag release / long-press point
                    val menuAnchor = inlineMenuAnchorPx
                    if (inlineSelectionMenuExpanded && menuAnchor != null) {
                        Box(
                            modifier = Modifier.offset {
                                IntOffset(
                                    menuAnchor.x.roundToInt()
                                        .coerceIn(0, viewportSize.width.coerceAtLeast(1)),
                                    menuAnchor.y.roundToInt()
                                        .coerceIn(0, viewportSize.height.coerceAtLeast(1))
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
                                    readTargetBytesForCopy()?.let {
                                        copyToClipboard(
                                            "hex",
                                            HexFormatCodec.formatBytes(it, CopyAsFormat.HEX_SPACED)
                                        )
                                    }
                                },
                                onCopyAs = {
                                    inlineSelectionMenuExpanded = false
                                    readTargetBytesForCopy()?.let {
                                        dialogState = HexDialogState.CopyAs(it)
                                    }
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

    // Dialogs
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
            initialStart = selectionRange?.first
                ?: cursorOffset.coerceAtMost((fileSize - 1L).coerceAtLeast(0L)),
            initialEnd = selectionRange?.last
                ?: cursorOffset.coerceAtMost((fileSize - 1L).coerceAtLeast(0L)),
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
                val compiled =
                    HexFormatCodec.compileSearchPattern(query, format, endian, ignoreCase)
                if (compiled != null) {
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
                val shouldInsert = insertMode || editMode == HexEditMode.INSERT || start >= doc.size
                if (shouldInsert) {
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
                clearSelection()
                cursorOffset = (start + bytes.size.toLong()).coerceAtMost(
                    maxCursorOffset(doc.size, doc.isWritable)
                )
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

private fun computeAdaptiveMetrics(
    maxWidth: Dp,
    charW: Dp,
    fileSize: Long
): HexLayoutMetrics {
    val addrDigits = if (fileSize >= 0xFFFF_FFFFL) 10 else 8
    val outerPad = 8.dp
    val basePaneGap = 10.dp
    val addrWidth = charW * addrDigits + 4.dp
    val baseHexCell = charW * 2.25f
    val baseHexGap = 4.dp
    val baseGroupGap = 8.dp
    val baseAsciiCell = charW * 1.15f

    fun minWidthFor(n: Int): Dp {
        val groups = (n - 1) / 4
        val hexTotal = baseHexCell * n + baseHexGap * (n - 1) + baseGroupGap * groups
        val asciiTotal = baseAsciiCell * n
        return outerPad * 2 + addrWidth + basePaneGap * 2 + hexTotal + asciiTotal
    }

    val chosen = listOf(16, 12, 8, 4).firstOrNull { minWidthFor(it) <= maxWidth } ?: 4
    val slack = (maxWidth - minWidthFor(chosen)).coerceAtLeast(0.dp)
    val groups = (chosen - 1) / 4

    // Distribute remaining width generously for comfortable reading and tapping
    val extraHexGap = (slack * 0.30f / (chosen - 1).coerceAtLeast(1)).coerceAtMost(4.dp)
    val extraGroupGap = if (groups > 0) (slack * 0.15f / groups).coerceAtMost(8.dp) else 0.dp
    val extraPaneGap = (slack * 0.15f / 2f).coerceAtMost(6.dp)
    val extraHexCell = (slack * 0.22f / chosen).coerceAtMost(4.dp)
    val extraAsciiCell = (slack * 0.18f / chosen).coerceAtMost(3.dp)

    return HexLayoutMetrics(
        bytesPerRow = chosen,
        addrDigits = addrDigits,
        outerPad = outerPad,
        paneGap = basePaneGap + extraPaneGap,
        addrWidth = addrWidth,
        hexCellWidth = baseHexCell + extraHexCell,
        hexGap = baseHexGap + extraHexGap,
        groupGap = baseGroupGap + extraGroupGap,
        asciiCellWidth = baseAsciiCell + extraAsciiCell
    )
}

@Composable
private fun HexPaneDivider(width: Dp) {
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        )
    }
}

@Composable
private fun HexByteRuler(
    metrics: HexLayoutMetrics,
    cursorColumn: Int
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .padding(horizontal = metrics.outerPad),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "OFFSET",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(metrics.addrWidth)
            )

            HexPaneDivider(metrics.paneGap)

            Row(verticalAlignment = Alignment.CenterVertically) {
                for (col in 0 until metrics.bytesPerRow) {
                    if (col > 0) {
                        Spacer(modifier = Modifier.width(metrics.hexGap))
                        if (col % 4 == 0) Spacer(modifier = Modifier.width(metrics.groupGap))
                    }
                    val isCurCol = col == cursorColumn
                    Text(
                        text = "%02X".format(col),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isCurCol) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurCol) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(metrics.hexCellWidth)
                    )
                }
            }

            HexPaneDivider(metrics.paneGap)

            Row(verticalAlignment = Alignment.CenterVertically) {
                for (col in 0 until metrics.bytesPerRow) {
                    val isCurCol = col == cursorColumn
                    Text(
                        text = col.toString(16).uppercase(Locale.US),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isCurCol) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurCol) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(metrics.asciiCellWidth)
                    )
                }
            }
        }
    }
}

@Composable
private fun HexEditorRow(
    rowIndex: Int,
    rowOffset: Long,
    rowData: HexRowData?,
    fileSize: Long,
    isWritable: Boolean,
    metrics: HexLayoutMetrics,
    cursorOffset: Long,
    activeNibble: Int,
    paneFocus: HexPaneFocus,
    editMode: HexEditMode,
    selectionRange: LongRange?,
    searchMatchRange: LongRange?
) {
    val isCursorRow = cursorOffset >= rowOffset && cursorOffset < rowOffset + metrics.bytesPerRow
    val rowBg = when {
        isCursorRow -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
        rowIndex % 2 == 1 -> MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.55f)
        else -> Color.Transparent
    }

    val modifiedBg = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.8f)
    val modifiedFg = MaterialTheme.colorScheme.onTertiaryContainer
    val selectionBg = MaterialTheme.colorScheme.primaryContainer
    val selectionFg = MaterialTheme.colorScheme.onPrimaryContainer
    val searchBg = Color(0x66FFB300)
    val cursorColor = MaterialTheme.colorScheme.primary
    val insertCaretColor = MaterialTheme.colorScheme.tertiary
    val byteCount = rowData?.bytes?.size ?: 0
    val isInsertCaret = editMode == HexEditMode.INSERT && activeNibble == 0

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(rowBg)
            .padding(horizontal = metrics.outerPad),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Address
        Text(
            text = rowOffset.toString(16).uppercase(Locale.US).padStart(metrics.addrDigits, '0'),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = if (isCursorRow) cursorColor else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (isCursorRow) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.width(metrics.addrWidth)
        )

        HexPaneDivider(metrics.paneGap)

        // Middle: Hex view
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (col in 0 until metrics.bytesPerRow) {
                if (col > 0) {
                    Spacer(modifier = Modifier.width(metrics.hexGap))
                    if (col % 4 == 0) Spacer(modifier = Modifier.width(metrics.groupGap))
                }
                val byteOff = rowOffset + col
                if (rowData != null && col < byteCount) {
                    val value = rowData.bytes[col].toInt() and 0xFF
                    val isMod = rowData.modified[col]
                    val isSel = selectionRange != null && byteOff in selectionRange
                    val isMatch = searchMatchRange != null && byteOff in searchMatchRange
                    val isCur = byteOff == cursorOffset
                    val showInsertBar = isCur && isInsertCaret

                    val cellBg = when {
                        isSel -> selectionBg
                        isMatch -> searchBg
                        isMod -> modifiedBg
                        else -> Color.Transparent
                    }
                    val cellFg = when {
                        isSel -> selectionFg
                        isMod -> modifiedFg
                        value == 0 -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        else -> MaterialTheme.colorScheme.onSurface
                    }

                    val borderMod = if (isCur && !showInsertBar) {
                        Modifier.border(
                            width = if (paneFocus == HexPaneFocus.HEX) 1.5.dp else 1.dp,
                            color = if (paneFocus == HexPaneFocus.HEX) cursorColor else cursorColor.copy(
                                alpha = 0.45f
                            ),
                            shape = RoundedCornerShape(4.dp)
                        )
                    } else if (showInsertBar) {
                        Modifier.border(
                            width = 1.dp,
                            color = insertCaretColor.copy(
                                alpha = if (paneFocus == HexPaneFocus.HEX) 0.45f else 0.25f
                            ),
                            shape = RoundedCornerShape(4.dp)
                        )
                    } else Modifier

                    Box(
                        modifier = Modifier
                            .width(metrics.hexCellWidth)
                            .clip(RoundedCornerShape(4.dp))
                            .background(cellBg)
                            .then(borderMod)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showInsertBar) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(2.dp)
                                    .height(16.dp)
                                    .background(
                                        if (paneFocus == HexPaneFocus.HEX) insertCaretColor
                                        else insertCaretColor.copy(alpha = 0.45f)
                                    )
                            )
                        }
                        val hexStr = "%02X".format(value)
                        if (isCur && paneFocus == HexPaneFocus.HEX && !showInsertBar) {
                            Row {
                                Text(
                                    text = hexStr[0].toString(),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (activeNibble == 0) MaterialTheme.colorScheme.onPrimary else cellFg,
                                    modifier = if (activeNibble == 0) {
                                        Modifier.background(cursorColor, RoundedCornerShape(2.dp))
                                    } else Modifier
                                )
                                Text(
                                    text = hexStr[1].toString(),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (activeNibble == 1) MaterialTheme.colorScheme.onPrimary else cellFg,
                                    modifier = if (activeNibble == 1) {
                                        Modifier.background(cursorColor, RoundedCornerShape(2.dp))
                                    } else Modifier
                                )
                            }
                        } else {
                            Text(
                                text = hexStr,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (isMod) FontWeight.Bold else FontWeight.Normal,
                                color = cellFg,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else if (isWritable && byteOff == fileSize) {
                    // Virtual EOF slot for appending bytes at the end of the file
                    val isCur = byteOff == cursorOffset
                    val accent = if (editMode == HexEditMode.INSERT) insertCaretColor else cursorColor
                    val borderMod = if (isCur) {
                        Modifier.border(
                            width = if (paneFocus == HexPaneFocus.HEX) 1.5.dp else 1.dp,
                            color = if (paneFocus == HexPaneFocus.HEX) accent else accent.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(4.dp)
                        )
                    } else Modifier

                    Box(
                        modifier = Modifier
                            .width(metrics.hexCellWidth)
                            .clip(RoundedCornerShape(4.dp))
                            .then(borderMod)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isCur && isInsertCaret) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(2.dp)
                                    .height(16.dp)
                                    .background(
                                        if (paneFocus == HexPaneFocus.HEX) insertCaretColor
                                        else insertCaretColor.copy(alpha = 0.45f)
                                    )
                            )
                        }
                        Text(
                            text = "--",
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                            color = if (isCur) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                alpha = 0.25f
                            ),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(metrics.hexCellWidth))
                }
            }
        }

        HexPaneDivider(metrics.paneGap)

        // Right: Synchronized ASCII view
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (col in 0 until metrics.bytesPerRow) {
                val byteOff = rowOffset + col
                if (rowData != null && col < byteCount) {
                    val value = rowData.bytes[col].toInt() and 0xFF
                    val ch = if (value in 0x20..0x7E) value.toChar() else '.'
                    val isMod = rowData.modified[col]
                    val isSel = selectionRange != null && byteOff in selectionRange
                    val isMatch = searchMatchRange != null && byteOff in searchMatchRange
                    val isCur = byteOff == cursorOffset
                    val showInsertBar = isCur && isInsertCaret

                    val cellBg = when {
                        isSel -> selectionBg
                        isMatch -> searchBg
                        isMod -> modifiedBg
                        else -> Color.Transparent
                    }
                    val cellFg = when {
                        isSel -> selectionFg
                        isMod -> modifiedFg
                        value !in 0x20..0x7E -> MaterialTheme.colorScheme.onSurfaceVariant.copy(
                            alpha = 0.45f
                        )

                        else -> MaterialTheme.colorScheme.onSurface
                    }

                    val borderMod = if (isCur && !showInsertBar) {
                        Modifier.border(
                            width = if (paneFocus == HexPaneFocus.ASCII) 1.5.dp else 1.dp,
                            color = if (paneFocus == HexPaneFocus.ASCII) cursorColor else cursorColor.copy(
                                alpha = 0.45f
                            ),
                            shape = RoundedCornerShape(3.dp)
                        )
                    } else if (showInsertBar) {
                        Modifier.border(
                            width = 1.dp,
                            color = insertCaretColor.copy(
                                alpha = if (paneFocus == HexPaneFocus.ASCII) 0.45f else 0.25f
                            ),
                            shape = RoundedCornerShape(3.dp)
                        )
                    } else Modifier

                    Box(
                        modifier = Modifier
                            .width(metrics.asciiCellWidth)
                            .clip(RoundedCornerShape(3.dp))
                            .background(cellBg)
                            .then(borderMod)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showInsertBar) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(2.dp)
                                    .height(16.dp)
                                    .background(
                                        if (paneFocus == HexPaneFocus.ASCII) insertCaretColor
                                        else insertCaretColor.copy(alpha = 0.45f)
                                    )
                            )
                        }
                        Text(
                            text = ch.toString(),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isMod || isCur) FontWeight.Bold else FontWeight.Normal,
                            color = cellFg,
                            textAlign = TextAlign.Center
                        )
                    }
                } else if (isWritable && byteOff == fileSize) {
                    // Virtual EOF slot in ASCII pane
                    val isCur = byteOff == cursorOffset
                    val accent = if (editMode == HexEditMode.INSERT) insertCaretColor else cursorColor
                    val borderMod = if (isCur) {
                        Modifier.border(
                            width = if (paneFocus == HexPaneFocus.ASCII) 1.5.dp else 1.dp,
                            color = if (paneFocus == HexPaneFocus.ASCII) accent else accent.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(3.dp)
                        )
                    } else Modifier

                    Box(
                        modifier = Modifier
                            .width(metrics.asciiCellWidth)
                            .clip(RoundedCornerShape(3.dp))
                            .then(borderMod)
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isCur && isInsertCaret) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .width(2.dp)
                                    .height(16.dp)
                                    .background(
                                        if (paneFocus == HexPaneFocus.ASCII) insertCaretColor
                                        else insertCaretColor.copy(alpha = 0.45f)
                                    )
                            )
                        }
                        Text(
                            text = " ",
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(metrics.asciiCellWidth))
                }
            }
        }
    }
}

@Composable
private fun SelectionActionDropdown(
    expanded: Boolean,
    writable: Boolean,
    onDismiss: () -> Unit,
    onSelectRange: () -> Unit,
    onCopy: () -> Unit,
    onCopyAs: () -> Unit,
    onDelete: () -> Unit,
    onZeroFill: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_select)) },
            onClick = onSelectRange
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_copy)) },
            onClick = onCopy
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_copy_as)) },
            onClick = onCopyAs
        )
        HorizontalDivider()
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_delete)) },
            enabled = writable,
            onClick = onDelete
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_zero_fill)) },
            enabled = writable,
            onClick = onZeroFill
        )
    }
}

@Composable
private fun HexKeypad(
    editMode: HexEditMode,
    onNibble: (Int) -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onBackspace: () -> Unit,
    onDelete: () -> Unit,
    onToggleEditMode: () -> Unit,
    onSwitchToAscii: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(0x0, 0x1, 0x2, 0x3, 0xA, 0xB).forEach { v ->
                HexKeyButton(
                    label = v.toString(16).uppercase(Locale.US),
                    modifier = Modifier.weight(1f),
                    onClick = { onNibble(v) }
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(0x4, 0x5, 0x6, 0x7, 0xC, 0xD).forEach { v ->
                HexKeyButton(
                    label = v.toString(16).uppercase(Locale.US),
                    modifier = Modifier.weight(1f),
                    onClick = { onNibble(v) }
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(0x8, 0x9, 0xE, 0xF).forEach { v ->
                HexKeyButton(
                    label = v.toString(16).uppercase(Locale.US),
                    modifier = Modifier.weight(1f),
                    onClick = { onNibble(v) }
                )
            }
            HexIconKeyButton(
                icon = Icons.AutoMirrored.Filled.Backspace,
                modifier = Modifier.weight(1f),
                onClick = onBackspace
            )
            HexIconKeyButton(
                icon = Icons.Default.Delete,
                modifier = Modifier.weight(1f),
                onClick = onDelete
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            HexIconKeyButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                modifier = Modifier.weight(1f),
                onClick = onLeft
            )
            HexIconKeyButton(
                icon = Icons.Default.KeyboardArrowUp,
                modifier = Modifier.weight(1f),
                onClick = onUp
            )
            HexIconKeyButton(
                icon = Icons.Default.KeyboardArrowDown,
                modifier = Modifier.weight(1f),
                onClick = onDown
            )
            HexIconKeyButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                modifier = Modifier.weight(1f),
                onClick = onRight
            )
            HexKeyButton(
                label = editMode.shortLabel,
                fontSizeSp = 12,
                activeAccent = editMode == HexEditMode.INSERT,
                modifier = Modifier.weight(1f),
                onClick = onToggleEditMode
            )
            HexKeyButton(
                label = "ASC",
                fontSizeSp = 12,
                tonal = true,
                modifier = Modifier.weight(1f),
                onClick = onSwitchToAscii
            )
        }
    }
}

@Composable
private fun HexKeyButton(
    label: String,
    modifier: Modifier = Modifier,
    fontSizeSp: Int = 15,
    tonal: Boolean = false,
    activeAccent: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = when {
        activeAccent -> MaterialTheme.colorScheme.tertiaryContainer
        tonal -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val fgColor = when {
        activeAccent -> MaterialTheme.colorScheme.onTertiaryContainer
        tonal -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 1.dp,
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = fontSizeSp.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = fgColor
            )
        }
    }
}

@Composable
private fun HexIconKeyButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 1.dp,
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private const val MAX_CLIPBOARD_BYTES = 1024L * 1024L