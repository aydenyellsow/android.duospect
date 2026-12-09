package com.example.ui.components

import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.EntryMode
import com.example.data.model.SpaceEntry
import com.example.data.repo.DuospectRepository
import com.example.domain.ActionColorHelper
import com.example.domain.DisplayHitTarget
import com.example.domain.SpaceBlock
import com.example.domain.SpaceBlockEngine
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineDisplayItem
import com.example.domain.TimelineEngine
import com.example.domain.TimelineRecord
import com.example.domain.TimelineTraceCounters
import com.example.domain.UnifiedTimelineLayoutResult
import com.example.ui.DuospectViewModel
import com.example.ui.TimelineViewportState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.DuospectMotion
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PlusJakartaSansFamily
import com.example.ui.theme.rememberReducedMotionEnabled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

private val RULER_WIDTH = 54.dp
private val MIN_CARD_HEIGHT = 20.dp
private val CARD_HORIZONTAL_GAP = 2.dp
private val TIME_HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val TIME_HH_MM_SS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
private val MIDNIGHT_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

private val BLOCK_FILL_COLOR = Color(0xFF1F2026)
private val BLOCK_BORDER_COLOR = Color(0xFF8A8A96)
private val BLOCK_BADGE_COLOR = DuospectColors.BorderContrast

private data class TitleCacheKey(
    val text: String,
    val maxWidthPx: Int,
    val styleBucket: Int
)

private data class CachedMajorTick(
    val epochMs: Long,
    val isMidnight: Boolean,
    val label: String,
    val midnightBadge: String?
)

private class MajorTickCache {
    private var cachedZoneId: ZoneId? = null
    private var cachedIntervalSec: Long = -1L
    private var bufferStartMs: Long = Long.MAX_VALUE
    private var bufferEndMs: Long = Long.MIN_VALUE
    private var cachedTicks: List<CachedMajorTick> = emptyList()

    fun getTicks(
        zoneId: ZoneId,
        tickIntervalSec: Long,
        visStartMs: Long,
        visEndMs: Long
    ): List<CachedMajorTick> {
        val marginMs = tickIntervalSec * 1000L
        if (cachedZoneId == zoneId &&
            cachedIntervalSec == tickIntervalSec &&
            visStartMs - marginMs >= bufferStartMs &&
            visEndMs + marginMs <= bufferEndMs
        ) {
            return cachedTicks
        }

        val bufMarginMs = 24L * 3600L * 1000L
        val targetStartMs = visStartMs - bufMarginMs
        val targetEndMs = visEndMs + bufMarginMs
        val startDay = Instant.ofEpochMilli(targetStartMs).atZone(zoneId).toLocalDate()
        val endDay = Instant.ofEpochMilli(targetEndMs).atZone(zoneId).toLocalDate()
        val useSecondsFormat = tickIntervalSec < 60L
        val fmt = if (useSecondsFormat) TIME_HH_MM_SS else TIME_HH_MM
        val result = ArrayList<CachedMajorTick>(96)

        var dayCursor = startDay
        while (!dayCursor.isAfter(endDay)) {
            val dayStartZdt = dayCursor.atStartOfDay(zoneId)
            val dayStartMs = dayStartZdt.toInstant().toEpochMilli()
            val nextDayMs = dayCursor.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            val firstStep = max(0L, (targetStartMs - marginMs - dayStartMs) / marginMs)
            var tickZdt = dayStartZdt.plusSeconds(firstStep * tickIntervalSec)
            var tickMs = tickZdt.toInstant().toEpochMilli()
            while (tickMs < nextDayMs && tickMs <= targetEndMs + marginMs) {
                if (tickMs >= targetStartMs - marginMs) {
                    val isMidnight = tickZdt.hour == 0 && tickZdt.minute == 0 && tickZdt.second == 0
                    result.add(
                        CachedMajorTick(
                            epochMs = tickMs,
                            isMidnight = isMidnight,
                            label = tickZdt.format(fmt),
                            midnightBadge = if (isMidnight) tickZdt.format(MIDNIGHT_DATE_FMT) else null
                        )
                    )
                }
                tickZdt = tickZdt.plusSeconds(tickIntervalSec)
                tickMs = tickZdt.toInstant().toEpochMilli()
            }
            dayCursor = dayCursor.plusDays(1)
        }

        cachedZoneId = zoneId
        cachedIntervalSec = tickIntervalSec
        bufferStartMs = targetStartMs
        bufferEndMs = targetEndMs
        cachedTicks = result
        return result
    }
}

private class WindowedLayoutCache {
    var itemsRef: List<TimelineDisplayItem>? = null
    var minDrawnDurationMs: Long = -1L
    var windowStartMs: Long = 0L
    var windowEndMs: Long = -1L
    var layoutResult: UnifiedTimelineLayoutResult = UnifiedTimelineLayoutResult()

    fun getOrCompute(
        displayItems: List<TimelineDisplayItem>,
        visStartMs: Long,
        visEndMs: Long,
        pxPerMs: Double,
        minCardHeightPx: Float,
        isPinching: Boolean
    ): UnifiedTimelineLayoutResult {
        if (displayItems.isEmpty() || pxPerMs <= 0.0) {
            itemsRef = displayItems
            layoutResult = UnifiedTimelineLayoutResult()
            return layoutResult
        }

        val minDrawnMs = ceil(minCardHeightPx.toDouble() / pxPerMs).toLong().coerceAtLeast(1L)
        val sameItems = itemsRef === displayItems
        val sameScale = minDrawnMs == minDrawnDurationMs
        val insideBufferedWindow = visStartMs >= windowStartMs && visEndMs <= windowEndMs

        if (sameItems && sameScale && insideBufferedWindow) {
            return layoutResult
        }

        // Keep a consistent 12h buffer even while pinching so entries just outside a narrow
        // window never drop out on pinch start/end and reshuffle card columns.
        val bufferMs = 12L * 3600L * 1000L
        TimelineTraceCounters.onLayoutCacheMiss()
        val sliceStart = visStartMs - bufferMs
        val sliceEnd = visEndMs + bufferMs
        val subset = SpaceBlockEngine.queryDisplayItemsInRange(displayItems, sliceStart, sliceEnd)

        val computed = TimelineEngine.layoutDisplayItems(
            displayItems = subset,
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx,
            alreadySorted = true
        )

        itemsRef = displayItems
        this.minDrawnDurationMs = minDrawnMs
        this.windowStartMs = sliceStart
        this.windowEndMs = sliceEnd
        this.layoutResult = computed
        return computed
    }
}

@Composable
fun TimelineCanvas(
    viewportState: TimelineViewportState,
    displayItems: List<TimelineDisplayItem>,
    actionColorsById: Map<String, Color> = emptyMap(),
    zoneId: ZoneId,
    nowMillisProvider: () -> Long,
    onViewportMeasured: (Float) -> Unit,
    onVisibleHeaderChanged: (topDate: LocalDate, showBackToNow: Boolean) -> Unit,
    onViewportGestureUpdate: (topTimeMs: Long, dpPerSecond: Double, isGestureActive: Boolean) -> Unit,
    onEntryClick: (SpaceEntry) -> Unit,
    onSpaceBlockClick: (SpaceBlock) -> Unit,
    onAmbiguousCandidatesClick: (candidates: List<TimelineRecord>) -> Unit,
    onEmptyTimeClick: ((Long) -> Unit)? = null,
    onAccessibleZoom: (Double) -> Unit,
    onAccessibleScrollFraction: (Double) -> Unit,
    onJumpToNow: () -> Unit,
    backdropState: TimelineBackdropState? = null,
    headerScrollState: TimelineHeaderScrollState? = null,
    highlightedItemId: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current
    val androidViewConfig = remember(context) { android.view.ViewConfiguration.get(context) }
    val flingDecay = remember(density) { splineBasedDecay<Float>(density) }
    val reducedMotion = rememberReducedMotionEnabled()
    val textMeasurer = rememberTextMeasurer(cacheSize = 2048)
    val coroutineScope = rememberCoroutineScope()

    var canvasWidthPx by remember { mutableFloatStateOf(0f) }
    var canvasHeightPx by remember { mutableFloatStateOf(0f) }

    val rulerWidthPx = with(density) { RULER_WIDTH.toPx() }
    val minCardHeightPx = with(density) { MIN_CARD_HEIGHT.toPx() }
    val cardGapPx = with(density) { CARD_HORIZONTAL_GAP.toPx() }
    val minTouchPx = with(density) { 48.dp.toPx() }
    val minLabelGapPx = with(density) { 44.dp.toPx() }
    val laneAreaWidthPx = max(1f, canvasWidthPx - rulerWidthPx)

    // Local high-frequency gesture state: owned by TimelineCanvas during touch, fling, and settle.
    // ViewModel echoes NEVER overwrite these values; only explicit navigation commands
    // (viewportCommandVersion > 0 or pendingJump) may reposition the viewport externally.
    var localTopTimeMs by remember { mutableLongStateOf(viewportState.topTimeMs) }
    var exactTopTimeMs by remember { mutableDoubleStateOf(viewportState.topTimeMs.toDouble()) }
    var localDpPerSecond by remember { mutableDoubleStateOf(viewportState.dpPerSecond) }
    var isGestureActive by remember { mutableStateOf(false) }
    var isFlinging by remember { mutableStateOf(false) }
    var isPinching by remember { mutableStateOf(false) }
    var isProgrammaticJump by remember { mutableStateOf(false) }
    var hasDraggedOrFlung by remember { mutableStateOf(false) }
    var flingToken by remember { mutableLongStateOf(0L) }
    var flingJob by remember { mutableStateOf<Job?>(null) }
    var appliedCommandVersion by remember { mutableLongStateOf(0L) }

    LaunchedEffect(viewportState.viewportCommandVersion) {
        if (viewportState.viewportCommandVersion > appliedCommandVersion) {
            ++flingToken
            flingJob?.cancel()
            flingJob = null
            isFlinging = false
            isProgrammaticJump = false
            isGestureActive = false
            hasDraggedOrFlung = false
            localTopTimeMs = viewportState.topTimeMs
            exactTopTimeMs = viewportState.topTimeMs.toDouble()
            localDpPerSecond = viewportState.dpPerSecond
            appliedCommandVersion = viewportState.viewportCommandVersion
            if (headerScrollState != null) {
                val pxPerMs = (viewportState.dpPerSecond * density.density) / 1000.0
                if (pxPerMs > 0.0 && canvasHeightPx > 0f) {
                    headerScrollState.spanMs = (canvasHeightPx / pxPerMs).roundToLong().coerceAtLeast(60_000L)
                }
                headerScrollState.markExternalJump(viewportState.topTimeMs)
            }
        }
    }

    val latestDisplayItems by rememberUpdatedState(displayItems)
    val latestZoneId by rememberUpdatedState(zoneId)
    val latestCanvasWidthPx by rememberUpdatedState(canvasWidthPx)
    val latestCanvasHeightPx by rememberUpdatedState(canvasHeightPx)
    val latestViewportHeightDp by rememberUpdatedState(canvasHeightPx / density.density)
    val latestOnEmptyTimeClick by rememberUpdatedState(onEmptyTimeClick)

    val latestViewportInitialized by rememberUpdatedState(viewportState.hasInitializedViewport)
    val latestVmTopMs by rememberUpdatedState(viewportState.topTimeMs)
    val latestVmDpSec by rememberUpdatedState(viewportState.dpPerSecond)
    val latestVmCommandVersion by rememberUpdatedState(viewportState.viewportCommandVersion)

    // Handle smooth "Back to now" animated approach (jumping near destination for multi-day gaps)
    val pendingJump = viewportState.pendingJump
    LaunchedEffect(pendingJump?.requestId) {
        val target = pendingJump ?: return@LaunchedEffect
        ++flingToken
        flingJob?.cancel()
        flingJob = null
        isFlinging = false
        isGestureActive = false
        hasDraggedOrFlung = false
        isProgrammaticJump = true
        val startDate = Instant.ofEpochMilli(localTopTimeMs).atZone(latestZoneId).toLocalDate()
        val targetDate = Instant.ofEpochMilli(target.targetTopMs).atZone(latestZoneId).toLocalDate()
        val crossesMultiDays = abs(ChronoUnit.DAYS.between(startDate, targetDate)) > 1L
        if (crossesMultiDays) {
            headerScrollState?.isProgrammaticJump = true
        }
        var completed = false
        try {
            val curPxPerMs = (localDpPerSecond * density.density) / 1000.0
            val heightPx = latestCanvasHeightPx
            val jumpDurationMs = DuospectMotion.effectiveDurationMs(300, reducedMotion)
            if (curPxPerMs > 0.0 && heightPx > 0f && jumpDurationMs > 0) {
                val targetTop = target.targetTopMs
                val deltaMs = targetTop - localTopTimeMs
                val deltaPx = abs(deltaMs.toDouble() * curPxPerMs)
                val maxAnimPx = heightPx * 1.8
                if (deltaPx > maxAnimPx) {
                    val approachMs = ((maxAnimPx * 0.85) / curPxPerMs).roundToLong()
                    localTopTimeMs = if (deltaMs > 0L) targetTop - approachMs else targetTop + approachMs
                    if (!crossesMultiDays) {
                        headerScrollState?.topTimeMs = localTopTimeMs
                    }
                }
                val animStartMs = localTopTimeMs
                val animDeltaMs = targetTop - animStartMs
                if (abs(animDeltaMs) > 0L) {
                    val anim = Animatable(0f)
                    anim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = jumpDurationMs, easing = FastOutSlowInEasing)
                    ) {
                        if (!isProgrammaticJump || isGestureActive) {
                            throw CancellationException("Smooth jump interrupted by user touch")
                        }
                        localTopTimeMs = animStartMs + (animDeltaMs.toDouble() * value).roundToLong()
                        if (!crossesMultiDays) {
                            headerScrollState?.topTimeMs = localTopTimeMs
                        }
                    }
                }
                if (isProgrammaticJump && !isGestureActive) {
                    localTopTimeMs = targetTop
                    exactTopTimeMs = targetTop.toDouble()
                    completed = true
                }
            } else {
                localTopTimeMs = target.targetTopMs
                exactTopTimeMs = target.targetTopMs.toDouble()
                completed = true
            }
        } finally {
            isProgrammaticJump = false
            if (headerScrollState != null) {
                headerScrollState.isProgrammaticJump = false
                headerScrollState.topTimeMs = localTopTimeMs
            }
            if (completed) {
                onViewportGestureUpdate(target.targetTopMs, localDpPerSecond, false)
            }
        }
    }

    val layoutCache = remember { WindowedLayoutCache() }
    val majorTickCache = remember { MajorTickCache() }
    val titleCache = remember(density.density, density.fontScale) {
        LruCache<TitleCacheKey, TextLayoutResult>(2048)
    }
    val timeSummaryCache = remember(zoneId) {
        LruCache<String, String>(2048)
    }
    val rulerLabelCache = remember(density.density, density.fontScale) {
        HashMap<String, TextLayoutResult>(128)
    }

    // Notify active date & contextual "Back to now" visibility ONLY when those discrete values change.
    // "Back to now" uses separate reveal vs dismissal margins to prevent flicker, waits for the
    // initial gesture to settle before revealing, and remains steady through subsequent drags/pinches.
    LaunchedEffect(zoneId) {
        var isBackShown = false
        snapshotFlow {
            val topMs = localTopTimeMs
            val dpSec = localDpPerSecond
            val heightPx = latestCanvasHeightPx
            val active = isGestureActive
            val progJump = isProgrammaticJump
            val topDate = Instant.ofEpochMilli(topMs).atZone(latestZoneId).toLocalDate()
            val showBack = if (heightPx <= 0f) {
                false
            } else {
                val pxPerMs = (dpSec * density.density) / 1000.0
                val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(topMs, pxPerMs, heightPx)
                val spanMs = (visEndMs - topMs).coerceAtLeast(60_000L)
                val revealOutsideMarginMs = (spanMs * 0.08).roundToLong().coerceIn(5L * 60_000L, 30L * 60_000L)
                val dismissInsideMarginMs = (spanMs * 0.12).roundToLong().coerceIn(8L * 60_000L, 45L * 60_000L)
                val nowMs = nowMillisProvider()
                val isOutsideReveal = nowMs < topMs - revealOutsideMarginMs || nowMs > visEndMs + revealOutsideMarginMs
                val isInsideDismiss = nowMs in (topMs + dismissInsideMarginMs)..(visEndMs - dismissInsideMarginMs)
                isBackShown = if (isBackShown) {
                    !isInsideDismiss
                } else {
                    isOutsideReveal && !active && !progJump
                }
                isBackShown
            }
            topDate to showBack
        }
            .distinctUntilChanged()
            .collect { (topDate, showBack) ->
                onVisibleHeaderChanged(topDate, showBack)
            }
    }

    if (backdropState != null) {
        LaunchedEffect(backdropState) {
            snapshotFlow { Triple(localTopTimeMs, localDpPerSecond, latestDisplayItems) }
                .collect {
                    backdropState.contentTick++
                }
        }
    }

    // Notify ViewModel ONLY when gesture settles or buffered window crosses chunk bounds
    LaunchedEffect(Unit) {
        var lastSyncedChunks: Pair<Long, Long>? = null
        snapshotFlow {
            val initialized = latestViewportInitialized
            val pendingCommand = appliedCommandVersion < latestVmCommandVersion
            val active = isGestureActive || isProgrammaticJump
            val topMs = localTopTimeMs
            val dpSec = localDpPerSecond
            val pxPerMs = (dpSec * density.density) / 1000.0
            val endMs = TimelineCoordinateMath.visibleEndTimeMs(topMs, pxPerMs, latestCanvasHeightPx)
            val cStart = DuospectRepository.chunkIndexFor(topMs - DuospectRepository.DEFAULT_BUFFER_MS)
            val cEnd = DuospectRepository.chunkIndexFor(endMs + DuospectRepository.DEFAULT_BUFFER_MS)
            Triple(initialized && !pendingCommand, Triple(topMs, dpSec, active), cStart to cEnd)
        }.collect { (ready, state, chunkRange) ->
            if (!ready || isProgrammaticJump) return@collect
            val (topMs, dpSec, active) = state
            if (!active) {
                lastSyncedChunks = chunkRange
                if (topMs != latestVmTopMs || abs(dpSec - latestVmDpSec) > 1e-9) {
                    onViewportGestureUpdate(topMs, dpSec, false)
                }
            } else {
                val prev = lastSyncedChunks
                if (prev == null || chunkRange.first < prev.first || chunkRange.second > prev.second) {
                    lastSyncedChunks = chunkRange
                    onViewportGestureUpdate(topMs, dpSec, true)
                }
            }
        }
    }

    val noFontPadStyle = remember { PlatformTextStyle(includeFontPadding = false) }
    val rulerLabelStyle = remember {
        TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            color = DuospectColors.TextMuted,
            platformStyle = noFontPadStyle
        )
    }
    val midnightLabelStyle = remember {
        TextStyle(
            fontFamily = PlusJakartaSansFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = DuospectColors.TextSecondary,
            platformStyle = noFontPadStyle
        )
    }
    val titleStyle = remember {
        TextStyle(
            fontFamily = PlusJakartaSansFamily,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            color = DuospectColors.TextPrimary,
            platformStyle = noFontPadStyle
        )
    }
    val secondaryStyle = remember {
        TextStyle(
            fontFamily = PlusJakartaSansFamily,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            color = DuospectColors.TextSecondary,
            platformStyle = noFontPadStyle
        )
    }
    val valueStyle = remember {
        TextStyle(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            color = DuospectColors.TextSecondary,
            platformStyle = noFontPadStyle
        )
    }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 7f), 0f) }
    val prospectStroke = remember(dashEffect) { Stroke(width = with(density) { 1.2.dp.toPx() }, pathEffect = dashEffect) }
    val retrospectStroke = remember { Stroke(width = with(density) { 1.dp.toPx() }) }
    val blockStroke = remember { Stroke(width = with(density) { 1.5.dp.toPx() }) }
    val zeroProspectStroke = remember { Stroke(width = with(density) { 1.4.dp.toPx() }) }
    val highlightStroke = remember { Stroke(width = with(density) { 2.5.dp.toPx() }) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .then(
                if (backdropState != null) {
                    Modifier
                        .onGloballyPositioned { coords ->
                            backdropState.originInRoot = coords.positionInRoot()
                        }
                        .drawWithContent {
                            if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                                backdropState.graphicsLayer.record {
                                    this@drawWithContent.drawContent()
                                }
                                drawLayer(backdropState.graphicsLayer)
                            } else {
                                drawContent()
                            }
                        }
                } else {
                    Modifier
                }
            )
            .onSizeChanged { size ->
                canvasWidthPx = size.width.toFloat()
                canvasHeightPx = size.height.toFloat()
                if (headerScrollState != null && size.height > 0) {
                    val curPxPerMs = (localDpPerSecond * density.density) / 1000.0
                    if (curPxPerMs > 0.0) {
                        headerScrollState.spanMs = (size.height / curPxPerMs).roundToLong().coerceAtLeast(60_000L)
                    }
                    headerScrollState.topTimeMs = localTopTimeMs
                }
                onViewportMeasured(size.height / density.density)
            }
            .testTag("timeline_canvas")
            .semantics {
                contentDescription = "Continuous zoomable timeline"
                customActions = listOf(
                    CustomAccessibilityAction("Zoom in") {
                        onAccessibleZoom(1.25)
                        true
                    },
                    CustomAccessibilityAction("Zoom out") {
                        onAccessibleZoom(0.8)
                        true
                    },
                    CustomAccessibilityAction("Scroll earlier") {
                        onAccessibleScrollFraction(-0.5)
                        true
                    },
                    CustomAccessibilityAction("Scroll later") {
                        onAccessibleScrollFraction(0.5)
                        true
                    },
                    CustomAccessibilityAction("Back to now") {
                        onJumpToNow()
                        true
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val wasFlinging = isFlinging || (flingJob?.isActive == true)
                    ++flingToken
                    flingJob?.cancel()
                    flingJob = null
                    isFlinging = false
                    isProgrammaticJump = false
                    isGestureActive = true
                    isPinching = false
                    hasDraggedOrFlung = wasFlinging
                    headerScrollState?.apply {
                        isFlinging = false
                        flingCrossedMultiDays = false
                        isProgrammaticJump = false
                    }

                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var prevPositions = mapOf(down.id to down.position)
                    exactTopTimeMs = localTopTimeMs.toDouble()
                    var totalMoved = 0f
                    var multiTouchSeen = false
                    var lastTapPosition = down.position
                    var activeSinglePointerId: PointerId? = down.id
                    var postPinchSingleMoved = false
                    var lastSingleMoveTimeMs = down.uptimeMillis
                    var liftUptimeMs = down.uptimeMillis

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.isEmpty()) {
                            liftUptimeMs = event.changes.firstOrNull { it.id == activeSinglePointerId }?.uptimeMillis
                                ?: event.changes.maxOfOrNull { it.uptimeMillis }
                                ?: liftUptimeMs
                            break
                        }

                        if (pressedChanges.size > 1) {
                            multiTouchSeen = true
                            isPinching = true
                            hasDraggedOrFlung = true
                            activeSinglePointerId = null
                            postPinchSingleMoved = false
                        } else {
                            isPinching = false
                            val single = pressedChanges.first()
                            if (activeSinglePointerId != single.id) {
                                // Clean 2->1 finger transition: reset velocity tracking so pinch centroid shifts
                                // never inject fake release velocity.
                                velocityTracker.resetTracking()
                                activeSinglePointerId = single.id
                                lastSingleMoveTimeMs = single.uptimeMillis
                            }
                            velocityTracker.addPosition(single.uptimeMillis, single.position)
                            lastTapPosition = single.position
                        }

                        // Compute pan and zoom strictly from pointers that were pressed in BOTH
                        // the previous and current event so ACTION_POINTER_DOWN / ACTION_POINTER_UP
                        // never inject a phantom centroid jump or scale jump.
                        val commonChanges = pressedChanges.filter { it.id in prevPositions }
                        var commonDx = 0f
                        var commonDy = 0f
                        var prevCommonCentroidY = 0f
                        var currCommonCentroidY = 0f
                        var zoomFactor = 1.0

                        if (commonChanges.isNotEmpty()) {
                            var sumPrevX = 0.0
                            var sumPrevY = 0.0
                            var sumCurrX = 0.0
                            var sumCurrY = 0.0
                            for (c in commonChanges) {
                                val p = prevPositions[c.id]!!
                                sumPrevX += p.x
                                sumPrevY += p.y
                                sumCurrX += c.position.x
                                sumCurrY += c.position.y
                            }
                            val inv = 1.0 / commonChanges.size.toDouble()
                            val prevCentroidX = sumPrevX * inv
                            val prevCentroidY = sumPrevY * inv
                            val currCentroidX = sumCurrX * inv
                            val currCentroidY = sumCurrY * inv
                            prevCommonCentroidY = prevCentroidY.toFloat()
                            currCommonCentroidY = currCentroidY.toFloat()
                            commonDx = (currCentroidX - prevCentroidX).toFloat()
                            commonDy = (currCentroidY - prevCentroidY).toFloat()

                            if (commonChanges.size >= 2) {
                                var prevDistSum = 0.0
                                var currDistSum = 0.0
                                for (c in commonChanges) {
                                    val p = prevPositions[c.id]!!
                                    val pdx = p.x - prevCentroidX
                                    val pdy = p.y - prevCentroidY
                                    prevDistSum += sqrt(pdx * pdx + pdy * pdy)
                                    val cdx = c.position.x - currCentroidX
                                    val cdy = c.position.y - currCentroidY
                                    currDistSum += sqrt(cdx * cdx + cdy * cdy)
                                }
                                if (prevDistSum > 2.0 && currDistSum > 2.0) {
                                    zoomFactor = currDistSum / prevDistSum
                                }
                            }
                        }

                        val moveDist = sqrt(commonDx * commonDx + commonDy * commonDy)
                        totalMoved += moveDist
                        if (pressedChanges.size == 1 && moveDist > 1.0f) {
                            lastSingleMoveTimeMs = pressedChanges.first().uptimeMillis
                            if (multiTouchSeen) {
                                postPinchSingleMoved = true
                            }
                        }

                        val hasSignificantMove = multiTouchSeen || totalMoved > viewConfig.touchSlop
                        if (hasSignificantMove && commonChanges.isNotEmpty()) {
                            hasDraggedOrFlung = true
                            val vpHeightDp = latestViewportHeightDp.coerceAtLeast(120f)
                            val minDp = TimelineCoordinateMath.minDpPerSecond(vpHeightDp)
                            val maxDp = TimelineCoordinateMath.maxDpPerSecond(vpHeightDp)

                            val oldPxPerMs = (localDpPerSecond * density.density) / 1000.0
                            val nextDp = if (commonChanges.size >= 2 && zoomFactor != 1.0) {
                                (localDpPerSecond * zoomFactor).coerceIn(minDp, maxDp)
                            } else {
                                localDpPerSecond
                            }
                            val newPxPerMs = (nextDp * density.density) / 1000.0

                            // Anchor the timestamp under the gesture midpoint using the clamped scale
                            val nextExactTop = TimelineCoordinateMath.zoomAndPanTopTimeMsExact(
                                oldTopTimeMs = exactTopTimeMs,
                                oldPxPerMs = oldPxPerMs,
                                newPxPerMs = newPxPerMs,
                                prevAnchorY = prevCommonCentroidY,
                                currAnchorY = currCommonCentroidY
                            )

                            exactTopTimeMs = nextExactTop
                            localTopTimeMs = nextExactTop.roundToLong()
                            localDpPerSecond = nextDp
                            if (headerScrollState != null) {
                                headerScrollState.topTimeMs = localTopTimeMs
                                if (newPxPerMs > 0.0 && latestCanvasHeightPx > 0f) {
                                    headerScrollState.spanMs = (latestCanvasHeightPx / newPxPerMs).roundToLong().coerceAtLeast(60_000L)
                                }
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }

                        prevPositions = pressedChanges.associate { it.id to it.position }
                    }

                    isPinching = false

                    val canTap = !wasFlinging && !multiTouchSeen && totalMoved <= viewConfig.touchSlop
                    val canFling = (!multiTouchSeen && totalMoved > viewConfig.touchSlop) ||
                        (multiTouchSeen && postPinchSingleMoved)
                    val pausedBeforeRelease = (liftUptimeMs - lastSingleMoveTimeMs) >= 70L

                    if (canTap) {
                        isGestureActive = false
                        hasDraggedOrFlung = false
                        val curPxPerMs = (localDpPerSecond * density.density) / 1000.0
                        val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(
                            localTopTimeMs,
                            curPxPerMs,
                            latestCanvasHeightPx
                        )
                        val curLaneWidth = max(1f, latestCanvasWidthPx - rulerWidthPx)
                        val currentLayout = layoutCache.getOrCompute(
                            displayItems = latestDisplayItems,
                            visStartMs = localTopTimeMs,
                            visEndMs = visEndMs,
                            pxPerMs = curPxPerMs,
                            minCardHeightPx = minCardHeightPx,
                            isPinching = false
                        )
                        val hit = TimelineEngine.hitTestDisplayItems(
                            layout = currentLayout,
                            tapX = lastTapPosition.x,
                            tapY = lastTapPosition.y,
                            rulerWidthPx = rulerWidthPx,
                            laneAreaWidthPx = curLaneWidth,
                            cardHorizontalGapPx = cardGapPx,
                            topTimeMs = localTopTimeMs,
                            pxPerMs = curPxPerMs,
                            minTouchPx = minTouchPx
                        )
                        when (hit) {
                            is DisplayHitTarget.SingleItem -> when (val item = hit.placed.item) {
                                is TimelineDisplayItem.Entry -> onEntryClick(item.record.spaceEntry)
                                is TimelineDisplayItem.Block -> onSpaceBlockClick(item.block)
                            }

                            is DisplayHitTarget.AmbiguousItems -> {
                                val entryCandidates = hit.candidates.flatMap { placed ->
                                    when (val item = placed.item) {
                                        is TimelineDisplayItem.Entry -> listOf(item.record)
                                        is TimelineDisplayItem.Block -> item.block.records
                                    }
                                }.distinctBy { it.spaceEntry.entry.id }
                                if (hit.candidates.size == 1 && hit.candidates[0].item is TimelineDisplayItem.Block) {
                                    onSpaceBlockClick((hit.candidates[0].item as TimelineDisplayItem.Block).block)
                                } else if (entryCandidates.size == 1 && hit.candidates.all { it.item is TimelineDisplayItem.Entry }) {
                                    onEntryClick(entryCandidates[0].spaceEntry)
                                } else if (entryCandidates.isNotEmpty()) {
                                    onAmbiguousCandidatesClick(entryCandidates)
                                }
                            }

                            null -> {
                                if (curPxPerMs > 0.0) {
                                    val tappedMs = TimelineCoordinateMath.yToTimeMs(
                                        yPx = lastTapPosition.y,
                                        topTimeMs = localTopTimeMs,
                                        pxPerMs = curPxPerMs
                                    )
                                    latestOnEmptyTimeClick?.invoke(tappedMs)
                                }
                            }
                        }
                    } else if (canFling && !pausedBeforeRelease) {
                        val maxFlingVel = androidViewConfig.scaledMaximumFlingVelocity.toFloat().coerceAtLeast(4000f)
                        val minFlingVel = androidViewConfig.scaledMinimumFlingVelocity.toFloat().coerceAtLeast(120f)
                        val velY = velocityTracker.calculateVelocity(Velocity(maxFlingVel, maxFlingVel)).y
                        if (abs(velY) > minFlingVel) {
                            val myToken = ++flingToken
                            isFlinging = true
                            hasDraggedOrFlung = true
                            val flingStartDate = Instant.ofEpochMilli(localTopTimeMs).atZone(latestZoneId).toLocalDate()
                            headerScrollState?.apply {
                                isFlinging = true
                                flingCrossedMultiDays = false
                            }
                            val launched = coroutineScope.launch {
                                try {
                                    val animY = Animatable(0f)
                                    var lastAnimY = 0f
                                    animY.animateDecay(velY, flingDecay) {
                                        if (flingToken != myToken) return@animateDecay
                                        val dy = value - lastAnimY
                                        lastAnimY = value
                                        val curPxPerMs = (localDpPerSecond * density.density) / 1000.0
                                        if (curPxPerMs > 0.0) {
                                            exactTopTimeMs -= (dy.toDouble() / curPxPerMs)
                                            localTopTimeMs = exactTopTimeMs.roundToLong()
                                            if (headerScrollState != null) {
                                                headerScrollState.topTimeMs = localTopTimeMs
                                                val curDate = Instant.ofEpochMilli(localTopTimeMs)
                                                    .atZone(latestZoneId)
                                                    .toLocalDate()
                                                if (abs(ChronoUnit.DAYS.between(flingStartDate, curDate)) > 1L) {
                                                    headerScrollState.flingCrossedMultiDays = true
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    if (flingToken == myToken) {
                                        flingJob = null
                                        isFlinging = false
                                        isGestureActive = false
                                        hasDraggedOrFlung = false
                                        headerScrollState?.apply {
                                            isFlinging = false
                                            flingCrossedMultiDays = false
                                            topTimeMs = localTopTimeMs
                                        }
                                    }
                                }
                            }
                            if (flingToken == myToken) {
                                flingJob = launched
                            } else {
                                launched.cancel()
                            }
                        } else {
                            isGestureActive = false
                            hasDraggedOrFlung = false
                        }
                    } else {
                        isGestureActive = false
                        hasDraggedOrFlung = false
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val curDpPerSec = localDpPerSecond
            val curPxPerSec = curDpPerSec * density.density
            val curPxPerMs = curPxPerSec / 1000.0
            if (curPxPerMs <= 0.0) return@Canvas

            val topMs = localTopTimeMs
            val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(topMs, curPxPerMs, size.height)
            val curLaneAreaW = max(1f, size.width - rulerWidthPx)

            val layout = layoutCache.getOrCompute(
                displayItems = displayItems,
                visStartMs = topMs,
                visEndMs = visEndMs,
                pxPerMs = curPxPerMs,
                minCardHeightPx = minCardHeightPx,
                isPinching = isPinching
            )
            if (TimelineTraceCounters.enabled) {
                val visibleCards = layout.items
                    .filter { it.drawnEndMs >= topMs && it.drawnStartMs <= visEndMs }
                    .map {
                        com.example.domain.RenderedCardPlacement(
                            id = it.item.id,
                            columnIndex = it.columnIndex,
                            columnCount = it.columnCount,
                            leftFraction = it.leftFraction,
                            rightFraction = it.rightFraction
                        )
                    }
                TimelineTraceCounters.onRenderFrame(topMs, curDpPerSec, isGestureActive, visibleCards)
            }

            val tickIntervalSec = TimelineCoordinateMath.chooseRulerIntervalSeconds(curPxPerSec, minLabelGapPx)
            val tickIntervalMs = tickIntervalSec * 1000L
            val allCachedTicks = majorTickCache.getTicks(
                zoneId = zoneId,
                tickIntervalSec = tickIntervalSec,
                visStartMs = topMs,
                visEndMs = visEndMs
            )
            var tickStartIdx = allCachedTicks.binarySearch { tick ->
                tick.epochMs.compareTo(topMs - tickIntervalMs)
            }
            if (tickStartIdx < 0) tickStartIdx = -tickStartIdx - 1
            var tickEndIdx = tickStartIdx
            while (tickEndIdx < allCachedTicks.size && allCachedTicks[tickEndIdx].epochMs <= visEndMs + tickIntervalMs) {
                tickEndIdx++
            }

            val cornerRadiusPx = 6.dp.toPx()
            val dotRadiusPx = 3.dp.toPx()
            val cardPadH = 6.dp.toPx()
            val cardPadV = 3.dp.toPx()
            val hairlineStrokePx = 1.dp.toPx()
            val midnightStrokePx = 1.5.dp.toPx()
            val minorStrokePx = 0.75.dp.toPx()
            val minGridGapForHalf = 18.dp.toPx()

            clipRect(left = rulerWidthPx, top = 0f, right = size.width, bottom = size.height) {
                val drawHalfSubTicks = tickIntervalSec >= 60L && (tickIntervalSec * 0.5 * curPxPerSec) >= minGridGapForHalf
                val halfStepMs = tickIntervalMs / 2L

                for (ti in tickStartIdx until tickEndIdx) {
                    val tick = allCachedTicks[ti]
                    val tickMs = tick.epochMs
                    val y = TimelineCoordinateMath.timeToY(tickMs, topMs, curPxPerMs)
                    if (y in -4f..(size.height + 4f)) {
                        drawLine(
                            color = if (tick.isMidnight) DuospectColors.BorderMuted else DuospectColors.Hairline,
                            start = Offset(rulerWidthPx, y),
                            end = Offset(size.width, y),
                            strokeWidth = if (tick.isMidnight) midnightStrokePx else hairlineStrokePx
                        )
                    }
                    if (drawHalfSubTicks) {
                        val subMs = tickMs + halfStepMs
                        if (subMs in topMs..visEndMs) {
                            val subY = TimelineCoordinateMath.timeToY(subMs, topMs, curPxPerMs)
                            drawLine(
                                color = DuospectColors.Hairline.copy(alpha = 0.45f),
                                start = Offset(rulerWidthPx, subY),
                                end = Offset(size.width, subY),
                                strokeWidth = minorStrokePx
                            )
                        }
                    }
                }

                // Draw EVERY item anchored at exact startMs using shared visible card geometry
                for (placed in layout.items) {
                    if (placed.drawnStartMs > visEndMs) break
                    if (placed.drawnEndMs < topMs) continue

                    val rect = TimelineEngine.computeCardRect(
                        placed = placed,
                        rulerWidthPx = rulerWidthPx,
                        laneAreaWidthPx = curLaneAreaW,
                        cardHorizontalGapPx = cardGapPx,
                        topTimeMs = topMs,
                        pxPerMs = curPxPerMs
                    )
                    val left = rect.left
                    val cardWidth = rect.width
                    val startY = rect.top
                    val drawnEndY = rect.bottom
                    val realHeight = rect.height

                    val drawTop = max(startY, -24f)
                    val drawBottom = min(drawnEndY, size.height + 24f)
                    val drawHeight = max(1f, drawBottom - drawTop)

                    when (val item = placed.item) {
                        is TimelineDisplayItem.Entry -> {
                            val rec = item.record
                            val entry = rec.spaceEntry.entry
                            val isProspect = entry.mode == EntryMode.PROSPECT
                            val palette = ActionColorHelper.computeCardPalette(
                                actionColor = actionColorsById[entry.action_id],
                                isProspect = isProspect
                            )

                            drawRoundRect(
                                color = palette.fillColor,
                                topLeft = Offset(left, drawTop),
                                size = Size(cardWidth, drawHeight),
                                cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                            )

                            var accentOffsetPx = 0f
                            val accentBarColor = palette.accentBarColor
                            if (accentBarColor != null && cardWidth >= 6.dp.toPx() && drawHeight >= 4f) {
                                val barW = min(
                                    if (isProspect) 2.5.dp.toPx() else 3.5.dp.toPx(),
                                    cardWidth * 0.22f
                                )
                                val barInsetX = min(2.dp.toPx(), cardWidth * 0.08f)
                                val barInsetY = min(2.5.dp.toPx(), drawHeight * 0.16f)
                                val barH = max(2f, drawHeight - barInsetY * 2f)
                                drawRoundRect(
                                    color = accentBarColor,
                                    topLeft = Offset(left + barInsetX, drawTop + barInsetY),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                                )
                                accentOffsetPx = barInsetX + barW
                            }

                            drawRoundRect(
                                color = palette.borderColor,
                                topLeft = Offset(left, drawTop),
                                size = Size(cardWidth, drawHeight),
                                cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                                style = if (isProspect) prospectStroke else retrospectStroke
                            )
                            if (highlightedItemId == item.id) {
                                drawRoundRect(
                                    color = DuospectColors.BorderContrast,
                                    topLeft = Offset(left, drawTop),
                                    size = Size(cardWidth, drawHeight),
                                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                                    style = highlightStroke
                                )
                            }

                            val effectivePadH = min(cardPadH, cardWidth * 0.16f)
                            val contentStartX = left + max(effectivePadH, accentOffsetPx + min(4.dp.toPx(), cardWidth * 0.1f))
                            var textLeftOffset = contentStartX
                            if (rec.isZeroDuration) {
                                val effectiveDotR = min(dotRadiusPx, cardWidth * 0.22f)
                                if (effectiveDotR >= 1.2f) {
                                    val dotCenterX = contentStartX + effectiveDotR
                                    val dotCenterY = startY + realHeight / 2f
                                    if (isProspect) {
                                        drawCircle(
                                            color = DuospectColors.Background,
                                            radius = effectiveDotR,
                                            center = Offset(dotCenterX, dotCenterY)
                                        )
                                        drawCircle(
                                            color = palette.dotColor,
                                            radius = effectiveDotR,
                                            center = Offset(dotCenterX, dotCenterY),
                                            style = zeroProspectStroke
                                        )
                                    } else {
                                        drawCircle(
                                            color = palette.dotColor,
                                            radius = effectiveDotR,
                                            center = Offset(dotCenterX, dotCenterY),
                                            style = Fill
                                        )
                                    }
                                    textLeftOffset = dotCenterX + effectiveDotR + min(5.dp.toPx(), cardWidth * 0.12f)
                                }
                            }

                            val textMaxWidth = ((left + cardWidth - effectivePadH) - textLeftOffset).roundToInt()
                            if (textMaxWidth >= 14.dp.toPx()) {
                                val title = entry.label?.takeIf { it.isNotBlank() } ?: entry.action_name ?: "Entry"
                                val titleLayout = measureCached(
                                    cache = titleCache,
                                    textMeasurer = textMeasurer,
                                    text = title,
                                    style = titleStyle,
                                    maxWidthPx = textMaxWidth,
                                    styleBucket = 0
                                )
                                val titleHeight = titleLayout.size.height.toFloat()
                                val visibleChars = titleLayout.getLineEnd(0, visibleEnd = true)
                                val rendersOnlyEllipsis = titleLayout.hasVisualOverflow && visibleChars <= 2

                                if (!rendersOnlyEllipsis) {
                                    val isCompactCard = realHeight <= minCardHeightPx + 4.dp.toPx()
                                    val titleTop = when {
                                        startY < 0f -> min(6.dp.toPx(), max(cardPadV, drawnEndY - titleHeight - cardPadV))
                                        isCompactCard -> startY + max(1f, (realHeight - titleHeight) / 2f)
                                        else -> startY + cardPadV
                                    }

                                    if (titleTop + titleHeight <= drawnEndY - 1.dp.toPx() && titleTop < size.height) {
                                        drawText(
                                            textLayoutResult = titleLayout,
                                            color = palette.titleColor,
                                            topLeft = Offset(textLeftOffset, titleTop)
                                        )

                                        val realHeightDp = realHeight / density.density
                                        val nextY = titleTop + titleHeight + 2.dp.toPx()
                                        if (realHeightDp >= 42f && nextY + 13.dp.toPx() <= drawnEndY - cardPadV) {
                                            val timeStr = cachedEntryTimeSummary(timeSummaryCache, rec, zoneId)
                                            val secText = "${rec.spaceEntry.spaceName} · $timeStr"
                                            val secLayout = measureCached(
                                                cache = titleCache,
                                                textMeasurer = textMeasurer,
                                                text = secText,
                                                style = secondaryStyle,
                                                maxWidthPx = textMaxWidth,
                                                styleBucket = 1
                                            )
                                            val secChars = secLayout.getLineEnd(0, visibleEnd = true)
                                            if (!(secLayout.hasVisualOverflow && secChars <= 2)) {
                                                drawText(
                                                    textLayoutResult = secLayout,
                                                    color = palette.secondaryColor,
                                                    topLeft = Offset(textLeftOffset, nextY)
                                                )

                                                val thirdY = nextY + secLayout.size.height + 2.dp.toPx()
                                                if (realHeightDp >= 62f && thirdY + 13.dp.toPx() <= drawnEndY - cardPadV) {
                                                    val vText = buildValueUnitText(entry.value, entry.action_unit)
                                                    if (vText.isNotEmpty()) {
                                                        val valLayout = measureCached(
                                                            cache = titleCache,
                                                            textMeasurer = textMeasurer,
                                                            text = vText,
                                                            style = valueStyle,
                                                            maxWidthPx = textMaxWidth,
                                                            styleBucket = 2
                                                        )
                                                        if (!(valLayout.hasVisualOverflow && valLayout.getLineEnd(0, true) <= 2)) {
                                                            drawText(
                                                                textLayoutResult = valLayout,
                                                                color = palette.secondaryColor,
                                                                topLeft = Offset(textLeftOffset, thirdY)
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

                        is TimelineDisplayItem.Block -> {
                            val block = item.block
                            // Consistent monochrome Space block treatment (no Action colors)
                            drawRoundRect(
                                color = BLOCK_FILL_COLOR,
                                topLeft = Offset(left, drawTop),
                                size = Size(cardWidth, drawHeight),
                                cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                            )

                            // Distinct double-bar Space emblem along the left edge
                            var emblemEndOffset = 0f
                            if (cardWidth >= 10.dp.toPx() && drawHeight >= 6f) {
                                val barW = min(2.dp.toPx(), cardWidth * 0.1f)
                                val barGap = min(1.5.dp.toPx(), cardWidth * 0.06f)
                                val barInsetX = min(3.dp.toPx(), cardWidth * 0.08f)
                                val barInsetY = min(3.dp.toPx(), drawHeight * 0.16f)
                                val barH = max(2f, drawHeight - barInsetY * 2f)
                                drawRoundRect(
                                    color = BLOCK_BADGE_COLOR,
                                    topLeft = Offset(left + barInsetX, drawTop + barInsetY),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                                )
                                drawRoundRect(
                                    color = BLOCK_BORDER_COLOR,
                                    topLeft = Offset(left + barInsetX + barW + barGap, drawTop + barInsetY),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                                )
                                emblemEndOffset = barInsetX + barW * 2f + barGap
                            }

                            drawRoundRect(
                                color = BLOCK_BORDER_COLOR,
                                topLeft = Offset(left, drawTop),
                                size = Size(cardWidth, drawHeight),
                                cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                                style = blockStroke
                            )
                            if (highlightedItemId == item.id) {
                                drawRoundRect(
                                    color = DuospectColors.BorderContrast,
                                    topLeft = Offset(left, drawTop),
                                    size = Size(cardWidth, drawHeight),
                                    cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                                    style = highlightStroke
                                )
                            }

                            val effectivePadH = min(cardPadH, cardWidth * 0.16f)
                            val contentStartX = left + max(effectivePadH, emblemEndOffset + min(5.dp.toPx(), cardWidth * 0.12f))
                            var textLeftOffset = contentStartX

                            if (block.isZeroDuration) {
                                val effectiveDotR = min(dotRadiusPx, cardWidth * 0.22f)
                                if (effectiveDotR >= 1.2f) {
                                    val dotCenterX = contentStartX + effectiveDotR
                                    val dotCenterY = startY + realHeight / 2f
                                    drawCircle(
                                        color = BLOCK_BADGE_COLOR,
                                        radius = effectiveDotR,
                                        center = Offset(dotCenterX, dotCenterY),
                                        style = Fill
                                    )
                                    textLeftOffset = dotCenterX + effectiveDotR + min(5.dp.toPx(), cardWidth * 0.12f)
                                }
                            }

                            val textMaxWidth = ((left + cardWidth - effectivePadH) - textLeftOffset).roundToInt()
                            if (textMaxWidth >= 14.dp.toPx()) {
                                val titleLayout = measureCached(
                                    cache = titleCache,
                                    textMeasurer = textMeasurer,
                                    text = block.spaceName,
                                    style = titleStyle,
                                    maxWidthPx = textMaxWidth,
                                    styleBucket = 0
                                )
                                val titleHeight = titleLayout.size.height.toFloat()
                                val visibleChars = titleLayout.getLineEnd(0, visibleEnd = true)
                                val rendersOnlyEllipsis = titleLayout.hasVisualOverflow && visibleChars <= 2

                                if (!rendersOnlyEllipsis) {
                                    val isCompactCard = realHeight <= minCardHeightPx + 4.dp.toPx()
                                    val titleTop = when {
                                        startY < 0f -> min(6.dp.toPx(), max(cardPadV, drawnEndY - titleHeight - cardPadV))
                                        isCompactCard -> startY + max(1f, (realHeight - titleHeight) / 2f)
                                        else -> startY + cardPadV
                                    }

                                    if (titleTop + titleHeight <= drawnEndY - 1.dp.toPx() && titleTop < size.height) {
                                        drawText(
                                            textLayoutResult = titleLayout,
                                            color = DuospectColors.TextPrimary,
                                            topLeft = Offset(textLeftOffset, titleTop)
                                        )

                                        val realHeightDp = realHeight / density.density
                                        val nextY = titleTop + titleHeight + 2.dp.toPx()
                                        if (realHeightDp >= 42f && nextY + 13.dp.toPx() <= drawnEndY - cardPadV) {
                                            val timeStr = cachedBlockTimeSummary(timeSummaryCache, block, zoneId)
                                            val countLabel = if (block.records.size == 1) "1 entry" else "${block.records.size} entries"
                                            val secText = "$timeStr · $countLabel"
                                            val secLayout = measureCached(
                                                cache = titleCache,
                                                textMeasurer = textMeasurer,
                                                text = secText,
                                                style = secondaryStyle,
                                                maxWidthPx = textMaxWidth,
                                                styleBucket = 1
                                            )
                                            val secChars = secLayout.getLineEnd(0, visibleEnd = true)
                                            if (!(secLayout.hasVisualOverflow && secChars <= 2)) {
                                                drawText(
                                                    textLayoutResult = secLayout,
                                                    color = DuospectColors.TextSecondary,
                                                    topLeft = Offset(textLeftOffset, nextY)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Draw current time ("now") hairline
                val nowMs = nowMillisProvider()
                if (nowMs in topMs..visEndMs) {
                    val nowY = TimelineCoordinateMath.timeToY(nowMs, topMs, curPxPerMs)
                    drawLine(
                        color = DuospectColors.BorderContrast,
                        start = Offset(rulerWidthPx, nowY),
                        end = Offset(size.width, nowY),
                        strokeWidth = midnightStrokePx
                    )
                    drawCircle(
                        color = DuospectColors.BorderContrast,
                        radius = 3.dp.toPx(),
                        center = Offset(rulerWidthPx + 3.dp.toPx(), nowY)
                    )
                }
            }

            // Pinned Left Time Ruler
            drawRect(
                color = DuospectColors.Background,
                topLeft = Offset.Zero,
                size = Size(rulerWidthPx, size.height)
            )
            drawLine(
                color = DuospectColors.Hairline,
                start = Offset(rulerWidthPx, 0f),
                end = Offset(rulerWidthPx, size.height),
                strokeWidth = hairlineStrokePx
            )

            clipRect(left = 0f, top = 0f, right = rulerWidthPx, bottom = size.height) {
                val leftPad = 6.dp.toPx()
                for (ti in tickStartIdx until tickEndIdx) {
                    val tick = allCachedTicks[ti]
                    val y = TimelineCoordinateMath.timeToY(tick.epochMs, topMs, curPxPerMs)
                    val label = tick.label
                    val layoutRes = rulerLabelCache.getOrPut(label) {
                        if (rulerLabelCache.size > 256) rulerLabelCache.clear()
                        TimelineTraceCounters.onTextMeasurement()
                        textMeasurer.measure(text = label, style = rulerLabelStyle, maxLines = 1)
                    }
                    val labelY = y + 3.dp.toPx()
                    if (labelY + layoutRes.size.height >= 0f && labelY <= size.height) {
                        drawText(layoutRes, topLeft = Offset(leftPad, labelY))
                        val dateBadge = tick.midnightBadge
                        if (dateBadge != null) {
                            val dateLayout = rulerLabelCache.getOrPut("d:$dateBadge") {
                                TimelineTraceCounters.onTextMeasurement()
                                textMeasurer.measure(text = dateBadge, style = midnightLabelStyle, maxLines = 1)
                            }
                            val badgeY = labelY + layoutRes.size.height + 1.dp.toPx()
                            if (badgeY + dateLayout.size.height <= size.height) {
                                drawText(dateLayout, topLeft = Offset(leftPad, badgeY))
                            }
                        }
                    }
                }
            }
        }

        // Settled-state semantic overlay: active when idle so TalkBack & UI tests can inspect and click
        // every visible entry or Space block individually, while incurring ZERO measure/layout work during gestures.
        if (!hasDraggedOrFlung && !isFlinging && !isProgrammaticJump && canvasWidthPx > 0f && canvasHeightPx > 0f) {
            val pxPerMs = (localDpPerSecond * density.density) / 1000.0
            val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(localTopTimeMs, pxPerMs, canvasHeightPx)
            val settledLayout = layoutCache.getOrCompute(
                displayItems = displayItems,
                visStartMs = localTopTimeMs,
                visEndMs = visEndMs,
                pxPerMs = pxPerMs,
                minCardHeightPx = minCardHeightPx,
                isPinching = false
            )
            SettledDisplaySemanticsOverlay(
                layout = settledLayout,
                zoneId = zoneId,
                timeSummaryCache = timeSummaryCache,
                topTimeMs = localTopTimeMs,
                visibleEndMs = visEndMs,
                pxPerMs = pxPerMs,
                rulerWidthPx = rulerWidthPx,
                laneAreaWidthPx = laneAreaWidthPx,
                cardGapPx = cardGapPx,
                minTouchPx = minTouchPx,
                onEntryClick = onEntryClick,
                onSpaceBlockClick = onSpaceBlockClick
            )
        }
    }
}

private fun measureCached(
    cache: LruCache<TitleCacheKey, TextLayoutResult>,
    textMeasurer: TextMeasurer,
    text: String,
    style: TextStyle,
    maxWidthPx: Int,
    styleBucket: Int
): TextLayoutResult {
    val key = TitleCacheKey(text, maxWidthPx, styleBucket)
    cache.get(key)?.let { return it }
    TimelineTraceCounters.onTextMeasurement()
    val measured = textMeasurer.measure(
        text = text,
        style = style,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = maxWidthPx)
    )
    cache.put(key, measured)
    return measured
}

@Composable
private fun SettledDisplaySemanticsOverlay(
    layout: UnifiedTimelineLayoutResult,
    zoneId: ZoneId,
    timeSummaryCache: LruCache<String, String>,
    topTimeMs: Long,
    visibleEndMs: Long,
    pxPerMs: Double,
    rulerWidthPx: Float,
    laneAreaWidthPx: Float,
    cardGapPx: Float,
    minTouchPx: Float,
    onEntryClick: (SpaceEntry) -> Unit,
    onSpaceBlockClick: (SpaceBlock) -> Unit
) {
    val visibleItems = remember(layout, topTimeMs, visibleEndMs) {
        layout.items.filter { it.drawnEndMs >= topTimeMs && it.drawnStartMs <= visibleEndMs }
    }

    Layout(
        content = {
            for (placed in visibleItems) {
                when (val item = placed.item) {
                    is TimelineDisplayItem.Entry -> {
                        val rec = item.record
                        val entry = rec.spaceEntry.entry
                        androidx.compose.runtime.key("e_${entry.id}") {
                            val title = entry.label?.takeIf { it.isNotBlank() } ?: entry.action_name ?: "Entry"
                            val timeStr = cachedEntryTimeSummary(timeSummaryCache, rec, zoneId)
                            val valueUnit = buildValueUnitText(entry.value, entry.action_unit)
                            val a11yDesc = buildString {
                                append(title)
                                append(", ")
                                append(entry.mode.displayLabel)
                                append(", space ")
                                append(rec.spaceEntry.spaceName)
                                append(", ")
                                append(timeStr)
                                if (valueUnit.isNotEmpty()) {
                                    append(", ")
                                    append(valueUnit)
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .testTag("timeline_entry_${entry.id}")
                                    .semantics {
                                        contentDescription = a11yDesc
                                        onClick(label = "Open entry details") {
                                            onEntryClick(rec.spaceEntry)
                                            true
                                        }
                                    }
                            )
                        }
                    }

                    is TimelineDisplayItem.Block -> {
                        val block = item.block
                        androidx.compose.runtime.key(block.id) {
                            val timeStr = cachedBlockTimeSummary(timeSummaryCache, block, zoneId)
                            val countText = if (block.records.size == 1) "1 entry" else "${block.records.size} entries"
                            val a11yDesc = "${block.spaceName} block, $timeStr, $countText"

                            Box(
                                modifier = Modifier
                                    .testTag("timeline_block_${block.spaceId}_${block.startMs}")
                                    .semantics {
                                        contentDescription = a11yDesc
                                        onClick(label = "Open Space block details") {
                                            onSpaceBlockClick(block)
                                            true
                                        }
                                    }
                            )
                        }
                    }
                }
            }
        }
    ) { measurables, constraints ->
        if (measurables.isEmpty() || pxPerMs <= 0.0) {
            return@Layout layout(constraints.maxWidth, constraints.maxHeight) {}
        }

        val placeables = ArrayList<Triple<Placeable, Int, Int>>(measurables.size)
        var idx = 0
        for (placed in visibleItems) {
            val rect = TimelineEngine.computeCardRect(
                placed = placed,
                rulerWidthPx = rulerWidthPx,
                laneAreaWidthPx = laneAreaWidthPx,
                cardHorizontalGapPx = cardGapPx,
                topTimeMs = topTimeMs,
                pxPerMs = pxPerMs
            )
            val widthPx = max(minTouchPx, rect.width).roundToInt()
            val xPx = (rect.left - max(0f, (widthPx - rect.width) / 2f)).roundToInt()

            val targetH = max(rect.height, minTouchPx).roundToInt()
            val topPx = (rect.top + rect.height / 2f - targetH / 2f).roundToInt()

            val p = measurables[idx++].measure(
                Constraints.fixed(
                    width = widthPx.coerceIn(1, constraints.maxWidth.coerceAtLeast(1)),
                    height = targetH.coerceIn(1, constraints.maxHeight.coerceAtLeast(1))
                )
            )
            placeables.add(Triple(p, xPx, topPx))
        }

        layout(constraints.maxWidth, constraints.maxHeight) {
            for ((p, x, y) in placeables) {
                p.place(x, y)
            }
        }
    }
}

private fun cachedEntryTimeSummary(
    cache: LruCache<String, String>,
    record: TimelineRecord,
    zoneId: ZoneId
): String {
    val key = "e:${record.startMs}:${record.endMs}"
    cache.get(key)?.let { return it }
    val formatted = formatEntryTimeSummary(record, zoneId)
    cache.put(key, formatted)
    return formatted
}

private fun cachedBlockTimeSummary(
    cache: LruCache<String, String>,
    block: SpaceBlock,
    zoneId: ZoneId
): String {
    val key = "b:${block.startMs}:${block.endMs}"
    cache.get(key)?.let { return it }
    val formatted = formatBlockTimeSummary(block, zoneId)
    cache.put(key, formatted)
    return formatted
}

private fun formatEntryTimeSummary(
    record: TimelineRecord,
    zoneId: ZoneId
): String {
    val startZdt = ZonedDateTime.ofInstant(record.startInstant, zoneId)
    val endZdt = ZonedDateTime.ofInstant(record.endInstant, zoneId)
    val useSeconds = (startZdt.second != 0 || endZdt.second != 0)
    val fmt = if (useSeconds) TIME_HH_MM_SS else TIME_HH_MM

    return when {
        record.isZeroDuration -> "${startZdt.format(TIME_HH_MM_SS)} · instant"
        startZdt.toLocalDate() != endZdt.toLocalDate() ->
            "${startZdt.format(MIDNIGHT_DATE_FMT)} ${startZdt.format(fmt)} → ${endZdt.format(MIDNIGHT_DATE_FMT)} ${endZdt.format(fmt)}"
        else -> "${startZdt.format(fmt)}–${endZdt.format(fmt)}"
    }
}

private fun formatBlockTimeSummary(
    block: SpaceBlock,
    zoneId: ZoneId
): String {
    val startZdt = Instant.ofEpochMilli(block.startMs).atZone(zoneId)
    val endZdt = Instant.ofEpochMilli(block.endMs).atZone(zoneId)
    val useSeconds = (startZdt.second != 0 || endZdt.second != 0)
    val fmt = if (useSeconds) TIME_HH_MM_SS else TIME_HH_MM

    return when {
        block.isZeroDuration -> "${startZdt.format(TIME_HH_MM_SS)} · instant"
        startZdt.toLocalDate() != endZdt.toLocalDate() ->
            "${startZdt.format(MIDNIGHT_DATE_FMT)} ${startZdt.format(fmt)} → ${endZdt.format(MIDNIGHT_DATE_FMT)} ${endZdt.format(fmt)}"
        else -> "${startZdt.format(fmt)}–${endZdt.format(fmt)}"
    }
}

private fun buildValueUnitText(value: Double, unit: String?): String {
    val v = DuospectViewModel.formatNumericValue(value)
    return if (!unit.isNullOrBlank()) "$v $unit" else v
}
