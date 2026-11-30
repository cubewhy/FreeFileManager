package dev.cubewhy.freefilemanager.vfs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale

enum class ExternalStorageKind {
    SD_CARD,
    USB
}

data class DetectedExternalStorage(
    val id: String,
    val uuid: String?,
    val label: String,
    val path: String,
    val kind: ExternalStorageKind,
    val canAccessDirectly: Boolean,
    val storageVolume: StorageVolume?
) {
    val vfsUri: VfsUri get() = VfsUri.local(path)
}

class ExternalStorageMonitor(private val context: Context) {
    private val appContext = context.applicationContext
    private val storageManager = appContext.getSystemService(StorageManager::class.java)

    private var api30CallbackHandle: Any? = null
    private var mediaReceiver: BroadcastReceiver? = null

    fun scan(isPrivilegedBackend: Boolean): List<DetectedExternalStorage> {
        val result = linkedMapOf<String, DetectedExternalStorage>()
        val fallbackRoots = discoverRemovableRootsFromExternalDirs()

        storageManager?.storageVolumes.orEmpty().forEach { volume ->
            if (!volume.isRemovable || volume.isPrimary) return@forEach
            if (volume.state != Environment.MEDIA_MOUNTED &&
                volume.state != Environment.MEDIA_MOUNTED_READ_ONLY
            ) {
                return@forEach
            }

            val uuid = volume.uuid?.takeIf { it.isNotBlank() }
            val path = resolveVolumePath(volume, uuid, fallbackRoots) ?: return@forEach
            val label = runCatching { volume.getDescription(appContext) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: uuid
                ?: File(path).name

            val directAccess = isPrivilegedBackend || canReadDirectoryDirectly(path)
            val id = uuid ?: path
            result[id] = DetectedExternalStorage(
                id = id,
                uuid = uuid,
                label = label,
                path = path,
                kind = classifyKind(label, path),
                canAccessDirectly = directAccess,
                storageVolume = volume
            )
        }

        // 兜底：部分设备/Root 环境下未进入 storageVolumes 但已挂载在 /storage 下的可移动卷
        val knownPaths = result.values.map { it.path }.toSet()
        fallbackRoots.forEach { path ->
            if (path in knownPaths) return@forEach
            val name = File(path).name
            result[path] = DetectedExternalStorage(
                id = name,
                uuid = name,
                label = name,
                path = path,
                kind = classifyKind(name, path),
                canAccessDirectly = isPrivilegedBackend || canReadDirectoryDirectly(path),
                storageVolume = null
            )
        }

        return result.values.toList()
    }

    fun startObserving(onChanged: () -> Unit) {
        stopObserving()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            api30CallbackHandle = Api30VolumeCallbackBridge.register(
                context = appContext,
                storageManager = storageManager,
                onChanged = onChanged
            )
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                onChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        mediaReceiver = receiver
    }

    fun stopObserving() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            api30CallbackHandle?.let {
                Api30VolumeCallbackBridge.unregister(storageManager, it)
            }
        }
        api30CallbackHandle = null

        mediaReceiver?.let { receiver ->
            runCatching { appContext.unregisterReceiver(receiver) }
        }
        mediaReceiver = null
    }

    fun createSafGrantIntent(storage: DetectedExternalStorage): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            storage.storageVolume?.let { vol ->
                return vol.createOpenDocumentTreeIntent()
            }
        }
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
    }

    private fun resolveVolumePath(
        volume: StorageVolume,
        uuid: String?,
        fallbackRoots: List<String>
    ): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            volume.directory?.absolutePath?.let { return it }
        }
        if (uuid != null) {
            fallbackRoots.firstOrNull { File(it).name.equals(uuid, ignoreCase = true) }
                ?.let { return it }
            val standard = File("/storage/$uuid")
            if (standard.exists()) return standard.absolutePath
        }
        return null
    }

    private fun discoverRemovableRootsFromExternalDirs(): List<String> {
        val primaryRoot = Environment.getExternalStorageDirectory().absolutePath
        return appContext.getExternalFilesDirs(null)
            .orEmpty()
            .filterNotNull()
            .mapNotNull { dir ->
                val full = dir.absolutePath
                val marker = "/Android/data/"
                val idx = full.indexOf(marker)
                if (idx > 0) full.substring(0, idx) else null
            }
            .distinct()
            .filter { it != primaryRoot && File(it).exists() }
    }

    private fun canReadDirectoryDirectly(path: String): Boolean {
        val dir = File(path)
        return runCatching { dir.exists() && dir.canRead() && dir.list() != null }
            .getOrDefault(false)
    }

    private fun classifyKind(label: String, path: String): ExternalStorageKind {
        val text = "$label$path".lowercase(Locale.US)
        return if (
            text.contains("usb") ||
            text.contains("otg") ||
            text.contains("u盘") ||
            text.contains("mass storage")
        ) {
            ExternalStorageKind.USB
        } else {
            ExternalStorageKind.SD_CARD
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private object Api30VolumeCallbackBridge {
        fun register(
            context: Context,
            storageManager: StorageManager,
            onChanged: () -> Unit
        ): StorageManager.StorageVolumeCallback {
            val callback = object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    if (volume.isRemovable && !volume.isPrimary) {
                        onChanged()
                    }
                }
            }
            storageManager.registerStorageVolumeCallback(context.mainExecutor, callback)
            return callback
        }

        fun unregister(storageManager: StorageManager, handle: Any) {
            val callback = handle as? StorageManager.StorageVolumeCallback ?: return
            runCatching { storageManager.unregisterStorageVolumeCallback(callback) }
        }
    }

    companion object {
        fun isSafMountForVolumeRoot(
            storage: DetectedExternalStorage,
            mount: MountedStorage
        ): Boolean {
            val uuid = storage.uuid ?: return false
            val treeUri = runCatching { Uri.parse(mount.treeUri) }.getOrNull() ?: return false
            if (treeUri.authority != "com.android.externalstorage.documents") return false
            val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
                ?: return false
            return treeDocId.equals("$uuid:", ignoreCase = true) ||
                    treeDocId.equals(uuid, ignoreCase = true)
        }
    }
}