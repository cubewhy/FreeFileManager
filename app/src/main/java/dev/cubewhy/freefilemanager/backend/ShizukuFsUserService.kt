package dev.cubewhy.freefilemanager.backend

import android.os.ParcelFileDescriptor
import android.system.Os
import java.io.File
import kotlin.system.exitProcess

class ShizukuFsUserService : IShizukuFsService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun listEntries(path: String): Array<String> {
        val dir = File(path)
        val files = dir.listFiles() ?: return emptyArray()
        return files.map { file ->
            val stat = runCatching { Os.lstat(file.absolutePath) }.getOrNull()
            val (perms, octal) = if (stat != null) {
                PosixModeFormatter.format(stat.st_mode)
            } else {
                (if (file.isDirectory) "drwxr-xr-x" else "-rw-r--r--") to "----"
            }
            val owner = if (stat != null) "${stat.st_uid}:${stat.st_gid}" else ""
            val isDirFlag = if (file.isDirectory) "1" else "0"
            val size = if (file.isDirectory) 0L else file.length()
            "$perms|$octal|$owner|$size|${file.lastModified()}|$isDirFlag|${file.absolutePath}"
        }.toTypedArray()
    }

    override fun exists(path: String): Boolean = File(path).exists()

    override fun createFile(path: String): Boolean {
        val file = File(path)
        if (file.exists()) return false
        file.parentFile?.mkdirs()
        return file.createNewFile()
    }

    override fun createDirectory(path: String): Boolean {
        val dir = File(path)
        if (dir.exists()) return dir.isDirectory
        return dir.mkdirs()
    }

    override fun deleteRecursive(path: String): Boolean = File(path).deleteRecursively()

    override fun rename(srcPath: String, dstPath: String): Boolean =
        File(srcPath).renameTo(File(dstPath))

    override fun openRead(path: String): ParcelFileDescriptor {
        return ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun openWrite(path: String): ParcelFileDescriptor {
        val file = File(path)
        file.parentFile?.mkdirs()
        return ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE or
                    ParcelFileDescriptor.MODE_WRITE_ONLY
        )
    }

    override fun statEntry(path: String): String? {
        val file = File(path)
        if (!file.exists()) return null
        return formatEntryLine(file)
    }

    override fun chmod(path: String, mode: Int, recursive: Boolean): String? {
        return runCatching {
            val target = File(path)
            if (recursive && target.isDirectory) {
                target.walkTopDown().forEach { entry ->
                    Os.chmod(entry.absolutePath, mode and 0xFFF)
                }
            } else {
                Os.chmod(path, mode and 0xFFF)
            }
            null
        }.getOrElse { it.message ?: it.javaClass.simpleName }
    }

    private fun formatEntryLine(file: File): String {
        val stat = runCatching { Os.lstat(file.absolutePath) }.getOrNull()
        val (perms, octal) = if (stat != null) {
            PosixModeFormatter.format(stat.st_mode)
        } else {
            (if (file.isDirectory) "drwxr-xr-x" else "-rw-r--r--") to "----"
        }
        val owner = if (stat != null) "${stat.st_uid}:${stat.st_gid}" else ""
        val isDirFlag = if (file.isDirectory) "1" else "0"
        val size = if (file.isDirectory) 0L else file.length()
        return "$perms|$octal|$owner|$size|${file.lastModified()}|$isDirFlag|${file.absolutePath}"
    }

    override fun statvfs(path: String): LongArray? {
        return runCatching {
            val statFs = android.os.StatFs(path)
            if (statFs.totalBytes > 0L) {
                return@runCatching longArrayOf(statFs.totalBytes, statFs.availableBytes)
            }
            val st = Os.statvfs(path)
            val blockSize = if (st.f_frsize > 0L) st.f_frsize else st.f_bsize
            longArrayOf(st.f_blocks * blockSize, st.f_bavail * blockSize)
        }.getOrNull()
    }
}