package dev.cubewhy.freefilemanager.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import coil3.ImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Scale
import coil3.size.Size
import coil3.svg.SvgDecoder
import com.caverock.androidsvg.SVG
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import dev.cubewhy.freefilemanager.vfs.VfsUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalLocale
import dev.cubewhy.freefilemanager.archive.ArchivePasswordCancelledException
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Size as ComposeSize

private data class ImageMetadata(
    val width: Int,
    val height: Int,
    val mimeType: String?,
    val isSvg: Boolean,
    val isAnimated: Boolean,
    val fileSize: Long,
    val lastModified: Long,
    val dateTaken: String?,
    val camera: String?,
    val lens: String?,
    val exposure: String?,
    val orientationLabel: String?,
    val gps: String?
)

private data class TransparencyAnalysis(
    val hasTransparency: Boolean = false,
    val averageLuminance: Float? = null
)

private data class PreparedImageSource(
    val file: File,
    val tempFile: File?,
    val metadata: ImageMetadata,
    val exifOrientation: Int = ExifInterface.ORIENTATION_NORMAL,
    val svg: SVG? = null,
    val transparency: TransparencyAnalysis = TransparencyAnalysis()
)

@Composable
fun ImageViewerScreen(
    node: VfsNode,
    siblings: List<VfsNode> = emptyList(),
    vfsManager: VfsManager,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val pages = remember(node.uri, siblings) {
        if (siblings.any { it.uri == node.uri }) siblings else listOf(node)
    }
    val initialPage = remember(pages, node.uri) {
        pages.indexOfFirst { it.uri == node.uri }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { pages.size }
    )

    val imageLoader = remember(context) {
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(SvgDecoder.Factory())
            }
            .build()
    }

    val currentNode = pages.getOrElse(pagerState.currentPage) { node }
    val preparedByUri = remember { mutableStateMapOf<VfsUri, PreparedImageSource?>() }
    val currentPrepared = preparedByUri[currentNode.uri]

    var showMetadataSheet by remember { mutableStateOf(false) }
    var activeScale by remember { mutableFloatStateOf(1f) }
    var resetZoomToken by remember { mutableIntStateOf(0) }
    var isDismissDragging by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }

    val dismissYAnim = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 120.dp.toPx() }
    val dismissFlingVelocityPx = with(density) { 750.dp.toPx() }

    LaunchedEffect(pagerState.currentPage) {
        activeScale = 1f
        showMetadataSheet = false
    }

    val dismissProgress = (-dismissYAnim.value / (dismissThresholdPx * 2.2f)).coerceIn(0f, 1f)
    val backdropAlpha = (1f - dismissProgress * 0.9f).coerceIn(0f, 1f)
    val dismissScale = 1f - 0.14f * dismissProgress

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = backdropAlpha))
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(
                            alpha = (1f - dismissProgress * 1.4f).coerceIn(0f, 1f)
                        )
                    ),
                    modifier = Modifier.graphicsLayer {
                        alpha = (1f - dismissProgress * 1.4f).coerceIn(0f, 1f)
                    },
                    title = {
                        Column {
                            Text(
                                text = currentNode.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val meta = currentPrepared?.metadata
                            val indexPrefix = if (pages.size > 1) {
                                "${pagerState.currentPage + 1}/${pages.size}"
                            } else {
                                ""
                            }
                            val dimsText = if (meta != null && meta.width > 0 && meta.height > 0) {
                                val zoomText = if (activeScale > 1.01f) {
                                    " · ${(activeScale * 100).roundToInt()}%"
                                } else {
                                    ""
                                }
                                "${meta.width} × ${meta.height}$zoomText"
                            } else {
                                ""
                            }
                            val subtitle = listOf(indexPrefix, dimsText)
                                .filter { it.isNotEmpty() }
                                .joinToString(" · ")
                            if (subtitle.isNotEmpty()) {
                                Text(
                                    text = subtitle,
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
                        if (activeScale > 1.01f) {
                            IconButton(onClick = { resetZoomToken++ }) {
                                Icon(
                                    Icons.Default.CenterFocusStrong,
                                    contentDescription = stringResource(R.string.cd_reset_zoom)
                                )
                            }
                        }
                        if (currentPrepared != null) {
                            IconButton(onClick = { showMetadataSheet = true }) {
                                Icon(
                                    Icons.Default.Info,
                                    contentDescription = stringResource(R.string.cd_image_info)
                                )
                            }
                        }
                    }
                )
            }
        ) { padding ->
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                pageSpacing = 16.dp,
                userScrollEnabled = pages.size > 1 && activeScale <= 1.02f && !isDismissDragging && !isClosing,
                key = { pages[it].uri.toUriString() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .onSizeChanged { viewportHeightPx = it.height.toFloat() }
            ) { pageIndex ->
                val pageNode = pages[pageIndex]
                val isCurrentPage = pagerState.currentPage == pageIndex
                val isSettledPage = pagerState.settledPage == pageIndex

                ImageViewerPage(
                    node = pageNode,
                    vfsManager = vfsManager,
                    imageLoader = imageLoader,
                    isCurrentPage = isCurrentPage,
                    isSettledPage = isSettledPage,
                    isClosing = isClosing,
                    dismissY = if (isCurrentPage) dismissYAnim.value else 0f,
                    dismissScale = if (isCurrentPage) dismissScale else 1f,
                    resetZoomToken = resetZoomToken,
                    onPreparedChanged = { src ->
                        if (src != null) {
                            preparedByUri[pageNode.uri] = src
                        } else {
                            preparedByUri.remove(pageNode.uri)
                        }
                    },
                    onActiveScaleChanged = { scale ->
                        if (pagerState.currentPage == pageIndex) {
                            activeScale = scale
                        }
                    },
                    onDismissDragStart = {
                        isDismissDragging = true
                        scope.launch { dismissYAnim.stop() }
                    },
                    onDismissDragDelta = { deltaY ->
                        val nextY = (dismissYAnim.value + deltaY).coerceAtMost(0f)
                        scope.launch { dismissYAnim.snapTo(nextY) }
                    },
                    onDismissDragEnd = { velocityY ->
                        isDismissDragging = false
                        val shouldDismiss = dismissYAnim.value < -dismissThresholdPx ||
                                velocityY < -dismissFlingVelocityPx
                        if (shouldDismiss) {
                            isClosing = true
                            scope.launch {
                                val target = -(viewportHeightPx.coerceAtLeast(800f))
                                dismissYAnim.animateTo(
                                    targetValue = target,
                                    initialVelocity = velocityY.coerceAtMost(-400f),
                                    animationSpec = tween(200)
                                )
                                onClose()
                            }
                        } else {
                            scope.launch {
                                dismissYAnim.animateTo(
                                    0f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    )
                                )
                            }
                        }
                    },
                    onDismissDragCancel = {
                        isDismissDragging = false
                        scope.launch { dismissYAnim.snapTo(0f) }
                    },
                    onArchivePasswordCancelled = {
                        if (pagerState.currentPage == pageIndex) {
                            onClose()
                        }
                    }
                )
            }
        }
    }

    if (showMetadataSheet && currentPrepared != null) {
        ImageMetadataBottomSheet(
            node = currentNode,
            metadata = currentPrepared.metadata,
            onDismiss = { showMetadataSheet = false }
        )
    }
}

@Composable
private fun ImageViewerPage(
    node: VfsNode,
    vfsManager: VfsManager,
    imageLoader: ImageLoader,
    isCurrentPage: Boolean,
    isSettledPage: Boolean,
    isClosing: Boolean,
    dismissY: Float,
    dismissScale: Float,
    resetZoomToken: Int,
    onPreparedChanged: (PreparedImageSource?) -> Unit,
    onActiveScaleChanged: (Float) -> Unit,
    onDismissDragStart: () -> Unit,
    onDismissDragDelta: (Float) -> Unit,
    onDismissDragEnd: (Float) -> Unit,
    onDismissDragCancel: () -> Unit,
    onArchivePasswordCancelled: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val decaySpec = rememberSplineBasedDecay<Float>()

    val latestIsClosing by rememberUpdatedState(isClosing)
    val latestOnActiveScaleChanged by rememberUpdatedState(onActiveScaleChanged)

    var prepared by remember(node.uri) { mutableStateOf<PreparedImageSource?>(null) }
    var isLoading by remember(node.uri) { mutableStateOf(true) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val scaleAnim = remember(node.uri) { Animatable(1f) }
    val offsetXAnim = remember(node.uri) { Animatable(0f) }
    val offsetYAnim = remember(node.uri) { Animatable(0f) }

    val regionRenderer = remember(prepared) {
        val src = prepared ?: return@remember null
        if (src.metadata.isAnimated) return@remember null
        ImageRegionRenderer(
            file = src.file,
            displayWidth = src.metadata.width,
            displayHeight = src.metadata.height,
            exifOrientation = src.exifOrientation,
            svg = src.svg
        ).takeIf { it.isSupported }
    }

    var viewportTile by remember(node.uri) { mutableStateOf<RenderedViewportTile?>(null) }

    DisposableEffect(regionRenderer) {
        onDispose {
            viewportTile = null
            regionRenderer?.close()
        }
    }

    LaunchedEffect(
        regionRenderer,
        containerSize,
        scaleAnim.value,
        offsetXAnim.value,
        offsetYAnim.value,
        isCurrentPage
    ) {
        val renderer = regionRenderer ?: return@LaunchedEffect
        val curScale = scaleAnim.value
        if (!isCurrentPage || containerSize.width <= 0 || containerSize.height <= 0) return@LaunchedEffect

        val isSvg = prepared?.metadata?.isSvg == true
        if (!isSvg && curScale <= 1.05f) {
            viewportTile = null
            return@LaunchedEffect
        }

        delay(80L.milliseconds)
        val targetScale = scaleAnim.value
        val targetOffsetX = offsetXAnim.value
        val targetOffsetY = offsetYAnim.value

        val rendered = withContext(Dispatchers.Default) {
            runCatching {
                renderer.renderViewport(
                    containerWidth = containerSize.width,
                    containerHeight = containerSize.height,
                    scale = targetScale,
                    offsetX = targetOffsetX,
                    offsetY = targetOffsetY
                )
            }.getOrNull()
        }

        if (rendered != null) {
            viewportTile = rendered
        }
    }

    LaunchedEffect(node.uri) {
        isLoading = true
        val result = withContext(Dispatchers.IO) {
            runCatching { prepareImageSource(context.cacheDir, node, vfsManager) }
        }
        result.onSuccess {
            prepared = it
            onPreparedChanged(it)
        }.onFailure { err ->
            if (err is ArchivePasswordCancelledException) {
                onArchivePasswordCancelled()
                return@LaunchedEffect
            }
            prepared = null
            onPreparedChanged(null)
        }
        isLoading = false
    }

    DisposableEffect(node.uri) {
        onDispose {
            onPreparedChanged(null)
            prepared?.tempFile?.delete()
        }
    }

    LaunchedEffect(isCurrentPage, scaleAnim.value) {
        if (isCurrentPage) {
            latestOnActiveScaleChanged(scaleAnim.value)
        }
    }

    LaunchedEffect(isSettledPage) {
        if (!isSettledPage && (scaleAnim.value != 1f || offsetXAnim.value != 0f || offsetYAnim.value != 0f)) {
            offsetXAnim.updateBounds(null, null)
            offsetYAnim.updateBounds(null, null)
            scaleAnim.snapTo(1f)
            offsetXAnim.snapTo(0f)
            offsetYAnim.snapTo(0f)
        }
    }

    LaunchedEffect(resetZoomToken) {
        if (resetZoomToken > 0 && isCurrentPage && scaleAnim.value > 1.01f) {
            offsetXAnim.updateBounds(null, null)
            offsetYAnim.updateBounds(null, null)
            val spec = spring<Float>(
                dampingRatio = 0.85f,
                stiffness = Spring.StiffnessMediumLow
            )
            launch { scaleAnim.animateTo(1f, spec) }
            launch { offsetXAnim.animateTo(0f, spec) }
            launch { offsetYAnim.animateTo(0f, spec) }
        }
    }

    val imageRequest = remember(prepared) {
        val src = prepared ?: return@remember null
        val meta = src.metadata
        val targetSize = when {
            meta.isSvg -> Size(2048, 2048)
            meta.isAnimated -> Size.ORIGINAL
            max(meta.width, meta.height) > 4096 -> Size(4096, 4096)
            else -> Size.ORIGINAL
        }
        ImageRequest.Builder(context)
            .data(src.file)
            .size(targetSize)
            .scale(Scale.FIT)
            .crossfade(false)
            .build()
    }

    val painter = imageRequest?.let { req ->
        rememberAsyncImagePainter(model = req, imageLoader = imageLoader)
    }

    fun computeFitSize(): Pair<Float, Float> {
        val cw = containerSize.width.toFloat()
        val ch = containerSize.height.toFloat()
        if (cw <= 0f || ch <= 0f) return 0f to 0f

        val meta = prepared?.metadata
        val intrinsic = painter?.intrinsicSize
        val imgW = when {
            meta != null && meta.width > 0 -> meta.width.toFloat()
            intrinsic != null && intrinsic.width.isFinite() && intrinsic.width > 0f -> intrinsic.width
            else -> cw
        }
        val imgH = when {
            meta != null && meta.height > 0 -> meta.height.toFloat()
            intrinsic != null && intrinsic.height.isFinite() && intrinsic.height > 0f -> intrinsic.height
            else -> ch
        }

        val imgAspect = imgW / imgH
        val containerAspect = cw / ch
        return if (imgAspect > containerAspect) {
            cw to (cw / imgAspect)
        } else {
            (ch * imgAspect) to ch
        }
    }

    fun maxBoundsForScale(targetScale: Float): Pair<Float, Float> {
        val cw = containerSize.width.toFloat()
        val ch = containerSize.height.toFloat()
        if (targetScale <= 1f || cw <= 0f || ch <= 0f) return 0f to 0f

        val fitSize = computeFitSize()
        val maxX = ((fitSize.first * targetScale - cw) / 2f).coerceAtLeast(0f)
        val maxY = ((fitSize.second * targetScale - ch) / 2f).coerceAtLeast(0f)
        return maxX to maxY
    }

    fun applyRubberBand(value: Float, maxBound: Float): Float {
        if (value in -maxBound..maxBound) return value
        val overshoot = if (value > maxBound) value - maxBound else value + maxBound
        val limit = if (value > maxBound) maxBound else -maxBound
        return limit + overshoot * 0.32f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it },
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> CircularProgressIndicator()
            prepared != null && painter != null -> {
                val painterState by painter.state.collectAsState()
                val isDarkTheme = isSystemInDarkTheme()
                val transparency = prepared?.transparency
                val showCheckerboard = transparency?.hasTransparency == true &&
                    painterState is AsyncImagePainter.State.Success
                val useDarkCheckerboard = resolveCheckerboardUseDark(
                    averageLuminance = transparency?.averageLuminance,
                    isDarkTheme = isDarkTheme
                )
                val checkerboardBrush = rememberCheckerboardBrush(
                    firstColor = if (useDarkCheckerboard) Color(0xFF262626) else Color(0xFFFFFFFF),
                    secondColor = if (useDarkCheckerboard) Color(0xFF474747) else Color(0xFFCFCFCF),
                    cellSize = 14.dp,
                    enabled = transparency?.hasTransparency == true
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val brush = checkerboardBrush
                            if (showCheckerboard && brush != null) {
                                val fitSize = computeFitSize()
                                if (fitSize.first > 0f && fitSize.second > 0f) {
                                    val effectiveScale = scaleAnim.value * dismissScale
                                    val drawW = fitSize.first * effectiveScale
                                    val drawH = fitSize.second * effectiveScale
                                    val left = (size.width - drawW) / 2f + offsetXAnim.value
                                    val top = (size.height - drawH) / 2f + offsetYAnim.value + dismissY
                                    val rectLeft = left.coerceIn(0f, size.width)
                                    val rectTop = top.coerceIn(0f, size.height)
                                    val rectRight = (left + drawW).coerceIn(0f, size.width)
                                    val rectBottom = (top + drawH).coerceIn(0f, size.height)
                                    if (rectRight > rectLeft && rectBottom > rectTop) {
                                        drawRect(
                                            brush = brush,
                                            topLeft = Offset(rectLeft, rectTop),
                                            size = ComposeSize(rectRight - rectLeft, rectBottom - rectTop)
                                        )
                                    }
                                }
                            }
                        }
                        .pointerInput(node.uri, containerSize) {
                            detectTapGestures(
                                onDoubleTap = { tapOffset ->
                                    if (latestIsClosing) return@detectTapGestures
                                    scope.launch {
                                        offsetXAnim.stop()
                                        offsetYAnim.stop()
                                        offsetXAnim.updateBounds(null, null)
                                        offsetYAnim.updateBounds(null, null)
                                        val spec = spring<Float>(
                                            dampingRatio = 0.85f,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                        if (scaleAnim.value > 1.05f) {
                                            launch { scaleAnim.animateTo(1f, spec) }
                                            launch { offsetXAnim.animateTo(0f, spec) }
                                            launch { offsetYAnim.animateTo(0f, spec) }
                                        } else {
                                            val targetScale = 2.5f
                                            val center = Offset(
                                                containerSize.width / 2f,
                                                containerSize.height / 2f
                                            )
                                            val desired = (center - tapOffset) * (targetScale - 1f)
                                            val [maxX, maxY] = maxBoundsForScale(targetScale)
                                            launch { scaleAnim.animateTo(targetScale, spec) }
                                            launch {
                                                offsetXAnim.animateTo(
                                                    desired.x.coerceIn(-maxX, maxX),
                                                    spec
                                                )
                                            }
                                            launch {
                                                offsetYAnim.animateTo(
                                                    desired.y.coerceIn(-maxY, maxY),
                                                    spec
                                                )
                                            }
                                        }
                                    }
                                }
                            )
                        }
                        .pointerInput(node.uri, containerSize) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                if (latestIsClosing) return@awaitEachGesture

                                scope.launch {
                                    scaleAnim.stop()
                                    offsetXAnim.stop()
                                    offsetYAnim.stop()
                                }
                                offsetXAnim.updateBounds(null, null)
                                offsetYAnim.updateBounds(null, null)

                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(firstDown.uptimeMillis, firstDown.position)

                                var gestureStarted = false
                                var isDismissSwipe = false
                                var hadMultiTouch = false
                                var totalDrag = Offset.Zero
                                var accumulatedZoom = 1f

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val pressedChanges = event.changes.filter { it.pressed }
                                    if (pressedChanges.isEmpty()) break

                                    if (!gestureStarted && pressedChanges.any { it.isConsumed }) {
                                        break
                                    }

                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val pointerCount = pressedChanges.size

                                    if (pointerCount > 1) {
                                        hadMultiTouch = true
                                        if (isDismissSwipe) {
                                            isDismissSwipe = false
                                            onDismissDragCancel()
                                        }
                                    } else {
                                        val single = pressedChanges.first()
                                        velocityTracker.addPosition(single.uptimeMillis, single.position)
                                    }

                                    if (!gestureStarted) {
                                        totalDrag += panChange
                                        accumulatedZoom *= zoomChange
                                        val zoomDelta = abs(1f - accumulatedZoom)
                                        if (pointerCount > 1 || zoomDelta > 0.03f) {
                                            gestureStarted = true
                                        } else if (totalDrag.getDistance() > touchSlop) {
                                            if (scaleAnim.value <= 1.02f) {
                                                if (totalDrag.y < -touchSlop && abs(totalDrag.y) > abs(totalDrag.x) * 1.15f) {
                                                    gestureStarted = true
                                                    isDismissSwipe = true
                                                    onDismissDragStart()
                                                }
                                            } else {
                                                gestureStarted = true
                                            }
                                        }
                                    }

                                    if (gestureStarted) {
                                        pressedChanges.forEach { it.consume() }

                                        if (isDismissSwipe) {
                                            onDismissDragDelta(panChange.y)
                                        } else {
                                            val oldScale = scaleAnim.value
                                            val newScale = (oldScale * zoomChange).coerceIn(0.75f, 10f)
                                            val center = Offset(
                                                containerSize.width / 2f,
                                                containerSize.height / 2f
                                            )
                                            val scaleRatio = if (oldScale > 0f) newScale / oldScale else 1f
                                            val currentOffset = Offset(offsetXAnim.value, offsetYAnim.value)
                                            val centroidShift = if (pointerCount > 1 && centroid != Offset.Unspecified) {
                                                (centroid - center - currentOffset) * (1f - scaleRatio)
                                            } else {
                                                Offset.Zero
                                            }
                                            val rawNext = currentOffset + panChange + centroidShift
                                            val [maxX, maxY] = maxBoundsForScale(newScale.coerceAtLeast(1f))
                                            val dampedX = applyRubberBand(rawNext.x, maxX)
                                            val dampedY = applyRubberBand(rawNext.y, maxY)

                                            scope.launch {
                                                scaleAnim.snapTo(newScale)
                                                offsetXAnim.snapTo(dampedX)
                                                offsetYAnim.snapTo(dampedY)
                                            }
                                        }
                                    }
                                }

                                if (!gestureStarted) return@awaitEachGesture

                                if (isDismissSwipe) {
                                    val vel = velocityTracker.calculateVelocity()
                                    onDismissDragEnd(vel.y)
                                } else {
                                    val clampedScale = scaleAnim.value.coerceIn(1f, 8f)
                                    val [maxX, maxY] = maxBoundsForScale(clampedScale)
                                    val bounceSpring = spring<Float>(
                                        dampingRatio = 0.82f,
                                        stiffness = Spring.StiffnessMediumLow
                                    )

                                    if (clampedScale != scaleAnim.value) {
                                        scope.launch { scaleAnim.animateTo(clampedScale, bounceSpring) }
                                    }

                                    if (clampedScale <= 1.01f) {
                                        scope.launch {
                                            launch { offsetXAnim.animateTo(0f, bounceSpring) }
                                            launch { offsetYAnim.animateTo(0f, bounceSpring) }
                                        }
                                    } else if (hadMultiTouch) {
                                        scope.launch {
                                            launch {
                                                offsetXAnim.animateTo(
                                                    offsetXAnim.value.coerceIn(-maxX, maxX),
                                                    bounceSpring
                                                )
                                            }
                                            launch {
                                                offsetYAnim.animateTo(
                                                    offsetYAnim.value.coerceIn(-maxY, maxY),
                                                    bounceSpring
                                                )
                                            }
                                        }
                                    } else {
                                        val vel = velocityTracker.calculateVelocity()
                                        scope.launch {
                                            launch {
                                                if (offsetXAnim.value < -maxX || offsetXAnim.value > maxX) {
                                                    offsetXAnim.animateTo(
                                                        offsetXAnim.value.coerceIn(-maxX, maxX),
                                                        bounceSpring
                                                    )
                                                } else if (maxX > 0f && abs(vel.x) > 50f) {
                                                    offsetXAnim.updateBounds(-maxX, maxX)
                                                    offsetXAnim.animateDecay(vel.x, decaySpec)
                                                    offsetXAnim.updateBounds(null, null)
                                                }
                                            }
                                            launch {
                                                if (offsetYAnim.value < -maxY || offsetYAnim.value > maxY) {
                                                    offsetYAnim.animateTo(
                                                        offsetYAnim.value.coerceIn(-maxY, maxY),
                                                        bounceSpring
                                                    )
                                                } else if (maxY > 0f && abs(vel.y) > 50f) {
                                                    offsetYAnim.updateBounds(-maxY, maxY)
                                                    offsetYAnim.animateDecay(vel.y, decaySpec)
                                                    offsetYAnim.updateBounds(null, null)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(node.uri, containerSize) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Scroll) {
                                        val deltaY = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                        if (deltaY != 0f) {
                                            val factor = if (deltaY < 0f) 1.15f else (1f / 1.15f)
                                            val newScale = (scaleAnim.value * factor).coerceIn(1f, 8f)
                                            val [maxX, maxY] = maxBoundsForScale(newScale)
                                            scope.launch {
                                                offsetXAnim.updateBounds(null, null)
                                                offsetYAnim.updateBounds(null, null)
                                                scaleAnim.snapTo(newScale)
                                                offsetXAnim.snapTo(offsetXAnim.value.coerceIn(-maxX, maxX))
                                                offsetYAnim.snapTo(offsetYAnim.value.coerceIn(-maxY, maxY))
                                            }
                                        }
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val tile = viewportTile
                    val isTileExact: () -> Boolean = {
                        tile != null &&
                            tile.scale > 0f &&
                            abs(scaleAnim.value - tile.scale) < 0.01f &&
                            abs(offsetXAnim.value - tile.offsetX) < 1f &&
                            abs(offsetYAnim.value - tile.offsetY) < 1f
                    }

                    Image(
                        painter = painter,
                        contentDescription = node.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = if (isTileExact()) 0f else 1f
                                val effectiveScale = scaleAnim.value * dismissScale
                                scaleX = effectiveScale
                                scaleY = effectiveScale
                                translationX = offsetXAnim.value
                                translationY = offsetYAnim.value + dismissY
                            }
                    )

                    if (tile != null && tile.scale > 0f) {
                        Image(
                            bitmap = tile.bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.None,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = if (isTileExact()) 1f else 0f
                                    val relScale = (scaleAnim.value / tile.scale) * dismissScale
                                    scaleX = relScale
                                    scaleY = relScale
                                    translationX = offsetXAnim.value - tile.offsetX * relScale
                                    translationY = offsetYAnim.value - tile.offsetY * relScale + dismissY
                                }
                        )
                    }

                    if (painterState is AsyncImagePainter.State.Loading) {
                        CircularProgressIndicator()
                    } else if (painterState is AsyncImagePainter.State.Error) {
                        Text(text = stringResource(R.string.msg_image_decode_failed))
                    }
                }
            }
            else -> Text(text = stringResource(R.string.msg_image_decode_failed))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageMetadataBottomSheet(
    node: VfsNode,
    metadata: ImageMetadata,
    onDismiss: () -> Unit
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text(
                text = stringResource(R.string.image_meta_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = node.uri.displayPath(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

            if (metadata.width > 0 && metadata.height > 0) {
                val mp = (metadata.width.toLong() * metadata.height.toLong()) / 1_000_000.0
                val dimText = if (!metadata.isSvg && mp >= 0.1) {
                    "${metadata.width} × ${metadata.height} (%.2f MP)".format(Locale.US, mp)
                } else {
                    "${metadata.width} × ${metadata.height}"
                }
                ImageMetaRow(stringResource(R.string.image_meta_dimensions), dimText)
            }
            metadata.mimeType?.let { mime ->
                val label = if (metadata.isAnimated) "$mime (Animated)" else mime
                ImageMetaRow(stringResource(R.string.image_meta_format), label)
            }
            if (metadata.fileSize > 0L) {
                ImageMetaRow(
                    stringResource(R.string.meta_size),
                    "${ByteSizeFormatter.format(metadata.fileSize)} (${metadata.fileSize} B)"
                )
            }
            if (metadata.lastModified > 0L) {
                val dateText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", LocalLocale.current.platformLocale)
                    .format(Date(metadata.lastModified))
                ImageMetaRow(stringResource(R.string.meta_modified), dateText)
            }
            metadata.dateTaken?.let {
                ImageMetaRow(stringResource(R.string.image_meta_date_taken), it)
            }
            metadata.camera?.let {
                ImageMetaRow(stringResource(R.string.image_meta_camera), it)
            }
            metadata.lens?.let {
                ImageMetaRow(stringResource(R.string.image_meta_lens), it)
            }
            metadata.exposure?.let {
                ImageMetaRow(stringResource(R.string.image_meta_exposure), it, monospace = true)
            }
            metadata.orientationLabel?.let {
                ImageMetaRow(stringResource(R.string.image_meta_orientation), it)
            }
            metadata.gps?.let {
                ImageMetaRow(stringResource(R.string.image_meta_gps), it, monospace = true)
            }
        }
    }
}

@Composable
private fun ImageMetaRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

private const val ANALYSIS_SAMPLE_TARGET_PX = 96

private fun resolveCheckerboardUseDark(
    averageLuminance: Float?,
    isDarkTheme: Boolean
): Boolean = when {
    averageLuminance == null -> isDarkTheme
    averageLuminance >= 0.6f -> true
    averageLuminance <= 0.4f -> false
    else -> isDarkTheme
}

@Composable
private fun rememberCheckerboardBrush(
    firstColor: Color,
    secondColor: Color,
    cellSize: Dp = 14.dp,
    enabled: Boolean = true
): ShaderBrush? {
    if (!enabled) return null
    val density = LocalDensity.current
    val cellPx = with(density) { cellSize.roundToPx().coerceAtLeast(1) }
    return remember(firstColor, secondColor, cellPx) {
        val tileSize = cellPx * 2
        val bitmap = createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply {
            style = Paint.Style.FILL
            isAntiAlias = false
        }
        paint.color = firstColor.toArgb()
        canvas.drawRect(0f, 0f, tileSize.toFloat(), tileSize.toFloat(), paint)
        paint.color = secondColor.toArgb()
        canvas.drawRect(cellPx.toFloat(), 0f, tileSize.toFloat(), cellPx.toFloat(), paint)
        canvas.drawRect(0f, cellPx.toFloat(), cellPx.toFloat(), tileSize.toFloat(), paint)
        ShaderBrush(
            ImageShader(
                image = bitmap.asImageBitmap(),
                tileModeX = TileMode.Repeated,
                tileModeY = TileMode.Repeated
            )
        )
    }
}

private fun analyzeRasterTransparency(
    file: File,
    mimeType: String?,
    outWidth: Int,
    outHeight: Int
): TransparencyAnalysis {
    val mime = mimeType?.lowercase(Locale.US).orEmpty()
    if (mime == "image/jpeg" || mime == "image/jpg" || outWidth <= 0 || outHeight <= 0) {
        return TransparencyAnalysis(hasTransparency = false, averageLuminance = null)
    }
    return runCatching {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(outWidth, outHeight, ANALYSIS_SAMPLE_TARGET_PX)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sampled = BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: return@runCatching TransparencyAnalysis(hasTransparency = false, averageLuminance = null)
        try {
            analyzeBitmapPixels(sampled)
        } finally {
            sampled.recycle()
        }
    }.getOrDefault(TransparencyAnalysis(hasTransparency = false, averageLuminance = null))
}

private fun analyzeSvgTransparency(
    svg: SVG?,
    docWidth: Int,
    docHeight: Int
): TransparencyAnalysis {
    if (svg == null || docWidth <= 0 || docHeight <= 0) {
        return TransparencyAnalysis(hasTransparency = true, averageLuminance = null)
    }
    return runCatching {
        val maxSide = ANALYSIS_SAMPLE_TARGET_PX.toFloat()
        val scale = min(maxSide / docWidth.toFloat(), maxSide / docHeight.toFloat())
        val renderW = (docWidth * scale).roundToInt().coerceAtLeast(1)
        val renderH = (docHeight * scale).roundToInt().coerceAtLeast(1)
        val prevWidth = svg.documentWidth
        val prevHeight = svg.documentHeight
        val bitmap = createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            svg.setDocumentWidth(renderW.toFloat())
            svg.setDocumentHeight(renderH.toFloat())
            svg.renderToCanvas(canvas)
            analyzeBitmapPixels(bitmap)
        } finally {
            bitmap.recycle()
            if (prevWidth > 0f) svg.setDocumentWidth(prevWidth)
            if (prevHeight > 0f) svg.setDocumentHeight(prevHeight)
        }
    }.getOrElse {
        TransparencyAnalysis(hasTransparency = true, averageLuminance = null)
    }
}

private fun analyzeBitmapPixels(bitmap: Bitmap): TransparencyAnalysis {
    if (!bitmap.hasAlpha()) {
        return TransparencyAnalysis(hasTransparency = false, averageLuminance = null)
    }
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    var hasTransparency = false
    var weightedLumSum = 0.0
    var weightSum = 0.0
    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 250) {
            hasTransparency = true
        }
        if (alpha > 16) {
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            val weight = alpha / 255.0
            weightedLumSum += lum * weight
            weightSum += weight
        }
    }
    val avgLuminance = if (hasTransparency && weightSum > 0.0) {
        (weightedLumSum / weightSum).toFloat()
    } else {
        null
    }
    return TransparencyAnalysis(
        hasTransparency = hasTransparency,
        averageLuminance = avgLuminance
    )
}

private suspend fun prepareImageSource(
    cacheDir: File,
    node: VfsNode,
    vfsManager: VfsManager
): PreparedImageSource {
    val statNode = runCatching { vfsManager.stat(node.uri) }.getOrNull() ?: node
    var tempFile: File? = null
    val sourceFile = if (node.uri.scheme == VfsUri.SCHEME_LOCAL && File(node.uri.path).canRead()) {
        File(node.uri.path)
    } else {
        val dir = File(cacheDir, "image_preview").apply { mkdirs() }
        val ext = node.name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val cached = withContext(Dispatchers.IO) {
            File.createTempFile("img_", ext, dir)
        }
        vfsManager.openInputStream(node.uri).use { input ->
            FileOutputStream(cached).use { output -> input.copyTo(output) }
        }
        tempFile = cached
        cached
    }

    val isSvg = node.name.lowercase(Locale.US).endsWith(".svg")
    var parsedSvg: SVG? = null
    var exifOrientation = ExifInterface.ORIENTATION_NORMAL
    var transparency = TransparencyAnalysis()

    val metadata = if (isSvg) {
        parsedSvg = runCatching {
            FileInputStream(sourceFile).use { SVG.getFromInputStream(it) }
        }.getOrNull()
        val [w, h] = extractSvgDimensions(parsedSvg)
        transparency = analyzeSvgTransparency(parsedSvg, w, h)
        ImageMetadata(
            width = w,
            height = h,
            mimeType = "image/svg+xml",
            isSvg = true,
            isAnimated = false,
            fileSize = statNode.size.takeIf { it > 0L } ?: sourceFile.length(),
            lastModified = statNode.lastModified.takeIf { it > 0L } ?: sourceFile.lastModified(),
            dateTaken = null,
            camera = null,
            lens = null,
            exposure = null,
            orientationLabel = null,
            gps = null
        )
    } else {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, boundsOpts)
        val exif = runCatching { ExifInterface(sourceFile) }.getOrNull()
        exifOrientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        ) ?: ExifInterface.ORIENTATION_NORMAL
        val rotatedDims = exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE
        val w = if (rotatedDims) boundsOpts.outHeight else boundsOpts.outWidth
        val h = if (rotatedDims) boundsOpts.outWidth else boundsOpts.outHeight
        val mime = boundsOpts.outMimeType
        val animated = detectAnimatedImage(sourceFile, mime)
        transparency = analyzeRasterTransparency(
            file = sourceFile,
            mimeType = mime,
            outWidth = boundsOpts.outWidth,
            outHeight = boundsOpts.outHeight
        )

        ImageMetadata(
            width = w.coerceAtLeast(0),
            height = h.coerceAtLeast(0),
            mimeType = mime,
            isSvg = false,
            isAnimated = animated,
            fileSize = statNode.size.takeIf { it > 0L } ?: sourceFile.length(),
            lastModified = statNode.lastModified.takeIf { it > 0L } ?: sourceFile.lastModified(),
            dateTaken = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif?.getAttribute(ExifInterface.TAG_DATETIME),
            camera = formatCamera(exif),
            lens = exif?.getAttribute(ExifInterface.TAG_LENS_MODEL)?.takeIf { it.isNotBlank() },
            exposure = formatExposure(exif),
            orientationLabel = formatOrientation(exifOrientation),
            gps = exif?.latLong?.let { "%.6f, %.6f".format(Locale.US, it[0], it[1]) }
        )
    }

    return PreparedImageSource(
        file = sourceFile,
        tempFile = tempFile,
        metadata = metadata,
        exifOrientation = exifOrientation,
        svg = parsedSvg,
        transparency = transparency
    )
}

private fun extractSvgDimensions(svg: SVG?): Pair<Int, Int> {
    if (svg == null) return 0 to 0
    val vb = svg.documentViewBox
    if (vb != null && vb.width() > 0f && vb.height() > 0f) {
        return vb.width().roundToInt() to vb.height().roundToInt()
    }
    val w = svg.documentWidth
    val h = svg.documentHeight
    if (w > 0f && h > 0f) {
        svg.setDocumentViewBox(0f, 0f, w, h)
        return w.roundToInt() to h.roundToInt()
    }
    return 1024 to 1024
}

private fun detectAnimatedImage(file: File, mimeType: String?): Boolean {
    val mime = mimeType?.lowercase(Locale.US).orEmpty()
    val name = file.name.lowercase(Locale.US)
    if (mime == "image/gif" || name.endsWith(".gif")) {
        return runCatching {
            val buf = ByteArray(64 * 1024)
            val read = FileInputStream(file).use { it.read(buf) }
            var gceCount = 0
            for (i in 0 until read - 1) {
                if (buf[i] == 0x21.toByte() && buf[i + 1] == 0xF9.toByte()) {
                    gceCount++
                    if (gceCount >= 2) return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }
    if (mime == "image/webp" || name.endsWith(".webp")) {
        return runCatching {
            val buf = ByteArray(4096)
            val read = FileInputStream(file).use { it.read(buf) }
            if (read >= 21 &&
                buf[0] == 'R'.code.toByte() && buf[1] == 'I'.code.toByte() &&
                buf[8] == 'W'.code.toByte() && buf[9] == 'E'.code.toByte()
            ) {
                if (buf[12] == 'V'.code.toByte() && buf[13] == 'P'.code.toByte() &&
                    buf[14] == '8'.code.toByte() && buf[15] == 'X'.code.toByte()
                ) {
                    if ((buf[20].toInt() and 0x02) != 0) return@runCatching true
                }
                for (i in 12 until read - 4) {
                    if (buf[i] == 'A'.code.toByte() &&
                        buf[i + 1] == 'N'.code.toByte() &&
                        buf[i + 2] == 'I'.code.toByte() &&
                        buf[i + 3] == 'M'.code.toByte()
                    ) {
                        return@runCatching true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }
    return false
}

private fun formatCamera(exif: ExifInterface?): String? {
    if (exif == null) return null
    val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
    val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
    if (make.isEmpty() && model.isEmpty()) return null
    return when {
        model.startsWith(make, ignoreCase = true) -> model
        make.isEmpty() -> model
        model.isEmpty() -> make
        else -> "$make $model"
    }
}

private fun formatExposure(exif: ExifInterface?): String? {
    if (exif == null) return null
    val parts = mutableListOf<String>()

    exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
        .takeIf { it > 0.0 }
        ?.let { parts.add("%.1fmm".format(Locale.US, it)) }

    exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)
        .takeIf { it > 0.0 }
        ?.let { parts.add("f/%.1f".format(Locale.US, it)) }

    exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)
        .takeIf { it > 0.0 }
        ?.let { sec ->
            val formatted = if (sec < 1.0) {
                "1/${(1.0 / sec).roundToInt()}s"
            } else {
                "%.1fs".format(Locale.US, sec)
            }
            parts.add(formatted)
        }

    exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
        ?.takeIf { it.isNotBlank() }
        ?.let { parts.add("ISO $it") }

    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun formatOrientation(orientation: Int): String? = when (orientation) {
    ExifInterface.ORIENTATION_NORMAL -> "Normal (0°)"
    ExifInterface.ORIENTATION_ROTATE_90 -> "Rotated 90°"
    ExifInterface.ORIENTATION_ROTATE_180 -> "Rotated 180°"
    ExifInterface.ORIENTATION_ROTATE_270 -> "Rotated 270°"
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> "Flipped Horizontal"
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> "Flipped Vertical"
    ExifInterface.ORIENTATION_TRANSPOSE -> "Transposed"
    ExifInterface.ORIENTATION_TRANSVERSE -> "Transversed"
    else -> null
}

object ImageViewerOpener : ViewerOpener {
    private const val MAX_STREAM_THUMBNAIL_BYTES = 16L * 1024L * 1024L

    override val id: String = "image"
    override val labelRes: Int = R.string.viewer_image
    override val icon = Icons.Default.Image
    override val transparentContainer: Boolean = true
    override val supportsThumbnail: Boolean = true
    override val supportedExtensions = setOf(
        "png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "svg"
    )

    override suspend fun loadThumbnail(
        context: Context,
        node: VfsNode,
        vfsManager: VfsManager,
        sizePx: Int
    ): Bitmap? {
        if (sizePx <= 0) return null
        val isSvg = node.name.lowercase(Locale.US).endsWith(".svg")

        if (node.uri.scheme == VfsUri.SCHEME_LOCAL) {
            val file = File(node.uri.path)
            if (file.isFile && file.canRead()) {
                return if (isSvg) {
                    decodeSvgThumbnailFromFile(file, sizePx)
                } else {
                    decodeRasterThumbnailFromFile(file, sizePx)
                }
            }
        }

        // Avoid expensive downloads or extraction prompts for remote/archive entries.
        if (node.uri.scheme != VfsUri.SCHEME_LOCAL && node.uri.scheme != VfsUri.SCHEME_SAF) {
            return null
        }
        if (node.size > MAX_STREAM_THUMBNAIL_BYTES) return null

        val bytes = vfsManager.openInputStream(node.uri).use { input ->
            readBoundedBytes(input, MAX_STREAM_THUMBNAIL_BYTES.toInt())
        } ?: return null

        return if (isSvg) {
            decodeSvgThumbnailFromBytes(bytes, sizePx)
        } else {
            decodeRasterThumbnailFromBytes(bytes, sizePx)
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
        ImageViewerScreen(
            node = node,
            siblings = siblings,
            vfsManager = vfsManager,
            onClose = onClose
        )
    }
}

private fun decodeRasterThumbnailFromFile(file: File, sizePx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, sizePx)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val raw = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
    val orientation = runCatching {
        ExifInterface(file).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    return finalizeThumbnailBitmap(raw, orientation, sizePx)
}

private fun decodeRasterThumbnailFromBytes(bytes: ByteArray, sizePx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, sizePx)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
    val orientation = runCatching {
        ByteArrayInputStream(bytes).use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    return finalizeThumbnailBitmap(raw, orientation, sizePx)
}

private fun decodeSvgThumbnailFromFile(file: File, sizePx: Int): Bitmap? {
    return runCatching {
        FileInputStream(file).use { input ->
            renderSvgThumbnail(SVG.getFromInputStream(input), sizePx)
        }
    }.getOrNull()
}

private fun decodeSvgThumbnailFromBytes(bytes: ByteArray, sizePx: Int): Bitmap? {
    return runCatching {
        ByteArrayInputStream(bytes).use { input ->
            renderSvgThumbnail(SVG.getFromInputStream(input), sizePx)
        }
    }.getOrNull()
}

private fun renderSvgThumbnail(svg: SVG, sizePx: Int): Bitmap {
    val docW = svg.documentWidth.takeIf { it > 0f }
        ?: svg.documentViewBox?.width()?.takeIf { it > 0f }
        ?: sizePx.toFloat()
    val docH = svg.documentHeight.takeIf { it > 0f }
        ?: svg.documentViewBox?.height()?.takeIf { it > 0f }
        ?: sizePx.toFloat()

    if (svg.documentViewBox == null) {
        svg.setDocumentViewBox(0f, 0f, docW, docH)
    }

    val scale = min(sizePx / docW, sizePx / docH)
    val renderW = (docW * scale).roundToInt().coerceIn(1, sizePx)
    val renderH = (docH * scale).roundToInt().coerceIn(1, sizePx)
    svg.setDocumentWidth(renderW.toFloat())
    svg.setDocumentHeight(renderH.toFloat())

    val bitmap = createBitmap(sizePx, sizePx)
    val canvas = Canvas(bitmap)
    canvas.translate((sizePx - renderW) / 2f, (sizePx - renderH) / 2f)
    svg.renderToCanvas(canvas)
    return bitmap
}

private fun computeInSampleSize(width: Int, height: Int, targetPx: Int): Int {
    var sample = 1
    val halfW = width / 2
    val halfH = height / 2
    while (halfW / sample >= targetPx && halfH / sample >= targetPx) {
        sample *= 2
    }
    return sample.coerceAtLeast(1)
}

private fun finalizeThumbnailBitmap(source: Bitmap, orientation: Int, targetPx: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
    }

    val maxDim = max(source.width, source.height)
    if (maxDim > targetPx * 2) {
        val scale = (targetPx.toFloat() * 2f) / maxDim.toFloat()
        matrix.postScale(scale, scale)
    }

    if (matrix.isIdentity) return source

    val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    if (transformed !== source) {
        source.recycle()
    }
    return transformed
}

private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read == -1) break
        total += read
        if (total > maxBytes) return null
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}