package dev.cubewhy.freefilemanager.hex

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import java.util.Locale
import kotlin.math.abs

internal enum class HexEditMode {
    OVERWRITE,
    INSERT;

    fun toggle(): HexEditMode = when (this) {
        OVERWRITE -> INSERT
        INSERT -> OVERWRITE
    }

    val shortLabel: String
        get() = when (this) {
            OVERWRITE -> "OVR"
            INSERT -> "INS"
        }
}

internal data class HexLayoutMetrics(
    val bytesPerRow: Int,
    val addrDigits: Int,
    val outerPad: Dp,
    val paneGap: Dp,
    val addrWidth: Dp,
    val hexCellWidth: Dp,
    val hexGap: Dp,
    val groupGap: Dp,
    val asciiCellWidth: Dp
)

internal data class ByteHit(
    val offset: Long,
    val pane: HexPaneFocus
)

internal fun computeAdaptiveMetrics(
    maxWidth: Dp,
    charW: Dp,
    fileSize: Long
): HexLayoutMetrics {
    val addrDigits = if (fileSize >= 0xFFFF_FFFFL) 10 else 8
    val outerPad = 8.dp
    val basePaneGap = 10.dp
    val addrWidth = charW * addrDigits + 4.dp
    val baseHexCell = charW * 2.25f
    val baseHexGap = 4.dp
    val baseGroupGap = 8.dp
    val baseAsciiCell = charW * 1.15f

    fun minWidthFor(n: Int): Dp {
        val groups = (n - 1) / 4
        val hexTotal = baseHexCell * n + baseHexGap * (n - 1) + baseGroupGap * groups
        val asciiTotal = baseAsciiCell * n
        return outerPad * 2 + addrWidth + basePaneGap * 2 + hexTotal + asciiTotal
    }

    val chosen = listOf(16, 12, 8, 4).firstOrNull { minWidthFor(it) <= maxWidth } ?: 4
    val slack = (maxWidth - minWidthFor(chosen)).coerceAtLeast(0.dp)
    val groups = (chosen - 1) / 4

    val extraHexGap = (slack * 0.30f / (chosen - 1).coerceAtLeast(1)).coerceAtMost(4.dp)
    val extraGroupGap = if (groups > 0) (slack * 0.15f / groups).coerceAtMost(8.dp) else 0.dp
    val extraPaneGap = (slack * 0.15f / 2f).coerceAtMost(6.dp)
    val extraHexCell = (slack * 0.22f / chosen).coerceAtMost(4.dp)
    val extraAsciiCell = (slack * 0.18f / chosen).coerceAtMost(3.dp)

    return HexLayoutMetrics(
        bytesPerRow = chosen,
        addrDigits = addrDigits,
        outerPad = outerPad,
        paneGap = basePaneGap + extraPaneGap,
        addrWidth = addrWidth,
        hexCellWidth = baseHexCell + extraHexCell,
        hexGap = baseHexGap + extraHexGap,
        groupGap = baseGroupGap + extraGroupGap,
        asciiCellWidth = baseAsciiCell + extraAsciiCell
    )
}

internal fun hitTestHexPointer(
    pos: Offset,
    lockedPane: HexPaneFocus?,
    allowEof: Boolean,
    totalSize: Long,
    isWritable: Boolean,
    visibleItems: List<LazyListItemInfo>,
    metrics: HexLayoutMetrics,
    density: Density
): ByteHit? {
    if (!allowEof && totalSize <= 0L) return null
    if (allowEof && !isWritable && totalSize <= 0L) return null
    if (visibleItems.isEmpty()) return null

    val y = pos.y
    val matchedItem = visibleItems.firstOrNull { y >= it.offset && y < it.offset + it.size }
        ?: if (y < visibleItems.first().offset) visibleItems.first() else visibleItems.last()

    val bpr = metrics.bytesPerRow
    val outerPx = with(density) { metrics.outerPad.toPx() }
    val addrPx = with(density) { metrics.addrWidth.toPx() }
    val paneGapPx = with(density) { metrics.paneGap.toPx() }
    val hexCellPx = with(density) { metrics.hexCellWidth.toPx() }
    val hexGapPx = with(density) { metrics.hexGap.toPx() }
    val groupGapPx = with(density) { metrics.groupGap.toPx() }
    val asciiCellPx = with(density) { metrics.asciiCellWidth.toPx() }

    val hexStartPx = outerPx + addrPx + paneGapPx
    val groupsCount = (bpr - 1) / 4
    val hexTotalPx = hexCellPx * bpr + hexGapPx * (bpr - 1) + groupGapPx * groupsCount
    val asciiStartPx = hexStartPx + hexTotalPx + paneGapPx

    val targetPane = lockedPane ?: when {
        pos.x >= asciiStartPx - paneGapPx * 0.5f -> HexPaneFocus.ASCII
        pos.x >= hexStartPx - paneGapPx * 0.5f -> HexPaneFocus.HEX
        else -> return null
    }

    val col = when (targetPane) {
        HexPaneFocus.HEX -> {
            var bestCol = 0
            var bestDist = Float.MAX_VALUE
            var curX = hexStartPx
            for (c in 0 until bpr) {
                if (c > 0) {
                    curX += hexGapPx
                    if (c % 4 == 0) curX += groupGapPx
                }
                val center = curX + hexCellPx * 0.5f
                val dist = abs(pos.x - center)
                if (dist < bestDist) {
                    bestDist = dist
                    bestCol = c
                }
                curX += hexCellPx
            }
            bestCol
        }

        HexPaneFocus.ASCII -> {
            ((pos.x - asciiStartPx) / asciiCellPx).toInt().coerceIn(0, bpr - 1)
        }
    }

    val rawOffset = matchedItem.index.toLong() * bpr + col
    val maxOffset = if (allowEof && isWritable) totalSize else (totalSize - 1L)
    val clampedOffset = rawOffset.coerceIn(0L, maxOffset.coerceAtLeast(0L))
    return ByteHit(clampedOffset, targetPane)
}

@Composable
internal fun HexPaneDivider(width: Dp) {
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight(),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        )
    }
}

@Composable
internal fun HexByteRuler(
    metrics: HexLayoutMetrics,
    cursorColumn: Int
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .padding(horizontal = metrics.outerPad),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "OFFSET",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(metrics.addrWidth)
            )

            HexPaneDivider(metrics.paneGap)

            Row(verticalAlignment = Alignment.CenterVertically) {
                for (col in 0 until metrics.bytesPerRow) {
                    if (col > 0) {
                        Spacer(modifier = Modifier.width(metrics.hexGap))
                        if (col % 4 == 0) Spacer(modifier = Modifier.width(metrics.groupGap))
                    }
                    val isCurCol = col == cursorColumn
                    Text(
                        text = "%02X".format(col),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isCurCol) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurCol) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(metrics.hexCellWidth)
                    )
                }
            }

            HexPaneDivider(metrics.paneGap)

            Row(verticalAlignment = Alignment.CenterVertically) {
                for (col in 0 until metrics.bytesPerRow) {
                    val isCurCol = col == cursorColumn
                    Text(
                        text = col.toString(16).uppercase(Locale.US),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (isCurCol) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurCol) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(metrics.asciiCellWidth)
                    )
                }
            }
        }
    }
}

@Composable
internal fun HexEditorRow(
    rowIndex: Int,
    rowOffset: Long,
    rowData: HexRowData?,
    fileSize: Long,
    isWritable: Boolean,
    metrics: HexLayoutMetrics,
    cursorOffset: Long,
    activeNibble: Int,
    paneFocus: HexPaneFocus,
    editMode: HexEditMode,
    selectionRange: LongRange?,
    searchMatchRange: LongRange?
) {
    val isCursorRow = cursorOffset >= rowOffset && cursorOffset < rowOffset + metrics.bytesPerRow
    val rowBg = when {
        isCursorRow -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
        rowIndex % 2 == 1 -> MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.55f)
        else -> Color.Transparent
    }

    val modifiedBg = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.8f)
    val modifiedFg = MaterialTheme.colorScheme.onTertiaryContainer
    val selectionBg = MaterialTheme.colorScheme.primaryContainer
    val selectionFg = MaterialTheme.colorScheme.onPrimaryContainer
    val searchBg = Color(0x66FFB300)
    val cursorColor = MaterialTheme.colorScheme.primary
    val insertCaretColor = MaterialTheme.colorScheme.tertiary
    val eofAccent = if (editMode == HexEditMode.INSERT) insertCaretColor else cursorColor
    val byteCount = rowData?.bytes?.size ?: 0
    val isInsertCaret = editMode == HexEditMode.INSERT && activeNibble == 0

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(rowBg)
            .padding(horizontal = metrics.outerPad),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rowOffset.toString(16).uppercase(Locale.US).padStart(metrics.addrDigits, '0'),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = if (isCursorRow) cursorColor else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (isCursorRow) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.width(metrics.addrWidth)
        )

        HexPaneDivider(metrics.paneGap)

        // Middle: Hex view
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (col in 0 until metrics.bytesPerRow) {
                if (col > 0) {
                    Spacer(modifier = Modifier.width(metrics.hexGap))
                    if (col % 4 == 0) Spacer(modifier = Modifier.width(metrics.groupGap))
                }
                val byteOff = rowOffset + col
                val isCur = byteOff == cursorOffset
                val isFocused = paneFocus == HexPaneFocus.HEX

                if (rowData != null && col < byteCount) {
                    val value = rowData.bytes[col].toInt() and 0xFF
                    val isMod = rowData.modified[col]
                    val isSel = selectionRange != null && byteOff in selectionRange
                    val isMatch = searchMatchRange != null && byteOff in searchMatchRange
                    val showInsertBar = isCur && isInsertCaret

                    val cellBg = when {
                        isSel -> selectionBg
                        isMatch -> searchBg
                        isMod -> modifiedBg
                        else -> Color.Transparent
                    }
                    val cellFg = when {
                        isSel -> selectionFg
                        isMod -> modifiedFg
                        value == 0 -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        else -> MaterialTheme.colorScheme.onSurface
                    }

                    HexCellBox(
                        width = metrics.hexCellWidth,
                        cornerRadius = 4.dp,
                        backgroundColor = cellBg,
                        isCursor = isCur,
                        isFocusedPane = isFocused,
                        showInsertBar = showInsertBar,
                        borderColor = cursorColor,
                        insertCaretColor = insertCaretColor
                    ) {
                        val hexStr = "%02X".format(value)
                        if (isCur && isFocused && !showInsertBar) {
                            Row {
                                for (nibbleIdx in 0..1) {
                                    val isActiveNibble = activeNibble == nibbleIdx
                                    Text(
                                        text = hexStr[nibbleIdx].toString(),
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isActiveNibble) MaterialTheme.colorScheme.onPrimary else cellFg,
                                        modifier = if (isActiveNibble) {
                                            Modifier.background(cursorColor, RoundedCornerShape(2.dp))
                                        } else {
                                            Modifier
                                        }
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = hexStr,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (isMod) FontWeight.Bold else FontWeight.Normal,
                                color = cellFg,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else if (isWritable && byteOff == fileSize) {
                    HexCellBox(
                        width = metrics.hexCellWidth,
                        cornerRadius = 4.dp,
                        backgroundColor = Color.Transparent,
                        isCursor = isCur,
                        isFocusedPane = isFocused,
                        showInsertBar = isCur && isInsertCaret,
                        borderColor = eofAccent,
                        insertCaretColor = insertCaretColor,
                        isEofCell = true
                    ) {
                        Text(
                            text = "--",
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                            color = if (isCur) eofAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                alpha = 0.25f
                            ),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(metrics.hexCellWidth))
                }
            }
        }

        HexPaneDivider(metrics.paneGap)

        // Right: Synchronized ASCII view
        Row(verticalAlignment = Alignment.CenterVertically) {
            for (col in 0 until metrics.bytesPerRow) {
                val byteOff = rowOffset + col
                val isCur = byteOff == cursorOffset
                val isFocused = paneFocus == HexPaneFocus.ASCII

                if (rowData != null && col < byteCount) {
                    val value = rowData.bytes[col].toInt() and 0xFF
                    val ch = if (value in 0x20..0x7E) value.toChar() else '.'
                    val isMod = rowData.modified[col]
                    val isSel = selectionRange != null && byteOff in selectionRange
                    val isMatch = searchMatchRange != null && byteOff in searchMatchRange
                    val showInsertBar = isCur && isInsertCaret

                    val cellBg = when {
                        isSel -> selectionBg
                        isMatch -> searchBg
                        isMod -> modifiedBg
                        else -> Color.Transparent
                    }
                    val cellFg = when {
                        isSel -> selectionFg
                        isMod -> modifiedFg
                        value !in 0x20..0x7E -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.onSurface
                    }

                    HexCellBox(
                        width = metrics.asciiCellWidth,
                        cornerRadius = 3.dp,
                        backgroundColor = cellBg,
                        isCursor = isCur,
                        isFocusedPane = isFocused,
                        showInsertBar = showInsertBar,
                        borderColor = cursorColor,
                        insertCaretColor = insertCaretColor
                    ) {
                        Text(
                            text = ch.toString(),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isMod || isCur) FontWeight.Bold else FontWeight.Normal,
                            color = cellFg,
                            textAlign = TextAlign.Center
                        )
                    }
                } else if (isWritable && byteOff == fileSize) {
                    HexCellBox(
                        width = metrics.asciiCellWidth,
                        cornerRadius = 3.dp,
                        backgroundColor = Color.Transparent,
                        isCursor = isCur,
                        isFocusedPane = isFocused,
                        showInsertBar = isCur && isInsertCaret,
                        borderColor = eofAccent,
                        insertCaretColor = insertCaretColor,
                        isEofCell = true
                    ) {
                        Text(
                            text = " ",
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(metrics.asciiCellWidth))
                }
            }
        }
    }
}

@Composable
private fun HexCellBox(
    width: Dp,
    cornerRadius: Dp,
    backgroundColor: Color,
    isCursor: Boolean,
    isFocusedPane: Boolean,
    showInsertBar: Boolean,
    borderColor: Color,
    insertCaretColor: Color,
    isEofCell: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val borderMod = when {
        isCursor && (isEofCell || !showInsertBar) -> Modifier.border(
            width = if (isFocusedPane) 1.5.dp else 1.dp,
            color = if (isFocusedPane) borderColor else borderColor.copy(alpha = 0.45f),
            shape = shape
        )

        showInsertBar -> Modifier.border(
            width = 1.dp,
            color = insertCaretColor.copy(alpha = if (isFocusedPane) 0.45f else 0.25f),
            shape = shape
        )

        else -> Modifier
    }

    Box(
        modifier = Modifier
            .width(width)
            .clip(shape)
            .background(backgroundColor)
            .then(borderMod)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (showInsertBar) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(2.dp)
                    .height(16.dp)
                    .background(
                        if (isFocusedPane) insertCaretColor
                        else insertCaretColor.copy(alpha = 0.45f)
                    )
            )
        }
        content()
    }
}

@Composable
internal fun SelectionActionDropdown(
    expanded: Boolean,
    writable: Boolean,
    onDismiss: () -> Unit,
    onSelectRange: () -> Unit,
    onCopy: () -> Unit,
    onCopyAs: () -> Unit,
    onDelete: () -> Unit,
    onZeroFill: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss
    ) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_select)) },
            onClick = onSelectRange
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_copy)) },
            onClick = onCopy
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_copy_as)) },
            onClick = onCopyAs
        )
        HorizontalDivider()
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_delete)) },
            enabled = writable,
            onClick = onDelete
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
            text = { Text(stringResource(R.string.hex_action_zero_fill)) },
            enabled = writable,
            onClick = onZeroFill
        )
    }
}

@Composable
internal fun HexKeypad(
    editMode: HexEditMode,
    onNibble: (Int) -> Unit,
    onLeft: () -> Unit,
    onRight: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onBackspace: () -> Unit,
    onDelete: () -> Unit,
    onToggleEditMode: () -> Unit,
    onSwitchToAscii: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(0x0, 0x1, 0x2, 0x3, 0xA, 0xB).forEach { v ->
                HexKeyButton(
                    label = v.toString(16).uppercase(Locale.US),
                    modifier = Modifier.weight(1f),
                    onClick = { onNibble(v) }
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(0x4, 0x5, 0x6, 0x7, 0xC, 0xD).forEach { v ->
                HexKeyButton(
                    label = v.toString(16).uppercase(Locale.US),
                    modifier = Modifier.weight(1f),
                    onClick = { onNibble(v) }
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(0x8, 0x9, 0xE, 0xF).forEach { v ->
                HexKeyButton(
                    label = v.toString(16).uppercase(Locale.US),
                    modifier = Modifier.weight(1f),
                    onClick = { onNibble(v) }
                )
            }
            HexIconKeyButton(
                icon = Icons.AutoMirrored.Filled.Backspace,
                modifier = Modifier.weight(1f),
                onClick = onBackspace
            )
            HexIconKeyButton(
                icon = Icons.Default.Delete,
                modifier = Modifier.weight(1f),
                onClick = onDelete
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            HexIconKeyButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                modifier = Modifier.weight(1f),
                onClick = onLeft
            )
            HexIconKeyButton(
                icon = Icons.Default.KeyboardArrowUp,
                modifier = Modifier.weight(1f),
                onClick = onUp
            )
            HexIconKeyButton(
                icon = Icons.Default.KeyboardArrowDown,
                modifier = Modifier.weight(1f),
                onClick = onDown
            )
            HexIconKeyButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                modifier = Modifier.weight(1f),
                onClick = onRight
            )
            HexKeyButton(
                label = editMode.shortLabel,
                fontSizeSp = 12,
                activeAccent = editMode == HexEditMode.INSERT,
                modifier = Modifier.weight(1f),
                onClick = onToggleEditMode
            )
            HexKeyButton(
                label = "ASC",
                fontSizeSp = 12,
                tonal = true,
                modifier = Modifier.weight(1f),
                onClick = onSwitchToAscii
            )
        }
    }
}

@Composable
private fun HexKeyButton(
    label: String,
    modifier: Modifier = Modifier,
    fontSizeSp: Int = 15,
    tonal: Boolean = false,
    activeAccent: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = when {
        activeAccent -> MaterialTheme.colorScheme.tertiaryContainer
        tonal -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val fgColor = when {
        activeAccent -> MaterialTheme.colorScheme.onTertiaryContainer
        tonal -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 1.dp,
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = fontSizeSp.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = fgColor
            )
        }
    }
}

@Composable
private fun HexIconKeyButton(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 1.dp,
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}