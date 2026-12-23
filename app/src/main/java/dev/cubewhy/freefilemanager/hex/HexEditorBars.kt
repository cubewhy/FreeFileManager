package dev.cubewhy.freefilemanager.hex

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R

internal class AsciiImeBridgeView(context: Context) : View(context) {
    var onTextCommit: (String) -> Unit = {}
    var onBackspaceKey: () -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) onTextCommit(text.toString())
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) onTextCommit(text.toString())
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) repeat(beforeLength) { onBackspaceKey() }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.keyCode == KeyEvent.KEYCODE_DEL) {
                        onBackspaceKey()
                        return true
                    }
                    if (!event.isCtrlPressed && !event.isAltPressed) {
                        val cp = event.unicodeChar
                        if (cp in 0x20..0x7E) {
                            onTextCommit(cp.toChar().toString())
                            return true
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }
}

@Composable
internal fun HexEditorTopBar(
    fileName: String,
    isDirty: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isWritable: Boolean,
    isLoading: Boolean,
    isSaving: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenGoto: () -> Unit,
    onOpenPasteFormat: (PasteFormat) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var pasteSubmenuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(50.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back)
                )
            }

            Text(
                text = if (isDirty) "* $fileName" else fileName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isDirty) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            IconButton(onClick = onUndo, enabled = canUndo && !isSaving) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = stringResource(R.string.cd_undo)
                )
            }

            IconButton(onClick = onRedo, enabled = canRedo && !isSaving) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = stringResource(R.string.cd_redo)
                )
            }

            IconButton(
                onClick = onSave,
                enabled = isWritable && !isLoading && !isSaving
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.Default.Save,
                        contentDescription = stringResource(R.string.cd_save),
                        tint = if (isDirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Box {
                IconButton(
                    onClick = {
                        pasteSubmenuExpanded = false
                        menuExpanded = true
                    }
                ) {
                    Icon(
                        Icons.Default.Menu,
                        contentDescription = stringResource(R.string.cd_editor_menu)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = {
                        menuExpanded = false
                        pasteSubmenuExpanded = false
                    }
                ) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        text = { Text(stringResource(R.string.hex_menu_search)) },
                        onClick = {
                            menuExpanded = false
                            onOpenSearch()
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.MyLocation, contentDescription = null) },
                        text = { Text(stringResource(R.string.hex_menu_goto)) },
                        onClick = {
                            menuExpanded = false
                            onOpenGoto()
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.ContentPaste, contentDescription = null) },
                        trailingIcon = { Icon(Icons.Default.ExpandMore, contentDescription = null) },
                        text = { Text(stringResource(R.string.hex_menu_paste_from)) },
                        enabled = isWritable,
                        onClick = { pasteSubmenuExpanded = !pasteSubmenuExpanded }
                    )
                    if (pasteSubmenuExpanded) {
                        PASTE_FORMAT_ITEMS.forEach { (fmt, labelRes) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(labelRes),
                                        modifier = Modifier.padding(start = 24.dp),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    pasteSubmenuExpanded = false
                                    onOpenPasteFormat(fmt)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HexSearchStrip(
    visible: Boolean,
    label: String,
    searchProgress: Float?,
    canNavigate: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    AnimatedVisibility(visible = visible) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (searchProgress != null) {
                            stringResource(R.string.hex_search_searching)
                        } else {
                            label
                        },
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onPrevious,
                        enabled = canNavigate && searchProgress == null,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onNext,
                        enabled = canNavigate && searchProgress == null,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                searchProgress?.let { p ->
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun HexEditorBottomBar(
    isWritable: Boolean,
    anyKeyboardActive: Boolean,
    showHexKeypad: Boolean,
    cursorOffset: Long,
    fileSize: Long,
    addressFormat: AddressFormat,
    selectionRange: LongRange?,
    bottomSelectionMenuExpanded: Boolean,
    editMode: HexEditMode,
    paneFocus: HexPaneFocus,
    onToggleKeyboard: () -> Unit,
    onCycleAddressFormat: () -> Unit,
    onCopyAddress: (formatted: String, toast: String) -> Unit,
    onOpenSelectionMenu: () -> Unit,
    onDismissSelectionMenu: () -> Unit,
    onSelectRange: () -> Unit,
    onCopy: () -> Unit,
    onCopyAs: () -> Unit,
    onDelete: () -> Unit,
    onZeroFill: () -> Unit,
    onToggleEditMode: () -> Unit,
    onTogglePaneFocus: () -> Unit,
    keypadContent: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
        ) {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleKeyboard, enabled = isWritable) {
                    Icon(
                        imageVector = if (anyKeyboardActive) Icons.Default.KeyboardHide else Icons.Default.Keyboard,
                        contentDescription = stringResource(R.string.hex_cd_toggle_keypad),
                        tint = if (anyKeyboardActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                val formattedAddress = remember(cursorOffset, fileSize, addressFormat) {
                    addressFormat.format(cursorOffset, fileSize)
                }
                val copiedToastMessage =
                    stringResource(R.string.hex_address_copied, formattedAddress)

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .combinedClickable(
                            onClick = onCycleAddressFormat,
                            onLongClick = { onCopyAddress(formattedAddress, copiedToastMessage) }
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (isWritable && cursorOffset >= fileSize) {
                            "$formattedAddress (EOF)"
                        } else {
                            formattedAddress
                        },
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                if (selectionRange != null) {
                    Box {
                        TextButton(onClick = onOpenSelectionMenu) {
                            Text(
                                text = stringResource(
                                    R.string.hex_selected_bytes,
                                    selectionRange.last - selectionRange.first + 1L
                                ),
                                fontSize = 12.sp
                            )
                        }
                        SelectionActionDropdown(
                            expanded = bottomSelectionMenuExpanded,
                            writable = isWritable,
                            onDismiss = onDismissSelectionMenu,
                            onSelectRange = onSelectRange,
                            onCopy = onCopy,
                            onCopyAs = onCopyAs,
                            onDelete = onDelete,
                            onZeroFill = onZeroFill
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isWritable) {
                            val isInsert = editMode == HexEditMode.INSERT
                            Surface(
                                color = if (isInsert) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onToggleEditMode)
                            ) {
                                Text(
                                    text = editMode.shortLabel,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isInsert) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }

                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onTogglePaneFocus)
                        ) {
                            Text(
                                text = stringResource(
                                    if (paneFocus == HexPaneFocus.HEX) R.string.hex_mode_hex else R.string.hex_mode_ascii
                                ),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showHexKeypad) {
                keypadContent()
            }
        }
    }
}

private val PASTE_FORMAT_ITEMS = listOf(
    PasteFormat.HEX to R.string.hex_paste_hex,
    PasteFormat.DECIMAL to R.string.hex_paste_decimal,
    PasteFormat.BINARY to R.string.hex_paste_binary,
    PasteFormat.ASCII to R.string.hex_paste_ascii,
    PasteFormat.BASE64 to R.string.hex_paste_base64
)