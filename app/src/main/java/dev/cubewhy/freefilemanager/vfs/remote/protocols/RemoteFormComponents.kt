package dev.cubewhy.freefilemanager.vfs.remote.protocols

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R

@Composable
internal fun HostPortRow(
    host: String,
    port: Int,
    hostPlaceholder: String,
    onHostChange: (String) -> Unit,
    onPortChange: (Int) -> Unit
) {
    var portText by remember(port) { mutableStateOf(if (port > 0) port.toString() else "") }
    val portValid = port in 1..65535

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = host,
            onValueChange = onHostChange,
            label = { Text(stringResource(R.string.remote_host)) },
            placeholder = { Text(hostPlaceholder) },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = portText,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }.take(5)
                portText = digits
                onPortChange(digits.toIntOrNull() ?: 0)
            },
            label = { Text(stringResource(R.string.remote_port)) },
            singleLine = true,
            isError = portText.isNotEmpty() && !portValid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.width(88.dp)
        )
    }
}

@Composable
internal fun SecretTextField(
    value: String,
    label: String,
    onValueChange: (String) -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    val state = rememberTextFieldState(initialText = value)
    val currentValue by rememberUpdatedState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)

    LaunchedEffect(value) {
        if (state.text.toString() != value) {
            state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }
            .collect { next ->
                if (next != currentValue) {
                    currentOnValueChange(next)
                }
            }
    }

    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        textObfuscationMode = if (visible) {
            TextObfuscationMode.Visible
        } else {
            TextObfuscationMode.Hidden
        },
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = stringResource(R.string.cd_toggle_password_visibility)
                )
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun RemoteSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun RemoteUsernameField(
    value: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.remote_username)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun RemoteCredentialsSection(
    anonymous: Boolean,
    username: String,
    password: String,
    onAnonymousChange: (Boolean) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit
) {
    RemoteSwitchRow(
        label = stringResource(R.string.remote_anonymous),
        checked = anonymous,
        onCheckedChange = onAnonymousChange
    )
    if (!anonymous) {
        RemoteUsernameField(value = username, onValueChange = onUsernameChange)
        SecretTextField(
            value = password,
            label = stringResource(R.string.remote_password),
            onValueChange = onPasswordChange
        )
    }
}

@Composable
internal fun RemoteBasePathField(
    value: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.remote_base_path)) },
        placeholder = { Text("/") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}