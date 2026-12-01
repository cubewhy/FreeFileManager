package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolOptions
import dev.cubewhy.freefilemanager.vfs.remote.RemoteProtocolRegistry
import dev.cubewhy.freefilemanager.vfs.remote.RemoteStorageConfig
import dev.cubewhy.freefilemanager.vfs.remote.RenderConfigFields
import dev.cubewhy.freefilemanager.vfs.remote.isValidErased
import dev.cubewhy.freefilemanager.vfs.remote.normalizeErased
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun RemoteStorageDialog(
    registry: RemoteProtocolRegistry,
    initial: RemoteStorageConfig?,
    onDismiss: () -> Unit,
    onTestConnection: suspend (RemoteStorageConfig) -> Result<Unit>,
    onSave: (RemoteStorageConfig) -> Unit,
    onDelete: ((RemoteStorageConfig) -> Unit)? = null
) {
    val descriptors = remember(registry) { registry.all() }
    if (descriptors.isEmpty()) return

    val scope = rememberCoroutineScope()
    val isEditing = initial != null

    var selectedProtocolId by remember(initial) {
        mutableStateOf(initial?.protocolId ?: descriptors.first().id)
    }
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    val drafts = remember(initial) {
        mutableStateMapOf<String, RemoteProtocolOptions>().apply {
            if (initial != null) put(initial.protocolId, initial.options)
        }
    }

    val activeDescriptor = descriptors.firstOrNull { it.id == selectedProtocolId } ?: descriptors.first()
    val activeOptions = drafts.getOrPut(activeDescriptor.id) { activeDescriptor.defaultOptions() }

    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Result<Unit>?>(null) }

    fun buildConfig(): RemoteStorageConfig {
        val normalized = activeDescriptor.normalizeErased(activeOptions)
        drafts[activeDescriptor.id] = normalized
        return RemoteStorageConfig(
            id = initial?.id ?: UUID.randomUUID().toString(),
            name = name.trim(),
            protocolId = activeDescriptor.id,
            options = normalized
        )
    }

    val canSubmit = activeDescriptor.isValidErased(activeOptions) && !isTesting

    AlertDialog(
        onDismissRequest = { if (!isTesting) onDismiss() },
        title = {
            Text(
                stringResource(
                    if (isEditing) R.string.dialog_remote_edit_title
                    else R.string.dialog_remote_add_title
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.remote_protocol),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    descriptors.forEach { desc ->
                        FilterChip(
                            selected = desc.id == activeDescriptor.id,
                            onClick = {
                                selectedProtocolId = desc.id
                                testResult = null
                            },
                            label = { Text(desc.label) }
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.remote_display_name)) },
                    placeholder = { Text(stringResource(R.string.remote_display_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                activeDescriptor.RenderConfigFields(
                    options = activeOptions,
                    onChange = { updated ->
                        drafts[activeDescriptor.id] = updated
                        testResult = null
                    }
                )

                Spacer(modifier = Modifier.height(4.dp))

                OutlinedButton(
                    onClick = {
                        val candidate = buildConfig()
                        isTesting = true
                        testResult = null
                        scope.launch {
                            testResult = onTestConnection(candidate)
                            isTesting = false
                        }
                    },
                    enabled = canSubmit,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.remote_testing))
                    } else {
                        Text(stringResource(R.string.remote_test_connection))
                    }
                }

                testResult?.let { result ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                    ) {
                        if (result.isSuccess) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.remote_test_success),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = result.exceptionOrNull()?.message
                                    ?: stringResource(R.string.remote_test_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(buildConfig()) },
                enabled = canSubmit
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            Row {
                if (initial != null && onDelete != null) {
                    TextButton(onClick = { onDelete(initial) }, enabled = !isTesting) {
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                TextButton(onClick = onDismiss, enabled = !isTesting) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}