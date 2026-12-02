package dev.cubewhy.freefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

sealed interface ThumbnailCacheEntry {
    data class Hit(val bitmap: Bitmap) : ThumbnailCacheEntry
    data object Miss : ThumbnailCacheEntry
}

private data class ThumbnailCacheKey(
    val uri: String,
    val size: Long,
    val lastModified: Long,
    val sizePx: Int
)

class ThumbnailLoader(
    context: Context,
    private val vfsManager: VfsManager,
    private val openerRegistry: FileOpenerRegistry,
    maxConcurrentLoads: Int = 4
) {
    private val appContext = context.applicationContext
    private val semaphore = Semaphore(maxConcurrentLoads)

    private val cacheSizeKb =
        (Runtime.getRuntime().maxMemory() / 1024L / 16L).toInt().coerceIn(4 * 1024, 32 * 1024)

    private val cache = object : LruCache<ThumbnailCacheKey, ThumbnailCacheEntry>(cacheSizeKb) {
        override fun sizeOf(key: ThumbnailCacheKey, value: ThumbnailCacheEntry): Int {
            return when (value) {
                is ThumbnailCacheEntry.Hit -> (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)
                ThumbnailCacheEntry.Miss -> 1
            }
        }
    }

    fun getCached(node: VfsNode, sizePx: Int): ThumbnailCacheEntry? {
        if (!isEligible(node) || sizePx <= 0) return ThumbnailCacheEntry.Miss
        return cache.get(cacheKey(node, sizePx))
    }

    suspend fun loadThumbnail(node: VfsNode, sizePx: Int): Bitmap? {
        if (!isEligible(node) || sizePx <= 0) return null

        val candidates = openerRegistry
            .findMatchingOpeners(node)
            .filter { it.supportsThumbnail }
        if (candidates.isEmpty()) return null

        val key = cacheKey(node, sizePx)
        cache.get(key)?.let { entry ->
            return (entry as? ThumbnailCacheEntry.Hit)?.bitmap
        }

        return semaphore.withPermit {
            cache.get(key)?.let { entry ->
                return@withPermit (entry as? ThumbnailCacheEntry.Hit)?.bitmap
            }

            val bitmap = withContext(Dispatchers.IO) {
                var resolved: Bitmap? = null
                for (opener in candidates) {
                    val result = try {
                        opener.loadThumbnail(appContext, node, vfsManager, sizePx)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                    if (result != null) {
                        resolved = result
                        break
                    }
                }
                resolved
            }

            cache.put(
                key,
                if (bitmap != null) ThumbnailCacheEntry.Hit(bitmap) else ThumbnailCacheEntry.Miss
            )
            bitmap
        }
    }

    fun clear() {
        cache.evictAll()
    }

    private fun isEligible(node: VfsNode): Boolean {
        return !node.isDirectory && !node.isParentEntry && !node.isBrokenSymlink
    }

    private fun cacheKey(node: VfsNode, sizePx: Int): ThumbnailCacheKey {
        return ThumbnailCacheKey(
            uri = node.uri.toUriString(),
            size = node.size,
            lastModified = node.lastModified,
            sizePx = sizePx
        )
    }
}