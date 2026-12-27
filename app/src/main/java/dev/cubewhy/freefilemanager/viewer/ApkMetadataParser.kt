package dev.cubewhy.freefilemanager.viewer

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import androidx.core.graphics.createBitmap
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

data class ApkSignatureInfo(
    val sha256: String,
    val sha1: String,
    val subject: String
)

data class InstalledAppComparison(
    val versionName: String,
    val versionCode: Long,
    val signatureSha256Set: Set<String>,
    val isDowngrade: Boolean,
    val isSignatureMismatch: Boolean
)

data class ParsedApkInfo(
    val file: File,
    val apkFiles: List<File>,
    val tempFile: File?,
    val tempDir: File?,
    val appLabel: String,
    val icon: Bitmap?,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val fileSize: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val signatures: List<ApkSignatureInfo>,
    val installedComparison: InstalledAppComparison?
)

object ApkMetadataParser {
    private const val THUMB_CACHE_DIR = "apk_thumb_cache"
    private const val MAX_THUMBNAIL_SPLIT_BYTES = 128L * 1024L * 1024L

    private data class SplitApkEntry(
        val name: String,
        val size: Long
    )

    private sealed interface ArchiveKind {
        data object MonolithicApk : ArchiveKind
        data class SplitBundle(val entries: List<SplitApkEntry>) : ArchiveKind
        data object Invalid : ArchiveKind
    }

    suspend fun parse(
        context: Context,
        node: VfsNode,
        vfsManager: VfsManager
    ): ParsedApkInfo? = withContext(Dispatchers.IO) {
        val statNode = runCatching { vfsManager.stat(node.uri) }.getOrNull() ?: node
        var tempFile: File? = null
        var tempDir: File? = null

        val sourceFile = if (node.uri.scheme == VfsUri.SCHEME_LOCAL && File(node.uri.path).canRead()) {
            File(node.uri.path)
        } else {
            val dir = File(context.cacheDir, "apk_preview").apply { mkdirs() }
            val cached = File.createTempFile("preview_", ".apk", dir)
            vfsManager.openInputStream(node.uri).use { input ->
                FileOutputStream(cached).use { output -> input.copyTo(output) }
            }
            tempFile = cached
            cached
        }

        val apkFiles: List<File>
        val baseApk: File

        when (inspectArchive(sourceFile)) {
            is ArchiveKind.SplitBundle -> {
                val extractDir = File(
                    context.cacheDir,
                    "apks_extract_${System.currentTimeMillis()}"
                ).apply { mkdirs() }
                tempDir = extractDir

                val extracted = runCatching { extractApksFromZip(sourceFile, extractDir) }.getOrNull()
                if (extracted.isNullOrEmpty()) {
                    tempDir.deleteRecursively()
                    tempFile?.delete()
                    return@withContext null
                }
                baseApk = pickBaseApk(context.packageManager, extracted)
                apkFiles = listOf(baseApk) + extracted.filter { it != baseApk }
            }
            ArchiveKind.MonolithicApk -> {
                baseApk = sourceFile
                apkFiles = listOf(sourceFile)
            }
            ArchiveKind.Invalid -> {
                tempFile?.delete()
                return@withContext null
            }
        }

        val pm = context.packageManager
        val pkgInfo = loadArchivePackageInfo(pm, baseApk.absolutePath)
        if (pkgInfo == null) {
            tempDir?.deleteRecursively()
            tempFile?.delete()
            return@withContext null
        }

        val appInfo = pkgInfo.applicationInfo?.apply {
            sourceDir = baseApk.absolutePath
            publicSourceDir = baseApk.absolutePath
        }

        val label = appInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
            ?: pkgInfo.packageName
        val iconBitmap = appInfo?.let { runCatching { it.loadIcon(pm).toBitmapOrNull() }.getOrNull() }
        val versionCode = extractVersionCode(pkgInfo)
        val versionName = pkgInfo.versionName.orEmpty().ifEmpty { versionCode.toString() }
        val minSdk = appInfo?.minSdkVersion ?: 0
        val targetSdk = appInfo?.targetSdkVersion ?: 0
        val signatures = extractSignatures(pkgInfo).map(::parseSignatureInfo)
        val apkSha256Set = signatures.map { it.sha256 }.toSet()

        val installedComparison = queryInstalledComparison(
            pm = pm,
            packageName = pkgInfo.packageName,
            apkVersionCode = versionCode,
            apkSha256Set = apkSha256Set
        )

        ParsedApkInfo(
            file = sourceFile,
            apkFiles = apkFiles,
            tempFile = tempFile,
            tempDir = tempDir,
            appLabel = label,
            icon = iconBitmap,
            packageName = pkgInfo.packageName,
            versionName = versionName,
            versionCode = versionCode,
            fileSize = statNode.size.takeIf { it > 0L } ?: sourceFile.length(),
            minSdk = minSdk,
            targetSdk = targetSdk,
            signatures = signatures,
            installedComparison = installedComparison
        )
    }

    private fun inspectArchive(file: File): ArchiveKind {
        return runCatching {
            ZipFile(file).use { zip ->
                if (zip.getEntry("AndroidManifest.xml") != null) {
                    return@use ArchiveKind.MonolithicApk
                }
                val apkEntries = mutableListOf<SplitApkEntry>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        apkEntries += SplitApkEntry(name = entry.name, size = entry.size)
                    }
                }
                if (apkEntries.isNotEmpty()) {
                    ArchiveKind.SplitBundle(apkEntries)
                } else {
                    ArchiveKind.Invalid
                }
            }
        }.getOrDefault(ArchiveKind.Invalid)
    }

    private fun isBaseApkFileName(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.US)
        return lower == "base.apk" ||
            lower == "base-master.apk" ||
            lower.endsWith("_base.apk") ||
            lower.endsWith("_base-master.apk")
    }

    private fun isConfigSplitFileName(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.US)
        return lower.startsWith("config.") ||
            lower.startsWith("split_config.") ||
            lower.contains("-config.")
    }

    private fun splitEntryPriority(entryName: String): Int {
        val baseName = File(entryName).name
        return when {
            isBaseApkFileName(baseName) -> 0
            !isConfigSplitFileName(baseName) -> 1
            else -> 2
        }
    }

    private fun copyEntryToTemp(
        zip: ZipFile,
        entry: ZipEntry,
        cacheDir: File
    ): File? {
        if (entry.size > MAX_THUMBNAIL_SPLIT_BYTES) return null
        val dir = File(cacheDir, THUMB_CACHE_DIR).apply { mkdirs() }
        val tempFile = File.createTempFile("apk_thumb_", ".apk", dir)
        var succeeded = false
        try {
            var total = 0L
            zip.getInputStream(entry).use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_THUMBNAIL_SPLIT_BYTES) return null
                        output.write(buffer, 0, read)
                    }
                }
            }
            succeeded = true
            return tempFile
        } catch (_: Throwable) {
            return null
        } finally {
            if (!succeeded) {
                tempFile.delete()
            }
        }
    }

    private fun extractApksFromZip(zipFile: File, targetDir: File): List<File> {
        val result = mutableListOf<File>()
        java.util.zip.ZipFile(zipFile).use { zip ->
            val entries = zip.entries()
            var index = 0
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory || !entry.name.endsWith(".apk", ignoreCase = true)) continue
                val safeName = File(entry.name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val outFile = File(targetDir, "${index++}_$safeName")
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(outFile).use { output -> input.copyTo(output) }
                }
                result += outFile
            }
        }
        return result
    }

    private fun pickBaseApk(pm: PackageManager, apks: List<File>): File {
        apks.firstOrNull { isBaseApkFileName(it.name) }?.let { return it }

        apks.firstOrNull { file ->
            val info = getPackageArchiveInfoCompat(pm, file.absolutePath, 0)
            val app = info?.applicationInfo
            app != null && (app.icon != 0 || app.labelRes != 0)
        }?.let { return it }

        return apks.maxByOrNull { it.length() } ?: apks.first()
    }

    fun loadIconThumbnail(
        context: Context,
        node: VfsNode,
        sizePx: Int
    ): Bitmap? {
        if (sizePx <= 0 || node.uri.scheme != VfsUri.SCHEME_LOCAL) return null
        val file = File(node.uri.path)
        if (!file.isFile || !file.canRead()) return null

        val pm = context.packageManager
        return when (val kind = inspectArchive(file)) {
            ArchiveKind.MonolithicApk -> loadIconFromApkFile(pm, file, sizePx)
            is ArchiveKind.SplitBundle -> loadIconFromSplitBundle(context, file, kind.entries, sizePx)
            ArchiveKind.Invalid -> null
        }
    }

    private fun loadIconFromApkFile(
        pm: PackageManager,
        file: File,
        sizePx: Int
    ): Bitmap? {
        val pkgInfo = getPackageArchiveInfoCompat(pm, file.absolutePath, 0) ?: return null
        val appInfo = pkgInfo.applicationInfo?.apply {
            sourceDir = file.absolutePath
            publicSourceDir = file.absolutePath
        } ?: return null

        val drawable = runCatching { appInfo.loadIcon(pm) }.getOrNull() ?: return null
        return drawable.toScaledBitmapOrNull(sizePx)
    }

    private fun loadIconFromSplitBundle(
        context: Context,
        bundleFile: File,
        entries: List<SplitApkEntry>,
        sizePx: Int
    ): Bitmap? {
        val candidates = entries.sortedWith(
            compareBy<SplitApkEntry>(
                { splitEntryPriority(it.name) },
                { -it.size }
            )
        )
        val pm = context.packageManager
        return runCatching {
            ZipFile(bundleFile).use { zip ->
                for (candidate in candidates) {
                    val entry = zip.getEntry(candidate.name) ?: continue
                    val tempApk = copyEntryToTemp(zip, entry, context.cacheDir) ?: continue
                    try {
                        val pkgInfo = getPackageArchiveInfoCompat(pm, tempApk.absolutePath, 0)
                            ?: continue
                        val appInfo = pkgInfo.applicationInfo ?: continue
                        if (appInfo.icon == 0 && candidates.size > 1) continue
                        appInfo.sourceDir = tempApk.absolutePath
                        appInfo.publicSourceDir = tempApk.absolutePath
                        val drawable = runCatching { appInfo.loadIcon(pm) }.getOrNull() ?: continue
                        return@use drawable.toScaledBitmapOrNull(sizePx)
                    } finally {
                        tempApk.delete()
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun Drawable.toScaledBitmapOrNull(sizePx: Int): Bitmap {
        val target = sizePx.coerceAtLeast(1)
        val bmp = createBitmap(target, target)
        val canvas = Canvas(bmp)
        setBounds(0, 0, target, target)
        draw(canvas)
        return bmp
    }

    fun queryInstalledComparison(
        pm: PackageManager,
        packageName: String,
        apkVersionCode: Long,
        apkSha256Set: Set<String>
    ): InstalledAppComparison? {
        val installed = loadInstalledPackageInfo(pm, packageName) ?: return null
        val installedCode = extractVersionCode(installed)
        val installedName = installed.versionName.orEmpty().ifEmpty { installedCode.toString() }
        val installedSha256 = extractSignatures(installed)
            .map { digestHex(it.toByteArray(), "SHA-256") }
            .toSet()

        val isDowngrade = apkVersionCode < installedCode
        val isSignatureMismatch = apkSha256Set.isNotEmpty() &&
                installedSha256.isNotEmpty() &&
                apkSha256Set != installedSha256

        return InstalledAppComparison(
            versionName = installedName,
            versionCode = installedCode,
            signatureSha256Set = installedSha256,
            isDowngrade = isDowngrade,
            isSignatureMismatch = isSignatureMismatch
        )
    }

    @Suppress("DEPRECATION")
    private fun loadArchivePackageInfo(pm: PackageManager, path: String): PackageInfo? {
        val primaryInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getPackageArchiveInfoCompat(pm, path, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            null
        }
        if (primaryInfo != null && extractSignatures(primaryInfo).isNotEmpty()) {
            return primaryInfo
        }

        val legacyInfo = getPackageArchiveInfoCompat(pm, path, PackageManager.GET_SIGNATURES)
        if (legacyInfo != null && extractSignatures(legacyInfo).isNotEmpty()) {
            return legacyInfo
        }

        return primaryInfo ?: legacyInfo ?: getPackageArchiveInfoCompat(pm, path, 0)
    }

    @Suppress("DEPRECATION")
    private fun getPackageArchiveInfoCompat(
        pm: PackageManager,
        path: String,
        flags: Int
    ): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(path, flags)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun loadInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(packageName, flags)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractVersionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSignatures(info: PackageInfo): List<Signature> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                val arr = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                if (!arr.isNullOrEmpty()) return arr.toList()
            }
        }
        return info.signatures?.toList().orEmpty()
    }

    private fun parseSignatureInfo(sig: Signature): ApkSignatureInfo {
        val bytes = sig.toByteArray()
        val sha256 = digestHex(bytes, "SHA-256")
        val sha1 = digestHex(bytes, "SHA-1")
        val subject = runCatching {
            val cf = CertificateFactory.getInstance("X.509")
            val cert = cf.generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
            cert.subjectX500Principal.name
        }.getOrDefault("")
        return ApkSignatureInfo(sha256 = sha256, sha1 = sha1, subject = subject)
    }

    private fun digestHex(bytes: ByteArray, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(bytes)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    private fun Drawable.toBitmapOrNull(): Bitmap? {
        if (this is BitmapDrawable && bitmap != null) return bitmap
        val w = intrinsicWidth.takeIf { it > 0 } ?: 128
        val h = intrinsicHeight.takeIf { it > 0 } ?: 128
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        return bmp
    }
}