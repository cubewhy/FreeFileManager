package dev.cubewhy.freefilemanager.backend

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.File
import kotlin.system.exitProcess

class ShizukuFsUserService : IShizukuFsService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun listEntries(path: String): Array<String> {
        val dir = File(path)
        val files = dir.listFiles() ?: return emptyArray()
        return files.map { formatEntryLine(it) }.toTypedArray()
    }

    override fun exists(path: String): Boolean = PosixFsOps.existsIncludingBrokenSymlink(path)

    override fun createFile(path: String): Boolean {
        if (PosixFsOps.existsIncludingBrokenSymlink(path)) return false
        val file = File(path)
        file.parentFile?.mkdirs()
        return file.createNewFile()
    }

    override fun createDirectory(path: String): Boolean {
        val dir = File(path)
        if (PosixFsOps.existsIncludingBrokenSymlink(path)) return dir.isDirectory
        return dir.mkdirs()
    }

    override fun deleteRecursive(path: String): Boolean =
        PosixFsOps.deleteRecursivelyNoFollow(File(path))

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
        if (!PosixFsOps.existsIncludingBrokenSymlink(path)) return null
        return formatEntryLine(File(path))
    }

    override fun chmod(path: String, mode: Int, recursive: Boolean): String? {
        return runCatching {
            val masked = mode and 0xFFF
            val target = File(path)
            if (recursive && target.isDirectory) {
                PosixFsOps.chmodRecursiveNoFollow(target, masked)
            } else {
                Os.chmod(path, masked)
            }
            null
        }.getOrElse { it.message ?: it.javaClass.simpleName }
    }

    private fun formatEntryLine(file: File): String {
        val lstat = runCatching { Os.lstat(file.absolutePath) }.getOrNull()
        val isSymlink = lstat != null && OsConstants.S_ISLNK(lstat.st_mode)
        val symlinkTarget = if (isSymlink) {
            runCatching { Os.readlink(file.absolutePath) }.getOrNull().orEmpty()
        } else {
            ""
        }
        val targetStat = if (isSymlink) {
            runCatching { Os.stat(file.absolutePath) }.getOrNull()
        } else {
            null
        }
        val isBroken = isSymlink && targetStat == null

        val (perms, octal) = if (lstat != null) {
            PosixModeFormatter.format(lstat.st_mode)
        } else {
            (if (file.isDirectory) "drwxr-xr-x" else "-rw-r--r--") to "----"
        }
        val owner = if (lstat != null) "${lstat.st_uid}:${lstat.st_gid}" else ""
        val isDir = when {
            isSymlink -> targetStat != null && OsConstants.S_ISDIR(targetStat.st_mode)
            lstat != null -> OsConstants.S_ISDIR(lstat.st_mode)
            else -> file.isDirectory
        }
        val isDirFlag = if (isDir) "1" else "0"
        val isBrokenFlag = if (isBroken) "1" else "0"
        val size = when {
            isDir -> 0L
            isSymlink && targetStat != null -> targetStat.st_size
            lstat != null -> lstat.st_size
            else -> file.length()
        }
        val lastModified = if (lstat != null) lstat.st_mtime * 1000L else file.lastModified()
        return listOf(
            perms,
            octal,
            owner,
            size.toString(),
            lastModified.toString(),
            isDirFlag,
            isBrokenFlag,
            file.absolutePath,
            symlinkTarget
        ).joinToString(ENTRY_FIELD_SEP)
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

    override fun installApkFromFd(
        pfd: ParcelFileDescriptor,
        size: Long,
        args: Array<String>
    ): String {
        val cmd = buildList {
            add("cmd")
            add("package")
            add("install")
            addAll(args)
            add("-S")
            add(size.toString())
        }
        return runCatching {
            val process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                process.outputStream.use { out ->
                    input.copyTo(out, 64 * 1024)
                    out.flush()
                }
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val exitCode = process.waitFor()
            "$exitCode\n$output"
        }.getOrElse { err ->
            try { pfd.close() } catch (_: Throwable) {}
            "-1\n${err.message ?: "Shizuku install failed"}"
        }
    }

    override fun uninstallPackage(packageName: String): String {
        return runCatching {
            val process = ProcessBuilder("cmd", "package", "uninstall", packageName)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val exitCode = process.waitFor()
            "$exitCode\n$output"
        }.getOrElse { err ->
            "-1\n${err.message ?: "Shizuku uninstall failed"}"
        }
    }

    override fun readLink(path: String): String? {
        return try {
            val lstat = Os.lstat(path)
            if (android.system.OsConstants.S_ISLNK(lstat.st_mode)) {
                Os.readlink(path)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    override fun createSymlink(targetPath: String, linkPath: String): String {
        return try {
            Os.symlink(targetPath, linkPath)
            ""
        } catch (e: android.system.ErrnoException) {
            Os.strerror(e.errno) ?: (e.message ?: "errno=${e.errno}")
        } catch (t: Throwable) {
            t.message ?: "Failed to create symlink"
        }
    }

    override fun installApksFromFds(
        pfds: Array<ParcelFileDescriptor>,
        sizes: LongArray,
        args: Array<String>
    ): String {
        if (pfds.isEmpty() || pfds.size != sizes.size) {
            pfds.forEach { try { it.close() } catch (_: Throwable) {} }
            return "-1\nInvalid APK file descriptors"
        }

        var sessionId: String? = null
        try {
            val totalSize = sizes.sum()
            val createCmd = buildList {
                add("cmd")
                add("package")
                add("install-create")
                addAll(args)
                add("-S")
                add(totalSize.toString())
            }
            val createProcess = ProcessBuilder(createCmd)
                .redirectErrorStream(true)
                .start()
            val createOut = createProcess.inputStream.bufferedReader().use { it.readText() }.trim()
            val createExit = createProcess.waitFor()
            sessionId = SESSION_ID_REGEX.find(createOut)?.groupValues?.get(1)
            if (createExit != 0 || sessionId == null) {
                return "$createExit\n${createOut.ifEmpty { "install-create failed" }}"
            }

            for (i in pfds.indices) {
                val splitName = if (i == 0) "base.apk" else "split_$i.apk"
                val writeProcess = ProcessBuilder(
                    "cmd", "package", "install-write",
                    "-S", sizes[i].toString(),
                    sessionId,
                    splitName,
                    "-"
                ).redirectErrorStream(true).start()

                ParcelFileDescriptor.AutoCloseInputStream(pfds[i]).use { input ->
                    writeProcess.outputStream.use { out ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                    }
                }
                val writeOut = writeProcess.inputStream.bufferedReader().use { it.readText() }.trim()
                val writeExit = writeProcess.waitFor()
                if (writeExit != 0 || !writeOut.contains("Success", ignoreCase = true)) {
                    abandonInstallSession(sessionId)
                    return "$writeExit\n${writeOut.ifEmpty { "install-write failed for $splitName" }}"
                }
            }

            val commitProcess = ProcessBuilder("cmd", "package", "install-commit", sessionId)
                .redirectErrorStream(true)
                .start()
            val commitOut = commitProcess.inputStream.bufferedReader().use { it.readText() }.trim()
            val commitExit = commitProcess.waitFor()
            return "$commitExit\n$commitOut"
        } catch (err: Throwable) {
            sessionId?.let { abandonInstallSession(it) }
            return "-1\n${err.message ?: "Shizuku split install failed"}"
        } finally {
            pfds.forEach { try { it.close() } catch (_: Throwable) {} }
        }
    }

    private fun abandonInstallSession(sessionId: String) {
        try {
            val process = ProcessBuilder("cmd", "package", "install-abandon", sessionId)
                .redirectErrorStream(true)
                .start()
            process.inputStream.bufferedReader().forEachLine {}
            process.waitFor()
        } catch (_: Throwable) {}
    }

    companion object {
        const val ENTRY_FIELD_SEP = "\u0000"
        private val SESSION_ID_REGEX = Regex("""\[(\d+)]""")
    }
}