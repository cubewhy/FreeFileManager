package dev.cubewhy.freefilemanager.hex

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import java.util.Locale

@Composable
fun HexGotoDialog(
    currentOffset: Long,
    fileSize: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    var input by remember {
        mutableStateOf("0x" + currentOffset.toString(16).uppercase(Locale.US))
    }
    val parsed = remember(input, currentOffset, fileSize) {
        HexFormatCodec.parseAddress(input, currentOffset, fileSize)
    }

    fun submit() {
        val target = parsed ?: return
        val maxOff = (fileSize - 1L).coerceAtLeast(0L)
        onConfirm(target.coerceIn(0L, maxOff))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hex_goto_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.hex_goto_hint)) },
                    singleLine = true,
                    isError = input.isNotBlank() && parsed == null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = parsed != null) {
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
fun HexSelectRangeDialog(
    initialStart: Long,
    initialEnd: Long,
    fileSize: Long,
    onDismiss: () -> Unit,
    onConfirm: (start: Long, endInclusive: Long) -> Unit
) {
    var startInput by remember {
        mutableStateOf("0x" + initialStart.toString(16).uppercase(Locale.US))
    }
    var endInput by remember {
        mutableStateOf("0x" + initialEnd.toString(16).uppercase(Locale.US))
    }

    val startVal = remember(startInput) { HexFormatCodec.parseAddressStrictHexOrDec(startInput) }
    val endVal = remember(endInput) { HexFormatCodec.parseAddressStrictHexOrDec(endInput) }
    val maxAddr = (fileSize - 1L).coerceAtLeast(0L)
    val isValid = fileSize > 0L &&
            startVal != null &&
            endVal != null &&
            startVal in 0L..maxAddr &&
            endVal in startVal..maxAddr

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hex_select_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = startInput,
                    onValueChange = { startInput = it },
                    label = { Text(stringResource(R.string.hex_select_start)) },
                    singleLine = true,
                    isError = startInput.isNotBlank() && (startVal == null || startVal !in 0L..maxAddr),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = endInput,
                    onValueChange = { endInput = it },
                    label = { Text(stringResource(R.string.hex_select_end)) },
                    singleLine = true,
                    isError = endInput.isNotBlank() && (endVal == null || endVal !in 0L..maxAddr || (startVal != null && endVal < startVal)),
                    modifier = Modifier.fillMaxWidth()
                )
                if (isValid && startVal != null && endVal != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.hex_selected_bytes, endVal - startVal + 1L),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (isValid && startVal != null && endVal != null) {
                        onConfirm(startVal, endVal)
                    }
                },
                enabled = isValid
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
fun HexSearchDialog(
    initialQuery: String,
    initialFormat: HexSearchFormat,
    initialEndianness: HexEndianness,
    initialIgnoreCase: Boolean,
    onDismiss: () -> Unit,
    onSearch: (
        query: String,
        format: HexSearchFormat,
        endianness: HexEndianness,
        ignoreCase: Boolean
    ) -> Unit
) {
    var query by remember { mutableStateOf(initialQuery) }
    var format by remember { mutableStateOf(initialFormat) }
    var endianness by remember { mutableStateOf(initialEndianness) }
    var ignoreCase by remember { mutableStateOf(initialIgnoreCase) }

    val compiled = remember(query, format, endianness, ignoreCase) {
        HexFormatCodec.compileSearchPattern(query, format, endianness, ignoreCase)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hex_search_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.hex_search_query)) },
                    singleLine = true,
                    isError = query.isNotEmpty() && compiled == null,
                    supportingText = if (query.isNotEmpty() && compiled == null) {
                        { Text(stringResource(R.string.hex_search_invalid)) }
                    } else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (compiled != null) onSearch(query, format, endianness, ignoreCase)
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = stringResource(R.string.hex_search_format),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HexSearchFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = format == fmt,
                            onClick = { format = fmt },
                            label = { Text(fmt.label, fontSize = 11.sp) }
                        )
                    }
                }

                if (format.supportsEndianness) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.hex_search_endian),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HexEndianness.entries.forEach { end ->
                            FilterChip(
                                selected = endianness == end,
                                onClick = { endianness = end },
                                label = { Text(end.label) }
                            )
                        }
                    }
                }

                if (format.supportsCaseInsensitive) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { ignoreCase = !ignoreCase },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = ignoreCase, onCheckedChange = { ignoreCase = it })
                        Text(
                            text = stringResource(R.string.hex_search_ignore_case),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSearch(query, format, endianness, ignoreCase) },
                enabled = compiled != null
            ) {
                Text(stringResource(R.string.hex_menu_search))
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
fun HexPasteFromDialog(
    format: PasteFormat,
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (bytes: ByteArray, insertMode: Boolean) -> Unit
) {
    var text by remember(format, initialText) { mutableStateOf(initialText) }
    var insertMode by remember { mutableStateOf(false) }

    val parsedBytes = remember(text, format) {
        HexFormatCodec.parsePasteBytes(text, format)
    }

    val titleRes = when (format) {
        PasteFormat.HEX -> R.string.hex_paste_hex
        PasteFormat.DECIMAL -> R.string.hex_paste_decimal
        PasteFormat.BINARY -> R.string.hex_paste_binary
        PasteFormat.ASCII -> R.string.hex_paste_ascii
        PasteFormat.BASE64 -> R.string.hex_paste_base64
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("${stringResource(R.string.hex_menu_paste_from)} · ${stringResource(titleRes)}")
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    maxLines = 5,
                    isError = text.isNotEmpty() && parsedBytes == null,
                    supportingText = {
                        when {
                            parsedBytes != null -> Text(
                                stringResource(R.string.hex_paste_preview, parsedBytes.size)
                            )
                            text.isNotEmpty() -> Text(stringResource(R.string.hex_paste_invalid))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { insertMode = false },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = !insertMode, onClick = { insertMode = false })
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.hex_paste_overwrite))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { insertMode = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = insertMode, onClick = { insertMode = true })
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.hex_paste_insert))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedBytes?.let { onConfirm(it, insertMode) } },
                enabled = parsedBytes != null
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
fun HexCopyAsDialog(
    bytes: ByteArray,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit
) {
    val previewSlice = remember(bytes) {
        if (bytes.size > 32) bytes.copyOf(32) else bytes
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hex_action_copy_as)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                CopyAsFormat.entries.forEach { fmt ->
                    val sample = remember(previewSlice, fmt) {
                        HexFormatCodec.formatBytes(previewSlice, fmt)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onCopy(HexFormatCodec.formatBytes(bytes, fmt)) }
                            .padding(vertical = 8.dp)
                    ) {
                        Text(
                            text = fmt.label,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = sample,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun HexUnsavedDialog(
    fileName: String,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.editor_unsaved_title)) },
        text = { Text(stringResource(R.string.hex_unsaved_message, fileName)) },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.action_cancel))
                }
                Row {
                    TextButton(onClick = onDiscard) {
                        Text(
                            text = stringResource(R.string.editor_action_discard),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    TextButton(onClick = onSave) {
                        Text(stringResource(R.string.editor_action_save))
                    }
                }
            }
        },
        dismissButton = null
    )
}