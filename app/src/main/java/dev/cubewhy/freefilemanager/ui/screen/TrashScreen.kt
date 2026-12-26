package dev.cubewhy.freefilemanager.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.ui.components.FileRowItem
import dev.cubewhy.freefilemanager.ui.components.rememberDragSelectModifier
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.TrashEntry
import dev.cubewhy.freefilemanager.viewer.FileOpenerRegistry
import dev.cubewhy.freefilemanager.viewer.ThumbnailLoader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.LocalTextStyle

private val TrashSlideEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
private val TrashAlphaEasing = CubicBezierEasing(0.0f, 0.0f, 0.2f, 1.0f)
private const val TRASH_MAX_STAGGER_ITEMS = 12
private const val TRASH_STAGGER_STEP = 0.035f
private const val TRASH_ITEM_ANIM_WINDOW = 0.60f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    entries: List<TrashEntry>,
    isLoading: Boolean,
    openerRegistry: FileOpenerRegistry,
    thumbnailLoader: ThumbnailLoader,
    onRefresh: () -> Unit,
    onRestore: (List<TrashEntry>) -> Unit,
    onDeletePermanently: (List<TrashEntry>) -> Unit,
    onEmptyTrash: (List<TrashEntry>) -> Unit,
    onBack: () -> Unit
) {
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    var selectedStorageId by remember { mutableStateOf<String?>(null) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var showEmptyConfirm by remember { mutableStateOf(false) }
    var pendingPermanentDelete by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var activeItemDialog by remember { mutableStateOf<TrashEntry?>(null) }

    val storages = remember(entries) {
        entries.map { it.storageId to it.storageLabel }.distinctBy { it.first }
    }
    val effectiveStorageId = if (storages.any { it.first == selectedStorageId }) {
        selectedStorageId
    } else {
        null
    }
    val visibleEntries = remember(entries, effectiveStorageId) {
        if (effectiveStorageId == null) entries
        else entries.filter { it.storageId == effectiveStorageId }
    }

    val validSelectedKeys = remember(selectedKeys, visibleEntries) {
        val visibleSet = visibleEntries.map { it.selectionKey() }.toSet()
        selectedKeys.intersect(visibleSet)
    }

    // Staggered entrance / post-refresh animation matching FilePane
    val entranceProgress = remember { Animatable(0f) }
    var entranceAnchorIndex by remember { mutableIntStateOf(0) }
    val entranceSlidePx = remember(density) { with(density) { 14.dp.toPx() } }

    var wasRefreshing by remember { mutableStateOf(false) }
    var refreshAnimTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(isLoading) {
        if (wasRefreshing && !isLoading) {
            refreshAnimTrigger++
        }
        wasRefreshing = isLoading
    }

    LaunchedEffect(effectiveStorageId, refreshAnimTrigger) {
        entranceAnchorIndex = listState.firstVisibleItemIndex
        entranceProgress.snapTo(0f)
        entranceProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 320,
                easing = LinearEasing
            )
        )
    }

    val exitSelection = {
        isMultiSelectMode = false
        selectedKeys = emptySet()
    }

    val toggleSelection: (TrashEntry) -> Unit = { entry ->
        val key = entry.selectionKey()
        val next = if (key in validSelectedKeys) validSelectedKeys - key else validSelectedKeys + key
        selectedKeys = next
        isMultiSelectMode = next.isNotEmpty()
    }

    val dragSelectModifier = Modifier.rememberDragSelectModifier(
        listState = listState,
        items = visibleEntries,
        keySelector = { it.selectionKey() },
        enabled = visibleEntries.isNotEmpty(),
        isMultiSelectMode = isMultiSelectMode,
        selectedKeys = validSelectedKeys,
        onEnterMultiSelect = { isMultiSelectMode = true },
        onSelectionChange = { selected, commitExitIfEmpty ->
            selectedKeys = selected
            if (commitExitIfEmpty && selected.isEmpty()) {
                isMultiSelectMode = false
            }
        }
    )

    BackHandler(enabled = isMultiSelectMode) {
        exitSelection()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isMultiSelectMode) exitSelection() else onBack()
                        }
                    ) {
                        Icon(
                            imageVector = if (isMultiSelectMode) {
                                Icons.Default.Close
                            } else {
                                Icons.AutoMirrored.Filled.ArrowBack
                            },
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                title = {
                    if (isMultiSelectMode) {
                        AnimatedSelectedCountText(
                            count = validSelectedKeys.size,
                            style = LocalTextStyle.current
                        )
                    } else {
                        Column {
                            Text(stringResource(R.string.trash_title))
                            if (visibleEntries.isNotEmpty()) {
                                val totalBytes = remember(visibleEntries) {
                                    visibleEntries.sumOf { it.size.coerceAtLeast(0L) }
                                }
                                Text(
                                    text = stringResource(
                                        R.string.trash_summary,
                                        visibleEntries.size,
                                        ByteSizeFormatter.format(totalBytes)
                                    ),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (isMultiSelectMode) {
                        IconButton(
                            onClick = {
                                val allKeys = visibleEntries.map { it.selectionKey() }.toSet()
                                if (validSelectedKeys.size >= allKeys.size) {
                                    exitSelection()
                                } else {
                                    selectedKeys = allKeys
                                    isMultiSelectMode = true
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.SelectAll,
                                contentDescription = stringResource(R.string.action_select_all)
                            )
                        }
                    } else if (visibleEntries.isNotEmpty()) {
                        IconButton(onClick = { showEmptyConfirm = true }) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = stringResource(R.string.trash_action_empty)
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (isMultiSelectMode) {
                val targets = visibleEntries.filter { it.selectionKey() in validSelectedKeys }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 3.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                exitSelection()
                                onRestore(targets)
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestoreFromTrash,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.trash_action_restore))
                        }
                        TextButton(
                            onClick = { pendingPermanentDelete = targets }
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteForever,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.trash_action_delete_permanently),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (storages.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = effectiveStorageId == null,
                        onClick = {
                            selectedStorageId = null
                            exitSelection()
                        },
                        label = { Text(stringResource(R.string.trash_filter_all)) }
                    )
                    storages.forEach { [id, label] ->
                        FilterChip(
                            selected = effectiveStorageId == id,
                            onClick = {
                                selectedStorageId = id
                                exitSelection()
                            },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = onRefresh,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (!isLoading && visibleEntries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.trash_empty),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(dragSelectModifier)
                    ) {
                        itemsIndexed(
                            items = visibleEntries,
                            key = { _, entry -> entry.selectionKey() }
                        ) { index, entry ->
                            val node = remember(entry) { entry.toVfsNode() }
                            val showStorage = storages.size > 1 && effectiveStorageId == null
                            FileRowItem(
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = null,
                                        fadeOutSpec = tween(durationMillis = 150),
                                        placementSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )
                                    .graphicsLayer {
                                        val progress = entranceProgress.value
                                        if (progress < 1f) {
                                            val relativeIndex = index - entranceAnchorIndex
                                            when {
                                                relativeIndex < 0 -> {
                                                    alpha = 1f
                                                    translationY = 0f
                                                }

                                                relativeIndex < TRASH_MAX_STAGGER_ITEMS -> {
                                                    val start = relativeIndex * TRASH_STAGGER_STEP
                                                    val rawLocal =
                                                        ((progress - start) / TRASH_ITEM_ANIM_WINDOW)
                                                            .coerceIn(0f, 1f)
                                                    alpha = TrashAlphaEasing.transform(rawLocal)
                                                    translationY =
                                                        (1f - TrashSlideEasing.transform(rawLocal)) *
                                                                entranceSlidePx
                                                }

                                                else -> {
                                                    val lastStart =
                                                        (TRASH_MAX_STAGGER_ITEMS - 1) *
                                                                TRASH_STAGGER_STEP
                                                    val rawLocal =
                                                        ((progress - lastStart) / TRASH_ITEM_ANIM_WINDOW)
                                                            .coerceIn(0f, 1f)
                                                    alpha = TrashAlphaEasing.transform(rawLocal)
                                                    translationY =
                                                        (1f - TrashSlideEasing.transform(rawLocal)) *
                                                                entranceSlidePx
                                                }
                                            }
                                        } else {
                                            alpha = 1f
                                            translationY = 0f
                                        }
                                    },
                                node = node,
                                openerRegistry = openerRegistry,
                                isSelected = entry.selectionKey() in validSelectedKeys,
                                showSelectionControl = isMultiSelectMode,
                                allowContextMenu = false,
                                allowSwipeSelect = true,
                                thumbnailLoader = thumbnailLoader,
                                metaText = formatTrashMeta(entry, showStorageLabel = showStorage),
                                onClick = {
                                    if (isMultiSelectMode) {
                                        toggleSelection(entry)
                                    } else {
                                        activeItemDialog = entry
                                    }
                                },
                                onSwipeSelect = { toggleSelection(entry) }
                            )
                        }
                    }
                }
            }
        }
    }

    activeItemDialog?.let { entry ->
        AlertDialog(
            onDismissRequest = { activeItemDialog = null },
            title = {
                Text(
                    text = entry.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column {
                    Text(
                        text = stringResource(
                            R.string.trash_item_origin,
                            entry.originalParentUri.displayPath()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = formatTrashMeta(entry, showStorageLabel = true),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        activeItemDialog = null
                        onRestore(listOf(entry))
                    }
                ) {
                    Text(stringResource(R.string.trash_action_restore))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            activeItemDialog = null
                            pendingPermanentDelete = listOf(entry)
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.trash_action_delete_permanently),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    TextButton(onClick = { activeItemDialog = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        )
    }

    pendingPermanentDelete?.let { targets ->
        AlertDialog(
            onDismissRequest = { pendingPermanentDelete = null },
            title = { Text(stringResource(R.string.trash_action_delete_permanently)) },
            text = {
                Text(
                    if (targets.size == 1) {
                        stringResource(R.string.dialog_delete_summary_single)
                    } else {
                        stringResource(R.string.dialog_delete_summary_multiple, targets.size)
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingPermanentDelete = null
                        exitSelection()
                        onDeletePermanently(targets)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPermanentDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            title = { Text(stringResource(R.string.trash_empty_confirm_title)) },
            text = {
                Text(stringResource(R.string.trash_empty_confirm_message, visibleEntries.size))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyConfirm = false
                        exitSelection()
                        onEmptyTrash(visibleEntries)
                    }
                ) {
                    Text(
                        text = stringResource(R.string.trash_action_empty),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

private fun TrashEntry.selectionKey(): String = "$storageId:$id"

@Composable
private fun formatTrashMeta(entry: TrashEntry, showStorageLabel: Boolean): String {
    val dateText = remember(entry.trashedAt) {
        if (entry.trashedAt > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(entry.trashedAt))
        } else {
            ""
        }
    }
    val sizeText = if (entry.isDirectory) {
        stringResource(R.string.meta_directory)
    } else {
        ByteSizeFormatter.format(entry.size.coerceAtLeast(0L))
    }
    return buildString {
        append(sizeText)
        if (dateText.isNotEmpty()) {
            append(" · ")
            append(dateText)
        }
        append(" · ")
        append(entry.originalParentUri.displayPath())
        if (showStorageLabel) {
            append(" · ")
            append(entry.storageLabel)
        }
    }
}