package dev.cubewhy.freefilemanager.vfs.remote.protocols

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.remote.FtpRemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.RemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolOptions
import org.json.JSONObject
import java.io.File

data class FtpOptions(
    val host: String = "",
    val port: Int = 21,
    val username: String = "",
    val password: String = "",
    val anonymous: Boolean = false,
    val passiveMode: Boolean = true,
    val encoding: String = "UTF-8",
    val basePath: String = "/"
) : RemoteProtocolOptions {
    override val defaultDisplayName: String get() = host.ifBlank { "FTP" }
    override val subtitle: String get() = "FTP · $host:$port"
}

data class FtpsOptions(
    val host: String = "",
    val port: Int = 21,
    val username: String = "",
    val password: String = "",
    val anonymous: Boolean = false,
    val implicitTls: Boolean = false,
    val passiveMode: Boolean = true,
    val encoding: String = "UTF-8",
    val trustSelfSignedCert: Boolean = false,
    val basePath: String = "/"
) : RemoteProtocolOptions {
    override val defaultDisplayName: String get() = host.ifBlank { "FTPS" }
    override val subtitle: String
        get() = "FTPS (${if (implicitTls) "Implicit" else "Explicit"}) · $host:$port"
}

object FtpProtocolDescriptor : RemoteProtocolDescriptor<FtpOptions> {
    override val id: String = "ftp"
    override val label: String = "FTP"
    override val icon = Icons.Default.CloudQueue
    override val optionsClass = FtpOptions::class

    override fun defaultOptions(): FtpOptions = FtpOptions()

    override fun normalize(options: FtpOptions): FtpOptions = options.copy(
        host = options.host.trim(),
        username = if (options.anonymous) "" else options.username.trim(),
        password = if (options.anonymous) "" else options.password,
        encoding = options.encoding.ifBlank { "UTF-8" },
        basePath = options.basePath.trim().ifEmpty { "/" }
    )

    override fun isValid(options: FtpOptions): Boolean =
        options.host.isNotBlank() && options.port in 1..65535

    override fun serialize(options: FtpOptions): JSONObject = JSONObject().apply {
        put("host", options.host)
        put("port", options.port)
        put("username", options.username)
        put("password", options.password)
        put("anonymous", options.anonymous)
        put("passiveMode", options.passiveMode)
        put("encoding", options.encoding)
        put("basePath", options.basePath)
    }

    override fun deserialize(json: JSONObject): FtpOptions = FtpOptions(
        host = json.optString("host"),
        port = json.optInt("port", 21),
        username = json.optString("username"),
        password = json.optString("password"),
        anonymous = json.optBoolean("anonymous", false),
        passiveMode = json.optBoolean("passiveMode", true),
        encoding = json.optString("encoding", "UTF-8").ifBlank { "UTF-8" },
        basePath = json.optString("basePath", "/")
    )

    override fun createClient(displayName: String, options: FtpOptions, cacheDir: File): RemoteClient =
        FtpRemoteClient.forFtp(displayName, options)

    @Composable
    override fun ConfigFields(options: FtpOptions, onChange: (FtpOptions) -> Unit) {
        HostPortRow(
            host = options.host,
            port = options.port,
            hostPlaceholder = "192.168.1.10",
            onHostChange = { onChange(options.copy(host = it)) },
            onPortChange = { onChange(options.copy(port = it)) }
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_ftp_passive),
            checked = options.passiveMode,
            onCheckedChange = { onChange(options.copy(passiveMode = it)) }
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_anonymous),
            checked = options.anonymous,
            onCheckedChange = { onChange(options.copy(anonymous = it)) }
        )
        if (!options.anonymous) {
            OutlinedTextField(
                value = options.username,
                onValueChange = { onChange(options.copy(username = it)) },
                label = { Text(stringResource(R.string.remote_username)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            SecretTextField(
                value = options.password,
                label = stringResource(R.string.remote_password),
                onValueChange = { onChange(options.copy(password = it)) }
            )
        }
        OutlinedTextField(
            value = options.basePath,
            onValueChange = { onChange(options.copy(basePath = it)) },
            label = { Text(stringResource(R.string.remote_base_path)) },
            placeholder = { Text("/") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

object FtpsProtocolDescriptor : RemoteProtocolDescriptor<FtpsOptions> {
    override val id: String = "ftps"
    override val label: String = "FTPS"
    override val icon = Icons.Default.Lock
    override val optionsClass = FtpsOptions::class

    override fun defaultOptions(): FtpsOptions = FtpsOptions()

    override fun normalize(options: FtpsOptions): FtpsOptions = options.copy(
        host = options.host.trim(),
        username = if (options.anonymous) "" else options.username.trim(),
        password = if (options.anonymous) "" else options.password,
        encoding = options.encoding.ifBlank { "UTF-8" },
        basePath = options.basePath.trim().ifEmpty { "/" }
    )

    override fun isValid(options: FtpsOptions): Boolean =
        options.host.isNotBlank() && options.port in 1..65535

    override fun serialize(options: FtpsOptions): JSONObject = JSONObject().apply {
        put("host", options.host)
        put("port", options.port)
        put("username", options.username)
        put("password", options.password)
        put("anonymous", options.anonymous)
        put("implicitTls", options.implicitTls)
        put("passiveMode", options.passiveMode)
        put("encoding", options.encoding)
        put("trustSelfSignedCert", options.trustSelfSignedCert)
        put("basePath", options.basePath)
    }

    override fun deserialize(json: JSONObject): FtpsOptions = FtpsOptions(
        host = json.optString("host"),
        port = json.optInt("port", if (json.optBoolean("implicitTls", false)) 990 else 21),
        username = json.optString("username"),
        password = json.optString("password"),
        anonymous = json.optBoolean("anonymous", false),
        implicitTls = json.optBoolean("implicitTls", false),
        passiveMode = json.optBoolean("passiveMode", true),
        encoding = json.optString("encoding", "UTF-8").ifBlank { "UTF-8" },
        trustSelfSignedCert = json.optBoolean("trustSelfSignedCert", false),
        basePath = json.optString("basePath", "/")
    )

    override fun createClient(displayName: String, options: FtpsOptions, cacheDir: File): RemoteClient =
        FtpRemoteClient.forFtps(displayName, options)

    @Composable
    override fun ConfigFields(options: FtpsOptions, onChange: (FtpsOptions) -> Unit) {
        HostPortRow(
            host = options.host,
            port = options.port,
            hostPlaceholder = "192.168.1.10",
            onHostChange = { onChange(options.copy(host = it)) },
            onPortChange = { onChange(options.copy(port = it)) }
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_ftps_implicit),
            checked = options.implicitTls,
            onCheckedChange = { implicit ->
                val oldDefault = if (options.implicitTls) 990 else 21
                val nextPort = if (options.port == oldDefault) (if (implicit) 990 else 21) else options.port
                onChange(options.copy(implicitTls = implicit, port = nextPort))
            }
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_ftp_passive),
            checked = options.passiveMode,
            onCheckedChange = { onChange(options.copy(passiveMode = it)) }
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_anonymous),
            checked = options.anonymous,
            onCheckedChange = { onChange(options.copy(anonymous = it)) }
        )
        if (!options.anonymous) {
            OutlinedTextField(
                value = options.username,
                onValueChange = { onChange(options.copy(username = it)) },
                label = { Text(stringResource(R.string.remote_username)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            SecretTextField(
                value = options.password,
                label = stringResource(R.string.remote_password),
                onValueChange = { onChange(options.copy(password = it)) }
            )
        }
        OutlinedTextField(
            value = options.basePath,
            onValueChange = { onChange(options.copy(basePath = it)) },
            label = { Text(stringResource(R.string.remote_base_path)) },
            placeholder = { Text("/") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_trust_self_signed),
            checked = options.trustSelfSignedCert,
            onCheckedChange = { onChange(options.copy(trustSelfSignedCert = it)) }
        )
    }
}