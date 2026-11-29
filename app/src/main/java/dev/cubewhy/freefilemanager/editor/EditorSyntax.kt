package dev.cubewhy.freefilemanager.editor

import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.AsyncIncrementalAnalyzeManager
import io.github.rosemoe.sora.lang.analysis.IncrementalAnalyzeManager
import io.github.rosemoe.sora.lang.styling.CodeBlock
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.SpanFactory
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import java.util.Locale

data class SyntaxDefinition(
    val id: String,
    val displayName: String,
    val extensions: Set<String> = emptySet(),
    val exactFileNames: Set<String> = emptySet(),
    val keywords: Set<String> = emptySet(),
    val types: Set<String> = emptySet(),
    val lineComments: List<String> = emptyList(),
    val blockCommentStart: String? = null,
    val blockCommentEnd: String? = null,
    val supportsHashDirective: Boolean = false,
    val supportsAnnotations: Boolean = false,
    val isMarkup: Boolean = false,
    val isJson: Boolean = false,
    val isMarkdown: Boolean = false
)

object SyntaxRegistry {
    const val PLAIN_ID = "plain"

    val ALL: List<SyntaxDefinition> = listOf(
        SyntaxDefinition(
            id = PLAIN_ID,
            displayName = "Plain Text",
            extensions = setOf("txt", "log", "csv")
        ),
        SyntaxDefinition(
            id = "kotlin",
            displayName = "Kotlin",
            extensions = setOf("kt", "kts"),
            keywords = setOf(
                "package", "import", "class", "interface", "object", "fun", "val", "var",
                "if", "else", "when", "for", "while", "do", "return", "break", "continue",
                "try", "catch", "finally", "throw", "in", "is", "as", "by", "where",
                "private", "protected", "public", "internal", "open", "abstract", "override",
                "final", "sealed", "data", "enum", "companion", "suspend", "inline", "noinline",
                "crossinline", "reified", "const", "lateinit", "operator", "infix", "tailrec",
                "this", "super", "null", "true", "false", "init", "constructor", "get", "set"
            ),
            types = setOf(
                "Int", "Long", "Short", "Byte", "Float", "Double", "Boolean", "Char", "String",
                "Unit", "Any", "Nothing", "List", "MutableList", "Set", "Map", "Array", "Pair"
            ),
            lineComments = listOf("//"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            supportsAnnotations = true
        ),
        SyntaxDefinition(
            id = "java",
            displayName = "Java",
            extensions = setOf("java", "gradle"),
            keywords = setOf(
                "package", "import", "class", "interface", "enum", "record", "extends", "implements",
                "public", "private", "protected", "static", "final", "abstract", "synchronized",
                "volatile", "transient", "native", "strictfp", "default", "sealed", "permits",
                "if", "else", "switch", "case", "for", "while", "do", "break", "continue", "return",
                "try", "catch", "finally", "throw", "throws", "new", "instanceof", "this", "super",
                "void", "null", "true", "false", "var", "yield"
            ),
            types = setOf(
                "boolean", "byte", "char", "short", "int", "long", "float", "double",
                "String", "Object", "List", "Map", "Set", "Integer", "Long", "Boolean"
            ),
            lineComments = listOf("//"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            supportsAnnotations = true
        ),
        SyntaxDefinition(
            id = "c_cpp",
            displayName = "C / C++",
            extensions = setOf("c", "h", "cpp", "cc", "cxx", "hpp", "hh", "hxx"),
            keywords = setOf(
                "auto", "break", "case", "const", "continue", "default", "do", "else", "enum",
                "extern", "for", "goto", "if", "inline", "register", "restrict", "return", "sizeof",
                "static", "struct", "switch", "typedef", "union", "volatile", "while", "class",
                "namespace", "template", "typename", "using", "public", "private", "protected",
                "virtual", "override", "final", "new", "delete", "try", "catch", "throw", "nullptr",
                "true", "false", "constexpr", "noexcept", "explicit", "operator", "this", "friend"
            ),
            types = setOf(
                "void", "char", "short", "int", "long", "float", "double", "signed", "unsigned",
                "bool", "size_t", "ssize_t", "uint8_t", "uint16_t", "uint32_t", "uint64_t",
                "int8_t", "int16_t", "int32_t", "int64_t", "u8", "u16", "u32", "u64", "s32", "s64"
            ),
            lineComments = listOf("//"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            supportsHashDirective = true
        ),
        SyntaxDefinition(
            id = "rust",
            displayName = "Rust",
            extensions = setOf("rs"),
            keywords = setOf(
                "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else",
                "enum", "extern", "false", "fn", "for", "if", "impl", "in", "let", "loop", "match",
                "mod", "move", "mut", "pub", "ref", "return", "self", "Self", "static", "struct",
                "super", "trait", "true", "type", "unsafe", "use", "where", "while", "macro_rules"
            ),
            types = setOf(
                "bool", "char", "str", "u8", "u16", "u32", "u64", "u128", "usize",
                "i8", "i16", "i32", "i64", "i128", "isize", "f32", "f64",
                "String", "Vec", "Option", "Result", "Box", "Arc", "Rc", "HashMap"
            ),
            lineComments = listOf("//"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            supportsHashDirective = true
        ),
        SyntaxDefinition(
            id = "python",
            displayName = "Python",
            extensions = setOf("py", "pyi"),
            keywords = setOf(
                "False", "None", "True", "and", "as", "assert", "async", "await", "break", "class",
                "continue", "def", "del", "elif", "else", "except", "finally", "for", "from",
                "global", "if", "import", "in", "is", "lambda", "nonlocal", "not", "or", "pass",
                "raise", "return", "try", "while", "with", "yield", "match", "case"
            ),
            types = setOf("int", "float", "str", "bool", "list", "dict", "set", "tuple", "bytes", "object"),
            lineComments = listOf("#"),
            supportsAnnotations = true
        ),
        SyntaxDefinition(
            id = "javascript",
            displayName = "JavaScript / TypeScript",
            extensions = setOf("js", "mjs", "cjs", "jsx", "ts", "tsx"),
            keywords = setOf(
                "break", "case", "catch", "class", "const", "continue", "debugger", "default",
                "delete", "do", "else", "export", "extends", "false", "finally", "for", "function",
                "if", "import", "in", "instanceof", "let", "new", "null", "return", "super",
                "switch", "this", "throw", "true", "try", "typeof", "undefined", "var", "void",
                "while", "with", "yield", "async", "await", "of", "interface", "type", "enum",
                "implements", "readonly", "private", "public", "protected", "as", "from"
            ),
            types = setOf("number", "string", "boolean", "any", "unknown", "never", "Promise", "Record", "Array"),
            lineComments = listOf("//"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            supportsAnnotations = true
        ),
        SyntaxDefinition(
            id = "json",
            displayName = "JSON",
            extensions = setOf("json", "jsonc"),
            keywords = setOf("true", "false", "null"),
            lineComments = listOf("//"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            isJson = true
        ),
        SyntaxDefinition(
            id = "xml_html",
            displayName = "XML / HTML",
            extensions = setOf("xml", "html", "htm", "svg", "xhtml", "plist"),
            blockCommentStart = "<!--",
            blockCommentEnd = "-->",
            isMarkup = true
        ),
        SyntaxDefinition(
            id = "yaml_toml",
            displayName = "YAML / TOML / INI",
            extensions = setOf("yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "env"),
            keywords = setOf("true", "false", "null", "yes", "no", "on", "off"),
            lineComments = listOf("#", ";")
        ),
        SyntaxDefinition(
            id = "shell",
            displayName = "Shell",
            extensions = setOf("sh", "bash", "zsh", "fish"),
            exactFileNames = setOf(".bashrc", ".zshrc", ".profile", "makefile", "dockerfile", "cmakelists.txt"),
            keywords = setOf(
                "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until",
                "case", "esac", "function", "return", "local", "export", "unset", "readonly",
                "shift", "break", "continue", "exit", "exec", "source", "eval", "true", "false"
            ),
            lineComments = listOf("#")
        ),
        SyntaxDefinition(
            id = "nix",
            displayName = "Nix",
            extensions = setOf("nix"),
            keywords = setOf(
                "let", "in", "with", "rec", "inherit", "if", "then", "else", "assert",
                "import", "or", "true", "false", "null", "builtins"
            ),
            lineComments = listOf("#"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/"
        ),
        SyntaxDefinition(
            id = "sql",
            displayName = "SQL",
            extensions = setOf("sql"),
            keywords = setOf(
                "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
                "CREATE", "TABLE", "ALTER", "DROP", "INDEX", "VIEW", "JOIN", "LEFT", "RIGHT",
                "INNER", "OUTER", "ON", "GROUP", "BY", "ORDER", "ASC", "DESC", "LIMIT", "OFFSET",
                "AND", "OR", "NOT", "NULL", "IS", "IN", "LIKE", "AS", "DISTINCT", "PRIMARY", "KEY",
                "select", "from", "where", "insert", "into", "values", "update", "set", "delete",
                "create", "table", "drop", "join", "left", "inner", "on", "group", "by", "order",
                "limit", "and", "or", "not", "null", "as", "distinct"
            ),
            lineComments = listOf("--"),
            blockCommentStart = "/*",
            blockCommentEnd = "*/"
        ),
        SyntaxDefinition(
            id = "markdown",
            displayName = "Markdown",
            extensions = setOf("md", "markdown"),
            isMarkdown = true
        ),
        SyntaxDefinition(
            id = "smali",
            displayName = "Smali",
            extensions = setOf("smali"),
            keywords = setOf(
                "public", "private", "protected", "static", "final", "abstract", "synthetic",
                "constructor", "bridge", "varargs", "native", "synchronized", "volatile",
                "return", "return-void", "return-object", "invoke-virtual", "invoke-direct",
                "invoke-static", "invoke-interface", "invoke-super", "const", "const-string",
                "const-class", "new-instance", "move-result", "move-result-object", "goto",
                "if-eq", "if-ne", "if-lt", "if-ge", "if-gt", "if-le", "if-eqz", "if-nez"
            ),
            lineComments = listOf("#")
        )
    )

    fun findById(id: String): SyntaxDefinition =
        ALL.firstOrNull { it.id == id } ?: ALL.first()

    fun detectForFileName(fileName: String): SyntaxDefinition {
        val lower = fileName.lowercase(Locale.US)
        ALL.firstOrNull { lower in it.exactFileNames }?.let { return it }
        val ext = lower.substringAfterLast('.', "")
        if (ext.isNotEmpty()) {
            ALL.firstOrNull { ext in it.extensions }?.let { return it }
        }
        return ALL.first()
    }

    fun createLanguage(syntaxId: String, useTabs: Boolean): Language {
        val def = findById(syntaxId)
        return if (def.id == PLAIN_ID) {
            object : EmptyLanguage() {
                override fun useTab(): Boolean = useTabs
            }
        } else {
            RuleBasedSyntaxLanguage(def, useTabs)
        }
    }
}

private data class SyntaxToken(
    val column: Int,
    val colorId: Int
)

private class RuleBasedSyntaxLanguage(
    private val definition: SyntaxDefinition,
    private val useTabsIndent: Boolean
) : EmptyLanguage() {
    private val manager = RuleBasedAnalyzeManager(definition)

    override fun getAnalyzeManager(): AnalyzeManager = manager

    override fun useTab(): Boolean = useTabsIndent
}

private class RuleBasedAnalyzeManager(
    private val def: SyntaxDefinition
) : AsyncIncrementalAnalyzeManager<Int, SyntaxToken>() {

    override fun getInitialState(): Int = STATE_NORMAL

    override fun stateEquals(state: Int, another: Int): Boolean = state == another

    override fun computeBlocks(
        text: Content,
        delegate: CodeBlockAnalyzeDelegate
    ): List<CodeBlock> = emptyList()

    override fun tokenizeLine(
        line: CharSequence,
        state: Int,
        lineIndex: Int
    ): IncrementalAnalyzeManager.LineTokenizeResult<Int, SyntaxToken> {
        val tokens = ArrayList<SyntaxToken>()
        val len = line.length
        if (len == 0) {
            return IncrementalAnalyzeManager.LineTokenizeResult(state, tokens)
        }

        if (def.isMarkdown) {
            tokenizeMarkdownLine(line, tokens)
            return IncrementalAnalyzeManager.LineTokenizeResult(STATE_NORMAL, tokens)
        }

        var i = 0
        var curState = state
        val blockStart = def.blockCommentStart
        val blockEnd = def.blockCommentEnd

        if (curState == STATE_BLOCK_COMMENT && blockEnd != null) {
            val endIdx = indexOfSequence(line, blockEnd, 0)
            tokens.add(SyntaxToken(0, EditorColorScheme.COMMENT))
            if (endIdx < 0) {
                return IncrementalAnalyzeManager.LineTokenizeResult(STATE_BLOCK_COMMENT, tokens)
            }
            i = endIdx + blockEnd.length
            curState = STATE_NORMAL
        }

        while (i < len) {
            val ch = line[i]
            if (ch.isWhitespace()) {
                i++
                continue
            }

            val matchedLineComment = def.lineComments.firstOrNull { startsWithAt(line, it, i) }
            if (matchedLineComment != null) {
                tokens.add(SyntaxToken(i, EditorColorScheme.COMMENT))
                break
            }

            if (blockStart != null && blockEnd != null && startsWithAt(line, blockStart, i)) {
                tokens.add(SyntaxToken(i, EditorColorScheme.COMMENT))
                val endIdx = indexOfSequence(line, blockEnd, i + blockStart.length)
                if (endIdx < 0) {
                    curState = STATE_BLOCK_COMMENT
                    break
                }
                i = endIdx + blockEnd.length
                continue
            }

            if (def.isMarkup && ch == '<') {
                tokens.add(SyntaxToken(i, EditorColorScheme.HTML_TAG))
                i++
                if (i < len && (line[i] == '/' || line[i] == '?' || line[i] == '!')) i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] in ":_.-")) i++
                continue
            }

            if (def.isMarkup && (ch == '>' || (ch == '/' && i + 1 < len && line[i + 1] == '>'))) {
                tokens.add(SyntaxToken(i, EditorColorScheme.HTML_TAG))
                i += if (ch == '/') 2 else 1
                continue
            }

            if (ch == '"' || ch == '\'' || ch == '`') {
                val start = i
                i = scanString(line, i, ch)
                val color = if (def.isJson && isFollowedByColon(line, i)) {
                    EditorColorScheme.ATTRIBUTE_NAME
                } else {
                    EditorColorScheme.LITERAL
                }
                tokens.add(SyntaxToken(start, color))
                continue
            }

            if (def.supportsHashDirective && ch == '#') {
                val start = i
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '_')) i++
                tokens.add(SyntaxToken(start, EditorColorScheme.ANNOTATION))
                continue
            }

            if (def.supportsAnnotations && ch == '@') {
                val start = i
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '_')) i++
                tokens.add(SyntaxToken(start, EditorColorScheme.ANNOTATION))
                continue
            }

            if (def.id == "smali" && ch == '.') {
                val start = i
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '-' || line[i] == '_')) i++
                tokens.add(SyntaxToken(start, EditorColorScheme.ANNOTATION))
                continue
            }

            if (ch.isDigit()) {
                val start = i
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] in "._xX")) i++
                tokens.add(SyntaxToken(start, EditorColorScheme.LITERAL))
                continue
            }

            if (ch.isLetter() || ch == '_') {
                val start = i
                i++
                val allowHyphen = def.id == "smali" || def.id == "nix"
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '_' || (allowHyphen && line[i] == '-'))) {
                    i++
                }
                val word = line.subSequence(start, i).toString()
                val color = when {
                    word in def.keywords -> EditorColorScheme.KEYWORD
                    word in def.types -> EditorColorScheme.IDENTIFIER_VAR
                    def.isMarkup && i < len && line[i] == '=' -> EditorColorScheme.ATTRIBUTE_NAME
                    i < len && line[i] == '(' -> EditorColorScheme.FUNCTION_NAME
                    else -> EditorColorScheme.TEXT_NORMAL
                }
                tokens.add(SyntaxToken(start, color))
                continue
            }

            tokens.add(SyntaxToken(i, EditorColorScheme.OPERATOR))
            i++
        }

        return IncrementalAnalyzeManager.LineTokenizeResult(curState, tokens)
    }

    override fun generateSpansForLine(
        tokens: IncrementalAnalyzeManager.LineTokenizeResult<Int, SyntaxToken>
    ): List<Span> {
        val raw = tokens.tokens
        if (raw.isEmpty()) {
            return listOf(SpanFactory.obtain(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)))
        }
        val spans = ArrayList<Span>(raw.size + 1)
        if (raw.first().column > 0) {
            spans.add(SpanFactory.obtain(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)))
        }
        var lastCol = -1
        for (token in raw) {
            if (token.column <= lastCol) continue
            spans.add(SpanFactory.obtain(token.column, TextStyle.makeStyle(token.colorId)))
            lastCol = token.column
        }
        return spans
    }

    private fun tokenizeMarkdownLine(line: CharSequence, out: MutableList<SyntaxToken>) {
        val trimmedStart = line.indexOfFirst { !it.isWhitespace() }
        if (trimmedStart < 0) return
        val first = line[trimmedStart]
        when {
            first == '#' -> out.add(SyntaxToken(trimmedStart, EditorColorScheme.KEYWORD))
            first == '>' -> out.add(SyntaxToken(trimmedStart, EditorColorScheme.COMMENT))
            startsWithAt(line, "```", trimmedStart) -> out.add(SyntaxToken(trimmedStart, EditorColorScheme.LITERAL))
            first == '-' || first == '*' || first == '+' -> {
                out.add(SyntaxToken(trimmedStart, EditorColorScheme.OPERATOR))
                if (trimmedStart + 1 < line.length) {
                    out.add(SyntaxToken(trimmedStart + 1, EditorColorScheme.TEXT_NORMAL))
                }
            }
            else -> {
                var i = 0
                while (i < line.length) {
                    if (line[i] == '`') {
                        val start = i
                        val end = indexOfSequence(line, "`", i + 1)
                        out.add(SyntaxToken(start, EditorColorScheme.LITERAL))
                        if (end < 0) break
                        i = end + 1
                        if (i < line.length) {
                            out.add(SyntaxToken(i, EditorColorScheme.TEXT_NORMAL))
                        }
                    } else {
                        i++
                    }
                }
            }
        }
    }

    private fun scanString(line: CharSequence, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < line.length) {
            val c = line[i]
            if (c == '\\' && i + 1 < line.length) {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            i++
        }
        return line.length
    }

    private fun isFollowedByColon(line: CharSequence, fromIndex: Int): Boolean {
        var i = fromIndex
        while (i < line.length && line[i].isWhitespace()) i++
        return i < line.length && line[i] == ':'
    }

    private fun startsWithAt(line: CharSequence, target: String, offset: Int): Boolean {
        if (offset + target.length > line.length) return false
        for (k in target.indices) {
            if (line[offset + k] != target[k]) return false
        }
        return true
    }

    private fun indexOfSequence(line: CharSequence, target: String, fromIndex: Int): Int {
        val maxStart = line.length - target.length
        for (i in fromIndex..maxStart) {
            if (startsWithAt(line, target, i)) return i
        }
        return -1
    }

    companion object {
        private const val STATE_NORMAL = 0
        private const val STATE_BLOCK_COMMENT = 1
    }
}

object EditorColorSchemeFactory {
    fun create(
        isDark: Boolean,
        surfaceArgb: Int,
        surfaceContainerArgb: Int,
        onSurfaceArgb: Int,
        onSurfaceVariantArgb: Int,
        primaryArgb: Int,
        outlineVariantArgb: Int
    ): EditorColorScheme {
        return EditorColorScheme().apply {
            setColor(EditorColorScheme.WHOLE_BACKGROUND, surfaceArgb)
            setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, surfaceContainerArgb)
            setColor(EditorColorScheme.LINE_NUMBER_PANEL, surfaceContainerArgb)
            setColor(EditorColorScheme.LINE_DIVIDER, outlineVariantArgb)
            setColor(EditorColorScheme.TEXT_NORMAL, onSurfaceArgb)
            setColor(EditorColorScheme.LINE_NUMBER, onSurfaceVariantArgb)
            setColor(EditorColorScheme.LINE_NUMBER_CURRENT, primaryArgb)
            setColor(EditorColorScheme.CURRENT_LINE, surfaceContainerArgb)
            setColor(EditorColorScheme.SELECTION_INSERT, primaryArgb)
            setColor(EditorColorScheme.SELECTION_HANDLE, primaryArgb)
            setColor(
                EditorColorScheme.SELECTED_TEXT_BACKGROUND,
                (primaryArgb and 0x00FFFFFF) or 0x44000000
            )
            setColor(
                EditorColorScheme.MATCHED_TEXT_BACKGROUND,
                if (isDark) 0x55FFB300 else 0x55FFD54F
            )

            if (isDark) {
                setColor(EditorColorScheme.KEYWORD, 0xFFCC7832.toInt())
                setColor(EditorColorScheme.LITERAL, 0xFF6A8759.toInt())
                setColor(EditorColorScheme.COMMENT, 0xFF808080.toInt())
                setColor(EditorColorScheme.OPERATOR, 0xFFA9B7C6.toInt())
                setColor(EditorColorScheme.IDENTIFIER_VAR, 0xFF9876AA.toInt())
                setColor(EditorColorScheme.FUNCTION_NAME, 0xFFFFC66D.toInt())
                setColor(EditorColorScheme.ANNOTATION, 0xFFBBB529.toInt())
                setColor(EditorColorScheme.HTML_TAG, 0xFFE8BF6A.toInt())
                setColor(EditorColorScheme.ATTRIBUTE_NAME, 0xFFBABABA.toInt())
            } else {
                setColor(EditorColorScheme.KEYWORD, 0xFF0033B3.toInt())
                setColor(EditorColorScheme.LITERAL, 0xFF067D17.toInt())
                setColor(EditorColorScheme.COMMENT, 0xFF8C8C8C.toInt())
                setColor(EditorColorScheme.OPERATOR, 0xFF333333.toInt())
                setColor(EditorColorScheme.IDENTIFIER_VAR, 0xFF871094.toInt())
                setColor(EditorColorScheme.FUNCTION_NAME, 0xFF00627A.toInt())
                setColor(EditorColorScheme.ANNOTATION, 0xFF9E880D.toInt())
                setColor(EditorColorScheme.HTML_TAG, 0xFF0033B3.toInt())
                setColor(EditorColorScheme.ATTRIBUTE_NAME, 0xFF174AD4.toInt())
            }
        }
    }
}