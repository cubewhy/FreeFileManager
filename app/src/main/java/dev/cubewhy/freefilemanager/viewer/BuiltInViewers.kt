package dev.cubewhy.freefilemanager.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextEditorScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    var content by remember(node.uri) { mutableStateOf("") }
    var isLoading by remember(node.uri) { mutableStateOf(true) }
    val writable = remember(node.uri) { vfsManager.isWritable(node.uri) }
    val scope = rememberCoroutineScope()
    val savedMsg = stringResource(R.string.msg_saved)

    LaunchedEffect(node.uri) {
        isLoading = true
        runCatching { vfsManager.readText(node.uri) }
            .onSuccess { content = it }
            .onFailure { onMessage(it.message ?: "Error") }
        isLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = node.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                actions = {
                    if (writable) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    runCatching { vfsManager.writeText(node.uri, content) }
                                        .onSuccess { onMessage(savedMsg) }
                                        .onFailure { onMessage(it.message ?: "Error") }
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.Save,
                                contentDescription = stringResource(R.string.cd_save)
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            BasicTextField(
                value = content,
                onValueChange = { if (writable) content = it },
                readOnly = !writable,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(12.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HexViewerScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val maxPreviewBytes = 128 * 1024
    var lines by remember(node.uri) { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember(node.uri) { mutableStateOf(true) }
    var truncated by remember(node.uri) { mutableStateOf(false) }

    LaunchedEffect(node.uri) {
        isLoading = true
        runCatching {
            val (bytes, wasTruncated) = vfsManager.readBytes(node.uri, maxPreviewBytes)
            truncated = wasTruncated
            withContext(Dispatchers.Default) {
                buildHexLines(bytes)
            }
        }.onSuccess {
            lines = it
        }.onFailure {
            onMessage(it.message ?: "Error")
        }
        isLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = node.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                if (truncated) {
                    item {
                        Text(
                            text = stringResource(R.string.msg_hex_truncated, maxPreviewBytes / 1024),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
                itemsIndexed(lines) { _, line ->
                    Text(
                        text = line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

private fun buildHexLines(bytes: ByteArray): List<String> {
    val result = ArrayList<String>((bytes.size + 15) / 16)
    var offset = 0
    while (offset < bytes.size) {
        val hexPart = StringBuilder(48)
        val asciiPart = StringBuilder(16)
        for (i in 0 until 16) {
            if (offset + i < bytes.size) {
                val b = bytes[offset + i].toInt() and 0xFF
                hexPart.append("%02X ".format(b))
                asciiPart.append(if (b in 32..126) b.toChar() else '.')
            } else {
                hexPart.append("   ")
            }
        }
        result.add("%06X  %s %s".format(offset, hexPart.toString(), asciiPart.toString()))
        offset += 16
    }
    return result
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageViewerScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit
) {
    var bitmap by remember(node.uri) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(node.uri) { mutableStateOf(true) }

    LaunchedEffect(node.uri) {
        isLoading = true
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                vfsManager.openInputStream(node.uri).use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
        isLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = node.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> CircularProgressIndicator()
                bitmap != null -> Image(
                    bitmap = bitmap!!.asImageBitmap(),
                    contentDescription = node.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth()
                )
                else -> Text(text = stringResource(R.string.msg_image_decode_failed))
            }
        }
    }
}