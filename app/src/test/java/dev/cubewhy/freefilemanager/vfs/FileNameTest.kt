package dev.cubewhy.freefilemanager.vfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FileNameTest {
    @Test
    fun acceptsSingleValidComponents() {
        for (valid in listOf("a", "foo.txt", ".hidden", "..hidden", "50%off.zip", "中文 文件.tar.gz")) {
            val parsed = FileName.of(valid)
            assertEquals(valid, parsed.value)
            assertEquals(parsed, FileName.ofOrNull(valid))
        }
    }

    @Test
    fun rejectsUnsafeComponents() {
        for (invalid in listOf("", ".", "..", "a/b", "/a", "a/", "a\\b", "..\\x", "foo\u0000bar")) {
            assertNull("Expected null for '$invalid'", FileName.ofOrNull(invalid))
            assertThrows(IllegalArgumentException::class.java) { FileName.of(invalid) }
        }
    }

    @Test
    fun pathOrNullParsesSafeRelativePathsAndRejectsEscapes() {
        assertEquals(
            listOf(FileName.of("a"), FileName.of("b"), FileName.of("c.txt")),
            FileName.pathOrNull("a/b/c.txt")
        )
        assertNull(FileName.pathOrNull(""))
        assertNull(FileName.pathOrNull("../evil"))
        assertNull(FileName.pathOrNull("a/../evil"))
        assertNull(FileName.pathOrNull("a/./b"))
        assertNull(FileName.pathOrNull("a//b"))
        assertNull(FileName.pathOrNull("/abs/path"))
        assertNull(FileName.pathOrNull("a\\b"))
    }
}
