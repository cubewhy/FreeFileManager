package dev.cubewhy.freefilemanager.ui.components

import android.system.OsConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.backend.PosixModeFormatter
import dev.cubewhy.freefilemanager.vfs.VfsNode

@Composable
fun ChmodDialog(
    node: VfsNode,
    onDismiss: () -> Unit,
    onConfirm: (mode: Int, recursive: Boolean) -> Unit
) {
    val initialMode = remember(node.uri) {
        node.octalMode.toIntOrNull(8)
            ?: if (node.isDirectory) 0x1ED else 0x1A4 // 0755 or 0644
    }
    var modeBits by remember(node.uri) { mutableIntStateOf(initialMode and 0xFFF) }
    var octalText by remember(node.uri) { mutableStateOf("%04o".format(initialMode and 0xFFF)) }
    var recursive by remember(node.uri) { mutableStateOf(false) }

    val typeBits = if (node.isDirectory) OsConstants.S_IFDIR else OsConstants.S_IFREG
    val symbolicPreview = PosixModeFormatter.format(typeBits or modeBits).first

    fun toggleBit(bit: Int) {
        val updated = modeBits xor bit
        modeBits = updated
        octalText = "%04o".format(updated)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(R.string.dialog_chmod_title))
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = octalText,
                        onValueChange = { input ->
                            val filtered = input.filter { it in '0'..'7' }.take(4)
                            octalText = filtered
                            val parsed = filtered.toIntOrNull(8)
                            if (parsed != null) {
                                modeBits = parsed and 0xFFF
                            }
                        },
                        label = { Text(stringResource(R.string.chmod_octal_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(128.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = symbolicPreview,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(modifier = Modifier.width(72.dp))
                    PermissionHeaderCell(stringResource(R.string.chmod_read), Modifier.weight(1f))
                    PermissionHeaderCell(stringResource(R.string.chmod_write), Modifier.weight(1f))
                    PermissionHeaderCell(stringResource(R.string.chmod_execute), Modifier.weight(1f))
                }

                PermissionMatrixRow(
                    label = stringResource(R.string.chmod_owner),
                    readChecked = (modeBits and OsConstants.S_IRUSR) != 0,
                    writeChecked = (modeBits and OsConstants.S_IWUSR) != 0,
                    execChecked = (modeBits and OsConstants.S_IXUSR) != 0,
                    onToggleRead = { toggleBit(OsConstants.S_IRUSR) },
                    onToggleWrite = { toggleBit(OsConstants.S_IWUSR) },
                    onToggleExec = { toggleBit(OsConstants.S_IXUSR) }
                )
                PermissionMatrixRow(
                    label = stringResource(R.string.chmod_group),
                    readChecked = (modeBits and OsConstants.S_IRGRP) != 0,
                    writeChecked = (modeBits and OsConstants.S_IWGRP) != 0,
                    execChecked = (modeBits and OsConstants.S_IXGRP) != 0,
                    onToggleRead = { toggleBit(OsConstants.S_IRGRP) },
                    onToggleWrite = { toggleBit(OsConstants.S_IWGRP) },
                    onToggleExec = { toggleBit(OsConstants.S_IXGRP) }
                )
                PermissionMatrixRow(
                    label = stringResource(R.string.chmod_others),
                    readChecked = (modeBits and OsConstants.S_IROTH) != 0,
                    writeChecked = (modeBits and OsConstants.S_IWOTH) != 0,
                    execChecked = (modeBits and OsConstants.S_IXOTH) != 0,
                    onToggleRead = { toggleBit(OsConstants.S_IROTH) },
                    onToggleWrite = { toggleBit(OsConstants.S_IWOTH) },
                    onToggleExec = { toggleBit(OsConstants.S_IXOTH) }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Text(
                    text = stringResource(R.string.chmod_special),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    CompactCheckItem(
                        label = stringResource(R.string.chmod_suid),
                        checked = (modeBits and OsConstants.S_ISUID) != 0,
                        onToggle = { toggleBit(OsConstants.S_ISUID) }
                    )
                    CompactCheckItem(
                        label = stringResource(R.string.chmod_sgid),
                        checked = (modeBits and OsConstants.S_ISGID) != 0,
                        onToggle = { toggleBit(OsConstants.S_ISGID) }
                    )
                    CompactCheckItem(
                        label = stringResource(R.string.chmod_sticky),
                        checked = (modeBits and OsConstants.S_ISVTX) != 0,
                        onToggle = { toggleBit(OsConstants.S_ISVTX) }
                    )
                }

                if (node.isDirectory) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { recursive = !recursive }
                    ) {
                        Checkbox(checked = recursive, onCheckedChange = { recursive = it })
                        Text(
                            text = stringResource(R.string.chmod_recursive),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(modeBits, recursive) },
                enabled = octalText.isNotEmpty()
            ) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
private fun PermissionHeaderCell(text: String, modifier: Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PermissionMatrixRow(
    label: String,
    readChecked: Boolean,
    writeChecked: Boolean,
    execChecked: Boolean,
    onToggleRead: () -> Unit,
    onToggleWrite: () -> Unit,
    onToggleExec: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(72.dp)
        )
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            Checkbox(checked = readChecked, onCheckedChange = { onToggleRead() })
        }
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            Checkbox(checked = writeChecked, onCheckedChange = { onToggleWrite() })
        }
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            Checkbox(checked = execChecked, onCheckedChange = { onToggleExec() })
        }
    }
}

@Composable
private fun CompactCheckItem(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(onClick = onToggle)
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Text(text = label, fontSize = 12.sp)
    }
}