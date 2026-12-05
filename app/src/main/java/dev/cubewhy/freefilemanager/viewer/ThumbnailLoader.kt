package dev.cubewhy.freefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.core.graphics.createBitmap
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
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

        val key = cacheKey(node, sizePx)
        cache.get(key)?.let { entry ->
            return (entry as? ThumbnailCacheEntry.Hit)?.bitmap
        }

        if (node.isDirectory) {
            return semaphore.withPermit {
                cache.get(key)?.let { entry ->
                    return@withPermit (entry as? ThumbnailCacheEntry.Hit)?.bitmap
                }
                val bitmap = withContext(Dispatchers.IO) {
                    val pkgName = extractAppPackageName(node.uri)
                        ?: resolveDataAppOuterPackage(node.uri)
                        ?: return@withContext null
                    loadAppIconBitmap(pkgName, sizePx)
                }
                cache.put(
                    key,
                    if (bitmap != null) ThumbnailCacheEntry.Hit(bitmap) else ThumbnailCacheEntry.Miss
                )
                bitmap
            }
        }

        val candidates = openerRegistry
            .findMatchingOpeners(node)
            .filter { it.supportsThumbnail }
        if (candidates.isEmpty()) return null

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
        dataAppOuterDirMap = null
    }

    private fun isEligible(node: VfsNode): Boolean {
        if (node.isParentEntry || node.isBrokenSymlink) return false
        if (node.isDirectory) {
            return extractAppPackageName(node.uri) != null || isDataAppOuterDir(node.uri)
        }
        return true
    }

    private fun loadAppIconBitmap(packageName: String, sizePx: Int): Bitmap? {
        return runCatching {
            val drawable = appContext.packageManager.getApplicationIcon(packageName)
            val bitmap = createBitmap(sizePx, sizePx)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            bitmap
        }.getOrNull()
    }

    private fun cacheKey(node: VfsNode, sizePx: Int): ThumbnailCacheKey {
        return ThumbnailCacheKey(
            uri = node.uri.toUriString(),
            size = node.size,
            lastModified = node.lastModified,
            sizePx = sizePx
        )
    }

    @Volatile
    private var dataAppOuterDirMap: Map<String, String>? = null

    private fun resolveDataAppOuterPackage(uri: VfsUri): String? {
        if (uri.scheme != VfsUri.SCHEME_LOCAL) return null
        val path = uri.path.trimEnd('/')
        if (!DATA_APP_OUTER_REGEX.matches(path)) return null

        val cached = dataAppOuterDirMap
        if (cached != null) return cached[path]

        val built = buildDataAppOuterDirMap()
        dataAppOuterDirMap = built
        return built[path]
    }

    private fun buildDataAppOuterDirMap(): Map<String, String> {
        val map = HashMap<String, String>()
        val prefix = "/data/app/~~"
        val apps = runCatching {
            appContext.packageManager.getInstalledApplications(0)
        }.getOrDefault(emptyList())

        for (appInfo in apps) {
            val sourceDir = appInfo.sourceDir ?: continue
            if (sourceDir.startsWith(prefix)) {
                val endIdx = sourceDir.indexOf('/', prefix.length)
                if (endIdx > prefix.length) {
                    map[sourceDir.substring(0, endIdx)] = appInfo.packageName
                }
            }
        }
        return map
    }

    companion object {
        private val PACKAGE_NAME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$""")
        private val DATA_APP_V1_REGEX = Regex("""^/data/app/([^/]+?)-[^/]+$""")
        private val DATA_APP_V2_REGEX = Regex("""^/data/app/~~[^/]+/([^/]+?)-[^/]+$""")
        private val DATA_USER_REGEX = Regex("""^/data/(?:data|user/\d+|user_de/\d+)/([^/]+)$""")
        private val ANDROID_EXT_REGEX = Regex(
            """^/(?:sdcard|storage/emulated/\d+|data/media/\d+)/Android/(?:data|obb|media)/([^/]+)$"""
        )
        private val DATA_APP_OUTER_REGEX = Regex("""^/data/app/~~[^/]+$""")

        fun isDataAppOuterDir(uri: VfsUri): Boolean {
            return uri.scheme == VfsUri.SCHEME_LOCAL && DATA_APP_OUTER_REGEX.matches(uri.path.trimEnd('/'))
        }

        fun extractAppPackageName(uri: VfsUri): String? {
            if (uri.scheme != VfsUri.SCHEME_LOCAL) return null
            val path = uri.path.trimEnd('/')
            val candidate = DATA_USER_REGEX.matchEntire(path)?.groupValues?.get(1)
                ?: ANDROID_EXT_REGEX.matchEntire(path)?.groupValues?.get(1)
                ?: DATA_APP_V2_REGEX.matchEntire(path)?.groupValues?.get(1)
                ?: DATA_APP_V1_REGEX.matchEntire(path)?.groupValues?.get(1)
                ?: return null
            return candidate.takeIf { PACKAGE_NAME_REGEX.matches(it) }
        }
    }
}