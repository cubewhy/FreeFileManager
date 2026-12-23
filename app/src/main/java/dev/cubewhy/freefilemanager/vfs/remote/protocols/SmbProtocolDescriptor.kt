package dev.cubewhy.freefilemanager.vfs.remote.protocols

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.remote.DiscoveredSmbHost
import dev.cubewhy.freefilemanager.vfs.remote.RemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolDescriptor
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolOptions
import dev.cubewhy.freefilemanager.vfs.remote.SmbDiscovery
import dev.cubewhy.freefilemanager.vfs.remote.SmbRemoteClient
import dev.cubewhy.freefilemanager.vfs.remote.SmbShareEnumerator
import dev.cubewhy.freefilemanager.vfs.remote.SmbShareInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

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
        val scope = rememberCoroutineScope()
        val latestOptions by rememberUpdatedState(options)
        val latestOnChange by rememberUpdatedState(onChange)
        val sharesFailedFallback by rememberUpdatedState(
            stringResource(R.string.remote_smb_shares_failed)
        )

        var isDetectingShares by remember { mutableStateOf(false) }
        var detectedShares by remember { mutableStateOf<List<SmbShareInfo>>(emptyList()) }
        var shareDetectError by remember { mutableStateOf<String?>(null) }
        var shareDetectEmpty by remember { mutableStateOf(false) }
        var shareJob by remember { mutableStateOf<Job?>(null) }

        DisposableEffect(Unit) {
            onDispose { shareJob?.cancel() }
        }

        fun clearShareDetection() {
            detectedShares = emptyList()
            shareDetectError = null
            shareDetectEmpty = false
        }

        fun detectShares(targetOptions: SmbOptions, silentOnError: Boolean = false) {
            if (targetOptions.host.isBlank()) return
            shareJob?.cancel()
            isDetectingShares = true
            shareDetectError = null
            shareDetectEmpty = false
            shareJob = scope.launch {
                val result = runCatching { SmbShareEnumerator.enumerateShares(targetOptions) }
                isDetectingShares = false
                result.onSuccess { shares ->
                    detectedShares = shares
                    shareDetectEmpty = shares.isEmpty()
                    val visibleShares = shares.filterNot { it.isHidden }
                    if (visibleShares.size == 1 && latestOptions.share.isBlank()) {
                        latestOnChange(latestOptions.copy(share = visibleShares.first().name))
                    }
                }.onFailure { err ->
                    detectedShares = emptyList()
                    if (!silentOnError) {
                        shareDetectError = err.message ?: sharesFailedFallback
                    }
                }
            }
        }

        SmbHostDiscoverySection(
            onSelectHost = { item ->
                val updated = options.copy(
                    host = item.host,
                    port = item.port,
                    share = if (options.host == item.host) options.share else ""
                )
                onChange(updated)
                clearShareDetection()
                detectShares(updated, silentOnError = true)
            }
        )

        HostPortRow(
            host = options.host,
            port = options.port,
            hostPlaceholder = "192.168.1.10",
            onHostChange = { newHost ->
                onChange(options.copy(host = newHost))
                if (newHost.trim() != options.host.trim()) clearShareDetection()
            },
            onPortChange = { onChange(options.copy(port = it)) }
        )

        SmbShareSection(
            share = options.share,
            canDetect = options.host.isNotBlank() && options.port in 1..65535,
            isDetecting = isDetectingShares,
            detectedShares = detectedShares,
            isEmpty = shareDetectEmpty,
            error = shareDetectError,
            onShareChange = { onChange(options.copy(share = it)) },
            onDetectClick = { detectShares(options, silentOnError = false) }
        )

        OutlinedTextField(
            value = options.domain,
            onValueChange = { onChange(options.copy(domain = it)) },
            label = { Text(stringResource(R.string.remote_smb_domain)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        RemoteCredentialsSection(
            anonymous = options.anonymous,
            username = options.username,
            password = options.password,
            onAnonymousChange = { onChange(options.copy(anonymous = it)) },
            onUsernameChange = { onChange(options.copy(username = it)) },
            onPasswordChange = { onChange(options.copy(password = it)) }
        )
        RemoteBasePathField(
            value = options.basePath,
            onValueChange = { onChange(options.copy(basePath = it)) }
        )
    }
}

@Composable
private fun SmbHostDiscoverySection(
    onSelectHost: (DiscoveredSmbHost) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isScanning by remember { mutableStateOf(false) }
    var hasScanned by remember { mutableStateOf(false) }
    var discoveredHosts by remember { mutableStateOf<List<DiscoveredSmbHost>>(emptyList()) }
    var scanJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose { scanJob?.cancel() }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        isScanning = false
    }

    fun startScan() {
        scanJob?.cancel()
        discoveredHosts = emptyList()
        hasScanned = true
        isScanning = true
        scanJob = scope.launch {
            val collector = launch {
                SmbDiscovery.discover(context).collect { discoveredHosts = it }
            }
            delay(6_000L.milliseconds)
            collector.cancel()
            isScanning = false
        }
    }

    OutlinedButton(
        onClick = { if (isScanning) stopScan() else startScan() },
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isScanning) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.remote_smb_scanning))
            Spacer(modifier = Modifier.width(8.dp))
            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
        } else {
            Icon(Icons.Default.WifiFind, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.remote_smb_discover))
        }
    }

    if (discoveredHosts.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                discoveredHosts.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                stopScan()
                                onSelectHost(item)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Computer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name ?: item.host,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${item.host}:${item.port}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    } else if (hasScanned && !isScanning) {
        Text(
            text = stringResource(R.string.remote_smb_no_devices),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmbShareSection(
    share: String,
    canDetect: Boolean,
    isDetecting: Boolean,
    detectedShares: List<SmbShareInfo>,
    isEmpty: Boolean,
    error: String?,
    onShareChange: (String) -> Unit,
    onDetectClick: () -> Unit
) {
    OutlinedTextField(
        value = share,
        onValueChange = onShareChange,
        label = { Text(stringResource(R.string.remote_smb_share)) },
        placeholder = { Text("Public") },
        singleLine = true,
        trailingIcon = {
            if (isDetecting) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = onDetectClick, enabled = canDetect) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = stringResource(R.string.remote_smb_detect_shares)
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    )

    if (detectedShares.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            detectedShares.forEach { shareInfo ->
                FilterChip(
                    selected = share.trim().equals(shareInfo.name, ignoreCase = true),
                    onClick = { onShareChange(shareInfo.name) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.FolderShared,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = shareInfo.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    } else if (isEmpty) {
        Text(
            text = stringResource(R.string.remote_smb_no_shares),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else if (error != null) {
        Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}