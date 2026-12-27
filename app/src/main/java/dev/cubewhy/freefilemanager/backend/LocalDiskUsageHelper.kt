package dev.cubewhy.freefilemanager.backend

import android.os.StatFs
import android.system.Os
import dev.cubewhy.freefilemanager.vfs.DiskUsage
import java.io.File

object LocalDiskUsageHelper {
    fun query(path: String): DiskUsage? {
        var target: File? = File(path)
        while (target != null && !target.exists()) {
            target = target.parentFile
        }
        val validPath = target?.absolutePath ?: return null

        try {
            val statFs = StatFs(validPath)
            val total = statFs.totalBytes
            val avail = statFs.availableBytes
            if (total > 0L) {
                return DiskUsage(
                    usedBytes = (total - avail).coerceAtLeast(0L),
                    totalBytes = total
                )
            }
        } catch (_: Throwable) {}

        return runCatching {
            val st = Os.statvfs(validPath)
            val blockSize = if (st.f_frsize > 0L) st.f_frsize else st.f_bsize
            val total = st.f_blocks * blockSize
            val avail = st.f_bavail * blockSize
            if (total > 0L) {
                DiskUsage(
                    usedBytes = (total - avail).coerceAtLeast(0L),
                    totalBytes = total
                )
            } else {
                null
            }
        }.getOrNull()
    }
}