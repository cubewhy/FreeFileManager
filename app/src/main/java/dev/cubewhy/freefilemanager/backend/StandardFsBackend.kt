package dev.cubewhy.freefilemanager.backend

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class StandardFsBackend : FsBackend {
    override val mode: BackendMode = BackendMode.NO_ROOT

    override suspend fun isAvailable(): Boolean = true

    override suspend fun requestPermission(): Boolean = true

    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val dir = File(path)
        val files = dir.listFiles() ?: throw IOException("Cannot list directory: $path")
        files.map { file -> statFile(file) }
    }

    override suspend fun listLight(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val files = File(path).listFiles() ?: return@withContext emptyList()
        files.map { file ->
            val isDir = file.isDirectory
            FsEntry(
                path = file.absolutePath,
                name = file.name,
                isDirectory = isDir,
                size = if (isDir) 0L else file.length(),
                lastModified = file.lastModified(),
                permissions = "",
                octalMode = "",
                owner = ""
            )
        }
    }

    override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        File(path).exists()
    }

    override suspend fun openInputStream(path: String): InputStream = withContext(Dispatchers.IO) {
        FileInputStream(File(path))
    }

    override suspend fun openOutputStream(path: String): OutputStream = withContext(Dispatchers.IO) {
        val file = File(path)
        file.parentFile?.mkdirs()
        FileOutputStream(file)
    }

    override suspend fun createFile(path: String) = withContext(Dispatchers.IO) {
        val file = File(path)
        if (file.exists()) {
            throw IOException("File already exists: $path")
        }
        file.parentFile?.mkdirs()
        if (!file.createNewFile()) {
            throw IOException("Failed to create file: $path")
        }
    }

    override suspend fun createDirectory(path: String) = withContext(Dispatchers.IO) {
        val dir = File(path)
        if (dir.exists()) {
            if (dir.isDirectory) return@withContext
            throw IOException("A file already exists at: $path")
        }
        if (!dir.mkdirs()) {
            throw IOException("Failed to create directory: $path")
        }
    }

    override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.deleteRecursively()) {
            throw IOException("Failed to delete: $path")
        }
    }

    override suspend fun move(srcPath: String, dstPath: String): Boolean =
        withContext(Dispatchers.IO) {
            File(srcPath).renameTo(File(dstPath))
        }

    private fun statFile(file: File): FsEntry {
        val stat = runCatching { Os.lstat(file.absolutePath) }.getOrNull()
        val (perms, octal) = if (stat != null) {
            PosixModeFormatter.format(stat.st_mode)
        } else {
            val fallback = buildString {
                append(if (file.isDirectory) 'd' else '-')
                append(if (file.canRead()) 'r' else '-')
                append(if (file.canWrite()) 'w' else '-')
                append(if (file.canExecute()) 'x' else '-')
                append("------")
            }
            fallback to "----"
        }
        val owner = if (stat != null) "${stat.st_uid}:${stat.st_gid}" else ""
        return FsEntry(
            path = file.absolutePath,
            name = file.name,
            isDirectory = file.isDirectory,
            size = if (file.isDirectory) 0L else file.length(),
            lastModified = file.lastModified(),
            permissions = perms,
            octalMode = octal,
            owner = owner
        )
    }

    override suspend fun stat(path: String): FsEntry? = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.exists()) return@withContext null
        statFile(file)
    }

    override suspend fun chmod(path: String, mode: Int, recursive: Boolean) =
        withContext(Dispatchers.IO) {
            val target = File(path)
            if (recursive && target.isDirectory) {
                target.walkTopDown().forEach { entry ->
                    Os.chmod(entry.absolutePath, mode and 0xFFF)
                }
            } else {
                Os.chmod(path, mode and 0xFFF)
            }
        }

    override suspend fun readLink(path: String): String? = withContext(Dispatchers.IO) {
        readLinkSync(path)
    }

    override suspend fun createSymlink(targetPath: String, linkPath: String) =
        withContext(Dispatchers.IO) {
            try {
                Os.symlink(targetPath, linkPath)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EPERM ||
                    e.errno == OsConstants.EOPNOTSUPP ||
                    e.errno == OsConstants.ENOSYS ||
                    e.errno == OsConstants.EROFS
                ) {
                    throw IOException(
                        "Filesystem does not support symlinks (${Os.strerror(e.errno)})",
                        e
                    )
                }
                throw IOException(e.message ?: "Failed to create symlink", e)
            }
        }

    private fun readLinkSync(path: String): String? {
        return runCatching {
            val lstat = Os.lstat(path)
            if (OsConstants.S_ISLNK(lstat.st_mode)) Os.readlink(path) else null
        }.getOrNull()
    }

    override suspend fun diskUsage(path: String): DiskUsage? = withContext(Dispatchers.IO) {
        LocalDiskUsageHelper.query(path)
    }
}