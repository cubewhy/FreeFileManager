package dev.cubewhy.freefilemanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.GitHubRelease

@Composable
fun UpdateAvailableDialog(
    currentVersion: String,
    release: GitHubRelease,
    onDismiss: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onOpenLinkFailed: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val targetUrl = release.apkDownloadUrl ?: release.htmlUrl

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_available_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(
                        R.string.update_version_transition,
                        currentVersion,
                        release.tagName
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )

                if (release.body.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = release.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onIgnoreVersion) {
                    Text(stringResource(R.string.update_action_ignore))
                }
                Row {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.update_action_later))
                    }
                    TextButton(
                        onClick = {
                            onDismiss()
                            runCatching { uriHandler.openUri(targetUrl) }
                                .onFailure { onOpenLinkFailed() }
                        }
                    ) {
                        Text(
                            text = stringResource(
                                if (release.apkDownloadUrl != null) {
                                    R.string.update_action_download
                                } else {
                                    R.string.update_action_view_release
                                }
                            )
                        )
                    }
                }
            }
        },
        dismissButton = null
    )
}