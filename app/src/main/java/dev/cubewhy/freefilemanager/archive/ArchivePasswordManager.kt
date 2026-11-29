package dev.cubewhy.freefilemanager.archive

import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap

class ArchivePasswordRequiredException(
    val wrongPassword: Boolean,
    message: String = if (wrongPassword) "Incorrect archive password" else "Archive password required",
    cause: Throwable? = null
) : IOException(message, cause)

class ArchivePasswordCancelledException :
    CancellationException("Archive password input cancelled")

data class ArchivePasswordPrompt(
    val hostUri: VfsUri,
    val archiveName: String,
    val wrongPassword: Boolean,
    internal val deferred: CompletableDeferred<String?>
)

object ArchivePasswordManager {
    private val promptMutex = Mutex()
    private val sessionPasswords = ConcurrentHashMap<VfsUri, CharArray>()

    private val _pendingPrompt = MutableStateFlow<ArchivePasswordPrompt?>(null)
    val pendingPrompt: StateFlow<ArchivePasswordPrompt?> = _pendingPrompt.asStateFlow()

    fun getPassword(hostUri: VfsUri): String? {
        return sessionPasswords[hostUri]?.let { String(it) }
    }

    fun rememberPassword(hostUri: VfsUri, password: String) {
        val previous = sessionPasswords.put(hostUri, password.toCharArray())
        previous?.let { Arrays.fill(it, '\u0000') }
    }

    fun forgetPassword(hostUri: VfsUri) {
        sessionPasswords.remove(hostUri)?.let { Arrays.fill(it, '\u0000') }
    }

    fun clearSession() {
        cancelPrompt()
        val iterator = sessionPasswords.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            Arrays.fill(entry.value, '\u0000')
            iterator.remove()
        }
    }

    suspend fun requestPassword(
        hostUri: VfsUri,
        archiveName: String,
        wrongPassword: Boolean,
        rejectedPassword: String?
    ): String? = promptMutex.withLock {
        val cached = getPassword(hostUri)
        if (cached != null && cached != rejectedPassword) {
            return cached
        }

        val deferred = CompletableDeferred<String?>()
        _pendingPrompt.value = ArchivePasswordPrompt(
            hostUri = hostUri,
            archiveName = archiveName,
            wrongPassword = wrongPassword,
            deferred = deferred
        )
        return try {
            deferred.await()
        } finally {
            if (_pendingPrompt.value?.deferred === deferred) {
                _pendingPrompt.value = null
            }
        }
    }

    fun submitPassword(password: String) {
        val prompt = _pendingPrompt.value ?: return
        _pendingPrompt.value = null
        prompt.deferred.complete(password)
    }

    fun cancelPrompt() {
        val prompt = _pendingPrompt.value ?: return
        _pendingPrompt.value = null
        prompt.deferred.complete(null)
    }
}