package dev.cubewhy.freefilemanager.backend

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.time.Duration.Companion.milliseconds

class ShizukuFsBackend(private val context: Context) : FsBackend {
    override val mode: BackendMode = BackendMode.SHIZUKU

    private val bindMutex = Mutex()
    @Volatile
    private var service: IShizukuFsService? = null

    private fun userServiceArgs(): Shizuku.UserServiceArgs {
        return Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuFsUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_fs")
            .debuggable(false)
            .version(1)
    }

    fun isBinderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean = runCatching {
        isBinderAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    override suspend fun requestPermission(): Boolean {
        if (hasPermission()) return true
        if (!isBinderAlive()) return false
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val requestCode = 1001
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(code: Int, grantResult: Int) {
                    if (code == requestCode) {
                        Shizuku.removeRequestPermissionResultListener(this)
                        if (cont.isActive) {
                            cont.resume(grantResult == PackageManager.PERMISSION_GRANTED) { cause, _, _ -> }
                        }
                    }
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
            cont.invokeOnCancellation {
                Shizuku.removeRequestPermissionResultListener(listener)
            }
            Shizuku.requestPermission(requestCode)
        }
    }

    override suspend fun isAvailable(): Boolean = hasPermission()

    private suspend fun requireService(): IShizukuFsService = bindMutex.withLock {
        val existing = service
        if (existing != null && existing.asBinder().isBinderAlive) {
            return existing
        }
        if (!hasPermission()) {
            throw IOException("Shizuku is not running or permission not granted")
        }
        val deferred = CompletableDeferred<IShizukuFsService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null && binder.pingBinder()) {
                    val iface = IShizukuFsService.Stub.asInterface(binder)
                    service = iface
                    deferred.complete(iface)
                } else {
                    deferred.completeExceptionally(IOException("Invalid Shizuku binder"))
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        Shizuku.bindUserService(userServiceArgs(), connection)
        withTimeout(5000L.milliseconds) { deferred.await() }
    }

    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val svc = requireService()
        svc.listEntries(path).mapNotNull { line ->
            val parts = line.split('|', limit = 7)
            if (parts.size < 7) return@mapNotNull null
            val fullPath = parts[6]
            FsEntry(
                path = fullPath,
                name = fullPath.substringAfterLast('/'),
                isDirectory = parts[5] == "1",
                size = parts[3].toLongOrNull() ?: 0L,
                lastModified = parts[4].toLongOrNull() ?: 0L,
                permissions = parts[0],
                octalMode = parts[1],
                owner = parts[2]
            )
        }
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        requireService().exists(path)
    }

    override suspend fun openInputStream(path: String): InputStream = withContext(Dispatchers.IO) {
        val pfd = requireService().openRead(path)
        ParcelFileDescriptor.AutoCloseInputStream(pfd)
    }

    override suspend fun openOutputStream(path: String): OutputStream = withContext(Dispatchers.IO) {
        val pfd = requireService().openWrite(path)
        ParcelFileDescriptor.AutoCloseOutputStream(pfd)
    }

    override suspend fun createFile(path: String) = withContext(Dispatchers.IO) {
        if (!requireService().createFile(path)) {
            throw IOException("Shizuku createFile failed: $path")
        }
    }

    override suspend fun createDirectory(path: String) = withContext(Dispatchers.IO) {
        if (!requireService().createDirectory(path)) {
            throw IOException("Shizuku createDirectory failed: $path")
        }
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        if (!requireService().deleteRecursive(path)) {
            throw IOException("Shizuku delete failed: $path")
        }
    }

    override suspend fun move(srcPath: String, dstPath: String): Boolean =
        withContext(Dispatchers.IO) {
            requireService().rename(srcPath, dstPath)
        }

    override suspend fun stat(path: String): FsEntry? = withContext(Dispatchers.IO) {
        val line = requireService().statEntry(path) ?: return@withContext null
        parseLine(line)
    }

    override suspend fun chmod(path: String, mode: Int, recursive: Boolean) =
        withContext(Dispatchers.IO) {
            val error = requireService().chmod(path, mode and 0xFFF, recursive)
            if (error != null) {
                throw IOException(error)
            }
        }

    private fun parseLine(line: String): FsEntry? {
        val parts = line.split('|', limit = 7)
        if (parts.size < 7) return null
        val fullPath = parts[6]
        return FsEntry(
            path = fullPath,
            name = fullPath.substringAfterLast('/'),
            isDirectory = parts[5] == "1",
            size = parts[3].toLongOrNull() ?: 0L,
            lastModified = parts[4].toLongOrNull() ?: 0L,
            permissions = parts[0],
            octalMode = parts[1],
            owner = parts[2]
        )
    }

    override suspend fun diskUsage(path: String): dev.cubewhy.freefilemanager.vfs.DiskUsage? =
        withContext(Dispatchers.IO) {
            val pair = runCatching { requireService().statvfs(path) }.getOrNull() ?: return@withContext null
            if (pair.size < 2 || pair[0] <= 0L) return@withContext null
            dev.cubewhy.freefilemanager.vfs.DiskUsage(
                usedBytes = (pair[0] - pair[1]).coerceAtLeast(0L),
                totalBytes = pair[0]
            )
        }

    suspend fun installApk(
        pfd: ParcelFileDescriptor,
        size: Long,
        args: Array<String>
    ): String = withContext(Dispatchers.IO) {
        val service = requireService()
        service.installApkFromFd(pfd, size, args)
    }

    suspend fun uninstallPackage(packageName: String): String = withContext(Dispatchers.IO) {
        val service = requireService()
        service.uninstallPackage(packageName)
    }

    override suspend fun readLink(path: String): String? = withContext(Dispatchers.IO) {
        requireService().readLink(path)?.takeIf { it.isNotEmpty() }
    }

    override suspend fun createSymlink(targetPath: String, linkPath: String) =
        withContext(Dispatchers.IO) {
            val error = requireService().createSymlink(targetPath, linkPath)
            if (error.isNotEmpty()) {
                throw IOException(error)
            }
        }
}