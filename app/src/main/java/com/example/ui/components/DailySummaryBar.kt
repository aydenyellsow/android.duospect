package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.DailyGradientStop
import com.example.domain.DailySummaryEngine
import com.example.domain.DailySummaryState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.rememberReducedMotionEnabled
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

object DuospectHeaderTokens {
    val DefaultHeight: Dp = 88.dp
    val ShortScreenHeight: Dp = 56.dp
    val ShortScreenBreakpoint: Dp = 640.dp
    val FadeOverlap: Dp = 14.dp

    fun resolveHeaderHeight(availableHeight: Dp): Dp {
        return if (availableHeight < ShortScreenBreakpoint) ShortScreenHeight else DefaultHeight
    }
}

/**
 * Snapshot-backed scroll state read ONLY inside [DailySummaryBar]'s draw phase (and settlement
 * effects) so frame-by-frame timeline scrolling and flinging morph the top gradient smoothly
 * without recomposing [TimelineScreen] or [TimelineCanvas].
 */
@Stable
class TimelineHeaderScrollState(
    initialTopTimeMs: Long = 0L,
    initialSpanMs: Long = 8L * 3600L * 1000L
) {
    var topTimeMs: Long by mutableLongStateOf(initialTopTimeMs)
    var spanMs: Long by mutableLongStateOf(initialSpanMs)
    var isFlinging: Boolean by mutableStateOf(false)
    var flingCrossedMultiDays: Boolean by mutableStateOf(false)
    var isProgrammaticJump: Boolean by mutableStateOf(false)
    var jumpSequence: Long by mutableLongStateOf(0L)

    // Non-snapshot diagnostics/continuity fields written safely during draw without triggering redraws.
    @Volatile
    var lastRenderedStops: List<DailyGradientStop> = listOf(
        DailyGradientStop(0f, DuospectColors.Background),
        DailyGradientStop(1f, DuospectColors.Background)
    )
        internal set

    @Volatile
    var lastMorphedFraction: Float = 0f
        internal set

    fun markExternalJump(targetTopTimeMs: Long) {
        jumpSequence += 1L
        isFlinging = false
        flingCrossedMultiDays = false
        isProgrammaticJump = false
        topTimeMs = targetTopTimeMs
    }
}

internal data class HeaderMorphResult(
    val stops: List<DailyGradientStop>,
    val blendFraction: Float,
    val holdingLoadingDestination: Boolean
)

internal fun resolveScrollMorphedStops(
    topTimeMs: Long,
    spanMs: Long,
    zoneId: ZoneId,
    currentSummary: DailySummaryState,
    prevDaySummary: DailySummaryState?,
    nextDaySummary: DailySummaryState?,
    fallbackValidStops: List<DailyGradientStop>,
    suppressIntermediateMotion: Boolean
): HeaderMorphResult {
    val currentStops = if (!currentSummary.isLoading) currentSummary.gradientStops else fallbackValidStops
    if (suppressIntermediateMotion || currentSummary.isLoading) {
        return HeaderMorphResult(
            stops = currentStops,
            blendFraction = 0f,
            holdingLoadingDestination = currentSummary.isLoading
        )
    }

    val centerDate = currentSummary.date
    val dayStartMs = centerDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    val dayEndMs = centerDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
    val halfWinMs = (spanMs * 0.12).roundToLong().coerceIn(20L * 60_000L, 35L * 60_000L)

    val prevLoadedStops = if (prevDaySummary != null && !prevDaySummary.isLoading) {
        prevDaySummary.gradientStops
    } else {
        null
    }
    val nextLoadedStops = if (nextDaySummary != null && !nextDaySummary.isLoading) {
        nextDaySummary.gradientStops
    } else {
        null
    }

    return when {
        topTimeMs in (dayStartMs - halfWinMs)..(dayStartMs + halfWinMs) -> {
            val t = ((topTimeMs - (dayStartMs - halfWinMs)).toFloat() / (2f * halfWinMs)).coerceIn(0f, 1f)
            val fromStops = prevLoadedStops ?: currentStops
            HeaderMorphResult(
                stops = DailySummaryEngine.blendGradientStops(fromStops, currentStops, t),
                blendFraction = t,
                holdingLoadingDestination = prevLoadedStops == null && t < 0.5f
            )
        }

        topTimeMs in (dayEndMs - halfWinMs)..(dayEndMs + halfWinMs) -> {
            val t = ((topTimeMs - (dayEndMs - halfWinMs)).toFloat() / (2f * halfWinMs)).coerceIn(0f, 1f)
            val toStops = nextLoadedStops ?: currentStops
            HeaderMorphResult(
                stops = DailySummaryEngine.blendGradientStops(currentStops, toStops, t),
                blendFraction = t,
                holdingLoadingDestination = nextLoadedStops == null && t > 0.5f
            )
        }

        topTimeMs < dayStartMs - halfWinMs -> {
            val target = prevLoadedStops ?: fallbackValidStops
            HeaderMorphResult(
                stops = target,
                blendFraction = 0f,
                holdingLoadingDestination = prevLoadedStops == null
            )
        }

        topTimeMs > dayEndMs + halfWinMs -> {
            val target = nextLoadedStops ?: fallbackValidStops
            HeaderMorphResult(
                stops = target,
                blendFraction = 1f,
                holdingLoadingDestination = nextLoadedStops == null
            )
        }

        else -> HeaderMorphResult(
            stops = currentStops,
            blendFraction = 0f,
            holdingLoadingDestination = false
        )
    }
}

@Composable
fun DailySummaryBar(
    summary: DailySummaryState,
    modifier: Modifier = Modifier,
    headerHeight: Dp = DuospectHeaderTokens.DefaultHeight,
    prevDaySummary: DailySummaryState? = null,
    nextDaySummary: DailySummaryState? = null,
    zoneId: ZoneId = ZoneId.systemDefault(),
    headerScrollState: TimelineHeaderScrollState? = null
) {
    val reducedMotion = rememberReducedMotionEnabled()

    // Non-empty continuity buffer: keep previous valid gradient visible while destination loads,
    // then ease smoothly into the destination stops (including genuinely empty background stops).
    val settleAnim = remember { Animatable(1f) }
    val neutralStops = remember {
        listOf(
            DailyGradientStop(0f, DuospectColors.Background),
            DailyGradientStop(1f, DuospectColors.Background)
        )
    }
    val renderCache = remember {
        object {
            var lastValidStops: List<DailyGradientStop> = if (!summary.isLoading) {
                summary.gradientStops
            } else {
                neutralStops
            }
            var lastRenderedStops: List<DailyGradientStop> = lastValidStops
            var settleFromStops: List<DailyGradientStop> = lastValidStops
            var prevDate: LocalDate = summary.date
            var prevJumpSeq: Long = headerScrollState?.jumpSequence ?: 0L
            var prevWasLoading: Boolean = summary.isLoading
        }
    }

    val jumpSeq = headerScrollState?.jumpSequence ?: 0L
    LaunchedEffect(
        summary.date,
        summary.isLoading,
        summary.gradientStops,
        jumpSeq,
        reducedMotion
    ) {
        val dateDiff = abs(ChronoUnit.DAYS.between(renderCache.prevDate, summary.date))
        val jumped = jumpSeq != renderCache.prevJumpSeq || dateDiff > 1L
        val finishedLoading = renderCache.prevWasLoading && !summary.isLoading

        if (!summary.isLoading) {
            if (finishedLoading || jumped) {
                val easeMs = DuospectMotion.effectiveDurationMs(220, reducedMotion)
                if (easeMs > 0) {
                    renderCache.settleFromStops = renderCache.lastRenderedStops
                    settleAnim.snapTo(0f)
                    settleAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = easeMs, easing = DuospectMotion.StandardEasing)
                    )
                } else {
                    settleAnim.snapTo(1f)
                }
            }
            renderCache.lastValidStops = summary.gradientStops
        }
        renderCache.prevDate = summary.date
        renderCache.prevJumpSeq = jumpSeq
        renderCache.prevWasLoading = summary.isLoading
    }

    val latestSummary by rememberUpdatedState(summary)
    LaunchedEffect(headerScrollState, reducedMotion) {
        if (headerScrollState == null) return@LaunchedEffect
        var wasSuppressed = headerScrollState.flingCrossedMultiDays || headerScrollState.isProgrammaticJump
        androidx.compose.runtime.snapshotFlow {
            headerScrollState.flingCrossedMultiDays || headerScrollState.isProgrammaticJump
        }.collect { isSuppressed ->
            if (wasSuppressed && !isSuppressed && !latestSummary.isLoading) {
                val easeMs = DuospectMotion.effectiveDurationMs(200, reducedMotion)
                if (easeMs > 0) {
                    renderCache.settleFromStops = renderCache.lastRenderedStops
                    settleAnim.snapTo(0f)
                    settleAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = easeMs, easing = DuospectMotion.StandardEasing)
                    )
                } else {
                    settleAnim.snapTo(1f)
                }
            }
            wasSuppressed = isSuppressed
        }
    }

    val fadeStart = remember(headerHeight) {
        ((headerHeight - DuospectHeaderTokens.FadeOverlap) / headerHeight).coerceIn(0.60f, 0.90f)
    }

    // Standard SrcOver fade of #09090B down to transparent across the 14dp overlap zone:
    // avoids offscreen DstIn alpha artifacts while softly emerging grid lines and cards below.
    val backgroundFadeBrush = remember(fadeStart) {
        val rem = (1f - fadeStart).coerceAtLeast(0.01f)
        Brush.verticalGradient(
            0f to DuospectColors.Background,
            fadeStart to DuospectColors.Background,
            (fadeStart + rem * 0.28f) to DuospectColors.Background.copy(alpha = 0.84f),
            (fadeStart + rem * 0.58f) to DuospectColors.Background.copy(alpha = 0.44f),
            (fadeStart + rem * 0.84f) to DuospectColors.Background.copy(alpha = 0.14f),
            1f to DuospectColors.Background.copy(alpha = 0f)
        )
    }

    val talkBackSummary = remember(
        summary.date,
        summary.isLoading,
        summary.prospect.totalDurationMs,
        summary.retrospect.totalDurationMs
    ) {
        if (summary.isLoading) {
            "Daily summary loading for ${summary.date}"
        } else {
            val prospectLabel = DailySummaryEngine.formatSummaryDuration(summary.prospect.totalDurationMs)
            val retrospectLabel = DailySummaryEngine.formatSummaryDuration(summary.retrospect.totalDurationMs)
            "Daily summary for ${summary.date}: Prospect $prospectLabel, Retrospect $retrospectLabel"
        }
    }

    val ribbonPath = remember { Path() }
    val sampleBuffers = remember {
        RibbonSampleBuffers(sampleCount = RIBBON_SAMPLE_COUNT)
    }

    // Decorative top field: non-blocking for touch gestures so overlapping timeline cards can still
    // be scrolled, pinched, and tapped seamlessly underneath the feathered bottom edge.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(headerHeight)
            .semantics(mergeDescendants = true) {
                contentDescription = talkBackSummary
            }
            .testTag("daily_summary_bar")
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag("daily_summary_gradient")
        ) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas

            val settleFraction = settleAnim.value
            val scrollTopMs = headerScrollState?.topTimeMs
                ?: summary.date.atStartOfDay(zoneId).toInstant().toEpochMilli().plus(8L * 3600L * 1000L)
            val scrollSpanMs = headerScrollState?.spanMs ?: (8L * 3600L * 1000L)
            val suppressMidFling = headerScrollState != null &&
                (headerScrollState.flingCrossedMultiDays || headerScrollState.isProgrammaticJump)

            val morph = resolveScrollMorphedStops(
                topTimeMs = scrollTopMs,
                spanMs = scrollSpanMs,
                zoneId = zoneId,
                currentSummary = summary,
                prevDaySummary = prevDaySummary,
                nextDaySummary = nextDaySummary,
                fallbackValidStops = renderCache.lastValidStops,
                suppressIntermediateMotion = suppressMidFling
            )

            val finalStops = if (settleFraction < 0.999f) {
                DailySummaryEngine.blendGradientStops(
                    renderCache.settleFromStops,
                    morph.stops,
                    settleFraction
                )
            } else {
                morph.stops
            }

            renderCache.lastRenderedStops = finalStops
            if (!morph.holdingLoadingDestination && !suppressMidFling && !summary.isLoading) {
                renderCache.lastValidStops = finalStops
            }
            if (headerScrollState != null) {
                headerScrollState.lastRenderedStops = finalStops
                headerScrollState.lastMorphedFraction = morph.blendFraction
            }

            // 1. Dark base & 14dp overlap feather (always near-black #09090B above status/date boundary)
            drawRect(brush = backgroundFadeBrush)

            // 2. Resample stops and draw sculpted fluid ribbon in the lower third of the solid body
            var maxAct = 0f
            for (i in finalStops.indices) {
                val a = finalStops[i].activity
                if (a > maxAct) maxAct = a
            }
            if (maxAct <= 0.004f) return@Canvas

            sampleBuffers.populateFrom(finalStops)

            val overlapPx = DuospectHeaderTokens.FadeOverlap.toPx().coerceAtMost(size.height * 0.45f)
            val bodyHeightPx = (size.height - overlapPx).coerceAtLeast(16.dp.toPx())
            val isCompactHeader = headerHeight <= DuospectHeaderTokens.ShortScreenHeight + 2.dp
            val ribbonCenterY = if (isCompactHeader) {
                bodyHeightPx * 0.76f
            } else {
                bodyHeightPx * 0.82f
            }
            val maxUpPx = if (isCompactHeader) 6.0.dp.toPx() else 10.2.dp.toPx()
            val maxDownPx = if (isCompactHeader) 5.0.dp.toPx() else 8.4.dp.toPx()

            // Pass 1: Subtle ambient veil for soft luminescence against #09090B (low enough to avoid contour rings)
            val auraStops = buildTaperedLayerStops(
                stops = finalStops,
                maxAlpha = 0.13f,
                highlightMix = 0f
            )
            val auraBrush = Brush.horizontalGradient(colorStops = auraStops)
            drawFluidRibbonRuns(
                buffers = sampleBuffers,
                widthPx = size.width,
                centerY = ribbonCenterY,
                maxUpPx = maxUpPx * 1.45f,
                maxDownPx = maxDownPx * 1.38f,
                activityPower = 0.88f,
                reusePath = ribbonPath
            ) { path ->
                drawPath(path = path, brush = auraBrush)
            }

            // Pass 2: Single unified fluid ribbon path with smoothly curved upper & lower edges
            // tapering cleanly in both thickness and opacity at quiet ends (no blur needed).
            val ribbonStops = buildTaperedLayerStops(
                stops = finalStops,
                maxAlpha = 0.90f,
                highlightMix = 0.14f
            )
            val ribbonBrush = Brush.horizontalGradient(colorStops = ribbonStops)
            drawFluidRibbonRuns(
                buffers = sampleBuffers,
                widthPx = size.width,
                centerY = ribbonCenterY,
                maxUpPx = maxUpPx,
                maxDownPx = maxDownPx,
                activityPower = 0.96f,
                reusePath = ribbonPath
            ) { path ->
                drawPath(path = path, brush = ribbonBrush)
            }
        }
    }
}

private const val RIBBON_SAMPLE_COUNT = 160

private class RibbonSampleBuffers(val sampleCount: Int) {
    val activities = FloatArray(sampleCount + 1)
    val xCoords = FloatArray(sampleCount + 1)
    val topY = FloatArray(sampleCount + 1)
    val bottomY = FloatArray(sampleCount + 1)

    fun populateFrom(stops: List<DailyGradientStop>) {
        if (stops.isEmpty()) {
            activities.fill(0f)
            return
        }
        var cursor = 0
        val lastStop = stops.lastIndex
        for (i in 0..sampleCount) {
            val f = i.toFloat() / sampleCount.toFloat()
            while (cursor < lastStop - 1 && stops[cursor + 1].fraction < f) {
                cursor++
            }
            val a = stops[cursor]
            val b = if (cursor < lastStop) stops[cursor + 1] else a
            val span = b.fraction - a.fraction
            val t = if (span <= 1e-6f) 0f else ((f - a.fraction) / span).coerceIn(0f, 1f)
            val act = (a.activity + (b.activity - a.activity) * t).coerceIn(0f, 1f)
            // Taper ends cleanly at x=0 and x=1 if caller passed unpinched stops
            activities[i] = if ((i == 0 || i == sampleCount) && act > 0f) 0f else act
        }
    }
}

private fun buildTaperedLayerStops(
    stops: List<DailyGradientStop>,
    maxAlpha: Float,
    highlightMix: Float
): Array<Pair<Float, Color>> {
    if (stops.size < 2) {
        return arrayOf(0f to Color.Transparent, 1f to Color.Transparent)
    }
    return Array(stops.size) { i ->
        val s = stops[i]
        val act = s.activity.coerceIn(0f, 1f)
        val alpha = if (act <= 0.002f) {
            0f
        } else {
            (act.pow(0.68f) * maxAlpha).coerceIn(0f, 1f)
        }
        val baseColor = if (highlightMix > 0f && alpha > 0f) {
            lerp(s.color, Color.White, highlightMix * act)
        } else {
            s.color
        }
        s.fraction to baseColor.copy(alpha = alpha)
    }
}

private inline fun drawFluidRibbonRuns(
    buffers: RibbonSampleBuffers,
    widthPx: Float,
    centerY: Float,
    maxUpPx: Float,
    maxDownPx: Float,
    activityPower: Float,
    reusePath: Path,
    drawBlock: (Path) -> Unit
) {
    val n = buffers.sampleCount
    val acts = buffers.activities
    val xs = buffers.xCoords
    val tops = buffers.topY
    val bots = buffers.bottomY

    for (i in 0..n) {
        val f = i.toFloat() / n.toFloat()
        xs[i] = f * widthPx
        val a = acts[i].let { if (it <= 0.002f) 0f else it.pow(activityPower) }
        tops[i] = centerY - maxUpPx * a
        bots[i] = centerY + maxDownPx * a
    }

    var idx = 0
    while (idx <= n) {
        if (acts[idx] <= 0.003f) {
            idx++
            continue
        }
        val runStart = max(0, idx - 1)
        var runEnd = idx
        while (runEnd < n && acts[runEnd + 1] > 0.003f) {
            runEnd++
        }
        runEnd = min(n, runEnd + 1)

        if (runEnd - runStart >= 2) {
            buildClosedSwellingPath(
                path = reusePath,
                xs = xs,
                tops = tops,
                bots = bots,
                centerY = centerY,
                start = runStart,
                end = runEnd
            )
            drawBlock(reusePath)
        }
        idx = runEnd + 1
    }
}

private fun buildClosedSwellingPath(
    path: Path,
    xs: FloatArray,
    tops: FloatArray,
    bots: FloatArray,
    centerY: Float,
    start: Int,
    end: Int
) {
    path.reset()
    path.moveTo(xs[start], tops[start])

    // Upper contour left -> right using Catmull-Rom cubic segments clamped above centerline
    for (i in start until end) {
        val i0 = max(start, i - 1)
        val i1 = i
        val i2 = i + 1
        val i3 = min(end, i + 2)

        val x1 = xs[i1]
        val y1 = tops[i1]
        val x2 = xs[i2]
        val y2 = tops[i2]

        val cp1x = x1 + (xs[i2] - xs[i0]) / 6f
        val cp1y = (y1 + (tops[i2] - tops[i0]) / 6f).coerceAtMost(centerY)
        val cp2x = x2 - (xs[i3] - xs[i1]) / 6f
        val cp2y = (y2 - (tops[i3] - tops[i1]) / 6f).coerceAtMost(centerY)

        path.cubicTo(cp1x, cp1y, cp2x, cp2y, x2, y2)
    }

    // Taper smoothly down to lower contour at right tip if non-zero (normally already meets at centerY)
    if (abs(bots[end] - tops[end]) > 0.25f) {
        path.lineTo(xs[end], bots[end])
    }

    // Lower contour right -> left clamped below centerline
    for (i in end downTo (start + 1)) {
        val i0 = min(end, i + 1)
        val i1 = i
        val i2 = i - 1
        val i3 = max(start, i - 2)

        val x1 = xs[i1]
        val y1 = bots[i1]
        val x2 = xs[i2]
        val y2 = bots[i2]

        val cp1x = x1 + (xs[i2] - xs[i0]) / 6f
        val cp1y = (y1 + (bots[i2] - bots[i0]) / 6f).coerceAtLeast(centerY)
        val cp2x = x2 - (xs[i3] - xs[i1]) / 6f
        val cp2y = (y2 - (bots[i3] - bots[i1]) / 6f).coerceAtLeast(centerY)

        path.cubicTo(cp1x, cp1y, cp2x, cp2y, x2, y2)
    }

    path.close()
}
