package dev.cubewhy.freefilemanager.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.util.ChecksumAlgorithm
import dev.cubewhy.freefilemanager.util.ChecksumCalculator
import dev.cubewhy.freefilemanager.util.ChecksumResult
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalResources

private sealed interface ChecksumEntryState {
    data object Idle : ChecksumEntryState
    data class Computing(
        val bytesRead: Long = 0L,
        val totalBytes: Long = 0L
    ) : ChecksumEntryState

    data class Ready(val result: ChecksumResult) : ChecksumEntryState
    data class Error(val message: String) : ChecksumEntryState
}

private sealed interface ExpectedHashStatus {
    data object Empty : ExpectedHashStatus
    data class Matched(val algorithm: ChecksumAlgorithm) : ExpectedHashStatus
    data class Mismatched(val algorithm: ChecksumAlgorithm) : ExpectedHashStatus
    data class Pending(val algorithm: ChecksumAlgorithm) : ExpectedHashStatus
    data object InvalidFormat : ExpectedHashStatus
}

@Composable
fun ChecksumDialog(
    node: VfsNode,
    onCalculate: suspend (
        algorithm: ChecksumAlgorithm,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ) -> ChecksumResult,
    onDismiss: () -> Unit,
    onCopied: (ChecksumAlgorithm) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    val states = remember(node.uri) {
        mutableStateMapOf<ChecksumAlgorithm, ChecksumEntryState>().apply {
            ChecksumAlgorithm.entries.forEach { put(it, ChecksumEntryState.Idle) }
        }
    }
    val activeJobs = remember(node.uri) { mutableMapOf<ChecksumAlgorithm, Job>() }
    var expectedHashInput by remember(node.uri) { mutableStateOf("") }

    val startCalculation: (ChecksumAlgorithm) -> Unit = { algorithm ->
        activeJobs.remove(algorithm)?.cancel()
        states[algorithm] = ChecksumEntryState.Computing(0L, node.size.coerceAtLeast(0L))
        val job = scope.launch {
            try {
                val result = onCalculate(algorithm) { read, total ->
                    states[algorithm] = ChecksumEntryState.Computing(read, total)
                }
                states[algorithm] = ChecksumEntryState.Ready(result)
            } catch (e: CancellationException) {
                states[algorithm] = ChecksumEntryState.Idle
                throw e
            } catch (t: Throwable) {
                states[algorithm] = ChecksumEntryState.Error(
                    t.message ?: resources.getString(R.string.checksum_failed)
                )
            } finally {
                activeJobs.remove(algorithm)
            }
        }
        activeJobs[algorithm] = job
    }

    val cancelCalculation: (ChecksumAlgorithm) -> Unit = { algorithm ->
        activeJobs.remove(algorithm)?.cancel()
        states[algorithm] = ChecksumEntryState.Idle
    }

    val normalizedExpected = remember(expectedHashInput) {
        ChecksumCalculator.normalizeExpectedHash(expectedHashInput)
    }

    val verificationStatus = evaluateExpectedHash(normalizedExpected, states)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.dialog_checksum_title))
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${node.name} · ${ByteSizeFormatter.format(node.size.coerceAtLeast(0L))}",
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
                    val entryState = states[algorithm] ?: ChecksumEntryState.Idle
                    val isMatched = verificationStatus is ExpectedHashStatus.Matched &&
                            verificationStatus.algorithm == algorithm
                    val isMismatched = verificationStatus is ExpectedHashStatus.Mismatched &&
                            verificationStatus.algorithm == algorithm

                    ChecksumAlgorithmCard(
                        algorithm = algorithm,
                        state = entryState,
                        isMatched = isMatched,
                        isMismatched = isMismatched,
                        onCalculate = { startCalculation(algorithm) },
                        onCancel = { cancelCalculation(algorithm) },
                        onCopy = { hex ->
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText(algorithm.displayName, hex))
                            onCopied(algorithm)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                OutlinedTextField(
                    value = expectedHashInput,
                    onValueChange = { expectedHashInput = it },
                    label = { Text(stringResource(R.string.checksum_expected_label)) },
                    placeholder = { Text(stringResource(R.string.checksum_expected_hint)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    trailingIcon = {
                        if (expectedHashInput.isNotEmpty()) {
                            IconButton(onClick = { expectedHashInput = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.checksum_clear)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    val clipText = cm?.primaryClip
                                        ?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)
                                        ?.coerceToText(context)
                                        ?.toString()
                                        ?.trim()
                                    if (!clipText.isNullOrEmpty()) {
                                        expectedHashInput = clipText
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = stringResource(R.string.action_paste)
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                VerificationStatusBanner(
                    status = verificationStatus,
                    onCalculateAlgorithm = startCalculation
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

internal val ChecksumMatchColor = Color(0xFF2E7D32)

@Composable
internal fun ChecksumCardSurface(
    isMatched: Boolean,
    isMismatched: Boolean,
    content: @Composable () -> Unit
) {
    val borderColor = when {
        isMatched -> ChecksumMatchColor
        isMismatched -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (isMatched || isMismatched) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            content()
        }
    }
}

@Composable
internal fun ChecksumActionButton(
    text: String,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.height(30.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
internal fun ChecksumProgressBar(
    bytesRead: Long,
    totalBytes: Long
) {
    Spacer(modifier = Modifier.height(6.dp))
    if (totalBytes > 0L && bytesRead > 0L) {
        val fraction = (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "${(fraction * 100).toInt()}%",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ChecksumAlgorithmCard(
    algorithm: ChecksumAlgorithm,
    state: ChecksumEntryState,
    isMatched: Boolean,
    isMismatched: Boolean,
    onCalculate: () -> Unit,
    onCancel: () -> Unit,
    onCopy: (String) -> Unit
) {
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
                    fontWeight = FontWeight.SemiBold
                )
                if (state is ChecksumEntryState.Ready && state.result.computedRemotely) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = stringResource(R.string.checksum_remote_badge),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                if (isMatched) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = ChecksumMatchColor,
                        modifier = Modifier.size(16.dp)
                    )
                } else if (isMismatched) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                when (state) {
                    ChecksumEntryState.Idle -> {
                        ChecksumActionButton(
                            text = stringResource(R.string.checksum_calculate),
                            onClick = onCalculate
                        )
                    }

                    is ChecksumEntryState.Computing -> {
                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_cancel),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    is ChecksumEntryState.Ready -> {
                        IconButton(
                            onClick = { onCopy(state.result.hex) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    is ChecksumEntryState.Error -> {
                        ChecksumActionButton(
                            text = stringResource(R.string.checksum_retry),
                            onClick = onCalculate
                        )
                    }
                }
            }

            when (state) {
                ChecksumEntryState.Idle -> Unit

                is ChecksumEntryState.Computing -> {
                    ChecksumProgressBar(
                        bytesRead = state.bytesRead,
                        totalBytes = state.totalBytes
                    )
                }

                is ChecksumEntryState.Ready -> {
                    Spacer(modifier = Modifier.height(4.dp))
                    SelectionContainer {
                        Text(
                            text = state.result.hex,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                is ChecksumEntryState.Error -> {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
    }
}

@Composable
private fun VerificationStatusBanner(
    status: ExpectedHashStatus,
    onCalculateAlgorithm: (ChecksumAlgorithm) -> Unit
) {
    when (status) {
        ExpectedHashStatus.Empty -> Unit

        is ExpectedHashStatus.Matched -> {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ChecksumMatchColor.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = ChecksumMatchColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            R.string.checksum_verify_match,
                            status.algorithm.displayName
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = ChecksumMatchColor
                    )
                }
            }
        }

        is ExpectedHashStatus.Mismatched -> {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            R.string.checksum_verify_mismatch,
                            status.algorithm.displayName
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        is ExpectedHashStatus.Pending -> {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            R.string.checksum_verify_pending,
                            status.algorithm.displayName
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { onCalculateAlgorithm(status.algorithm) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.checksum_calculate),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }

        ExpectedHashStatus.InvalidFormat -> {
            Text(
                text = stringResource(R.string.checksum_verify_invalid_format),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

private fun evaluateExpectedHash(
    normalizedExpected: String,
    states: Map<ChecksumAlgorithm, ChecksumEntryState>
): ExpectedHashStatus {
    if (normalizedExpected.isEmpty()) return ExpectedHashStatus.Empty
    if (!ChecksumCalculator.isHexString(normalizedExpected)) {
        return ExpectedHashStatus.InvalidFormat
    }

    val inferred = ChecksumAlgorithm.fromHexLength(normalizedExpected.length)
        ?: return ExpectedHashStatus.InvalidFormat

    val entryState = states[inferred]
    return if (entryState is ChecksumEntryState.Ready) {
        if (entryState.result.hex.equals(normalizedExpected, ignoreCase = true)) {
            ExpectedHashStatus.Matched(inferred)
        } else {
            ExpectedHashStatus.Mismatched(inferred)
        }
    } else {
        ExpectedHashStatus.Pending(inferred)
    }
}