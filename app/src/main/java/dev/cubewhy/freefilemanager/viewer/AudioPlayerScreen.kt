package dev.cubewhy.freefilemanager.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

private data class AudioTrackInfo(
    val title: String,
    val artist: String?,
    val album: String?,
    val techSpecs: String?,
    val albumArt: Bitmap?
)

private data class PreparedAudioSession(
    val player: MediaPlayer,
    val info: AudioTrackInfo,
    val durationMs: Int,
    val tempFile: File?
)

private val playbackSpeeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val loadFailedText = stringResource(R.string.audio_load_failed)

    var session by remember(node.uri) { mutableStateOf<PreparedAudioSession?>(null) }
    var isLoading by remember(node.uri) { mutableStateOf(true) }
    var errorMessage by remember(node.uri) { mutableStateOf<String?>(null) }

    var isPlaying by remember(node.uri) { mutableStateOf(false) }
    var isLooping by remember(node.uri) { mutableStateOf(false) }
    var speedIndex by remember(node.uri) { mutableIntStateOf(2) }
    var positionMs by remember(node.uri) { mutableIntStateOf(0) }
    var isSeeking by remember(node.uri) { mutableStateOf(false) }
    var sliderDraft by remember(node.uri) { mutableFloatStateOf(0f) }

    LaunchedEffect(node.uri) {
        isLoading = true
        errorMessage = null
        val prepared = withContext(Dispatchers.IO) {
            runCatching { prepareAudioSession(context.cacheDir, node, vfsManager) }
        }
        prepared.onSuccess { s ->
            s.player.setOnCompletionListener {
                if (!s.player.isLooping) {
                    isPlaying = false
                    positionMs = s.durationMs
                }
            }
            s.player.start()
            session = s
            isPlaying = true
        }.onFailure { err ->
            errorMessage = err.message ?: loadFailedText
            onMessage(errorMessage!!)
        }
        isLoading = false
    }

    LaunchedEffect(session, isPlaying, isSeeking) {
        val player = session?.player ?: return@LaunchedEffect
        while (isPlaying) {
            if (!isSeeking) {
                runCatching { positionMs = player.currentPosition }
            }
            delay(200L)
        }
    }

    DisposableEffect(node.uri) {
        onDispose {
            val current = session
            session = null
            runCatching {
                if (current?.player?.isPlaying == true) {
                    current.player.stop()
                }
                current?.player?.release()
            }
            current?.tempFile?.delete()
        }
    }

    fun applySpeed(player: MediaPlayer, speed: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val wasPlaying = player.isPlaying
        runCatching {
            player.playbackParams = player.playbackParams.setSpeed(speed)
            if (!wasPlaying && player.isPlaying) {
                player.pause()
            }
        }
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
                .padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> CircularProgressIndicator()
                errorMessage != null || session == null -> {
                    Text(
                        text = errorMessage ?: loadFailedText,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
                else -> {
                    val active = session!!
                    val duration = active.durationMs.coerceAtLeast(1)
                    val displayedPosition = if (isSeeking) sliderDraft.toInt() else positionMs

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            tonalElevation = 4.dp,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.size(220.dp)
                        ) {
                            if (active.info.albumArt != null) {
                                Image(
                                    bitmap = active.info.albumArt.asImageBitmap(),
                                    contentDescription = active.info.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(20.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(84.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Text(
                            text = active.info.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        val subtitle = listOfNotNull(
                            active.info.artist ?: stringResource(R.string.audio_unknown_artist),
                            active.info.album
                        ).joinToString(" · ")
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )

                        active.info.techSpecs?.let { specs ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = specs,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Slider(
                            value = displayedPosition.toFloat().coerceIn(0f, duration.toFloat()),
                            valueRange = 0f..duration.toFloat(),
                            onValueChange = { value ->
                                isSeeking = true
                                sliderDraft = value
                            },
                            onValueChangeFinished = {
                                val target = sliderDraft.toInt().coerceIn(0, duration)
                                runCatching { active.player.seekTo(target) }
                                positionMs = target
                                isSeeking = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatAudioDuration(displayedPosition),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatAudioDuration(active.durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    isLooping = !isLooping
                                    active.player.isLooping = isLooping
                                }
                            ) {
                                Icon(
                                    imageVector = if (isLooping) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                    contentDescription = stringResource(R.string.cd_repeat),
                                    tint = if (isLooping) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }

                            IconButton(
                                onClick = {
                                    val target = (active.player.currentPosition - 10_000).coerceAtLeast(0)
                                    active.player.seekTo(target)
                                    positionMs = target
                                }
                            ) {
                                Icon(
                                    Icons.Default.Replay10,
                                    contentDescription = stringResource(R.string.cd_rewind_10),
                                    modifier = Modifier.size(30.dp)
                                )
                            }

                            FilledIconButton(
                                onClick = {
                                    if (isPlaying) {
                                        active.player.pause()
                                        isPlaying = false
                                    } else {
                                        if (positionMs >= active.durationMs - 200) {
                                            active.player.seekTo(0)
                                            positionMs = 0
                                        }
                                        active.player.start()
                                        applySpeed(active.player, playbackSpeeds[speedIndex])
                                        isPlaying = true
                                    }
                                },
                                modifier = Modifier.size(60.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_pause),
                                    modifier = Modifier.size(32.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    val target = (active.player.currentPosition + 10_000).coerceAtMost(duration)
                                    active.player.seekTo(target)
                                    positionMs = target
                                }
                            ) {
                                Icon(
                                    Icons.Default.Forward10,
                                    contentDescription = stringResource(R.string.cd_forward_10),
                                    modifier = Modifier.size(30.dp)
                                )
                            }

                            TextButton(
                                onClick = {
                                    speedIndex = (speedIndex + 1) % playbackSpeeds.size
                                    applySpeed(active.player, playbackSpeeds[speedIndex])
                                }
                            ) {
                                val speed = playbackSpeeds[speedIndex]
                                val label = if (speed % 1f == 0f) {
                                    "${speed.toInt()}x"
                                } else {
                                    "${speed}x"
                                }
                                Text(text = label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun prepareAudioSession(
    cacheDir: File,
    node: VfsNode,
    vfsManager: VfsManager
): PreparedAudioSession {
    var tempFile: File? = null
    val sourceFile = if (node.uri.scheme == VfsUri.SCHEME_LOCAL && File(node.uri.path).canRead()) {
        File(node.uri.path)
    } else {
        val dir = File(cacheDir, "audio_preview").apply { mkdirs() }
        val ext = node.name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val cached = withContext(Dispatchers.IO) {
            File.createTempFile("audio_", ext, dir)
        }
        vfsManager.openInputStream(node.uri).use { input ->
            FileOutputStream(cached).use { output -> input.copyTo(output) }
        }
        tempFile = cached
        cached
    }

    val info = extractAudioMetadata(sourceFile, node.name)
    val player = MediaPlayer().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        setDataSource(sourceFile.absolutePath)
        prepare()
    }
    return PreparedAudioSession(
        player = player,
        info = info,
        durationMs = player.duration.coerceAtLeast(0),
        tempFile = tempFile
    )
}

private fun extractAudioMetadata(file: File, fallbackTitle: String): AudioTrackInfo {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
        val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            ?.takeIf { it.isNotBlank() }

        val specParts = mutableListOf<String>()
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            ?.substringAfter('/')
            ?.uppercase(Locale.US)
            ?.let { specParts.add(it) }

        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            ?.toIntOrNull()
            ?.takeIf { it > 0 }
            ?.let { specParts.add("${it / 1000} kbps") }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { specParts.add("%.1f kHz".format(Locale.US, it / 1000.0)) }
        }

        val artBytes = retriever.embeddedPicture
        val art = artBytes?.let {
            runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
        }

        AudioTrackInfo(
            title = title,
            artist = artist,
            album = album,
            techSpecs = specParts.takeIf { it.isNotEmpty() }?.joinToString(" · "),
            albumArt = art
        )
    } catch (_: Throwable) {
        AudioTrackInfo(
            title = fallbackTitle,
            artist = null,
            album = null,
            techSpecs = null,
            albumArt = null
        )
    } finally {
        runCatching { retriever.release() }
    }
}

private fun formatAudioDuration(millis: Int): String {
    val totalSec = (millis / 1000).coerceAtLeast(0)
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

object AudioPlayerOpener : ViewerOpener {
    override val id: String = "audio"
    override val labelRes: Int = R.string.viewer_audio
    override val icon = Icons.Default.AudioFile
    override val fileIconTint = Color(0xFF26A69A)
    override val supportedExtensions = setOf(
        "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "amr", "mid", "midi", "aiff", "wma"
    )

    @Composable
    override fun Content(
        node: VfsNode,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        AudioPlayerScreen(
            node = node,
            vfsManager = vfsManager,
            onClose = onClose,
            onMessage = onMessage
        )
    }
}