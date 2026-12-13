package dev.cubewhy.freefilemanager.server

import dev.cubewhy.freefilemanager.vfs.FileName
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import java.security.MessageDigest

class ServerPathGuard(
    private val vfsManager: VfsManager,
    private val config: ServerConfig
) {
    val permissions: ServerPermissions get() = config.permissions

    fun authenticate(user: String?, pass: String?): Boolean {
        if (config.allowAnonymous) return true
        val expectedUser = config.username
        val expectedPass = config.password
        return !(user.isNullOrEmpty() || pass == null) && constantTimeEquals(user, expectedUser) && constantTimeEquals(pass, expectedPass)
    }

    fun normalizeVirtualPath(currentVirtualDir: String, rawPath: String): String {
        val combined = if (rawPath.startsWith("/")) {
            rawPath
        } else {
            "${currentVirtualDir.trimEnd('/')}/$rawPath"
        }
        val stack = ArrayDeque<String>()
        for (segment in combined.replace('\\', '/').split('/')) {
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return if (stack.isEmpty()) "/" else "/" + stack.joinToString("/")
    }

    /** Whether one normalized virtual path is the other or lies beneath it. */
    fun overlaps(a: String, b: String): Boolean = a.isWithin(b) || b.isWithin(a)

    private fun String.isWithin(ancestor: String): Boolean =
        this == ancestor || ancestor == "/" || startsWith("$ancestor/")

    fun isHiddenPath(virtualPath: String): Boolean {
        return virtualPath.split('/').any { it.startsWith(".") && it.length > 1 }
    }

    fun toVfsUri(virtualPath: String): VfsUri? {
        val normalized = normalizeVirtualPath("/", virtualPath)
        if (isHiddenPath(normalized)) return null
        if (normalized == "/") return config.rootUri
        val segments = normalized.trimStart('/').split('/')
        var cursor = config.rootUri
        for (seg in segments) {
            cursor = vfsManager.resolve(cursor, FileName.ofOrNull(seg) ?: return null)
        }
        return cursor
    }

    fun splitParentAndName(virtualPath: String): Pair<VfsUri, FileName>? {
        val normalized = normalizeVirtualPath("/", virtualPath)
        if (normalized == "/" || isHiddenPath(normalized)) return null
        val trimmed = normalized.trimEnd('/')
        val lastSlash = trimmed.lastIndexOf('/')
        val parentVirtual = if (lastSlash <= 0) "/" else trimmed.substring(0, lastSlash)
        val name = FileName.ofOrNull(trimmed.substring(lastSlash + 1)) ?: return null
        val parentUri = toVfsUri(parentVirtual) ?: return null
        return parentUri to name
    }

    suspend fun listChildren(virtualPath: String): List<VfsNode>? {
        val uri = toVfsUri(virtualPath) ?: return null
        return vfsManager.list(uri).filterNot { it.isParentEntry }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }
}