package dev.cubewhy.freefilemanager.editor

import dev.cubewhy.freefilemanager.vfs.VfsUri
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.LineSeparator
import java.nio.charset.Charset
import java.util.UUID

data class CharsetOption(
    val id: String,
    val displayName: String,
    val charsetName: String,
    val withBom: Boolean = false
) {
    fun resolveCharset(): Charset = runCatching { Charset.forName(charsetName) }
        .getOrDefault(Charsets.UTF_8)

    companion object {
        val UTF_8 = CharsetOption("UTF-8", "UTF-8", "UTF-8", false)
        val UTF_8_BOM = CharsetOption("UTF-8-BOM", "UTF-8 BOM", "UTF-8", true)
        val UTF_16LE = CharsetOption("UTF-16LE", "UTF-16LE", "UTF-16LE", true)
        val UTF_16BE = CharsetOption("UTF-16BE", "UTF-16BE", "UTF-16BE", true)
        val GB18030 = CharsetOption("GB18030", "GB18030", "GB18030", false)
        val GBK = CharsetOption("GBK", "GBK", "GBK", false)
        val BIG5 = CharsetOption("Big5", "Big5", "Big5", false)
        val SHIFT_JIS = CharsetOption("Shift_JIS", "Shift_JIS", "Shift_JIS", false)
        val EUC_JP = CharsetOption("EUC-JP", "EUC-JP", "EUC-JP", false)
        val EUC_KR = CharsetOption("EUC-KR", "EUC-KR", "EUC-KR", false)
        val ISO_8859_1 = CharsetOption("ISO-8859-1", "ISO-8859-1", "ISO-8859-1", false)
        val WINDOWS_1252 = CharsetOption("Windows-1252", "Windows-1252", "windows-1252", false)
        val WINDOWS_1251 = CharsetOption("Windows-1251", "Windows-1251", "windows-1251", false)
        val KOI8_R = CharsetOption("KOI8-R", "KOI8-R", "KOI8-R", false)
        val US_ASCII = CharsetOption("US-ASCII", "US-ASCII", "US-ASCII", false)

        val ALL: List<CharsetOption> = listOf(
            UTF_8, UTF_8_BOM, UTF_16LE, UTF_16BE,
            GB18030, GBK, BIG5,
            SHIFT_JIS, EUC_JP, EUC_KR,
            ISO_8859_1, WINDOWS_1252, WINDOWS_1251, KOI8_R, US_ASCII
        )

        fun fromDetectedName(name: String?): CharsetOption {
            if (name.isNullOrBlank()) return UTF_8
            val upper = name.uppercase()
            return when {
                upper == "UTF-8" -> UTF_8
                upper == "UTF-16LE" -> UTF_16LE
                upper == "UTF-16BE" -> UTF_16BE
                upper == "GB18030" -> GB18030
                upper == "GBK" || upper == "GB2312" -> GB18030
                upper == "BIG5" -> BIG5
                upper == "SHIFT_JIS" || upper == "SJIS" -> SHIFT_JIS
                upper == "EUC-JP" -> EUC_JP
                upper == "EUC-KR" -> EUC_KR
                upper == "WINDOWS-1252" -> WINDOWS_1252
                upper == "WINDOWS-1251" -> WINDOWS_1251
                upper == "KOI8-R" -> KOI8_R
                upper == "ISO-8859-1" -> ISO_8859_1
                upper == "US-ASCII" || upper == "ASCII" -> UTF_8
                else -> ALL.firstOrNull { it.charsetName.equals(name, ignoreCase = true) }
                    ?: CharsetOption(name, name, name, false)
            }
        }
    }
}

enum class LineBreak(
    val label: String,
    val sequence: String,
    val soraSeparator: LineSeparator
) {
    LF("LF (\\n)", "\n", LineSeparator.LF),
    CRLF("CRLF (\\r\\n)", "\r\n", LineSeparator.CRLF),
    CR("CR (\\r)", "\r", LineSeparator.CR)
}

data class IndentConfig(
    val useTabs: Boolean = false,
    val size: Int = 4
) {
    fun indentText(): String = if (useTabs) "\t" else " ".repeat(size)
}

data class CursorLocation(
    val line: Int = 0,
    val column: Int = 0
)

data class EditorBuffer(
    val id: String = UUID.randomUUID().toString(),
    val uri: VfsUri,
    val name: String,
    val content: Content = Content(),
    val revision: Long = 0L,
    val isLoaded: Boolean = false,
    val isLoading: Boolean = true,
    val isModified: Boolean = false,
    val isPinned: Boolean = false,
    val isUntitled: Boolean = false,
    val isWritable: Boolean = true,
    val charset: CharsetOption = CharsetOption.UTF_8,
    val lineBreak: LineBreak = LineBreak.LF,
    val indent: IndentConfig = IndentConfig(),
    val syntaxId: String = SyntaxRegistry.PLAIN_ID,
    val softWrap: Boolean = false,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val selectionLeftLine: Int = 0,
    val selectionLeftColumn: Int = 0,
    val selectionRightLine: Int = 0,
    val selectionRightColumn: Int = 0,
    val selectedChars: Int = 0,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val jumpBackStack: List<CursorLocation> = emptyList(),
    val jumpForwardStack: List<CursorLocation> = emptyList(),
    val error: String? = null
) {
    val canJumpBack: Boolean get() = jumpBackStack.isNotEmpty()
    val canJumpForward: Boolean get() = jumpForwardStack.isNotEmpty()

    fun formatCursorPosition(): String {
        val col = cursorColumn + 1
        val row = cursorLine + 1
        return if (selectedChars > 0) "$col:$row ($selectedChars)" else "$col:$row"
    }
}

enum class CharsetDialogMode {
    RELOAD,
    SAVE,
    CHOOSE_ACTION
}

sealed interface UnsavedCloseTarget {
    data class SingleBuffer(val bufferId: String) : UnsavedCloseTarget
    data object CloseEditor : UnsavedCloseTarget
}

sealed interface EditorDialogState {
    data object None : EditorDialogState
    data object FileInfo : EditorDialogState
    data object GotoLine : EditorDialogState
    data class CharsetPicker(val mode: CharsetDialogMode) : EditorDialogState
    data object LineBreakPicker : EditorDialogState
    data object SyntaxPicker : EditorDialogState
    data object IndentSettings : EditorDialogState
    data object SaveAs : EditorDialogState
    data class UnsavedPrompt(
        val target: UnsavedCloseTarget,
        val dirtyBufferIds: List<String>,
        val singleFileName: String? = null
    ) : EditorDialogState
}

data class TextEditorUiState(
    val isVisible: Boolean = false,
    val buffers: List<EditorBuffer> = emptyList(),
    val activeBufferId: String? = null,
    val isSearchVisible: Boolean = false,
    val dialog: EditorDialogState = EditorDialogState.None
) {
    val activeBuffer: EditorBuffer?
        get() = buffers.firstOrNull { it.id == activeBufferId } ?: buffers.firstOrNull()

    val hasOpenBuffers: Boolean
        get() = buffers.isNotEmpty()
}