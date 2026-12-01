package dev.cubewhy.freefilemanager.vfs.remote.protocols

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.remote.RemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolOptions
import dev.cubewhy.freefilemanager.vfs.remote.WebDavRemoteClient
import org.json.JSONObject
import java.io.File

data class WebDavOptions(
    val host: String = "",
    val port: Int = 443,
    val useHttps: Boolean = true,
    val username: String = "",
    val password: String = "",
    val anonymous: Boolean = false,
    val basePath: String = "/",
    val trustSelfSignedCert: Boolean = false
) : RemoteProtocolOptions {
    override val defaultDisplayName: String get() = host.ifBlank { "WebDAV" }
    override val subtitle: String
        get() = "WebDAV · ${if (useHttps) "https" else "http"}://$host:$port"
}

object WebDavProtocolDescriptor : RemoteProtocolDescriptor<WebDavOptions> {
    override val id: String = "webdav"
    override val label: String = "WebDAV"
    override val icon = Icons.Default.CloudQueue
    override val optionsClass = WebDavOptions::class

    override fun defaultOptions(): WebDavOptions = WebDavOptions()

    override fun normalize(options: WebDavOptions): WebDavOptions {
        val trimmedHost = options.host.trim()
        if (trimmedHost.startsWith("http://", true) || trimmedHost.startsWith("https://", true)) {
            val parsed = runCatching { Uri.parse(trimmedHost) }.getOrNull()
            if (parsed != null && !parsed.host.isNullOrBlank()) {
                val https = parsed.scheme.equals("https", ignoreCase = true)
                return options.copy(
                    host = parsed.host!!,
                    useHttps = https,
                    port = parsed.port.takeIf { it > 0 } ?: if (https) 443 else 80,
                    basePath = parsed.path?.takeIf { it.isNotBlank() } ?: options.basePath.ifBlank { "/" },
                    username = if (options.anonymous) "" else options.username.trim(),
                    password = if (options.anonymous) "" else options.password
                )
            }
        }
        return options.copy(
            host = trimmedHost,
            username = if (options.anonymous) "" else options.username.trim(),
            password = if (options.anonymous) "" else options.password,
            basePath = options.basePath.trim().ifEmpty { "/" }
        )
    }

    override fun isValid(options: WebDavOptions): Boolean =
        options.host.isNotBlank() && options.port in 1..65535

    override fun serialize(options: WebDavOptions): JSONObject = JSONObject().apply {
        put("host", options.host)
        put("port", options.port)
        put("useHttps", options.useHttps)
        put("username", options.username)
        put("password", options.password)
        put("anonymous", options.anonymous)
        put("basePath", options.basePath)
        put("trustSelfSignedCert", options.trustSelfSignedCert)
    }

    override fun deserialize(json: JSONObject): WebDavOptions = WebDavOptions(
        host = json.optString("host"),
        port = json.optInt("port", if (json.optBoolean("useHttps", true)) 443 else 80),
        useHttps = json.optBoolean("useHttps", true),
        username = json.optString("username"),
        password = json.optString("password"),
        anonymous = json.optBoolean("anonymous", false),
        basePath = json.optString("basePath", "/"),
        trustSelfSignedCert = json.optBoolean("trustSelfSignedCert", false)
    )

    override fun createClient(displayName: String, options: WebDavOptions, cacheDir: File): RemoteClient =
        WebDavRemoteClient(displayName, options, cacheDir)

    @Composable
    override fun ConfigFields(options: WebDavOptions, onChange: (WebDavOptions) -> Unit) {
        HostPortRow(
            host = options.host,
            port = options.port,
            hostPlaceholder = "dav.example.com",
            onHostChange = { onChange(options.copy(host = it)) },
            onPortChange = { onChange(options.copy(port = it)) }
        )
        RemoteSwitchRow(
            label = stringResource(R.string.remote_webdav_https),
            checked = options.useHttps,
            onCheckedChange = { https ->
                val oldDefault = if (options.useHttps) 443 else 80
                val nextPort = if (options.port == oldDefault) (if (https) 443 else 80) else options.port
                onChange(options.copy(useHttps = https, port = nextPort))
            }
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
        if (options.useHttps) {
            RemoteSwitchRow(
                label = stringResource(R.string.remote_trust_self_signed),
                checked = options.trustSelfSignedCert,
                onCheckedChange = { onChange(options.copy(trustSelfSignedCert = it)) }
            )
        }
    }
}