package dev.cubewhy.freefilemanager.viewer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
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
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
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
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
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
import androidx.compose.ui.platform.LocalResources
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
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

private enum class AudioPlaybackMode {
    LIST,
    REPEAT_ONE,
    SHUFFLE;

    fun next(): AudioPlaybackMode = when (this) {
        LIST -> REPEAT_ONE
        REPEAT_ONE -> SHUFFLE
        SHUFFLE -> LIST
    }
}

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
    val tempFile: File?,
    val lyrics: ParsedLyrics?
)

private val playbackSpeeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private class AudioNotificationController(
    private val context: Context,
    private val onPlayPause: () -> Unit,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onNext: () -> Unit,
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
        private const val ACTION_PREVIOUS = "dev.cubewhy.freefilemanager.viewer.AUDIO_PREVIOUS"
        private const val ACTION_NEXT = "dev.cubewhy.freefilemanager.viewer.AUDIO_NEXT"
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
                override fun onSkipToPrevious() = this@AudioNotificationController.onPrevious()
                override fun onSkipToNext() = this@AudioNotificationController.onNext()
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
                ACTION_PREVIOUS -> onPrevious()
                ACTION_NEXT -> onNext()
                ACTION_REWIND -> onRewind()
                ACTION_FORWARD -> onForward()
                ACTION_STOP -> onStop()
            }
        }
    }

    private var isReceiverRegistered = false
    private var currentInfo: AudioTrackInfo? = null
    private var currentDurationMs: Int = 0
    private var hasMultipleTracks: Boolean = false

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
            addAction(ACTION_PREVIOUS)
            addAction(ACTION_NEXT)
            addAction(ACTION_REWIND)
            addAction(ACTION_FORWARD)
            addAction(ACTION_STOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(actionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(actionReceiver, filter)
            }
            isReceiverRegistered = true
        } catch (_: Throwable) {}
    }

    fun bindTrack(
        info: AudioTrackInfo,
        durationMs: Int,
        isPlaying: Boolean,
        positionMs: Int,
        speed: Float,
        hasMultipleTracks: Boolean
    ) {
        currentInfo = info
        currentDurationMs = durationMs
        this.hasMultipleTracks = hasMultipleTracks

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
        var actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_REWIND or
                PlaybackState.ACTION_FAST_FORWARD or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
        if (hasMultipleTracks) {
            actions = actions or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SKIP_TO_NEXT
        }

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

        val leftAction = if (hasMultipleTracks) {
            buildAction(
                iconRes = android.R.drawable.ic_media_previous,
                title = "Previous",
                action = ACTION_PREVIOUS,
                requestCode = 105
            )
        } else {
            buildAction(
                iconRes = android.R.drawable.ic_media_rew,
                title = "Rewind 10s",
                action = ACTION_REWIND,
                requestCode = 101
            )
        }
        val playPauseAction = buildAction(
            iconRes = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            title = if (isPlaying) "Pause" else "Play",
            action = ACTION_PLAY_PAUSE,
            requestCode = 102
        )
        val rightAction = if (hasMultipleTracks) {
            buildAction(
                iconRes = android.R.drawable.ic_media_next,
                title = "Next",
                action = ACTION_NEXT,
                requestCode = 106
            )
        } else {
            buildAction(
                iconRes = android.R.drawable.ic_media_ff,
                title = "Forward 10s",
                action = ACTION_FORWARD,
                requestCode = 103
            )
        }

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
            .addAction(leftAction)
            .addAction(playPauseAction)
            .addAction(rightAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )

        contentIntent?.let { builder.setContentIntent(it) }
        info.albumArt?.let { builder.setLargeIcon(it) }

        try {
            notificationManager.notify(NOTIFICATION_ID, builder.build())
        } catch (_: Throwable) {}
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
        try { notificationManager.cancel(NOTIFICATION_ID) } catch (_: Throwable) {}
        if (isReceiverRegistered) {
            try { context.unregisterReceiver(actionReceiver) } catch (_: Throwable) {}
            isReceiverRegistered = false
        }
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (_: Throwable) {}
        currentInfo = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerScreen(
    node: VfsNode,
    siblings: List<VfsNode> = emptyList(),
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val loadFailedText = stringResource(R.string.audio_load_failed)

    val playlist = remember(node.uri, siblings) {
        if (siblings.any { it.uri == node.uri }) siblings else listOf(node)
    }
    var currentIndex by remember(playlist, node.uri) {
        mutableIntStateOf(playlist.indexOfFirst { it.uri == node.uri }.coerceAtLeast(0))
    }
    val currentNode = playlist.getOrElse(currentIndex) { node }
    val hasMultipleTracks = playlist.size > 1

    var playbackMode by remember { mutableStateOf(AudioPlaybackMode.LIST) }
    val shuffleHistory = remember(playlist) { mutableListOf<Int>() }

    var session by remember { mutableStateOf<PreparedAudioSession?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var isPlaying by remember { mutableStateOf(false) }
    var speedIndex by remember { mutableIntStateOf(2) }
    var positionMs by remember { mutableIntStateOf(0) }
    var isSeeking by remember { mutableStateOf(false) }
    var sliderDraft by remember { mutableFloatStateOf(0f) }
    var showMetadataSheet by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }

    var notificationController by remember {
        mutableStateOf<AudioNotificationController?>(null)
    }

    fun releaseSession(target: PreparedAudioSession?) {
        if (target == null) return
        try {
            if (target.player.isPlaying) {
                target.player.stop()
            }
            target.player.release()
        } catch (_: Throwable) {}
        target.tempFile?.delete()
    }

    fun applySpeed(player: MediaPlayer, speed: Float) {
        val wasPlaying = player.isPlaying
        try {
            player.playbackParams = player.playbackParams.setSpeed(speed)
            if (!wasPlaying && player.isPlaying) {
                player.pause()
            }
        } catch (_: Throwable) {}
    }

    fun startPlayback() {
        val active = session ?: return
        if (positionMs >= active.durationMs - 200 && active.durationMs > 0) {
            try { active.player.seekTo(0) } catch (_: Throwable) {}
            positionMs = 0
        }
        try { active.player.start() } catch (_: Throwable) {}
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
        try {
            if (active.player.isPlaying) {
                active.player.pause()
            }
            positionMs = active.player.currentPosition
        } catch (_: Throwable) {}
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
        try { active.player.seekTo(clamped) } catch (_: Throwable) {}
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

    fun pickRandomIndex(exclude: Int): Int {
        if (playlist.size <= 1) return 0
        var next = Random.nextInt(playlist.size - 1)
        if (next >= exclude) next++
        return next
    }

    fun skipToNext() {
        if (!hasMultipleTracks) {
            seekToTarget(0)
            if (!isPlaying) startPlayback()
            return
        }
        val nextIndex = when (playbackMode) {
            AudioPlaybackMode.SHUFFLE -> {
                shuffleHistory.add(currentIndex)
                if (shuffleHistory.size > 50) shuffleHistory.removeAt(0)
                pickRandomIndex(currentIndex)
            }
            AudioPlaybackMode.LIST,
            AudioPlaybackMode.REPEAT_ONE -> (currentIndex + 1) % playlist.size
        }
        currentIndex = nextIndex
    }

    fun skipToPrevious() {
        if (!hasMultipleTracks) {
            seekToTarget(0)
            if (!isPlaying) startPlayback()
            return
        }
        val prevIndex = if (playbackMode == AudioPlaybackMode.SHUFFLE && shuffleHistory.isNotEmpty()) {
            shuffleHistory.removeAt(shuffleHistory.lastIndex)
        } else {
            (currentIndex - 1 + playlist.size) % playlist.size
        }
        currentIndex = prevIndex
    }

    fun handleTrackCompleted(completedSession: PreparedAudioSession) {
        when (playbackMode) {
            AudioPlaybackMode.REPEAT_ONE -> {
                // Fallback in case MediaPlayer.isLooping did not restart playback
                try {
                    completedSession.player.seekTo(0)
                    completedSession.player.start()
                } catch (_: Throwable) {}
                positionMs = 0
                isPlaying = true
            }
            AudioPlaybackMode.SHUFFLE -> {
                if (hasMultipleTracks) {
                    skipToNext()
                } else {
                    isPlaying = false
                    positionMs = completedSession.durationMs
                    notificationController?.updatePlaybackState(
                        isPlaying = false,
                        positionMs = completedSession.durationMs,
                        speed = playbackSpeeds[speedIndex]
                    )
                }
            }
            AudioPlaybackMode.LIST -> {
                if (hasMultipleTracks) {
                    currentIndex = (currentIndex + 1) % playlist.size
                } else {
                    isPlaying = false
                    positionMs = completedSession.durationMs
                    notificationController?.updatePlaybackState(
                        isPlaying = false,
                        positionMs = completedSession.durationMs,
                        speed = playbackSpeeds[speedIndex]
                    )
                }
            }
        }
    }

    val latestTogglePlayPause by rememberUpdatedState(::togglePlayPause)
    val latestStartPlayback by rememberUpdatedState(::startPlayback)
    val latestPausePlayback by rememberUpdatedState(::pausePlayback)
    val latestSkipToPrevious by rememberUpdatedState(::skipToPrevious)
    val latestSkipToNext by rememberUpdatedState(::skipToNext)
    val latestSeekBy by rememberUpdatedState(::seekBy)
    val latestSeekToTarget by rememberUpdatedState(::seekToTarget)
    val latestHandleTrackCompleted by rememberUpdatedState(::handleTrackCompleted)
    val latestOnClose by rememberUpdatedState(onClose)

    DisposableEffect(Unit) {
        val controller = AudioNotificationController(
            context = context.applicationContext,
            onPlayPause = { latestTogglePlayPause() },
            onPlay = { latestStartPlayback() },
            onPause = { latestPausePlayback() },
            onPrevious = { latestSkipToPrevious() },
            onNext = { latestSkipToNext() },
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
            releaseSession(session)
            session = null
        }
    }

    LaunchedEffect(currentNode.uri) {
        releaseSession(session)
        session = null
        isLoading = true
        isPlaying = false
        positionMs = 0
        sliderDraft = 0f
        isSeeking = false
        showMetadataSheet = false
        errorMessage = null

        val prepared = withContext(Dispatchers.IO) {
            runCatching { prepareAudioSession(context.cacheDir, currentNode, vfsManager) }
        }
        prepared.onSuccess { s ->
            s.player.isLooping = (playbackMode == AudioPlaybackMode.REPEAT_ONE)
            s.player.setOnCompletionListener {
                if (!s.player.isLooping) {
                    latestHandleTrackCompleted(s)
                }
            }
            s.player.start()
            applySpeed(s.player, playbackSpeeds[speedIndex])
            session = s
            isPlaying = true
            notificationController?.bindTrack(
                info = s.info,
                durationMs = s.durationMs,
                isPlaying = true,
                positionMs = 0,
                speed = playbackSpeeds[speedIndex],
                hasMultipleTracks = hasMultipleTracks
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
                try { positionMs = player.currentPosition } catch (_: Throwable) {}
            }
            delay(200L.milliseconds)
        }
    }

    val modeLabel = when (playbackMode) {
        AudioPlaybackMode.LIST -> stringResource(R.string.audio_mode_list)
        AudioPlaybackMode.REPEAT_ONE -> stringResource(R.string.audio_mode_repeat_one)
        AudioPlaybackMode.SHUFFLE -> stringResource(R.string.audio_mode_shuffle)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = currentNode.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (hasMultipleTracks) {
                            Text(
                                text = "${currentIndex + 1} / ${playlist.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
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
                        IconButton(onClick = { showLyrics = !showLyrics }) {
                            Icon(
                                imageVector = Icons.Default.Lyrics,
                                contentDescription = stringResource(R.string.cd_lyrics),
                                tint = if (showLyrics) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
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
            val reservedVerticalSpace = if (isCompactHeight) 290.dp else 340.dp
            val albumArtSize = minOf(
                maxWidth - horizontalPadding * 2,
                maxWidth * 0.62f,
                maxHeight - reservedVerticalSpace
            ).coerceIn(72.dp, 220.dp)

            val artCornerRadius = (albumArtSize * 0.1f).coerceIn(10.dp, 20.dp)
            val fallbackIconSize = (albumArtSize * 0.4f).coerceIn(32.dp, 84.dp)
            val primarySpacer = if (isCompactHeight) 12.dp else 22.dp
            val controlsSpacer = if (isCompactHeight) 8.dp else 14.dp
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
                        if (showLyrics) {
                            AudioLyricsPanel(
                                lyrics = active.lyrics,
                                positionMs = displayedPosition.toLong(),
                                onSeekTo = { targetMs -> seekToTarget(targetMs.toInt()) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(albumArtSize)
                            )
                        } else {
                            Surface(
                                tonalElevation = 4.dp,
                                shape = RoundedCornerShape(artCornerRadius),
                                modifier = Modifier
                                    .size(albumArtSize)
                                    .clip(RoundedCornerShape(artCornerRadius))
                                    .clickable { showLyrics = true }
                            ) {
                                if (active.info.albumArt != null) {
                                    Image(
                                        bitmap = active.info.albumArt.asImageBitmap(),
                                        contentDescription = active.info.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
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

                        val durationFloat = duration.toFloat()
                        val sliderState = key(duration) {
                            rememberSliderState(
                                value = displayedPosition.toFloat().coerceIn(0f, durationFloat),
                                trackRange = 0f..durationFloat
                            )
                        }
                        LaunchedEffect(displayedPosition, isSeeking, sliderState) {
                            if (!isSeeking && !sliderState.isDragging) {
                                sliderState.value = displayedPosition.toFloat().coerceIn(0f, durationFloat)
                            }
                        }
                        Slider(
                            state = sliderState,
                            onValueChange = { value ->
                                sliderState.value = value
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

                        // Primary controls: Previous / Play-Pause / Next
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(
                                24.dp,
                                Alignment.CenterHorizontally
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { skipToPrevious() },
                                enabled = hasMultipleTracks,
                                modifier = Modifier.requiredSize(secondaryButtonSize)
                            ) {
                                Icon(
                                    Icons.Default.SkipPrevious,
                                    contentDescription = stringResource(R.string.cd_previous_track),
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
                                onClick = { skipToNext() },
                                enabled = hasMultipleTracks,
                                modifier = Modifier.requiredSize(secondaryButtonSize)
                            ) {
                                Icon(
                                    Icons.Default.SkipNext,
                                    contentDescription = stringResource(R.string.cd_next_track),
                                    modifier = Modifier.size(skipIconSize)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        // Secondary controls: Playback Mode / Rewind 10s / Forward 10s / Speed
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val resources = LocalResources.current

                            IconButton(
                                onClick = {
                                    val nextMode = playbackMode.next()
                                    playbackMode = nextMode
                                    active.player.isLooping = (nextMode == AudioPlaybackMode.REPEAT_ONE)
                                    val msgRes = when (nextMode) {
                                        AudioPlaybackMode.LIST -> R.string.audio_mode_list
                                        AudioPlaybackMode.REPEAT_ONE -> R.string.audio_mode_repeat_one
                                        AudioPlaybackMode.SHUFFLE -> R.string.audio_mode_shuffle
                                    }
                                    onMessage(resources.getString(msgRes))
                                },
                                modifier = Modifier.requiredSize(secondaryButtonSize)
                            ) {
                                Icon(
                                    imageVector = when (playbackMode) {
                                        AudioPlaybackMode.LIST -> Icons.Default.Repeat
                                        AudioPlaybackMode.REPEAT_ONE -> Icons.Default.RepeatOne
                                        AudioPlaybackMode.SHUFFLE -> Icons.Default.Shuffle
                                    },
                                    contentDescription = modeLabel,
                                    tint = if (playbackMode == AudioPlaybackMode.LIST) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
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
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            IconButton(
                                onClick = { seekBy(10_000) },
                                modifier = Modifier.requiredSize(secondaryButtonSize)
                            ) {
                                Icon(
                                    Icons.Default.Forward10,
                                    contentDescription = stringResource(R.string.cd_forward_10),
                                    modifier = Modifier.size(24.dp)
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
            onDismiss = { showMetadataSheet = false }
        )
    }
}

@Composable
private fun AudioLyricsPanel(
    lyrics: ParsedLyrics?,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val activeIndex = remember(lyrics, positionMs) {
        lyrics?.findActiveLineIndex(positionMs) ?: -1
    }

    LaunchedEffect(activeIndex, lyrics) {
        if (lyrics?.isSynced == true && activeIndex >= 0 && !listState.isScrollInProgress) {
            listState.animateScrollToItem(
                index = (activeIndex - 1).coerceAtLeast(0)
            )
        }
    }

    Surface(
        tonalElevation = 2.dp,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        if (lyrics == null || lyrics.isEmpty) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.audio_no_lyrics),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(lyrics.lines) { index, line ->
                    val isActive = lyrics.isSynced && index == activeIndex
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .then(
                                if (lyrics.isSynced) {
                                    Modifier.clickable { onSeekTo(line.timeMs) }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = line.text,
                            style = if (isActive) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center
                        )
                        line.secondaryText?.let { sub ->
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                },
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioMetadataBottomSheet(
    info: AudioTrackInfo,
    onDismiss: () -> Unit
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
            }

            Spacer(modifier = Modifier.height(12.dp))

            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    info.metadataEntries.forEachIndexed { index, (label, value) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            DisableSelection {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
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

    val lyrics = LyricsParser.loadLyrics(
        node = node,
        sourceFile = sourceFile,
        vfsManager = vfsManager
    )

    return PreparedAudioSession(
        player = player,
        info = info,
        durationMs = durationMs,
        tempFile = tempFile,
        lyrics = lyrics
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
        try { retriever.release() } catch (_: Throwable) {}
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
            try { retriever.release() } catch (_: Throwable) {}
        }
    }

    @Composable
    override fun Content(
        node: VfsNode,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        Content(
            node = node,
            siblings = emptyList(),
            vfsManager = vfsManager,
            onClose = onClose,
            onMessage = onMessage
        )
    }

    @Composable
    override fun Content(
        node: VfsNode,
        siblings: List<VfsNode>,
        vfsManager: VfsManager,
        onClose: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        AudioPlayerScreen(
            node = node,
            siblings = siblings,
            vfsManager = vfsManager,
            onClose = onClose,
            onMessage = onMessage
        )
    }
}