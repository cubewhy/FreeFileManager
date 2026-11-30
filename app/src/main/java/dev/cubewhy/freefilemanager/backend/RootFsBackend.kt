package dev.cubewhy.freefilemanager.backend

import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process as AndroidProcess
import android.os.SystemClock
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import dev.cubewhy.freefilemanager.search.NameMatchMode
import dev.cubewhy.freefilemanager.search.SearchHit
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class RootFsBackend : FsBackend {
    override val mode: BackendMode = BackendMode.ROOT

    private fun shellQuote(arg: String): String = "'${arg.replace("'", "'\\''")}'"

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        evictNonRootShell()
        if (Shell.getCachedShell()?.isRoot == true) return@withContext true
        hasSuBinary() || canProbeSu()
    }

    private fun canProbeSu(): Boolean = runCatching {
        val process = ProcessBuilder("su", "-v")
            .redirectErrorStream(true)
            .start()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly()
                    return@runCatching false
                }
                process.exitValue() == 0
            } else {
                val deadline = SystemClock.elapsedRealtime() + 500L
                while (SystemClock.elapsedRealtime() < deadline) {
                    val code = runCatching { process.exitValue() }.getOrNull()
                    if (code != null) return@runCatching code == 0
                    Thread.sleep(15)
                }
                false
            }
        } finally {
            runCatching { process.destroy() }
        }
    }.getOrDefault(false)

    override suspend fun requestPermission(): Boolean = withContext(Dispatchers.IO) {
        ensureShellConfigured()
        evictNonRootShell()
        val shell = Shell.getShell()
        if (!shell.isRoot) {
            runCatching { shell.close() }
            return@withContext false
        }
        true
    }

    private fun exec(cmd: String): Shell.Result {
        requireRootShell()
        return Shell.cmd(cmd).exec()
    }

    private fun requireRootShell(): Shell {
        ensureShellConfigured()
        evictNonRootShell()
        val shell = Shell.getShell()
        if (!shell.isRoot) {
            runCatching { shell.close() }
            throw IOException("Root access not available or not granted")
        }
        return shell
    }

    private fun evictNonRootShell() {
        Shell.getCachedShell()?.let { cached ->
            if (!cached.isRoot) {
                runCatching { cached.close() }
            }
        }
    }

    override fun close() {
        runCatching { Shell.getCachedShell()?.close() }
    }

    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        val cmd = "( cd ${shellQuote(normalized)} && find . -mindepth 1 -maxdepth 1 -exec stat -c '$STAT_FORMAT' {} + )"
        val result = exec(cmd)
        if (!result.isSuccess && result.out.isEmpty()) {
            throw IOException("Cannot list directory: $path")
        }
        val entries = result.out.asSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { parseStatLine(it, normalized) }
            .toMutableList()

        resolveSymlinks(entries)
        entries
    }

    override suspend fun stat(path: String): FsEntry? = withContext(Dispatchers.IO) {
        val result = exec("stat -c '$STAT_FORMAT' ${shellQuote(path)}")
        if (!result.isSuccess || result.out.isEmpty()) return@withContext null
        val first = result.out.firstOrNull { it.isNotBlank() } ?: return@withContext null
        val entry = parseStatLine(first, baseDir = null) ?: return@withContext null
        if (!entry.permissions.startsWith("l")) return@withContext entry
        val list = mutableListOf(entry)
        resolveSymlinks(list)
        list[0]
    }

    private fun resolveSymlinks(entries: MutableList<FsEntry>) {
        val symlinkIndices = entries.indices.filter { entries[it].permissions.startsWith("l") }
        if (symlinkIndices.isEmpty()) return

        for (chunk in symlinkIndices.chunked(128)) {
            val cmd = buildString {
                append("i=0; for p in")
                chunk.forEach { idx -> append(' ').append(shellQuote(entries[idx].path)) }
                append("; do ")
                append("t=$(readlink \"\$p\" 2>/dev/null); ")
                append("if [ -d \"\$p\" ]; then s=d; elif [ -e \"\$p\" ]; then s=f; else s=b; fi; ")
                append("printf '%d|%s|%s\\n' \"\$i\" \"\$s\" \"\$t\"; ")
                append("i=\$((i+1)); done")
            }
            for (line in exec(cmd).out) {
                val parts = line.split('|', limit = 3)
                if (parts.size < 3) continue
                val localIdx = parts[0].toIntOrNull() ?: continue
                val entryIdx = chunk.getOrNull(localIdx) ?: continue
                val state = parts[1]
                val target = parts[2].takeIf { it.isNotEmpty() }
                val current = entries[entryIdx]
                entries[entryIdx] = current.copy(
                    isDirectory = state == "d",
                    size = if (state == "d") 0L else current.size,
                    symlinkTarget = target,
                    isBrokenSymlink = state == "b"
                )
            }
        }
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        exec("[ -e ${shellQuote(path)} ] || [ -L ${shellQuote(path)} ]").isSuccess
    }

    override suspend fun openInputStream(path: String): InputStream = withContext(Dispatchers.IO) {
        val pipe = ParcelFileDescriptor.createPipe()
        val myPid = AndroidProcess.myPid()
        val writeFd = pipe[1].fd
        val quoted = shellQuote(path)

        val setupCmd = """
            if exec 3>/proc/$myPid/fd/$writeFd 2>/dev/null; then
              ( cat $quoted >&3 2>/dev/null; exec 3>&- ) </dev/null >/dev/null 2>&1 &
              printf '%s\n' "${'$'}!"
              exec 3>&-
            else
              exit 1
            fi
        """.trimIndent()

        val result = try {
            exec(setupCmd)
        } catch (t: Throwable) {
            runCatching { pipe[0].close() }
            runCatching { pipe[1].close() }
            throw t
        } finally {
            runCatching { pipe[1].close() }
        }

        if (!result.isSuccess) {
            runCatching { pipe[0].close() }
            throw IOException("Failed to open root read pipe: $path")
        }

        val remotePid = result.out.firstOrNull()?.trim()?.toLongOrNull()
        val rawIn = ParcelFileDescriptor.AutoCloseInputStream(pipe[0])
        object : FilterInputStream(rawIn) {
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
                if (!reachedEof && remotePid != null) {
                    Shell.cmd("kill -TERM $remotePid 2>/dev/null").submit()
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
            else
              exit 1
            fi
        """.trimIndent()

        val result = try {
            exec(setupCmd)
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

        if (!result.isSuccess) {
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
        val result = exec(cmd)
        if (!result.isSuccess) throw IOException(result.errorMessage("Root createFile failed"))
    }

    override suspend fun createDirectory(path: String) = withContext(Dispatchers.IO) {
        val quoted = shellQuote(path)
        val cmd = "if [ -d $quoted ]; then exit 0; fi; if [ -e $quoted ] || [ -L $quoted ]; then echo 'File already exists' >&2; exit 17; fi; mkdir -p $quoted"
        val result = exec(cmd)
        if (!result.isSuccess) throw IOException(result.errorMessage("Root createDirectory failed"))
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val result = exec("rm -rf ${shellQuote(path)}")
        if (!result.isSuccess) throw IOException(result.errorMessage("Root delete failed"))
    }

    override suspend fun move(srcPath: String, dstPath: String): Boolean =
        withContext(Dispatchers.IO) {
            exec("mv ${shellQuote(srcPath)} ${shellQuote(dstPath)}").isSuccess
        }

    override suspend fun chmod(path: String, mode: Int, recursive: Boolean) =
        withContext(Dispatchers.IO) {
            val octal = String.format(Locale.US, "%04o", mode and 0xFFF)
            val flag = if (recursive) "-R " else ""
            val result = exec("chmod $flag$octal ${shellQuote(path)}")
            if (!result.isSuccess) throw IOException(result.errorMessage("Root chmod failed"))
        }

    override suspend fun diskUsage(path: String): DiskUsage? = withContext(Dispatchers.IO) {
        LocalDiskUsageHelper.query(path)?.let { return@withContext it }

        val statResult = exec("stat -f -c '%b %a %s' ${shellQuote(path)}")
        if (statResult.isSuccess) {
            val parts = statResult.out.firstOrNull().orEmpty().trim().split(Regex("\\s+"))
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

        val dfResult = exec("df -k ${shellQuote(path)} | tail -n 1")
        if (dfResult.isSuccess) {
            val parts = dfResult.out.firstOrNull().orEmpty().trim().split(Regex("\\s+"))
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
        ensureShellConfigured()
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

        val findTail = when {
            !hasContent && nameRegex == null -> {
                val matchClause = buildMatchClause(findNameExpr, "-exec stat -c '$STAT_FORMAT' {} +")
                "find . $depthExpr $pruneExpr$matchClause"
            }
            !hasContent && nameRegex != null -> {
                val matchClause = buildMatchClause(null, "-print")
                "find . $depthExpr $pruneExpr$matchClause"
            }
            hasContent && nameRegex == null -> {
                val predicates = listOfNotNull("-type f", findNameExpr).joinToString(" ")
                val matchClause = buildMatchClause(predicates, "-exec $grepCmd {} +")
                "find . $depthExpr $pruneExpr$matchClause"
            }
            else -> {
                val matchClause = buildMatchClause("-type f", "-print")
                "find . $depthExpr $pruneExpr$matchClause"
            }
        }
        val command = "cd ${shellQuote(normalizedRoot)} && echo \$\$ && exec $findTail"

        val inlineExecutor = Executor { it.run() }
        val lineChannel = Channel<String>(capacity = 256)
        val callbackList = object : CallbackList<String>(inlineExecutor) {
            override fun onAddElement(e: String) {
                lineChannel.trySendBlocking(e)
            }
        }

        Shell.cmd(command)
            .to(callbackList)
            .submit(inlineExecutor) { lineChannel.close() }

        var remotePid: Long? = null
        var finishedNormally = false
        try {
            val pidLine = lineChannel.receiveCatching().getOrNull()
            remotePid = pidLine?.trim()?.toLongOrNull()

            when {
                !hasContent && nameRegex == null -> {
                    for (line in lineChannel) {
                        currentCoroutineContext().ensureActive()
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
                    for (raw in lineChannel) {
                        currentCoroutineContext().ensureActive()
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
                    for (line in lineChannel) {
                        currentCoroutineContext().ensureActive()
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
                    for (raw in lineChannel) {
                        currentCoroutineContext().ensureActive()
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
            finishedNormally = true
            maybeEmit(force = true)
        } finally {
            lineChannel.close()
            if (!finishedNormally) {
                remotePid?.let { pid ->
                    Shell.cmd("kill -TERM $pid 2>/dev/null").submit()
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun statRelativeBatch(normalizedRoot: String, relPaths: List<String>): List<SearchHit> {
        val args = relPaths.joinToString(" ") { shellQuote(it) }
        val result = exec("( cd ${shellQuote(normalizedRoot)} && stat -c '$STAT_FORMAT' $args )")
        return result.out.asSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val entry = parseStatLine(line, normalizedRoot) ?: return@mapNotNull null
                val rel = entry.path.removePrefix(normalizedRoot).trimStart('/').ifEmpty { entry.name }
                SearchHit(node = entry.toVfsNode(), relativePath = rel)
            }
            .toList()
    }

    private fun grepRelativeBatch(
        normalizedRoot: String,
        grepCmd: String,
        relPaths: List<String>
    ): List<SearchHit> {
        val args = relPaths.joinToString(" ") { shellQuote(it) }
        val result = exec("( cd ${shellQuote(normalizedRoot)} && $grepCmd $args )")
        return result.out.asSequence()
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

    override suspend fun readLink(path: String): String? = withContext(Dispatchers.IO) {
        val res = exec("readlink ${shellQuote(path)} 2>/dev/null")
        if (res.isSuccess) res.out.firstOrNull()?.takeIf { it.isNotEmpty() } else null
    }

    override suspend fun createSymlink(targetPath: String, linkPath: String) =
        withContext(Dispatchers.IO) {
            val res = exec("ln -s -- ${shellQuote(targetPath)} ${shellQuote(linkPath)} 2>&1")
            if (!res.isSuccess) {
                throw IOException(res.errorMessage("Failed to create symlink"))
            }
        }

    private fun FsEntry.toVfsNode(): VfsNode = VfsNode(
        uri = VfsUri.local(path),
        name = name,
        isDirectory = isDirectory,
        size = size,
        lastModified = lastModified,
        mode = parseMode(permissions, octalMode),
        owner = owner,
        symlinkTarget = symlinkTarget,
        isBrokenSymlink = isBrokenSymlink
    )

    private fun parseMode(permissions: String, octalMode: String): Int? {
        val permBits = octalMode.trim().takeIf { it.isNotEmpty() }?.toIntOrNull(8)
            ?: parsePermStringBits(permissions)
            ?: return null
        val typeBits = when (permissions.firstOrNull()) {
            'd' -> 0x4000
            'l' -> 0xA000
            'c' -> 0x2000
            'b' -> 0x6000
            'p' -> 0x1000
            's' -> 0xC000
            '-' -> 0x8000
            else -> 0
        }
        return typeBits or (permBits and 0xFFF)
    }

    private fun parsePermStringBits(permissions: String): Int? {
        if (permissions.length < 10) return null
        var bits = 0
        if (permissions[1] == 'r') bits = bits or 0x100
        if (permissions[2] == 'w') bits = bits or 0x080
        when (permissions[3]) {
            'x' -> bits = bits or 0x040
            's' -> bits = bits or 0x840
            'S' -> bits = bits or 0x800
        }
        if (permissions[4] == 'r') bits = bits or 0x020
        if (permissions[5] == 'w') bits = bits or 0x010
        when (permissions[6]) {
            'x' -> bits = bits or 0x008
            's' -> bits = bits or 0x408
            'S' -> bits = bits or 0x400
        }
        if (permissions[7] == 'r') bits = bits or 0x004
        if (permissions[8] == 'w') bits = bits or 0x002
        when (permissions[9]) {
            'x' -> bits = bits or 0x001
            't' -> bits = bits or 0x201
            'T' -> bits = bits or 0x200
        }
        return bits
    }

    private fun Shell.Result.errorMessage(fallback: String): String =
        (err + out).joinToString("\n").trim().ifEmpty { fallback }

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
        private const val STAT_FORMAT = "%A|%a|%u:%g|%s|%Y|%F|%n"
        private val GREP_LINE_REGEX = Regex("^(\\./.+?):(\\d+):(.*)$")

        @Volatile
        private var shellConfigured = false

        fun ensureShellConfigured() {
            if (shellConfigured) return
            synchronized(this) {
                if (shellConfigured) return
                runCatching {
                    Shell.setDefaultBuilder(
                        Shell.Builder.create()
                            .setTimeout(10)
                    )
                }
                shellConfigured = true
            }
        }
    }
}