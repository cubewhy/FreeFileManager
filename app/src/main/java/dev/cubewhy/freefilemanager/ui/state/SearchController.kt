package dev.cubewhy.freefilemanager.ui.state

import android.app.Application
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.search.SearchHistoryStore
import dev.cubewhy.freefilemanager.search.SearchHit
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.search.VfsSearchEngine
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.viewer.FileOpener
import dev.cubewhy.freefilemanager.viewer.FileOpenerRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.regex.PatternSyntaxException

data class SearchUiState(
    val isVisible: Boolean = false,
    val history: List<String> = emptyList(),
    val progress: SearchProgressState = SearchProgressState()
)

class SearchController internal constructor(
    private val application: Application,
    private val vfsManager: VfsManager,
    private val fileOpenerRegistry: FileOpenerRegistry,
    private val scope: CoroutineScope,
    private val onNavigate: (uri: VfsUri, highlightUri: VfsUri?) -> Unit,
    private val onClearFilter: () -> Unit,
    private val onOpenWithOpener: (VfsNode, FileOpener) -> Unit,
    private val onShowOpenWithDialog: (VfsNode) -> Unit,
    private val onEmitString: (Int) -> Unit
) {
    private val searchEngine = VfsSearchEngine(vfsManager)
    private val historyStore = SearchHistoryStore(application)
    private var searchJob: Job? = null

    private val _state = MutableStateFlow(
        SearchUiState(history = historyStore.load())
    )
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    fun open() {
        _state.update {
            it.copy(
                isVisible = true,
                history = historyStore.load()
            )
        }
    }

    fun close() {
        stop()
        _state.update { it.copy(isVisible = false) }
    }

    fun start(request: SearchRequest) {
        stop()
        val recordedQuery = request.nameQuery.ifBlank { request.contentQuery }
        val updatedHistory = historyStore.record(recordedQuery)
        _state.update {
            it.copy(
                history = updatedHistory,
                progress = SearchProgressState(isRunning = true)
            )
        }
        searchJob = scope.launch {
            runCatching {
                searchEngine.search(request).collect { progress ->
                    _state.update { it.copy(progress = progress) }
                }
            }.onFailure { err ->
                val msg = if (err is PatternSyntaxException) {
                    application.getString(R.string.search_invalid_regex)
                } else {
                    err.message ?: "Error"
                }
                _state.update {
                    it.copy(progress = it.progress.copy(isRunning = false, error = msg))
                }
            }
        }
    }

    fun stop() {
        searchJob?.cancel()
        searchJob = null
        _state.update {
            it.copy(progress = it.progress.copy(isRunning = false))
        }
    }

    fun removeHistoryItem(query: String) {
        val updated = historyStore.remove(query)
        _state.update { it.copy(history = updated) }
    }

    fun clearHistory() {
        historyStore.clear()
        _state.update { it.copy(history = emptyList()) }
    }

    fun openHit(hit: SearchHit) {
        val node = hit.node
        if (node.isBrokenSymlink) {
            onEmitString(R.string.msg_broken_symlink)
            return
        }
        if (node.isDirectory || node.isParentEntry) {
            close()
            onNavigate(node.uri, null)
            return
        }
        val opener = fileOpenerRegistry.findDefaultOpener(node)
        if (opener != null) {
            onOpenWithOpener(node, opener)
        } else {
            onShowOpenWithDialog(node)
        }
    }

    fun locateHit(hit: SearchHit) {
        stop()
        val targetDir = vfsManager.parentOf(hit.node.uri) ?: hit.node.uri
        _state.update { it.copy(isVisible = false) }
        onClearFilter()
        onNavigate(targetDir, hit.node.uri)
    }
}