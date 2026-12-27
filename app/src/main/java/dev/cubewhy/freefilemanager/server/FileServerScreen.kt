package dev.cubewhy.freefilemanager.server

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.components.DirectoryPickerDialog
import dev.cubewhy.freefilemanager.ui.components.DirectoryPickerRoot
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsUri

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileServerScreen(
    activePaneUri: VfsUri,
    vfsManager: VfsManager,
    showHidden: Boolean,
    storageRoots: List<DirectoryPickerRoot> = emptyList(),
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { ServerConfigStore(context) }
    val runtime by FileServerManager.state.collectAsState()

    var config by remember { mutableStateOf(store.load()) }
    var ftpPortText by remember { mutableStateOf(config.ftpPort.toString()) }
    var webDavPortText by remember { mutableStateOf(config.webDavPort.toString()) }
    var rootPathText by remember { mutableStateOf(config.rootUri.displayPath()) }
    var showPassword by remember { mutableStateOf(false) }
    val passwordState = rememberTextFieldState(initialText = config.password)
    var showDirPicker by remember { mutableStateOf(false) }

    val copiedMsg = stringResource(R.string.server_url_copied)
    val invalidPortMsg = stringResource(R.string.server_invalid_port)
    val startFailedMsg = stringResource(R.string.server_start_failed)

    LaunchedEffect(Unit) {
        FileServerManager.refreshLanAddresses()
    }

    fun updateConfig(transform: (ServerConfig) -> ServerConfig) {
        val next = transform(config)
        config = next
        store.save(next)
    }

    LaunchedEffect(passwordState) {
        snapshotFlow { passwordState.text.toString() }
            .collect { next ->
                if (next != config.password) {
                    updateConfig { it.copy(password = next) }
                }
            }
    }

    fun copyUrl(url: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Server URL", url))
        onMessage(copiedMsg)
    }

    val isEditable = !runtime.isAnyRunning

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.server_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { FileServerManager.refreshLanAddresses() }) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.action_refresh)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // FTP Server
            ServerToggleCard(
                title = stringResource(R.string.server_ftp_title),
                running = runtime.ftpRunning,
                portText = ftpPortText,
                editable = !runtime.ftpRunning,
                urls = if (runtime.ftpRunning) {
                    (runtime.lanAddresses.ifEmpty { listOf("127.0.0.1") })
                        .map { "ftp://$it:${runtime.ftpPort}" }
                } else emptyList(),
                onPortChange = { v ->
                    ftpPortText = v.filter { it.isDigit() }.take(5)
                    ftpPortText.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { port ->
                        updateConfig { it.copy(ftpPort = port) }
                    }
                },
                onToggle = { enabled ->
                    if (enabled) {
                        val port = ftpPortText.toIntOrNull()?.takeIf { it in 1024..65535 }
                        if (port == null) {
                            onMessage(invalidPortMsg)
                            return@ServerToggleCard
                        }
                        val next = config.copy(ftpPort = port)
                        config = next
                        store.save(next)
                        FileServerManager.startFtp(context, next)
                            .onFailure { onMessage(it.message ?: startFailedMsg) }
                    } else {
                        FileServerManager.stopFtp(context)
                    }
                },
                onCopyUrl = ::copyUrl
            )

            // WebDAV Server
            ServerToggleCard(
                title = stringResource(R.string.server_webdav_title),
                running = runtime.webDavRunning,
                portText = webDavPortText,
                editable = !runtime.webDavRunning,
                urls = if (runtime.webDavRunning) {
                    (runtime.lanAddresses.ifEmpty { listOf("127.0.0.1") })
                        .map { "http://$it:${runtime.webDavPort}" }
                } else emptyList(),
                onPortChange = { v ->
                    webDavPortText = v.filter { it.isDigit() }.take(5)
                    webDavPortText.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { port ->
                        updateConfig { it.copy(webDavPort = port) }
                    }
                },
                onToggle = { enabled ->
                    if (enabled) {
                        val port = webDavPortText.toIntOrNull()?.takeIf { it in 1024..65535 }
                        if (port == null) {
                            onMessage(invalidPortMsg)
                            return@ServerToggleCard
                        }
                        val next = config.copy(webDavPort = port)
                        config = next
                        store.save(next)
                        FileServerManager.startWebDav(context, next)
                            .onFailure { onMessage(it.message ?: startFailedMsg) }
                    } else {
                        FileServerManager.stopWebDav(context)
                    }
                },
                onCopyUrl = ::copyUrl
            )

            if (!isEditable) {
                Text(
                    text = stringResource(R.string.server_stop_to_edit_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.server_section_root),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = rootPathText,
                onValueChange = { value ->
                    rootPathText = value
                    val uri = if (value.contains("://")) VfsUri.parse(value) else VfsUri.local(value)
                    updateConfig { it.copy(rootUri = uri) }
                },
                enabled = isEditable,
                label = { Text(stringResource(R.string.server_root_path_label)) },
                singleLine = true,
                trailingIcon = {
                    IconButton(
                        onClick = { showDirPicker = true },
                        enabled = isEditable
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = stringResource(R.string.action_select_directory)
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    enabled = isEditable,
                    onClick = {
                        val internal = VfsUri.local(Environment.getExternalStorageDirectory().absolutePath)
                        rootPathText = internal.displayPath()
                        updateConfig { it.copy(rootUri = internal) }
                    },
                    label = { Text(stringResource(R.string.bookmark_internal_storage)) }
                )
                AssistChip(
                    enabled = isEditable,
                    onClick = {
                        rootPathText = activePaneUri.displayPath()
                        updateConfig { it.copy(rootUri = activePaneUri) }
                    },
                    label = { Text(stringResource(R.string.server_use_current_dir)) }
                )
            }

            HorizontalDivider()

            // Auth config
            Text(
                text = stringResource(R.string.server_section_auth),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = stringResource(R.string.server_allow_anonymous),
                checked = config.allowAnonymous,
                enabled = isEditable,
                onCheckedChange = { anon -> updateConfig { it.copy(allowAnonymous = anon) } }
            )
            AnimatedVisibility(visible = !config.allowAnonymous) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = config.username,
                        onValueChange = { u -> updateConfig { it.copy(username = u) } },
                        enabled = isEditable,
                        label = { Text(stringResource(R.string.remote_username)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedSecureTextField(
                        state = passwordState,
                        enabled = isEditable,
                        label = { Text(stringResource(R.string.remote_password)) },
                        textObfuscationMode = if (showPassword) {
                            TextObfuscationMode.Visible
                        } else {
                            TextObfuscationMode.Hidden
                        },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = stringResource(R.string.cd_toggle_password_visibility)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider()

            // Permissions
            Text(
                text = stringResource(R.string.server_section_permissions),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            SwitchSettingRow(
                title = stringResource(R.string.server_perm_read_only),
                subtitle = stringResource(R.string.server_perm_read_only_desc),
                checked = config.permissions.readOnly,
                enabled = isEditable,
                onCheckedChange = { ro ->
                    updateConfig { it.copy(permissions = it.permissions.copy(readOnly = ro)) }
                }
            )
            SwitchSettingRow(
                title = stringResource(R.string.server_perm_upload),
                checked = config.permissions.canUpload,
                enabled = isEditable && !config.permissions.readOnly,
                onCheckedChange = { v ->
                    updateConfig { it.copy(permissions = it.permissions.copy(allowUpload = v)) }
                }
            )
            SwitchSettingRow(
                title = stringResource(R.string.server_perm_delete),
                checked = config.permissions.canDelete,
                enabled = isEditable && !config.permissions.readOnly,
                onCheckedChange = { v ->
                    updateConfig { it.copy(permissions = it.permissions.copy(allowDelete = v)) }
                }
            )
            SwitchSettingRow(
                title = stringResource(R.string.server_perm_rename_move),
                checked = config.permissions.canRenameMove,
                enabled = isEditable && !config.permissions.readOnly,
                onCheckedChange = { v ->
                    updateConfig { it.copy(permissions = it.permissions.copy(allowRenameMove = v)) }
                }
            )
        }

        if (showDirPicker) {
            DirectoryPickerDialog(
                initialDir = config.rootUri,
                showHidden = showHidden,
                vfsManager = vfsManager,
                requireWritable = false,
                storageRoots = storageRoots,
                onDismiss = { showDirPicker = false },
                onSelect = { selectedUri ->
                    showDirPicker = false
                    rootPathText = selectedUri.displayPath()
                    updateConfig { it.copy(rootUri = selectedUri) }
                }
            )
        }
    }
}

@Composable
private fun ServerToggleCard(
    title: String,
    running: Boolean,
    portText: String,
    editable: Boolean,
    urls: List<String>,
    onPortChange: (String) -> Unit,
    onToggle: (Boolean) -> Unit,
    onCopyUrl: (String) -> Unit
) {
    Card(
        onClick = { onToggle(!running) },
        modifier = Modifier.fillMaxWidth().animateContentSize()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(if (running) R.string.server_running else R.string.server_stopped),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = portText,
                    onValueChange = onPortChange,
                    enabled = editable,
                    label = { Text(stringResource(R.string.remote_port)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(100.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Switch(checked = running, onCheckedChange = onToggle)
            }

            if (urls.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                urls.forEach { url ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = url,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onCopyUrl(url) }) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                }
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                    }
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null
        )
    }
}