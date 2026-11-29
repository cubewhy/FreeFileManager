package dev.cubewhy.freefilemanager.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
fun PredictiveBackContainer(
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.background,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    var progress by remember { mutableFloatStateOf(0f) }
    var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val density = LocalDensity.current
    val maxShiftPx = with(density) { 48.dp.toPx() }

    PredictiveBackHandler(enabled = enabled) { backEvents ->
        try {
            backEvents.collect { event ->
                progress = event.progress
                swipeEdge = event.swipeEdge
            }
            progress = 0f
            onBack()
        } catch (_: CancellationException) {
            progress = 0f
        }
    }

    val scale = 1f - (0.08f * progress)
    val shiftX = if (swipeEdge == BackEventCompat.EDGE_LEFT) {
        maxShiftPx * progress
    } else {
        -maxShiftPx * progress
    }
    val cornerRadius = (24f * progress).dp

    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = containerColor,
            shape = RoundedCornerShape(cornerRadius),
            shadowElevation = if (progress > 0f && containerColor != Color.Transparent) 12.dp else 0.dp,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = shiftX
                }
        ) {
            content()
        }
    }
}