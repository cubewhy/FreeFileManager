package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.BatchRenameCaseMode
import dev.cubewhy.freefilemanager.util.BatchRenameConfig
import dev.cubewhy.freefilemanager.util.BatchRenameEngine
import dev.cubewhy.freefilemanager.util.BatchRenameMode
import dev.cubewhy.freefilemanager.util.BatchRenamePlan
import dev.cubewhy.freefilemanager.vfs.VfsNode

private data class TokenOption(
    val labelRes: Int,
    val token: String
)

private val BATCH_RENAME_TOKENS = listOf(
    TokenOption(R.string.batch_rename_token_auto_number, "%A"),
    TokenOption(R.string.batch_rename_token_full_name, "%F"),
    TokenOption(R.string.batch_rename_token_name, "%N"),
    TokenOption(R.string.batch_rename_token_extension, "%E"),
    TokenOption(R.string.batch_rename_token_date, "%D"),
    TokenOption(R.string.batch_rename_token_time, "%T"),
    TokenOption(R.string.batch_rename_token_size, "%S")
)

@Composable
fun BatchRenameDialog(
    nodes: List<VfsNode>,
    onDismiss: () -> Unit,
    onConfirm: (renames: List<Pair<VfsNode, String>>) -> Unit
) {
    val firstName = nodes.firstOrNull()?.name.orEmpty()
    val focusRequester = remember { FocusRequester() }

    var patternField by remember(nodes) {
        mutableStateOf(
            TextFieldValue(
                text = firstName,
                selection = TextRange(0, firstName.length)
            )
        )
    }
    var regexReplacementField by remember(nodes) {
        mutableStateOf(TextFieldValue(""))
    }
    var mode by remember(nodes) { mutableStateOf(BatchRenameMode.FULL_NAME) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var caseMode by remember { mutableStateOf(BatchRenameCaseMode.NONE) }
    var removeChars by remember { mutableStateOf("") }
    var numberFormat by remember { mutableStateOf("(%01d)") }
    var isPrefix by remember { mutableStateOf(false) }

    var menuExpanded by remember { mutableStateOf(false) }
    var showPreviewDialog by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }

    val config = remember(
        patternField.text,
        regexReplacementField.text,
        mode,
        caseMode,
        removeChars,
        numberFormat,
        isPrefix
    ) {
        BatchRenameConfig(
            pattern = patternField.text,
            regexReplacement = regexReplacementField.text,
            mode = mode,
            caseMode = caseMode,
            removeChars = removeChars,
            numberFormat = numberFormat,
            isPrefix = isPrefix
        )
    }

    val plan = remember(nodes, config) {
        BatchRenameEngine.buildPlan(nodes, config)
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun insertToken(token: String) {
        if (mode == BatchRenameMode.REGEX) {
            regexReplacementField = insertIntoTextField(regexReplacementField, token)
        } else {
            patternField = insertIntoTextField(patternField, token)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.dialog_rename_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { showHelpDialog = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = stringResource(R.string.batch_rename_help_title)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
                    // Main input + dropdown menu
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = patternField,
                            onValueChange = { patternField = it },
                            label = {
                                Text(
                                    stringResource(
                                        if (mode == BatchRenameMode.REGEX) {
                                            R.string.batch_rename_regex_pattern
                                        } else {
                                            R.string.batch_rename_enter_name
                                        }
                                    )
                                )
                            },
                            singleLine = true,
                            isError = plan.regexError != null,
                            supportingText = plan.regexError?.let { err ->
                                { Text(err) }
                            },
                            trailingIcon = {
                                IconButton(onClick = { menuExpanded = true }) {
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = stringResource(R.string.batch_rename_insert_placeholder)
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                        )

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.batch_rename_preview),
                                        fontWeight = FontWeight.Medium
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    showPreviewDialog = true
                                }
                            )
                            HorizontalDivider()
                            BATCH_RENAME_TOKENS.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = stringResource(option.labelRes),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            Text(
                                                text = option.token,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        insertToken(option.token)
                                    }
                                )
                            }
                        }
                    }

                    if (mode == BatchRenameMode.REGEX) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = regexReplacementField,
                            onValueChange = { regexReplacementField = it },
                            label = { Text(stringResource(R.string.batch_rename_regex_replacement)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Mode radio buttons (2x2)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModeRadioOption(
                            label = stringResource(R.string.batch_rename_mode_name),
                            selected = mode == BatchRenameMode.NAME,
                            onClick = { mode = BatchRenameMode.NAME },
                            modifier = Modifier.weight(1f)
                        )
                        ModeRadioOption(
                            label = stringResource(R.string.batch_rename_mode_full_name),
                            selected = mode == BatchRenameMode.FULL_NAME,
                            onClick = { mode = BatchRenameMode.FULL_NAME },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModeRadioOption(
                            label = stringResource(R.string.batch_rename_mode_extension),
                            selected = mode == BatchRenameMode.EXTENSION,
                            onClick = { mode = BatchRenameMode.EXTENSION },
                            modifier = Modifier.weight(1f)
                        )
                        ModeRadioOption(
                            label = stringResource(R.string.batch_rename_mode_regex),
                            selected = mode == BatchRenameMode.REGEX,
                            onClick = { mode = BatchRenameMode.REGEX },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Advanced settings expandable section
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (advancedExpanded) {
                                Icons.Default.KeyboardArrowUp
                            } else {
                                Icons.Default.KeyboardArrowDown
                            },
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.batch_rename_advanced_settings),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    AnimatedVisibility(visible = advancedExpanded) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            CheckboxOption(
                                label = stringResource(R.string.batch_rename_uppercase),
                                checked = caseMode == BatchRenameCaseMode.UPPERCASE,
                                onCheckedChange = { checked ->
                                    caseMode = if (checked) BatchRenameCaseMode.UPPERCASE else BatchRenameCaseMode.NONE
                                }
                            )
                            CheckboxOption(
                                label = stringResource(R.string.batch_rename_lowercase),
                                checked = caseMode == BatchRenameCaseMode.LOWERCASE,
                                onCheckedChange = { checked ->
                                    caseMode = if (checked) BatchRenameCaseMode.LOWERCASE else BatchRenameCaseMode.NONE
                                }
                            )
                            CheckboxOption(
                                label = stringResource(R.string.batch_rename_capitalize),
                                checked = caseMode == BatchRenameCaseMode.CAPITALIZE,
                                onCheckedChange = { checked ->
                                    caseMode = if (checked) BatchRenameCaseMode.CAPITALIZE else BatchRenameCaseMode.NONE
                                }
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            OutlinedTextField(
                                value = removeChars,
                                onValueChange = { removeChars = it },
                                label = { Text(stringResource(R.string.batch_rename_remove_chars)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedTextField(
                                value = numberFormat,
                                onValueChange = { numberFormat = it },
                                label = { Text(stringResource(R.string.batch_rename_number_format)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            CheckboxOption(
                                label = stringResource(R.string.batch_rename_prefix),
                                checked = isPrefix,
                                onCheckedChange = { isPrefix = it }
                            )
                        }
                    }

                    // Status / validation hint
                    val statusMessage = when {
                        plan.regexError != null -> null
                        plan.items.any { it.isInvalid } -> stringResource(R.string.rename_invalid_name)
                        plan.items.any { it.isDuplicate } -> stringResource(R.string.batch_rename_duplicate_error)
                        else -> null
                    }
                    if (statusMessage != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Footer buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { showPreviewDialog = true }) {
                        Text(stringResource(R.string.batch_rename_preview))
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    TextButton(
                        onClick = {
                            val pairs = plan.items
                                .filter { it.isChanged && !it.isInvalid && !it.isDuplicate }
                                .map { it.node to it.newName }
                            if (pairs.isNotEmpty()) {
                                onConfirm(pairs)
                            }
                        },
                        enabled = plan.canConfirm
                    ) {
                        Text(stringResource(R.string.action_confirm))
                    }
                }
            }
        }
    }

    if (showPreviewDialog) {
        BatchRenamePreviewDialog(
            plan = plan,
            onDismiss = { showPreviewDialog = false }
        )
    }

    if (showHelpDialog) {
        BatchRenameHelpDialog(
            onDismiss = { showHelpDialog = false }
        )
    }
}

@Composable
private fun ModeRadioOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CheckboxOption(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@Composable
private fun BatchRenamePreviewDialog(
    plan: BatchRenamePlan,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    R.string.batch_rename_preview_title,
                    plan.changedCount,
                    plan.items.size
                )
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(plan.items, key = { it.node.uri.toUriString() }) { item ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = item.node.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val targetColor = when {
                            item.isInvalid || item.isDuplicate -> MaterialTheme.colorScheme.error
                            item.isChanged -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = "→ ${item.newName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = targetColor,
                            fontWeight = if (item.isChanged) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.isInvalid) {
                            Text(
                                text = stringResource(R.string.rename_invalid_name),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else if (item.isDuplicate) {
                            Text(
                                text = stringResource(R.string.batch_rename_duplicate_error),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun BatchRenameHelpDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_rename_help_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.batch_rename_help_modes_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HelpBulletItem(stringResource(R.string.batch_rename_help_mode_name))
                    HelpBulletItem(stringResource(R.string.batch_rename_help_mode_full_name))
                    HelpBulletItem(stringResource(R.string.batch_rename_help_mode_extension))
                    HelpBulletItem(stringResource(R.string.batch_rename_help_mode_regex))
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.batch_rename_help_tokens_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "%A" to R.string.batch_rename_help_token_auto_number,
                        "%F" to R.string.batch_rename_help_token_full_name,
                        "%N" to R.string.batch_rename_help_token_name,
                        "%E" to R.string.batch_rename_help_token_extension,
                        "%D" to R.string.batch_rename_help_token_date,
                        "%T" to R.string.batch_rename_help_token_time,
                        "%S" to R.string.batch_rename_help_token_size
                    ).forEach { (token, descRes) ->
                        HelpTokenRow(token = token, description = stringResource(descRes))
                    }
                }

                HorizontalDivider()

                Text(
                    text = stringResource(R.string.batch_rename_help_advanced_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HelpBulletItem(stringResource(R.string.batch_rename_help_advanced_case))
                    HelpBulletItem(stringResource(R.string.batch_rename_help_advanced_remove_chars))
                    HelpBulletItem(stringResource(R.string.batch_rename_help_advanced_number_format))
                    HelpBulletItem(stringResource(R.string.batch_rename_help_advanced_prefix))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
private fun HelpBulletItem(text: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(12.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun HelpTokenRow(token: String, description: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = token,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(32.dp)
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun insertIntoTextField(value: TextFieldValue, insertion: String): TextFieldValue {
    val start = value.selection.min.coerceIn(0, value.text.length)
    val end = value.selection.max.coerceIn(start, value.text.length)
    val newText = value.text.substring(0, start) + insertion + value.text.substring(end)
    val newCursor = start + insertion.length
    return TextFieldValue(
        text = newText,
        selection = TextRange(newCursor, newCursor)
    )
}
