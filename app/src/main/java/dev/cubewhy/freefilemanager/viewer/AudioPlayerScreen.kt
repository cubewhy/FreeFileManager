package dev.cubewhy.freefilemanager.viewer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

private data class AudioTrackInfo(
    val title: String,
    val artist: String?,
    val album: String?,
    val techSpecs: String?,
    val albumArt: Bitmap?,
    val metadataEntries: List<Pair<String, String>>
)

private data class PreparedAudioSession(
    val player: MediaPlayer,
    val info: AudioTrackInfo,
    val durationMs: Int,
    val tempFile: File?
)

private val playbackSpeeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private class AudioNotificationController(
    private val context: Context,
    private val onPlayPause: () -> Unit,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onRewind: () -> Unit,
    private val onForward: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onStop: () -> Unit
) {
    companion object {
        private const val CHANNEL_ID = "freefilemanager_audio_playback"
        private const val CHANNEL_NAME = "Audio Playback"
        private const val NOTIFICATION_ID = 4102

        private const val ACTION_PLAY_PAUSE = "dev.cubewhy.freefilemanager.viewer.AUDIO_PLAY_PAUSE"
        private const val ACTION_REWIND = "dev.cubewhy.freefilemanager.viewer.AUDIO_REWIND"
        private const val ACTION_FORWARD = "dev.cubewhy.freefilemanager.viewer.AUDIO_FORWARD"
        private const val ACTION_STOP = "dev.cubewhy.freefilemanager.viewer.AUDIO_STOP"
    }

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val mediaSession = MediaSession(context, "FreeFileManagerAudioSession").apply {
        setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() = this@AudioNotificationController.onPlay()
                override fun onPause() = this@AudioNotificationController.onPause()
                override fun onRewind() = this@AudioNotificationController.onRewind()
                override fun onFastForward() = this@AudioNotificationController.onForward()
                override fun onSeekTo(pos: Long) = this@AudioNotificationController.onSeekTo(pos)
                override fun onStop() = this@AudioNotificationController.onStop()
            },
            Handler(Looper.getMainLooper())
        )
    }

    private val actionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PLAY_PAUSE -> onPlayPause()
                ACTION_REWIND -> onRewind()
                ACTION_FORWARD -> onForward()
                ACTION_STOP -> onStop()
            }
        }
    }

    private var isReceiverRegistered = false
    private var currentInfo: AudioTrackInfo? = null
    private var currentDurationMs: Int = 0

    init {
        ensureNotificationChannel()
        registerActionReceiver()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Media controls for audio playback"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerActionReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_PLAY_PAUSE)
            addAction(ACTION_REWIND)
            addAction(ACTION_FORWARD)
            addAction(ACTION_STOP)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(actionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(actionReceiver, filter)
            }
            isReceiverRegistered = true
        }
    }

    fun bindTrack(
        info: AudioTrackInfo,
        durationMs: Int,
        isPlaying: Boolean,
        positionMs: Int,
        speed: Float
    ) {
        currentInfo = info
        currentDurationMs = durationMs

        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, info.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, info.artist ?: "Unknown Artist")
            .apply {
                info.album?.let { putString(MediaMetadata.METADATA_KEY_ALBUM, it) }
                if (durationMs > 0) {
                    putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.toLong())
                }
                info.albumArt?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            }
            .build()

        mediaSession.setMetadata(metadata)
        mediaSession.isActive = true
        updatePlaybackState(isPlaying = isPlaying, positionMs = positionMs, speed = speed)
    }

    fun updatePlaybackState(isPlaying: Boolean, positionMs: Int, speed: Float) {
        val info = currentInfo ?: return
        val stateCode = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_REWIND or
                PlaybackState.ACTION_FAST_FORWARD or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP

        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                stateCode,
                positionMs.toLong().coerceAtLeast(0L),
                if (isPlaying) speed else 0f
            )
            .build()

        mediaSession.setPlaybackState(playbackState)
        postNotification(info = info, isPlaying = isPlaying)
    }

    private fun postNotification(info: AudioTrackInfo, isPlaying: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val launchIntent =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val contentIntent = launchIntent?.let {
            PendingIntent.getActivity(context, 100, it, pendingIntentFlags())
        }

        val rewindAction = buildAction(
            iconRes = android.R.drawable.ic_media_rew,
            title = "Rewind 10s",
            action = ACTION_REWIND,
            requestCode = 101
        )
        val playPauseAction = buildAction(
            iconRes = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            title = if (isPlaying) "Pause" else "Play",
            action = ACTION_PLAY_PAUSE,
            requestCode = 102
        )
        val forwardAction = buildAction(
            iconRes = android.R.drawable.ic_media_ff,
            title = "Forward 10s",
            action = ACTION_FORWARD,
            requestCode = 103
        )

        val subtitle = listOfNotNull(
            info.artist ?: "Unknown Artist",
            info.album
        ).joinToString(" · ")

        builder
            .setSmallIcon(if (isPlaying) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
            .setContentTitle(info.title)
            .setContentText(subtitle)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setDeleteIntent(actionPendingIntent(ACTION_STOP, 104))
            .addAction(rewindAction)
            .addAction(playPauseAction)
            .addAction(forwardAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )

        contentIntent?.let { builder.setContentIntent(it) }
        info.albumArt?.let { builder.setLargeIcon(it) }

        runCatching {
            notificationManager.notify(NOTIFICATION_ID, builder.build())
        }
    }

    private fun buildAction(
        iconRes: Int,
        title: String,
        action: String,
        requestCode: Int
    ): Notification.Action {
        val pendingIntent = actionPendingIntent(action, requestCode)
        return Notification.Action.Builder(
            Icon.createWithResource(context, iconRes),
            title,
            pendingIntent
        ).build()
    }

    private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(action).setPackage(context.packageName)
        return PendingIntent.getBroadcast(context, requestCode, intent, pendingIntentFlags())
    }

    private fun pendingIntentFlags(): Int {
        return PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }

    fun release() {
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
        if (isReceiverRegistered) {
            runCatching { context.unregisterReceiver(actionReceiver) }
            isReceiverRegistered = false
        }
        runCatching {
            mediaSession.isActive = false
            mediaSession.release()
        }
        currentInfo = null
    }
}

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
    var showMetadataSheet by remember(node.uri) { mutableStateOf(false) }

    var notificationController by remember(node.uri) {
        mutableStateOf<AudioNotificationController?>(
            null
        )
    }

    fun applySpeed(player: MediaPlayer, speed: Float) {
        val wasPlaying = player.isPlaying
        runCatching {
            player.playbackParams = player.playbackParams.setSpeed(speed)
            if (!wasPlaying && player.isPlaying) {
                player.pause()
            }
        }
    }

    fun startPlayback() {
        val active = session ?: return
        if (positionMs >= active.durationMs - 200 && active.durationMs > 0) {
            runCatching { active.player.seekTo(0) }
            positionMs = 0
        }
        runCatching { active.player.start() }
        applySpeed(active.player, playbackSpeeds[speedIndex])
        isPlaying = true
        notificationController?.updatePlaybackState(
            isPlaying = true,
            positionMs = positionMs,
            speed = playbackSpeeds[speedIndex]
        )
    }

    fun pausePlayback() {
        val active = session ?: return
        runCatching {
            if (active.player.isPlaying) {
                active.player.pause()
            }
            positionMs = active.player.currentPosition
        }
        isPlaying = false
        notificationController?.updatePlaybackState(
            isPlaying = false,
            positionMs = positionMs,
            speed = playbackSpeeds[speedIndex]
        )
    }

    fun togglePlayPause() {
        if (isPlaying) pausePlayback() else startPlayback()
    }

    fun seekToTarget(targetMs: Int) {
        val active = session ?: return
        val clamped = targetMs.coerceIn(0, active.durationMs.coerceAtLeast(0))
        runCatching { active.player.seekTo(clamped) }
        positionMs = clamped
        notificationController?.updatePlaybackState(
            isPlaying = isPlaying,
            positionMs = clamped,
            speed = playbackSpeeds[speedIndex]
        )
    }

    fun seekBy(deltaMs: Int) {
        val active = session ?: return
        val current = runCatching { active.player.currentPosition }.getOrDefault(positionMs)
        seekToTarget(current + deltaMs)
    }

    val latestTogglePlayPause by rememberUpdatedState(::togglePlayPause)
    val latestStartPlayback by rememberUpdatedState(::startPlayback)
    val latestPausePlayback by rememberUpdatedState(::pausePlayback)
    val latestSeekBy by rememberUpdatedState(::seekBy)
    val latestSeekToTarget by rememberUpdatedState(::seekToTarget)
    val latestOnClose by rememberUpdatedState(onClose)

    DisposableEffect(node.uri) {
        val controller = AudioNotificationController(
            context = context.applicationContext,
            onPlayPause = { latestTogglePlayPause() },
            onPlay = { latestStartPlayback() },
            onPause = { latestPausePlayback() },
            onRewind = { latestSeekBy(-10_000) },
            onForward = { latestSeekBy(10_000) },
            onSeekTo = { pos -> latestSeekToTarget(pos.toInt()) },
            onStop = {
                latestPausePlayback()
                latestOnClose()
            }
        )
        notificationController = controller

        onDispose {
            controller.release()
            notificationController = null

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
                    notificationController?.updatePlaybackState(
                        isPlaying = false,
                        positionMs = s.durationMs,
                        speed = playbackSpeeds[speedIndex]
                    )
                }
            }
            s.player.start()
            session = s
            isPlaying = true
            notificationController?.bindTrack(
                info = s.info,
                durationMs = s.durationMs,
                isPlaying = true,
                positionMs = 0,
                speed = playbackSpeeds[speedIndex]
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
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
            delay(200L.milliseconds)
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
                },
                actions = {
                    if (session != null) {
                        IconButton(onClick = { showMetadataSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Audio metadata"
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center
        ) {
            val isCompactWidth = maxWidth < 360.dp
            val isCompactHeight = maxHeight < 520.dp
            val horizontalPadding = if (isCompactWidth) 16.dp else 24.dp
            val verticalPadding = if (isCompactHeight) 12.dp else 16.dp

            // Reserve vertical space for track info, slider, and controls so buttons never compress
            val reservedVerticalSpace = if (isCompactHeight) 250.dp else 290.dp
            val albumArtSize = minOf(
                maxWidth - horizontalPadding * 2,
                maxWidth * 0.62f,
                maxHeight - reservedVerticalSpace
            ).coerceIn(72.dp, 220.dp)

            val artCornerRadius = (albumArtSize * 0.1f).coerceIn(10.dp, 20.dp)
            val fallbackIconSize = (albumArtSize * 0.4f).coerceIn(32.dp, 84.dp)
            val primarySpacer = if (isCompactHeight) 14.dp else 24.dp
            val controlsSpacer = if (isCompactHeight) 10.dp else 16.dp
            val playButtonSize = if (isCompactWidth) 52.dp else 60.dp
            val secondaryButtonSize = if (isCompactWidth) 40.dp else 48.dp
            val skipIconSize = if (isCompactWidth) 26.dp else 30.dp

            when {
                isLoading -> CircularProgressIndicator()
                errorMessage != null || session == null -> {
                    Text(
                        text = errorMessage ?: loadFailedText,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = horizontalPadding)
                    )
                }

                else -> {
                    val active = session!!
                    val duration = active.durationMs.coerceAtLeast(1)
                    val displayedPosition = if (isSeeking) sliderDraft.toInt() else positionMs

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            tonalElevation = 4.dp,
                            shape = RoundedCornerShape(artCornerRadius),
                            modifier = Modifier.size(albumArtSize)
                        ) {
                            if (active.info.albumArt != null) {
                                Image(
                                    bitmap = active.info.albumArt.asImageBitmap(),
                                    contentDescription = active.info.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(artCornerRadius))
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
                                        modifier = Modifier.size(fallbackIconSize)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(primarySpacer))

                        Text(
                            text = active.info.title,
                            style = if (isCompactHeight) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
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
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(primarySpacer))

                        Slider(
                            value = displayedPosition.toFloat().coerceIn(0f, duration.toFloat()),
                            valueRange = 0f..duration.toFloat(),
                            onValueChange = { value ->
                                isSeeking = true
                                sliderDraft = value
                            },
                            onValueChangeFinished = {
                                val target = sliderDraft.toInt().coerceIn(0, duration)
                                isSeeking = false
                                seekToTarget(target)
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

                        Spacer(modifier = Modifier.height(controlsSpacer))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    isLooping = !isLooping
                                    active.player.isLooping = isLooping
                                },
                                modifier = Modifier.requiredSize(secondaryButtonSize)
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
                                onClick = { seekBy(-10_000) },
                                modifier = Modifier.requiredSize(secondaryButtonSize)
                            ) {
                                Icon(
                                    Icons.Default.Replay10,
                                    contentDescription = stringResource(R.string.cd_rewind_10),
                                    modifier = Modifier.size(skipIconSize)
                                )
                            }

                            FilledIconButton(
                                onClick = { togglePlayPause() },
                                modifier = Modifier.requiredSize(playButtonSize)
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_pause),
                                    modifier = Modifier.size(if (isCompactWidth) 28.dp else 32.dp)
                                )
                            }

                            IconButton(
                                onClick = { seekBy(10_000) },
                                modifier = Modifier.requiredSize(secondaryButtonSize)
                            ) {
                                Icon(
                                    Icons.Default.Forward10,
                                    contentDescription = stringResource(R.string.cd_forward_10),
                                    modifier = Modifier.size(skipIconSize)
                                )
                            }

                            TextButton(
                                onClick = {
                                    speedIndex = (speedIndex + 1) % playbackSpeeds.size
                                    val newSpeed = playbackSpeeds[speedIndex]
                                    applySpeed(active.player, newSpeed)
                                    val currentPos = runCatching { active.player.currentPosition }
                                        .getOrDefault(positionMs)
                                    notificationController?.updatePlaybackState(
                                        isPlaying = isPlaying,
                                        positionMs = currentPos,
                                        speed = newSpeed
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                modifier = Modifier.widthIn(min = secondaryButtonSize)
                            ) {
                                val speed = playbackSpeeds[speedIndex]
                                val label = if (speed % 1f == 0f) {
                                    "${speed.toInt()}x"
                                } else {
                                    "${speed}x"
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val activeSession = session
    if (showMetadataSheet && activeSession != null) {
        AudioMetadataBottomSheet(
            info = activeSession.info,
            onMessage = onMessage,
            onDismiss = { showMetadataSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioMetadataBottomSheet(
    info: AudioTrackInfo,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Audio Metadata",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(
                    onClick = {
                        val text = info.metadataEntries.joinToString("\n") { (label, value) ->
                            "$label: $value"
                        }
                        val clipboard =
                            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Audio Metadata", text))
                        onMessage("Copied to clipboard")
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy all metadata"
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SelectionContainer {
                Column(modifier = Modifier.fillMaxWidth()) {
                    info.metadataEntries.forEachIndexed { index, (label, value) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (index < info.metadataEntries.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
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
        val ext = node.name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }
            .orEmpty()
        val cached = withContext(Dispatchers.IO) {
            File.createTempFile("audio_", ext, dir)
        }
        vfsManager.openInputStream(node.uri).use { input ->
            FileOutputStream(cached).use { output -> input.copyTo(output) }
        }
        tempFile = cached
        cached
    }

    val player = try {
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            setDataSource(sourceFile.absolutePath)
            prepare()
        }
    } catch (t: Throwable) {
        tempFile?.delete()
        throw t
    }

    val durationMs = player.duration.coerceAtLeast(0)
    val info = extractAudioMetadata(
        file = sourceFile,
        fileName = node.name,
        durationFallbackMs = durationMs
    )

    return PreparedAudioSession(
        player = player,
        info = info,
        durationMs = durationMs,
        tempFile = tempFile
    )
}

private fun extractAudioMetadata(
    file: File,
    fileName: String,
    durationFallbackMs: Int
): AudioTrackInfo {
    val retriever = MediaMetadataRetriever()
    val fileSizeText = formatFileSize(file.length())

    return try {
        retriever.setDataSource(file.absolutePath)

        fun readMeta(key: Int): String? =
            retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotBlank() }

        val title = readMeta(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: fileName
        val artist = readMeta(MediaMetadataRetriever.METADATA_KEY_ARTIST)
        val album = readMeta(MediaMetadataRetriever.METADATA_KEY_ALBUM)
        val albumArtist = readMeta(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
        val author = readMeta(MediaMetadataRetriever.METADATA_KEY_AUTHOR)
        val composer = readMeta(MediaMetadataRetriever.METADATA_KEY_COMPOSER)
        val genre = readMeta(MediaMetadataRetriever.METADATA_KEY_GENRE)
        val year = readMeta(MediaMetadataRetriever.METADATA_KEY_YEAR)
        val date = readMeta(MediaMetadataRetriever.METADATA_KEY_DATE)
        val trackNumber = readMeta(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
        val discNumber = readMeta(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
        val mimeType = readMeta(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        val durationMs = readMeta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull()
            ?.takeIf { it > 0 } ?: durationFallbackMs
        val bitrate = readMeta(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
            ?.takeIf { it > 0 }

        var sampleRate: Int? = null
        var bitsPerSample: Int? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sampleRate = readMeta(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
                ?.takeIf { it > 0 }
            bitsPerSample =
                readMeta(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()
                    ?.takeIf { it > 0 }
        }

        val specParts = mutableListOf<String>()
        mimeType?.substringAfter('/')?.uppercase(Locale.US)?.let { specParts.add(it) }
        bitrate?.let { specParts.add("${it / 1000} kbps") }
        sampleRate?.let { specParts.add("%.1f kHz".format(Locale.US, it / 1000.0)) }

        val metadataEntries = buildList {
            add("File Name" to fileName)
            add("File Size" to fileSizeText)
            add("Title" to title)
            artist?.let { add("Artist" to it) }
            album?.let { add("Album" to it) }
            albumArtist?.takeIf { it != artist }?.let { add("Album Artist" to it) }
            author?.takeIf { it != artist }?.let { add("Author" to it) }
            composer?.let { add("Composer" to it) }
            genre?.let { add("Genre" to it) }
            (year ?: date)?.let { add("Year / Date" to it) }
            trackNumber?.let { add("Track Number" to it) }
            discNumber?.let { add("Disc Number" to it) }
            if (durationMs > 0) {
                add("Duration" to formatAudioDuration(durationMs))
            }
            mimeType?.let { add("MIME Type" to it) }
            bitrate?.let { add("Bitrate" to "${it / 1000} kbps") }
            sampleRate?.let {
                add(
                    "Sample Rate" to "%.1f kHz (%d Hz)".format(
                        Locale.US,
                        it / 1000.0,
                        it
                    )
                )
            }
            bitsPerSample?.let { add("Bit Depth" to "$it-bit") }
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
            albumArt = art,
            metadataEntries = metadataEntries
        )
    } catch (_: Throwable) {
        AudioTrackInfo(
            title = fileName,
            artist = null,
            album = null,
            techSpecs = null,
            albumArt = null,
            metadataEntries = listOf(
                "File Name" to fileName,
                "File Size" to fileSizeText,
                "Duration" to formatAudioDuration(durationFallbackMs)
            )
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

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024.0
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return String.format(Locale.US, "%.2f %s", value, units[unitIndex])
}

object AudioPlayerOpener : ViewerOpener {
    override val id: String = "audio"
    override val labelRes: Int = R.string.viewer_audio
    override val icon = Icons.Default.AudioFile
    override val fileIconTint = Color(0xFF26A69A)
    override val supportsThumbnail: Boolean = true
    override val supportedExtensions = setOf(
        "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "amr", "mid", "midi", "aiff", "wma"
    )

    override suspend fun loadThumbnail(
        context: Context,
        node: VfsNode,
        vfsManager: VfsManager,
        sizePx: Int
    ): Bitmap? {
        if (sizePx <= 0 || node.uri.scheme != VfsUri.SCHEME_LOCAL) return null
        val file = File(node.uri.path)
        if (!file.isFile || !file.canRead()) return null

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val artBytes = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while ((bounds.outWidth / 2) / sample >= sizePx &&
                (bounds.outHeight / 2) / sample >= sizePx
            ) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample.coerceAtLeast(1)
            }
            BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size, decodeOpts)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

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