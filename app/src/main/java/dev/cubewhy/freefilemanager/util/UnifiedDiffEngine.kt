package dev.cubewhy.freefilemanager.util

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

enum class DiffLineKind {
    HEADER,
    HUNK,
    CONTEXT,
    ADD,
    DELETE,
    NOTE
}

data class DiffLine(
    val kind: DiffLineKind,
    val oldLineNo: Int? = null,
    val newLineNo: Int? = null,
    val text: String
)

sealed interface DiffComputationResult {
    data class Ready(
        val lines: List<DiffLine>,
        val addedCount: Int,
        val removedCount: Int,
        val truncated: Boolean,
        val truncationReason: String? = null
    ) : DiffComputationResult {
        fun toUnifiedDiffText(): String = buildString {
            for (line in lines) {
                when (line.kind) {
                    DiffLineKind.HEADER,
                    DiffLineKind.HUNK -> appendLine(line.text)
                    DiffLineKind.CONTEXT -> append(' ').appendLine(line.text)
                    DiffLineKind.ADD -> append('+').appendLine(line.text)
                    DiffLineKind.DELETE -> append('-').appendLine(line.text)
                    DiffLineKind.NOTE -> appendLine(line.text)
                }
            }
        }.trimEnd('\n')
    }

    data object Identical : DiffComputationResult
    data class Binary(val bytesEqual: Boolean) : DiffComputationResult
}

object UnifiedDiffEngine {
    const val CONTEXT_LINES = 3
    private const val BINARY_PROBE_BYTES = 8 * 1024
    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val MAX_FILE_BYTES_FOR_DIFF = 16 * 1024 * 1024L
    private const val MAX_LINES_PER_FILE = 50_000
    private const val MAX_MIDDLE_LINES = 12_000
    private const val MAX_EDIT_DISTANCE = 4_000
    private const val MAX_OUTPUT_LINES = 10_000

    private sealed interface EditOp {
        val line: String
        data class Equal(override val line: String) : EditOp
        data class Delete(override val line: String) : EditOp
        data class Insert(override val line: String) : EditOp
    }

    suspend fun compute(
        vfsManager: VfsManager,
        first: VfsNode,
        second: VfsNode
    ): DiffComputationResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()

        val probeA = isBinaryProbe(vfsManager, first)
        val probeB = isBinaryProbe(vfsManager, second)
        if (probeA || probeB) {
            val equal = if (first.size >= 0L && second.size >= 0L && first.size != second.size) {
                false
            } else {
                streamsEqual(vfsManager, first, second)
            }
            return@withContext DiffComputationResult.Binary(bytesEqual = equal)
        }

        if (first.size == second.size && streamsEqual(vfsManager, first, second)) {
            return@withContext DiffComputationResult.Identical
        }

        var truncated = false
        var truncationReason: String? = null
        val tooLarge = (first.size > MAX_FILE_BYTES_FOR_DIFF) || (second.size > MAX_FILE_BYTES_FOR_DIFF)
        if (tooLarge) {
            truncated = true
            truncationReason = "size"
        }

        val [linesA, hitLimitA] = readLinesBounded(vfsManager, first)
        val [linesB, hitLimitB] = readLinesBounded(vfsManager, second)
        if (hitLimitA || hitLimitB) {
            truncated = true
            if (truncationReason == null) truncationReason = "lines"
        }

        if (linesA == linesB && !truncated) {
            return@withContext DiffComputationResult.Identical
        }

        val totalA = linesA.size
        val totalB = linesB.size
        var prefix = 0
        while (prefix < totalA && prefix < totalB && linesA[prefix] == linesB[prefix]) {
            prefix++
        }

        var suffix = 0
        while (
            suffix < (totalA - prefix) &&
            suffix < (totalB - prefix) &&
            linesA[totalA - 1 - suffix] == linesB[totalB - 1 - suffix]
        ) {
            suffix++
        }

        val midA = linesA.subList(prefix, totalA - suffix)
        val midB = linesB.subList(prefix, totalB - suffix)

        val midOps: List<EditOp> = if (midA.size + midB.size > MAX_MIDDLE_LINES) {
            truncated = true
            truncationReason = "complexity"
            buildFallbackBlock(midA, midB)
        } else {
            val myers = myersDiff(midA, midB)
            if (myers == null) {
                truncated = true
                truncationReason = "complexity"
                buildFallbackBlock(midA, midB)
            } else {
                myers
            }
        }

        val allOps = ArrayList<EditOp>(prefix + midOps.size + suffix)
        for (i in 0 until prefix) {
            allOps.add(EditOp.Equal(linesA[i]))
        }
        allOps.addAll(midOps)
        for (i in 0 until suffix) {
            allOps.add(EditOp.Equal(linesA[totalA - suffix + i]))
        }

        val result = buildUnifiedHunks(
            firstName = first.name,
            secondName = second.name,
            ops = allOps,
            truncated = truncated,
            truncationReason = truncationReason
        )
        result
    }

    private suspend fun isBinaryProbe(vfsManager: VfsManager, node: VfsNode): Boolean {
        val buf = ByteArray(BINARY_PROBE_BYTES)
        vfsManager.openInputStream(node.uri).use { input ->
            val read = input.read(buf)
            for (i in 0 until read.coerceAtLeast(0)) {
                if (buf[i] == 0.toByte()) return true
            }
        }
        return false
    }

    private suspend fun streamsEqual(
        vfsManager: VfsManager,
        first: VfsNode,
        second: VfsNode
    ): Boolean {
        val bufA = ByteArray(STREAM_BUFFER_SIZE)
        val bufB = ByteArray(STREAM_BUFFER_SIZE)
        vfsManager.openInputStream(first.uri).use { inA ->
            vfsManager.openInputStream(second.uri).use { inB ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val rA = inA.read(bufA)
                    val rB = inB.read(bufB)
                    if (rA != rB) return false
                    if (rA == -1) return true
                    for (i in 0 until rA) {
                        if (bufA[i] != bufB[i]) return false
                    }
                }
            }
        }
    }

    private suspend fun readLinesBounded(
        vfsManager: VfsManager,
        node: VfsNode
    ): Pair<List<String>, Boolean> {
        val lines = ArrayList<String>()
        var bytesRead = 0L
        var hitLimit = false
        vfsManager.openInputStream(node.uri).use { raw ->
            BufferedReader(InputStreamReader(raw, StandardCharsets.UTF_8), STREAM_BUFFER_SIZE).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (lines.size >= MAX_LINES_PER_FILE || bytesRead >= MAX_FILE_BYTES_FOR_DIFF) {
                        hitLimit = true
                        break
                    }
                    val line = reader.readLine() ?: break
                    lines.add(line)
                    bytesRead += line.length + 1L
                }
            }
        }
        return lines to hitLimit
    }

    private fun buildFallbackBlock(midA: List<String>, midB: List<String>): List<EditOp> {
        val half = (MAX_OUTPUT_LINES / 2).coerceAtLeast(100)
        val ops = ArrayList<EditOp>()
        val takeA = midA.size.coerceAtMost(half)
        val takeB = midB.size.coerceAtMost(half)
        for (i in 0 until takeA) ops.add(EditOp.Delete(midA[i]))
        for (i in 0 until takeB) ops.add(EditOp.Insert(midB[i]))
        return ops
    }

    /**
     * Myers O((N+M)D) diff returning null if edit distance exceeds [MAX_EDIT_DISTANCE].
     */
    private suspend fun myersDiff(a: List<String>, b: List<String>): List<EditOp>? {
        val n = a.size
        val m = b.size
        if (n == 0) return b.map { EditOp.Insert(it) }
        if (m == 0) return a.map { EditOp.Delete(it) }

        val maxD = (n + m).coerceAtMost(MAX_EDIT_DISTANCE)
        val offset = maxD
        val v = IntArray(2 * maxD + 1)
        val trace = ArrayList<IntArray>()

        var foundD = -1
        for (d in 0..maxD) {
            currentCoroutineContext().ensureActive()
            trace.add(v.copyOf())
            var k = -d
            while (k <= d) {
                var x = if (k == -d || (k != d && v[k - 1 + offset] < v[k + 1 + offset])) {
                    v[k + 1 + offset]
                } else {
                    v[k - 1 + offset] + 1
                }
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) {
                    x++
                    y++
                }
                v[k + offset] = x
                if (x >= n && y >= m) {
                    foundD = d
                    break
                }
                k += 2
            }
            if (foundD >= 0) break
        }

        if (foundD < 0) return null

        val ops = ArrayList<EditOp>(n + foundD)
        var x = n
        var y = m
        for (d in foundD downTo 0) {
            val vPrev = trace[d]
            val k = x - y
            val prevK = if (d == 0) {
                0
            } else if (k == -d || (k != d && vPrev[k - 1 + offset] < vPrev[k + 1 + offset])) {
                k + 1
            } else {
                k - 1
            }
            val prevX = if (d == 0) 0 else vPrev[prevK + offset]
            val prevY = prevX - prevK

            while (x > prevX && y > prevY) {
                x--
                y--
                ops.add(EditOp.Equal(a[x]))
            }
            if (d > 0) {
                if (x == prevX) {
                    y--
                    ops.add(EditOp.Insert(b[y]))
                } else {
                    x--
                    ops.add(EditOp.Delete(a[x]))
                }
            }
        }
        ops.reverse()
        return ops
    }

    private fun buildUnifiedHunks(
        firstName: String,
        secondName: String,
        ops: List<EditOp>,
        truncated: Boolean,
        truncationReason: String?
    ): DiffComputationResult.Ready {
        val output = ArrayList<DiffLine>()
        output.add(DiffLine(DiffLineKind.HEADER, text = "--- a/$firstName"))
        output.add(DiffLine(DiffLineKind.HEADER, text = "+++ b/$secondName"))

        // Assign 1-based line numbers to each op
        val oldNums = IntArray(ops.size)
        val newNums = IntArray(ops.size)
        var oldLine = 1
        var newLine = 1
        var added = 0
        var removed = 0
        for (i in ops.indices) {
            when (ops[i]) {
                is EditOp.Equal -> {
                    oldNums[i] = oldLine++
                    newNums[i] = newLine++
                }
                is EditOp.Delete -> {
                    oldNums[i] = oldLine++
                    newNums[i] = -1
                    removed++
                }
                is EditOp.Insert -> {
                    oldNums[i] = -1
                    newNums[i] = newLine++
                    added++
                }
            }
        }

        // Collect changed indices and group into hunks with CONTEXT_LINES padding
        val changedIndices = ops.indices.filter { ops[it] !is EditOp.Equal }
        var isTruncated = truncated
        var i = 0
        while (i < changedIndices.size && output.size < MAX_OUTPUT_LINES) {
            val start = (changedIndices[i] - CONTEXT_LINES).coerceAtLeast(0)
            var end = (changedIndices[i] + CONTEXT_LINES).coerceAtMost(ops.lastIndex)
            i++
            while (i < changedIndices.size && changedIndices[i] - CONTEXT_LINES <= end + 1) {
                end = (changedIndices[i] + CONTEXT_LINES).coerceAtMost(ops.lastIndex)
                i++
            }

            var hunkOldStart = 0
            var hunkOldCount = 0
            var hunkNewStart = 0
            var hunkNewCount = 0
            for (j in start..end) {
                when (ops[j]) {
                    is EditOp.Equal -> {
                        if (hunkOldStart == 0) hunkOldStart = oldNums[j]
                        if (hunkNewStart == 0) hunkNewStart = newNums[j]
                        hunkOldCount++
                        hunkNewCount++
                    }
                    is EditOp.Delete -> {
                        if (hunkOldStart == 0) hunkOldStart = oldNums[j]
                        hunkOldCount++
                    }
                    is EditOp.Insert -> {
                        if (hunkNewStart == 0) hunkNewStart = newNums[j]
                        hunkNewCount++
                    }
                }
            }
            if (hunkOldStart == 0) hunkOldStart = 1
            if (hunkNewStart == 0) hunkNewStart = 1

            output.add(
                DiffLine(
                    kind = DiffLineKind.HUNK,
                    text = "@@ -$hunkOldStart,$hunkOldCount +$hunkNewStart,$hunkNewCount @@"
                )
            )
            for (j in start..end) {
                if (output.size >= MAX_OUTPUT_LINES) {
                    isTruncated = true
                    break
                }
                val op = ops[j]
                when (op) {
                    is EditOp.Equal -> output.add(
                        DiffLine(DiffLineKind.CONTEXT, oldNums[j], newNums[j], op.line)
                    )
                    is EditOp.Delete -> output.add(
                        DiffLine(DiffLineKind.DELETE, oldNums[j], null, op.line)
                    )
                    is EditOp.Insert -> output.add(
                        DiffLine(DiffLineKind.ADD, null, newNums[j], op.line)
                    )
                }
            }
        }

        return DiffComputationResult.Ready(
            lines = output,
            addedCount = added,
            removedCount = removed,
            truncated = isTruncated,
            truncationReason = truncationReason ?: if (isTruncated) "output" else null
        )
    }
}
