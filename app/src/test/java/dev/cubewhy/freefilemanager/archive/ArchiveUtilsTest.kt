package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.task.ConflictAction
import dev.cubewhy.freefilemanager.task.ConflictSession
import dev.cubewhy.freefilemanager.vfs.FileName
import dev.cubewhy.freefilemanager.vfs.MemoryVfsProvider
import dev.cubewhy.freefilemanager.vfs.VfsManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private val fs = MemoryVfsProvider().apply { mkdirs("/out") }
    private val vfs = VfsManager().apply { register(fs) }

    private fun names(): List<String> =
        runBlocking { vfs.list(fs.uri("/out")).map { it.name }.sorted() }

    /** Writes [content] as `/out/[name]` through the archive output path and returns the result. */
    private fun writeArchive(
        content: String,
        name: String = "backup.tar.zst",
        splitSizeBytes: Long? = null,
        policy: ConflictAction?
    ) = runBlocking {
        val source = File.createTempFile("archive", ".bin").apply {
            deleteOnExit()
            writeText(content)
        }
        try {
            ArchiveUtils.writeFileToVfsWithOptionalSplit(
                sourceFile = source,
                targetDir = fs.uri("/out"),
                archiveFileName = FileName.of(name),
                splitSizeBytes = splitSizeBytes,
                vfsManager = vfs,
                conflictSession = policy?.let { ConflictSession(batchPolicy = it) }
            )
        } finally {
            source.delete()
        }
    }

    @Test
    fun skipKeepsExistingArchive() {
        fs.write("/out/backup.tar.zst", "old")

        val result = writeArchive("new", policy = ConflictAction.SKIP)

        assertNull(result)
        assertEquals("old", fs.read("/out/backup.tar.zst"))
        assertEquals(listOf("backup.tar.zst"), names())
    }

    @Test
    fun autoRenameWritesBesideExistingArchive() {
        fs.write("/out/backup.tar.zst", "old")

        val result = writeArchive("new", policy = ConflictAction.AUTO_RENAME)

        assertEquals(fs.uri("/out/backup.tar (1).zst"), result)
        assertEquals("old", fs.read("/out/backup.tar.zst"))
        assertEquals("new", fs.read("/out/backup.tar (1).zst"))
    }

    @Test
    fun overwriteReplacesExistingArchive() {
        fs.write("/out/backup.tar.zst", "old")

        val result = writeArchive("new", policy = ConflictAction.OVERWRITE)

        assertEquals(fs.uri("/out/backup.tar.zst"), result)
        assertEquals("new", fs.read("/out/backup.tar.zst"))
        assertEquals(listOf("backup.tar.zst"), names())
    }

    @Test
    fun overwriteWithFewerSplitPartsDeletesStaleParts() {
        for (i in 1..3) fs.write("/out/backup.tar.zst.00$i", "old$i")
        val content = "x".repeat(1000) + "y".repeat(500)

        val result = writeArchive(content, splitSizeBytes = 1000L, policy = ConflictAction.OVERWRITE)

        assertEquals(fs.uri("/out/backup.tar.zst.001"), result)
        assertEquals(listOf("backup.tar.zst.001", "backup.tar.zst.002"), names())
        assertEquals(content, fs.read("/out/backup.tar.zst.001") + fs.read("/out/backup.tar.zst.002"))
        assertFalse(fs.has("/out/backup.tar.zst.003"))
    }

    @Test
    fun overwriteSplitSetWithPlainArchiveDeletesAllParts() {
        for (i in 1..3) fs.write("/out/backup.tar.zst.00$i", "old$i")

        val result = writeArchive("small", splitSizeBytes = 1000L, policy = ConflictAction.OVERWRITE)

        assertEquals(fs.uri("/out/backup.tar.zst"), result)
        assertEquals(listOf("backup.tar.zst"), names())
        assertEquals("small", fs.read("/out/backup.tar.zst"))
    }

    @Test
    fun overwritePlainArchiveWithSplitSetDeletesPlainFile() {
        fs.write("/out/backup.tar.zst", "old")
        val content = "z".repeat(1500)

        writeArchive(content, splitSizeBytes = 1000L, policy = ConflictAction.OVERWRITE)

        assertEquals(listOf("backup.tar.zst.001", "backup.tar.zst.002"), names())
    }

    @Test
    fun skipKeepsExistingSplitSetWhenOnlyPartsExist() {
        for (i in 1..3) fs.write("/out/backup.tar.zst.00$i", "old$i")
        val before = fs.snapshot()

        val result = writeArchive("small", policy = ConflictAction.SKIP)

        assertNull(result)
        assertEquals(before, fs.snapshot())
    }

    @Test
    fun autoRenameAvoidsNamesTakenBySplitParts() {
        fs.write("/out/backup.tar.zst.001", "old")
        fs.write("/out/backup.tar (1).zst.001", "old")

        val result = writeArchive("new", policy = ConflictAction.AUTO_RENAME)

        assertEquals(fs.uri("/out/backup.tar (2).zst"), result)
        assertEquals("new", fs.read("/out/backup.tar (2).zst"))
        assertEquals("old", fs.read("/out/backup.tar.zst.001"))
        assertEquals("old", fs.read("/out/backup.tar (1).zst.001"))
    }

    @Test
    fun overwriteLeavesUnrelatedSimilarNamesAlone() {
        fs.write("/out/backup.tar.zst.002", "stale")
        fs.write("/out/backup.tar.zst.0003", "unrelated")
        fs.write("/out/backup.tar.zst.bak", "unrelated")
        fs.write("/out/backup.tar.zst.000", "unrelated")

        writeArchive("new", policy = ConflictAction.OVERWRITE)

        assertEquals(
            listOf("backup.tar.zst", "backup.tar.zst.000", "backup.tar.zst.0003", "backup.tar.zst.bak"),
            names()
        )
    }

    @Test
    fun withoutConflictSessionOverwritesAndCleansUp() {
        for (i in 1..3) fs.write("/out/backup.tar.zst.00$i", "old$i")

        writeArchive("y".repeat(1500), splitSizeBytes = 1000L, policy = null)

        assertEquals(listOf("backup.tar.zst.001", "backup.tar.zst.002"), names())
    }

    @Test
    fun splitPartIndexOnlyMatchesGeneratedNames() {
        val name = FileName.of("a.zip")
        assertEquals(1, ArchiveUtils.splitPartIndex(name, "a.zip.001"))
        assertEquals(1234, ArchiveUtils.splitPartIndex(name, "a.zip.1234"))
        for (other in listOf("a.zip", "a.zip.01", "a.zip.000", "a.zip.0001", "a.zip.00a", "b.zip.001")) {
            assertNull(other, ArchiveUtils.splitPartIndex(name, other))
        }
    }
}
