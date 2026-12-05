package dev.cubewhy.freefilemanager.backend

import android.content.Context
import androidx.core.content.edit

class BackendManager(context: Context) {
    private val prefs = context.getSharedPreferences("ffm_settings", Context.MODE_PRIVATE)
    var customSuPath: String = loadCustomSuPath()
        private set

    val standardBackend = StandardFsBackend()
    val rootBackend = RootFsBackend(context.applicationContext) { customSuPath }
    val shizukuBackend = ShizukuFsBackend(context.applicationContext)

    private val backends: Map<BackendMode, FsBackend> = mapOf(
        BackendMode.NO_ROOT to standardBackend,
        BackendMode.ROOT to rootBackend,
        BackendMode.SHIZUKU to shizukuBackend
    )

    var currentMode: BackendMode = loadMode()
        private set

    val activeBackend: FsBackend
        get() = backends.getValue(currentMode)

    fun setMode(mode: BackendMode) {
        if (currentMode == BackendMode.ROOT && mode != BackendMode.ROOT) {
            rootBackend.close()
        }
        currentMode = mode
        prefs.edit { putString(KEY_BACKEND_MODE, mode.name) }
    }

    fun close() {
        backends.values.forEach { it.close() }
    }

    fun backendFor(mode: BackendMode): FsBackend = backends.getValue(mode)

    suspend fun installApkViaShizuku(
        pfd: android.os.ParcelFileDescriptor,
        size: Long,
        args: Array<String>
    ): String {
        return shizukuBackend.installApk(pfd, size, args)
    }

    suspend fun installApksViaShizuku(
        pfds: Array<android.os.ParcelFileDescriptor>,
        sizes: LongArray,
        args: Array<String>
    ): String {
        return shizukuBackend.installApks(pfds, sizes, args)
    }

    suspend fun uninstallViaShizuku(packageName: String): String {
        return shizukuBackend.uninstallPackage(packageName)
    }

    private fun loadMode(): BackendMode {
        val saved = prefs.getString(KEY_BACKEND_MODE, BackendMode.NO_ROOT.name)
        return runCatching { BackendMode.valueOf(saved ?: BackendMode.NO_ROOT.name) }
            .getOrDefault(BackendMode.NO_ROOT)
    }

    fun setCustomSuPath(path: String) {
        val normalized = path.trim()
        if (normalized == customSuPath) return
        customSuPath = normalized
        prefs.edit { putString(KEY_CUSTOM_SU_PATH, normalized) }
        rootBackend.close()
        RootFsBackend.configureShell(normalized)
    }

    private fun loadCustomSuPath(): String {
        return prefs.getString(KEY_CUSTOM_SU_PATH, "").orEmpty().trim()
    }

    companion object {
        private const val KEY_BACKEND_MODE = "backend_mode"
        private const val KEY_CUSTOM_SU_PATH = "custom_su_path"
    }
}