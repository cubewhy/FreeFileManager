package dev.cubewhy.freefilemanager.vfs

import dev.cubewhy.freefilemanager.backend.BackendManager
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class LocalVfsProvider(
    private val backendManager: BackendManager
) : VfsProvider {
    override val scheme: String = VfsUri.SCHEME_LOCAL

    private val backend get() = backendManager.activeBackend

    override fun isWritable(uri: VfsUri): Boolean = true

    override suspend fun list(uri: VfsUri): List<VfsNode> {
        return backend.list(uri.path).map { entry ->
            VfsNode(
                uri = VfsUri.local(entry.path),
                name = entry.name,
                isDirectory = entry.isDirectory,
                size = entry.size,
                lastModified = entry.lastModified,
                permissions = entry.permissions,
                octalMode = entry.octalMode,
                owner = entry.owner
            )
        }
    }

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

    override fun resolve(parent: VfsUri, childName: String): VfsUri {
        return VfsUri.local(File(parent.path, childName).absolutePath)
    }

    override fun supportsChmod(uri: VfsUri): Boolean = true

    override suspend fun stat(uri: VfsUri): VfsNode? {
        val entry = backend.stat(uri.path) ?: return null
        return VfsNode(
            uri = VfsUri.local(entry.path),
            name = entry.name,
            isDirectory = entry.isDirectory,
            size = entry.size,
            lastModified = entry.lastModified,
            permissions = entry.permissions,
            octalMode = entry.octalMode,
            owner = entry.owner
        )
    }

    override suspend fun chmod(uri: VfsUri, mode: Int, recursive: Boolean) {
        backend.chmod(uri.path, mode, recursive)
    }

    override fun searchFastPath(request: dev.cubewhy.freefilemanager.search.SearchRequest) =
        backend.searchFastPath(request)

    override suspend fun diskUsage(uri: VfsUri): DiskUsage? = backend.diskUsage(uri.path)
}