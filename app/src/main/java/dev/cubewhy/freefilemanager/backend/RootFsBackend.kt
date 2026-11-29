package dev.cubewhy.freefilemanager.backend

import android.os.ParcelFileDescriptor
import android.os.Process as AndroidProcess
import android.system.Os
import dev.cubewhy.freefilemanager.search.NameMatchMode
import dev.cubewhy.freefilemanager.search.SearchHit
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream

class RootFsBackend : FsBackend {
    override val mode: BackendMode = BackendMode.ROOT

    private val session = RootShellSession()

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\\''")}'"

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (session.isAlive()) return@withContext true
        hasSuBinary()
    }

    override suspend fun requestPermission(): Boolean = session.ensureConnected()

    override fun close() {
        session.close()
    }

    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        val cmd = "( cd ${shellQuote(normalized)} && find . -mindepth 1 -maxdepth 1 -exec stat -c '%A|%a|%u:%g|%s|%Y|%F|%n' {} + 2>/dev/null )"
        val result = session.exec(cmd)
        if (result.exitCode != 0 && result.output.isBlank()) {
            throw IOException("Cannot list directory: $path")
        }
        val entries = result.output.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { parseStatLine(it, normalized) }
            .toMutableList()

        val symlinks = entries.filter { it.permissions.startsWith("l") }
        if (symlinks.isNotEmpty()) {
            val checkCmd = buildString {
                append("for p in")
                symlinks.forEach { append(' ').append(shellQuote(it.path)) }
                append("; do [ -d \"\$p\" ] && printf '%s\\n' \"\$p\"; done")
            }
            val dirLinks = session.exec(checkCmd).output.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            for (i in entries.indices) {
                if (entries[i].path in dirLinks) {
                    entries[i] = entries[i].copy(isDirectory = true, size = 0L)
                }
            }
        }
        entries
    }

    override suspend fun stat(path: String): FsEntry? = withContext(Dispatchers.IO) {
        val result = session.exec("stat -c '%A|%a|%u:%g|%s|%Y|%F|%n' ${shellQuote(path)} 2>/dev/null")
        if (result.exitCode != 0 || result.output.isBlank()) return@withContext null
        val first = result.output.lineSequence().firstOrNull { it.isNotBlank() } ?: return@withContext null
        parseStatLine(first, baseDir = null)
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        session.exec("[ -e ${shellQuote(path)} ] || [ -L ${shellQuote(path)} ]").exitCode == 0
    }

    override suspend fun openInputStream(path: String): InputStream = withContext(Dispatchers.IO) {
        val handle = session.startBackgroundPipe("exec cat ${shellQuote(path)}")
        object : FilterInputStream(handle.inputStream) {
            private var closed = false
            private var reachedEof = false

            override fun read(): Int {
                val v = super.read()
                if (v == -1) reachedEof = true
                return v
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n == -1) reachedEof = true
                return n
            }

            override fun close() {
                if (closed) return
                closed = true
                super.close()
                if (!reachedEof) {
                    handle.pid?.let { session.killBackgroundAsync(it) }
                }
            }
        }
    }

    override suspend fun openOutputStream(path: String): OutputStream = withContext(Dispatchers.IO) {
        val dataPipe = ParcelFileDescriptor.createPipe()
        val statusPipe = ParcelFileDescriptor.createPipe()
        val myPid = AndroidProcess.myPid()
        val readFd = dataPipe[0].fd
        val statusWriteFd = statusPipe[1].fd
        val quoted = shellQuote(path)
        val parentDir = File(path).parent
        val mkdirPrefix = if (!parentDir.isNullOrEmpty()) "mkdir -p ${shellQuote(parentDir)} 2>/dev/null; " else ""

        val setupCmd = """
            if exec 3</proc/$myPid/fd/$readFd 4>/proc/$myPid/fd/$statusWriteFd 2>/dev/null; then
              (
                ${mkdirPrefix}err=${'$'}(cat <&3 2>&1 > $quoted)
                rc=${'$'}?
                printf '%d:%s\n' "${'$'}rc" "${'$'}err" >&4
              ) </dev/null >/dev/null 2>&1 &
              exec 3<&- 4>&-
              true
            else
              false
            fi
        """.trimIndent()

        val result = try {
            session.exec(setupCmd)
        } catch (t: Throwable) {
            runCatching { dataPipe[0].close() }
            runCatching { dataPipe[1].close() }
            runCatching { statusPipe[0].close() }
            runCatching { statusPipe[1].close() }
            throw t
        } finally {
            runCatching { dataPipe[0].close() }
            runCatching { statusPipe[1].close() }
        }

        if (result.exitCode != 0) {
            runCatching { dataPipe[1].close() }
            runCatching { statusPipe[0].close() }
            throw IOException("Failed to open root write pipe: $path")
        }

        val rawOut = ParcelFileDescriptor.AutoCloseOutputStream(dataPipe[1])
        val statusIn = ParcelFileDescriptor.AutoCloseInputStream(statusPipe[0])
        object : FilterOutputStream(rawOut) {
            private var closed = false

            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len)
            }

            override fun close() {
                if (closed) return
                closed = true
                try {
                    super.close()
                } finally {
                    val statusText = statusIn.bufferedReader().use { it.readText() }.trim()
                    val sep = statusText.indexOf(':')
                    val code = (if (sep >= 0) statusText.substring(0, sep) else statusText)
                        .toIntOrNull() ?: -1
                    if (code != 0) {
                        val msg = if (sep >= 0) statusText.substring(sep + 1).trim() else ""
                        throw IOException(msg.ifEmpty { "Root write failed (exit $code)" })
                    }
                }
            }
        }
    }

    override suspend fun createFile(path: String) = withContext(Dispatchers.IO) {
        val quoted = shellQuote(path)
        val parent = File(path).parent
        val mkdirPrefix = if (!parent.isNullOrEmpty()) "mkdir -p ${shellQuote(parent)} && " else ""
        val cmd = "if [ -e $quoted ] || [ -L $quoted ]; then echo 'File already exists' >&2; exit 17; fi; ${mkdirPrefix}touch $quoted"
        val result = session.exec(cmd)
        if (result.exitCode != 0) throw IOException(result.output.ifBlank { "Root createFile failed" })
    }

    override suspend fun createDirectory(path: String) = withContext(Dispatchers.IO) {
        val quoted = shellQuote(path)
        val cmd = "if [ -d $quoted ]; then exit 0; fi; if [ -e $quoted ] || [ -L $quoted ]; then echo 'File already exists' >&2; exit 17; fi; mkdir -p $quoted"
        val result = session.exec(cmd)
        if (result.exitCode != 0) throw IOException(result.output.ifBlank { "Root createDirectory failed" })
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val result = session.exec("rm -rf ${shellQuote(path)}")
        if (result.exitCode != 0) throw IOException(result.output.ifBlank { "Root delete failed" })
    }

    override suspend fun move(srcPath: String, dstPath: String): Boolean =
        withContext(Dispatchers.IO) {
            session.exec("mv ${shellQuote(srcPath)} ${shellQuote(dstPath)}").exitCode == 0
        }

    override suspend fun chmod(path: String, mode: Int, recursive: Boolean) =
        withContext(Dispatchers.IO) {
            val octal = "%04o".format(mode and 0xFFF)
            val flag = if (recursive) "-R " else ""
            val result = session.exec("chmod $flag$octal ${shellQuote(path)}")
            if (result.exitCode != 0) throw IOException(result.output.ifBlank { "Root chmod failed" })
        }

    override suspend fun diskUsage(path: String): DiskUsage? = withContext(Dispatchers.IO) {
        LocalDiskUsageHelper.query(path)?.let { return@withContext it }

        val statResult = session.exec("stat -f -c '%b %a %s' ${shellQuote(path)} 2>/dev/null")
        if (statResult.exitCode == 0) {
            val parts = statResult.output.trim().split(Regex("\\s+"))
            if (parts.size >= 3) {
                val blocks = parts[0].toLongOrNull()
                val avail = parts[1].toLongOrNull()
                val blockSize = parts[2].toLongOrNull()
                if (blocks != null && avail != null && blockSize != null && blocks > 0L && blockSize > 0L) {
                    return@withContext DiskUsage(
                        usedBytes = ((blocks - avail) * blockSize).coerceAtLeast(0L),
                        totalBytes = blocks * blockSize
                    )
                }
            }
        }

        val dfResult = session.exec("df -k ${shellQuote(path)} 2>/dev/null | tail -n 1")
        if (dfResult.exitCode == 0) {
            val parts = dfResult.output.trim().split(Regex("\\s+"))
            if (parts.size >= 4) {
                val totalKb = parts[1].toLongOrNull()
                val usedKb = parts[2].toLongOrNull()
                if (totalKb != null && usedKb != null && totalKb > 0L) {
                    return@withContext DiskUsage(
                        usedBytes = (usedKb * 1024L).coerceAtLeast(0L),
                        totalBytes = totalKb * 1024L
                    )
                }
            }
        }
        null
    }

    override fun searchFastPath(request: SearchRequest): Flow<SearchProgressState> = channelFlow {
        val startTime = System.currentTimeMillis()
        val normalizedRoot = request.rootUri.path.trimEnd('/').ifEmpty { "/" }
        val nameRegex = if (request.nameQuery.isNotEmpty() && request.nameMatchMode == NameMatchMode.REGEX) {
            val opts = if (request.nameMatchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(request.nameQuery, opts)
        } else {
            null
        }
        if (request.contentQuery.isNotEmpty() && request.contentUseRegex) {
            val opts = if (request.contentMatchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(request.contentQuery, opts)
        }

        val depthExpr = if (request.includeSubdirectories) "-mindepth 1" else "-mindepth 1 -maxdepth 1"
        val pruneExpr = buildPruneExpr(normalizedRoot, request.includeHidden)
        val findNameExpr = buildFindNameExpr(request.nameQuery, request.nameMatchMode, request.nameMatchCase)
        val hasContent = request.contentQuery.isNotEmpty()

        val hits = ArrayList<SearchHit>()
        var scanned = 0
        var lastEmit = 0L

        suspend fun maybeEmit(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || now - lastEmit >= 60L) {
                lastEmit = now
                send(
                    SearchProgressState(
                        isRunning = !force,
                        scannedCount = scanned,
                        hits = hits.toList(),
                        elapsedMs = now - startTime
                    )
                )
            }
        }

        val grepCmd = if (hasContent) {
            val modeFlag = if (request.contentUseRegex) "-E" else "-F"
            val caseFlag = if (request.contentMatchCase) "" else "-i"
            "grep -I -H -n -m 1 $modeFlag $caseFlag -e ${shellQuote(request.contentQuery)}"
        } else {
            ""
        }

        val command = when {
            !hasContent && nameRegex == null -> {
                val matchClause = buildMatchClause(findNameExpr, "-exec stat -c '%A|%a|%u:%g|%s|%Y|%F|%n' {} +")
                "cd ${shellQuote(normalizedRoot)} && exec find . $depthExpr $pruneExpr$matchClause"
            }
            !hasContent && nameRegex != null -> {
                val matchClause = buildMatchClause(null, "-print")
                "cd ${shellQuote(normalizedRoot)} && exec find . $depthExpr $pruneExpr$matchClause"
            }
            hasContent && nameRegex == null -> {
                val predicates = listOfNotNull("-type f", findNameExpr).joinToString(" ")
                val matchClause = buildMatchClause(predicates, "-exec $grepCmd {} +")
                "cd ${shellQuote(normalizedRoot)} && exec find . $depthExpr $pruneExpr$matchClause"
            }
            else -> {
                val matchClause = buildMatchClause("-type f", "-print")
                "cd ${shellQuote(normalizedRoot)} && exec find . $depthExpr $pruneExpr$matchClause"
            }
        }

        val handle = session.startBackgroundPipe(command)
        var finishedNormally = false
        try {
            BufferedReader(InputStreamReader(handle.inputStream, Charsets.UTF_8), 64 * 1024).use { br ->
                when {
                    !hasContent && nameRegex == null -> {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val line = br.readLine() ?: break
                            val entry = parseStatLine(line, normalizedRoot) ?: continue
                            scanned++
                            val rel = entry.path.removePrefix(normalizedRoot).trimStart('/').ifEmpty { entry.name }
                            hits.add(SearchHit(node = entry.toVfsNode(), relativePath = rel))
                            maybeEmit()
                        }
                    }
                    !hasContent && nameRegex != null -> {
                        val pendingBatch = ArrayList<String>(64)
                        suspend fun flushStatBatch() {
                            if (pendingBatch.isEmpty()) return
                            val batchHits = statRelativeBatch(normalizedRoot, pendingBatch)
                            pendingBatch.clear()
                            hits.addAll(batchHits)
                            maybeEmit()
                        }
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val raw = br.readLine() ?: break
                            val rel = raw.removePrefix("./").trimStart('/')
                            if (rel.isEmpty()) continue
                            scanned++
                            val base = rel.substringAfterLast('/')
                            if (nameRegex.containsMatchIn(base)) {
                                pendingBatch.add("./$rel")
                                if (pendingBatch.size >= 64) flushStatBatch()
                            } else if ((scanned and 0x3FF) == 0) {
                                maybeEmit()
                            }
                        }
                        flushStatBatch()
                    }
                    hasContent && nameRegex == null -> {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val line = br.readLine() ?: break
                            val hit = parseGrepLine(line, normalizedRoot) ?: continue
                            scanned++
                            hits.add(hit)
                            maybeEmit()
                        }
                    }
                    else -> {
                        val pendingBatch = ArrayList<String>(64)
                        suspend fun flushGrepBatch() {
                            if (pendingBatch.isEmpty()) return
                            val batchHits = grepRelativeBatch(normalizedRoot, grepCmd, pendingBatch)
                            pendingBatch.clear()
                            hits.addAll(batchHits)
                            maybeEmit()
                        }
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val raw = br.readLine() ?: break
                            val rel = raw.removePrefix("./").trimStart('/')
                            if (rel.isEmpty()) continue
                            scanned++
                            val base = rel.substringAfterLast('/')
                            if (nameRegex!!.containsMatchIn(base)) {
                                pendingBatch.add("./$rel")
                                if (pendingBatch.size >= 64) flushGrepBatch()
                            } else if ((scanned and 0x3FF) == 0) {
                                maybeEmit()
                            }
                        }
                        flushGrepBatch()
                    }
                }
            }
            finishedNormally = true
            maybeEmit(force = true)
        } finally {
            runCatching { handle.inputStream.close() }
            if (!finishedNormally) {
                handle.pid?.let { session.killBackgroundAsync(it) }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun statRelativeBatch(normalizedRoot: String, relPaths: List<String>): List<SearchHit> {
        val args = relPaths.joinToString(" ") { shellQuote(it) }
        val result = session.exec("( cd ${shellQuote(normalizedRoot)} && stat -c '%A|%a|%u:%g|%s|%Y|%F|%n' $args 2>/dev/null )")
        return result.output.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val entry = parseStatLine(line, normalizedRoot) ?: return@mapNotNull null
                val rel = entry.path.removePrefix(normalizedRoot).trimStart('/').ifEmpty { entry.name }
                SearchHit(node = entry.toVfsNode(), relativePath = rel)
            }
            .toList()
    }

    private suspend fun grepRelativeBatch(
        normalizedRoot: String,
        grepCmd: String,
        relPaths: List<String>
    ): List<SearchHit> {
        val args = relPaths.joinToString(" ") { shellQuote(it) }
        val result = session.exec("( cd ${shellQuote(normalizedRoot)} && $grepCmd $args 2>/dev/null )")
        return result.output.lineSequence()
            .mapNotNull { parseGrepLine(it, normalizedRoot) }
            .toList()
    }

    private fun parseGrepLine(line: String, normalizedRoot: String): SearchHit? {
        val match = GREP_LINE_REGEX.matchEntire(line) ?: return null
        val rel = match.groupValues[1].removePrefix("./").trimStart('/')
        if (rel.isEmpty()) return null
        val lineNum = match.groupValues[2].toIntOrNull()
        val preview = match.groupValues[3].trim().take(120)
        val fullPath = if (normalizedRoot == "/") "/$rel" else "$normalizedRoot/$rel"
        val name = rel.substringAfterLast('/')
        return SearchHit(
            node = VfsNode(
                uri = VfsUri.local(fullPath),
                name = name,
                isDirectory = false
            ),
            relativePath = rel,
            matchLineNumber = lineNum,
            matchPreview = preview
        )
    }

    private fun buildPruneExpr(normalizedRoot: String, includeHidden: Boolean): String {
        val clauses = mutableListOf<String>()
        if (normalizedRoot == "/") {
            clauses.add("-path './proc'")
            clauses.add("-path './sys'")
            clauses.add("-path './dev'")
            clauses.add("-path './acct'")
        }
        if (!includeHidden) {
            clauses.add("\\( -name '.*' ! -name '.' \\)")
        }
        if (clauses.isEmpty()) return ""
        return "\\( ${clauses.joinToString(" -o ")} \\) -prune -o "
    }

    private fun buildMatchClause(predicates: String?, action: String): String {
        val body = if (predicates.isNullOrBlank()) action else "$predicates $action"
        return "\\( $body \\)"
    }

    private fun buildFindNameExpr(
        query: String,
        mode: NameMatchMode,
        matchCase: Boolean
    ): String? {
        if (query.isEmpty() || mode == NameMatchMode.REGEX) return null
        val flag = if (matchCase) "-name" else "-iname"
        val glob = when (mode) {
            NameMatchMode.CONTAINS -> "*${escapeGlob(query)}*"
            NameMatchMode.STARTS_WITH -> "${escapeGlob(query)}*"
            NameMatchMode.ENDS_WITH -> "*${escapeGlob(query)}"
            NameMatchMode.EXACT -> escapeGlob(query)
            NameMatchMode.WILDCARD -> query
            NameMatchMode.REGEX -> return null
        }
        return "$flag ${shellQuote(glob)}"
    }

    private fun escapeGlob(raw: String): String {
        val sb = StringBuilder(raw.length + 8)
        for (ch in raw) {
            when (ch) {
                '\\', '*', '?', '[', ']' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun parseStatLine(line: String, baseDir: String?): FsEntry? {
        val parts = line.split('|', limit = 7)
        if (parts.size < 7) return null
        val perms = parts[0]
        val octal = parts[1].padStart(4, '0')
        val owner = parts[2]
        val size = parts[3].toLongOrNull() ?: 0L
        val mtimeSec = parts[4].toLongOrNull() ?: 0L
        val fileType = parts[5].lowercase()
        val rawPath = parts[6]

        val fullPath = if (baseDir != null) {
            val rel = rawPath.removePrefix("./").trimStart('/')
            if (rel.isEmpty()) return null
            if (baseDir == "/") "/$rel" else "$baseDir/$rel"
        } else {
            rawPath
        }

        val name = fullPath.substringAfterLast('/')
        if (name.isEmpty() || name == "." || name == "..") return null
        val isDir = perms.startsWith("d") || fileType.contains("directory")
        return FsEntry(
            path = fullPath,
            name = name,
            isDirectory = isDir,
            size = if (isDir) 0L else size,
            lastModified = mtimeSec * 1000L,
            permissions = perms,
            octalMode = octal,
            owner = owner
        )
    }

    private fun FsEntry.toVfsNode(): VfsNode = VfsNode(
        uri = VfsUri.local(path),
        name = name,
        isDirectory = isDirectory,
        size = size,
        lastModified = lastModified,
        permissions = permissions,
        octalMode = octalMode,
        owner = owner
    )

    private fun hasSuBinary(): Boolean {
        val candidates = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su"
        )
        if (candidates.any { File(it).exists() }) return true
        val pathEnv = System.getenv("PATH").orEmpty()
        return pathEnv.split(':').any { dir ->
            dir.isNotEmpty() && File(dir, "su").exists()
        }
    }

    companion object {
        private val GREP_LINE_REGEX = Regex("^(\\./.+?):(\\d+):(.*)$")
    }
}