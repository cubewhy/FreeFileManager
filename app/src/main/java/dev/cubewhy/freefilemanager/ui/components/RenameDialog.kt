package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.VfsNode

@Composable
fun RenameDialog(
    node: VfsNode,
    onDismiss: () -> Unit,
    onConfirm: (newName: String) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val initialSelectionEnd = remember(node.uri, node.name, node.isDirectory) {
        if (node.isDirectory) {
            node.name.length
        } else {
            val lastDot = node.name.lastIndexOf('.')
            if (lastDot > 0) lastDot else node.name.length
        }
    }

    var fieldValue by remember(node.uri) {
        mutableStateOf(
            TextFieldValue(
                text = node.name,
                selection = TextRange(0, initialSelectionEnd)
            )
        )
    }

    val trimmed = fieldValue.text.trim()
    val isInvalid = trimmed.isNotEmpty() && (
            trimmed == "." ||
                    trimmed == ".." ||
                    trimmed.contains('/') ||
                    trimmed.contains('\\') ||
                    trimmed.contains('\u0000')
            )
    val canConfirm = trimmed.isNotEmpty() && !isInvalid && trimmed != node.name

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_rename_title)) },
        text = {
            OutlinedTextField(
                value = fieldValue,
                onValueChange = { fieldValue = it },
                label = { Text(stringResource(R.string.dialog_rename_label)) },
                singleLine = true,
                isError = isInvalid,
                supportingText = if (isInvalid) {
                    { Text(stringResource(R.string.rename_invalid_name)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (canConfirm) onConfirm(trimmed) }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = canConfirm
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