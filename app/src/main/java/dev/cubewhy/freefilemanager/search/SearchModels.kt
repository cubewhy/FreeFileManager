package dev.cubewhy.freefilemanager.search

import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri

enum class NameMatchMode {
    CONTAINS,
    STARTS_WITH,
    ENDS_WITH,
    EXACT,
    WILDCARD,
    REGEX
}

data class SearchRequest(
    val rootUri: VfsUri,
    val nameQuery: String,
    val nameMatchMode: NameMatchMode = NameMatchMode.CONTAINS,
    val includeSubdirectories: Boolean = true,
    val nameMatchCase: Boolean = false,
    val contentQuery: String = "",
    val contentUseRegex: Boolean = false,
    val contentMatchCase: Boolean = false,
    val includeHidden: Boolean = true
)

data class SearchHit(
    val node: VfsNode,
    val relativePath: String,
    val matchLineNumber: Int? = null,
    val matchPreview: String? = null
)

data class SearchProgressState(
    val isRunning: Boolean = false,
    val scannedCount: Int = 0,
    val hits: List<SearchHit> = emptyList(),
    val elapsedMs: Long = 0L,
    val error: String? = null
)