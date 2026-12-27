package dev.cubewhy.freefilemanager.server

import android.content.Context
import android.os.Environment
import androidx.core.content.edit
import dev.cubewhy.freefilemanager.vfs.VfsUri
import java.net.Inet4Address
import java.net.NetworkInterface

data class ServerPermissions(
    val readOnly: Boolean = false,
    val allowUpload: Boolean = true,
    val allowDelete: Boolean = true,
    val allowRenameMove: Boolean = true,
) {
    val canUpload: Boolean get() = !readOnly && allowUpload
    val canDelete: Boolean get() = !readOnly && allowDelete
    val canRenameMove: Boolean get() = !readOnly && allowRenameMove
}

data class ServerConfig(
    val rootUri: VfsUri = VfsUri.local(Environment.getExternalStorageDirectory().absolutePath),
    val ftpPort: Int = 2121,
    val webDavPort: Int = 8080,
    val allowAnonymous: Boolean = false,
    val username: String = "user",
    val password: String = "password123456",
    val permissions: ServerPermissions = ServerPermissions()
)

data class ServerRuntimeState(
    val ftpRunning: Boolean = false,
    val webDavRunning: Boolean = false,
    val ftpPort: Int = 2121,
    val webDavPort: Int = 8080,
    val lanAddresses: List<String> = emptyList(),
    val lastError: String? = null
) {
    val isAnyRunning: Boolean get() = ftpRunning || webDavRunning
}

class ServerConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("ffm_file_server", Context.MODE_PRIVATE)

    fun load(): ServerConfig {
        val defaultRoot = VfsUri.local(Environment.getExternalStorageDirectory().absolutePath)
        val rootRaw = prefs.getString(KEY_ROOT_URI, null)
        return ServerConfig(
            rootUri = if (!rootRaw.isNullOrBlank()) VfsUri.parse(rootRaw) else defaultRoot,
            ftpPort = prefs.getInt(KEY_FTP_PORT, 2121).coerceIn(1024, 65535),
            webDavPort = prefs.getInt(KEY_WEBDAV_PORT, 8080).coerceIn(1024, 65535),
            allowAnonymous = prefs.getBoolean(KEY_ALLOW_ANON, false),
            username = prefs.getString(KEY_USERNAME, "user").orEmpty().ifBlank { "user" },
            password = prefs.getString(KEY_PASSWORD, "password123456").orEmpty(),
            permissions = ServerPermissions(
                readOnly = prefs.getBoolean(KEY_READ_ONLY, false),
                allowUpload = prefs.getBoolean(KEY_ALLOW_UPLOAD, true),
                allowDelete = prefs.getBoolean(KEY_ALLOW_DELETE, true),
                allowRenameMove = prefs.getBoolean(KEY_ALLOW_RENAME_MOVE, true),
            )
        )
    }

    fun save(config: ServerConfig) {
        prefs.edit {
            putString(KEY_ROOT_URI, config.rootUri.toUriString())
            putInt(KEY_FTP_PORT, config.ftpPort)
            putInt(KEY_WEBDAV_PORT, config.webDavPort)
            putBoolean(KEY_ALLOW_ANON, config.allowAnonymous)
            putString(KEY_USERNAME, config.username)
            putString(KEY_PASSWORD, config.password)
            putBoolean(KEY_READ_ONLY, config.permissions.readOnly)
            putBoolean(KEY_ALLOW_UPLOAD, config.permissions.allowUpload)
            putBoolean(KEY_ALLOW_DELETE, config.permissions.allowDelete)
            putBoolean(KEY_ALLOW_RENAME_MOVE, config.permissions.allowRenameMove)
        }
    }

    companion object {
        private const val KEY_ROOT_URI = "root_uri"
        private const val KEY_FTP_PORT = "ftp_port"
        private const val KEY_WEBDAV_PORT = "webdav_port"
        private const val KEY_ALLOW_ANON = "allow_anonymous"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_READ_ONLY = "perm_read_only"
        private const val KEY_ALLOW_UPLOAD = "perm_allow_upload"
        private const val KEY_ALLOW_DELETE = "perm_allow_delete"
        private const val KEY_ALLOW_RENAME_MOVE = "perm_allow_rename_move"
    }
}

object LanAddressResolver {
    fun getLanIpv4Addresses(): List<String> {
        val result = linkedSetOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            if (interfaces != null) {
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            addr.hostAddress?.let { result.add(it) }
                        }
                    }
                }
            }
        } catch (_: Throwable) {}
        return result.sortedBy {
            when {
                it.startsWith("192.168.") -> 0
                it.startsWith("10.") -> 1
                it.startsWith("172.") -> 2
                else -> 3
            }
        }
    }
}