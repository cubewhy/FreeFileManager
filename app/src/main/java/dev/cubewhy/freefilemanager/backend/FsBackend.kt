package dev.cubewhy.freefilemanager.backend

import android.system.OsConstants
import java.io.InputStream
import java.io.OutputStream

enum class BackendMode {
    NO_ROOT,
    ROOT,
    SHIZUKU
}

data class FsEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val permissions: String,
    val octalMode: String,
    val owner: String,
    val symlinkTarget: String? = null,
    val isBrokenSymlink: Boolean = false
)

interface FsBackend {
    val mode: BackendMode
    suspend fun isAvailable(): Boolean
    suspend fun requestPermission(): Boolean
    suspend fun list(path: String): List<FsEntry>
    suspend fun listLight(path: String): List<FsEntry> = list(path)
    suspend fun stat(path: String): FsEntry?
    suspend fun exists(path: String): Boolean
    suspend fun openInputStream(path: String): InputStream
    suspend fun openOutputStream(path: String): OutputStream
    suspend fun createFile(path: String)
    suspend fun createDirectory(path: String)
    suspend fun delete(path: String)
    suspend fun move(srcPath: String, dstPath: String): Boolean
    suspend fun chmod(path: String, mode: Int, recursive: Boolean)
    suspend fun readLink(path: String): String? = null

    suspend fun createSymlink(targetPath: String, linkPath: String) {
        throw UnsupportedOperationException("Backend does not support creating symlinks")
    }
    suspend fun diskUsage(path: String): dev.cubewhy.freefilemanager.vfs.DiskUsage? = null

    fun searchFastPath(request: dev.cubewhy.freefilemanager.search.SearchRequest):
            kotlinx.coroutines.flow.Flow<dev.cubewhy.freefilemanager.search.SearchProgressState>? = null

    fun close() {}
}

object PosixModeFormatter {
    fun format(stMode: Int): Pair<String, String> {
        val typeChar = when {
            OsConstants.S_ISDIR(stMode) -> 'd'
            OsConstants.S_ISLNK(stMode) -> 'l'
            OsConstants.S_ISCHR(stMode) -> 'c'
            OsConstants.S_ISBLK(stMode) -> 'b'
            OsConstants.S_ISFIFO(stMode) -> 'p'
            OsConstants.S_ISSOCK(stMode) -> 's'
            else -> '-'
        }
        val chars = CharArray(10)
        chars[0] = typeChar
        chars[1] = if ((stMode and OsConstants.S_IRUSR) != 0) 'r' else '-'
        chars[2] = if ((stMode and OsConstants.S_IWUSR) != 0) 'w' else '-'
        chars[3] = when {
            (stMode and OsConstants.S_ISUID) != 0 && (stMode and OsConstants.S_IXUSR) != 0 -> 's'
            (stMode and OsConstants.S_ISUID) != 0 -> 'S'
            (stMode and OsConstants.S_IXUSR) != 0 -> 'x'
            else -> '-'
        }
        chars[4] = if ((stMode and OsConstants.S_IRGRP) != 0) 'r' else '-'
        chars[5] = if ((stMode and OsConstants.S_IWGRP) != 0) 'w' else '-'
        chars[6] = when {
            (stMode and OsConstants.S_ISGID) != 0 && (stMode and OsConstants.S_IXGRP) != 0 -> 's'
            (stMode and OsConstants.S_ISGID) != 0 -> 'S'
            (stMode and OsConstants.S_IXGRP) != 0 -> 'x'
            else -> '-'
        }
        chars[7] = if ((stMode and OsConstants.S_IROTH) != 0) 'r' else '-'
        chars[8] = if ((stMode and OsConstants.S_IWOTH) != 0) 'w' else '-'
        chars[9] = when {
            (stMode and OsConstants.S_ISVTX) != 0 && (stMode and OsConstants.S_IXOTH) != 0 -> 't'
            (stMode and OsConstants.S_ISVTX) != 0 -> 'T'
            (stMode and OsConstants.S_IXOTH) != 0 -> 'x'
            else -> '-'
        }
        val octal = "%04o".format(stMode and 0xFFF)
        return String(chars) to octal
    }
}

internal object PosixFsOps {
    fun existsIncludingBrokenSymlink(path: String): Boolean {
        return java.io.File(path).exists() || runCatching { android.system.Os.lstat(path) }.isSuccess
    }

    fun deleteRecursivelyNoFollow(file: java.io.File): Boolean {
        val lstat = runCatching { android.system.Os.lstat(file.absolutePath) }.getOrNull()
        if (lstat != null && OsConstants.S_ISLNK(lstat.st_mode)) {
            return runCatching {
                android.system.Os.remove(file.absolutePath)
                true
            }.getOrElse { file.delete() }
        }
        if (lstat != null && OsConstants.S_ISDIR(lstat.st_mode)) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) {
                    if (!deleteRecursivelyNoFollow(child)) return false
                }
            }
            return file.delete()
        }
        return file.delete()
    }

    fun chmodRecursiveNoFollow(file: java.io.File, maskedMode: Int) {
        val lstat = runCatching { android.system.Os.lstat(file.absolutePath) }.getOrNull() ?: return
        if (OsConstants.S_ISLNK(lstat.st_mode)) return
        android.system.Os.chmod(file.absolutePath, maskedMode)
        if (OsConstants.S_ISDIR(lstat.st_mode)) {
            file.listFiles()?.forEach { child ->
                chmodRecursiveNoFollow(child, maskedMode)
            }
        }
    }
}