package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import kotlin.math.roundToLong

object DuospectHeaderTokens {
    val DefaultHeight: Dp = 88.dp
    val ShortScreenHeight: Dp = 56.dp
    val ShortScreenBreakpoint: Dp = 640.dp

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
                }
            }
            wasSuppressed = isSuppressed
        }
    }

    val verticalFadeBrush = remember {
        Brush.verticalGradient(
            0f to DuospectColors.Background.copy(alpha = 0.28f),
            0.22f to Color.Transparent,
            0.48f to Color.Transparent,
            0.82f to DuospectColors.Background.copy(alpha = 0.72f),
            1f to DuospectColors.Background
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

    // Generous breathing room below status bar with one continuous gradient field
    // (no visible labels, numbers, bars, or track outlines).
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(DuospectColors.Background)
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

            val stopsArray = if (finalStops.size >= 2) {
                Array(finalStops.size) { i -> finalStops[i].fraction to finalStops[i].color }
            } else {
                arrayOf(0f to DuospectColors.Background, 1f to DuospectColors.Background)
            }
            drawRect(brush = Brush.horizontalGradient(colorStops = stopsArray))
            drawRect(brush = verticalFadeBrush)
        }
    }
}
