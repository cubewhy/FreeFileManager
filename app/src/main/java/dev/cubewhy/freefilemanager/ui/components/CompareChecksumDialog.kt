package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import dev.cubewhy.freefilemanager.util.ChecksumResult
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private sealed interface CompareChecksumState {
    data object Idle : CompareChecksumState
    data class Computing(
        val firstRead: Long = 0L,
        val firstTotal: Long = 0L,
        val secondRead: Long = 0L,
        val secondTotal: Long = 0L
    ) : CompareChecksumState

    data class Ready(
        val first: ChecksumResult,
        val second: ChecksumResult
    ) : CompareChecksumState {
        val matches: Boolean get() = first.hex.equals(second.hex, ignoreCase = true)
    }

    data class Error(val message: String) : CompareChecksumState
}

@Composable
fun CompareChecksumDialog(
    first: VfsNode,
    second: VfsNode,
    onCalculate: suspend (
        node: VfsNode,
        algorithm: ChecksumAlgorithm,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ) -> ChecksumResult,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val states = remember(first.uri, second.uri) {
        mutableStateMapOf<ChecksumAlgorithm, CompareChecksumState>().apply {
            ChecksumAlgorithm.entries.forEach { put(it, CompareChecksumState.Idle) }
        }
    }
    val jobs = remember(first.uri, second.uri) { mutableMapOf<ChecksumAlgorithm, Job>() }

    val startCalculation: (ChecksumAlgorithm) -> Unit = { algorithm ->
        jobs[algorithm]?.cancel()
        var fRead = 0L
        var fTotal = first.size.coerceAtLeast(0L)
        var sRead = 0L
        var sTotal = second.size.coerceAtLeast(0L)
        states[algorithm] = CompareChecksumState.Computing(fRead, fTotal, sRead, sTotal)
        jobs[algorithm] = scope.launch {
            try {
                val [resA, resB] = coroutineScope {
                    val a = async {
                        onCalculate(first, algorithm) { r, t ->
                            fRead = r
                            fTotal = t
                            states[algorithm] = CompareChecksumState.Computing(fRead, fTotal, sRead, sTotal)
                        }
                    }
                    val b = async {
                        onCalculate(second, algorithm) { r, t ->
                            sRead = r
                            sTotal = t
                            states[algorithm] = CompareChecksumState.Computing(fRead, fTotal, sRead, sTotal)
                        }
                    }
                    a.await() to b.await()
                }
                states[algorithm] = CompareChecksumState.Ready(resA, resB)
            } catch (_: CancellationException) {
                states[algorithm] = CompareChecksumState.Idle
            } catch (t: Throwable) {
                states[algorithm] = CompareChecksumState.Error(t.message ?: "Failed")
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.dialog_compare_checksum_title))
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "A: ${first.name} · ${ByteSizeFormatter.format(first.size.coerceAtLeast(0L))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "B: ${second.name} · ${ByteSizeFormatter.format(second.size.coerceAtLeast(0L))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                ChecksumAlgorithm.entries.forEach { algorithm ->
                    val entryState = states[algorithm] ?: CompareChecksumState.Idle
                    val isMatched = entryState is CompareChecksumState.Ready && entryState.matches
                    val isMismatched = entryState is CompareChecksumState.Ready && !entryState.matches

                    ChecksumCardSurface(
                        isMatched = isMatched,
                        isMismatched = isMismatched
                    ) {
                        Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = algorithm.displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                when (entryState) {
                                    CompareChecksumState.Idle -> ChecksumActionButton(
                                        text = stringResource(R.string.checksum_calculate),
                                        onClick = { startCalculation(algorithm) }
                                    )
                                    is CompareChecksumState.Computing -> IconButton(
                                        onClick = {
                                            jobs[algorithm]?.cancel()
                                            states[algorithm] = CompareChecksumState.Idle
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_cancel),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    is CompareChecksumState.Ready -> {
                                        val tint = if (entryState.matches) {
                                            ChecksumMatchColor
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        }
                                        Icon(
                                            imageVector = if (entryState.matches) Icons.Default.CheckCircle else Icons.Default.Error,
                                            contentDescription = null,
                                            tint = tint,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(
                                                if (entryState.matches) R.string.diff_match else R.string.diff_mismatch
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = tint
                                        )
                                    }
                                    is CompareChecksumState.Error -> ChecksumActionButton(
                                        text = stringResource(R.string.checksum_retry),
                                        onClick = { startCalculation(algorithm) }
                                    )
                                }
                            }

                            when (entryState) {
                                CompareChecksumState.Idle -> Unit
                                is CompareChecksumState.Computing -> {
                                    ChecksumProgressBar(
                                        bytesRead = (entryState.firstRead + entryState.secondRead).coerceAtLeast(0L),
                                        totalBytes = (entryState.firstTotal + entryState.secondTotal).coerceAtLeast(0L)
                                    )
                                }
                                is CompareChecksumState.Ready -> {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    SelectionContainer {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "A: ${entryState.first.hex}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = "B: ${entryState.second.hex}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                lineHeight = 15.sp,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                                is CompareChecksumState.Error -> {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = entryState.message,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                    }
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
