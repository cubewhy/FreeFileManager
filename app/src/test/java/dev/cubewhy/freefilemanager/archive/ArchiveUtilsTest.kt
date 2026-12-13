package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.FileName
import dev.cubewhy.freefilemanager.vfs.MemoryVfsProvider
import dev.cubewhy.freefilemanager.vfs.VfsManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Locale

class ArchiveUtilsTest {
    private lateinit var originalLocale: Locale

    @Before
    fun rememberLocale() {
        originalLocale = Locale.getDefault()
    }

    @After
    fun restoreLocale() {
        Locale.setDefault(originalLocale)
    }

    @Test
    fun normalizeEntryPathDropsHarmlessSegments() {
        assertEquals("a/b", ArchiveUtils.normalizeEntryPath("./a/b"))
        assertEquals("a/b", ArchiveUtils.normalizeEntryPath("a/./b/"))
        assertEquals("a/b", ArchiveUtils.normalizeEntryPath("/a//b"))
        assertEquals("dir/file", ArchiveUtils.normalizeEntryPath("dir\\file"))
        assertEquals("dir/sub/file", ArchiveUtils.normalizeEntryPath(".\\dir\\sub/file"))
    }

    @Test
    fun normalizeEntryPathReturnsNullWhenNothingRemains() {
        for (empty in listOf("", "/", "./", ".", "\\", "././")) {
            assertNull(empty, ArchiveUtils.normalizeEntryPath(empty))
        }
    }

    @Test
    fun normalizeEntryPathKeepsTraversalSoItIsStillRejected() {
        for ((raw, expected) in listOf(
            "../evil" to "../evil",
            "..\\evil" to "../evil",
            "a/../../evil" to "a/../../evil",
            "./..\\evil" to "../evil"
        )) {
            val normalized = ArchiveUtils.normalizeEntryPath(raw)
            assertEquals(raw, expected, normalized)
            // ArchiveVfsProvider hides entries whose path is not a chain of FileNames.
            assertNull(raw, FileName.pathOrNull(normalized!!))
        }
    }

    @Test
    fun splitPartNamesUseAsciiDigitsAndKeepPercentSigns() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        val name = FileName.of("50%off.zip")
        assertEquals("50%off.zip.001", ArchiveUtils.splitPartName(name, 1).value)
        assertEquals("50%off.zip.012", ArchiveUtils.splitPartName(name, 12).value)
        assertEquals("50%off.zip.1234", ArchiveUtils.splitPartName(name, 1234).value)
    }

    @Test
    fun writeFileWithSplitNamesPartsLocaleIndependently() = runBlocking {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        val fs = MemoryVfsProvider().apply { mkdirs("/out") }
        val vfs = VfsManager().apply { register(fs) }
        val content = (0 until 2500).map { 'a' + it % 26 }.joinToString("")
        val source = File.createTempFile("split", ".bin").apply {
            deleteOnExit()
            writeText(content)
        }
        try {
            val first = ArchiveUtils.writeFileToVfsWithOptionalSplit(
                sourceFile = source,
                targetDir = fs.uri("/out"),
                archiveFileName = FileName.of("50%off.zip"),
                splitSizeBytes = 1000L,
                vfsManager = vfs
            )

            assertEquals(fs.uri("/out/50%off.zip.001"), first)
            val names = vfs.list(fs.uri("/out")).map { it.name }.sorted()
            assertEquals(listOf("50%off.zip.001", "50%off.zip.002", "50%off.zip.003"), names)
            assertEquals(content, names.joinToString("") { fs.read("/out/$it")!! })
        } finally {
            source.delete()
        }
    }
}
