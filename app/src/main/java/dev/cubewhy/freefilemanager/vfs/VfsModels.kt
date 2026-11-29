package dev.cubewhy.freefilemanager.vfs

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
        else -> toUriString()
    }

    companion object {
        const val SCHEME_LOCAL = "local"
        const val SCHEME_ARCHIVE = "archive"
        const val SCHEME_SAF = "saf"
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
    val permissions: String = "",
    val octalMode: String = "",
    val owner: String = ""
)

data class Bookmark(
    val label: String,
    val uri: VfsUri,
    val isDirectory: Boolean
)

enum class ArchiveFormat(
    val extension: String,
    val label: String,
    val supportsPassword: Boolean
) {
    ZIP("zip", "ZIP (.zip)", true),
    TAR("tar", "TAR (.tar)", false),
    TAR_GZ("tar.gz", "TAR.GZ (.tar.gz)", false),
    SEVEN_Z("7z", "7-Zip (.7z)", false)
}

data class DiskUsage(
    val usedBytes: Long,
    val totalBytes: Long
) {
    val usedGiB: Double get() = usedBytes / 1073741824.0
    val totalGiB: Double get() = totalBytes / 1073741824.0
    val usedPercent: Double get() = if (totalBytes > 0L) (usedBytes * 100.0 / totalBytes) else 0.0
}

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