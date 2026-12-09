package com.example.ui.components

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.DuospectColors

enum class FrostedGlassMode {
    AUTO,
    BLUR_GLASS,
    TRANSLUCENT_FALLBACK
}

@Stable
class TimelineBackdropState(
    val graphicsLayer: GraphicsLayer
) {
    var originInRoot by mutableStateOf(Offset.Zero)
    var contentTick by mutableLongStateOf(0L)
}

fun resolveUseBackdropBlur(
    mode: FrostedGlassMode,
    context: Context
): Boolean {
    return when (mode) {
        FrostedGlassMode.TRANSLUCENT_FALLBACK -> false
        FrostedGlassMode.BLUR_GLASS -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        FrostedGlassMode.AUTO -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                false
            } else {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.isLowRamDevice != true
            }
        }
    }
}

@Composable
fun rememberTimelineBackdropState(
    mode: FrostedGlassMode = FrostedGlassMode.AUTO
): Pair<Boolean, TimelineBackdropState?> {
    val context = LocalContext.current
    val useBlur = remember(mode, context) { resolveUseBackdropBlur(mode, context) }
    val graphicsLayer = rememberGraphicsLayer()
    val backdropState = remember(useBlur, graphicsLayer) {
        if (useBlur) TimelineBackdropState(graphicsLayer) else null
    }
    return useBlur to backdropState
}

@Composable
fun FrostedPillSurface(
    onClick: () -> Unit,
    backdropState: TimelineBackdropState?,
    useBackdropBlur: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    borderColor: Color = DuospectColors.BorderStrong.copy(alpha = 0.72f),
    blurRadius: Dp = 14.dp,
    shadowElevation: Dp = 4.dp,
    content: @Composable BoxScope.() -> Unit
) {
    FrostedSurfaceFrame(
        onClick = onClick,
        backdropState = backdropState,
        useBackdropBlur = useBackdropBlur,
        shape = shape,
        borderColor = borderColor,
        blurRadius = blurRadius,
        shadowElevation = shadowElevation,
        modifier = modifier,
        content = content
    )
}

@Composable
fun FrostedCircleButton(
    onClick: () -> Unit,
    backdropState: TimelineBackdropState?,
    useBackdropBlur: Boolean,
    accessibilityLabel: String,
    modifier: Modifier = Modifier,
    diameter: Dp = 52.dp,
    borderColor: Color = DuospectColors.BorderStrong.copy(alpha = 0.75f),
    icon: @Composable () -> Unit
) {
    FrostedSurfaceFrame(
        onClick = onClick,
        backdropState = backdropState,
        useBackdropBlur = useBackdropBlur,
        shape = CircleShape,
        borderColor = borderColor,
        blurRadius = 14.dp,
        shadowElevation = 5.dp,
        modifier = modifier
            .size(diameter)
            .semantics { contentDescription = accessibilityLabel }
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
    }
}

@Composable
private fun FrostedSurfaceFrame(
    onClick: () -> Unit,
    backdropState: TimelineBackdropState?,
    useBackdropBlur: Boolean,
    shape: Shape,
    borderColor: Color,
    blurRadius: Dp,
    shadowElevation: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    var controlOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val blurTintBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF23252D).copy(alpha = 0.56f),
                Color(0xFF121318).copy(alpha = 0.68f)
            )
        )
    }
    val fallbackBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF22242C).copy(alpha = 0.90f),
                Color(0xFF14151A).copy(alpha = 0.88f)
            )
        )
    }

    Surface(
        onClick = onClick,
        shape = shape,
        color = Color.Transparent,
        border = null,
        shadowElevation = shadowElevation,
        modifier = modifier
            .clip(shape)
            .onGloballyPositioned { coords ->
                controlOriginInRoot = coords.positionInRoot()
            }
    ) {
        Box(modifier = Modifier.clip(shape)) {
            if (useBackdropBlur && backdropState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Soften only the clipped backdrop behind this control; foreground icons stay crisp.
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .blur(radius = blurRadius, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                ) {
                    if (size.width <= 0f || size.height <= 0f) return@Canvas
                    val tick = backdropState.contentTick
                    if (tick >= 0L && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                        val dx = controlOriginInRoot.x - backdropState.originInRoot.x
                        val dy = controlOriginInRoot.y - backdropState.originInRoot.y
                        translate(left = -dx, top = -dy) {
                            drawLayer(backdropState.graphicsLayer)
                        }
                    } else {
                        drawRect(brush = fallbackBrush)
                    }
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(blurTintBrush)
                )
            } else {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(fallbackBrush)
                )
            }

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(BorderStroke(1.dp, borderColor), shape)
            )

            Box(
                modifier = Modifier.align(Alignment.Center),
                contentAlignment = Alignment.Center,
                content = content
            )
        }
    }
}
