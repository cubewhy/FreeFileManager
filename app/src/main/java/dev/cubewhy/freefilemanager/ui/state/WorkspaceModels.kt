package dev.cubewhy.freefilemanager.ui.state

import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri

enum class WorkspaceLayoutMode {
    DUAL_PANE,
    TABBED
}

enum class PendingOpType {
    COPY,
    MOVE
}

data class PendingFileOperation(
    val id: Long,
    val type: PendingOpType,
    val sourceDir: VfsUri,
    val items: List<VfsNode>
)

data class PendingQueueState(
    val items: List<PendingFileOperation> = emptyList(),
    private val nextId: Long = 1L
) {
    val isEmpty: Boolean get() = items.isEmpty()
    val totalNodeCount: Int get() = items.sumOf { it.items.size }
    val batchCount: Int get() = items.size

    /**
     * Appends a copy/move batch to the queue. Any previously queued entry for the same
     * item URI is removed first so the latest operation wins without duplicate work.
     */
    fun enqueue(
        type: PendingOpType,
        sourceDir: VfsUri,
        nodes: List<VfsNode>
    ): PendingQueueState {
        if (nodes.isEmpty()) return this
        val newUris = nodes.map { it.uri }.toSet()
        val deduped = items.mapNotNull { op ->
            val remaining = op.items.filterNot { it.uri in newUris }
            if (remaining.isEmpty()) null else op.copy(items = remaining)
        }
        val operation = PendingFileOperation(
            id = nextId,
            type = type,
            sourceDir = sourceDir,
            items = nodes
        )
        return copy(items = deduped + operation, nextId = nextId + 1L)
    }

    fun remove(operationId: Long): PendingQueueState {
        return copy(items = items.filterNot { it.id == operationId })
    }

    fun removeNode(operationId: Long, nodeUri: VfsUri): PendingQueueState {
        val nextItems = items.mapNotNull { op ->
            if (op.id != operationId) {
                op
            } else {
                val remaining = op.items.filterNot { it.uri == nodeUri }
                if (remaining.isEmpty()) null else op.copy(items = remaining)
            }
        }
        return copy(items = nextItems)
    }

    fun clear(): PendingQueueState = copy(items = emptyList())
}

fun VfsUri.tabDisplayTitle(): String {
    val trimmed = displayPath().trimEnd('/')
    if (trimmed.isEmpty()) return "/"
    return trimmed.substringAfterLast('/').ifEmpty { trimmed }
}