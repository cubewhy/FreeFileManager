package dev.cubewhy.freefilemanager.hex

import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.LinkedHashMap

data class HexRowData(
    val bytes: ByteArray,
    val modified: BooleanArray
)

class HexDocument private constructor(
    private var backingFile: File,
    private var tempBackingFile: File?,
    private val cacheDir: File,
    val isWritable: Boolean
) : Closeable {

    private data class Piece(
        val isOriginal: Boolean,
        val offset: Long,
        val length: Long
    )

    private data class UndoSnapshot(
        val pieces: List<Piece>,
        val totalSize: Long,
        val cursorAfterUndo: Long
    )

    private class ChunkedAddBuffer {
        private val chunks = ArrayList<ByteArray>()
        private var currentOffset = 0
        var size: Long = 0L
            private set

        fun append(data: ByteArray): Long {
            val start = size
            var srcOff = 0
            while (srcOff < data.size) {
                if (chunks.isEmpty() || currentOffset == ADD_CHUNK_SIZE) {
                    chunks.add(ByteArray(ADD_CHUNK_SIZE))
                    currentOffset = 0
                }
                val chunk = chunks.last()
                val toCopy = minOf(ADD_CHUNK_SIZE - currentOffset, data.size - srcOff)
                System.arraycopy(data, srcOff, chunk, currentOffset, toCopy)
                currentOffset += toCopy
                srcOff += toCopy
                size += toCopy
            }
            return start
        }

        fun readInto(addOffset: Long, dst: ByteArray, dstOff: Int, length: Int) {
            var remaining = length
            var srcPos = addOffset
            var outPos = dstOff
            while (remaining > 0) {
                val chunkIdx = (srcPos / ADD_CHUNK_SIZE).toInt()
                val inChunkOff = (srcPos % ADD_CHUNK_SIZE).toInt()
                val chunk = chunks[chunkIdx]
                val toCopy = minOf(remaining, ADD_CHUNK_SIZE - inChunkOff)
                System.arraycopy(chunk, inChunkOff, dst, outPos, toCopy)
                srcPos += toCopy
                outPos += toCopy
                remaining -= toCopy
            }
        }

        fun clear() {
            chunks.clear()
            currentOffset = 0
            size = 0L
        }
    }

    private val ioLock = Any()
    private var raf: RandomAccessFile = RandomAccessFile(backingFile, "r")
    private val pageCache = object : LinkedHashMap<Long, ByteArray>(MAX_CACHED_PAGES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
            return size > MAX_CACHED_PAGES
        }
    }

    private val addBuffer = ChunkedAddBuffer()
    private var pieces: MutableList<Piece> = mutableListOf()
    private var pieceStarts: LongArray = LongArray(0)
    private val undoStack = ArrayDeque<UndoSnapshot>()
    private val redoStack = ArrayDeque<UndoSnapshot>()

    @Volatile
    var size: Long = 0L
        private set

    @Volatile
    var isDirty: Boolean = false
        private set

    val canUndo: Boolean get() = synchronized(ioLock) { undoStack.isNotEmpty() }
    val canRedo: Boolean get() = synchronized(ioLock) { redoStack.isNotEmpty() }

    init {
        val len = backingFile.length()
        size = len
        if (len > 0L) {
            pieces.add(Piece(isOriginal = true, offset = 0L, length = len))
        }
        rebuildPrefixIndex()
    }

    private fun rebuildPrefixIndex() {
        val arr = LongArray(pieces.size)
        var acc = 0L
        for (i in pieces.indices) {
            arr[i] = acc
            acc += pieces[i].length
        }
        pieceStarts = arr
        size = acc
    }

    fun readByte(offset: Long): Int? = synchronized(ioLock) {
        if (offset < 0L || offset >= size) return null
        val row = readRangeLocked(offset, 1)
        if (row.bytes.isEmpty()) null else (row.bytes[0].toInt() and 0xFF)
    }

    fun readRange(offset: Long, length: Int): HexRowData = synchronized(ioLock) {
        readRangeLocked(offset, length)
    }

    private fun readRangeLocked(offset: Long, length: Int): HexRowData {
        if (offset < 0L || offset >= size || length <= 0) {
            return HexRowData(ByteArray(0), BooleanArray(0))
        }
        val actualLen = minOf(length.toLong(), size - offset).toInt()
        val outBytes = ByteArray(actualLen)
        val outMod = BooleanArray(actualLen)

        var pieceIdx = findPieceIndex(offset)
        var docPos = offset
        var outPos = 0

        while (outPos < actualLen && pieceIdx < pieces.size) {
            val piece = pieces[pieceIdx]
            val pStart = pieceStarts[pieceIdx]
            val inPieceOff = docPos - pStart
            val avail = piece.length - inPieceOff
            val toRead = minOf(avail, (actualLen - outPos).toLong()).toInt()

            if (piece.isOriginal) {
                readOriginalInto(piece.offset + inPieceOff, outBytes, outPos, toRead)
            } else {
                addBuffer.readInto(piece.offset + inPieceOff, outBytes, outPos, toRead)
                for (i in outPos until outPos + toRead) {
                    outMod[i] = true
                }
            }

            docPos += toRead
            outPos += toRead
            pieceIdx++
        }
        return HexRowData(outBytes, outMod)
    }

    private fun readOriginalInto(fileOffset: Long, dst: ByteArray, dstOff: Int, length: Int) {
        var remaining = length
        var pos = fileOffset
        var outPos = dstOff

        while (remaining > 0) {
            val pageIdx = pos / PAGE_SIZE
            val pageOff = (pos % PAGE_SIZE).toInt()
            val page = pageCache[pageIdx] ?: loadPage(pageIdx)
            val toCopy = minOf(remaining, page.size - pageOff)
            if (toCopy <= 0) break
            System.arraycopy(page, pageOff, dst, outPos, toCopy)
            pos += toCopy
            outPos += toCopy
            remaining -= toCopy
        }
    }

    private fun loadPage(pageIdx: Long): ByteArray {
        val pageStart = pageIdx * PAGE_SIZE
        val buf = ByteArray(PAGE_SIZE)
        raf.seek(pageStart)
        var total = 0
        while (total < PAGE_SIZE) {
            val n = raf.read(buf, total, PAGE_SIZE - total)
            if (n <= 0) break
            total += n
        }
        val exact = if (total == PAGE_SIZE) buf else buf.copyOf(total)
        pageCache[pageIdx] = exact
        return exact
    }

    private fun findPieceIndex(offset: Long): Int {
        var low = 0
        var high = pieceStarts.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val start = pieceStarts[mid]
            val end = start + pieces[mid].length
            when {
                offset < start -> high = mid - 1
                offset >= end -> low = mid + 1
                else -> return mid
            }
        }
        return pieces.size
    }

    private fun pushUndoLocked(cursor: Long) {
        if (undoStack.size >= MAX_UNDO_STEPS) {
            undoStack.removeFirst()
        }
        undoStack.addLast(UndoSnapshot(pieces.toList(), size, cursor))
        redoStack.clear()
    }

    fun overwriteByte(offset: Long, value: Byte) {
        overwriteBytes(offset, byteArrayOf(value))
    }

    fun overwriteBytes(offset: Long, data: ByteArray) = synchronized(ioLock) {
        if (!isWritable || data.isEmpty() || offset < 0L) return@synchronized
        val safeOffset = offset.coerceAtMost(size)
        pushUndoLocked(safeOffset)
        val replaceLen = minOf(data.size.toLong(), size - safeOffset)
        val addOff = addBuffer.append(data)
        val newPiece = Piece(isOriginal = false, offset = addOff, length = data.size.toLong())
        spliceLocked(safeOffset, replaceLen, listOf(newPiece))
        isDirty = true
    }

    fun insertBytes(offset: Long, data: ByteArray) = synchronized(ioLock) {
        if (!isWritable || data.isEmpty()) return@synchronized
        val safeOffset = offset.coerceIn(0L, size)
        pushUndoLocked(safeOffset)
        val addOff = addBuffer.append(data)
        val newPiece = Piece(isOriginal = false, offset = addOff, length = data.size.toLong())
        spliceLocked(safeOffset, 0L, listOf(newPiece))
        isDirty = true
    }

    fun deleteRange(start: Long, length: Long) = synchronized(ioLock) {
        if (!isWritable || length <= 0L || start < 0L || start >= size) return@synchronized
        val actualLen = minOf(length, size - start)
        pushUndoLocked(start)
        spliceLocked(start, actualLen, emptyList())
        isDirty = true
    }

    fun zeroFill(start: Long, length: Long) = synchronized(ioLock) {
        if (!isWritable || length <= 0L || start < 0L || start >= size) return@synchronized
        val actualLen = minOf(length, size - start)
        pushUndoLocked(start)
        val newPieces = ArrayList<Piece>()
        val zeroBlock = ByteArray(minOf(actualLen, ZERO_BLOCK_SIZE.toLong()).toInt())
        val zeroAddOff = addBuffer.append(zeroBlock)
        var remaining = actualLen
        while (remaining > 0L) {
            val chunkLen = minOf(remaining, zeroBlock.size.toLong())
            newPieces.add(Piece(isOriginal = false, offset = zeroAddOff, length = chunkLen))
            remaining -= chunkLen
        }
        spliceLocked(start, actualLen, newPieces)
        isDirty = true
    }

    fun undo(currentCursor: Long): Long? = synchronized(ioLock) {
        val snap = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(UndoSnapshot(pieces.toList(), size, currentCursor))
        pieces = snap.pieces.toMutableList()
        rebuildPrefixIndex()
        isDirty = undoStack.isNotEmpty() || pieces.any { !it.isOriginal }
        snap.cursorAfterUndo.coerceIn(0L, (size - 1L).coerceAtLeast(0L))
    }

    fun redo(currentCursor: Long): Long? = synchronized(ioLock) {
        val snap = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(UndoSnapshot(pieces.toList(), size, currentCursor))
        pieces = snap.pieces.toMutableList()
        rebuildPrefixIndex()
        isDirty = true
        snap.cursorAfterUndo.coerceIn(0L, (size - 1L).coerceAtLeast(0L))
    }

    private fun spliceLocked(start: Long, deleteLen: Long, inserted: List<Piece>) {
        val end = start + deleteLen
        val result = ArrayList<Piece>(pieces.size + inserted.size + 2)
        var insertedPlaced = false
        var pos = 0L

        for (piece in pieces) {
            val pStart = pos
            val pEnd = pos + piece.length
            pos = pEnd

            if (pEnd <= start) {
                result.add(piece)
                continue
            }
            if (pStart >= end) {
                if (!insertedPlaced) {
                    result.addAll(inserted)
                    insertedPlaced = true
                }
                result.add(piece)
                continue
            }

            if (pStart < start) {
                result.add(piece.copy(length = start - pStart))
            }
            if (!insertedPlaced) {
                result.addAll(inserted)
                insertedPlaced = true
            }
            if (pEnd > end) {
                val tailCut = end - pStart
                result.add(
                    piece.copy(
                        offset = piece.offset + tailCut,
                        length = pEnd - end
                    )
                )
            }
        }

        if (!insertedPlaced) {
            result.addAll(inserted)
        }

        // Merge adjacent contiguous pieces to keep piece table compact
        val merged = ArrayList<Piece>(result.size)
        for (p in result) {
            if (p.length <= 0L) continue
            val last = merged.lastOrNull()
            if (last != null &&
                last.isOriginal == p.isOriginal &&
                last.offset + last.length == p.offset
            ) {
                merged[merged.lastIndex] = last.copy(length = last.length + p.length)
            } else {
                merged.add(p)
            }
        }

        pieces = merged
        rebuildPrefixIndex()
    }

    suspend fun searchNext(
        pattern: CompiledSearchPattern,
        fromOffset: Long,
        onProgress: (Float) -> Unit = {}
    ): Long? = withContext(Dispatchers.IO) {
        val total = size
        val patLen = pattern.length
        if (patLen <= 0 || total < patLen) return@withContext null

        val startPos = fromOffset.coerceIn(0L, total)
        val foundForward = scanForward(pattern, startPos, total, total, onProgress)
        if (foundForward != null) return@withContext foundForward

        if (startPos > 0L) {
            val wrapEnd = (startPos + patLen - 1L).coerceAtMost(total)
            return@withContext scanForward(pattern, 0L, wrapEnd, total, onProgress)
        }
        null
    }

    suspend fun searchPrevious(
        pattern: CompiledSearchPattern,
        beforeOffset: Long,
        onProgress: (Float) -> Unit = {}
    ): Long? = withContext(Dispatchers.IO) {
        val total = size
        val patLen = pattern.length
        if (patLen <= 0 || total < patLen) return@withContext null

        val limit = beforeOffset.coerceIn(0L, total)
        val foundBack = scanBackward(pattern, 0L, limit, total, onProgress)
        if (foundBack != null) return@withContext foundBack

        if (limit < total) {
            return@withContext scanBackward(pattern, limit, total, total, onProgress)
        }
        null
    }

    private suspend fun scanForward(
        pattern: CompiledSearchPattern,
        start: Long,
        end: Long,
        totalSize: Long,
        onProgress: (Float) -> Unit
    ): Long? {
        val patLen = pattern.length
        if (end - start < patLen) return null
        val step = (SEARCH_CHUNK_SIZE - patLen + 1).coerceAtLeast(1)
        var pos = start

        while (pos <= end - patLen) {
            currentCoroutineContext().ensureActive()
            val readLen = minOf(SEARCH_CHUNK_SIZE.toLong(), end - pos).toInt()
            val chunk = readRange(pos, readLen).bytes
            val maxIdx = chunk.size - patLen
            for (i in 0..maxIdx) {
                if (pattern.matchesAt(chunk, i)) {
                    return pos + i
                }
            }
            pos += step
            if (totalSize > 0L) {
                onProgress((pos.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f))
            }
        }
        return null
    }

    private suspend fun scanBackward(
        pattern: CompiledSearchPattern,
        start: Long,
        end: Long,
        totalSize: Long,
        onProgress: (Float) -> Unit
    ): Long? {
        val patLen = pattern.length
        if (end - start < patLen) return null
        val step = (SEARCH_CHUNK_SIZE - patLen + 1).coerceAtLeast(1)
        var chunkEnd = end

        while (chunkEnd - start >= patLen) {
            currentCoroutineContext().ensureActive()
            val chunkStart = (chunkEnd - SEARCH_CHUNK_SIZE).coerceAtLeast(start)
            val readLen = (chunkEnd - chunkStart).toInt()
            val chunk = readRange(chunkStart, readLen).bytes
            for (i in (chunk.size - patLen) downTo 0) {
                if (pattern.matchesAt(chunk, i)) {
                    return chunkStart + i
                }
            }
            if (chunkStart == start) break
            chunkEnd = (chunkStart + patLen - 1L).coerceAtLeast(start)
            if (totalSize > 0L) {
                onProgress(((totalSize - chunkEnd).toFloat() / totalSize.toFloat()).coerceIn(0f, 1f))
            }
        }
        return null
    }

    suspend fun saveTo(vfsManager: VfsManager, uri: VfsUri) = withContext(Dispatchers.IO) {
        val workDir = File(cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val stagingFile = File.createTempFile("save_", ".bin", workDir)
        var stagedCopied = false

        try {
            // 1. Stream assembled piece table to staging file safely
            BufferedOutputStream(FileOutputStream(stagingFile), IO_BUFFER_SIZE).use { out ->
                val snapshotSize = size
                var pos = 0L
                while (pos < snapshotSize) {
                    currentCoroutineContext().ensureActive()
                    val toRead = minOf(IO_BUFFER_SIZE.toLong(), snapshotSize - pos).toInt()
                    val data = readRange(pos, toRead).bytes
                    out.write(data)
                    pos += data.size
                }
                out.flush()
            }

            // 2. Release open handle before writing back (avoids truncating our own RAF on local files)
            synchronized(ioLock) {
                try { raf.close() } catch (_: Throwable) {}
                pageCache.clear()
            }

            // 3. Write staging file back to target VFS URI
            vfsManager.openOutputStream(uri).use { out ->
                FileInputStream(stagingFile).use { input ->
                    input.copyTo(out, IO_BUFFER_SIZE)
                    out.flush()
                }
            }
            stagedCopied = true

            // 4. Rebind clean backing file & reset piece table
            synchronized(ioLock) {
                if (tempBackingFile != null) {
                    val oldTemp = tempBackingFile
                    tempBackingFile = stagingFile
                    backingFile = stagingFile
                    oldTemp?.delete()
                } else {
                    stagingFile.delete()
                }
                raf = RandomAccessFile(backingFile, "r")
                pageCache.clear()
                addBuffer.clear()
                undoStack.clear()
                redoStack.clear()
                val newLen = backingFile.length()
                pieces = if (newLen > 0L) {
                    mutableListOf(Piece(isOriginal = true, offset = 0L, length = newLen))
                } else {
                    mutableListOf()
                }
                rebuildPrefixIndex()
                isDirty = false
            }
        } catch (t: Throwable) {
            if (!stagedCopied) {
                stagingFile.delete()
            }
            synchronized(ioLock) {
                try { raf = RandomAccessFile(backingFile, "r") } catch (_: Throwable) {}
            }
            throw t
        }
    }

    override fun close() {
        synchronized(ioLock) {
            try { raf.close() } catch (_: Throwable) {}
            pageCache.clear()
            addBuffer.clear()
            undoStack.clear()
            redoStack.clear()
            tempBackingFile?.delete()
            tempBackingFile = null
        }
    }

    companion object {
        private const val CACHE_DIR_NAME = "hex_editor"
        private const val PAGE_SIZE = 4 * 1024
        private const val MAX_CACHED_PAGES = 64
        private const val ADD_CHUNK_SIZE = 64 * 1024
        private const val ZERO_BLOCK_SIZE = 64 * 1024
        private const val SEARCH_CHUNK_SIZE = 256 * 1024
        private const val IO_BUFFER_SIZE = 64 * 1024
        private const val MAX_UNDO_STEPS = 200

        suspend fun open(
            cacheDir: File,
            node: VfsNode,
            vfsManager: VfsManager
        ): HexDocument = withContext(Dispatchers.IO) {
            val writable = vfsManager.isWritable(node.uri)
            if (node.uri.scheme == VfsUri.SCHEME_LOCAL) {
                val localFile = File(node.uri.path)
                if (localFile.exists() && localFile.canRead()) {
                    return@withContext HexDocument(
                        backingFile = localFile,
                        tempBackingFile = null,
                        cacheDir = cacheDir,
                        isWritable = writable
                    )
                }
            }

            val dir = File(cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
            val temp = File.createTempFile("hex_", ".bin", dir)
            try {
                vfsManager.openInputStream(node.uri).use { input ->
                    BufferedOutputStream(FileOutputStream(temp), IO_BUFFER_SIZE).use { out ->
                        input.copyTo(out, IO_BUFFER_SIZE)
                        out.flush()
                    }
                }
                HexDocument(
                    backingFile = temp,
                    tempBackingFile = temp,
                    cacheDir = cacheDir,
                    isWritable = writable
                )
            } catch (t: Throwable) {
                temp.delete()
                throw t
            }
        }
    }
}