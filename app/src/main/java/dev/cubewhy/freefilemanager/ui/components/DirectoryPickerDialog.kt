package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.launch
import java.util.Locale

data class DirectoryPickerRoot(
    val id: String,
    val label: String,
    val subtitle: String? = null,
    val uri: VfsUri,
    val icon: ImageVector = Icons.Default.Storage
)

@Composable
fun DirectoryPickerDialog(
    initialDir: VfsUri,
    showHidden: Boolean,
    vfsManager: VfsManager,
    storageRoots: List<DirectoryPickerRoot> = emptyList(),
    requireWritable: Boolean = true,
    onDismiss: () -> Unit,
    onSelect: (VfsUri) -> Unit
) {
    var currentDir by remember(initialDir) { mutableStateOf(initialDir) }
    var directories by remember { mutableStateOf<List<VfsNode>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var storageMenuExpanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadDirectories(dir: VfsUri) {
        scope.launch {
            isLoading = true
            runCatching {
                val raw = vfsManager.list(dir)
                val dirs = raw
                    .filter { it.isDirectory && (showHidden || !it.name.startsWith(".")) }
                    .sortedBy { it.name.lowercase(Locale.US) }
                val parent = vfsManager.parentOf(dir)
                if (parent != null) {
                    listOf(VfsNode(parent, "..", isDirectory = true, isParentEntry = true)) + dirs
                } else {
                    dirs
                }
            }.onSuccess { list ->
                directories = list
                error = null
                isLoading = false
            }.onFailure { err ->
                val parent = vfsManager.parentOf(dir)
                directories = if (parent != null) {
                    listOf(VfsNode(parent, "..", isDirectory = true, isParentEntry = true))
                } else {
                    emptyList()
                }
                error = err.message
                isLoading = false
            }
        }
    }

    LaunchedEffect(currentDir) {
        loadDirectories(currentDir)
    }

    val parentUri = vfsManager.parentOf(currentDir)
    val isWritable = vfsManager.isWritable(currentDir)
    val activeRoot = remember(currentDir, storageRoots) {
        findActiveStorageRoot(currentDir, storageRoots)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.dialog_select_directory_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        Text(
                            text = currentDir.displayPath(),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                IconButton(
                    onClick = { parentUri?.let { currentDir = it } },
                    enabled = parentUri != null
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = stringResource(R.string.action_up)
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (storageRoots.size > 1) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { storageMenuExpanded = true }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = activeRoot?.icon ?: Icons.Default.Storage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = activeRoot?.label
                                        ?: stringResource(R.string.action_switch_storage),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.ArrowDropDown,
                                    contentDescription = stringResource(R.string.action_switch_storage),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = storageMenuExpanded,
                            onDismissRequest = { storageMenuExpanded = false }
                        ) {
                            storageRoots.forEach { root ->
                                val isSelected = activeRoot?.id == root.id
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = root.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    },
                                    text = {
                                        Column {
                                            Text(
                                                text = root.label,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!root.subtitle.isNullOrBlank()) {
                                                Text(
                                                    text = root.subtitle,
                                                    fontSize = 10.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    },
                                    trailingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        storageMenuExpanded = false
                                        currentDir = root.uri
                                    }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(4.dp))
                }
                if (error != null) {
                    Text(
                        text = error!!,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp, max = 300.dp)
                            .padding(vertical = 4.dp)
                    ) {
                        items(directories, key = { it.uri.toUriString() }) { node ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentDir = node.uri }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = Color(0xFFFFB300),
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = if (node.isParentEntry) ".." else node.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSelect(currentDir) },
                enabled = !requireWritable || isWritable
            ) {
                Text(stringResource(R.string.action_select_this_directory))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

private fun findActiveStorageRoot(
    currentDir: VfsUri,
    roots: List<DirectoryPickerRoot>
): DirectoryPickerRoot? {
    return when (currentDir.scheme) {
        VfsUri.SCHEME_REMOTE -> {
            val configId = currentDir.path.substringBefore('/')
            roots.firstOrNull {
                it.uri.scheme == VfsUri.SCHEME_REMOTE &&
                        it.uri.path.substringBefore('/') == configId
            }
        }

        VfsUri.SCHEME_SAF -> {
            val encodedTree = currentDir.path.substringBefore('/')
            roots.firstOrNull {
                it.uri.scheme == VfsUri.SCHEME_SAF &&
                        it.uri.path.substringBefore('/') == encodedTree
            }
        }

        VfsUri.SCHEME_LOCAL -> {
            val path = currentDir.path.trimEnd('/').ifEmpty { "/" }
            roots
                .filter { it.uri.scheme == VfsUri.SCHEME_LOCAL }
                .filter { root ->
                    val rootPath = root.uri.path.trimEnd('/').ifEmpty { "/" }
                    rootPath == "/" || path == rootPath || path.startsWith("$rootPath/")
                }
                .maxByOrNull { it.uri.path.length }
        }

        else -> null
    }
}