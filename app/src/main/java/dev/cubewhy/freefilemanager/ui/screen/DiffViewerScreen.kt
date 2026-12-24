package dev.cubewhy.freefilemanager.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.DiffComputationResult
import dev.cubewhy.freefilemanager.util.DiffLine
import dev.cubewhy.freefilemanager.util.DiffLineKind
import dev.cubewhy.freefilemanager.util.UnifiedDiffEngine
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode

private sealed interface DiffUiState {
    data object Loading : DiffUiState
    data class Loaded(val result: DiffComputationResult) : DiffUiState
    data class Error(val message: String) : DiffUiState
}

@Composable
fun DiffViewerScreen(
    first: VfsNode,
    second: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var swapped by remember(first.uri, second.uri) { mutableStateOf(false) }
    val left = if (swapped) second else first
    val right = if (swapped) first else second

    var uiState by remember(
        left.uri,
        right.uri
    ) { mutableStateOf<DiffUiState>(DiffUiState.Loading) }

    LaunchedEffect(left.uri, right.uri) {
        uiState = DiffUiState.Loading
        uiState = try {
            DiffUiState.Loaded(UnifiedDiffEngine.compute(vfsManager, left, right))
        } catch (t: Throwable) {
            DiffUiState.Error(t.message ?: resources.getString(R.string.diff_failed))
        }
    }

    val loadedReady = (uiState as? DiffUiState.Loaded)?.result as? DiffComputationResult.Ready

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.diff_viewer_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${left.name}  ↔  ${right.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { swapped = !swapped }) {
                        Icon(
                            Icons.Default.SwapHoriz,
                            contentDescription = stringResource(R.string.diff_swap)
                        )
                    }
                    if (loadedReady != null) {
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(
                                    ClipData.newPlainText("diff", loadedReady.toUnifiedDiffText())
                                )
                                onMessage(resources.getString(R.string.msg_diff_copied))
                            }
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (val current = uiState) {
                DiffUiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Spacer(modifier = Modifier.size(12.dp))
                            Text(
                                text = stringResource(R.string.diff_computing),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is DiffUiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = current.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                is DiffUiState.Loaded -> {
                    when (val result = current.result) {
                        DiffComputationResult.Identical -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.diff_identical),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color(0xFF2E7D32)
                                )
                            }
                        }

                        is DiffComputationResult.Binary -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(
                                        if (result.bytesEqual) {
                                            R.string.diff_binary_equal
                                        } else {
                                            R.string.diff_binary_different
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }

                        is DiffComputationResult.Ready -> {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "+${result.addedCount}",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = Color(0xFF2E7D32)
                                    )
                                    Text(
                                        text = "-${result.removedCount}",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    if (result.truncated) {
                                        Text(
                                            text = stringResource(R.string.diff_truncated_banner),
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            HorizontalDivider()

                            val hScroll = rememberScrollState()
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .horizontalScroll(hScroll)
                            ) {
                                items(result.lines) { line ->
                                    DiffLineRow(line = line)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffLineRow(line: DiffLine) {
    val [bg, fg, prefix] = when (line.kind) {
        DiffLineKind.HEADER -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurface,
            ""
        )

        DiffLineKind.HUNK -> Triple(
            Color(0xFF0288D1).copy(alpha = 0.14f),
            Color(0xFF0288D1),
            ""
        )

        DiffLineKind.ADD -> Triple(
            Color(0xFF2E7D32).copy(alpha = 0.18f),
            Color(0xFF1B5E20),
            "+"
        )

        DiffLineKind.DELETE -> Triple(
            MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
            MaterialTheme.colorScheme.error,
            "-"
        )

        DiffLineKind.CONTEXT -> Triple(
            Color.Transparent,
            MaterialTheme.colorScheme.onSurface,
            " "
        )

        DiffLineKind.NOTE -> Triple(
            MaterialTheme.colorScheme.surfaceContainer,
            MaterialTheme.colorScheme.onSurfaceVariant,
            ""
        )
    }

    val isDark = MaterialTheme.colorScheme.surface.red < 0.5f
    val adjustedFg = if (isDark && line.kind == DiffLineKind.ADD) {
        Color(0xFF81C784)
    } else if (isDark && line.kind == DiffLineKind.HUNK) {
        Color(0xFF4FC3F7)
    } else {
        fg
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (line.kind == DiffLineKind.CONTEXT || line.kind == DiffLineKind.ADD || line.kind == DiffLineKind.DELETE) {
            Text(
                text = line.oldLineNo?.toString() ?: "",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.width(38.dp)
            )
            Text(
                text = line.newLineNo?.toString() ?: "",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.width(38.dp)
            )
        }
        Text(
            text = "$prefix${line.text}",
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = adjustedFg,
            fontWeight = if (line.kind == DiffLineKind.HEADER) FontWeight.SemiBold else FontWeight.Normal,
            softWrap = false
        )
    }
}
