package dev.cubewhy.freefilemanager.vfs.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SshPromptField(
    val prompt: String,
    val echo: Boolean
)

data class SshChallenge(
    val fields: List<SshPromptField>,
    val deferred: CompletableDeferred<Array<String>?>
)

data class SshAuthSessionState(
    val host: String,
    val logs: List<String> = emptyList(),
    val activeChallenge: SshChallenge? = null,
    val isVisible: Boolean = false,
    val onCancel: () -> Unit
)

object SshAuthInteractionManager {
    private val _session = MutableStateFlow<SshAuthSessionState?>(null)
    val session: StateFlow<SshAuthSessionState?> = _session.asStateFlow()

    fun begin(host: String, onCancel: () -> Unit): SshAuthSessionState {
        val state = SshAuthSessionState(host = host, onCancel = onCancel)
        _session.value = state
        return state
    }

    fun appendLog(text: String, showImmediately: Boolean = false) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        _session.update { current ->
            current?.copy(
                logs = current.logs + trimmed,
                isVisible = current.isVisible || showImmediately
            )
        }
    }

    fun revealIfActive() {
        _session.update { current ->
            if (current != null && current.logs.isNotEmpty()) current.copy(isVisible = true)
            else current
        }
    }

    fun setChallenge(fields: List<SshPromptField>): CompletableDeferred<Array<String>?> {
        val deferred = CompletableDeferred<Array<String>?>()
        _session.update { current ->
            current?.copy(
                activeChallenge = SshChallenge(fields, deferred),
                isVisible = true
            )
        }
        return deferred
    }

    fun submitChallenge(answers: Array<String>) {
        val current = _session.value ?: return
        val challenge = current.activeChallenge ?: return
        _session.update { it?.copy(activeChallenge = null) }
        challenge.deferred.complete(answers)
    }

    fun cancelCurrent() {
        val current = _session.value ?: return
        _session.value = null
        current.activeChallenge?.deferred?.complete(null)
        current.onCancel()
    }

    fun finish(token: SshAuthSessionState) {
        _session.update { current ->
            if (current?.onCancel === token.onCancel) null else current
        }
    }
}