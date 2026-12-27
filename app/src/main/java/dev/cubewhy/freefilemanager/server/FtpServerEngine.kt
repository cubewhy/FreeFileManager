package dev.cubewhy.freefilemanager.server

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class FtpServerEngine(
    private val vfsManager: VfsManager,
    private val config: ServerConfig
) {
    private enum class CopyStatus {
        SUCCESS,
        PERMISSION_DENIED,
        OVERLAPPING_PATH,
        FAILED
    }

    private val guard = ServerPathGuard(vfsManager, config)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    fun start() {
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("0.0.0.0", config.ftpPort))
        }
        serverSocket = ss
        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                launch { FtpClientSession(client).run() }
            }
        }
    }

    fun stop() {
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        acceptJob?.cancel()
        scope.cancel()
    }

    private inner class FtpClientSession(private val socket: Socket) {
        private lateinit var reader: BufferedReader
        private lateinit var writer: BufferedWriter

        private var passiveServer: ServerSocket? = null
        private var pendingUser: String? = null
        private var authenticated = false
        private var cwd = "/"
        private var renameFromVirtual: String? = null
        private var copyFromVirtual: String? = null
        private var restOffset = 0L
        private var activeHost: String? = null
        private var activePort = -1

        suspend fun run() {
            try {
                socket.soTimeout = 300_000
                reader = BufferedReader(
                    InputStreamReader(withContext(Dispatchers.IO) { socket.getInputStream() }, Charsets.UTF_8)
                )
                writer = BufferedWriter(
                    OutputStreamWriter(withContext(Dispatchers.IO) { socket.getOutputStream() }, Charsets.UTF_8)
                )

                reply(220, "FFM FTP Server Ready")

                while (true) {
                    val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
                    if (line.isBlank()) continue
                    val spaceIdx = line.indexOf(' ')
                    val cmd = (if (spaceIdx > 0) line.substring(0, spaceIdx) else line).uppercase(Locale.US)
                    val arg = if (spaceIdx > 0) line.substring(spaceIdx + 1) else ""

                    if (!dispatchCommand(cmd, arg)) break
                }
            } catch (t: Throwable) {
                android.util.Log.e("FtpServerEngine", "Client session error", t)
            } finally {
                closePassive()
                try { socket.close() } catch (_: Throwable) {}
            }
        }

        private fun reply(code: Int, message: String) {
            writer.write("$code $message\r\n")
            writer.flush()
        }

        private fun closePassive() {
            try { passiveServer?.close() } catch (_: Throwable) {}
            passiveServer = null
        }

        private fun openDataSocket(): Socket? {
            val ps = passiveServer
            if (ps != null && !ps.isClosed) {
                return try {
                    ps.soTimeout = 15_000
                    ps.accept()
                } catch (_: Throwable) {
                    null
                } finally {
                    closePassive()
                }
            }
            val host = activeHost
            if (host != null && activePort > 0) {
                return runCatching {
                    Socket().apply { connect(InetSocketAddress(host, activePort), 10_000) }
                }.getOrNull().also {
                    activeHost = null
                    activePort = -1
                }
            }
            return null
        }

        /** Returns false when the session should terminate (QUIT). */
        private suspend fun dispatchCommand(cmd: String, arg: String): Boolean {
            when (cmd) {
                "USER" -> handleUser(arg)
                "PASS" -> handlePass(arg)
                "QUIT" -> {
                    reply(221, "Goodbye")
                    return false
                }
                "NOOP" -> reply(200, "OK")
                "SYST" -> reply(215, "UNIX Type: L8")
                "TYPE" -> reply(200, "Type set to ${arg.ifBlank { "I" }}")
                "OPTS" -> {
                    if (arg.uppercase(Locale.US).startsWith("UTF8")) reply(200, "UTF8 mode enabled")
                    else reply(502, "Option not supported")
                }
                "FEAT" -> handleFeat()
                else -> {
                    if (!authenticated) {
                        reply(530, "Please login with USER and PASS")
                        return true
                    }
                    dispatchAuthenticatedCommand(cmd, arg)
                }
            }
            return true
        }

        private suspend fun dispatchAuthenticatedCommand(cmd: String, arg: String) {
            when (cmd) {
                "PWD", "XPWD" -> reply(257, "\"$cwd\" is current directory")
                "CWD" -> handleCwd(arg)
                "CDUP" -> {
                    cwd = guard.normalizeVirtualPath(cwd, "..")
                    reply(250, "Directory changed to $cwd")
                }
                "PASV" -> handlePasv()
                "EPSV" -> handleEpsv(arg)
                "PORT" -> handlePort(arg)
                "REST" -> {
                    restOffset = arg.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    reply(350, "Restarting at $restOffset")
                }
                "SIZE" -> handleSize(arg)
                "MDTM" -> handleMdtm(arg)
                "MLST" -> handleMlst(arg)
                "LIST", "NLST", "MLSD" -> handleList(cmd, arg)
                "RETR" -> handleRetr(arg)
                "STOR" -> handleStor(arg)
                "MKD", "XMKD" -> handleMkd(arg)
                "DELE", "RMD", "XRMD" -> handleDelete(arg)
                "RNFR" -> handleRnfr(arg)
                "RNTO" -> handleRnto(arg)
                "SITE" -> handleSite(arg)
                else -> reply(502, "Command not implemented")
            }
        }

        private fun handleUser(arg: String) {
            pendingUser = arg.trim()
            if (config.allowAnonymous &&
                (pendingUser.equals("anonymous", true) || pendingUser.equals("ftp", true))
            ) {
                authenticated = true
                reply(230, "Anonymous login ok")
            } else {
                authenticated = false
                reply(331, "Password required for $pendingUser")
            }
        }

        private fun handlePass(arg: String) {
            if (guard.authenticate(pendingUser, arg)) {
                authenticated = true
                reply(230, "User logged in")
            } else {
                authenticated = false
                reply(530, "Login incorrect")
            }
        }

        private suspend fun handleFeat() {
            withContext(Dispatchers.IO) {
                writer.write(
                    "211-Features:\r\n" +
                            " UTF8\r\n" +
                            " SIZE\r\n" +
                            " MDTM\r\n" +
                            " REST STREAM\r\n" +
                            " EPSV\r\n" +
                            " MLST type*;size*;modify*;perm*;\r\n" +
                            " MLSD\r\n" +
                            " SITE COPY\r\n" +
                            "211 End\r\n"
                )
                writer.flush()
            }
        }

        private suspend fun handleCwd(arg: String) {
            val next = guard.normalizeVirtualPath(cwd, arg)
            val uri = guard.toVfsUri(next)
            val stat = uri?.let { runCatching { vfsManager.stat(it) }.getOrNull() }
            if (uri != null && (next == "/" || stat?.isDirectory == true)) {
                cwd = next
                reply(250, "Directory changed to $cwd")
            } else {
                reply(550, "Directory not found")
            }
        }

        private suspend fun handlePasv() {
            closePassive()
            activeHost = null
            activePort = -1
            val ps = withContext(Dispatchers.IO) { ServerSocket(0) }
            passiveServer = ps
            val port = ps.localPort
            val parts = resolvePasvIpv4(socket.localAddress).split('.')
            if (parts.size == 4) {
                reply(
                    227,
                    "Entering Passive Mode (${parts[0]},${parts[1]},${parts[2]},${parts[3]},${port / 256},${port % 256})"
                )
            } else {
                closePassive()
                reply(425, "Cannot determine IPv4 address, use EPSV")
            }
        }

        private suspend fun handleEpsv(arg: String) {
            if (arg.trim().equals("ALL", ignoreCase = true)) {
                reply(200, "EPSV ALL ok")
                return
            }
            closePassive()
            activeHost = null
            activePort = -1
            val ps = withContext(Dispatchers.IO) { ServerSocket(0) }
            passiveServer = ps
            reply(229, "Entering Extended Passive Mode (|||${ps.localPort}|)")
        }

        private fun handlePort(arg: String) {
            closePassive()
            val nums = arg.split(',').mapNotNull { it.trim().toIntOrNull() }
            if (nums.size == 6) {
                activeHost = "${nums[0]}.${nums[1]}.${nums[2]}.${nums[3]}"
                activePort = nums[4] * 256 + nums[5]
                reply(200, "PORT command successful")
            } else {
                reply(501, "Invalid PORT arguments")
            }
        }

        private suspend fun handleSize(arg: String) {
            val target = guard.normalizeVirtualPath(cwd, arg)
            val node = guard.toVfsUri(target)?.let { runCatching { vfsManager.stat(it) }.getOrNull() }
            if (node != null && !node.isDirectory) reply(213, node.size.toString())
            else reply(550, "File not found")
        }

        private suspend fun handleMdtm(arg: String) {
            val target = guard.normalizeVirtualPath(cwd, arg)
            val node = guard.toVfsUri(target)?.let { runCatching { vfsManager.stat(it) }.getOrNull() }
            if (node != null) reply(213, formatMlsxTime(node.lastModified))
            else reply(550, "File not found")
        }

        private suspend fun handleMlst(arg: String) {
            val target = if (arg.isBlank()) cwd else guard.normalizeVirtualPath(cwd, arg)
            val node = guard.toVfsUri(target)?.let { runCatching { vfsManager.stat(it) }.getOrNull() }
            if (node != null) {
                withContext(Dispatchers.IO) {
                    writer.write("250-Listing $target\r\n")
                    writer.write(" ${formatMlsxEntry(node, target)}\r\n")
                    writer.write("250 End\r\n")
                    writer.flush()
                }
            } else {
                reply(550, "Not found")
            }
        }

        private suspend fun handleList(cmd: String, arg: String) {
            val cleanArg = arg.trim().let { if (it.startsWith("-")) it.substringAfter(' ', "") else it }
            val target = if (cleanArg.isBlank()) cwd else guard.normalizeVirtualPath(cwd, cleanArg)
            val children = runCatching { guard.listChildren(target) }.getOrNull()
            if (children == null) {
                reply(550, "Cannot list directory")
                return
            }
            reply(150, "Opening data connection")
            val dataSocket = openDataSocket()
            if (dataSocket == null) {
                reply(425, "Cannot open data connection")
                return
            }
            try {
                dataSocket.use { ds ->
                    val out = BufferedWriter(OutputStreamWriter(ds.getOutputStream(), Charsets.UTF_8))
                    for (node in children) {
                        val row = when (cmd) {
                            "NLST" -> node.name
                            "MLSD" -> formatMlsxEntry(node, node.name)
                            else -> formatUnixListLine(node)
                        }
                        out.write("$row\r\n")
                    }
                    out.flush()
                }
                reply(226, "Transfer complete")
            } catch (_: Throwable) {
                reply(426, "Transfer aborted")
            }
        }

        private suspend fun handleRetr(arg: String) {
            val target = guard.normalizeVirtualPath(cwd, arg)
            val uri = guard.toVfsUri(target)
            val node = uri?.let { runCatching { vfsManager.stat(it) }.getOrNull() }
            if (uri == null || node == null || node.isDirectory) {
                restOffset = 0L
                reply(550, "File not found")
                return
            }
            reply(150, "Opening binary data connection")
            val dataSocket = openDataSocket()
            if (dataSocket == null) {
                restOffset = 0L
                reply(425, "Cannot open data connection")
                return
            }
            val skipBytes = restOffset
            restOffset = 0L
            try {
                dataSocket.use { ds ->
                    vfsManager.openInputStream(uri).use { input ->
                        if (skipBytes > 0L) skipFully(input, skipBytes)
                        val out = BufferedOutputStream(ds.getOutputStream())
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                    }
                }
                reply(226, "Transfer complete")
            } catch (_: Throwable) {
                reply(426, "Transfer aborted")
            }
        }

        private suspend fun handleStor(arg: String) {
            restOffset = 0L
            if (!guard.permissions.canUpload) {
                reply(550, "Permission denied (read-only or upload disabled)")
                return
            }
            val target = guard.normalizeVirtualPath(cwd, arg)
            val uri = guard.toVfsUri(target)
            if (uri == null || !vfsManager.isWritable(uri)) {
                reply(550, "Permission denied")
                return
            }
            reply(150, "Ready to receive file")
            val dataSocket = openDataSocket()
            if (dataSocket == null) {
                reply(425, "Cannot open data connection")
                return
            }
            try {
                dataSocket.use { ds ->
                    val input = BufferedInputStream(ds.getInputStream())
                    vfsManager.openOutputStream(uri).use { out ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                    }
                }
                reply(226, "Transfer complete")
            } catch (_: Throwable) {
                reply(451, "Failed to write file")
            }
        }

        private suspend fun handleMkd(arg: String) {
            if (!guard.permissions.canUpload) {
                reply(550, "Permission denied")
                return
            }
            val target = guard.normalizeVirtualPath(cwd, arg)
            val split = guard.splitParentAndName(target)
            if (split == null || !vfsManager.isWritable(split.first)) {
                reply(550, "Permission denied")
                return
            }
            runCatching { vfsManager.createDirectory(split.first, split.second) }
                .onSuccess { reply(257, "\"$target\" created") }
                .onFailure { reply(550, it.message ?: "Create directory failed") }
        }

        private suspend fun handleDelete(arg: String) {
            if (!guard.permissions.canDelete) {
                reply(550, "Permission denied")
                return
            }
            val target = guard.normalizeVirtualPath(cwd, arg)
            val uri = guard.toVfsUri(target)
            if (uri == null || target == "/" || !vfsManager.isWritable(uri)) {
                reply(550, "Permission denied")
                return
            }
            runCatching { vfsManager.delete(uri) }
                .onSuccess { reply(250, "Deleted") }
                .onFailure { reply(550, it.message ?: "Delete failed") }
        }

        private suspend fun handleRnfr(arg: String) {
            if (!guard.permissions.canRenameMove) {
                reply(550, "Permission denied")
                return
            }
            val target = guard.normalizeVirtualPath(cwd, arg)
            val uri = guard.toVfsUri(target)
            if (uri != null && target != "/" && runCatching { vfsManager.exists(uri) }.getOrDefault(false)) {
                renameFromVirtual = target
                reply(350, "Ready for RNTO")
            } else {
                renameFromVirtual = null
                reply(550, "Source not found")
            }
        }

        private suspend fun handleRnto(arg: String) {
            if (!guard.permissions.canRenameMove) {
                renameFromVirtual = null
                reply(550, "Permission denied")
                return
            }
            val fromVirtual = renameFromVirtual
            renameFromVirtual = null
            if (fromVirtual == null) {
                reply(503, "Use RNFR first")
                return
            }
            val normalizedFrom = guard.normalizeCanonicalVirtualPath(fromVirtual)
            val normalizedTo = guard.normalizeVirtualPath(cwd, arg)
            val srcUri = guard.toVfsUri(normalizedFrom)
            val dstUri = guard.toVfsUri(normalizedTo)
            val dstSplit = guard.splitParentAndName(normalizedTo)
            if (srcUri == null || dstUri == null || dstSplit == null) {
                reply(550, "Invalid path")
                return
            }
            if (guard.isSameCanonicalLocation(normalizedFrom, normalizedTo, srcUri, dstUri)) {
                reply(250, "Rename successful")
                return
            }
            if (guard.isOverlapping(normalizedFrom, normalizedTo, srcUri, dstUri)) {
                reply(550, "Cannot move between overlapping paths")
                return
            }
            val dstExists = runCatching { vfsManager.exists(dstUri) }.getOrDefault(false)
            if (dstExists && !guard.permissions.canDelete) {
                reply(550, "Permission denied (delete permission required to overwrite)")
                return
            }
            val moved = runCatching {
                val provider = vfsManager.providerFor(srcUri)
                if (provider.moveDirect(srcUri, dstSplit.first, dstSplit.second)) {
                    true
                } else {
                    val srcNode = vfsManager.stat(srcUri) ?: return@runCatching false
                    if (srcNode.isDirectory) return@runCatching false
                    val resolvedDstUri = vfsManager.resolve(dstSplit.first, dstSplit.second)
                    if (!guard.permissions.canDelete &&
                        runCatching { vfsManager.exists(resolvedDstUri) }.getOrDefault(false)
                    ) {
                        return@runCatching false
                    }
                    vfsManager.openInputStream(srcUri).use { i ->
                        vfsManager.openOutputStream(resolvedDstUri).use { o -> i.copyTo(o) }
                    }
                    vfsManager.delete(srcUri)
                    true
                }
            }.getOrDefault(false)
            if (moved) reply(250, "Rename successful")
            else reply(550, "Rename failed")
        }

        private suspend fun handleSite(arg: String) {
            val spaceIdx = arg.indexOf(' ')
            val subCmd = (if (spaceIdx > 0) arg.substring(0, spaceIdx) else arg).trim().uppercase(Locale.US)
            val subArg = if (spaceIdx > 0) arg.substring(spaceIdx + 1) else ""
            when (subCmd) {
                "CPFR" -> handleSiteCpfr(subArg)
                "CPTO" -> handleSiteCpto(subArg)
                else -> reply(502, "SITE command not implemented")
            }
        }

        private suspend fun handleSiteCpfr(subArg: String) {
            if (!guard.permissions.canUpload) {
                copyFromVirtual = null
                reply(550, "Permission denied")
                return
            }
            if (subArg.isBlank()) {
                copyFromVirtual = null
                reply(501, "Syntax error in parameters")
                return
            }
            val target = guard.normalizeVirtualPath(cwd, subArg)
            val uri = guard.toVfsUri(target)
            if (uri != null && target != "/" && runCatching { vfsManager.exists(uri) }.getOrDefault(false)) {
                copyFromVirtual = target
                reply(350, "File or directory exists, ready for destination name")
            } else {
                copyFromVirtual = null
                reply(550, "Source not found")
            }
        }

        private suspend fun handleSiteCpto(subArg: String) {
            if (!guard.permissions.canUpload) {
                copyFromVirtual = null
                reply(550, "Permission denied")
                return
            }
            val fromVirtual = copyFromVirtual
            copyFromVirtual = null
            if (fromVirtual == null) {
                reply(503, "Use SITE CPFR first")
                return
            }
            if (subArg.isBlank()) {
                reply(501, "Syntax error in parameters")
                return
            }
            val normalizedFrom = guard.normalizeCanonicalVirtualPath(fromVirtual)
            val normalizedTo = guard.normalizeVirtualPath(cwd, subArg)
            val srcUri = guard.toVfsUri(normalizedFrom)
            val dstUri = guard.toVfsUri(normalizedTo)
            if (srcUri == null || dstUri == null) {
                reply(550, "Invalid path")
                return
            }
            if (guard.isOverlapping(normalizedFrom, normalizedTo, srcUri, dstUri)) {
                reply(550, "Cannot copy between overlapping paths")
                return
            }
            val dstRootLocation = guard.canonicalizeUri(dstUri)
            val validationStatus = runCatching {
                validateCopyTree(
                    srcVirtual = normalizedFrom,
                    dstVirtual = normalizedTo,
                    dstRootLocation = dstRootLocation,
                    visitedCanonicalDirs = mutableSetOf(),
                    checkParentWritable = true
                )
            }.getOrDefault(CopyStatus.FAILED)

            if (validationStatus != CopyStatus.SUCCESS) {
                replyCopyFailure(validationStatus, ::reply)
                return
            }

            val copyStatus = runCatching {
                copyVirtualRecursive(
                    srcVirtual = normalizedFrom,
                    dstVirtual = normalizedTo,
                    dstRootLocation = dstRootLocation,
                    visitedCanonicalDirs = mutableSetOf()
                )
            }.getOrDefault(CopyStatus.FAILED)

            if (copyStatus == CopyStatus.SUCCESS) reply(250, "Copy successful")
            else replyCopyFailure(copyStatus, ::reply)
        }
    }

    private fun replyCopyFailure(status: CopyStatus, reply: (Int, String) -> Unit) {
        when (status) {
            CopyStatus.PERMISSION_DENIED ->
                reply(550, "Permission denied (delete permission required to overwrite)")
            CopyStatus.OVERLAPPING_PATH ->
                reply(550, "Cannot copy between overlapping paths")
            else ->
                reply(550, "Copy failed")
        }
    }

    private suspend fun validateCopyTree(
        srcVirtual: String,
        dstVirtual: String,
        dstRootLocation: ServerPathGuard.CanonicalLocation?,
        visitedCanonicalDirs: MutableSet<ServerPathGuard.CanonicalLocation>,
        checkParentWritable: Boolean
    ): CopyStatus {
        val srcUri = guard.toVfsUri(srcVirtual) ?: return CopyStatus.FAILED
        val srcNode = vfsManager.stat(srcUri) ?: return CopyStatus.FAILED
        val dstSplit = guard.splitParentAndName(dstVirtual) ?: return CopyStatus.FAILED
        val dstUri = guard.toVfsUri(dstVirtual) ?: return CopyStatus.FAILED

        if (checkParentWritable && !vfsManager.isWritable(dstSplit.first)) {
            return CopyStatus.PERMISSION_DENIED
        }
        if (guard.isOverlapping(srcVirtual, dstVirtual, srcUri, dstUri)) {
            return CopyStatus.OVERLAPPING_PATH
        }
        val srcLocation = guard.canonicalizeUri(srcUri)
        if (guard.locationsOverlap(srcLocation, dstRootLocation)) {
            return CopyStatus.OVERLAPPING_PATH
        }

        val dstStat = runCatching { vfsManager.stat(dstUri) }.getOrNull()
        return if (srcNode.isDirectory) {
            if (dstStat != null && !dstStat.isDirectory) return CopyStatus.FAILED
            if (!visitedCanonicalDirs.add(srcLocation)) return CopyStatus.OVERLAPPING_PATH
            try {
                val children = guard.listChildren(srcVirtual) ?: return CopyStatus.FAILED
                for ((_, name) in children) {
                    val childSrc = if (srcVirtual == "/") "/$name" else "$srcVirtual/$name"
                    val childDst = if (dstVirtual == "/") "/$name" else "$dstVirtual/$name"
                    val childStatus = validateCopyTree(
                        srcVirtual = childSrc,
                        dstVirtual = childDst,
                        dstRootLocation = dstRootLocation,
                        visitedCanonicalDirs = visitedCanonicalDirs,
                        checkParentWritable = dstStat != null
                    )
                    if (childStatus != CopyStatus.SUCCESS) return childStatus
                }
                CopyStatus.SUCCESS
            } finally {
                visitedCanonicalDirs.remove(srcLocation)
            }
        } else {
            if (dstStat != null) {
                if (dstStat.isDirectory) return CopyStatus.FAILED
                if (!guard.permissions.canDelete) return CopyStatus.PERMISSION_DENIED
            }
            CopyStatus.SUCCESS
        }
    }

    private suspend fun copyVirtualRecursive(
        srcVirtual: String,
        dstVirtual: String,
        dstRootLocation: ServerPathGuard.CanonicalLocation?,
        visitedCanonicalDirs: MutableSet<ServerPathGuard.CanonicalLocation>
    ): CopyStatus {
        val srcUri = guard.toVfsUri(srcVirtual) ?: return CopyStatus.FAILED
        val srcNode = vfsManager.stat(srcUri) ?: return CopyStatus.FAILED
        val dstSplit = guard.splitParentAndName(dstVirtual) ?: return CopyStatus.FAILED
        val dstUri = guard.toVfsUri(dstVirtual) ?: return CopyStatus.FAILED
        if (!vfsManager.isWritable(dstSplit.first)) return CopyStatus.PERMISSION_DENIED
        if (guard.isOverlapping(srcVirtual, dstVirtual, srcUri, dstUri)) {
            return CopyStatus.OVERLAPPING_PATH
        }
        val srcLocation = guard.canonicalizeUri(srcUri)
        if (guard.locationsOverlap(srcLocation, dstRootLocation)) {
            return CopyStatus.OVERLAPPING_PATH
        }

        val dstStat = runCatching { vfsManager.stat(dstUri) }.getOrNull()
        return if (srcNode.isDirectory) {
            if (dstStat != null) {
                if (!dstStat.isDirectory) return CopyStatus.FAILED
            } else {
                vfsManager.createDirectory(dstSplit.first, dstSplit.second)
            }
            if (!visitedCanonicalDirs.add(srcLocation)) return CopyStatus.OVERLAPPING_PATH
            try {
                val children = guard.listChildren(srcVirtual) ?: return CopyStatus.FAILED
                for ((_, name) in children) {
                    val childSrc = if (srcVirtual == "/") "/$name" else "$srcVirtual/$name"
                    val childDst = if (dstVirtual == "/") "/$name" else "$dstVirtual/$name"
                    val childStatus = copyVirtualRecursive(
                        srcVirtual = childSrc,
                        dstVirtual = childDst,
                        dstRootLocation = dstRootLocation,
                        visitedCanonicalDirs = visitedCanonicalDirs
                    )
                    if (childStatus != CopyStatus.SUCCESS) return childStatus
                }
                CopyStatus.SUCCESS
            } finally {
                visitedCanonicalDirs.remove(srcLocation)
            }
        } else {
            if (dstStat != null) {
                if (dstStat.isDirectory) return CopyStatus.FAILED
                if (!guard.permissions.canDelete) return CopyStatus.PERMISSION_DENIED
            }
            val resolvedDstUri = vfsManager.resolve(dstSplit.first, dstSplit.second)
            if (!guard.permissions.canDelete &&
                runCatching { vfsManager.exists(resolvedDstUri) }.getOrDefault(false)
            ) {
                return CopyStatus.PERMISSION_DENIED
            }
            vfsManager.openInputStream(srcUri).use { input ->
                vfsManager.openOutputStream(resolvedDstUri).use { output ->
                    input.copyTo(output, 64 * 1024)
                    output.flush()
                }
            }
            CopyStatus.SUCCESS
        }
    }

    private fun resolvePasvIpv4(localAddress: InetAddress): String {
        val raw = localAddress.hostAddress?.substringBefore('%')
        if (raw != null) {
            val mapped = raw.removePrefix("::ffff:").removePrefix("::FFFF:")
            if (mapped.count { it == '.' } == 3 && mapped != "127.0.0.1") {
                return mapped
            }
        }
        return LanAddressResolver.getLanIpv4Addresses().firstOrNull() ?: "127.0.0.1"
    }

    private fun formatUnixListLine(node: VfsNode): String {
        val perm = if (node.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
        val size = if (node.isDirectory) 0L else node.size.coerceAtLeast(0L)
        val df = SimpleDateFormat("MMM dd HH:mm", Locale.US)
        val dateStr =
            df.format(Date(if (node.lastModified > 0L) node.lastModified else System.currentTimeMillis()))
        return "$perm 1 owner group$size $dateStr${node.name}"
    }

    private fun formatMlsxEntry(node: VfsNode, name: String): String {
        val type = if (node.isDirectory) "dir" else "file"
        val perm = buildString {
            if (node.isDirectory) {
                append("el")
                if (guard.permissions.canUpload) append("cm")
                if (guard.permissions.canDelete) append("dp")
                if (guard.permissions.canRenameMove) append("f")
            } else {
                append("r")
                if (guard.permissions.canUpload) append("aw")
                if (guard.permissions.canDelete) append("d")
                if (guard.permissions.canRenameMove) append("f")
            }
        }
        val modify = formatMlsxTime(node.lastModified)
        return "type=$type;size=${node.size.coerceAtLeast(0L)};modify=$modify;perm=$perm; $name"
    }

    private fun formatMlsxTime(millis: Long): String {
        val df = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return df.format(Date(if (millis > 0L) millis else System.currentTimeMillis()))
    }
}