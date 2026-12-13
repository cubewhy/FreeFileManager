package dev.cubewhy.freefilemanager.vfs

import dev.cubewhy.freefilemanager.task.ConflictAction
import dev.cubewhy.freefilemanager.task.ConflictSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class VfsManagerSafetyTest {
    private lateinit var fs: MemoryVfsProvider
    private lateinit var vfs: VfsManager

    @Before
    fun setUp() {
        fs = MemoryVfsProvider()
        vfs = VfsManager().apply { register(fs) }
        fs.write("/data/dir/a.txt", "alpha")
        fs.mkdirs("/data/dir/sub")
        fs.write("/data/dir/sub/b.txt", "beta")
        fs.mkdirs("/dest")
        // "/link" is another name for "/data", as a symlink or overlapping mount would be.
        fs.alias("/link", "/data")
    }

    private fun overwrite() = ConflictSession(ConflictAction.OVERWRITE)

    private fun node(path: String): VfsNode =
        runBlocking { requireNotNull(vfs.stat(fs.uri(path))) { "missing $path" } }

    private fun copy(source: String, targetDir: String) = runBlocking {
        vfs.copyWithProgress(node(source), fs.uri(targetDir), overwrite()) { _, _ -> }
    }

    private fun move(source: String, targetDir: String) = runBlocking {
        vfs.moveWithProgress(node(source), fs.uri(targetDir), overwrite()) { _, _ -> }
    }

    private fun assertRefusedWithoutChanges(operation: () -> Unit) {
        val before = fs.snapshot()
        assertThrows(IOException::class.java) { operation() }
        assertEquals(before, fs.snapshot())
    }

    // --- Directory into itself -------------------------------------------------------------

    @Test
    fun copyDirectoryIntoItsOwnSubdirectoryIsRefused() {
        assertRefusedWithoutChanges { copy("/data/dir", "/data/dir/sub") }
        assertRefusedWithoutChanges { copy("/data/dir", "/data/dir") }
    }

    @Test
    fun moveDirectoryIntoItsOwnSubdirectoryIsRefused() {
        assertRefusedWithoutChanges { move("/data/dir", "/data/dir/sub") }
        assertRefusedWithoutChanges { move("/data/dir", "/data/dir") }
    }

    @Test
    fun directoryIntoItselfThroughAnAliasIsRefused() {
        assertRefusedWithoutChanges { copy("/data/dir", "/link/dir/sub") }
        assertRefusedWithoutChanges { move("/data/dir", "/link/dir/sub") }
        assertRefusedWithoutChanges { move("/link/dir", "/data/dir") }
    }

    // --- Replacing an ancestor of the source -----------------------------------------------

    @Test
    fun movingFileOverItsOwnAncestorDirectoryIsRefused() {
        fs.write("/data/foo/foo", "payload")
        assertRefusedWithoutChanges { move("/data/foo/foo", "/data") }
        assertEquals("payload", fs.read("/data/foo/foo"))
    }

    @Test
    fun copyingFileOverItsOwnAncestorDirectoryIsRefused() {
        fs.write("/data/foo/foo", "payload")
        assertRefusedWithoutChanges { copy("/data/foo/foo", "/data") }
    }

    @Test
    fun replacingAnAncestorThroughAnAliasIsRefused() {
        fs.write("/data/foo/foo", "payload")
        assertRefusedWithoutChanges { move("/data/foo/foo", "/link") }
        assertRefusedWithoutChanges { move("/link/foo/foo", "/data") }
    }

    @Test
    fun movingDirectoryOverItsOwnAncestorIsRefused() {
        fs.write("/data/foo/foo/inner.txt", "inner")
        assertRefusedWithoutChanges { move("/data/foo/foo", "/data") }
    }

    // --- File onto itself -------------------------------------------------------------------

    @Test
    fun copyingFileOntoItselfKeepsItsContent() {
        copy("/data/dir/a.txt", "/data/dir")
        assertEquals("alpha", fs.read("/data/dir/a.txt"))
    }

    @Test
    fun copyingFileOntoItselfThroughAnAliasKeepsItsContent() {
        copy("/data/dir/a.txt", "/link/dir")
        assertEquals("alpha", fs.read("/data/dir/a.txt"))
        copy("/link/dir/a.txt", "/data/dir")
        assertEquals("alpha", fs.read("/data/dir/a.txt"))
    }

    @Test
    fun movingFileOntoItselfThroughAnAliasKeepsIt() {
        move("/data/dir/a.txt", "/link/dir")
        assertEquals("alpha", fs.read("/data/dir/a.txt"))
    }

    // --- Entries hidden from list() ---------------------------------------------------------

    @Test
    fun movingDirectoryKeepsSourceWhileHiddenEntriesRemain() {
        fs.write("/data/dir/.secret", "do not lose me")
        fs.hiddenNames += ".secret"

        move("/data/dir", "/dest")

        assertEquals("alpha", fs.read("/dest/dir/a.txt"))
        assertEquals("beta", fs.read("/dest/dir/sub/b.txt"))
        assertTrue(fs.isDir("/data/dir"))
        assertEquals("do not lose me", fs.read("/data/dir/.secret"))
        assertFalse(fs.has("/data/dir/a.txt"))
    }

    @Test
    fun movingDirectoryRemovesSourceOnceEverythingMoved() {
        move("/data/dir", "/dest")

        assertEquals("alpha", fs.read("/dest/dir/a.txt"))
        assertEquals("beta", fs.read("/dest/dir/sub/b.txt"))
        assertFalse(fs.has("/data/dir"))
    }

    @Test
    fun renamingDirectoryKeepsSourceWhileHiddenEntriesRemain() = runBlocking {
        fs.write("/data/dir/.secret", "do not lose me")
        fs.hiddenNames += ".secret"

        vfs.renameWithProgress(node("/data/dir"), "renamed", overwrite()) { _, _ -> }

        assertEquals("alpha", fs.read("/data/renamed/a.txt"))
        assertEquals("do not lose me", fs.read("/data/dir/.secret"))
    }

    // --- Directory replacing a regular file -------------------------------------------------

    @Test
    fun copyingDirectoryOverRegularFileReplacesIt() {
        fs.write("/dest/dir", "old file")
        copy("/data/dir", "/dest")
        assertTrue(fs.isDir("/dest/dir"))
        assertEquals("alpha", fs.read("/dest/dir/a.txt"))
        assertEquals("beta", fs.read("/dest/dir/sub/b.txt"))
    }

    @Test
    fun movingEmptyDirectoryOverRegularFileReplacesIt() {
        fs.mkdirs("/data/empty")
        fs.write("/dest/empty", "old file")
        move("/data/empty", "/dest")
        assertTrue(fs.isDir("/dest/empty"))
        assertFalse(fs.has("/data/empty"))
    }

    // --- overlaps ---------------------------------------------------------------------------

    @Test
    fun overlapsDetectsNestingAndAliases() {
        assertTrue(vfs.overlaps(fs.uri("/data"), fs.uri("/data")))
        assertTrue(vfs.overlaps(fs.uri("/data"), fs.uri("/data/dir/sub")))
        assertTrue(vfs.overlaps(fs.uri("/data/dir/sub"), fs.uri("/data")))
        assertTrue(vfs.overlaps(fs.uri("/link/dir"), fs.uri("/data/dir/a.txt")))
        assertTrue(vfs.overlaps(fs.uri("/data/dir"), fs.uri("/link")))
        assertFalse(vfs.overlaps(fs.uri("/data/dir"), fs.uri("/dest")))
        assertFalse(vfs.overlaps(fs.uri("/data/dir"), fs.uri("/data/dir2")))
    }
}
