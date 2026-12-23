package dev.cubewhy.freefilemanager.vfs.remote

import android.util.Base64
import dev.cubewhy.freefilemanager.search.NameMatchMode
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.search.VfsSearchEngine
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import java.util.Locale

internal object SftpRemoteCommands {
    const val SEARCH_MARKER_OK = "__FFM_SEARCH_OK__"
    const val SEARCH_MARKER_DIR = "__FFM_SEARCH_DIR__"
    const val SEARCH_MARKER_FILE = "__FFM_SEARCH_FILE__"

    fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    fun buildCopyCommand(sourceFull: String, destFull: String, recursive: Boolean): String {
        val flag = if (recursive) "-r " else ""
        return "cp ${flag}-- ${shellQuote(sourceFull)} ${shellQuote(destFull)} 2>/dev/null"
    }

    fun buildChecksumCommand(fullPath: String, algorithm: ChecksumAlgorithm): String {
        val quoted = shellQuote(fullPath)
        return when (algorithm) {
            ChecksumAlgorithm.MD5 ->
                "if command -v md5sum >/dev/null 2>&1; then md5sum $quoted 2>/dev/null; " +
                        "elif command -v md5 >/dev/null 2>&1; then md5 -q $quoted 2>/dev/null; " +
                        "else exit 127; fi"

            ChecksumAlgorithm.SHA1 ->
                "if command -v sha1sum >/dev/null 2>&1; then sha1sum $quoted 2>/dev/null; " +
                        "elif command -v shasum >/dev/null 2>&1; then shasum -a 1 $quoted 2>/dev/null; " +
                        "else exit 127; fi"

            ChecksumAlgorithm.SHA256 ->
                "if command -v sha256sum >/dev/null 2>&1; then sha256sum $quoted 2>/dev/null; " +
                        "elif command -v shasum >/dev/null 2>&1; then shasum -a 256 $quoted 2>/dev/null; " +
                        "else exit 127; fi"

            ChecksumAlgorithm.SHA512 ->
                "if command -v sha512sum >/dev/null 2>&1; then sha512sum $quoted 2>/dev/null; " +
                        "elif command -v shasum >/dev/null 2>&1; then shasum -a 512 $quoted 2>/dev/null; " +
                        "else exit 127; fi"
        }
    }

    fun parseChecksumOutput(output: String, algorithm: ChecksumAlgorithm): String? {
        val lines = output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        for (line in lines.asReversed()) {
            val token = line
                .removePrefix("\\")
                .substringBefore(' ')
                .substringBefore('\t')
                .trim()
            if (token.length == algorithm.hexLength &&
                token.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            ) {
                return token.lowercase(Locale.US)
            }
        }
        return null
    }

    fun buildNameSearchScript(fullPath: String, request: SearchRequest): String {
        val pathB64 = encodeBase64(fullPath)
        val fdPatternB64 = encodeBase64(buildFdRegexPattern(request.nameQuery, request.nameMatchMode))

        val fdFlags = buildString {
            append("--color never --no-ignore ")
            if (request.includeHidden) append("--hidden ")
            if (!request.includeSubdirectories) append("--max-depth 1 ")
            append(if (request.nameMatchCase) "--case-sensitive " else "--ignore-case ")
        }
        val rgFlags = buildString {
            append("--files --color never --no-ignore ")
            if (request.includeHidden) append("--hidden ")
            if (!request.includeSubdirectories) append("--max-depth 1 ")
        }
        val findDepth = if (!request.includeSubdirectories) "-maxdepth 1 " else ""

        return """
            b64d() { printf '%s' "$1" | base64 -d 2>/dev/null || printf '%s' "$1" | base64 -D 2>/dev/null; }
            TARGET_DIR=${'$'}(b64d '$pathB64') || exit 126
            FD_PAT=${'$'}(b64d '$fdPatternB64') || exit 126
            cd -- "${'$'}TARGET_DIR" 2>/dev/null || exit 126
            printf '%s\n' '$SEARCH_MARKER_OK'
            if command -v fd >/dev/null 2>&1; then
                printf '%s\n' '$SEARCH_MARKER_DIR'
                fd $fdFlags--type d -- "${'$'}FD_PAT" . 2>/dev/null
                printf '%s\n' '$SEARCH_MARKER_FILE'
                fd $fdFlags--type f --type l -- "${'$'}FD_PAT" . 2>/dev/null
            elif command -v fdfind >/dev/null 2>&1; then
                printf '%s\n' '$SEARCH_MARKER_DIR'
                fdfind $fdFlags--type d -- "${'$'}FD_PAT" . 2>/dev/null
                printf '%s\n' '$SEARCH_MARKER_FILE'
                fdfind $fdFlags--type f --type l -- "${'$'}FD_PAT" . 2>/dev/null
            elif command -v rg >/dev/null 2>&1; then
                printf '%s\n' '$SEARCH_MARKER_FILE'
                rg $rgFlags. 2>/dev/null
            elif command -v find >/dev/null 2>&1; then
                printf '%s\n' '$SEARCH_MARKER_DIR'
                find . ${findDepth}-mindepth 1 -type d 2>/dev/null
                printf '%s\n' '$SEARCH_MARKER_FILE'
                find . ${findDepth}-mindepth 1 ! -type d 2>/dev/null
            else
                exit 127
            fi
        """.trimIndent() + "\n"
    }

    fun buildContentSearchScript(fullPath: String, request: SearchRequest): String {
        val pathB64 = encodeBase64(fullPath)
        val queryB64 = encodeBase64(request.contentQuery)

        val rgFlags = buildString {
            append("--no-ignore --no-heading --with-filename --line-number --color never --max-count 1 ")
            if (request.includeHidden) append("--hidden ")
            if (!request.includeSubdirectories) append("--max-depth 1 ")
            if (!request.contentUseRegex) append("--fixed-strings ")
            append(if (request.contentMatchCase) "--case-sensitive " else "--ignore-case ")
        }
        val grepFlags = buildString {
            append("-I -n -H -m 1 -D skip ")
            append(if (request.contentUseRegex) "-E " else "-F ")
            if (!request.contentMatchCase) append("-i ")
        }
        val grepCmd = if (request.includeSubdirectories) {
            "grep -r $grepFlags-- \"\${'$'}QUERY\" . 2>/dev/null"
        } else {
            "find . -maxdepth 1 -mindepth 1 -type f -exec grep $grepFlags-- \"\${'$'}QUERY\" {} + 2>/dev/null"
        }

        return """
            b64d() { printf '%s' "$1" | base64 -d 2>/dev/null || printf '%s' "$1" | base64 -D 2>/dev/null; }
            TARGET_DIR=${'$'}(b64d '$pathB64') || exit 126
            QUERY=${'$'}(b64d '$queryB64') || exit 126
            cd -- "${'$'}TARGET_DIR" 2>/dev/null || exit 126
            printf '%s\n' '$SEARCH_MARKER_OK'
            if command -v rg >/dev/null 2>&1; then
                rg $rgFlags-- "${'$'}QUERY" . 2>/dev/null
            elif command -v grep >/dev/null 2>&1; then
                $grepCmd
            else
                exit 127
            fi
        """.trimIndent() + "\n"
    }

    fun parseContentSearchLine(line: String): Triple<String, Int, String>? {
        val firstColon = line.indexOf(':')
        if (firstColon <= 0) return null
        val secondColon = line.indexOf(':', firstColon + 1)
        if (secondColon <= firstColon + 1) return null
        val path = line.substring(0, firstColon)
        val lineNum = line.substring(firstColon + 1, secondColon).toIntOrNull() ?: return null
        val preview = line.substring(secondColon + 1).trim().take(120)
        return Triple(path, lineNum, preview)
    }

    fun hasHiddenSegment(relativePath: String): Boolean =
        relativePath.split('/').any { it.startsWith(".") }

    private fun encodeBase64(value: String): String =
        Base64.encodeToString(value.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun buildFdRegexPattern(query: String, mode: NameMatchMode): String {
        if (query.isEmpty()) return "."
        return when (mode) {
            NameMatchMode.CONTAINS -> Regex.escape(query)
            NameMatchMode.STARTS_WITH -> "^${Regex.escape(query)}"
            NameMatchMode.ENDS_WITH -> "${Regex.escape(query)}$"
            NameMatchMode.EXACT -> "^${Regex.escape(query)}$"
            NameMatchMode.WILDCARD -> VfsSearchEngine.wildcardToRegexPattern(query)
            NameMatchMode.REGEX -> query
        }
    }
}