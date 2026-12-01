package dev.cubewhy.freefilemanager.util

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.remote.SshAuthCancelledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale

enum class ChecksumAlgorithm(
    val displayName: String,
    val jcaName: String,
    val hexLength: Int
) {
    MD5("MD5", "MD5", 32),
    SHA1("SHA-1", "SHA-1", 40),
    SHA256("SHA-256", "SHA-256", 64),
    SHA512("SHA-512", "SHA-512", 128);

    companion object {
        fun fromHexLength(length: Int): ChecksumAlgorithm? =
            entries.firstOrNull { it.hexLength == length }
    }
}

data class ChecksumResult(
    val hex: String,
    val computedRemotely: Boolean
)

object ChecksumCalculator {
    private const val BUFFER_SIZE = 64 * 1024
    private const val PROGRESS_STEP_BYTES = 256 * 1024L
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    suspend fun calculate(
        vfsManager: VfsManager,
        node: VfsNode,
        algorithm: ChecksumAlgorithm,
        preferRemote: Boolean,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): ChecksumResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()

        if (preferRemote) {
            val remoteHex = try {
                vfsManager.calculateRemoteChecksum(node.uri, algorithm)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SshAuthCancelledException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (remoteHex != null) {
                return@withContext ChecksumResult(
                    hex = remoteHex.lowercase(Locale.US),
                    computedRemotely = true
                )
            }
        }

        val digest = MessageDigest.getInstance(algorithm.jcaName)
        val buffer = ByteArray(BUFFER_SIZE)
        val totalBytes = node.size.coerceAtLeast(0L)
        var bytesRead = 0L
        var lastReported = 0L

        onProgress(0L, totalBytes)
        vfsManager.openInputStream(node.uri).use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
                bytesRead += read
                if (bytesRead - lastReported >= PROGRESS_STEP_BYTES) {
                    lastReported = bytesRead
                    onProgress(bytesRead, totalBytes)
                }
            }
        }
        onProgress(bytesRead, totalBytes)

        ChecksumResult(
            hex = digest.digest().toLowerHex(),
            computedRemotely = false
        )
    }

    fun normalizeExpectedHash(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""

        // Support pasting full output lines from *sum tools (e.g. "<hash>  filename")
        val firstToken = trimmed
            .substringBefore(' ')
            .substringBefore('\t')
            .trim()
            .removePrefix("\\")
        val cleaned = firstToken.replace(":", "").replace("-", "")
        if (isHexString(cleaned) && ChecksumAlgorithm.fromHexLength(cleaned.length) != null) {
            return cleaned.lowercase(Locale.US)
        }

        val compact = trimmed.replace(":", "").replace("-", "")
        return compact.lowercase(Locale.US)
    }

    fun isHexString(value: String): Boolean =
        value.isNotEmpty() && value.all { ch ->
            ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
        }

    private fun ByteArray.toLowerHex(): String {
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }
}