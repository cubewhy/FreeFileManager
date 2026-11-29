package dev.cubewhy.freefilemanager.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CenterFocusStrong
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import dev.cubewhy.freefilemanager.R
import dev.cubewhy.freefilemanager.util.ByteSizeFormatter
import dev.cubewhy.freefilemanager.vfs.VfsManager
import dev.cubewhy.freefilemanager.vfs.VfsNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class ImageMetadata(
    val width: Int,
    val height: Int,
    val mimeType: String?,
    val fileSize: Long,
    val lastModified: Long,
    val dateTaken: String?,
    val camera: String?,
    val lens: String?,
    val exposure: String?,
    val orientationLabel: String?,
    val gps: String?
)

private data class LoadedImage(
    val bitmap: Bitmap,
    val metadata: ImageMetadata
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageViewerScreen(
    node: VfsNode,
    vfsManager: VfsManager,
    onClose: () -> Unit
) {
    var loaded by remember(node.uri) { mutableStateOf<LoadedImage?>(null) }
    var isLoading by remember(node.uri) { mutableStateOf(true) }
    var showMetadataSheet by remember(node.uri) { mutableStateOf(false) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val scaleAnim = remember(node.uri) { Animatable(1f) }
    val offsetAnim = remember(node.uri) { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()

    fun clampOffset(raw: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || containerSize.width == 0 || containerSize.height == 0) {
            return Offset.Zero
        }
        val maxX = containerSize.width * (targetScale - 1f) / 2f
        val maxY = containerSize.height * (targetScale - 1f) / 2f
        return Offset(
            x = raw.x.coerceIn(-maxX, maxX),
            y = raw.y.coerceIn(-maxY, maxY)
        )
    }

    LaunchedEffect(node.uri) {
        isLoading = true
        loaded = withContext(Dispatchers.IO) {
            runCatching { loadImageAndMetadata(node, vfsManager) }.getOrNull()
        }
        isLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = node.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = loaded?.metadata
                        if (meta != null && meta.width > 0 && meta.height > 0) {
                            val zoomText = if (scaleAnim.value > 1.01f) {
                                " · ${(scaleAnim.value * 100).roundToInt()}%"
                            } else {
                                ""
                            }
                            Text(
                                text = "${meta.width} × ${meta.height}$zoomText",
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
                    if (scaleAnim.value > 1.01f) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    launch { scaleAnim.animateTo(1f, tween(200)) }
                                    launch { offsetAnim.animateTo(Offset.Zero, tween(200)) }
                                }
                            }
                        ) {
                            Icon(
                                Icons.Default.CenterFocusStrong,
                                contentDescription = stringResource(R.string.cd_reset_zoom)
                            )
                        }
                    }
                    if (loaded != null) {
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .clipToBounds()
                .onSizeChanged { containerSize = it },
            contentAlignment = Alignment.Center
        ) {
            when {
                isLoading -> CircularProgressIndicator()
                loaded != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(node.uri, containerSize) {
                                detectTapGestures(
                                    onDoubleTap = { tapOffset ->
                                        scope.launch {
                                            if (scaleAnim.value > 1.05f) {
                                                launch { scaleAnim.animateTo(1f, tween(220)) }
                                                launch { offsetAnim.animateTo(Offset.Zero, tween(220)) }
                                            } else {
                                                val targetScale = 2.5f
                                                val center = Offset(
                                                    containerSize.width / 2f,
                                                    containerSize.height / 2f
                                                )
                                                val desiredOffset = (center - tapOffset) * (targetScale - 1f)
                                                val clamped = clampOffset(desiredOffset, targetScale)
                                                launch { scaleAnim.animateTo(targetScale, tween(220)) }
                                                launch { offsetAnim.animateTo(clamped, tween(220)) }
                                            }
                                        }
                                    }
                                )
                            }
                            .pointerInput(node.uri, containerSize) {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    val oldScale = scaleAnim.value
                                    val newScale = (oldScale * zoom).coerceIn(1f, 8f)
                                    val center = Offset(
                                        containerSize.width / 2f,
                                        containerSize.height / 2f
                                    )
                                    val scaleChange = if (oldScale > 0f) newScale / oldScale else 1f
                                    val nextOffset = if (newScale <= 1f) {
                                        Offset.Zero
                                    } else {
                                        val centroidShift = (centroid - center - offsetAnim.value) * (1f - scaleChange)
                                        clampOffset(offsetAnim.value + pan + centroidShift, newScale)
                                    }
                                    scope.launch {
                                        scaleAnim.snapTo(newScale)
                                        offsetAnim.snapTo(nextOffset)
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
                                                val nextOffset = clampOffset(offsetAnim.value, newScale)
                                                scope.launch {
                                                    scaleAnim.snapTo(newScale)
                                                    offsetAnim.snapTo(nextOffset)
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = loaded!!.bitmap.asImageBitmap(),
                            contentDescription = node.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = scaleAnim.value
                                    scaleY = scaleAnim.value
                                    translationX = offsetAnim.value.x
                                    translationY = offsetAnim.value.y
                                }
                        )
                    }
                }
                else -> Text(text = stringResource(R.string.msg_image_decode_failed))
            }
        }
    }

    if (showMetadataSheet && loaded != null) {
        ImageMetadataBottomSheet(
            node = node,
            metadata = loaded!!.metadata,
            onDismiss = { showMetadataSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageMetadataBottomSheet(
    node: VfsNode,
    metadata: ImageMetadata,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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

            val mp = (metadata.width.toLong() * metadata.height.toLong()) / 1_000_000.0
            val dimText = if (mp >= 0.1) {
                "${metadata.width} × ${metadata.height} (%.2f MP)".format(Locale.US, mp)
            } else {
                "${metadata.width} × ${metadata.height}"
            }
            ImageMetaRow(stringResource(R.string.image_meta_dimensions), dimText)
            metadata.mimeType?.let {
                ImageMetaRow(stringResource(R.string.image_meta_format), it)
            }
            if (metadata.fileSize > 0L) {
                ImageMetaRow(
                    stringResource(R.string.meta_size),
                    "${ByteSizeFormatter.format(metadata.fileSize)} (${metadata.fileSize} B)"
                )
            }
            if (metadata.lastModified > 0L) {
                val dateText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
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

private suspend fun loadImageAndMetadata(node: VfsNode, vfsManager: VfsManager): LoadedImage? {
    val statNode = runCatching { vfsManager.stat(node.uri) }.getOrNull() ?: node

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    vfsManager.openInputStream(node.uri).use { BitmapFactory.decodeStream(it, null, boundsOpts) }
    val origWidth = boundsOpts.outWidth
    val origHeight = boundsOpts.outHeight
    val mimeType = boundsOpts.outMimeType

    val exif = runCatching {
        vfsManager.openInputStream(node.uri).use { ExifInterface(it) }
    }.getOrNull()

    val maxSide = 4096
    var sampleSize = 1
    while ((origWidth / sampleSize) > maxSide || (origHeight / sampleSize) > maxSide) {
        sampleSize *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val rawBitmap = vfsManager.openInputStream(node.uri).use {
        BitmapFactory.decodeStream(it, null, decodeOpts)
    } ?: return null

    val orientation = exif?.getAttributeInt(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.ORIENTATION_NORMAL
    ) ?: ExifInterface.ORIENTATION_NORMAL
    val bitmap = applyExifOrientation(rawBitmap, orientation)

    val rotatedDims = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
    val displayW = if (origWidth > 0) (if (rotatedDims) origHeight else origWidth) else bitmap.width
    val displayH = if (origHeight > 0) (if (rotatedDims) origWidth else origHeight) else bitmap.height

    val metadata = ImageMetadata(
        width = displayW,
        height = displayH,
        mimeType = mimeType,
        fileSize = statNode.size,
        lastModified = statNode.lastModified,
        dateTaken = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif?.getAttribute(ExifInterface.TAG_DATETIME),
        camera = formatCamera(exif),
        lens = exif?.getAttribute(ExifInterface.TAG_LENS_MODEL)?.takeIf { it.isNotBlank() },
        exposure = formatExposure(exif),
        orientationLabel = formatOrientation(orientation),
        gps = exif?.latLong?.let { "%.6f, %.6f".format(Locale.US, it[0], it[1]) }
    )
    return LoadedImage(bitmap = bitmap, metadata = metadata)
}

private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return src
    }
    return runCatching {
        val transformed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (transformed !== src) src.recycle()
        transformed
    }.getOrDefault(src)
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