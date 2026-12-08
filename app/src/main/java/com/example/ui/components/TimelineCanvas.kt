package com.example.ui.components

import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.EntryMode
import com.example.data.model.SpaceEntry
import com.example.data.repo.DuospectRepository
import com.example.domain.PlacedTimelineEntry
import com.example.domain.TimelineCoordinateMath
import com.example.domain.TimelineEngine
import com.example.domain.TimelineHitTarget
import com.example.domain.TimelineLayoutResult
import com.example.domain.TimelineRecord
import com.example.ui.DuospectViewModel
import com.example.ui.TimelineViewportState
import com.example.ui.theme.DuospectColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PlusJakartaSansFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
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

private data class TitleCacheKey(
    val text: String,
    val maxWidthPx: Int,
    val styleBucket: Int
)

private class WindowedLayoutCache {
    var recordsRef: List<TimelineRecord>? = null
    var minDrawnDurationMs: Long = -1L
    var windowStartMs: Long = 0L
    var windowEndMs: Long = -1L
    var layoutResult: TimelineLayoutResult = TimelineLayoutResult()

    fun getOrCompute(
        records: List<TimelineRecord>,
        visStartMs: Long,
        visEndMs: Long,
        pxPerMs: Double,
        minCardHeightPx: Float,
        isPinching: Boolean
    ): TimelineLayoutResult {
        if (records.isEmpty() || pxPerMs <= 0.0) {
            recordsRef = records
            layoutResult = TimelineLayoutResult()
            return layoutResult
        }

        val minDrawnMs = ceil(minCardHeightPx.toDouble() / pxPerMs).toLong().coerceAtLeast(1L)
        val sameRecords = recordsRef === records
        val sameScale = minDrawnMs == minDrawnDurationMs
        val insideBufferedWindow = visStartMs >= windowStartMs && visEndMs <= windowEndMs

        if (sameRecords && sameScale && insideBufferedWindow) {
            return layoutResult
        }

        // During active pinch use a tight 2h buffer; at rest/scroll compute a generous 12h buffer
        // so scrolling across hours needs zero layout recalculations.
        val bufferMs = if (isPinching) 2L * 3600L * 1000L else 12L * 3600L * 1000L
        val sliceStart = visStartMs - bufferMs
        val sliceEnd = visEndMs + bufferMs
        val subset = TimelineEngine.queryRecordsInRange(records, sliceStart, sliceEnd)

        val computed = TimelineEngine.layoutVisualTimeline(
            sortedRecords = subset,
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx,
            alreadySorted = true
        )

        recordsRef = records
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
    records: List<TimelineRecord>,
    zoneId: ZoneId,
    nowMillisProvider: () -> Long,
    onViewportMeasured: (Float) -> Unit,
    onVisibleHeaderChanged: (topDate: LocalDate, showJumpToNow: Boolean) -> Unit,
    onViewportGestureUpdate: (topTimeMs: Long, dpPerSecond: Double, isGestureActive: Boolean) -> Unit,
    onEntryClick: (SpaceEntry) -> Unit,
    onAmbiguousCandidatesClick: (candidates: List<TimelineRecord>) -> Unit,
    onAccessibleZoom: (Double) -> Unit,
    onAccessibleScrollFraction: (Double) -> Unit,
    onJumpToNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current
    val textMeasurer = rememberTextMeasurer(cacheSize = 256)
    val coroutineScope = rememberCoroutineScope()

    var canvasWidthPx by remember { mutableFloatStateOf(0f) }
    var canvasHeightPx by remember { mutableFloatStateOf(0f) }

    val rulerWidthPx = with(density) { RULER_WIDTH.toPx() }
    val minCardHeightPx = with(density) { MIN_CARD_HEIGHT.toPx() }
    val cardGapPx = with(density) { CARD_HORIZONTAL_GAP.toPx() }
    val minTouchPx = with(density) { 48.dp.toPx() }
    val minLabelGapPx = with(density) { 44.dp.toPx() }
    val laneAreaWidthPx = max(1f, canvasWidthPx - rulerWidthPx)

    // Local high-frequency gesture state: read inside Canvas DrawScope and snapshotFlow ONLY,
    // preventing recomposition of TimelineScreen during vertical scroll, fling, and pinch.
    var localTopTimeMs by remember { mutableLongStateOf(viewportState.topTimeMs) }
    var localDpPerSecond by remember { mutableDoubleStateOf(viewportState.dpPerSecond) }
    var isGestureActive by remember { mutableStateOf(false) }
    var isPinching by remember { mutableStateOf(false) }

    LaunchedEffect(viewportState.topTimeMs, viewportState.dpPerSecond, isGestureActive) {
        if (!isGestureActive) {
            localTopTimeMs = viewportState.topTimeMs
            localDpPerSecond = viewportState.dpPerSecond
        }
    }

    val layoutCache = remember { WindowedLayoutCache() }
    val titleCache = remember(density.density, density.fontScale) {
        LruCache<TitleCacheKey, TextLayoutResult>(256)
    }
    val rulerLabelCache = remember(density.density, density.fontScale) {
        HashMap<String, TextLayoutResult>(64)
    }

    val latestRecords by rememberUpdatedState(records)
    val latestZoneId by rememberUpdatedState(zoneId)
    val latestCanvasWidthPx by rememberUpdatedState(canvasWidthPx)
    val latestCanvasHeightPx by rememberUpdatedState(canvasHeightPx)
    val latestViewportHeightDp by rememberUpdatedState(canvasHeightPx / density.density)

    val latestViewportInitialized by rememberUpdatedState(viewportState.hasInitializedViewport)
    val latestVmTopMs by rememberUpdatedState(viewportState.topTimeMs)
    val latestVmDpSec by rememberUpdatedState(viewportState.dpPerSecond)

    // Notify header date & "Today" button visibility ONLY when those discrete values change
    LaunchedEffect(zoneId) {
        snapshotFlow {
            val topMs = localTopTimeMs
            val dpSec = localDpPerSecond
            val pxPerMs = (dpSec * density.density) / 1000.0
            val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(topMs, pxPerMs, latestCanvasHeightPx)
            val topDate = Instant.ofEpochMilli(topMs).atZone(latestZoneId).toLocalDate()
            val nowMs = nowMillisProvider()
            val isNowVisible = nowMs in topMs..visEndMs
            val showJump = !isNowVisible || abs(nowMs - topMs) > 4L * 3600L * 1000L
            topDate to showJump
        }
            .distinctUntilChanged()
            .collect { (topDate, showJump) ->
                onVisibleHeaderChanged(topDate, showJump)
            }
    }

    // Notify ViewModel ONLY when gesture settles or buffered window crosses chunk bounds
    LaunchedEffect(Unit) {
        var lastSyncedChunks: Pair<Long, Long>? = null
        snapshotFlow {
            val initialized = latestViewportInitialized
            val active = isGestureActive
            val topMs = localTopTimeMs
            val dpSec = localDpPerSecond
            val pxPerMs = (dpSec * density.density) / 1000.0
            val endMs = TimelineCoordinateMath.visibleEndTimeMs(topMs, pxPerMs, latestCanvasHeightPx)
            val cStart = DuospectRepository.chunkIndexFor(topMs - DuospectRepository.DEFAULT_BUFFER_MS)
            val cEnd = DuospectRepository.chunkIndexFor(endMs + DuospectRepository.DEFAULT_BUFFER_MS)
            Triple(initialized, Triple(topMs, dpSec, active), cStart to cEnd)
        }.collect { (initialized, state, chunkRange) ->
            if (!initialized) return@collect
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

    var flingJob by remember { mutableStateOf<Job?>(null) }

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
    val zeroProspectStroke = remember { Stroke(width = with(density) { 1.4.dp.toPx() }) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size ->
                canvasWidthPx = size.width.toFloat()
                canvasHeightPx = size.height.toFloat()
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
                    CustomAccessibilityAction("Jump to now") {
                        onJumpToNow()
                        true
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    flingJob?.cancel()
                    isGestureActive = true
                    isPinching = false

                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var prevCentroidY = down.position.y
                    var totalMoved = 0f
                    var multiTouchSeen = false
                    var lastTapPosition = down.position

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressedChanges = event.changes.filter { it.pressed }
                        if (pressedChanges.isEmpty()) {
                            break
                        }

                        if (pressedChanges.size > 1) {
                            multiTouchSeen = true
                            isPinching = true
                        }

                        val currCentroid = event.calculateCentroid(useCurrent = true)
                        val zoom = if (pressedChanges.size >= 2) event.calculateZoom() else 1f
                        val pan = event.calculatePan()

                        if (pressedChanges.size == 1 && !multiTouchSeen) {
                            val single = pressedChanges.first()
                            velocityTracker.addPosition(single.uptimeMillis, single.position)
                            lastTapPosition = single.position
                        }

                        totalMoved += sqrt(pan.x * pan.x + pan.y * pan.y)

                        val hasSignificantMove = multiTouchSeen || totalMoved > viewConfig.touchSlop
                        if (hasSignificantMove) {
                            val vpHeightDp = latestViewportHeightDp.coerceAtLeast(120f)
                            val minDp = TimelineCoordinateMath.minDpPerSecond(vpHeightDp)
                            val maxDp = TimelineCoordinateMath.maxDpPerSecond(vpHeightDp)

                            val oldPxPerMs = (localDpPerSecond * density.density) / 1000.0
                            val nextDp = if (pressedChanges.size >= 2 && zoom != 1f) {
                                (localDpPerSecond * zoom.toDouble()).coerceIn(minDp, maxDp)
                            } else {
                                localDpPerSecond
                            }
                            val newPxPerMs = (nextDp * density.density) / 1000.0

                            val currAnchorY = if (currCentroid != Offset.Unspecified) currCentroid.y else prevCentroidY
                            val nextTopTimeMs = TimelineCoordinateMath.zoomAndPanTopTimeMs(
                                oldTopTimeMs = localTopTimeMs,
                                oldPxPerMs = oldPxPerMs,
                                newPxPerMs = newPxPerMs,
                                prevAnchorY = prevCentroidY,
                                currAnchorY = currAnchorY
                            )

                            localTopTimeMs = nextTopTimeMs
                            localDpPerSecond = nextDp
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }

                        if (currCentroid != Offset.Unspecified) {
                            prevCentroidY = currCentroid.y
                        }
                    }

                    isPinching = false

                    if (!multiTouchSeen && totalMoved <= viewConfig.touchSlop) {
                        isGestureActive = false
                        val curPxPerMs = (localDpPerSecond * density.density) / 1000.0
                        val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(
                            localTopTimeMs,
                            curPxPerMs,
                            latestCanvasHeightPx
                        )
                        val curLaneWidth = max(1f, latestCanvasWidthPx - rulerWidthPx)
                        val currentLayout = layoutCache.getOrCompute(
                            records = latestRecords,
                            visStartMs = localTopTimeMs,
                            visEndMs = visEndMs,
                            pxPerMs = curPxPerMs,
                            minCardHeightPx = minCardHeightPx,
                            isPinching = false
                        )
                        val hit = TimelineEngine.hitTestVisualTimeline(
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
                            is TimelineHitTarget.SingleEntry -> onEntryClick(hit.placed.record.spaceEntry)
                            is TimelineHitTarget.AmbiguousCandidates -> onAmbiguousCandidatesClick(
                                hit.candidates.map { it.record }
                            )
                            null -> Unit
                        }
                    } else if (!multiTouchSeen) {
                        val velY = velocityTracker.calculateVelocity().y
                        if (abs(velY) > 120f) {
                            flingJob = coroutineScope.launch {
                                val decay = exponentialDecay<Float>(frictionMultiplier = 2.4f)
                                val animY = Animatable(0f)
                                var lastAnimY = 0f
                                animY.animateDecay(velY, decay) {
                                    val dy = value - lastAnimY
                                    lastAnimY = value
                                    val curPxPerMs = (localDpPerSecond * density.density) / 1000.0
                                    if (curPxPerMs > 0.0) {
                                        localTopTimeMs -= (dy.toDouble() / curPxPerMs).roundToLong()
                                    }
                                }
                                isGestureActive = false
                            }
                        } else {
                            isGestureActive = false
                        }
                    } else {
                        isGestureActive = false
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
                records = records,
                visStartMs = topMs,
                visEndMs = visEndMs,
                pxPerMs = curPxPerMs,
                minCardHeightPx = minCardHeightPx,
                isPinching = isPinching
            )

            val tickIntervalSec = TimelineCoordinateMath.chooseRulerIntervalSeconds(curPxPerSec, minLabelGapPx)
            val tickIntervalMs = tickIntervalSec * 1000L
            val useSecondsFormat = tickIntervalSec < 60L

            val visStartZdt = Instant.ofEpochMilli(topMs).atZone(zoneId)
            val endDay = Instant.ofEpochMilli(visEndMs).atZone(zoneId).toLocalDate()

            // Collect visible major ticks in [topMs - tickIntervalMs, visEndMs + tickIntervalMs] in one pass
            val majorTicks = ArrayList<Pair<Long, ZonedDateTime>>(24)
            var dayCursor = visStartZdt.toLocalDate()
            while (!dayCursor.isAfter(endDay)) {
                val dayStartZdt = dayCursor.atStartOfDay(zoneId)
                val dayStartMs = dayStartZdt.toInstant().toEpochMilli()
                val nextDayMs = dayCursor.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val firstStep = max(0L, (topMs - tickIntervalMs - dayStartMs) / tickIntervalMs)
                var tickZdt = dayStartZdt.plusSeconds(firstStep * tickIntervalSec)
                var tickMs = tickZdt.toInstant().toEpochMilli()
                while (tickMs < nextDayMs && tickMs <= visEndMs + tickIntervalMs) {
                    if (tickMs >= topMs - tickIntervalMs) {
                        majorTicks.add(tickMs to tickZdt)
                    }
                    tickZdt = tickZdt.plusSeconds(tickIntervalSec)
                    tickMs = tickZdt.toInstant().toEpochMilli()
                }
                dayCursor = dayCursor.plusDays(1)
            }

            // 1) Grid lines & entries clipped to phone-width lane area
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

                for ((tickMs, tickZdt) in majorTicks) {
                    val y = TimelineCoordinateMath.timeToY(tickMs, topMs, curPxPerMs)
                    val isMidnight = tickZdt.hour == 0 && tickZdt.minute == 0 && tickZdt.second == 0
                    if (y in -4f..(size.height + 4f)) {
                        drawLine(
                            color = if (isMidnight) DuospectColors.BorderMuted else DuospectColors.Hairline,
                            start = Offset(rulerWidthPx, y),
                            end = Offset(size.width, y),
                            strokeWidth = if (isMidnight) midnightStrokePx else hairlineStrokePx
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

                // 2) Draw EVERY entry individually anchored at exact startMs using shared visible card geometry
                for (placed in layout.entries) {
                    if (placed.drawnEndMs < topMs || placed.drawnStartMs > visEndMs) continue

                    val rec = placed.record
                    val entry = rec.spaceEntry.entry
                    val isProspect = entry.mode == EntryMode.PROSPECT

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

                    val surfaceColor = if (isProspect) DuospectColors.ProspectSurface else DuospectColors.RetrospectSurface
                    val borderColor = if (isProspect) DuospectColors.ProspectBorder else DuospectColors.RetrospectBorder

                    drawRoundRect(
                        color = surfaceColor,
                        topLeft = Offset(left, drawTop),
                        size = Size(cardWidth, drawHeight),
                        cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                    )
                    drawRoundRect(
                        color = borderColor,
                        topLeft = Offset(left, drawTop),
                        size = Size(cardWidth, drawHeight),
                        cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                        style = if (isProspect) prospectStroke else retrospectStroke
                    )

                    val effectivePadH = min(cardPadH, cardWidth * 0.16f)
                    var textLeftOffset = left + effectivePadH
                    if (rec.isZeroDuration) {
                        val effectiveDotR = min(dotRadiusPx, cardWidth * 0.22f)
                        if (effectiveDotR >= 1.2f) {
                            val dotCenterX = left + effectivePadH + effectiveDotR
                            val dotCenterY = startY + realHeight / 2f
                            if (isProspect) {
                                drawCircle(
                                    color = DuospectColors.Background,
                                    radius = effectiveDotR,
                                    center = Offset(dotCenterX, dotCenterY)
                                )
                                drawCircle(
                                    color = borderColor,
                                    radius = effectiveDotR,
                                    center = Offset(dotCenterX, dotCenterY),
                                    style = zeroProspectStroke
                                )
                            } else {
                                drawCircle(
                                    color = borderColor,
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
                                    topLeft = Offset(textLeftOffset, titleTop)
                                )

                                // Secondary line when card is tall enough (>= 42dp)
                                val realHeightDp = realHeight / density.density
                                val nextY = titleTop + titleHeight + 2.dp.toPx()
                                if (realHeightDp >= 42f && nextY + 13.dp.toPx() <= drawnEndY - cardPadV) {
                                    val timeStr = formatEntryTimeSummary(rec, zoneId)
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
                                        drawText(secLayout, topLeft = Offset(textLeftOffset, nextY))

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
                                                    drawText(valLayout, topLeft = Offset(textLeftOffset, thirdY))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4) Draw current time ("now") hairline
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

            // 5) Pinned Left Time Ruler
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
                for ((tickMs, tickZdt) in majorTicks) {
                    val y = TimelineCoordinateMath.timeToY(tickMs, topMs, curPxPerMs)
                    val isMidnight = tickZdt.hour == 0 && tickZdt.minute == 0 && tickZdt.second == 0
                    val label = if (useSecondsFormat) {
                        tickZdt.format(TIME_HH_MM_SS)
                    } else {
                        tickZdt.format(TIME_HH_MM)
                    }
                    val layoutRes = rulerLabelCache.getOrPut(label) {
                        if (rulerLabelCache.size > 128) rulerLabelCache.clear()
                        textMeasurer.measure(text = label, style = rulerLabelStyle, maxLines = 1)
                    }
                    val labelY = y + 3.dp.toPx()
                    if (labelY + layoutRes.size.height >= 0f && labelY <= size.height) {
                        drawText(layoutRes, topLeft = Offset(leftPad, labelY))
                        if (isMidnight) {
                            val dateBadge = tickZdt.format(MIDNIGHT_DATE_FMT)
                            val dateLayout = rulerLabelCache.getOrPut("d:$dateBadge") {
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
        // every visible entry individually, while incurring ZERO measure/layout work during active drag/fling/pinch.
        if (!isGestureActive && canvasWidthPx > 0f && canvasHeightPx > 0f) {
            val pxPerMs = (localDpPerSecond * density.density) / 1000.0
            val visEndMs = TimelineCoordinateMath.visibleEndTimeMs(localTopTimeMs, pxPerMs, canvasHeightPx)
            val settledLayout = layoutCache.getOrCompute(
                records = records,
                visStartMs = localTopTimeMs,
                visEndMs = visEndMs,
                pxPerMs = pxPerMs,
                minCardHeightPx = minCardHeightPx,
                isPinching = false
            )
            SettledEntrySemanticsOverlay(
                layout = settledLayout,
                zoneId = zoneId,
                topTimeMs = localTopTimeMs,
                visibleEndMs = visEndMs,
                pxPerMs = pxPerMs,
                rulerWidthPx = rulerWidthPx,
                laneAreaWidthPx = laneAreaWidthPx,
                cardGapPx = cardGapPx,
                minTouchPx = minTouchPx,
                onEntryClick = onEntryClick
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
private fun SettledEntrySemanticsOverlay(
    layout: TimelineLayoutResult,
    zoneId: ZoneId,
    topTimeMs: Long,
    visibleEndMs: Long,
    pxPerMs: Double,
    rulerWidthPx: Float,
    laneAreaWidthPx: Float,
    cardGapPx: Float,
    minTouchPx: Float,
    onEntryClick: (SpaceEntry) -> Unit
) {
    val visibleEntries = remember(layout, topTimeMs, visibleEndMs) {
        layout.entries.filter { it.drawnEndMs >= topTimeMs && it.drawnStartMs <= visibleEndMs }
    }

    Layout(
        content = {
            for (placed in visibleEntries) {
                val entry = placed.record.spaceEntry.entry
                androidx.compose.runtime.key("e_${entry.id}") {
                    val title = entry.label?.takeIf { it.isNotBlank() } ?: entry.action_name ?: "Entry"
                    val timeStr = formatEntryTimeSummary(placed.record, zoneId)
                    val valueUnit = buildValueUnitText(entry.value, entry.action_unit)
                    val a11yDesc = buildString {
                        append(title)
                        append(", ")
                        append(entry.mode.displayLabel)
                        append(", space ")
                        append(placed.record.spaceEntry.spaceName)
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
                                    onEntryClick(placed.record.spaceEntry)
                                    true
                                }
                            }
                    )
                }
            }
        }
    ) { measurables, constraints ->
        if (measurables.isEmpty() || pxPerMs <= 0.0) {
            return@Layout layout(constraints.maxWidth, constraints.maxHeight) {}
        }

        val placeables = ArrayList<Triple<Placeable, Int, Int>>(measurables.size)
        var idx = 0
        for (placed in visibleEntries) {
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

private fun buildValueUnitText(value: Double, unit: String?): String {
    val v = DuospectViewModel.formatNumericValue(value)
    return if (!unit.isNullOrBlank()) "$v $unit" else v
}
