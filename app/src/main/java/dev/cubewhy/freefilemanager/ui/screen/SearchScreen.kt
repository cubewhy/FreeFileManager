package dev.cubewhy.freefilemanager.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.search.NameMatchMode
import dev.cubewhy.freefilemanager.search.SearchHit
import dev.cubewhy.freefilemanager.search.SearchProgressState
import dev.cubewhy.freefilemanager.search.SearchRequest
import dev.cubewhy.freefilemanager.ui.components.FileNodeIcon
import dev.cubewhy.freefilemanager.vfs.VfsUri
import dev.cubewhy.freefilemanager.viewer.FileOpenerRegistry
import dev.cubewhy.freefilemanager.viewer.ThumbnailLoader

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    rootUri: VfsUri,
    includeHidden: Boolean,
    history: List<String>,
    progress: SearchProgressState,
    openerRegistry: FileOpenerRegistry,
    thumbnailLoader: ThumbnailLoader,
    onStartSearch: (SearchRequest) -> Unit,
    onStopSearch: () -> Unit,
    onRemoveHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenHit: (SearchHit) -> Unit,
    onLocateHit: (SearchHit) -> Unit,
    onBack: () -> Unit
) {
    var nameQuery by remember { mutableStateOf("") }
    var historyExpanded by remember { mutableStateOf(false) }
    var matchMode by remember { mutableStateOf(NameMatchMode.CONTAINS) }
    var modeExpanded by remember { mutableStateOf(false) }
    var includeSubdirs by remember { mutableStateOf(true) }
    var nameMatchCase by remember { mutableStateOf(false) }

    var advancedExpanded by remember { mutableStateOf(false) }
    var contentQuery by remember { mutableStateOf("") }
    var contentUseRegex by remember { mutableStateOf(false) }
    var contentMatchCase by remember { mutableStateOf(false) }

    val displayedHistory = remember(history, nameQuery) {
        if (nameQuery.isBlank()) {
            history
        } else {
            history.filter { it.contains(nameQuery, ignoreCase = true) }.ifEmpty { history }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.search_title))
                        Text(
                            text = rootUri.displayPath(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp)
        ) {
            ExposedDropdownMenuBox(
                expanded = historyExpanded && displayedHistory.isNotEmpty(),
                onExpandedChange = { expanded ->
                    historyExpanded = expanded && history.isNotEmpty()
                }
            ) {
                OutlinedTextField(
                    value = nameQuery,
                    onValueChange = { nameQuery = it },
                    label = { Text(stringResource(R.string.search_name_label)) },
                    singleLine = true,
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (nameQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { nameQuery = "" },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_cancel),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (history.isNotEmpty()) {
                                IconButton(
                                    onClick = { historyExpanded = !historyExpanded },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.History,
                                        contentDescription = stringResource(R.string.search_history),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = historyExpanded && displayedHistory.isNotEmpty(),
                    onDismissRequest = { historyExpanded = false }
                ) {
                    displayedHistory.forEach { item ->
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    Icons.Default.History,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = item,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { onRemoveHistoryItem(item) },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_delete),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            },
                            onClick = {
                                nameQuery = item
                                historyExpanded = false
                            }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        text = {
                            Text(
                                text = stringResource(R.string.search_clear_history),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            historyExpanded = false
                            onClearHistory()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            ExposedDropdownMenuBox(
                expanded = modeExpanded,
                onExpandedChange = { modeExpanded = !modeExpanded }
            ) {
                OutlinedTextField(
                    value = matchModeLabel(matchMode),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.search_mode_label)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modeExpanded) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = modeExpanded,
                    onDismissRequest = { modeExpanded = false }
                ) {
                    NameMatchMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(matchModeLabel(mode)) },
                            onClick = {
                                matchMode = mode
                                modeExpanded = false
                            }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { includeSubdirs = !includeSubdirs }
                ) {
                    Checkbox(checked = includeSubdirs, onCheckedChange = { includeSubdirs = it })
                    Text(stringResource(R.string.search_subdirectories), fontSize = 12.sp)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { nameMatchCase = !nameMatchCase }
                ) {
                    Checkbox(checked = nameMatchCase, onCheckedChange = { nameMatchCase = it })
                    Text(stringResource(R.string.search_match_case), fontSize = 12.sp)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advancedExpanded = !advancedExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.search_advanced),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (advancedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            AnimatedVisibility(visible = advancedExpanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = contentQuery,
                        onValueChange = { contentQuery = it },
                        label = { Text(stringResource(R.string.search_content_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { contentUseRegex = !contentUseRegex }
                        ) {
                            Checkbox(
                                checked = contentUseRegex,
                                onCheckedChange = { contentUseRegex = it }
                            )
                            Text(stringResource(R.string.search_content_regex), fontSize = 12.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { contentMatchCase = !contentMatchCase }
                        ) {
                            Checkbox(
                                checked = contentMatchCase,
                                onCheckedChange = { contentMatchCase = it }
                            )
                            Text(stringResource(R.string.search_match_case), fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (progress.isRunning) {
                    OutlinedButton(
                        onClick = onStopSearch,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.search_stop))
                    }
                } else {
                    Button(
                        onClick = {
                            historyExpanded = false
                            onStartSearch(
                                SearchRequest(
                                    rootUri = rootUri,
                                    nameQuery = nameQuery,
                                    nameMatchMode = matchMode,
                                    includeSubdirectories = includeSubdirs,
                                    nameMatchCase = nameMatchCase,
                                    contentQuery = contentQuery,
                                    contentUseRegex = contentUseRegex,
                                    contentMatchCase = contentMatchCase,
                                    includeHidden = includeHidden
                                )
                            )
                        },
                        enabled = nameQuery.isNotEmpty() || contentQuery.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.search_start))
                    }
                }
            }

            if (progress.isRunning) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                )
            }

            if (progress.error != null) {
                Text(
                    text = progress.error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            } else if (progress.isRunning || progress.scannedCount > 0) {
                Text(
                    text = if (progress.isRunning) {
                        stringResource(R.string.search_status_running, progress.scannedCount, progress.hits.size)
                    } else {
                        stringResource(
                            R.string.search_status_done,
                            progress.scannedCount,
                            progress.hits.size,
                            progress.elapsedMs
                        )
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            }

            HorizontalDivider()

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(progress.hits, key = { it.node.uri.toUriString() }) { hit ->
                    SearchHitRow(
                        hit = hit,
                        openerRegistry = openerRegistry,
                        thumbnailLoader = thumbnailLoader,
                        onOpen = { onOpenHit(hit) },
                        onLocate = { onLocateHit(hit) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchHitRow(
    hit: SearchHit,
    openerRegistry: FileOpenerRegistry,
    thumbnailLoader: ThumbnailLoader,
    onOpen: () -> Unit,
    onLocate: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileNodeIcon(
            node = hit.node,
            openerRegistry = openerRegistry,
            thumbnailLoader = thumbnailLoader,
            size = 24.dp
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = hit.node.name,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = hit.relativePath,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (hit.matchPreview != null) {
                Text(
                    text = "L${hit.matchLineNumber}: ${hit.matchPreview}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = onLocate, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Default.MyLocation,
                contentDescription = stringResource(R.string.search_locate),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun matchModeLabel(mode: NameMatchMode): String = when (mode) {
    NameMatchMode.CONTAINS -> stringResource(R.string.search_mode_contains)
    NameMatchMode.STARTS_WITH -> stringResource(R.string.search_mode_starts_with)
    NameMatchMode.ENDS_WITH -> stringResource(R.string.search_mode_ends_with)
    NameMatchMode.EXACT -> stringResource(R.string.search_mode_exact)
    NameMatchMode.WILDCARD -> stringResource(R.string.search_mode_wildcard)
    NameMatchMode.REGEX -> stringResource(R.string.search_mode_regex)
}