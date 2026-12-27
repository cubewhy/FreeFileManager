package dev.cubewhy.freefilemanager.backend

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import com.topjohnwu.superuser.nio.FileSystemManager
import dev.cubewhy.freefilemanager.search.NameMatchMode
import dev.cubewhy.freefilemanager.search.SearchHit
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

class RootFsBackend(
    context: Context,
    private val customSuPathProvider: () -> String = { "" }
) : FsBackend {
    override val mode: BackendMode = BackendMode.ROOT

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bindMutex = Mutex()

    @Volatile
    private var session: RootSession? = null

    private data class RootSession(
        val binder: IBinder,
        val service: IRootFsService,
        val fs: FileSystemManager,
        val connection: ServiceConnection
    )

    private sealed interface SearchEvent {
        data class Hit(val hit: SearchHit) : SearchEvent
        data class Progress(val scanned: Int) : SearchEvent
        data class Done(val scanned: Int, val error: String?) : SearchEvent
    }

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (session?.binder?.isBinderAlive == true) return@withContext true
        evictNonRootShell()
        if (Shell.getCachedShell()?.isRoot == true) return@withContext true
        hasSuBinary() || canProbeSu()
    }

    private fun canProbeSu(): Boolean = runCatching {
        val suCmd = customSuPathProvider().ifBlank { "su" }
        val process = ProcessBuilder(suCmd, "-v")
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
            try { process.destroy() } catch (_: Throwable) {}
        }
    }.getOrDefault(false)

    override suspend fun requestPermission(): Boolean = withContext(Dispatchers.IO) {
        ensureShellConfigured()
        evictNonRootShell()
        val shell = Shell.getShell()
        if (!shell.isRoot) {
            try { shell.close() } catch (_: Throwable) {}
            return@withContext false
        }
        runCatching { requireSession() }.isSuccess
    }

    private fun requireRootShell(): Shell {
        ensureShellConfigured()
        evictNonRootShell()
        val shell = Shell.getShell()
        if (!shell.isRoot) {
            try { shell.close() } catch (_: Throwable) {}
            throw IOException("Root access not available or not granted")
        }
        return shell
    }

    private fun evictNonRootShell() {
        Shell.getCachedShell()?.let { cached ->
            if (!cached.isRoot) {
                try { cached.close() } catch (_: Throwable) {}
            }
        }
    }

    private suspend fun requireSession(): RootSession {
        session?.let { existing ->
            if (existing.binder.isBinderAlive) return existing
        }
        return bindMutex.withLock {
            session?.let { existing ->
                if (existing.binder.isBinderAlive) return@withLock existing
            }
            requireRootShell()
            val bound = bindRootService()
            session = bound
            bound
        }
    }

    private suspend fun bindRootService(): RootSession {
        val binderDeferred = CompletableDeferred<IBinder>()
        val intent = Intent(appContext, RootFileSystemService::class.java)
        lateinit var conn: ServiceConnection
        conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) {
                    binderDeferred.completeExceptionally(IOException("RootService returned null binder"))
                } else {
                    binderDeferred.complete(service)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (session?.connection === conn) {
                    session = null
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                if (session?.connection === conn) {
                    session = null
                }
            }

            override fun onNullBinding(name: ComponentName?) {
                binderDeferred.completeExceptionally(IOException("RootService null binding"))
            }
        }

        withContext(Dispatchers.Main.immediate) {
            RootService.bind(intent, conn)
        }

        return try {
            val rawBinder = withTimeout(BIND_TIMEOUT_MS.milliseconds) { binderDeferred.await() }
            val service = IRootFsService.Stub.asInterface(rawBinder)
            val fsManager = FileSystemManager.getRemote(service.fileSystemService)
            RootSession(rawBinder, service, fsManager, conn)
        } catch (t: Throwable) {
            mainHandler.post { try { RootService.unbind(conn) } catch (_: Throwable) {} }
            throw t as? IOException ?: IOException("Failed to bind RootFileSystemService", t)
        }
    }

    private fun invalidateSession(target: RootSession) {
        if (session === target) {
            session = null
        }
        mainHandler.post { try { RootService.unbind(target.connection) } catch (_: Throwable) {} }
    }

    private suspend inline fun <T> withSession(block: (RootSession) -> T): T {
        val current = requireSession()
        return try {
            block(current)
        } catch (e: DeadObjectException) {
            invalidateSession(current)
            throw IOException("Root service disconnected", e)
        } catch (e: RemoteException) {
            if (!current.binder.isBinderAlive) {
                invalidateSession(current)
            }
            throw IOException("Root IPC failed: ${e.message}", e)
        }
    }

    override fun close() {
        val current = session
        session = null
        if (current != null) {
            mainHandler.post { try { RootService.unbind(current.connection) } catch (_: Throwable) {} }
        }
        try { Shell.getCachedShell()?.close() } catch (_: Throwable) {}
    }

    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        withSession { s ->
            val pfd = s.service.list(path)
                ?: throw IOException("Cannot list directory: $path")
            DataInputStream(
                BufferedInputStream(ParcelFileDescriptor.AutoCloseInputStream(pfd))
            ).use { input ->
                val status = input.readByte().toInt()
                if (status != 0) {
                    val err = input.readUTF()
                    throw IOException(err.ifEmpty { "Cannot list directory: $path" })
                }
                val count = input.readInt()
                val entries = ArrayList<FsEntry>(count)
                for (i in 0 until count) {
                    val present = input.readByte().toInt()
                    if (present == 1) {
                        val entryPath = input.readUTF()
                        val name = input.readUTF()
                        val isDirectory = input.readBoolean()
                        val size = input.readLong()
                        val lastModified = input.readLong()
                        val permissions = input.readUTF()
                        val octalMode = input.readUTF()
                        val owner = input.readUTF()
                        val symlinkTarget = if (input.readBoolean()) input.readUTF() else null
                        val isBrokenSymlink = input.readBoolean()
                        entries.add(
                            FsEntry(
                                path = entryPath,
                                name = name,
                                isDirectory = isDirectory,
                                size = size,
                                lastModified = lastModified,
                                permissions = permissions,
                                octalMode = octalMode,
                                owner = owner,
                                symlinkTarget = symlinkTarget,
                                isBrokenSymlink = isBrokenSymlink
                            )
                        )
                    }
                }
                entries
            }
        }
    }

    override suspend fun stat(path: String): FsEntry? = withContext(Dispatchers.IO) {
        withSession { s ->
            val bundle = s.service.stat(path) ?: return@withSession null
            FsEntry(
                path = bundle.getString("path") ?: return@withSession null,
                name = bundle.getString("name") ?: return@withSession null,
                isDirectory = bundle.getBoolean("isDirectory"),
                size = bundle.getLong("size"),
                lastModified = bundle.getLong("lastModified"),
                permissions = bundle.getString("permissions").orEmpty(),
                octalMode = bundle.getString("octalMode").orEmpty(),
                owner = bundle.getString("owner").orEmpty(),
                symlinkTarget = bundle.getString("symlinkTarget"),
                isBrokenSymlink = bundle.getBoolean("isBrokenSymlink")
            )
        }
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        withSession { s ->
            val file = s.fs.getFile(path)
            file.exists() || file.isSymlink
        }
    }

    override suspend fun openInputStream(path: String): InputStream = withContext(Dispatchers.IO) {
        withSession { s ->
            s.fs.getFile(path).newInputStream()
        }
    }

    override suspend fun openOutputStream(path: String): OutputStream = withContext(Dispatchers.IO) {
        withSession { s ->
            val file = s.fs.getFile(path)
            file.parentFile?.let { parent ->
                if (!parent.exists()) {
                    parent.mkdirs()
                }
            }
            file.newOutputStream()
        }
    }

    override suspend fun createFile(path: String) = withContext(Dispatchers.IO) {
        withSession { s ->
            val file = s.fs.getFile(path)
            if (file.exists() || file.isSymlink) {
                throw IOException("File already exists")
            }
            file.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs()) {
                    throw IOException("Root createFile failed: cannot create parent directory")
                }
            }
            if (!file.createNewFile()) {
                throw IOException("Root createFile failed")
            }
        }
    }

    override suspend fun createDirectory(path: String) = withContext(Dispatchers.IO) {
        withSession { s ->
            val file = s.fs.getFile(path)
            if (file.isDirectory) return@withSession
            if (file.exists() || file.isSymlink) {
                throw IOException("File already exists")
            }
            if (!file.mkdirs()) {
                throw IOException("Root createDirectory failed")
            }
        }
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        withSession { s ->
            val err = s.service.deletePath(path)
            if (err != null) throw IOException(err.ifEmpty { "Root delete failed" })
        }
    }

    override suspend fun move(srcPath: String, dstPath: String): Boolean =
        withContext(Dispatchers.IO) {
            withSession { s ->
                s.service.movePath(srcPath, dstPath) == null
            }
        }

    override suspend fun chmod(path: String, mode: Int, recursive: Boolean) =
        withContext(Dispatchers.IO) {
            withSession { s ->
                val err = s.service.chmod(path, mode and 0xFFF, recursive)
                if (err != null) throw IOException(err.ifEmpty { "Root chmod failed" })
            }
        }

    override suspend fun diskUsage(path: String): DiskUsage? = withContext(Dispatchers.IO) {
        LocalDiskUsageHelper.query(path)?.let { return@withContext it }
        withSession { s ->
            val usage = s.service.diskUsage(path)
            if (usage != null && usage.size >= 2 && usage[1] > 0L) {
                DiskUsage(usedBytes = usage[0], totalBytes = usage[1])
            } else {
                null
            }
        }
    }

    override suspend fun readLink(path: String): String? = withContext(Dispatchers.IO) {
        withSession { s -> s.service.readLink(path) }
    }

    override suspend fun createSymlink(targetPath: String, linkPath: String) =
        withContext(Dispatchers.IO) {
            withSession { s ->
                val err = s.service.createSymlink(targetPath, linkPath)
                if (err != null) throw IOException(err.ifEmpty { "Failed to create symlink" })
            }
        }

    override fun searchFastPath(request: SearchRequest): Flow<SearchProgressState> = channelFlow {
        val startTime = System.currentTimeMillis()
        val normalizedRoot = request.rootUri.path.trimEnd('/').ifEmpty { "/" }

        if (request.nameQuery.isNotEmpty() && request.nameMatchMode == NameMatchMode.REGEX) {
            val opts = if (request.nameMatchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(request.nameQuery, opts).let {}
        }
        if (request.contentQuery.isNotEmpty() && request.contentUseRegex) {
            val opts = if (request.contentMatchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
            Regex(request.contentQuery, opts).let {}
        }

        val current = requireSession()
        val eventChannel = Channel<SearchEvent>(capacity = 256)
        val callback = object : IRootSearchCallback.Stub() {
            override fun onHit(
                path: String,
                name: String,
                isDirectory: Boolean,
                size: Long,
                lastModified: Long,
                permissions: String,
                octalMode: String,
                owner: String,
                symlinkTarget: String?,
                isBrokenSymlink: Boolean,
                relativePath: String,
                matchLineNumber: Int,
                matchPreview: String?
            ) {
                val entry = FsEntry(
                    path = path,
                    name = name,
                    isDirectory = isDirectory,
                    size = size,
                    lastModified = lastModified,
                    permissions = permissions,
                    octalMode = octalMode,
                    owner = owner,
                    symlinkTarget = symlinkTarget,
                    isBrokenSymlink = isBrokenSymlink
                )
                val hit = SearchHit(
                    node = entry.toVfsNode(),
                    relativePath = relativePath,
                    matchLineNumber = matchLineNumber.takeIf { it > 0 },
                    matchPreview = matchPreview
                )
                eventChannel.trySendBlocking(SearchEvent.Hit(hit))
            }

            override fun onProgress(scannedCount: Int) {
                eventChannel.trySend(SearchEvent.Progress(scannedCount))
            }

            override fun onComplete(scannedCount: Int, errorMessage: String?) {
                eventChannel.trySendBlocking(SearchEvent.Done(scannedCount, errorMessage))
                eventChannel.close()
            }
        }

        val cancellation = try {
            current.service.startSearch(
                normalizedRoot,
                request.includeSubdirectories,
                request.includeHidden,
                request.nameQuery,
                request.nameMatchMode.name,
                request.nameMatchCase,
                request.contentQuery,
                request.contentUseRegex,
                request.contentMatchCase,
                callback
            )
        } catch (e: DeadObjectException) {
            invalidateSession(current)
            throw IOException("Root service disconnected", e)
        } catch (e: RemoteException) {
            throw IOException("Root search failed: ${e.message}", e)
        }

        val hits = ArrayList<SearchHit>()
        var scanned = 0
        var lastEmit = 0L
        var finishedNormally = false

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

        try {
            for (event in eventChannel) {
                currentCoroutineContext().ensureActive()
                when (event) {
                    is SearchEvent.Hit -> {
                        hits.add(event.hit)
                        maybeEmit()
                    }
                    is SearchEvent.Progress -> {
                        scanned = event.scanned
                        maybeEmit()
                    }
                    is SearchEvent.Done -> {
                        scanned = event.scanned
                        if (event.error != null) {
                            throw IOException(event.error)
                        }
                    }
                }
            }
            finishedNormally = true
            maybeEmit(force = true)
        } finally {
            eventChannel.close()
            if (!finishedNormally) {
                try { cancellation?.cancel() } catch (_: Throwable) {}
            }
        }
    }.flowOn(Dispatchers.IO)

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

    private fun hasSuBinary(): Boolean {
        val customPath = customSuPathProvider()
        if (customPath.isNotBlank()) {
            return File(customPath).exists()
        }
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

    private fun ensureShellConfigured() {
        ensureShellConfigured(customSuPathProvider())
    }

    companion object {
        private const val BIND_TIMEOUT_MS = 10_000L

        @Volatile
        private var configuredSuPath: String? = null

        fun ensureShellConfigured(customSuPath: String = "") {
            if (configuredSuPath == customSuPath) return
            configureShell(customSuPath)
        }

        fun configureShell(customSuPath: String) {
            synchronized(this) {
                val builder = Shell.Builder.create().setTimeout(10)
                if (customSuPath.isNotBlank()) {
                    builder.setCommands(customSuPath)
                } else {
                    builder.setFlags(Shell.FLAG_MOUNT_MASTER)
                }
                try { Shell.setDefaultBuilder(builder) } catch (_: Throwable) {}
                configuredSuPath = customSuPath
            }
        }
    }
}