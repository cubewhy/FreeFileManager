package dev.cubewhy.freefilemanager.server

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPathGuardTest {
    private val guard = ServerPathGuard(
        vfsManager = VfsManager(),
        config = ServerConfig(rootUri = VfsUri.local("/tmp/ffm-root"))
    )

    @Test
    fun overlapsDetectsEqualAncestorAndDescendantPaths() {
        assertTrue(guard.overlaps("/a", "/a"))
        assertTrue(guard.overlaps("/a/b", "/a"))
        assertTrue(guard.overlaps("/a", "/a/b/a"))
        assertTrue(guard.overlaps("/", "/a"))
        assertTrue(guard.overlaps("/a", "/"))
    }

    @Test
    fun overlapsDoesNotMatchSiblingOrPrefixTrapPaths() {
        assertFalse(guard.overlaps("/a", "/b"))
        assertFalse(guard.overlaps("/a", "/ab"))
        assertFalse(guard.overlaps("/ab", "/a"))
        assertFalse(guard.overlaps("/a/b", "/a/bc"))
    }
}
