package dev.cubewhy.freefilemanager.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.os.Build
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import com.caverock.androidsvg.SVG
import java.io.Closeable
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.core.graphics.withTranslation

data class RenderedViewportTile(
    val bitmap: Bitmap,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float
)

class ImageRegionRenderer(
    private val file: File,
    private val displayWidth: Int,
    private val displayHeight: Int,
    private val exifOrientation: Int,
    private val svg: SVG?
) : Closeable {

    private val lock = Any()
    private var regionDecoder: BitmapRegionDecoder? = null
    private var rawWidth: Int = displayWidth
    private var rawHeight: Int = displayHeight

    init {
        if (svg == null) {
            regionDecoder = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(file.absolutePath)
                } else {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(file.absolutePath, false)
                }
            }.getOrNull()
            regionDecoder?.let { dec ->
                rawWidth = dec.width
                rawHeight = dec.height
            }
        }
    }

    val isSupported: Boolean
        get() = svg != null || regionDecoder != null

    fun renderViewport(
        containerWidth: Int,
        containerHeight: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float
    ): RenderedViewportTile? {
        if (containerWidth <= 0 || containerHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return null
        }

        return if (svg != null) {
            renderSvgViewport(containerWidth, containerHeight, scale, offsetX, offsetY)
        } else {
            renderRasterViewport(containerWidth, containerHeight, scale, offsetX, offsetY)
        }
    }

    private fun renderSvgViewport(
        cw: Int,
        ch: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float
    ): RenderedViewportTile? {
        val doc = svg ?: return null
        val docW = displayWidth.toFloat()
        val docH = displayHeight.toFloat()
        val baseScale = min(cw / docW, ch / docH)
        val totalScale = baseScale * scale

        val drawW = docW * totalScale
        val drawH = docH * totalScale
        val left = (cw - drawW) / 2f + offsetX
        val top = (ch - drawH) / 2f + offsetY

        val bitmap = createBitmap(cw, ch)
        val canvas = Canvas(bitmap)
        canvas.withTranslation(left, top) {
            scale(totalScale, totalScale)
            synchronized(lock) {
                doc.setDocumentWidth(docW)
                doc.setDocumentHeight(docH)
                doc.renderToCanvas(this)
            }
        }

        return RenderedViewportTile(
            bitmap = bitmap,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY
        )
    }

    private fun renderRasterViewport(
        cw: Int,
        ch: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float
    ): RenderedViewportTile? {
        val decoder = synchronized(lock) { regionDecoder } ?: return null

        val dw = displayWidth.toFloat()
        val dh = displayHeight.toFloat()
        val baseScale = min(cw / dw, ch / dh)
        val totalScale = baseScale * scale

        // Visible rect in oriented display-image coordinates
        val drawW = dw * totalScale
        val drawH = dh * totalScale
        val imgLeftOnScreen = (cw - drawW) / 2f + offsetX
        val imgTopOnScreen = (ch - drawH) / 2f + offsetY

        val visLeft = floor((0f - imgLeftOnScreen) / totalScale).toInt().coerceIn(0, displayWidth)
        val visTop = floor((0f - imgTopOnScreen) / totalScale).toInt().coerceIn(0, displayHeight)
        val visRight = ceil((cw - imgLeftOnScreen) / totalScale).toInt().coerceIn(0, displayWidth)
        val visBottom = ceil((ch - imgTopOnScreen) / totalScale).toInt().coerceIn(0, displayHeight)

        val visW = visRight - visLeft
        val visH = visBottom - visTop
        if (visW <= 0 || visH <= 0) return null

        val rawRect = mapDisplayRectToRaw(
            Rect(visLeft, visTop, visRight, visBottom),
            displayWidth,
            displayHeight,
            rawWidth,
            rawHeight,
            exifOrientation
        )
        if (rawRect.width() <= 0 || rawRect.height() <= 0) return null

        val sampleSize = computeRegionSampleSize(
            srcW = visW,
            srcH = visH,
            dstW = (visW * totalScale).roundToInt().coerceAtLeast(1),
            dstH = (visH * totalScale).roundToInt().coerceAtLeast(1)
        )

        val decodedRaw = synchronized(lock) {
            if (regionDecoder == null) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            runCatching { decoder.decodeRegion(rawRect, opts) }.getOrNull()
        } ?: return null

        val orientedRegion = applyExifOrientation(decodedRaw, exifOrientation)
        if (orientedRegion !== decodedRaw) {
            decodedRaw.recycle()
        }

        // Composite the decoded region into a viewport-sized bitmap at its exact screen coordinates
        val viewportBitmap = createBitmap(cw, ch)
        val canvas = Canvas(viewportBitmap)
        val dstLeft = imgLeftOnScreen + visLeft * totalScale
        val dstTop = imgTopOnScreen + visTop * totalScale
        val dstRight = imgLeftOnScreen + visRight * totalScale
        val dstBottom = imgTopOnScreen + visBottom * totalScale

        canvas.drawBitmap(
            orientedRegion,
            null,
            android.graphics.RectF(dstLeft, dstTop, dstRight, dstBottom),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        )
        orientedRegion.recycle()

        return RenderedViewportTile(
            bitmap = viewportBitmap,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY
        )
    }

    override fun close() {
        synchronized(lock) {
            try { regionDecoder?.recycle() } catch (_: Throwable) {}
            regionDecoder = null
        }
    }

    private fun computeRegionSampleSize(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Int {
        var sample = 1
        while (srcW / (sample * 2) >= dstW && srcH / (sample * 2) >= dstH) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun mapDisplayRectToRaw(
        r: Rect,
        dispW: Int,
        dispH: Int,
        rawW: Int,
        rawH: Int,
        orientation: Int
    ): Rect {
        val mapped = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 ->
                Rect(r.top, dispW - r.right, r.bottom, dispW - r.left)
            ExifInterface.ORIENTATION_ROTATE_180 ->
                Rect(dispW - r.right, dispH - r.bottom, dispW - r.left, dispH - r.top)
            ExifInterface.ORIENTATION_ROTATE_270 ->
                Rect(dispH - r.bottom, r.left, dispH - r.top, r.right)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                Rect(dispW - r.right, r.top, dispW - r.left, r.bottom)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                Rect(r.left, dispH - r.bottom, r.right, dispH - r.top)
            ExifInterface.ORIENTATION_TRANSPOSE ->
                Rect(r.top, r.left, r.bottom, r.right)
            ExifInterface.ORIENTATION_TRANSVERSE ->
                Rect(dispH - r.bottom, dispW - r.right, dispH - r.top, dispW - r.left)
            else -> Rect(r)
        }
        mapped.left = mapped.left.coerceIn(0, rawW)
        mapped.top = mapped.top.coerceIn(0, rawH)
        mapped.right = mapped.right.coerceIn(mapped.left, rawW)
        mapped.bottom = mapped.bottom.coerceIn(mapped.top, rawH)
        return mapped
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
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
        if (matrix.isIdentity) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}