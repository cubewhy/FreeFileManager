package dev.cubewhy.freefilemanager.task

import dev.cubewhy.freefilemanager.vfs.FileName
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.CompletableDeferred

enum class ConflictAction {
    OVERWRITE,
    SKIP,
    AUTO_RENAME,
    CUSTOM_RENAME,
    KEEP_NEWER,
    SKIP_IF_IDENTICAL
}

data class ConflictDecision(
    val action: ConflictAction,
    val applyToAll: Boolean = false,
    val customName: String? = null
)

data class ConflictPrompt(
    val source: VfsNode,
    val destination: VfsNode,
    val suggestedAutoRename: String,
    val contentDiffersNote: Boolean = false,
    internal val deferred: CompletableDeferred<ConflictDecision>
)

sealed interface ResolvedConflict {
    data object Skip : ResolvedConflict
    data object Overwrite : ResolvedConflict
    data class Rename(val newName: FileName) : ResolvedConflict
}

/** [batchPolicy] pre-answers every conflict as if "apply to all" had been chosen; null asks the user. */
class ConflictSession(private var batchPolicy: ConflictAction? = null) {

    suspend fun resolve(
        source: VfsNode,
        destination: VfsNode,
        suggestedAutoRename: String,
        isIdentical: suspend () -> Boolean
    ): ResolvedConflict {
        var pendingPolicy = batchPolicy
        var contentDiffersNote = false

        while (true) {
            val decision = if (pendingPolicy != null) {
                ConflictDecision(action = pendingPolicy, applyToAll = true)
            } else {
                FileTaskManager.requestConflictDecision(
                    source = source,
                    destination = destination,
                    suggestedAutoRename = suggestedAutoRename,
                    contentDiffersNote = contentDiffersNote
                )
            }

            if (decision.applyToAll && decision.action != ConflictAction.CUSTOM_RENAME) {
                batchPolicy = decision.action
            }

            when (decision.action) {
                ConflictAction.OVERWRITE -> return ResolvedConflict.Overwrite
                ConflictAction.SKIP -> return ResolvedConflict.Skip
                ConflictAction.AUTO_RENAME -> return ResolvedConflict.Rename(FileName.of(suggestedAutoRename))
                ConflictAction.CUSTOM_RENAME -> {
                    val parsed = decision.customName?.trim()?.let(FileName::ofOrNull)
                    if (parsed != null) {
                        return ResolvedConflict.Rename(parsed)
                    }
                    pendingPolicy = null
                }
                ConflictAction.KEEP_NEWER -> {
                    return if (source.lastModified > destination.lastModified) {
                        ResolvedConflict.Overwrite
                    } else {
                        ResolvedConflict.Skip
                    }
                }
                ConflictAction.SKIP_IF_IDENTICAL -> {
                    if (isIdentical()) {
                        return ResolvedConflict.Skip
                    }
                    pendingPolicy = null
                    contentDiffersNote = true
                }
            }
        }
    }
}
