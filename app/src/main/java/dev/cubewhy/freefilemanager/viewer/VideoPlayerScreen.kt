package dev.cubewhy.freefilemanager.viewer

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.util.Rational
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.performClickHapticFeedback
import dev.cubewhy.freefilemanager.util.performTickHapticFeedback
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import android.graphics.drawable.Icon as AndroidIcon

private const val ACTION_PIP_PLAY_PAUSE = "dev.cubewhy.freefilemanager.viewer.VIDEO_PIP_PLAY_PAUSE"
private const val ACTION_PIP_PREVIOUS = "dev.cubewhy.freefilemanager.viewer.VIDEO_PIP_PREVIOUS"
private const val ACTION_PIP_NEXT = "dev.cubewhy.freefilemanager.viewer.VIDEO_PIP_NEXT"
private const val ACTION_PIP_REWIND = "dev.cubewhy.freefilemanager.viewer.VIDEO_PIP_REWIND"
private const val ACTION_PIP_FORWARD = "dev.cubewhy.freefilemanager.viewer.VIDEO_PIP_FORWARD"

/**
 * Coordinates Picture-in-Picture entry from MainActivity.onUserLeaveHint on Android 8-11.
 */
object VideoPipController {
    @Volatile
    private var pipHandler: ((Activity) -> Unit)? = null

    fun register(handler: (Activity) -> Unit) {
        pipHandler = handler
    }

    fun unregister(handler: (Activity) -> Unit) {
        if (pipHandler === handler) {
            pipHandler = null
        }
    }

    fun onUserLeaveHint(activity: Activity) {
        pipHandler?.invoke(activity)
    }
}

private enum class VideoResizeMode {
    FIT,
    FILL;

    fun next(): VideoResizeMode = if (this == FIT) FILL else FIT
}

private enum class DragGestureMode {
    NONE,
    HORIZONTAL_SEEK,
    VERTICAL_BRIGHTNESS,
    VERTICAL_VOLUME
}

private data class PreparedVideoSession(
    val sourceFile: File,
    val tempFile: File?,
    val player: MediaPlayer,
    val durationMs: Int,
    val videoWidth: Int,
    val videoHeight: Int
)

private data class DoubleTapFeedback(
    val label: String,
    val token: Long = System.nanoTime()
)

private val videoPlaybackSpeeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@Composable
fun VideoPlayerScreen(
    node: VfsNode,
    siblings: List<VfsNode> = emptyList(),
    vfsManager: VfsManager,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findComponentActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val loadFailedText = stringResource(R.string.video_load_failed)
    val playText = stringResource(R.string.video_feedback_play)
    val pauseText = stringResource(R.string.video_feedback_pause)

    val playlist = remember(node.uri, siblings) {
        if (siblings.any { it.uri == node.uri }) siblings else listOf(node)
    }
    var currentIndex by remember(playlist, node.uri) {
        mutableIntStateOf(playlist.indexOfFirst { it.uri == node.uri }.coerceAtLeast(0))
    }
    val currentNode = playlist.getOrElse(currentIndex) { node }
    val hasMultipleVideos = playlist.size > 1

    val supportsPip = remember(context) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    var session by remember { mutableStateOf<PreparedVideoSession?>(null) }
    var surfaceHolder by remember { mutableStateOf<SurfaceHolder?>(null) }

    var isLoading by remember { mutableStateOf(true) }
    var showLoadingIndicator by remember { mutableStateOf(false) }

    LaunchedEffect(isLoading) {
        if (isLoading) {
            delay(120L.milliseconds)
            showLoadingIndicator = true
        } else {
            showLoadingIndicator = false
        }
    }

    var errorMessage by remember { mutableStateOf<String?>(null) }

    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableIntStateOf(0) }
    var durationMs by remember { mutableIntStateOf(0) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var isFirstFrameRendered by remember { mutableStateOf(false) }

    var isSeekingSlider by remember { mutableStateOf(false) }
    var sliderDraft by remember { mutableFloatStateOf(0f) }

    var selectedSpeed by remember { mutableFloatStateOf(1.0f) }
    var isSpeedBoostActive by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    var showControls by remember { mutableStateOf(true) }
    var controlsInteractionToken by remember { mutableLongStateOf(0L) }
    var isLocked by remember { mutableStateOf(false) }
    var isInPipMode by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    activity?.isInPictureInPictureMode == true
        )
    }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // Drag-peek state
    var isDragSeeking by remember { mutableStateOf(false) }
    var dragSeekTargetMs by remember { mutableIntStateOf(0) }
    var dragSeekDeltaMs by remember { mutableIntStateOf(0) }
    var peekBitmap by remember { mutableStateOf<Bitmap?>(null) }

    // Brightness / Volume HUD state
    var brightnessHud by remember { mutableStateOf<Float?>(null) }
    var volumeHud by remember { mutableStateOf<Float?>(null) }
    var doubleTapFeedback by remember { mutableStateOf<DoubleTapFeedback?>(null) }

    fun bumpControlsTimer() {
        controlsInteractionToken++
    }

    fun releaseSession(target: PreparedVideoSession?) {
        if (target == null) return
        try {
            if (target.player.isPlaying) {
                target.player.stop()
            }
            target.player.release()
        } catch (_: Throwable) {}
        target.tempFile?.delete()
    }

    fun applyPlaybackSpeed(player: MediaPlayer, speed: Float) {
        val wasPlaying = player.isPlaying
        try {
            player.playbackParams = player.playbackParams.setSpeed(speed)
            if (!wasPlaying && player.isPlaying) {
                player.pause()
            }
        } catch (_: Throwable) {}
    }

    fun seekToTarget(targetMs: Int) {
        val active = session ?: return
        val clamped = targetMs.coerceIn(0, active.durationMs.coerceAtLeast(0))
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                active.player.seekTo(clamped.toLong(), MediaPlayer.SEEK_CLOSEST)
            } else {
                active.player.seekTo(clamped)
            }
        } catch (_: Throwable) {}
        positionMs = clamped
    }

    fun seekBy(deltaMs: Int) {
        val active = session ?: return
        val current = runCatching { active.player.currentPosition }.getOrDefault(positionMs)
        seekToTarget(current + deltaMs)
    }

    fun startPlayback() {
        val active = session ?: return
        if (positionMs >= active.durationMs - 200 && active.durationMs > 0) {
            seekToTarget(0)
        }
        try { active.player.start() } catch (_: Throwable) {}
        applyPlaybackSpeed(
            active.player,
            if (isSpeedBoostActive) boostSpeedFor(selectedSpeed) else selectedSpeed
        )
        isPlaying = true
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
    }

    fun togglePlayPause() {
        if (isPlaying) pausePlayback() else startPlayback()
    }

    fun createPipAction(
        iconRes: Int,
        title: String,
        action: String,
        requestCode: Int
    ): RemoteAction? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val intent = Intent(action).setPackage(context.packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(
            AndroidIcon.createWithResource(context, iconRes),
            title,
            title,
            pendingIntent
        )
    }

    fun buildPipParams(autoEnter: Boolean): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val builder = PictureInPictureParams.Builder()
        if (videoWidth > 0 && videoHeight > 0) {
            // Android PiP requires aspect ratio strictly between 1/2.39 and 2.39/1
            val ratio = (videoWidth.toFloat() / videoHeight.toFloat()).coerceIn(0.42f, 2.38f)
            builder.setAspectRatio(Rational((ratio * 1000).roundToInt(), 1000))
        }

        val leftAction = if (hasMultipleVideos) {
            createPipAction(
                iconRes = android.R.drawable.ic_media_previous,
                title = "Previous",
                action = ACTION_PIP_PREVIOUS,
                requestCode = 201
            )
        } else {
            createPipAction(
                iconRes = android.R.drawable.ic_media_rew,
                title = "Rewind 10s",
                action = ACTION_PIP_REWIND,
                requestCode = 202
            )
        }

        val playPauseAction = createPipAction(
            iconRes = if (isPlaying) {
                android.R.drawable.ic_media_pause
            } else {
                android.R.drawable.ic_media_play
            },
            title = if (isPlaying) "Pause" else "Play",
            action = ACTION_PIP_PLAY_PAUSE,
            requestCode = 203
        )

        val rightAction = if (hasMultipleVideos) {
            createPipAction(
                iconRes = android.R.drawable.ic_media_next,
                title = "Next",
                action = ACTION_PIP_NEXT,
                requestCode = 204
            )
        } else {
            createPipAction(
                iconRes = android.R.drawable.ic_media_ff,
                title = "Forward 10s",
                action = ACTION_PIP_FORWARD,
                requestCode = 205
            )
        }

        val actions = listOfNotNull(leftAction, playPauseAction, rightAction)
        if (actions.isNotEmpty()) {
            builder.setActions(actions)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    fun enterPip() {
        if (!supportsPip || activity == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = buildPipParams(autoEnter = true) ?: return
            try { activity.enterPictureInPictureMode(params) } catch (_: Throwable) {}
        }
    }

    // Immersive fullscreen & keep screen on while playing
    DisposableEffect(activity) {
        val window = activity?.window
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }

        val pipListener = Consumer<PictureInPictureModeChangedInfo> { info ->
            isInPipMode = info.isInPictureInPictureMode
            if (info.isInPictureInPictureMode) {
                showControls = false
                showSpeedMenu = false
            }
        }
        activity?.addOnPictureInPictureModeChangedListener(pipListener)

        onDispose {
            activity?.removeOnPictureInPictureModeChangedListener(pipListener)
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val lp = window.attributes
                if (lp.screenBrightness >= 0f) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = lp
                }
                val insetsController = WindowCompat.getInsetsController(window, window.decorView)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
            if (activity != null && activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activity != null) {
                try {
                    activity.setPictureInPictureParams(
                        PictureInPictureParams.Builder()
                            .setAutoEnterEnabled(false)
                            .build()
                    )
                } catch (_: Throwable) {}
            }
        }
    }

    // Update Android 12+ auto-enter PiP params and register Android 8-11 userLeaveHint handler
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestEnterPip by rememberUpdatedState(::enterPip)

    val latestTogglePlayPause by rememberUpdatedState(::togglePlayPause)
    val latestSeekBy by rememberUpdatedState(::seekBy)

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    DisposableEffect(supportsPip, context, playlist.size) {
        if (!supportsPip) {
            return@DisposableEffect onDispose {}
        }
        val appContext = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    ACTION_PIP_PLAY_PAUSE -> latestTogglePlayPause()
                    ACTION_PIP_PREVIOUS -> if (playlist.size > 1) {
                        currentIndex = (currentIndex - 1 + playlist.size) % playlist.size
                    }

                    ACTION_PIP_NEXT -> if (playlist.size > 1) {
                        currentIndex = (currentIndex + 1) % playlist.size
                    }

                    ACTION_PIP_REWIND -> latestSeekBy(-10_000)
                    ACTION_PIP_FORWARD -> latestSeekBy(10_000)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_PLAY_PAUSE)
            addAction(ACTION_PIP_PREVIOUS)
            addAction(ACTION_PIP_NEXT)
            addAction(ACTION_PIP_REWIND)
            addAction(ACTION_PIP_FORWARD)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
        } catch (_: Throwable) {}
        onDispose {
            try { appContext.unregisterReceiver(receiver) } catch (_: Throwable) {}
        }
    }

    LaunchedEffect(
        supportsPip,
        isPlaying,
        isInPipMode,
        videoWidth,
        videoHeight,
        hasMultipleVideos,
        activity
    ) {
        if (!supportsPip || activity == null) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPipMode)
        ) {
            val params = buildPipParams(autoEnter = isPlaying)
            if (params != null) {
                try { activity.setPictureInPictureParams(params) } catch (_: Throwable) {}
            }
        }
    }

    DisposableEffect(supportsPip) {
        val handler: (Activity) -> Unit = {
            if (supportsPip && latestIsPlaying && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                latestEnterPip()
            }
        }
        VideoPipController.register(handler)
        onDispose {
            VideoPipController.unregister(handler)
            releaseSession(session)
            session = null
        }
    }

    // Load and prepare current video
    LaunchedEffect(currentNode.uri) {
        releaseSession(session)
        session = null
        isLoading = true
        isFirstFrameRendered = false
        isPlaying = false
        positionMs = 0
        durationMs = 0
        videoWidth = 0
        videoHeight = 0
        errorMessage = null
        isDragSeeking = false
        peekBitmap = null

        val prepared = withContext(Dispatchers.IO) {
            runCatching { prepareVideoSession(context.cacheDir, currentNode, vfsManager) }
        }
        prepared.onSuccess { s ->
            s.player.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoWidth = w
                    videoHeight = h
                }
            }
            s.player.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    isFirstFrameRendered = true
                }
                false
            }
            s.player.setOnCompletionListener {
                isPlaying = false
                positionMs = s.durationMs
                showControls = true
            }
            videoWidth = s.videoWidth
            videoHeight = s.videoHeight
            durationMs = s.durationMs
            surfaceHolder?.let { holder ->
                try { s.player.setDisplay(holder) } catch (_: Throwable) {}
            }
            session = s
            s.player.start()
            applyPlaybackSpeed(s.player, selectedSpeed)
            isPlaying = true
            bumpControlsTimer()

            // Fallback in case a codec does not emit MEDIA_INFO_VIDEO_RENDERING_START
            scope.launch {
                delay(180L.milliseconds)
                if (session === s && !isFirstFrameRendered) {
                    isFirstFrameRendered = true
                }
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            errorMessage = err.message ?: loadFailedText
            onMessage(errorMessage!!)
        }
        isLoading = false
    }

    // Attach surface whenever SurfaceHolder or session changes
    LaunchedEffect(session, surfaceHolder) {
        val active = session ?: return@LaunchedEffect
        val holder = surfaceHolder ?: return@LaunchedEffect
        try { active.player.setDisplay(holder) } catch (_: Throwable) {}
    }

    // Poll playback position
    LaunchedEffect(session, isPlaying, isSeekingSlider, isDragSeeking) {
        val player = session?.player ?: return@LaunchedEffect
        while (isPlaying) {
            if (!isSeekingSlider && !isDragSeeking) {
                try { positionMs = player.currentPosition } catch (_: Throwable) {}
            }
            delay(200L.milliseconds)
        }
    }

    // Auto-hide controls overlay while playing
    LaunchedEffect(
        showControls,
        isPlaying,
        showSpeedMenu,
        isSeekingSlider,
        controlsInteractionToken
    ) {
        if (showControls && isPlaying && !showSpeedMenu && !isSeekingSlider) {
            delay(3500L.milliseconds)
            showControls = false
        }
    }

    // Extract preview frame while drag-peeking (debounced)
    LaunchedEffect(isDragSeeking, dragSeekTargetMs, session?.sourceFile) {
        if (!isDragSeeking) {
            peekBitmap = null
            return@LaunchedEffect
        }
        val file = session?.sourceFile ?: return@LaunchedEffect
        delay(60L.milliseconds)
        val frame = withContext(Dispatchers.IO) {
            extractSeekPreviewFrame(file, dragSeekTargetMs.toLong())
        }
        if (isDragSeeking && frame != null) {
            peekBitmap = frame
        }
    }

    // Auto-clear double-tap feedback badge
    LaunchedEffect(doubleTapFeedback?.token) {
        if (doubleTapFeedback != null) {
            delay(700L.milliseconds)
            doubleTapFeedback = null
        }
    }

    val latestSession by rememberUpdatedState(session)
    val latestIsLocked by rememberUpdatedState(isLocked)
    val latestSelectedSpeed by rememberUpdatedState(selectedSpeed)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestShowControls by rememberUpdatedState(showControls)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it },
        contentAlignment = Alignment.Center
    ) {
        // Video surface
        val surfaceModifier = if (videoWidth > 0 && videoHeight > 0) {
            val aspect = videoWidth.toFloat() / videoHeight.toFloat()
            Modifier
                .fillMaxSize()
                .aspectRatio(aspect, matchHeightConstraintsFirst = false)
        } else {
            Modifier.fillMaxSize()
        }

        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceHolder = holder
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            surfaceHolder = holder
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            if (surfaceHolder === holder) {
                                surfaceHolder = null
                            }
                            try { latestSession?.player?.setDisplay(null) } catch (_: Throwable) {}
                        }
                    })
                }
            },
            modifier = surfaceModifier
        )

        if (isLoading || !isFirstFrameRendered || videoWidth <= 0 || videoHeight <= 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            )
        }

        // Unified gesture layer (disabled in PiP)
        if (!isInPipMode) {
            val density = LocalDensity.current
            val edgeExclusionPx = remember(density) { with(density) { 28.dp.toPx() } }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(containerSize, edgeExclusionPx) {
                        val touchSlop = viewConfiguration.touchSlop
                        var lastTapTime = 0L
                        var pendingSingleTapJob: Job? = null

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startPos = down.position

                            // Ignore touches near screen edges so system back/bar gestures work reliably
                            val isNearEdge = startPos.x < edgeExclusionPx ||
                                    startPos.x > containerSize.width - edgeExclusionPx ||
                                    startPos.y < edgeExclusionPx ||
                                    startPos.y > containerSize.height - edgeExclusionPx
                            if (isNearEdge) return@awaitEachGesture
                            var dragMode = DragGestureMode.NONE
                            var longPressTriggered = false

                            val startPositionMs = latestPositionMs
                            val maxDuration = latestDurationMs.coerceAtLeast(1)
                            val startVolume =
                                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            val maxVolume =
                                audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                    .coerceAtLeast(1)
                            val startBrightness = activity?.window?.attributes?.screenBrightness
                                ?.takeIf { it in 0f..1f } ?: 0.5f

                            val longPressJob = if (!latestIsLocked && latestIsPlaying) {
                                scope.launch {
                                    delay(350L.milliseconds)
                                    val active = latestSession ?: return@launch
                                    if (active.player.isPlaying) {
                                        longPressTriggered = true
                                        isSpeedBoostActive = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        applyPlaybackSpeed(
                                            active.player,
                                            boostSpeedFor(latestSelectedSpeed)
                                        )
                                    }
                                }
                            } else {
                                null
                            }

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change =
                                        event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break

                                    val dx = change.position.x - startPos.x
                                    val dy = change.position.y - startPos.y

                                    if (dragMode == DragGestureMode.NONE &&
                                        !longPressTriggered &&
                                        !latestIsLocked &&
                                        (abs(dx) > touchSlop || abs(dy) > touchSlop)
                                    ) {
                                        longPressJob?.cancel()
                                        dragMode = if (abs(dx) > abs(dy)) {
                                            isDragSeeking = true
                                            DragGestureMode.HORIZONTAL_SEEK
                                        } else if (startPos.x < containerSize.width / 2f) {
                                            DragGestureMode.VERTICAL_BRIGHTNESS
                                        } else {
                                            DragGestureMode.VERTICAL_VOLUME
                                        }
                                    }

                                    when (dragMode) {
                                        DragGestureMode.HORIZONTAL_SEEK -> {
                                            change.consume()
                                            val widthPx =
                                                containerSize.width.toFloat().coerceAtLeast(1f)
                                            // Full screen swipe scrubs up to 90s (or full duration for short clips)
                                            val scrubSpanMs = minOf(maxDuration.toFloat(), 90_000f)
                                            val deltaMs =
                                                ((dx / widthPx) * scrubSpanMs).roundToInt()
                                            val target =
                                                (startPositionMs + deltaMs).coerceIn(0, maxDuration)
                                            if (target / 1000 != dragSeekTargetMs / 1000) {
                                                haptic.performTickHapticFeedback(frequent = true)
                                            }
                                            dragSeekTargetMs = target
                                            dragSeekDeltaMs = target - startPositionMs
                                        }

                                        DragGestureMode.VERTICAL_BRIGHTNESS -> {
                                            change.consume()
                                            val heightPx =
                                                containerSize.height.toFloat().coerceAtLeast(1f)
                                            val delta = -dy / (heightPx * 0.65f)
                                            val newBrightness =
                                                (startBrightness + delta).coerceIn(0.01f, 1f)
                                            activity?.window?.let { win ->
                                                val lp = win.attributes
                                                lp.screenBrightness = newBrightness
                                                win.attributes = lp
                                            }
                                            brightnessHud = newBrightness
                                        }

                                        DragGestureMode.VERTICAL_VOLUME -> {
                                            change.consume()
                                            val heightPx =
                                                containerSize.height.toFloat().coerceAtLeast(1f)
                                            val delta = -dy / (heightPx * 0.65f)
                                            val newFrac =
                                                ((startVolume.toFloat() / maxVolume) + delta)
                                                    .coerceIn(0f, 1f)
                                            val targetVol = (newFrac * maxVolume).roundToInt()
                                            audioManager.setStreamVolume(
                                                AudioManager.STREAM_MUSIC,
                                                targetVol,
                                                0
                                            )
                                            volumeHud = newFrac
                                        }

                                        DragGestureMode.NONE -> Unit
                                    }
                                }
                            } finally {
                                longPressJob?.cancel()

                                if (longPressTriggered) {
                                    isSpeedBoostActive = false
                                    latestSession?.player?.let { player ->
                                        applyPlaybackSpeed(player, latestSelectedSpeed)
                                    }
                                } else if (dragMode == DragGestureMode.HORIZONTAL_SEEK) {
                                    seekToTarget(dragSeekTargetMs)
                                    isDragSeeking = false
                                } else if (dragMode == DragGestureMode.VERTICAL_BRIGHTNESS) {
                                    brightnessHud = null
                                } else if (dragMode == DragGestureMode.VERTICAL_VOLUME) {
                                    volumeHud = null
                                } else {
                                    // Tap handling (single vs double tap)
                                    val now = System.currentTimeMillis()
                                    if (!latestIsLocked && now - lastTapTime <= 260L) {
                                        lastTapTime = 0L
                                        pendingSingleTapJob?.cancel()
                                        val width = containerSize.width.toFloat().coerceAtLeast(1f)
                                        val fracX = startPos.x / width
                                        when {
                                            fracX < 0.30f -> {
                                                seekBy(-10_000)
                                                doubleTapFeedback = DoubleTapFeedback("-10s")
                                            }

                                            fracX > 0.70f -> {
                                                seekBy(10_000)
                                                doubleTapFeedback = DoubleTapFeedback("+10s")
                                            }

                                            else -> {
                                                val willPlay = !latestIsPlaying
                                                togglePlayPause()
                                                doubleTapFeedback = DoubleTapFeedback(
                                                    if (willPlay) playText else pauseText
                                                )
                                            }
                                        }
                                        bumpControlsTimer()
                                    } else {
                                        lastTapTime = now
                                        pendingSingleTapJob?.cancel()
                                        pendingSingleTapJob = scope.launch {
                                            delay(260L.milliseconds)
                                            showControls = !latestShowControls
                                            if (showControls) bumpControlsTimer()
                                        }
                                    }
                                }
                            }
                        }
                    }
            )
        }

        // Loading / Error states
        if (isLoading) {
            if (showLoadingIndicator) {
                CircularProgressIndicator(color = Color.White)
            }
        } else if (errorMessage != null) {
            Text(
                text = errorMessage ?: loadFailedText,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(24.dp)
            )
        }

        // Speed boost indicator pill
        AnimatedVisibility(
            visible = isSpeedBoostActive && !isInPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 18.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.FastForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            R.string.video_speed_boost_badge,
                            formatSpeedLabel(boostSpeedFor(selectedSpeed))
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Drag-peek preview overlay
        AnimatedVisibility(
            visible = isDragSeeking && !isInPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.Black.copy(alpha = 0.78f)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    peekBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(160.dp)
                                .height(90.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Text(
                        text = "${formatVideoDuration(dragSeekTargetMs)} / ${
                            formatVideoDuration(
                                durationMs
                            )
                        }",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    val sign = if (dragSeekDeltaMs >= 0) "+" else "-"
                    Text(
                        text = "$sign${formatVideoDuration(abs(dragSeekDeltaMs))}",
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }

        // Brightness / Volume HUD
        val hudPair = brightnessHud?.let { Icons.Default.Brightness6 to it }
            ?: volumeHud?.let { Icons.AutoMirrored.Filled.VolumeUp to it }
        AnimatedVisibility(
            visible = hudPair != null && !isInPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            hudPair?.let { (icon, fraction) ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Black.copy(alpha = 0.72f)
                ) {
                    Column(
                        modifier = Modifier
                            .width(150.dp)
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.25f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }
                }
            }
        }

        // Double-tap feedback badge
        AnimatedVisibility(
            visible = doubleTapFeedback != null && !isDragSeeking && !isInPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            doubleTapFeedback?.let { fb ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.72f)
                ) {
                    Text(
                        text = fb.label,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // Controls overlay
        AnimatedVisibility(
            visible = showControls && !isInPipMode && !isDragSeeking,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (isLocked) {
                    FilledIconButton(
                        onClick = {
                            haptic.performClickHapticFeedback()
                            isLocked = false
                            bumpControlsTimer()
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                alpha = 0.85f
                            ),
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .displayCutoutPadding()
                            .padding(start = 16.dp, bottom = 16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = stringResource(R.string.cd_video_unlock)
                        )
                    }
                } else {
                    // Top bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                                )
                            )
                            .statusBarsPadding()
                            .displayCutoutPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                haptic.performClickHapticFeedback()
                                onClose()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = Color.White
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentNode.name,
                                color = Color.White,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (hasMultipleVideos) {
                                Text(
                                    text = "${currentIndex + 1} / ${playlist.size}",
                                    color = Color.White.copy(alpha = 0.75f),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                        if (supportsPip) {
                            IconButton(
                                onClick = {
                                    haptic.performClickHapticFeedback()
                                    enterPip()
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PictureInPictureAlt,
                                    contentDescription = stringResource(R.string.cd_video_pip),
                                    tint = Color.White
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                haptic.performClickHapticFeedback()
                                activity?.let { act ->
                                    val isLandscape = containerSize.width > containerSize.height
                                    act.requestedOrientation = if (isLandscape) {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                    } else {
                                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    }
                                }
                                bumpControlsTimer()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.ScreenRotation,
                                contentDescription = stringResource(R.string.cd_video_rotate),
                                tint = Color.White
                            )
                        }
                    }

                    // Bottom bar (seek slider + Material 3 transport controls)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                                )
                            )
                            .navigationBarsPadding()
                            .displayCutoutPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        val safeDuration = durationMs.coerceAtLeast(1)
                        val displayedPosition =
                            if (isSeekingSlider) sliderDraft.toInt() else positionMs

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatVideoDuration(displayedPosition),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall
                            )
                            val safeDurationFloat = safeDuration.toFloat()
                            val sliderState = key(safeDuration) {
                                rememberSliderState(
                                    value = displayedPosition.toFloat().coerceIn(0f, safeDurationFloat),
                                    trackRange = 0f..safeDurationFloat
                                )
                            }
                            LaunchedEffect(displayedPosition, isSeekingSlider, sliderState) {
                                if (!isSeekingSlider && !sliderState.isDragging) {
                                    sliderState.value = displayedPosition.toFloat().coerceIn(0f, safeDurationFloat)
                                }
                            }
                            Slider(
                                state = sliderState,
                                onValueChange = { value ->
                                    val prevSec = displayedPosition / 1000
                                    val nextSec = value.toInt() / 1000
                                    if (!isSeekingSlider) {
                                        haptic.performTickHapticFeedback(frequent = false)
                                    } else if (nextSec != prevSec) {
                                        haptic.performTickHapticFeedback(frequent = true)
                                    }
                                    sliderState.value = value
                                    isSeekingSlider = true
                                    sliderDraft = value
                                },
                                onValueChangeFinished = {
                                    isSeekingSlider = false
                                    seekToTarget(sliderDraft.toInt())
                                    bumpControlsTimer()
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.30f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                            )
                            Text(
                                text = formatVideoDuration(durationMs),
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    haptic.performClickHapticFeedback()
                                    isLocked = true
                                    bumpControlsTimer()
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LockOpen,
                                    contentDescription = stringResource(R.string.cd_video_lock),
                                    tint = Color.White
                                )
                            }

                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(
                                    8.dp,
                                    Alignment.CenterHorizontally
                                ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (hasMultipleVideos) {
                                    IconButton(
                                        onClick = {
                                            haptic.performClickHapticFeedback()
                                            currentIndex =
                                                (currentIndex - 1 + playlist.size) % playlist.size
                                            bumpControlsTimer()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipPrevious,
                                            contentDescription = stringResource(R.string.cd_previous_track),
                                            tint = Color.White
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = {
                                        haptic.performClickHapticFeedback()
                                        seekBy(-10_000)
                                        bumpControlsTimer()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Replay10,
                                        contentDescription = stringResource(R.string.cd_rewind_10),
                                        tint = Color.White
                                    )
                                }

                                FilledIconButton(
                                    onClick = {
                                        haptic.performClickHapticFeedback()
                                        togglePlayPause()
                                        bumpControlsTimer()
                                    },
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) {
                                            Icons.Default.Pause
                                        } else {
                                            Icons.Default.PlayArrow
                                        },
                                        contentDescription = stringResource(R.string.cd_play_pause),
                                        modifier = Modifier.size(28.dp)
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        haptic.performClickHapticFeedback()
                                        seekBy(10_000)
                                        bumpControlsTimer()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Forward10,
                                        contentDescription = stringResource(R.string.cd_forward_10),
                                        tint = Color.White
                                    )
                                }

                                if (hasMultipleVideos) {
                                    IconButton(
                                        onClick = {
                                            haptic.performClickHapticFeedback()
                                            currentIndex = (currentIndex + 1) % playlist.size
                                            bumpControlsTimer()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SkipNext,
                                            contentDescription = stringResource(R.string.cd_next_track),
                                            tint = Color.White
                                        )
                                    }
                                }
                            }

                            Box {
                                TextButton(
                                    onClick = {
                                        haptic.performClickHapticFeedback()
                                        showSpeedMenu = true
                                    }
                                ) {
                                    Text(
                                        text = formatSpeedLabel(selectedSpeed),
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSpeedMenu,
                                    onDismissRequest = {
                                        showSpeedMenu = false
                                        bumpControlsTimer()
                                    }
                                ) {
                                    videoPlaybackSpeeds.forEach { speed ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = formatSpeedLabel(speed),
                                                    fontWeight = if (speed == selectedSpeed) {
                                                        FontWeight.Bold
                                                    } else {
                                                        FontWeight.Normal
                                                    }
                                                )
                                            },
                                            onClick = {
                                                haptic.performClickHapticFeedback()
                                                selectedSpeed = speed
                                                session?.player?.let {
                                                    applyPlaybackSpeed(
                                                        it,
                                                        speed
                                                    )
                                                }
                                                showSpeedMenu = false
                                                bumpControlsTimer()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun boostSpeedFor(currentSpeed: Float): Float = if (currentSpeed >= 2.0f) 3.0f else 2.0f

private fun formatSpeedLabel(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"

private fun formatVideoDuration(millis: Int): String {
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

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

private suspend fun prepareVideoSession(
    cacheDir: File,
    node: VfsNode,
    vfsManager: VfsManager
): PreparedVideoSession {
    var tempFile: File? = null
    val sourceFile = if (node.uri.scheme == VfsUri.SCHEME_LOCAL && File(node.uri.path).canRead()) {
        File(node.uri.path)
    } else {
        val dir = File(cacheDir, "video_preview").apply { mkdirs() }
        val ext = node.name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }
            .orEmpty()
        val cached = withContext(Dispatchers.IO) {
            File.createTempFile("video_", ext, dir)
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
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            setDataSource(sourceFile.absolutePath)
            prepare()
        }
    } catch (t: Throwable) {
        tempFile?.delete()
        throw t
    }

    return PreparedVideoSession(
        sourceFile = sourceFile,
        tempFile = tempFile,
        player = player,
        durationMs = player.duration.coerceAtLeast(0),
        videoWidth = player.videoWidth.coerceAtLeast(0),
        videoHeight = player.videoHeight.coerceAtLeast(0)
    )
}

private fun extractSeekPreviewFrame(file: File, positionMs: Long): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val timeUs = (positionMs * 1000L).coerceAtLeast(0L)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                320,
                180
            )
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    } catch (_: Throwable) {
        null
    } finally {
        try { retriever.release() } catch (_: Throwable) {}
    }
}

object VideoPlayerOpener : ViewerOpener {
    override val id: String = "video"
    override val labelRes: Int = R.string.viewer_video
    override val icon = Icons.Default.VideoFile
    override val fileIconTint = Color(0xFFAB47BC)
    override val supportsThumbnail: Boolean = true
    override val supportedExtensions = setOf(
        "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v", "ts", "flv", "wmv"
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    -1L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    sizePx,
                    sizePx
                )
            } else {
                retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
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
        VideoPlayerScreen(
            node = node,
            siblings = siblings,
            vfsManager = vfsManager,
            onClose = onClose,
            onMessage = onMessage
        )
    }
}