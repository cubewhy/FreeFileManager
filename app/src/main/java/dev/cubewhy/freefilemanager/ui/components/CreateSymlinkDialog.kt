package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R

@Composable
fun CreateSymlinkDialog(
    parentDisplayPath: String,
    initialLinkName: String,
    initialTargetPath: String,
    onDismiss: () -> Unit,
    onConfirm: (linkName: String, targetPath: String) -> Unit
) {
    var linkName by remember(initialLinkName) { mutableStateOf(initialLinkName) }
    var targetPath by remember(initialTargetPath) { mutableStateOf(initialTargetPath) }

    val trimmedName = linkName.trim()
    val trimmedTarget = targetPath.trim()
    val isNameValid = trimmedName.isNotEmpty() &&
            trimmedName != "." &&
            trimmedName != ".." &&
            trimmedName != "/" &&
            !trimmedName.endsWith("/") &&
            !trimmedName.contains('\\') &&
            !trimmedName.contains('\u0000')
    val isTargetValid = trimmedTarget.isNotEmpty() && !trimmedTarget.contains('\u0000')

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_create_symlink_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.dialog_create_symlink_location, parentDisplayPath),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = linkName,
                    onValueChange = { linkName = it },
                    label = { Text(stringResource(R.string.field_symlink_name)) },
                    singleLine = true,
                    isError = linkName.isNotEmpty() && !isNameValid,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = targetPath,
                    onValueChange = { targetPath = it },
                    label = { Text(stringResource(R.string.field_symlink_target)) },
                    placeholder = { Text(stringResource(R.string.field_symlink_target_hint)) },
                    singleLine = true,
                    isError = targetPath.isNotEmpty() && !isTargetValid,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = isNameValid && isTargetValid,
                onClick = { onConfirm(trimmedName, trimmedTarget) }
            ) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}