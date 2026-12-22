package dev.cubewhy.freefilemanager.vfs

import dev.cubewhy.freefilemanager.backend.BackendManager
import dev.cubewhy.freefilemanager.backend.BackendMode
import dev.cubewhy.freefilemanager.backend.FsEntry
import dev.cubewhy.freefilemanager.search.SearchRequest
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class LocalVfsProvider(
    private val backendManager: BackendManager
) : VfsProvider {
    override val scheme: String = VfsUri.SCHEME_LOCAL

    private val backend get() = backendManager.activeBackend

    override fun isWritable(uri: VfsUri): Boolean = true

    override suspend fun list(uri: VfsUri): List<VfsNode> =
        backend.list(uri.path).map { it.toVfsNode() }

    override suspend fun exists(uri: VfsUri): Boolean = backend.exists(uri.path)

    override suspend fun openInputStream(uri: VfsUri): InputStream =
        backend.openInputStream(uri.path)

    override suspend fun openOutputStream(uri: VfsUri): OutputStream =
        backend.openOutputStream(uri.path)

    override suspend fun createFile(parent: VfsUri, name: String): VfsUri {
        val target = resolve(parent, name)
        backend.createFile(target.path)
        return target
    }

    override suspend fun createDirectory(parent: VfsUri, name: String): VfsUri {
        val target = resolve(parent, name)
        backend.createDirectory(target.path)
        return target
    }

    override suspend fun delete(uri: VfsUri) = backend.delete(uri.path)

    override suspend fun moveDirect(source: VfsUri, targetParent: VfsUri, newName: String): Boolean {
        val dst = resolve(targetParent, newName)
        return backend.move(source.path, dst.path)
    }

    override fun parentOf(uri: VfsUri): VfsUri? {
        val parent = File(uri.path).parentFile ?: return null
        return VfsUri.local(parent.absolutePath)
    }

    override fun resolve(parent: VfsUri, childName: String): VfsUri =
        VfsUri.local(File(parent.path, childName).absolutePath)

    override fun supportsChmod(uri: VfsUri): Boolean = supportsPosixMetadata(uri.path)

    override fun supportsSymlinks(uri: VfsUri): Boolean = supportsPosixMetadata(uri.path)

    private fun supportsPosixMetadata(path: String): Boolean {
        val normalized = if (path.length > 1) path.trimEnd('/') else path
        if (EMULATED_STORAGE_PREFIXES.any { prefix ->
                normalized == prefix || normalized.startsWith("$prefix/")
            }
        ) {
            return false
        }

        val mount = MountTable.findMountFor(normalized)
        if (mount != null) {
            if (mount.fsType in NON_POSIX_FS_TYPES ||
                mount.fsType in PSEUDO_FS_TYPES ||
                mount.fsType in IMMUTABLE_RO_FS_TYPES
            ) {
                return false
            }
            if ("ro" in mount.options && backendManager.currentMode == BackendMode.NO_ROOT) {
                return false
            }
            return true
        }

        // If /proc/mounts is restricted or omits the mount, treat /storage/* as non-POSIX
        if (normalized == "/storage" || normalized.startsWith("/storage/")) {
            return false
        }
        return true
    }

    override suspend fun stat(uri: VfsUri): VfsNode? =
        backend.stat(uri.path)?.toVfsNode()

    override suspend fun chmod(uri: VfsUri, mode: Int, recursive: Boolean) {
        backend.chmod(uri.path, mode, recursive)
    }

    override fun searchFastPath(request: SearchRequest) =
        backend.searchFastPath(request)

    override suspend fun diskUsage(uri: VfsUri): DiskUsage? = backend.diskUsage(uri.path)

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

    override suspend fun readLink(uri: VfsUri): String? = backend.readLink(uri.path)

    override suspend fun createSymlink(parent: VfsUri, linkName: String, targetPath: String): VfsUri {
        val linkUri = resolve(parent, linkName)
        backend.createSymlink(targetPath, linkUri.path)
        return linkUri
    }

    override suspend fun canonicalLocation(uri: VfsUri, followFinalSymlink: Boolean): String =
        canonicalLocationForPath(uri.path, followFinalSymlink)

    private data class MountEntry(
        val mountPoint: String,
        val fsType: String,
        val options: Set<String>
    )

    private object MountTable {
        private const val CACHE_TTL_MS = 5_000L

        @Volatile
        private var cachedEntries: List<MountEntry> = emptyList()

        @Volatile
        private var cachedAtMs: Long = 0L

        fun findMountFor(path: String): MountEntry? {
            val now = System.currentTimeMillis()
            var entries = cachedEntries
            if (entries.isEmpty() || now - cachedAtMs > CACHE_TTL_MS) {
                entries = readMounts()
                cachedEntries = entries
                cachedAtMs = now
            }
            val normalized = if (path.length > 1) path.trimEnd('/') else path
            return entries.firstOrNull { entry ->
                entry.mountPoint == "/" ||
                        normalized == entry.mountPoint ||
                        normalized.startsWith("${entry.mountPoint}/")
            }
        }

        private fun readMounts(): List<MountEntry> {
            return runCatching {
                File("/proc/mounts").useLines { lines ->
                    lines.mapNotNull { line ->
                        val parts = line.split(' ')
                        if (parts.size < 4) return@mapNotNull null
                        val mountPoint = unescapeMountPath(parts[1]).let {
                            if (it.length > 1) it.trimEnd('/') else it
                        }
                        val fsType = parts[2].lowercase()
                        val options = parts[3].split(',').map { it.lowercase() }.toSet()
                        MountEntry(mountPoint, fsType, options)
                    }
                        .sortedByDescending { it.mountPoint.length }
                        .toList()
                }
            }.getOrDefault(emptyList())
        }

        private fun unescapeMountPath(raw: String): String {
            if ('\\' !in raw) return raw
            return raw
                .replace("\\040", " ")
                .replace("\\011", "\t")
                .replace("\\012", "\n")
                .replace("\\134", "\\")
        }
    }

    companion object {
        private val EMULATED_STORAGE_PREFIXES = listOf(
            "/sdcard",
            "/storage/emulated",
            "/storage/self",
            "/mnt/sdcard",
            "/mnt/runtime",
            "/mnt/user"
        )

        private val NON_POSIX_FS_TYPES = setOf(
            "vfat", "fat", "fat32", "msdos", "exfat", "ntfs", "ntfs3",
            "fuse", "fuseblk", "fuse.sdcard", "sdcardfs", "esdfs",
            "iso9660", "udf", "cifs", "smb", "smb2", "smbfs"
        )

        private val PSEUDO_FS_TYPES = setOf(
            "proc", "sysfs", "debugfs", "tracefs", "cgroup",
            "cgroup2", "securityfs", "configfs", "pstore"
        )

        private val IMMUTABLE_RO_FS_TYPES = setOf(
            "erofs", "squashfs"
        )

        fun canonicalLocationForPath(
            rawPath: String,
            followFinalSymlink: Boolean = true
        ): String {
            val resolved = resolveCanonicalPath(rawPath, followFinalSymlink)
            val trimmed = if (resolved.length > 1) resolved.trimEnd('/') else resolved
            return "${VfsUri.SCHEME_LOCAL}:$trimmed"
        }

        private fun resolveCanonicalPath(rawPath: String, followFinalSymlink: Boolean): String {
            val file = File(rawPath)
            if (followFinalSymlink) {
                return runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            }
            val parent = file.parentFile ?: return "/"
            val canonicalParent =
                runCatching { parent.canonicalPath }.getOrElse { parent.absolutePath }
            return if (canonicalParent == "/") "/${file.name}" else "$canonicalParent/${file.name}"
        }
    }
}