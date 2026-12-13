package dev.cubewhy.freefilemanager.vfs

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * In-memory filesystem for JVM tests.
 *
 * - [alias] makes one path prefix another name for a real directory, like a symlink or an
 *   overlapping mount; [canonicalize] resolves it.
 * - Names in [hiddenNames] exist but are left out of [list], the way providers drop entries whose
 *   names are unsafe; [isDirectoryEmpty] still sees them.
 * - [moveDirect] always declines, forcing the copy-then-delete fallback.
 */
internal class MemoryVfsProvider : VfsProvider {
    override val scheme: String = SCHEME

    private sealed interface Entry
    private object Dir : Entry
    private class Data(var bytes: ByteArray) : Entry

    private val entries = linkedMapOf<String, Entry>("/" to Dir)
    private val aliases = linkedMapOf<String, String>()
    val hiddenNames = mutableSetOf<String>()

    fun uri(path: String): VfsUri = VfsUri(SCHEME, path)

    fun alias(aliasPath: String, realPath: String) {
        aliases[aliasPath] = realPath
    }

    fun mkdirs(path: String) {
        val parent = parentPath(path)
        if (parent != null && parent !in entries) mkdirs(parent)
        entries[path] = Dir
    }

    fun write(path: String, content: String) {
        parentPath(path)?.let { if (it !in entries) mkdirs(it) }
        entries[path] = Data(content.toByteArray())
    }

    fun read(path: String): String? = (entries[real(path)] as? Data)?.bytes?.decodeToString()

    fun isDir(path: String): Boolean = entries[real(path)] === Dir

    fun has(path: String): Boolean = real(path) in entries

    /** Every path with its content, for asserting that nothing changed. */
    fun snapshot(): Map<String, String?> =
        entries.mapValues { (_, e) -> (e as? Data)?.bytes?.decodeToString() }

    private fun real(path: String): String {
        for ((alias, target) in aliases) {
            if (path == alias) return target
            if (path.startsWith("$alias/")) return target + path.removePrefix(alias)
        }
        return path
    }

    private fun parentPath(path: String): String? =
        if (path == "/") null else path.substringBeforeLast('/').ifEmpty { "/" }

    private fun childPath(parent: String, name: String): String =
        if (parent == "/") "/$name" else "$parent/$name"

    private fun rawChildren(dir: String): List<String> =
        entries.keys.filter { it != "/" && parentPath(it) == dir }

    private fun node(uri: VfsUri, entry: Entry): VfsNode = VfsNode(
        uri = uri,
        name = uri.path.substringAfterLast('/'),
        isDirectory = entry === Dir,
        size = (entry as? Data)?.bytes?.size?.toLong() ?: 0L
    )

    override fun isWritable(uri: VfsUri): Boolean = true

    override suspend fun list(uri: VfsUri): List<VfsNode> {
        val dir = real(uri.path)
        if (entries[dir] !== Dir) throw FileNotFoundException(uri.path)
        return rawChildren(dir)
            .map { it.substringAfterLast('/') }
            .filter { it !in hiddenNames }
            .map { name ->
                val childUri = resolve(uri, FileName.of(name))
                node(childUri, entries.getValue(childPath(dir, name)))
            }
    }

    override suspend fun isDirectoryEmpty(uri: VfsUri): Boolean =
        rawChildren(real(uri.path)).isEmpty()

    override suspend fun stat(uri: VfsUri): VfsNode? = entries[real(uri.path)]?.let { node(uri, it) }

    override suspend fun exists(uri: VfsUri): Boolean = real(uri.path) in entries

    override suspend fun openInputStream(uri: VfsUri): InputStream {
        val data = entries[real(uri.path)] as? Data ?: throw FileNotFoundException(uri.path)
        return ByteArrayInputStream(data.bytes)
    }

    override suspend fun openOutputStream(uri: VfsUri): OutputStream {
        val path = real(uri.path)
        if (entries[parentPath(path)] !== Dir) throw FileNotFoundException("No parent: ${uri.path}")
        if (entries[path] === Dir) throw IOException("Is a directory: ${uri.path}")
        // Truncate on open, like a real filesystem does.
        val data = Data(ByteArray(0)).also { entries[path] = it }
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                data.bytes = toByteArray()
            }
        }
    }

    override suspend fun createFile(parent: VfsUri, name: FileName): VfsUri {
        val target = resolve(parent, name)
        if (has(target.path)) throw IOException("Exists: ${target.path}")
        if (!isDir(parent.path)) throw FileNotFoundException(parent.path)
        entries[real(target.path)] = Data(ByteArray(0))
        return target
    }

    override suspend fun createDirectory(parent: VfsUri, name: FileName): VfsUri {
        val target = resolve(parent, name)
        if (!isDir(parent.path)) throw IOException("Parent is not a directory: ${parent.path}")
        when (entries[real(target.path)]) {
            Dir -> Unit
            null -> entries[real(target.path)] = Dir
            else -> throw IOException("File exists: ${target.path}")
        }
        return target
    }

    override suspend fun delete(uri: VfsUri) {
        val path = real(uri.path)
        if (path !in entries) throw FileNotFoundException(uri.path)
        entries.keys.removeAll { it == path || it.startsWith(if (path == "/") "/" else "$path/") }
    }

    override fun parentOf(uri: VfsUri): VfsUri? = parentPath(uri.path)?.let(::uri)

    override fun resolve(parent: VfsUri, childName: FileName): VfsUri =
        uri(childPath(parent.path, childName.value))

    override fun canonicalize(uri: VfsUri): VfsUri = uri(real(uri.path))

    companion object {
        const val SCHEME = "mem"
    }
}
