package dev.cubewhy.freefilemanager.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GitHubRelease(
    val tagName: String,
    val title: String,
    val body: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(
        val currentVersion: String,
        val release: GitHubRelease
    ) : UpdateCheckResult

    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

object UpdateChecker {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/cubewhy/FreeFileManager/releases/latest"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatestRelease(context: Context): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            val currentVersion = readCurrentVersionName(context)
            runCatching {
                val request = Request.Builder()
                    .url(LATEST_RELEASE_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "FreeFileManager/$currentVersion")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val raw = response.body?.string()
                        ?: throw IOException("Empty response body")
                    parseRelease(JSONObject(raw))
                }
            }.fold(
                onSuccess = { release ->
                    if (isNewerVersion(release.tagName, currentVersion)) {
                        UpdateCheckResult.UpdateAvailable(
                            currentVersion = currentVersion,
                            release = release
                        )
                    } else {
                        UpdateCheckResult.UpToDate(currentVersion)
                    }
                },
                onFailure = { err ->
                    UpdateCheckResult.Failed(err.message ?: "Unknown error")
                }
            )
        }

    private fun parseRelease(json: JSONObject): GitHubRelease {
        val tagName = json.optString("tag_name").trim()
        val name = json.optString("name").trim().ifEmpty { tagName }
        val body = json.optString("body").trim()
        val htmlUrl = json.optString("html_url").trim()
            .ifEmpty { "https://github.com/cubewhy/FreeFileManager/releases" }

        var apkUrl: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val assetName = asset.optString("name")
                val downloadUrl = asset.optString("browser_download_url")
                if (assetName.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                    apkUrl = downloadUrl
                    break
                }
            }
        }

        return GitHubRelease(
            tagName = tagName,
            title = name,
            body = body,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkUrl
        )
    }

    @Suppress("DEPRECATION")
    fun readCurrentVersionName(context: Context): String {
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
        }.getOrNull()
        return pkgInfo?.versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
    }

    internal fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val latestParts = parseNumericParts(latestTag)
        val currentParts = parseNumericParts(currentVersion)
        if (latestParts.isEmpty() || currentParts.isEmpty()) return false

        val maxLen = maxOf(latestParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val latest = latestParts.getOrElse(i) { 0 }
            val current = currentParts.getOrElse(i) { 0 }
            if (latest != current) {
                return latest > current
            }
        }
        return false
    }

    private fun parseNumericParts(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        return cleaned.split('.').mapNotNull { it.toIntOrNull() }
    }
}