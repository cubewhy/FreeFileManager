package dev.cubewhy.freefilemanager.vfs.remote

import dev.cubewhy.freefilemanager.vfs.remote.protocols.FtpOptions
import dev.cubewhy.freefilemanager.vfs.remote.protocols.FtpsOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

class FtpRemoteClient private constructor(
    private val displayName: String,
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
    private val anonymous: Boolean,
    private val passiveMode: Boolean,
    private val encoding: String,
    private val basePath: String,
    private val useTls: Boolean,
    private val implicitTls: Boolean,
    private val trustSelfSignedCert: Boolean
) : RemoteClient {

    private val mutex = Mutex()
    private var controlClient: FTPClient? = null
    private var supportsMlsd: Boolean? = null

    companion object {
        fun forFtp(displayName: String, o: FtpOptions) = FtpRemoteClient(
            displayName, o.host, o.port, o.username, o.password,
            o.anonymous, o.passiveMode, o.encoding, o.basePath,
            useTls = false, implicitTls = false, trustSelfSignedCert = false
        )
        fun forFtps(displayName: String, o: FtpsOptions) = FtpRemoteClient(
            displayName, o.host, o.port, o.username, o.password,
            o.anonymous, o.passiveMode, o.encoding, o.basePath,
            useTls = true, implicitTls = o.implicitTls, trustSelfSignedCert = o.trustSelfSignedCert
        )
    }

    private fun createAndConnectClient(): FTPClient {
        val client = if (useTls) {
            FTPSClient("TLS", implicitTls).apply {
                if (trustSelfSignedCert) {
                    trustManager = TlsTrustHelper.trustAllManager
                    hostnameVerifier = TlsTrustHelper.trustAllHostnameVerifier
                }
            }
        } else {
            FTPClient()
        }

        try {
            client.controlEncoding = encoding.ifBlank { "UTF-8" }
            client.connectTimeout = 15_000
            client.defaultTimeout = 30_000
            client.connect(host, port)
            client.soTimeout = 30_000

            if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                throw IOException("FTP connect failed: ${client.replyString?.trim()}")
            }

            if (client is FTPSClient) {
                client.execPBSZ(0)
                client.execPROT("P")
            }

            val user = if (anonymous) "anonymous" else username
            val pass = if (anonymous) "anonymous@ffm.local" else password
            if (!client.login(user, pass)) {
                throw IOException("FTP login failed: ${client.replyString?.trim()}")
            }

            try { client.sendCommand("OPTS UTF8 ON") } catch (_: Throwable) {}
            client.setFileType(FTP.BINARY_FILE_TYPE)
            if (passiveMode) {
                client.enterLocalPassiveMode()
            } else {
                client.enterLocalActiveMode()
            }
            return client
        } catch (t: Throwable) {
            safeDisconnect(client)
            throw t as? IOException ?: IOException(t.message ?: "FTP connection error", t)
        }
    }

    private fun ensureControlClient(): FTPClient {
        val existing = controlClient
        if (existing != null && existing.isConnected) {
            val alive = runCatching { existing.sendNoOp() }.getOrDefault(false)
            if (alive) return existing
            safeDisconnect(existing)
            controlClient = null
        }
        return createAndConnectClient().also {
            controlClient = it
            if (supportsMlsd == null) {
                supportsMlsd = runCatching { it.hasFeature("MLSD") }.getOrDefault(false)
            }
        }
    }

    private suspend fun <T> withControl(block: (FTPClient) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            var lastError: Throwable? = null
            repeat(2) { attempt ->
                try {
                    val client = ensureControlClient()
                    return@withLock block(client)
                } catch (e: IOException) {
                    lastError = e
                    safeDisconnect(controlClient)
                    controlClient = null
                    if (attempt == 1) throw e
                }
            }
            throw lastError ?: IOException("FTP operation failed")
        }
    }

    override suspend fun testConnection() {
        withControl { client ->
            val rootPath = combineRemotePath(basePath, "")
            if (!client.changeWorkingDirectory(rootPath)) {
                throw IOException("Cannot access directory '$rootPath': ${client.replyString?.trim()}")
            }
        }
    }

    override suspend fun list(relativePath: String): List<RemoteEntry> = withControl { client ->
        val fullPath = combineRemotePath(basePath, relativePath)
        val files = listRaw(client, fullPath)
        files.mapNotNull { file ->
            val name = file.name?.trim()
            if (name.isNullOrEmpty() || name == "." || name == "..") return@mapNotNull null
            file.toRemoteEntry(name)
        }
    }

    private fun listRaw(client: FTPClient, fullPath: String): Array<FTPFile> {
        if (supportsMlsd == true) {
            val mlsd = runCatching { client.mlistDir(fullPath) }.getOrNull()
            if (mlsd != null && FTPReply.isPositiveCompletion(client.replyCode)) {
                return mlsd
            }
        }
        val listed = client.listFiles(fullPath)
        if (!FTPReply.isPositiveCompletion(client.replyCode)) {
            throw IOException("Failed to list '$fullPath': ${client.replyString?.trim()}")
        }
        return listed ?: emptyArray()
    }

    override suspend fun stat(relativePath: String): RemoteEntry? = withControl { client ->
        val cleanRel = relativePath.trim('/')
        val fullPath = combineRemotePath(basePath, cleanRel)
        if (cleanRel.isEmpty()) {
            return@withControl RemoteEntry(name = displayName, isDirectory = true)
        }

        if (supportsMlsd == true) {
            val mlst = runCatching { client.mlistFile(fullPath) }.getOrNull()
            if (mlst != null) {
                val entryName = cleanRel.substringAfterLast('/')
                return@withControl mlst.toRemoteEntry(entryName)
            }
        }

        val parentRel = cleanRel.substringBeforeLast('/', "")
        val targetName = cleanRel.substringAfterLast('/')
        val parentPath = combineRemotePath(basePath, parentRel)
        val siblings = runCatching { listRaw(client, parentPath) }.getOrNull()
        siblings?.firstOrNull { it.name == targetName }?.toRemoteEntry(targetName)
    }

    override suspend fun exists(relativePath: String): Boolean = stat(relativePath) != null

    override suspend fun openInputStream(relativePath: String): InputStream =
        withContext(Dispatchers.IO) {
            val fullPath = combineRemotePath(basePath, relativePath)
            val dataClient = createAndConnectClient()
            val rawStream = dataClient.retrieveFileStream(fullPath)
            if (rawStream == null) {
                val reply = dataClient.replyString?.trim()
                safeDisconnect(dataClient)
                throw IOException("Failed to read '$fullPath': $reply")
            }
            val closed = AtomicBoolean(false)
            object : FilterInputStream(rawStream) {
                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    try {
                        super.close()
                    } finally {
                        try { dataClient.completePendingCommand() } catch (_: Throwable) {}
                        safeDisconnect(dataClient)
                    }
                }
            }
        }

    override suspend fun openOutputStream(relativePath: String): OutputStream =
        withContext(Dispatchers.IO) {
            val fullPath = combineRemotePath(basePath, relativePath)
            val dataClient = createAndConnectClient()
            val rawStream = dataClient.storeFileStream(fullPath)
            if (rawStream == null) {
                val reply = dataClient.replyString?.trim()
                safeDisconnect(dataClient)
                throw IOException("Failed to write '$fullPath': $reply")
            }
            val closed = AtomicBoolean(false)
            object : FilterOutputStream(rawStream) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    out.write(b, off, len)
                }

                override fun close() {
                    if (!closed.compareAndSet(false, true)) return
                    var closeError: Throwable? = null
                    try {
                        super.close()
                    } catch (t: Throwable) {
                        closeError = t
                    }
                    try {
                        val ok = dataClient.completePendingCommand()
                        if (!ok && closeError == null) {
                            closeError = IOException(
                                "FTP upload did not complete: ${dataClient.replyString?.trim()}"
                            )
                        }
                    } finally {
                        safeDisconnect(dataClient)
                    }
                    if (closeError != null) throw closeError
                }
            }
        }

    override suspend fun createFile(relativePath: String) {
        openOutputStream(relativePath).use { }
    }

    override suspend fun createDirectory(relativePath: String) = withControl { client ->
        val fullPath = combineRemotePath(basePath, relativePath)
        if (!client.makeDirectory(fullPath)) {
            if (!client.changeWorkingDirectory(fullPath)) {
                throw IOException("Failed to create directory '$fullPath': ${client.replyString?.trim()}")
            }
        }
    }

    override suspend fun delete(relativePath: String) = withControl { client ->
        val fullPath = combineRemotePath(basePath, relativePath)
        deleteRecursive(client, fullPath)
    }

    private fun deleteRecursive(client: FTPClient, fullPath: String) {
        if (client.deleteFile(fullPath)) return
        val children = runCatching { listRaw(client, fullPath) }.getOrDefault(emptyArray())
        for (child in children) {
            val name = child.name?.trim()
            if (name.isNullOrEmpty() || name == "." || name == "..") continue
            val childPath = if (fullPath == "/") "/$name" else "$fullPath/$name"
            if (child.isDirectory && !child.isSymbolicLink) {
                deleteRecursive(client, childPath)
            } else {
                if (!client.deleteFile(childPath)) {
                    throw IOException("Failed to delete '$childPath': ${client.replyString?.trim()}")
                }
            }
        }
        if (!client.removeDirectory(fullPath)) {
            throw IOException("Failed to remove directory '$fullPath': ${client.replyString?.trim()}")
        }
    }

    override suspend fun rename(oldRelativePath: String, newRelativePath: String): Boolean =
        withControl { client ->
            val oldFull = combineRemotePath(basePath, oldRelativePath)
            val newFull = combineRemotePath(basePath, newRelativePath)
            client.rename(oldFull, newFull)
        }

    override suspend fun copyServerSide(
        sourceRelativePath: String,
        destinationRelativePath: String,
        recursive: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        if (recursive) return@withContext false
        runCatching {
            withControl { client ->
                val srcFull = combineRemotePath(basePath, sourceRelativePath)
                val dstFull = combineRemotePath(basePath, destinationRelativePath)
                client.sendCommand("SITE CPFR", srcFull)
                if (!FTPReply.isPositiveIntermediate(client.replyCode)) {
                    false
                } else {
                    client.sendCommand("SITE CPTO", dstFull)
                    FTPReply.isPositiveCompletion(client.replyCode)
                }
            }
        }.getOrDefault(false)
    }

    override fun close() {
        safeDisconnect(controlClient)
        controlClient = null
    }

    private fun safeDisconnect(client: FTPClient?) {
        if (client == null) return
        try { if (client.isConnected) client.logout() } catch (_: Throwable) {}
        try { if (client.isConnected) client.disconnect() } catch (_: Throwable) {}
    }

    private fun FTPFile.toRemoteEntry(resolvedName: String): RemoteEntry {
        val isDir = isDirectory
        val isLink = isSymbolicLink
        return RemoteEntry(
            name = resolvedName,
            isDirectory = isDir,
            size = if (isDir) 0L else size.coerceAtLeast(0L),
            lastModified = timestamp?.timeInMillis ?: 0L,
            owner = listOfNotNull(user?.takeIf { it.isNotBlank() }, group?.takeIf { it.isNotBlank() })
                .joinToString(":"),
            symlinkTarget = if (isLink) link else null
        )
    }
}