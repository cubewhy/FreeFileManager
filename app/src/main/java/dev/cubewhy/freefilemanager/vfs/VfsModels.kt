package dev.cubewhy.freefilemanager.vfs

import dev.cubewhy.freefilemanager.vfs.remote.RemoteVfsProvider

data class VfsUri(
    val scheme: String,
    val path: String
) {
    fun toUriString(): String = "$scheme://$path"

    fun displayPath(): String = when (scheme) {
        SCHEME_LOCAL -> path
        SCHEME_ARCHIVE -> {
            val split = path.lastIndexOf(ARCHIVE_SEPARATOR)
            if (split >= 0) {
                val host = parse(path.substring(0, split)).displayPath()
                val inner = path.substring(split + ARCHIVE_SEPARATOR.length)
                if (inner.isEmpty()) "$host/" else "$host/$inner"
            } else {
                path
            }
        }
        SCHEME_SAF -> SafVfsProvider.formatDisplayPath(this)
        SCHEME_REMOTE -> RemoteVfsProvider.formatDisplayPath(this)
        else -> toUriString()
    }

    companion object {
        const val SCHEME_LOCAL = "local"
        const val SCHEME_ARCHIVE = "archive"
        const val SCHEME_SAF = "saf"
        const val SCHEME_REMOTE = "remote"
        const val ARCHIVE_SEPARATOR = "!/"

        fun local(path: String): VfsUri = VfsUri(SCHEME_LOCAL, path)

        fun archive(hostUri: VfsUri, innerPath: String = ""): VfsUri {
            val normalized = innerPath.trim('/')
            return VfsUri(SCHEME_ARCHIVE, "${hostUri.toUriString()}$ARCHIVE_SEPARATOR$normalized")
        }

        fun saf(treeUriString: String, relativePath: String = ""): VfsUri {
            val encodedTree = android.net.Uri.encode(treeUriString)
            val normalized = relativePath.trim('/')
            val combined = if (normalized.isEmpty()) "$encodedTree/" else "$encodedTree/$normalized"
            return VfsUri(SCHEME_SAF, combined)
        }

        fun remote(configId: String, relativePath: String = ""): VfsUri {
            val normalized = relativePath.trim('/')
            val combined = if (normalized.isEmpty()) "$configId/" else "$configId/$normalized"
            return VfsUri(SCHEME_REMOTE, combined)
        }

        fun parse(raw: String): VfsUri {
            val idx = raw.indexOf("://")
            return if (idx >= 0) {
                VfsUri(raw.substring(0, idx), raw.substring(idx + 3))
            } else {
                VfsUri(SCHEME_LOCAL, raw)
            }
        }
    }
}

data class MountedStorage(
    val treeUri: String,
    val label: String
) {
    val rootVfsUri: VfsUri get() = VfsUri.saf(treeUri)
}

data class VfsNode(
    val uri: VfsUri,
    val name: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val lastModified: Long = 0L,
    val isParentEntry: Boolean = false,
    val mode: Int? = null,
    val owner: String = "",
    val symlinkTarget: String? = null,
    val isBrokenSymlink: Boolean = false
) {
    val isSymlink: Boolean
        get() = symlinkTarget != null || (mode != null && (mode and 0xF000) == 0xA000)

    val permissions: String
        get() = mode?.toPermissionsString(isDirectory) ?: ""

    val octalMode: String
        get() = mode?.let { String.format("%04o", it and 0xFFF) } ?: ""

    companion object {
        private fun Int.toPermissionsString(fallbackIsDir: Boolean): String {
            // S_IFMT = 0170000 = 0xF000
            val fileType = when (this and 0xF000) {
                0x4000 -> 'd' // S_IFDIR
                0xA000 -> 'l' // S_IFLNK
                0x2000 -> 'c' // S_IFCHR
                0x6000 -> 'b' // S_IFBLK
                0x1000 -> 'p' // S_IFIFO
                0xC000 -> 's' // S_IFSOCK
                0x8000 -> '-' // S_IFREG
                else -> if (fallbackIsDir) 'd' else '-'
            }

            val chars = CharArray(10)
            chars[0] = fileType

            // Owner (rwx + S_ISUID 04000)
            chars[1] = if ((this and 0x100) != 0) 'r' else '-'
            chars[2] = if ((this and 0x080) != 0) 'w' else '-'
            chars[3] = when {
                (this and 0x800) != 0 && (this and 0x040) != 0 -> 's'
                (this and 0x800) != 0 -> 'S'
                (this and 0x040) != 0 -> 'x'
                else -> '-'
            }

            // Group (rwx + S_ISGID 02000)
            chars[4] = if ((this and 0x020) != 0) 'r' else '-'
            chars[5] = if ((this and 0x010) != 0) 'w' else '-'
            chars[6] = when {
                (this and 0x400) != 0 && (this and 0x008) != 0 -> 's'
                (this and 0x400) != 0 -> 'S'
                (this and 0x008) != 0 -> 'x'
                else -> '-'
            }

            // Other (rwx + S_ISVTX 01000)
            chars[7] = if ((this and 0x004) != 0) 'r' else '-'
            chars[8] = if ((this and 0x002) != 0) 'w' else '-'
            chars[9] = when {
                (this and 0x200) != 0 && (this and 0x001) != 0 -> 't'
                (this and 0x200) != 0 -> 'T'
                (this and 0x001) != 0 -> 'x'
                else -> '-'
            }

            return String(chars)
        }
    }
}

data class Bookmark(
    val label: String,
    val uri: VfsUri,
    val isDirectory: Boolean
)

data class DiskUsage(
    val usedBytes: Long,
    val totalBytes: Long
) {
    val usedPercent: Double get() = if (totalBytes > 0L) (usedBytes * 100.0 / totalBytes) else 0.0
}

data class FolderSizeResult(
    val bytes: Long = 0L,
    val fileCount: Int = 0,
    val folderCount: Int = 0,
    val isCalculating: Boolean = false,
    val skippedCount: Int = 0,
    val limitReached: Boolean = false
)

sealed interface CreatePathCheck {
    data object Empty : CreatePathCheck
    data object InvalidPath : CreatePathCheck
    data object Available : CreatePathCheck
    data class IntermediateIsFile(val segment: String) : CreatePathCheck
    data object TargetFileExists : CreatePathCheck
    data object TargetDirectoryExists : CreatePathCheck
}

data class CreateEntryResult(
    val targetUri: VfsUri,
    val topLevelUri: VfsUri,
    val alreadyExisted: Boolean
)