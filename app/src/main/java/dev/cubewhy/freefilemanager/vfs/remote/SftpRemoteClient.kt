package dev.cubewhy.freefilemanager.vfs.remote

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SftpAuth
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SftpOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

class SshAuthCancelledException : IOException("SSH authentication cancelled")

class SftpRemoteClient(private val displayName: String, private val options: SftpOptions) :
    RemoteClient {

    private val sessionMutex = Mutex()
    private val metaMutex = Mutex()
    private var session: Session? = null
    private var metaChannel: ChannelSftp? = null

    private suspend fun ensureSession(): Session = sessionMutex.withLock {
        val current = session
        if (current != null && current.isConnected) {
            return@withLock current
        }
        closeSessionInternal()

        val jsch = JSch()
        when (val auth = options.auth) {
            is SftpAuth.PrivateKey -> {
                val keyBytes = auth.privateKey.toByteArray(Charsets.UTF_8)
                val passBytes = auth.passphrase
                    .takeIf { it.isNotEmpty() }
                    ?.toByteArray(Charsets.UTF_8)
                jsch.addIdentity(
                    "ffm-key-${options.username}@${options.host}",
                    keyBytes,
                    null,
                    passBytes
                )
            }

            is SftpAuth.Password -> Unit
        }

        val newSession = jsch.getSession(options.username, options.host, options.port)

        val cancelledByUser = AtomicBoolean(false)
        val triedSavedPasswordInKbd = AtomicBoolean(false)
        var revealJob: Job? = null

        val authToken = SshAuthInteractionManager.begin(
            host = options.host,
            onCancel = {
                cancelledByUser.set(true)
                runCatching { newSession.disconnect() }
            }
        )

        newSession.userInfo = object : UserInfo, UIKeyboardInteractive {
            override fun getPassphrase(): String? = null
            override fun getPassword(): String? = (options.auth as? SftpAuth.Password)?.password
            override fun promptPassword(message: String?): Boolean = false
            override fun promptPassphrase(message: String?): Boolean = false
            override fun promptYesNo(message: String?): Boolean = true

            override fun showMessage(message: String?) {
                val text = message?.trim().orEmpty()
                if (text.isEmpty()) return

                runCatching { newSession.timeout = 180_000 }

                val hasUrl = text.contains("https://") || text.contains("http://")
                SshAuthInteractionManager.appendLog(text, showImmediately = hasUrl)

                if (!hasUrl && revealJob == null) {
                    revealJob = CoroutineScope(Dispatchers.Default).launch {
                        delay(350.milliseconds)
                        SshAuthInteractionManager.revealIfActive()
                    }
                }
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

                if (prompts.isEmpty()) {
                    runCatching { newSession.timeout = 180_000 }
                    return emptyArray()
                }

                runCatching { newSession.timeout = 180_000 }
                val fields = prompts.mapIndexed { idx, label ->
                    SshPromptField(prompt = label, echo = echoes.getOrElse(idx) { true })
                }
                val deferred = SshAuthInteractionManager.setChallenge(fields)
                return runBlocking { deferred.await() }
            }
        }

        try {
            newSession.connect(15_000)
            runCatching { newSession.timeout = 30_000 }
        } catch (t: Throwable) {
            runCatching { newSession.disconnect() }
            if (cancelledByUser.get()) {
                throw SshAuthCancelledException()
            }
            throw t
        } finally {
            revealJob?.cancel()
            SshAuthInteractionManager.finish(authToken)
        }
        session = newSession
        newSession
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
                val chunk = String(b, off, len, Charsets.UTF_8)
                stderrBuf.append(chunk)
                val text = stderrBuf.toString().trim()
                if (text.contains("https://") || text.contains("http://")) {
                    if (authToken == null) {
                        runCatching { activeSession.timeout = 180_000 }
                        authToken = SshAuthInteractionManager.begin(
                            host = options.host,
                            onCancel = {
                                cancelledByUser.set(true)
                                runCatching { channel.disconnect() }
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
            runCatching { activeSession.timeout = 30_000 }
            return channel
        } catch (t: Throwable) {
            runCatching { channel.disconnect() }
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
                        val ch =
                            if (existing != null && existing.isConnected && session?.isConnected == true) {
                                existing
                            } else {
                                runCatching { existing?.disconnect() }
                                openSftpChannel().also { metaChannel = it }
                            }
                        return@withLock block(ch)
                    } catch (e: Exception) {
                        lastErr = e
                        val isNoSuchFile =
                            (e as? SftpException)?.id == ChannelSftp.SSH_FX_NO_SUCH_FILE
                        val isAuthCancelled = e.hasCause<SshAuthCancelledException>()
                        if (isNoSuchFile || isAuthCancelled || attempt == 1) {
                            throw e as? IOException ?: IOException(e.message ?: "SFTP error", e)
                        }
                        runCatching { metaChannel?.disconnect() }
                        metaChannel = null
                        sessionMutex.withLock { closeSessionInternal() }
                    }
                }
                throw IOException(lastErr?.message ?: "SFTP operation failed", lastErr)
            }
        }

    private inline fun <reified Target : Throwable> Throwable.hasCause(): Boolean =
        generateSequence(this) { it.cause }.any { it is Target }

    override suspend fun testConnection() {
        withMetaChannel { ch ->
            val rootPath = combineRemotePath(options.basePath, "")
            val attrs = ch.stat(rootPath)
            if (!attrs.isDir) {
                throw IOException("Remote base path '$rootPath' is not a directory")
            }
        }
    }

    override suspend fun list(relativePath: String): List<RemoteEntry> = withMetaChannel { ch ->
        val fullPath = combineRemotePath(options.basePath, relativePath)
        val raw = ch.ls(fullPath)
        buildList {
            for (item in raw) {
                val entry = item as? ChannelSftp.LsEntry ?: continue
                val name = entry.filename ?: continue
                if (name == "." || name == "..") continue
                val childPath = if (fullPath == "/") "/$name" else "$fullPath/$name"
                add(buildRemoteEntry(ch, childPath, name, entry.attrs))
            }
        }
    }

    override suspend fun stat(relativePath: String): RemoteEntry? = withContext(Dispatchers.IO) {
        val cleanRel = relativePath.trim('/')
        if (cleanRel.isEmpty()) {
            return@withContext RemoteEntry(name = displayName, isDirectory = true)
        }
        val fullPath = combineRemotePath(options.basePath, cleanRel)
        val name = cleanRel.substringAfterLast('/')
        try {
            withMetaChannel { ch ->
                val attrs = ch.lstat(fullPath)
                buildRemoteEntry(ch, fullPath, name, attrs)
            }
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
                val raw = streamChannel.get(fullPath)
                val closed = AtomicBoolean(false)
                object : FilterInputStream(raw) {
                    override fun close() {
                        if (!closed.compareAndSet(false, true)) return
                        try {
                            super.close()
                        } finally {
                            runCatching { streamChannel.disconnect() }
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { streamChannel.disconnect() }
                throw IOException(t.message ?: "Failed to read '$fullPath'", t)
            }
        }

    override suspend fun openOutputStream(relativePath: String): OutputStream =
        withContext(Dispatchers.IO) {
            val fullPath = combineRemotePath(options.basePath, relativePath)
            val streamChannel = openSftpChannel()
            try {
                val raw = streamChannel.put(fullPath, ChannelSftp.OVERWRITE)
                val closed = AtomicBoolean(false)
                object : FilterOutputStream(raw) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        out.write(b, off, len)
                    }

                    override fun close() {
                        if (!closed.compareAndSet(false, true)) return
                        try {
                            super.close()
                        } finally {
                            runCatching { streamChannel.disconnect() }
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { streamChannel.disconnect() }
                throw IOException(t.message ?: "Failed to write '$fullPath'", t)
            }
        }

    override suspend fun createFile(relativePath: String) {
        openOutputStream(relativePath).use { }
    }

    override suspend fun createDirectory(relativePath: String) = withMetaChannel { ch ->
        val fullPath = combineRemotePath(options.basePath, relativePath)
        ch.mkdir(fullPath)
    }

    override suspend fun delete(relativePath: String) = withMetaChannel { ch ->
        val fullPath = combineRemotePath(options.basePath, relativePath)
        deleteRecursive(ch, fullPath)
    }

    private fun deleteRecursive(ch: ChannelSftp, fullPath: String) {
        val attrs = ch.lstat(fullPath)
        if (attrs.isDir && !attrs.isLink) {
            val entries = ch.ls(fullPath)
            for (item in entries) {
                val entry = item as? ChannelSftp.LsEntry ?: continue
                val name = entry.filename ?: continue
                if (name == "." || name == "..") continue
                val childPath = if (fullPath == "/") "/$name" else "$fullPath/$name"
                deleteRecursive(ch, childPath)
            }
            ch.rmdir(fullPath)
        } else {
            ch.rm(fullPath)
        }
    }

    override suspend fun rename(oldRelativePath: String, newRelativePath: String): Boolean =
        withMetaChannel { ch ->
            val oldFull = combineRemotePath(options.basePath, oldRelativePath)
            val newFull = combineRemotePath(options.basePath, newRelativePath)
            try {
                ch.rename(oldFull, newFull)
                true
            } catch (_: SftpException) {
                false
            }
        }

    override suspend fun diskUsage(relativePath: String): DiskUsage? = withContext(Dispatchers.IO) {
        runCatching {
            withMetaChannel { ch ->
                val fullPath = combineRemotePath(options.basePath, relativePath)
                val vfs = ch.statVFS(fullPath)
                val blockSize = vfs.fragmentSize.takeIf { it > 0L } ?: vfs.blockSize
                val total = vfs.blocks * blockSize
                val used = (vfs.blocks - vfs.freeBlocks).coerceAtLeast(0L) * blockSize
                if (total > 0L) DiskUsage(usedBytes = used, totalBytes = total) else null
            }
        }.getOrNull()
    }

    override suspend fun chmod(relativePath: String, mode: Int, recursive: Boolean) =
        withMetaChannel { ch ->
            val fullPath = combineRemotePath(options.basePath, relativePath)
            chmodInternal(ch, fullPath, mode and 0xFFF, recursive)
        }

    private fun chmodInternal(ch: ChannelSftp, fullPath: String, mode: Int, recursive: Boolean) {
        val attrs = ch.lstat(fullPath)
        if (!attrs.isLink) {
            ch.chmod(mode, fullPath)
        }
        if (recursive && attrs.isDir && !attrs.isLink) {
            val entries = ch.ls(fullPath)
            for (item in entries) {
                val entry = item as? ChannelSftp.LsEntry ?: continue
                val name = entry.filename ?: continue
                if (name == "." || name == "..") continue
                val childPath = if (fullPath == "/") "/$name" else "$fullPath/$name"
                chmodInternal(ch, childPath, mode, true)
            }
        }
    }

    override suspend fun readLink(relativePath: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            withMetaChannel { ch ->
                val fullPath = combineRemotePath(options.basePath, relativePath)
                ch.readlink(fullPath)
            }
        }.getOrNull()
    }

    override suspend fun createSymlink(linkRelativePath: String, targetPath: String) =
        withMetaChannel { ch ->
            val linkFull = combineRemotePath(options.basePath, linkRelativePath)
            ch.symlink(targetPath, linkFull)
        }

    override suspend fun calculateChecksum(
        relativePath: String,
        algorithm: ChecksumAlgorithm
    ): String? = withContext(Dispatchers.IO) {
        val fullPath = combineRemotePath(options.basePath, relativePath)
        val command = buildRemoteChecksumCommand(fullPath, algorithm)

        repeat(2) { attempt ->
            var channel: ChannelExec? = null
            var cancellationHandle: DisposableHandle? = null
            try {
                val activeSession = ensureSession()
                val execChannel = activeSession.openChannel("exec") as ChannelExec
                channel = execChannel
                execChannel.setCommand(command)
                execChannel.setInputStream(null)
                execChannel.setErrStream(null)

                val stdout = execChannel.inputStream
                cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) {
                        runCatching { execChannel.disconnect() }
                    }
                }

                execChannel.connect(15_000)

                val output = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                while (true) {
                    val read = stdout.read(buffer)
                    if (read == -1) break
                    if (output.size() < 4096) {
                        output.write(buffer, 0, minOf(read, 4096 - output.size()))
                    }
                }

                val deadline = System.currentTimeMillis() + 2_000L
                while (!execChannel.isClosed && System.currentTimeMillis() < deadline) {
                    delay(10.milliseconds)
                }

                if (execChannel.exitStatus != 0) {
                    return@withContext null
                }

                val rawOutput = output.toString(Charsets.UTF_8.name())
                return@withContext parseRemoteChecksumOutput(rawOutput, algorithm)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.hasCause<SshAuthCancelledException>()) {
                    throw e as? IOException ?: SshAuthCancelledException()
                }
                if (session?.isConnected != true && attempt == 0) {
                    sessionMutex.withLock { closeSessionInternal() }
                } else {
                    return@withContext null
                }
            } finally {
                cancellationHandle?.dispose()
                runCatching { channel?.disconnect() }
            }
        }
        null
    }

    private fun buildRemoteChecksumCommand(
        fullPath: String,
        algorithm: ChecksumAlgorithm
    ): String {
        val quoted = "'" + fullPath.replace("'", "'\"'\"'") + "'"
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

    private fun parseRemoteChecksumOutput(
        output: String,
        algorithm: ChecksumAlgorithm
    ): String? {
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

    override suspend fun copyServerSide(
        sourceRelativePath: String,
        destinationRelativePath: String,
        recursive: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        val sourceFull = combineRemotePath(options.basePath, sourceRelativePath)
        val destFull = combineRemotePath(options.basePath, destinationRelativePath)
        val flag = if (recursive) "-r " else ""
        val command = "cp ${flag}-- ${shellQuote(sourceFull)} ${shellQuote(destFull)} 2>/dev/null"

        repeat(2) { attempt ->
            var channel: ChannelExec? = null
            try {
                val activeSession = ensureSession()
                val execChannel = activeSession.openChannel("exec") as ChannelExec
                channel = execChannel
                execChannel.setCommand(command)
                execChannel.setInputStream(null)
                execChannel.setErrStream(null)

                val stdout = execChannel.inputStream
                execChannel.connect(15_000)

                val buffer = ByteArray(1024)
                while (stdout.read(buffer) != -1) { /* discard */
                }

                val deadline = System.currentTimeMillis() + 5_000L
                while (!execChannel.isClosed && System.currentTimeMillis() < deadline) {
                    delay(10.milliseconds)
                }
                return@withContext execChannel.exitStatus == 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e.hasCause<SshAuthCancelledException>()) {
                    throw e as? IOException ?: SshAuthCancelledException()
                }
                if (session?.isConnected != true && attempt == 0) {
                    sessionMutex.withLock { closeSessionInternal() }
                } else {
                    return@withContext false
                }
            } finally {
                runCatching { channel?.disconnect() }
            }
        }
        false
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    override fun close() {
        runCatching { metaChannel?.disconnect() }
        metaChannel = null
        closeSessionInternal()
    }

    private fun closeSessionInternal() {
        runCatching { session?.disconnect() }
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
            if (targetAttrs == null) {
                broken = true
            } else {
                isDir = targetAttrs.isDir
            }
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