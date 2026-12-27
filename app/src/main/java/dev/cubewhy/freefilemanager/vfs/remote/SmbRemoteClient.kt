package dev.cubewhy.freefilemanager.vfs.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SmbOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class SmbRemoteClient(private val displayName: String, private val options: SmbOptions) :
    RemoteClient {

    private val mutex = Mutex()
    private val smbConfig = SmbConfig.builder()
        .withSecurityProvider(BCSecurityProvider())
        .withTimeout(30, TimeUnit.SECONDS)
        .withSoTimeout(60, TimeUnit.SECONDS)
        .withDfsEnabled(false)
        .build()

    private var client: SMBClient? = null
    private var connection: Connection? = null
    private var session: Session? = null
    private var share: DiskShare? = null

    private fun toSmbPath(relativePath: String): String {
        val combined = combineRemotePath(options.basePath, relativePath)
        return combined.trim('/').replace('/', '\\')
    }

    private fun ensureShareLocked(): DiskShare {
        val current = share
        if (current != null && current.isConnected && connection?.isConnected == true) {
            return current
        }
        closeInternal()

        val shareName = options.share.trim().trim('/', '\\')
        if (shareName.isEmpty()) {
            throw IOException("SMB share name is required")
        }

        val newClient = SMBClient(smbConfig)
        try {
            val newConn = newClient.connect(options.host, options.port)
            val auth = when {
                options.anonymous -> AuthenticationContext.guest()
                options.username.isBlank() && options.password.isEmpty() -> AuthenticationContext.anonymous()
                else -> AuthenticationContext(
                    options.username,
                    options.password.toCharArray(),
                    options.domain.trim().ifEmpty { null }
                )
            }
            val newSession = newConn.authenticate(auth)
            val connectedShare = newSession.connectShare(shareName) as? DiskShare
                ?: throw IOException("'$shareName' is not a disk share")

            client = newClient
            connection = newConn
            session = newSession
            share = connectedShare
            return connectedShare
        } catch (t: Throwable) {
            try { newClient.close() } catch (_: Throwable) {}
            closeInternal()
            throw if (t is IOException) t else IOException(t.message ?: "SMB connection failed", t)
        }
    }

    private suspend fun <T> withShare(block: (DiskShare) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            var lastErr: Throwable? = null
            repeat(2) { attempt ->
                try {
                    val activeShare = ensureShareLocked()
                    return@withLock block(activeShare)
                } catch (t: Throwable) {
                    lastErr = t
                    if (attempt == 1) {
                        throw if (t is IOException) t else IOException(t.message ?: "SMB error", t)
                    }
                    closeInternal()
                }
            }
            throw IOException(lastErr?.message ?: "SMB operation failed", lastErr)
        }
    }

    override suspend fun testConnection() {
        withShare { s ->
            val rootPath = toSmbPath("")
            if (rootPath.isNotEmpty() && !s.folderExists(rootPath)) {
                throw IOException("Folder '$rootPath' does not exist on share '${options.share}'")
            }
            s.list(rootPath)
        }
    }

    override suspend fun list(relativePath: String): List<RemoteEntry> = withShare { s ->
        val smbPath = toSmbPath(relativePath)
        s.list(smbPath).mapNotNull { info ->
            val name = info.fileName ?: return@mapNotNull null
            if (name == "." || name == "..") return@mapNotNull null
            val isDir = EnumWithValue.EnumUtils.isSet(
                info.fileAttributes,
                FileAttributes.FILE_ATTRIBUTE_DIRECTORY
            )
            RemoteEntry(
                name = name,
                isDirectory = isDir,
                size = if (isDir) 0L else info.endOfFile.coerceAtLeast(0L),
                lastModified = info.lastWriteTime.toEpochMillis().coerceAtLeast(0L)
            )
        }
    }

    override suspend fun stat(relativePath: String): RemoteEntry? = withContext(Dispatchers.IO) {
        val cleanRel = relativePath.trim('/')
        if (cleanRel.isEmpty()) {
            return@withContext RemoteEntry(name = displayName, isDirectory = true)
        }
        val smbPath = toSmbPath(cleanRel)
        runCatching {
            withShare { s ->
                val info = s.getFileInformation(smbPath)
                val isDir = info.standardInformation.isDirectory
                RemoteEntry(
                    name = cleanRel.substringAfterLast('/'),
                    isDirectory = isDir,
                    size = if (isDir) 0L else info.standardInformation.endOfFile.coerceAtLeast(0L),
                    lastModified = info.basicInformation.lastWriteTime.toEpochMillis()
                        .coerceAtLeast(0L)
                )
            }
        }.getOrNull()
    }

    override suspend fun exists(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val cleanRel = relativePath.trim('/')
        if (cleanRel.isEmpty()) return@withContext true
        val smbPath = toSmbPath(cleanRel)
        runCatching {
            withShare { s -> s.fileExists(smbPath) || s.folderExists(smbPath) }
        }.getOrDefault(false)
    }

    override suspend fun openInputStream(relativePath: String): InputStream =
        withContext(Dispatchers.IO) {
            val smbPath = toSmbPath(relativePath)
            val smbFile = withShare { s ->
                s.openFile(
                    smbPath,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null
                )
            }
            val closed = AtomicBoolean(false)
            object : FilterInputStream(smbFile.inputStream) {
                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    try {
                        super.close()
                    } finally {
                        try { smbFile.close() } catch (_: Throwable) {}
                    }
                }
            }
        }

    override suspend fun openOutputStream(relativePath: String): OutputStream =
        withContext(Dispatchers.IO) {
            val smbPath = toSmbPath(relativePath)
            val smbFile = withShare { s ->
                s.openFile(
                    smbPath,
                    EnumSet.of(AccessMask.GENERIC_WRITE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
                )
            }
            val closed = AtomicBoolean(false)
            object : FilterOutputStream(smbFile.outputStream) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }

                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    try {
                        super.close()
                    } finally {
                        try { smbFile.close() } catch (_: Throwable) {}
                    }
                }
            }
        }

    override suspend fun createFile(relativePath: String) {
        openOutputStream(relativePath).use { }
    }

    override suspend fun createDirectory(relativePath: String) = withShare { s ->
        val smbPath = toSmbPath(relativePath)
        if (!s.folderExists(smbPath)) {
            s.mkdir(smbPath)
        }
    }

    override suspend fun delete(relativePath: String) = withShare { s ->
        val smbPath = toSmbPath(relativePath)
        if (s.folderExists(smbPath)) {
            s.rmdir(smbPath, true)
        } else {
            s.rm(smbPath)
        }
    }

    override suspend fun rename(oldRelativePath: String, newRelativePath: String): Boolean =
        withShare { s ->
            val oldSmb = toSmbPath(oldRelativePath)
            val newSmb = toSmbPath(newRelativePath)
            runCatching {
                s.open(
                    oldSmb,
                    EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_WRITE),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null
                ).use { entry ->
                    entry.rename(newSmb, true)
                }
                true
            }.getOrDefault(false)
        }

    override suspend fun diskUsage(relativePath: String): DiskUsage? = withContext(Dispatchers.IO) {
        runCatching {
            withShare { s ->
                val info = s.shareInformation
                val total = info.totalSpace
                val free = info.callerFreeSpace
                if (total > 0L) {
                    DiskUsage(usedBytes = (total - free).coerceAtLeast(0L), totalBytes = total)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    override fun close() {
        closeInternal()
    }

    private fun closeInternal() {
        try { share?.close() } catch (_: Throwable) {}
        try { session?.close() } catch (_: Throwable) {}
        try { connection?.close() } catch (_: Throwable) {}
        try { client?.close() } catch (_: Throwable) {}
        share = null
        session = null
        connection = null
        client = null
    }
}