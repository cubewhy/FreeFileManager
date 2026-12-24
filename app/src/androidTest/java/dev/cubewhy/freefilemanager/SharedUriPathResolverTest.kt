package dev.cubewhy.freefilemanager

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.cubewhy.freefilemanager.util.SharedUriPathResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

class TestNullFdProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String = "text/plain"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        return AssetFileDescriptor(null, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        return if (uri.lastPathSegment == "fallback.txt") {
            val file = File(requireNotNull(context).cacheDir, "ffm_null_fd_fallback.txt").apply {
                writeText("hello")
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            null
        }
    }
}

@RunWith(AndroidJUnit4::class)
class SharedUriPathResolverTest {

    private val authority = "dev.cubewhy.freefilemanager.test.nullfd"
    private val nullFdUri = Uri.parse("content://$authority/sample.txt")
    private val fallbackUri = Uri.parse("content://$authority/fallback.txt")

    @Test
    fun openInputStream_withNullParcelFileDescriptor_reproducesNpe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertThrows(NullPointerException::class.java) {
            context.contentResolver.openInputStream(nullFdUri)
        }
    }

    @Test
    fun openSafeInputStream_withNullParcelFileDescriptor_throwsIOException() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertThrows(IOException::class.java) {
            SharedUriPathResolver.openSafeInputStream(context, nullFdUri)
        }
    }

    @Test
    fun openSafeInputStream_withNullAssetFd_fallsBackToOpenFileDescriptor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val content = SharedUriPathResolver.openSafeInputStream(context, fallbackUri)
            .bufferedReader()
            .use { it.readText() }
        assertEquals("hello", content)
    }
}
