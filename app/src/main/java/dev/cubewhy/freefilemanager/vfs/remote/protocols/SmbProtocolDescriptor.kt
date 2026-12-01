package dev.cubewhy.freefilemanager.vfs.remote.protocols

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.remote.RemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolOptions
import dev.cubewhy.freefilemanager.vfs.remote.SmbRemoteClient
import org.json.JSONObject
import java.io.File

data class SmbOptions(
    val host: String = "",
    val port: Int = 445,
    val share: String = "",
    val domain: String = "",
    val username: String = "",
    val password: String = "",
    val anonymous: Boolean = false,
    val basePath: String = "/"
) : RemoteProtocolOptions {
    override val defaultDisplayName: String
        get() = if (share.isNotBlank()) "$host/$share" else host.ifBlank { "SMB" }
    override val subtitle: String
        get() = "SMB · $host:$port/${share.trim('/').ifEmpty { "?" }}"
}

object SmbProtocolDescriptor : RemoteProtocolDescriptor<SmbOptions> {
    override val id: String = "smb"
    override val label: String = "SMB"
    override val icon = Icons.Default.Lan
    override val optionsClass = SmbOptions::class

    override fun defaultOptions(): SmbOptions = SmbOptions()

    override fun normalize(options: SmbOptions): SmbOptions = options.copy(
        host = options.host.trim(),
        share = options.share.trim().trim('/', '\\'),
        domain = options.domain.trim(),
        username = if (options.anonymous) "" else options.username.trim(),
        password = if (options.anonymous) "" else options.password,
        basePath = options.basePath.trim().ifEmpty { "/" }
    )

    override fun isValid(options: SmbOptions): Boolean =
        options.host.isNotBlank() && options.port in 1..65535 && options.share.isNotBlank()

    override fun serialize(options: SmbOptions): JSONObject = JSONObject().apply {
        put("host", options.host)
        put("port", options.port)
        put("share", options.share)
        put("domain", options.domain)
        put("username", options.username)
        put("password", options.password)
        put("anonymous", options.anonymous)
        put("basePath", options.basePath)
    }

    override fun deserialize(json: JSONObject): SmbOptions = SmbOptions(
        host = json.optString("host"),
        port = json.optInt("port", 445),
        share = json.optString("share"),
        domain = json.optString("domain"),
        username = json.optString("username"),
        password = json.optString("password"),
        anonymous = json.optBoolean("anonymous", false),
        basePath = json.optString("basePath", "/")
    )

    override fun createClient(displayName: String, options: SmbOptions, cacheDir: File): RemoteClient =
        SmbRemoteClient(displayName, options)

    @Composable
    override fun ConfigFields(options: SmbOptions, onChange: (SmbOptions) -> Unit) {
        HostPortRow(
            host = options.host,
            port = options.port,
            hostPlaceholder = "192.168.1.10",
            onHostChange = { onChange(options.copy(host = it)) },
            onPortChange = { onChange(options.copy(port = it)) }
        )
        OutlinedTextField(
            value = options.share,
            onValueChange = { onChange(options.copy(share = it)) },
            label = { Text(stringResource(R.string.remote_smb_share)) },
            placeholder = { Text("Public") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = options.domain,
            onValueChange = { onChange(options.copy(domain = it)) },
            label = { Text(stringResource(R.string.remote_smb_domain)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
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