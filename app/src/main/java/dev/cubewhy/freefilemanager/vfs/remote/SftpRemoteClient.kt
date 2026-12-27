package dev.cubewhy.freefilemanager.vfs.remote

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.search.VfsSearchEngine
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SftpAuth
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SftpOptions
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SshAuthInteractionManager
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SshAuthSessionState
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SshPromptField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

class SshAuthCancelledException : IOException("SSH authentication cancelled")

class SftpRemoteClient(
    private val displayName: String,
    private val options: SftpOptions
) : RemoteClient {

    private val sessionMutex = Mutex()
    private val metaMutex = Mutex()
    private var session: Session? = null
    private var metaChannel: ChannelSftp? = null

    private suspend fun ensureSession(): Session = sessionMutex.withLock {
        val current = session
        if (current != null && current.isConnected) return@withLock current
        closeSessionInternal()

        val jsch = JSch()
        configureIdentity(jsch)

        val newSession = jsch.getSession(options.username, options.host, options.port)
        (options.auth as? SftpAuth.Password)?.let { auth ->
            newSession.setPassword(auth.password.toByteArray())
        }

        val cancelledByUser = AtomicBoolean(false)
        var revealJob: Job? = null

        SshKnownHostsStore.current()?.let { store ->
            jsch.hostKeyRepository = buildHostKeyRepository(
                store = store,
                host = options.host,
                port = options.port,
                onExtendTimeout = { try { newSession.timeout = 180_000 } catch (_: Throwable) {} },
                onRejected = { cancelledByUser.set(true) }
            )
            newSession.setConfig("StrictHostKeyChecking", "yes")
        }

        val authToken = SshAuthInteractionManager.begin(
            host = options.host,
            onCancel = {
                cancelledByUser.set(true)
                try { newSession.disconnect() } catch (_: Throwable) {}
            }
        )

        newSession.userInfo = createUserInfo(
            session = newSession,
            scheduleReveal = {
                if (revealJob == null) {
                    revealJob = CoroutineScope(Dispatchers.Default).launch {
                        delay(350.milliseconds)
                        SshAuthInteractionManager.revealIfActive()
                    }
                }
            }
        )

        try {
            newSession.connect(15_000)
            try { newSession.timeout = 30_000 } catch (_: Throwable) {}
        } catch (t: Throwable) {
            try { newSession.disconnect() } catch (_: Throwable) {}
            if (cancelledByUser.get()) throw SshAuthCancelledException()
            throw t
        } finally {
            revealJob?.cancel()
            SshAuthInteractionManager.finish(authToken)
        }
        session = newSession
        newSession
    }

    private fun configureIdentity(jsch: JSch) {
        val auth = options.auth as? SftpAuth.PrivateKey ?: return
        val keyBytes = auth.privateKey.toByteArray(Charsets.UTF_8)
        val passBytes = auth.passphrase.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8)
        jsch.addIdentity(
            "ffm-key-${options.username}@${options.host}",
            keyBytes,
            null,
            passBytes
        )
    }

    private fun createUserInfo(
        session: Session,
        scheduleReveal: () -> Unit
    ): UserInfo = object : UserInfo, UIKeyboardInteractive {
        private val triedSavedPasswordInKbd = AtomicBoolean(false)

        override fun getPassphrase(): String? = null
        override fun getPassword(): String? = (options.auth as? SftpAuth.Password)?.password
        override fun promptPassword(message: String?): Boolean = false
        override fun promptPassphrase(message: String?): Boolean = false
        override fun promptYesNo(message: String?): Boolean = false

        override fun showMessage(message: String?) {
            val text = message?.trim().orEmpty()
            if (text.isEmpty()) return

            try { session.timeout = 180_000 } catch (_: Throwable) {}
            val hasUrl = text.contains("https://") || text.contains("http://")
            SshAuthInteractionManager.appendLog(text, showImmediately = hasUrl)
            if (!hasUrl) scheduleReveal()
        }

        override fun promptKeyboardInteractive(
            destination: String?,
            name: String?,
            instruction: String?,
            prompt: Array<String>?,
            echo: BooleanArray?
        ): Array<String>? {
            val prompts = prompt.orEmpty()
            val echoes = echo ?: BooleanArray(prompts.size) { true }

            val savedPassword = (options.auth as? SftpAuth.Password)?.password
            if (prompts.size == 1 &&
                !echoes.getOrElse(0) { true } &&
                !savedPassword.isNullOrEmpty() &&
                triedSavedPasswordInKbd.compareAndSet(false, true)
            ) {
                return arrayOf(savedPassword)
            }

            val header = listOfNotNull(
                name?.trim()?.takeIf { it.isNotEmpty() },
                instruction?.trim()?.takeIf { it.isNotEmpty() }
            ).joinToString("\n")
            if (header.isNotEmpty()) {
                SshAuthInteractionManager.appendLog(header, showImmediately = true)
            }

            try { session.timeout = 180_000 } catch (_: Throwable) {}
            if (prompts.isEmpty()) return emptyArray()

            val fields = prompts.mapIndexed { idx, label ->
                SshPromptField(prompt = label, echo = echoes.getOrElse(idx) { true })
            }
            val deferred = SshAuthInteractionManager.setChallenge(fields)
            return runBlocking { deferred.await() }
        }
    }

    private fun buildHostKeyRepository(
        store: SshKnownHostsStore,
        host: String,
        port: Int,
        onExtendTimeout: () -> Unit,
        onRejected: () -> Unit
    ): HostKeyRepository = object : HostKeyRepository {
        private val canonicalHostKeyId = SshKnownHostsStore.formatHostKeyId(host, port)

        override fun check(jschHost: String, key: ByteArray): Int {
            val keyBase64 = SshKnownHostsStore.encodeKeyBase64(key)
            val existing = store.findByHostKeyId(canonicalHostKeyId)
            if (existing.any { it.keyBase64 == keyBase64 }) {
                return HostKeyRepository.OK
            }

            val keyType = SshKnownHostsStore.parseKeyType(key)
            val fingerprint = SshKnownHostsStore.sha256Fingerprint(key)
            val previous = existing.firstOrNull { it.keyType == keyType } ?: existing.firstOrNull()

            onExtendTimeout()
            val deferred = SshAuthInteractionManager.requestHostKeyVerification(
                hostKeyId = canonicalHostKeyId,
                host = host,
                port = port,
                keyType = keyType,
                fingerprintSha256 = fingerprint,
                previousKeyType = previous?.keyType,
                previousFingerprintSha256 = previous?.fingerprintSha256
            )
            if (runBlocking { deferred.await() }) {
                store.trustOrReplace(host = host, port = port, keyType = keyType, keyBlob = key)
                return HostKeyRepository.OK
            }

            onRejected()
            return if (previous != null) HostKeyRepository.CHANGED else HostKeyRepository.NOT_INCLUDED
        }

        override fun add(hostkey: HostKey, ui: UserInfo?) = Unit
        override fun remove(host: String, type: String?) = store.remove(host)
        override fun remove(host: String, type: String?, key: ByteArray?) = store.remove(host)
        override fun getKnownHostsRepositoryID(): String = "ffm_ssh_known_hosts"
        override fun getHostKey(): Array<HostKey> = toJschHostKeys(store.hosts.value)

        override fun getHostKey(targetHost: String?, type: String?): Array<HostKey> {
            val matched = store.hosts.value.filter { entry ->
                val hostMatches = targetHost.isNullOrEmpty() ||
                        entry.hostKeyId.equals(targetHost, ignoreCase = true) ||
                        entry.hostKeyId.equals(canonicalHostKeyId, ignoreCase = true)
                val typeMatches = type.isNullOrEmpty() || entry.keyType == type
                hostMatches && typeMatches
            }
            return toJschHostKeys(matched)
        }

        private fun toJschHostKeys(entries: List<KnownSshHost>): Array<HostKey> =
            entries.mapNotNull { entry ->
                runCatching {
                    HostKey(entry.hostKeyId, SshKnownHostsStore.decodeKeyBase64(entry.keyBase64))
                }.getOrNull()
            }.toTypedArray()
    }

    private suspend fun openSftpChannel(): ChannelSftp {
        val activeSession = ensureSession()
        val channel = activeSession.openChannel("sftp") as ChannelSftp

        val cancelledByUser = AtomicBoolean(false)
        var authToken: SshAuthSessionState? = null
        val stderrBuf = StringBuilder()

        channel.setExtOutputStream(object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                stderrBuf.append(String(b, off, len, Charsets.UTF_8))
                val text = stderrBuf.toString().trim()
                if (text.contains("https://") || text.contains("http://")) {
                    if (authToken == null) {
                        try { activeSession.timeout = 180_000 } catch (_: Throwable) {}
                        authToken = SshAuthInteractionManager.begin(
                            host = options.host,
                            onCancel = {
                                cancelledByUser.set(true)
                                try { channel.disconnect() } catch (_: Throwable) {}
                            }
                        )
                    }
                    SshAuthInteractionManager.appendLog(text, showImmediately = true)
                    stderrBuf.clear()
                }
            }
        })

        try {
            channel.connect(180_000)
            try { activeSession.timeout = 30_000 } catch (_: Throwable) {}
            return channel
        } catch (t: Throwable) {
            try { channel.disconnect() } catch (_: Throwable) {}
            if (cancelledByUser.get()) throw SshAuthCancelledException()
            throw t
        } finally {
            authToken?.let { SshAuthInteractionManager.finish(it) }
        }
    }

    private suspend fun <T> withMetaChannel(block: (ChannelSftp) -> T): T =
        withContext(Dispatchers.IO) {
            metaMutex.withLock {
                var lastErr: Throwable? = null
                repeat(2) { attempt ->
                    try {
                        val existing = metaChannel
                        val ch = if (existing != null && existing.isConnected && session?.isConnected == true) {
                            existing
                        } else {
                            try { existing?.disconnect() } catch (_: Throwable) {}
                            openSftpChannel().also { metaChannel = it }
                        }
                        return@withLock block(ch)
                    } catch (e: Exception) {
                        lastErr = e
                        val isNoSuchFile = (e as? SftpException)?.id == ChannelSftp.SSH_FX_NO_SUCH_FILE
                        val isAuthCancelled = e.hasCause<SshAuthCancelledException>()
                        if (isNoSuchFile || isAuthCancelled || attempt == 1) {
                            throw e as? IOException ?: IOException(e.message ?: "SFTP error", e)
                        }
                        try { metaChannel?.disconnect() } catch (_: Throwable) {}
                        metaChannel = null
                        sessionMutex.withLock { closeSessionInternal() }
                    }
                }
                throw IOException(lastErr?.message ?: "SFTP operation failed", lastErr)
            }
        }

    private suspend fun <T> withExecChannel(
        command: String,
        stdinBytes: ByteArray? = null,
        closeWaitMs: Long = 2_000L,
        fallback: T,
        block: suspend (stdout: InputStream, exitStatus: () -> Int) -> T
    ): T = withContext(Dispatchers.IO) {
        repeat(2) { attempt ->
            var channel: ChannelExec? = null
            var cancellationHandle: DisposableHandle? = null
            try {
                val execChannel = ensureSession().openChannel("exec") as ChannelExec
                channel = execChannel
                execChannel.setCommand(command)
                execChannel.inputStream = stdinBytes?.let(::ByteArrayInputStream)
                execChannel.setErrStream(null)

                val stdout = execChannel.inputStream
                cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) {
                        try { execChannel.disconnect() } catch (_: Throwable) {}
                    }
                }

                execChannel.connect(15_000)

                val result = block(stdout) {
                    val deadline = System.currentTimeMillis() + closeWaitMs
                    while (!execChannel.isClosed && System.currentTimeMillis() < deadline) {
                        runBlocking { delay(10.milliseconds) }
                    }
                    execChannel.exitStatus
                }
                return@withContext result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.hasCause<SshAuthCancelledException>()) {
                    throw e as? IOException ?: SshAuthCancelledException()
                }
                if (session?.isConnected != true && attempt == 0) {
                    sessionMutex.withLock { closeSessionInternal() }
                } else {
                    return@withContext fallback
                }
            } finally {
                cancellationHandle?.dispose()
                try { channel?.disconnect() } catch (_: Throwable) {}
            }
        }
        fallback
    }

    private inline fun <reified Target : Throwable> Throwable.hasCause(): Boolean =
        generateSequence(this) { it.cause }.any { it is Target }

    private inline fun forEachChild(
        ch: ChannelSftp,
        fullPath: String,
        action: (childPath: String, name: String, attrs: SftpATTRS) -> Unit
    ) {
        for (item in ch.ls(fullPath)) {
            val entry = item ?: continue
            val name = entry.filename ?: continue
            if (name == "." || name == "..") continue
            val childPath = if (fullPath == "/") "/$name" else "$fullPath/$name"
            action(childPath, name, entry.attrs)
        }
    }

    override suspend fun testConnection() {
        withMetaChannel { ch ->
            val rootPath = combineRemotePath(options.basePath, "")
            if (!ch.stat(rootPath).isDir) {
                throw IOException("Remote base path '$rootPath' is not a directory")
            }
        }
    }

    override suspend fun list(relativePath: String): List<RemoteEntry> = withMetaChannel { ch ->
        val fullPath = combineRemotePath(options.basePath, relativePath)
        buildList {
            forEachChild(ch, fullPath) { childPath, name, attrs ->
                add(buildRemoteEntry(ch, childPath, name, attrs))
            }
        }
    }

    override suspend fun stat(relativePath: String): RemoteEntry? = withContext(Dispatchers.IO) {
        val cleanRel = relativePath.trim('/')
        if (cleanRel.isEmpty()) return@withContext RemoteEntry(name = displayName, isDirectory = true)
        val fullPath = combineRemotePath(options.basePath, cleanRel)
        val name = cleanRel.substringAfterLast('/')
        try {
            withMetaChannel { ch -> buildRemoteEntry(ch, fullPath, name, ch.lstat(fullPath)) }
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun exists(relativePath: String): Boolean = stat(relativePath) != null

    override suspend fun openInputStream(relativePath: String): InputStream =
        withContext(Dispatchers.IO) {
            val fullPath = combineRemotePath(options.basePath, relativePath)
            val streamChannel = openSftpChannel()
            try {
                val closed = AtomicBoolean(false)
                object : FilterInputStream(streamChannel.get(fullPath)) {
                    override fun close() {
                        if (!closed.compareAndSet(false, true)) return
                        try {
                            super.close()
                        } finally {
                            try { streamChannel.disconnect() } catch (_: Throwable) {}
                        }
                    }
                }
            } catch (t: Throwable) {
                try { streamChannel.disconnect() } catch (_: Throwable) {}
                throw IOException(t.message ?: "Failed to read '$fullPath'", t)
            }
        }

    override suspend fun openOutputStream(relativePath: String): OutputStream =
        withContext(Dispatchers.IO) {
            val fullPath = combineRemotePath(options.basePath, relativePath)
            val streamChannel = openSftpChannel()
            try {
                val closed = AtomicBoolean(false)
                object : FilterOutputStream(streamChannel.put(fullPath, ChannelSftp.OVERWRITE)) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() {
                        if (!closed.compareAndSet(false, true)) return
                        try {
                            super.close()
                        } finally {
                            try { streamChannel.disconnect() } catch (_: Throwable) {}
                        }
                    }
                }
            } catch (t: Throwable) {
                try { streamChannel.disconnect() } catch (_: Throwable) {}
                throw IOException(t.message ?: "Failed to write '$fullPath'", t)
            }
        }

    override suspend fun createFile(relativePath: String) {
        openOutputStream(relativePath).use { }
    }

    override suspend fun createDirectory(relativePath: String) = withMetaChannel { ch ->
        ch.mkdir(combineRemotePath(options.basePath, relativePath))
    }

    override suspend fun delete(relativePath: String) = withMetaChannel { ch ->
        deleteRecursive(ch, combineRemotePath(options.basePath, relativePath))
    }

    private fun deleteRecursive(ch: ChannelSftp, fullPath: String) {
        val attrs = ch.lstat(fullPath)
        if (attrs.isDir && !attrs.isLink) {
            forEachChild(ch, fullPath) { childPath, _, _ -> deleteRecursive(ch, childPath) }
            ch.rmdir(fullPath)
        } else {
            ch.rm(fullPath)
        }
    }

    override suspend fun rename(oldRelativePath: String, newRelativePath: String): Boolean =
        withMetaChannel { ch ->
            try {
                ch.rename(
                    combineRemotePath(options.basePath, oldRelativePath),
                    combineRemotePath(options.basePath, newRelativePath)
                )
                true
            } catch (_: SftpException) {
                false
            }
        }

    override suspend fun diskUsage(relativePath: String): DiskUsage? = withContext(Dispatchers.IO) {
        runCatching {
            withMetaChannel { ch ->
                val vfs = ch.statVFS(combineRemotePath(options.basePath, relativePath))
                val blockSize = vfs.fragmentSize.takeIf { it > 0L } ?: vfs.blockSize
                val total = vfs.blocks * blockSize
                val used = (vfs.blocks - vfs.freeBlocks).coerceAtLeast(0L) * blockSize
                if (total > 0L) DiskUsage(usedBytes = used, totalBytes = total) else null
            }
        }.getOrNull()
    }

    override suspend fun chmod(relativePath: String, mode: Int, recursive: Boolean) =
        withMetaChannel { ch ->
            chmodInternal(ch, combineRemotePath(options.basePath, relativePath), mode and 0xFFF, recursive)
        }

    private fun chmodInternal(ch: ChannelSftp, fullPath: String, mode: Int, recursive: Boolean) {
        val attrs = ch.lstat(fullPath)
        if (!attrs.isLink) ch.chmod(mode, fullPath)
        if (recursive && attrs.isDir && !attrs.isLink) {
            forEachChild(ch, fullPath) { childPath, _, _ -> chmodInternal(ch, childPath, mode, true) }
        }
    }

    override suspend fun readLink(relativePath: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            withMetaChannel { ch -> ch.readlink(combineRemotePath(options.basePath, relativePath)) }
        }.getOrNull()
    }

    override suspend fun createSymlink(linkRelativePath: String, targetPath: String) =
        withMetaChannel { ch ->
            ch.symlink(targetPath, combineRemotePath(options.basePath, linkRelativePath))
        }

    override suspend fun calculateChecksum(
        relativePath: String,
        algorithm: ChecksumAlgorithm
    ): String? {
        val fullPath = combineRemotePath(options.basePath, relativePath)
        val command = SftpRemoteCommands.buildChecksumCommand(fullPath, algorithm)
        return withExecChannel(command = command, fallback = null) { stdout, exitStatus ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val read = stdout.read(buffer)
                if (read == -1) break
                if (output.size() < 4096) {
                    output.write(buffer, 0, minOf(read, 4096 - output.size()))
                }
            }
            if (exitStatus() != 0) null
            else SftpRemoteCommands.parseChecksumOutput(output.toString(Charsets.UTF_8.name()), algorithm)
        }
    }

    override suspend fun copyServerSide(
        sourceRelativePath: String,
        destinationRelativePath: String,
        recursive: Boolean
    ): Boolean {
        val command = SftpRemoteCommands.buildCopyCommand(
            sourceFull = combineRemotePath(options.basePath, sourceRelativePath),
            destFull = combineRemotePath(options.basePath, destinationRelativePath),
            recursive = recursive
        )
        return withExecChannel(command = command, closeWaitMs = 5_000L, fallback = false) { stdout, exitStatus ->
            val buffer = ByteArray(1024)
            while (stdout.read(buffer) != -1) { /* discard */ }
            exitStatus() == 0
        }
    }

    override fun supportsRemoteSearch(): Boolean = true

    override suspend fun searchRemote(
        relativePath: String,
        request: SearchRequest,
        onHit: suspend (RemoteSearchHit) -> Unit
    ): Boolean {
        val fullPath = combineRemotePath(options.basePath, relativePath)
        if (fullPath.contains('\u0000') ||
            request.nameQuery.contains('\u0000') ||
            request.contentQuery.contains('\u0000')
        ) {
            return false
        }

        val hasContent = request.contentQuery.isNotEmpty()
        val nameMatcher = VfsSearchEngine.buildNameMatcher(
            request.nameQuery,
            request.nameMatchMode,
            request.nameMatchCase
        )
        val script = if (hasContent) {
            SftpRemoteCommands.buildContentSearchScript(fullPath, request)
        } else {
            SftpRemoteCommands.buildNameSearchScript(fullPath, request)
        }

        return withExecChannel(
            command = "/bin/sh -s",
            stdinBytes = script.toByteArray(Charsets.UTF_8),
            fallback = false
        ) { stdout, exitStatus ->
            var sawHandshake = false
            var currentIsDir = false
            BufferedReader(InputStreamReader(stdout, Charsets.UTF_8), 64 * 1024).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val rawLine = reader.readLine() ?: break
                    if (rawLine.isEmpty()) continue

                    if (!sawHandshake) {
                        if (rawLine == SftpRemoteCommands.SEARCH_MARKER_OK) sawHandshake = true
                        continue
                    }
                    when (rawLine) {
                        SftpRemoteCommands.SEARCH_MARKER_DIR -> {
                            currentIsDir = true
                            continue
                        }
                        SftpRemoteCommands.SEARCH_MARKER_FILE -> {
                            currentIsDir = false
                            continue
                        }
                    }

                    if (hasContent) {
                        val parsed = SftpRemoteCommands.parseContentSearchLine(rawLine) ?: continue
                        val cleanRel = parsed.first.removePrefix("./").trimStart('/')
                        if (cleanRel.isEmpty()) continue
                        if (!request.includeHidden && SftpRemoteCommands.hasHiddenSegment(cleanRel)) continue
                        if (!nameMatcher(cleanRel.substringAfterLast('/'))) continue
                        onHit(
                            RemoteSearchHit(
                                relativePath = cleanRel,
                                isDirectory = false,
                                matchLineNumber = parsed.second,
                                matchPreview = parsed.third
                            )
                        )
                    } else {
                        val cleanRel = rawLine.removePrefix("./").trimStart('/').trimEnd('/')
                        if (cleanRel.isEmpty() || cleanRel == ".") continue
                        if (!request.includeHidden && SftpRemoteCommands.hasHiddenSegment(cleanRel)) continue
                        if (!nameMatcher(cleanRel.substringAfterLast('/'))) continue
                        onHit(RemoteSearchHit(relativePath = cleanRel, isDirectory = currentIsDir))
                    }
                }
            }
            if (!sawHandshake) return@withExecChannel false
            val exitCode = exitStatus()
            exitCode == 0 || (hasContent && exitCode == 1)
        }
    }

    override fun close() {
        try { metaChannel?.disconnect() } catch (_: Throwable) {}
        metaChannel = null
        closeSessionInternal()
    }

    private fun closeSessionInternal() {
        try { session?.disconnect() } catch (_: Throwable) {}
        session = null
    }

    private fun buildRemoteEntry(
        ch: ChannelSftp,
        fullPath: String,
        name: String,
        attrs: SftpATTRS
    ): RemoteEntry {
        var isDir = attrs.isDir
        var symlinkTarget: String? = null
        var broken = false
        if (attrs.isLink) {
            symlinkTarget = runCatching { ch.readlink(fullPath) }.getOrNull()
            val targetAttrs = runCatching { ch.stat(fullPath) }.getOrNull()
            if (targetAttrs == null) broken = true else isDir = targetAttrs.isDir
        }
        return RemoteEntry(
            name = name,
            isDirectory = isDir,
            size = if (isDir) 0L else attrs.size.coerceAtLeast(0L),
            lastModified = attrs.mTime.toLong() * 1000L,
            mode = attrs.permissions,
            owner = "${attrs.uId}:${attrs.gId}",
            symlinkTarget = symlinkTarget,
            isBrokenSymlink = broken
        )
    }
}