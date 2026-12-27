package dev.cubewhy.freefilemanager.server

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.cubewhy.freefilemanager.vfs.VfsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object FileServerManager {
    @Volatile
    private var vfsManager: VfsManager? = null

    private var ftpEngine: FtpServerEngine? = null
    private var webDavEngine: WebDavServerEngine? = null

    private val _state = MutableStateFlow(ServerRuntimeState())
    val state: StateFlow<ServerRuntimeState> = _state.asStateFlow()

    fun attachVfs(manager: VfsManager) {
        vfsManager = manager
        refreshLanAddresses()
    }

    fun refreshLanAddresses() {
        _state.update { it.copy(lanAddresses = LanAddressResolver.getLanIpv4Addresses()) }
    }

    @Synchronized
    fun startFtp(context: Context, config: ServerConfig): Result<Unit> {
        val vfs = vfsManager ?: return Result.failure(IllegalStateException("VFS not initialized"))
        stopFtpInternal()
        return runCatching {
            val engine = FtpServerEngine(vfs, config)
            engine.start()
            ftpEngine = engine
            _state.update {
                it.copy(
                    ftpRunning = true,
                    ftpPort = config.ftpPort,
                    lanAddresses = LanAddressResolver.getLanIpv4Addresses(),
                    lastError = null
                )
            }
            syncForegroundService(context)
        }.onFailure { err ->
            _state.update { it.copy(ftpRunning = false, lastError = err.message) }
        }
    }

    @Synchronized
    fun stopFtp(context: Context) {
        stopFtpInternal()
        _state.update { it.copy(ftpRunning = false) }
        syncForegroundService(context)
    }

    @Synchronized
    fun startWebDav(context: Context, config: ServerConfig): Result<Unit> {
        val vfs = vfsManager ?: return Result.failure(IllegalStateException("VFS not initialized"))
        stopWebDavInternal()
        return runCatching {
            val engine = WebDavServerEngine(vfs, config)
            engine.start()
            webDavEngine = engine
            _state.update {
                it.copy(
                    webDavRunning = true,
                    webDavPort = config.webDavPort,
                    lanAddresses = LanAddressResolver.getLanIpv4Addresses(),
                    lastError = null
                )
            }
            syncForegroundService(context)
        }.onFailure { err ->
            _state.update { it.copy(webDavRunning = false, lastError = err.message) }
        }
    }

    @Synchronized
    fun stopWebDav(context: Context) {
        stopWebDavInternal()
        _state.update { it.copy(webDavRunning = false) }
        syncForegroundService(context)
    }

    @Synchronized
    fun stopAll(context: Context) {
        stopFtpInternal()
        stopWebDavInternal()
        _state.update { it.copy(ftpRunning = false, webDavRunning = false) }
        syncForegroundService(context)
    }

    private fun stopFtpInternal() {
        try { ftpEngine?.stop() } catch (_: Throwable) {}
        ftpEngine = null
    }

    private fun stopWebDavInternal() {
        try { webDavEngine?.stop() } catch (_: Throwable) {}
        webDavEngine = null
    }

    private fun syncForegroundService(context: Context) {
        val appCtx = context.applicationContext
        val intent = Intent(appCtx, FileServerService::class.java)
        if (_state.value.isAnyRunning) {
            ContextCompat.startForegroundService(appCtx, intent)
        } else {
            appCtx.stopService(intent)
        }
    }
}