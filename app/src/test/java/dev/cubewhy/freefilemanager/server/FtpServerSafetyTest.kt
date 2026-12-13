package dev.cubewhy.freefilemanager.server

import dev.cubewhy.freefilemanager.vfs.MemoryVfsProvider
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsProvider
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class FtpServerSafetyTest {
    private lateinit var fs: MemoryVfsProvider

    /** Wraps [fs] to inject lookup failures and directory symlinks the memory provider lacks. */
    private inner class TestProvider(private val inner: MemoryVfsProvider) : VfsProvider by inner {
        var failExists = false
        val dirSymlinks = mutableSetOf<String>()

        private fun mark(node: VfsNode): VfsNode =
            if (node.uri.path in dirSymlinks) node.copy(symlinkTarget = "/elsewhere") else node

        override suspend fun exists(uri: VfsUri): Boolean {
            if (failExists) throw IOException("lookup failed")
            return inner.exists(uri)
        }

        override suspend fun stat(uri: VfsUri): VfsNode? = inner.stat(uri)?.let(::mark)

        override suspend fun list(uri: VfsUri): List<VfsNode> = inner.list(uri).map(::mark)
    }

    private lateinit var provider: TestProvider
    private lateinit var vfs: VfsManager

    @Before
    fun setUp() {
        fs = MemoryVfsProvider()
        provider = TestProvider(fs)
        vfs = VfsManager().apply { register(provider) }
        fs.write("/root/a.txt", "source")
        fs.write("/root/existing.txt", "keep")
        fs.write("/root/dir/inner.txt", "inner")
        fs.mkdirs("/root/dir/sub")
        // "/root/link" is another name for "/root/dir", as a symlink or overlapping mount would be.
        fs.alias("/root/link", "/root/dir")
    }

    private fun engine(canDelete: Boolean) = FtpServerEngine(
        vfs,
        ServerConfig(
            rootUri = fs.uri("/root"),
            permissions = ServerPermissions(allowDelete = canDelete)
        )
    )

    private fun rename(from: String, to: String, canDelete: Boolean = false) =
        runBlocking { engine(canDelete).renameVirtual(from, to) }

    private fun copy(from: String, to: String, canDelete: Boolean = false) =
        runBlocking { engine(canDelete).copyVirtual(from, to) }

    private fun assertDeniedWithoutChanges(operation: () -> FtpServerEngine.FtpReply) {
        val before = fs.snapshot()
        assertEquals(550, operation().code)
        assertEquals(before, fs.snapshot())
    }

    // --- Overwriting needs delete permission ------------------------------------------------

    @Test
    fun renameOverExistingTargetWithoutDeletePermissionIsDenied() {
        assertDeniedWithoutChanges { rename("/a.txt", "/existing.txt") }
        assertEquals("keep", fs.read("/root/existing.txt"))
        assertEquals("source", fs.read("/root/a.txt"))
    }

    @Test
    fun renameOverExistingDirectoryWithoutDeletePermissionIsDenied() {
        assertDeniedWithoutChanges { rename("/a.txt", "/dir") }
        assertEquals("inner", fs.read("/root/dir/inner.txt"))
    }

    @Test
    fun copyOverExistingTargetWithoutDeletePermissionIsDenied() {
        assertDeniedWithoutChanges { copy("/a.txt", "/existing.txt") }
        assertEquals("keep", fs.read("/root/existing.txt"))
    }

    @Test
    fun copyOntoExistingDirectoryWithoutDeletePermissionIsDenied() {
        fs.write("/root/other/inner.txt", "other")
        assertDeniedWithoutChanges { copy("/dir", "/other") }
        assertEquals("other", fs.read("/root/other/inner.txt"))
    }

    @Test
    fun renameAndCopyToFreshNamesNeedNoDeletePermission() {
        assertEquals(250, copy("/a.txt", "/copy.txt").code)
        assertEquals("source", fs.read("/root/copy.txt"))
        assertEquals("source", fs.read("/root/a.txt"))

        assertEquals(250, rename("/a.txt", "/renamed.txt").code)
        assertEquals("source", fs.read("/root/renamed.txt"))
        assertFalse(fs.has("/root/a.txt"))
    }

    @Test
    fun overwritingWithDeletePermissionReplacesTarget() {
        fs.write("/root/b.txt", "copied")
        assertEquals(250, copy("/b.txt", "/existing.txt", canDelete = true).code)
        assertEquals("copied", fs.read("/root/existing.txt"))
        assertEquals("copied", fs.read("/root/b.txt"))

        assertEquals(250, rename("/a.txt", "/existing.txt", canDelete = true).code)
        assertEquals("source", fs.read("/root/existing.txt"))
        assertFalse(fs.has("/root/a.txt"))
    }

    // --- Overlapping source and destination -------------------------------------------------

    @Test
    fun renameOntoItselfOrNestedPathIsDenied() {
        assertDeniedWithoutChanges { rename("/dir", "/dir/sub/moved", canDelete = true) }
        assertDeniedWithoutChanges { rename("/dir/inner.txt", "/dir", canDelete = true) }
        assertDeniedWithoutChanges { rename("/a.txt", "/a.txt", canDelete = true) }
    }

    @Test
    fun copyOntoItselfOrNestedPathIsDenied() {
        assertDeniedWithoutChanges { copy("/dir", "/dir/sub/copy", canDelete = true) }
        assertDeniedWithoutChanges { copy("/dir/inner.txt", "/dir", canDelete = true) }
        assertDeniedWithoutChanges { copy("/a.txt", "/a.txt", canDelete = true) }
    }

    @Test
    fun renameThroughCanonicalAliasIsDenied() {
        assertDeniedWithoutChanges { rename("/dir", "/link/sub/moved", canDelete = true) }
        assertDeniedWithoutChanges { rename("/link/inner.txt", "/dir", canDelete = true) }
        assertDeniedWithoutChanges { rename("/dir/inner.txt", "/link/inner.txt", canDelete = true) }
        assertEquals("inner", fs.read("/root/dir/inner.txt"))
    }

    @Test
    fun copyThroughCanonicalAliasIsDenied() {
        assertDeniedWithoutChanges { copy("/dir", "/link/sub/copy", canDelete = true) }
        assertDeniedWithoutChanges { copy("/link/inner.txt", "/dir", canDelete = true) }
        // Same file under two names: opening the target for writing would truncate the source.
        assertDeniedWithoutChanges { copy("/dir/inner.txt", "/link/inner.txt", canDelete = true) }
        assertEquals("inner", fs.read("/root/dir/inner.txt"))
    }

    // --- Lookup failures fail closed --------------------------------------------------------

    @Test
    fun existsFailureFailsClosed() {
        provider.failExists = true
        assertDeniedWithoutChanges { rename("/a.txt", "/new.txt", canDelete = true) }
        assertDeniedWithoutChanges { rename("/a.txt", "/existing.txt", canDelete = true) }
        assertDeniedWithoutChanges { copy("/a.txt", "/new.txt", canDelete = true) }
        assertDeniedWithoutChanges { copy("/a.txt", "/existing.txt", canDelete = true) }
    }

    // --- Directory symlinks and copy-then-delete fallback -----------------------------------

    @Test
    fun copyDoesNotFollowDirectorySymlinks() {
        fs.write("/root/dir/loop/deep.txt", "deep")
        provider.dirSymlinks += "/root/dir/loop"
        assertEquals(550, copy("/dir", "/copy").code)
        assertFalse(fs.has("/root/copy/loop"))
        assertEquals("deep", fs.read("/root/dir/loop/deep.txt"))
    }

    @Test
    fun renameFallbackDoesNotCopyDirectorySymlinks() {
        fs.write("/root/dir/loop/deep.txt", "deep")
        provider.dirSymlinks += "/root/dir/loop"
        assertDeniedWithoutChanges { rename("/dir/loop", "/moved") }
    }

    @Test
    fun renameFallbackMovesDirectoryTree() {
        assertEquals(250, rename("/dir", "/moved").code)
        assertEquals("inner", fs.read("/root/moved/inner.txt"))
        assertTrue(fs.isDir("/root/moved/sub"))
        assertFalse(fs.has("/root/dir"))
    }

    @Test
    fun renameFallbackKeepsSourceWithUnlistedEntries() {
        fs.write("/root/dir/hidden-entry", "unlisted")
        fs.hiddenNames += "hidden-entry"
        assertEquals(550, rename("/dir", "/moved").code)
        assertEquals("unlisted", fs.read("/root/dir/hidden-entry"))
    }
}
