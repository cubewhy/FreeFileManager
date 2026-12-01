package dev.cubewhy.freefilemanager.vfs.remote

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.vfs.remote.protocols.FtpProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.protocols.FtpsProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SftpProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.protocols.SmbProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.protocols.WebDavProtocolDescriptor
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.reflect.KClass

interface RemoteProtocolOptions {
    val defaultDisplayName: String
    val subtitle: String
}

data class RemoteStorageConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocolId: String,
    val options: RemoteProtocolOptions
) {
    val rootVfsUri: VfsUri get() = VfsUri.remote(id)
    val displayName: String get() = name.trim().ifEmpty { options.defaultDisplayName }
    val subtitle: String get() = options.subtitle
}

interface RemoteProtocolDescriptor<T : RemoteProtocolOptions> {
    val id: String
    val label: String
    val icon: ImageVector
    val optionsClass: KClass<T>

    val supportsChmod: Boolean get() = false
    val supportsSymlinks: Boolean get() = false

    fun defaultOptions(): T
    fun normalize(options: T): T = options
    fun isValid(options: T): Boolean
    fun serialize(options: T): JSONObject
    fun deserialize(json: JSONObject): T
    fun createClient(displayName: String, options: T, cacheDir: File): RemoteClient

    @Composable
    fun ConfigFields(
        options: T,
        onChange: (T) -> Unit
    )
}

class RemoteProtocolRegistry {
    private val descriptors = linkedMapOf<String, RemoteProtocolDescriptor<*>>()

    fun register(descriptor: RemoteProtocolDescriptor<*>) {
        descriptors[descriptor.id] = descriptor
    }

    fun all(): List<RemoteProtocolDescriptor<*>> = descriptors.values.toList()

    fun findById(id: String): RemoteProtocolDescriptor<*>? = descriptors[id]

    fun requireById(id: String): RemoteProtocolDescriptor<*> =
        descriptors[id] ?: throw IllegalArgumentException("Unknown remote protocol: $id")

    companion object {
        fun createDefault(): RemoteProtocolRegistry = RemoteProtocolRegistry().apply {
            register(SftpProtocolDescriptor)
            register(SmbProtocolDescriptor)
            register(WebDavProtocolDescriptor)
            register(FtpProtocolDescriptor)
            register(FtpsProtocolDescriptor)
        }
    }
}

internal fun <T : RemoteProtocolOptions> RemoteProtocolDescriptor<T>.cast(
    options: RemoteProtocolOptions
): T = optionsClass.java.cast(options)
    ?: throw IllegalArgumentException("Expected ${optionsClass.simpleName} for protocol '$id'")

internal fun <T : RemoteProtocolOptions> RemoteProtocolDescriptor<T>.normalizeErased(
    options: RemoteProtocolOptions
): RemoteProtocolOptions = normalize(cast(options))

internal fun <T : RemoteProtocolOptions> RemoteProtocolDescriptor<T>.isValidErased(
    options: RemoteProtocolOptions
): Boolean = isValid(cast(options))

internal fun <T : RemoteProtocolOptions> RemoteProtocolDescriptor<T>.serializeErased(
    options: RemoteProtocolOptions
): JSONObject = serialize(cast(options))

internal fun <T : RemoteProtocolOptions> RemoteProtocolDescriptor<T>.createClientErased(
    config: RemoteStorageConfig,
    cacheDir: File
): RemoteClient = createClient(config.displayName, cast(config.options), cacheDir)

@Composable
internal fun <T : RemoteProtocolOptions> RemoteProtocolDescriptor<T>.RenderConfigFields(
    options: RemoteProtocolOptions,
    onChange: (RemoteProtocolOptions) -> Unit
) {
    ConfigFields(options = cast(options), onChange = onChange)
}