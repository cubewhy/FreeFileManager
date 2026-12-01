package dev.cubewhy.freefilemanager.vfs.remote.protocols

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.remote.RemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolOptions
import dev.cubewhy.freefilemanager.vfs.remote.SftpRemoteClient
import org.json.JSONObject
import java.io.File

sealed interface SftpAuth {
    data class Password(val password: String = "") : SftpAuth
    data class PrivateKey(val privateKey: String = "", val passphrase: String = "") : SftpAuth
}

data class SftpOptions(
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val auth: SftpAuth = SftpAuth.Password(),
    val basePath: String = "/"
) : RemoteProtocolOptions {
    override val defaultDisplayName: String get() = host.ifBlank { "SFTP" }
    override val subtitle: String get() = "SFTP · $host:$port"
}

object SftpProtocolDescriptor : RemoteProtocolDescriptor<SftpOptions> {
    override val id: String = "sftp"
    override val label: String = "SFTP"
    override val icon = Icons.Default.Terminal
    override val optionsClass = SftpOptions::class
    override val supportsChmod: Boolean = true
    override val supportsSymlinks: Boolean = true

    override fun defaultOptions(): SftpOptions = SftpOptions()

    override fun normalize(options: SftpOptions): SftpOptions = options.copy(
        host = options.host.trim(),
        username = options.username.trim(),
        basePath = options.basePath.trim().ifEmpty { "/" }
    )

    override fun isValid(options: SftpOptions): Boolean =
        options.host.isNotBlank() && options.port in 1..65535 && options.username.isNotBlank()

    override fun serialize(options: SftpOptions): JSONObject = JSONObject().apply {
        put("host", options.host)
        put("port", options.port)
        put("username", options.username)
        put("basePath", options.basePath)
        when (val auth = options.auth) {
            is SftpAuth.Password -> {
                put("authType", "password")
                put("password", auth.password)
            }
            is SftpAuth.PrivateKey -> {
                put("authType", "key")
                put("privateKey", auth.privateKey)
                put("passphrase", auth.passphrase)
            }
        }
    }

    override fun deserialize(json: JSONObject): SftpOptions {
        val auth = if (json.optString("authType") == "key") {
            SftpAuth.PrivateKey(
                privateKey = json.optString("privateKey"),
                passphrase = json.optString("passphrase")
            )
        } else {
            SftpAuth.Password(password = json.optString("password"))
        }
        return SftpOptions(
            host = json.optString("host"),
            port = json.optInt("port", 22),
            username = json.optString("username"),
            auth = auth,
            basePath = json.optString("basePath", "/")
        )
    }

    override fun createClient(displayName: String, options: SftpOptions, cacheDir: File): RemoteClient =
        SftpRemoteClient(displayName, options)

    @Composable
    override fun ConfigFields(options: SftpOptions, onChange: (SftpOptions) -> Unit) {
        val context = LocalContext.current
        val keyPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()?.let { content ->
                    val pass = (options.auth as? SftpAuth.PrivateKey)?.passphrase.orEmpty()
                    onChange(options.copy(auth = SftpAuth.PrivateKey(content, pass)))
                }
            }
        }

        HostPortRow(
            host = options.host,
            port = options.port,
            hostPlaceholder = "192.168.1.10",
            onHostChange = { onChange(options.copy(host = it)) },
            onPortChange = { onChange(options.copy(port = it)) }
        )
        OutlinedTextField(
            value = options.username,
            onValueChange = { onChange(options.copy(username = it)) },
            label = { Text(stringResource(R.string.remote_username)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        val useKey = options.auth is SftpAuth.PrivateKey
        RemoteSwitchRow(
            label = stringResource(R.string.remote_sftp_use_key),
            checked = useKey,
            onCheckedChange = { checked ->
                onChange(
                    options.copy(
                        auth = if (checked) SftpAuth.PrivateKey() else SftpAuth.Password()
                    )
                )
            }
        )

        when (val auth = options.auth) {
            is SftpAuth.Password -> {
                SecretTextField(
                    value = auth.password,
                    label = stringResource(R.string.remote_password),
                    onValueChange = { onChange(options.copy(auth = auth.copy(password = it))) }
                )
            }
            is SftpAuth.PrivateKey -> {
                OutlinedTextField(
                    value = auth.privateKey,
                    onValueChange = { onChange(options.copy(auth = auth.copy(privateKey = it))) },
                    label = { Text(stringResource(R.string.remote_sftp_private_key)) },
                    placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { keyPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.remote_sftp_import_key))
                }
                SecretTextField(
                    value = auth.passphrase,
                    label = stringResource(R.string.remote_sftp_passphrase),
                    onValueChange = { onChange(options.copy(auth = auth.copy(passphrase = it))) }
                )
            }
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