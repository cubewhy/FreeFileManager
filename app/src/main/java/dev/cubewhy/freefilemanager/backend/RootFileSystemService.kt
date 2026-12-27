package dev.cubewhy.freefilemanager.backend

import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.topjohnwu.superuser.ipc.RootService
import com.topjohnwu.superuser.nio.FileSystemManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class RootFileSystemService : RootService() {
    private val ioExecutor = Executors.newCachedThreadPool()
    private val searchExecutor = Executors.newCachedThreadPool()

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        searchExecutor.shutdownNow()
        super.onDestroy()
    }

    private val binder = object : IRootFsService.Stub() {
        override fun getFileSystemService(): IBinder = FileSystemManager.getService()

        override fun list(path: String): ParcelFileDescriptor {
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            ioExecutor.execute {
                try {
                    DataOutputStream(
                        BufferedOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(writeEnd))
                    ).use { out ->
                        val normalized = path.trimEnd('/').ifEmpty { "/" }
                        val names = File(normalized).list()
                        if (names == null) {
                            out.writeByte(1)
                            out.writeUTF("Cannot list directory: $path")
                            return@use
                        }
                        out.writeByte(0)
                        out.writeInt(names.size)
                        for (name in names) {
                            val fullPath = if (normalized == "/") "/$name" else "$normalized/$name"
                            val entry = statInternal(fullPath, name)
                            if (entry != null) {
                                out.writeByte(1)
                                writeEntry(out, entry)
                            } else {
                                out.writeByte(0)
                            }
                        }
                    }
                } catch (_: Throwable) {
                    try { writeEnd.close() } catch (_: Throwable) {}
                }
            }
            return readEnd
        }

        override fun stat(path: String): Bundle? {
            val normalized = path.trimEnd('/').ifEmpty { "/" }
            val name = if (normalized == "/") "/" else normalized.substringAfterLast('/')
            val entry = statInternal(normalized, name) ?: return null
            return Bundle().apply {
                putString("path", entry.path)
                putString("name", entry.name)
                putBoolean("isDirectory", entry.isDirectory)
                putLong("size", entry.size)
                putLong("lastModified", entry.lastModified)
                putString("permissions", entry.permissions)
                putString("octalMode", entry.octalMode)
                putString("owner", entry.owner)
                putString("symlinkTarget", entry.symlinkTarget)
                putBoolean("isBrokenSymlink", entry.isBrokenSymlink)
            }
        }

        override fun readLink(path: String): String? =
            runCatching { Os.readlink(path) }.getOrNull()?.takeIf { it.isNotEmpty() }

        override fun createSymlink(targetPath: String, linkPath: String): String? =
            runOperation { Os.symlink(targetPath, linkPath) }

        override fun deletePath(path: String): String? =
            runOperation { deleteRecursively(path) }

        override fun movePath(srcPath: String, dstPath: String): String? =
            runOperation { moveInternal(srcPath, dstPath) }

        override fun chmod(path: String, mode: Int, recursive: Boolean): String? =
            runOperation { chmodInternal(path, mode and 0xFFF, recursive, isRoot = true) }

        override fun diskUsage(path: String): LongArray? = runCatching {
            val vfs = Os.statvfs(path)
            val blockSize = if (vfs.f_frsize > 0L) vfs.f_frsize else vfs.f_bsize
            if (vfs.f_blocks <= 0L || blockSize <= 0L) return@runCatching null
            val total = vfs.f_blocks * blockSize
            val used = ((vfs.f_blocks - vfs.f_bavail) * blockSize).coerceAtLeast(0L)
            longArrayOf(used, total)
        }.getOrNull()

        override fun startSearch(
            rootPath: String,
            includeSubdirectories: Boolean,
            includeHidden: Boolean,
            nameQuery: String,
            nameMatchMode: String,
            nameMatchCase: Boolean,
            contentQuery: String,
            contentUseRegex: Boolean,
            contentMatchCase: Boolean,
            callback: IRootSearchCallback
        ): IRootSearchCancellation {
            val cancelled = AtomicBoolean(false)
            searchExecutor.execute {
                runSearch(
                    rootPath = rootPath,
                    includeSubdirectories = includeSubdirectories,
                    includeHidden = includeHidden,
                    nameQuery = nameQuery,
                    nameMatchMode = nameMatchMode,
                    nameMatchCase = nameMatchCase,
                    contentQuery = contentQuery,
                    contentUseRegex = contentUseRegex,
                    contentMatchCase = contentMatchCase,
                    callback = callback,
                    cancelled = cancelled
                )
            }
            return object : IRootSearchCancellation.Stub() {
                override fun cancel() {
                    cancelled.set(true)
                }
            }
        }
    }

    private fun runOperation(block: () -> Unit): String? = try {
        block()
        null
    } catch (e: ErrnoException) {
        e.message ?: "Operation failed (errno=${e.errno})"
    } catch (t: Throwable) {
        t.message ?: t.javaClass.simpleName
    }

    private fun statInternal(fullPath: String, name: String): FsEntry? {
        val lst = try {
            Os.lstat(fullPath)
        } catch (_: Throwable) {
            return null
        }
        val mode = lst.st_mode
        val perms = formatPermissions(mode)
        val octal = String.format(Locale.US, "%04o", mode and 0xFFF)
        val owner = "${lst.st_uid}:${lst.st_gid}"
        val lastModified = lst.st_mtime * 1000L

        if (!OsConstants.S_ISLNK(mode)) {
            val isDir = OsConstants.S_ISDIR(mode)
            return FsEntry(
                path = fullPath,
                name = name,
                isDirectory = isDir,
                size = if (isDir) 0L else lst.st_size,
                lastModified = lastModified,
                permissions = perms,
                octalMode = octal,
                owner = owner
            )
        }

        val target = runCatching { Os.readlink(fullPath) }.getOrNull()?.takeIf { it.isNotEmpty() }
        val targetStat = try {
            Os.stat(fullPath)
        } catch (_: Throwable) {
            null
        }
        val isBroken = targetStat == null
        val isDir = targetStat != null && OsConstants.S_ISDIR(targetStat.st_mode)
        return FsEntry(
            path = fullPath,
            name = name,
            isDirectory = isDir,
            size = if (isDir) 0L else lst.st_size,
            lastModified = lastModified,
            permissions = perms,
            octalMode = octal,
            owner = owner,
            symlinkTarget = target,
            isBrokenSymlink = isBroken
        )
    }

    private fun writeEntry(out: DataOutputStream, entry: FsEntry) {
        out.writeUTF(entry.path)
        out.writeUTF(entry.name)
        out.writeBoolean(entry.isDirectory)
        out.writeLong(entry.size)
        out.writeLong(entry.lastModified)
        out.writeUTF(entry.permissions)
        out.writeUTF(entry.octalMode)
        out.writeUTF(entry.owner)
        val target = entry.symlinkTarget
        out.writeBoolean(target != null)
        if (target != null) out.writeUTF(target)
        out.writeBoolean(entry.isBrokenSymlink)
    }

    private fun formatPermissions(mode: Int): String {
        val sb = StringBuilder(10)
        sb.append(
            when {
                OsConstants.S_ISDIR(mode) -> 'd'
                OsConstants.S_ISLNK(mode) -> 'l'
                OsConstants.S_ISCHR(mode) -> 'c'
                OsConstants.S_ISBLK(mode) -> 'b'
                OsConstants.S_ISFIFO(mode) -> 'p'
                OsConstants.S_ISSOCK(mode) -> 's'
                else -> '-'
            }
        )
        sb.append(if (mode and 0x100 != 0) 'r' else '-')
        sb.append(if (mode and 0x080 != 0) 'w' else '-')
        sb.append(
            when {
                mode and 0x800 != 0 && mode and 0x040 != 0 -> 's'
                mode and 0x800 != 0 -> 'S'
                mode and 0x040 != 0 -> 'x'
                else -> '-'
            }
        )
        sb.append(if (mode and 0x020 != 0) 'r' else '-')
        sb.append(if (mode and 0x010 != 0) 'w' else '-')
        sb.append(
            when {
                mode and 0x400 != 0 && mode and 0x008 != 0 -> 's'
                mode and 0x400 != 0 -> 'S'
                mode and 0x008 != 0 -> 'x'
                else -> '-'
            }
        )
        sb.append(if (mode and 0x004 != 0) 'r' else '-')
        sb.append(if (mode and 0x002 != 0) 'w' else '-')
        sb.append(
            when {
                mode and 0x200 != 0 && mode and 0x001 != 0 -> 't'
                mode and 0x200 != 0 -> 'T'
                mode and 0x001 != 0 -> 'x'
                else -> '-'
            }
        )
        return sb.toString()
    }

    private fun deleteRecursively(path: String) {
        val st = try {
            Os.lstat(path)
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.ENOENT) return
            throw e
        }
        if (OsConstants.S_ISDIR(st.st_mode)) {
            val children = File(path).list()
            if (children != null) {
                val prefix = if (path == "/") "/" else "$path/"
                for (child in children) {
                    deleteRecursively(prefix + child)
                }
            }
        }
        Os.remove(path)
    }

    private fun chmodInternal(path: String, mode: Int, recursive: Boolean, isRoot: Boolean) {
        val st = Os.lstat(path)
        if (OsConstants.S_ISLNK(st.st_mode)) {
            if (!recursive && isRoot) {
                Os.chmod(path, mode)
            }
            return
        }
        Os.chmod(path, mode)
        if (recursive && OsConstants.S_ISDIR(st.st_mode)) {
            val children = File(path).list() ?: return
            val prefix = if (path == "/") "/" else "$path/"
            for (child in children) {
                chmodInternal(prefix + child, mode, recursive = true, isRoot = false)
            }
        }
    }

    private fun moveInternal(srcPath: String, dstPath: String) {
        File(dstPath).parentFile?.let { parent ->
            if (!parent.exists()) parent.mkdirs()
        }
        try {
            Os.rename(srcPath, dstPath)
            return
        } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EXDEV) throw e
        }
        copyRecursively(srcPath, dstPath)
        deleteRecursively(srcPath)
    }

    private fun copyRecursively(srcPath: String, dstPath: String) {
        val st = Os.lstat(srcPath)
        val permBits = st.st_mode and 0xFFF
        when {
            OsConstants.S_ISLNK(st.st_mode) -> {
                val target = Os.readlink(srcPath)
                try { Os.remove(dstPath) } catch (_: Throwable) {}
                Os.symlink(target, dstPath)
            }
            OsConstants.S_ISDIR(st.st_mode) -> {
                val dstDir = File(dstPath)
                if (!dstDir.exists() && !dstDir.mkdirs()) {
                    throw IllegalStateException("Failed to create directory: $dstPath")
                }
                val children = File(srcPath).list().orEmpty()
                val srcPrefix = if (srcPath == "/") "/" else "$srcPath/"
                val dstPrefix = if (dstPath == "/") "/" else "$dstPath/"
                for (child in children) {
                    copyRecursively(srcPrefix + child, dstPrefix + child)
                }
                try { Os.chmod(dstPath, permBits) } catch (_: Throwable) {}
            }
            else -> {
                FileInputStream(srcPath).use { input ->
                    FileOutputStream(dstPath).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                try { Os.chmod(dstPath, permBits) } catch (_: Throwable) {}
            }
        }
    }

    private fun runSearch(
        rootPath: String,
        includeSubdirectories: Boolean,
        includeHidden: Boolean,
        nameQuery: String,
        nameMatchMode: String,
        nameMatchCase: Boolean,
        contentQuery: String,
        contentUseRegex: Boolean,
        contentMatchCase: Boolean,
        callback: IRootSearchCallback,
        cancelled: AtomicBoolean
    ) {
        var scanned = 0
        try {
            val normalizedRoot = rootPath.trimEnd('/').ifEmpty { "/" }
            val nameMatcher = buildNameMatcher(nameQuery, nameMatchMode, nameMatchCase)
            val hasContent = contentQuery.isNotEmpty()
            val contentRegex = if (hasContent && contentUseRegex) {
                val opts = if (contentMatchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(contentQuery, opts)
            } else {
                null
            }

            val stack = ArrayDeque<Pair<String, String>>()
            stack.addLast(normalizedRoot to "")
            var lastProgressEmit = 0L

            while (stack.isNotEmpty() && !cancelled.get()) {
                val (dirPath, relPrefix) = stack.removeLast()
                val names = File(dirPath).list() ?: continue
                for (name in names) {
                    if (cancelled.get()) break
                    if (!includeHidden && name.startsWith(".")) continue
                    if (normalizedRoot == "/" && relPrefix.isEmpty() && name in PRUNED_ROOT_DIRS) continue

                    val fullPath = if (dirPath == "/") "/$name" else "$dirPath/$name"
                    val relPath = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
                    val lst = try {
                        Os.lstat(fullPath)
                    } catch (_: Throwable) {
                        continue
                    }

                    val isRealDir = OsConstants.S_ISDIR(lst.st_mode)
                    if (isRealDir && includeSubdirectories) {
                        stack.addLast(fullPath to relPath)
                    }

                    scanned++
                    val nameMatches = nameMatcher(name)
                    if (nameMatches) {
                        if (!hasContent) {
                            val entry = statInternal(fullPath, name)
                            if (entry != null) {
                                callback.onHit(
                                    entry.path,
                                    entry.name,
                                    entry.isDirectory,
                                    entry.size,
                                    entry.lastModified,
                                    entry.permissions,
                                    entry.octalMode,
                                    entry.owner,
                                    entry.symlinkTarget,
                                    entry.isBrokenSymlink,
                                    relPath,
                                    -1,
                                    null
                                )
                            }
                        } else if (OsConstants.S_ISREG(lst.st_mode)) {
                            val match = searchFileContent(
                                path = fullPath,
                                query = contentQuery,
                                regex = contentRegex,
                                matchCase = contentMatchCase,
                                cancelled = cancelled
                            )
                            if (match != null) {
                                val entry = statInternal(fullPath, name)
                                if (entry != null) {
                                    callback.onHit(
                                        entry.path,
                                        entry.name,
                                        entry.isDirectory,
                                        entry.size,
                                        entry.lastModified,
                                        entry.permissions,
                                        entry.octalMode,
                                        entry.owner,
                                        entry.symlinkTarget,
                                        entry.isBrokenSymlink,
                                        relPath,
                                        match.first,
                                        match.second
                                    )
                                }
                            }
                        }
                    }

                    if ((scanned and 0xFF) == 0) {
                        val now = System.currentTimeMillis()
                        if (now - lastProgressEmit >= 60L) {
                            lastProgressEmit = now
                            callback.onProgress(scanned)
                        }
                    }
                }
            }
            try { callback.onComplete(scanned, null) } catch (_: Throwable) {}
        } catch (_: RemoteException) {
            cancelled.set(true)
        } catch (t: Throwable) {
            try { callback.onComplete(scanned, t.message ?: t.javaClass.simpleName) } catch (_: Throwable) {}
        }
    }

    private fun buildNameMatcher(
        query: String,
        mode: String,
        matchCase: Boolean
    ): (String) -> Boolean {
        if (query.isEmpty()) return { true }
        return when (mode) {
            "CONTAINS" -> { name -> name.contains(query, ignoreCase = !matchCase) }
            "STARTS_WITH" -> { name -> name.startsWith(query, ignoreCase = !matchCase) }
            "ENDS_WITH" -> { name -> name.endsWith(query, ignoreCase = !matchCase) }
            "EXACT" -> { name -> name.equals(query, ignoreCase = !matchCase) }
            "WILDCARD" -> { name ->
                val opts = if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
                val regex = Regex(globToRegex(query), opts)
                regex.matches(name)
            }
            "REGEX" -> { name ->
                val opts = if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
                val regex = Regex(query, opts)
                regex.containsMatchIn(name)
            }
            else -> { name -> name.contains(query, ignoreCase = !matchCase) }
        }
    }

    private fun globToRegex(glob: String): String {
        val sb = StringBuilder(glob.length + 8)
        sb.append('^')
        var escaped = false
        for (ch in glob) {
            if (escaped) {
                sb.append(Regex.escape(ch.toString()))
                escaped = false
                continue
            }
            when (ch) {
                '\\' -> escaped = true
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                else -> sb.append(Regex.escape(ch.toString()))
            }
        }
        if (escaped) sb.append("\\\\")
        sb.append('$')
        return sb.toString()
    }

    private fun searchFileContent(
        path: String,
        query: String,
        regex: Regex?,
        matchCase: Boolean,
        cancelled: AtomicBoolean
    ): Pair<Int, String>? {
        return try {
            BufferedInputStream(FileInputStream(path), 16 * 1024).use { bis ->
                bis.mark(BINARY_PROBE_BYTES)
                val probe = ByteArray(BINARY_PROBE_BYTES)
                val probeRead = bis.read(probe)
                if (probeRead <= 0) return null
                for (i in 0 until probeRead) {
                    if (probe[i].toInt() == 0) return null
                }
                bis.reset()

                BufferedReader(InputStreamReader(bis, Charsets.UTF_8)).use { reader ->
                    var lineNum = 0
                    while (!cancelled.get()) {
                        val line = reader.readLine() ?: break
                        lineNum++
                        val matched = if (regex != null) {
                            regex.containsMatchIn(line)
                        } else {
                            line.contains(query, ignoreCase = !matchCase)
                        }
                        if (matched) {
                            return lineNum to line.trim().take(120)
                        }
                    }
                }
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val BINARY_PROBE_BYTES = 8192
        private val PRUNED_ROOT_DIRS = setOf("proc", "sys", "dev", "acct")
    }
}