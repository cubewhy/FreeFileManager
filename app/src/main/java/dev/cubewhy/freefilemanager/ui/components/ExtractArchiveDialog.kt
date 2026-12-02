package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun ExtractArchiveDialog(
    initialDestUri: VfsUri,
    showHidden: Boolean,
    vfsManager: VfsManager,
    onResolvePath: (String) -> VfsUri,
    onDismiss: () -> Unit,
    onConfirm: (rawPath: String, pickedUri: VfsUri?) -> Unit
) {
    var pathInput by remember(initialDestUri) { mutableStateOf(initialDestUri.displayPath()) }
    var pickedUri by remember(initialDestUri) { mutableStateOf<VfsUri?>(initialDestUri) }
    var showPicker by remember { mutableStateOf(false) }

    if (showPicker) {
        val pickerInitialUri = remember(pathInput, pickedUri) {
            val trimmed = pathInput.trim()
            if (pickedUri != null && pickedUri!!.displayPath() == trimmed) {
                pickedUri!!
            } else if (trimmed.isNotEmpty()) {
                onResolvePath(trimmed)
            } else {
                initialDestUri
            }
        }
        DirectoryPickerDialog(
            initialDir = pickerInitialUri,
            showHidden = showHidden,
            vfsManager = vfsManager,
            onDismiss = { showPicker = false },
            onSelect = { selected ->
                pickedUri = selected
                pathInput = selected.displayPath()
                showPicker = false
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_extract_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = {
                        pathInput = it
                        if (pickedUri?.displayPath() != it.trim()) {
                            pickedUri = null
                        }
                    },
                    label = { Text(stringResource(R.string.dialog_extract_dest_label)) },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { showPicker = true }) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = stringResource(R.string.action_select_directory)
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (pathInput.isNotBlank()) {
                                onConfirm(pathInput, pickedUri)
                            }
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(pathInput, pickedUri) },
                enabled = pathInput.isNotBlank()
            ) {
                Text(stringResource(R.string.action_extract))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}