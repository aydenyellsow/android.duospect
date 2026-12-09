package com.example.domain

import com.example.data.model.SpaceEntry
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

data class TimelineRecord(
    val spaceEntry: SpaceEntry,
    val startInstant: Instant,
    val endInstant: Instant,
    val startMs: Long,
    val endMs: Long,
    val isZeroDuration: Boolean
)

data class PlacedTimelineEntry(
    val record: TimelineRecord,
    val leftFraction: Float,
    val rightFraction: Float,
    val drawnStartMs: Long,
    val drawnEndMs: Long,
    val columnIndex: Int,
    val columnCount: Int
)

data class PlacedTimelineItem(
    val item: TimelineDisplayItem,
    val leftFraction: Float,
    val rightFraction: Float,
    val drawnStartMs: Long,
    val drawnEndMs: Long,
    val columnIndex: Int,
    val columnCount: Int
)

data class TimelineCardRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

data class TimelineLayoutResult(
    val entries: List<PlacedTimelineEntry> = emptyList()
)

data class UnifiedTimelineLayoutResult(
    val items: List<PlacedTimelineItem> = emptyList()
)

sealed interface TimelineHitTarget {
    data class SingleEntry(val placed: PlacedTimelineEntry) : TimelineHitTarget
    data class AmbiguousCandidates(val candidates: List<PlacedTimelineEntry>) : TimelineHitTarget
}

sealed interface DisplayHitTarget {
    data class SingleItem(val placed: PlacedTimelineItem) : DisplayHitTarget
    data class AmbiguousItems(val candidates: List<PlacedTimelineItem>) : DisplayHitTarget
}

object TimelineCoordinateMath {

    const val MIN_VISIBLE_SECONDS: Double = 5.5 * 3600.0 // 5.5 hours at max zoom-in
    const val MAX_VISIBLE_SECONDS: Double = 11.0 * 3600.0 // 11 hours at max zoom-out
    const val DEFAULT_VISIBLE_SECONDS: Double = 8.0 * 3600.0 // 8 hours on first launch

    fun minDpPerSecond(viewportHeightDp: Float): Double {
        val safeHeight = viewportHeightDp.coerceAtLeast(120f).toDouble()
        return safeHeight / MAX_VISIBLE_SECONDS
    }

    fun maxDpPerSecond(viewportHeightDp: Float): Double {
        val safeHeight = viewportHeightDp.coerceAtLeast(120f).toDouble()
        return safeHeight / MIN_VISIBLE_SECONDS
    }

    fun defaultDpPerSecond(viewportHeightDp: Float): Double {
        val safeHeight = viewportHeightDp.coerceAtLeast(120f).toDouble()
        return (safeHeight / DEFAULT_VISIBLE_SECONDS)
            .coerceIn(minDpPerSecond(viewportHeightDp), maxDpPerSecond(viewportHeightDp))
    }

    fun timeToY(epochMs: Long, topTimeMs: Long, pxPerMs: Double): Float {
        return ((epochMs - topTimeMs).toDouble() * pxPerMs).toFloat()
    }

    fun yToTimeMs(yPx: Float, topTimeMs: Long, pxPerMs: Double): Long {
        if (pxPerMs <= 0.0) return topTimeMs
        return topTimeMs + (yPx.toDouble() / pxPerMs).roundToLong()
    }

    /**
     * Adjusts topTimeMs when scaling from oldPxPerMs -> newPxPerMs around anchorY.
     * Keeping prevAnchorY at currAnchorY pins the timestamp under the gesture midpoint
     * while simultaneously tracking vertical pan.
     */
    fun zoomAndPanTopTimeMsExact(
        oldTopTimeMs: Double,
        oldPxPerMs: Double,
        newPxPerMs: Double,
        prevAnchorY: Float,
        currAnchorY: Float
    ): Double {
        if (oldPxPerMs <= 0.0 || newPxPerMs <= 0.0) return oldTopTimeMs
        val timeAtPrevAnchor = oldTopTimeMs + (prevAnchorY.toDouble() / oldPxPerMs)
        return timeAtPrevAnchor - (currAnchorY.toDouble() / newPxPerMs)
    }

    fun zoomAndPanTopTimeMs(
        oldTopTimeMs: Long,
        oldPxPerMs: Double,
        newPxPerMs: Double,
        prevAnchorY: Float,
        currAnchorY: Float
    ): Long {
        return zoomAndPanTopTimeMsExact(
            oldTopTimeMs = oldTopTimeMs.toDouble(),
            oldPxPerMs = oldPxPerMs,
            newPxPerMs = newPxPerMs,
            prevAnchorY = prevAnchorY,
            currAnchorY = currAnchorY
        ).roundToLong()
    }

    fun visibleEndTimeMs(
        topTimeMs: Long,
        pxPerMs: Double,
        viewportHeightPx: Float
    ): Long {
        if (pxPerMs <= 0.0) return topTimeMs
        return topTimeMs + (viewportHeightPx.toDouble() / pxPerMs).roundToLong()
    }

    private val RULER_INTERVALS_SECONDS = longArrayOf(
        300L, 600L, 900L, 1800L, 3600L, 7200L, 10800L, 14400L
    )

    fun chooseRulerIntervalSeconds(pxPerSecond: Double, minLabelGapPx: Float): Long {
        if (pxPerSecond <= 0.0) return 3600L
        for (interval in RULER_INTERVALS_SECONDS) {
            if (interval.toDouble() * pxPerSecond >= minLabelGapPx.toDouble()) {
                return interval
            }
        }
        return RULER_INTERVALS_SECONDS.last()
    }
}

object TimelineEngine {

    fun toTimelineRecords(entriesBySpace: List<SpaceEntry>): List<TimelineRecord> {
        if (entriesBySpace.isEmpty()) return emptyList()
        val seenIds = HashSet<String>(entriesBySpace.size)
        val records = ArrayList<TimelineRecord>(entriesBySpace.size)

        for (item in entriesBySpace) {
            if (!seenIds.add(item.entry.id)) continue
            val start = parseInstantOrNull(item.entry.start_time) ?: continue
            val rawEnd = parseInstantOrNull(item.entry.end_time) ?: continue
            val end = if (rawEnd.isBefore(start)) start else rawEnd
            val startMs = start.toEpochMilli()
            val endMs = end.toEpochMilli()
            records.add(
                TimelineRecord(
                    spaceEntry = item,
                    startInstant = start,
                    endInstant = end,
                    startMs = startMs,
                    endMs = endMs,
                    isZeroDuration = startMs == endMs
                )
            )
        }

        records.sortWith(RECORD_COMPARATOR)
        return records
    }

    fun intersectsRange(
        record: TimelineRecord,
        rangeStartMs: Long,
        rangeEndMs: Long
    ): Boolean {
        return if (record.isZeroDuration) {
            record.startMs in rangeStartMs..rangeEndMs
        } else {
            record.endMs > rangeStartMs && record.startMs < rangeEndMs
        }
    }

    /**
     * Filters pre-sorted [records] intersecting [rangeStartMs, rangeEndMs],
     * stopping early once record.startMs > rangeEndMs.
     */
    fun queryRecordsInRange(
        sortedRecords: List<TimelineRecord>,
        rangeStartMs: Long,
        rangeEndMs: Long
    ): List<TimelineRecord> {
        if (sortedRecords.isEmpty()) return emptyList()
        val result = ArrayList<TimelineRecord>()
        for (rec in sortedRecords) {
            if (rec.startMs > rangeEndMs) break
            if (intersectsRange(rec, rangeStartMs, rangeEndMs)) {
                result.add(rec)
            }
        }
        return result
    }

    /**
     * Computes visible card rectangle in canvas coordinates.
     * Used identically by drawing, pointer hit-testing, and accessibility semantics overlay.
     */
    fun computeCardRect(
        placed: PlacedTimelineEntry,
        rulerWidthPx: Float,
        laneAreaWidthPx: Float,
        cardHorizontalGapPx: Float,
        topTimeMs: Long,
        pxPerMs: Double
    ): TimelineCardRect {
        return computeCardRect(
            leftFraction = placed.leftFraction,
            rightFraction = placed.rightFraction,
            drawnStartMs = placed.drawnStartMs,
            drawnEndMs = placed.drawnEndMs,
            rulerWidthPx = rulerWidthPx,
            laneAreaWidthPx = laneAreaWidthPx,
            cardHorizontalGapPx = cardHorizontalGapPx,
            topTimeMs = topTimeMs,
            pxPerMs = pxPerMs
        )
    }

    fun computeCardRect(
        placed: PlacedTimelineItem,
        rulerWidthPx: Float,
        laneAreaWidthPx: Float,
        cardHorizontalGapPx: Float,
        topTimeMs: Long,
        pxPerMs: Double
    ): TimelineCardRect {
        return computeCardRect(
            leftFraction = placed.leftFraction,
            rightFraction = placed.rightFraction,
            drawnStartMs = placed.drawnStartMs,
            drawnEndMs = placed.drawnEndMs,
            rulerWidthPx = rulerWidthPx,
            laneAreaWidthPx = laneAreaWidthPx,
            cardHorizontalGapPx = cardHorizontalGapPx,
            topTimeMs = topTimeMs,
            pxPerMs = pxPerMs
        )
    }

    private fun computeCardRect(
        leftFraction: Float,
        rightFraction: Float,
        drawnStartMs: Long,
        drawnEndMs: Long,
        rulerWidthPx: Float,
        laneAreaWidthPx: Float,
        cardHorizontalGapPx: Float,
        topTimeMs: Long,
        pxPerMs: Double
    ): TimelineCardRect {
        val rawSliceW = max(0f, (rightFraction - leftFraction) * laneAreaWidthPx)
        val gap = min(cardHorizontalGapPx, rawSliceW * 0.15f)
        val left = rulerWidthPx + leftFraction * laneAreaWidthPx + gap
        val right = max(left + 2f, rulerWidthPx + rightFraction * laneAreaWidthPx - gap)
        val top = TimelineCoordinateMath.timeToY(drawnStartMs, topTimeMs, pxPerMs)
        val bottom = TimelineCoordinateMath.timeToY(drawnEndMs, topTimeMs, pxPerMs)
        return TimelineCardRect(
            left = left,
            top = top,
            right = right,
            bottom = max(top + 2f, bottom)
        )
    }

    /**
     * Resolves visual-rectangle collisions for unified [TimelineDisplayItem]s (entries + Space blocks)
     * using exact startMs anchors and minimum visual height as strictly a drawing rule.
     */
    fun layoutDisplayItems(
        displayItems: List<TimelineDisplayItem>,
        pxPerMs: Double,
        minCardHeightPx: Float,
        alreadySorted: Boolean = true
    ): UnifiedTimelineLayoutResult {
        if (displayItems.isEmpty() || pxPerMs <= 0.0) return UnifiedTimelineLayoutResult()

        val minDrawnDurationMs = ceil(minCardHeightPx.toDouble() / pxPerMs).toLong().coerceAtLeast(1L)
        val ordered = if (alreadySorted) displayItems else displayItems.sortedWith(SpaceBlockEngine.DISPLAY_ITEM_COMPARATOR)
        val rawItems = ordered.map { item ->
            VisualNode(
                id = item.id,
                item = item,
                startMs = item.startMs,
                realEndMs = item.endMs,
                drawnEndMs = max(item.endMs, item.startMs + minDrawnDurationMs)
            )
        }

        val clusters = splitIntoVisualClusters(rawItems)
        val out = ArrayList<PlacedTimelineItem>(ordered.size)

        for (cluster in clusters) {
            val allocated = ArrayList<AllocatedVisualNode>(cluster.size)
            allocateLayer(
                items = cluster,
                availLeft = 0f,
                availRight = 1f,
                out = allocated
            )
            val colCount = (allocated.maxOfOrNull { it.columnIndex } ?: 0) + 1
            for (placed in allocated) {
                val node = placed.node
                out.add(
                    PlacedTimelineItem(
                        item = node.item,
                        leftFraction = placed.leftFraction,
                        rightFraction = placed.rightFraction,
                        drawnStartMs = node.startMs,
                        drawnEndMs = node.drawnEndMs,
                        columnIndex = placed.columnIndex,
                        columnCount = colCount
                    )
                )
            }
        }

        out.sortWith(
            compareBy<PlacedTimelineItem>(
                { it.drawnStartMs },
                { it.leftFraction },
                { it.item.id }
            )
        )
        return UnifiedTimelineLayoutResult(items = out)
    }

    /**
     * Resolves visual-rectangle collisions for [sortedRecords] at the current scale.
     */
    fun layoutVisualTimeline(
        sortedRecords: List<TimelineRecord>,
        pxPerMs: Double,
        minCardHeightPx: Float,
        alreadySorted: Boolean = true
    ): TimelineLayoutResult {
        if (sortedRecords.isEmpty() || pxPerMs <= 0.0) return TimelineLayoutResult()
        val ordered = if (alreadySorted) sortedRecords else sortedRecords.sortedWith(RECORD_COMPARATOR)
        val unified = layoutDisplayItems(
            displayItems = ordered.map { TimelineDisplayItem.Entry(it) },
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx,
            alreadySorted = true
        )
        return TimelineLayoutResult(
            entries = unified.items.mapNotNull { placed ->
                val entryItem = placed.item as? TimelineDisplayItem.Entry ?: return@mapNotNull null
                PlacedTimelineEntry(
                    record = entryItem.record,
                    leftFraction = placed.leftFraction,
                    rightFraction = placed.rightFraction,
                    drawnStartMs = placed.drawnStartMs,
                    drawnEndMs = placed.drawnEndMs,
                    columnIndex = placed.columnIndex,
                    columnCount = placed.columnCount
                )
            }
        )
    }

    private data class VisualNode(
        val id: String,
        val item: TimelineDisplayItem,
        val startMs: Long,
        val realEndMs: Long,
        val drawnEndMs: Long
    )

    private data class AllocatedVisualNode(
        val node: VisualNode,
        val leftFraction: Float,
        val rightFraction: Float,
        val columnIndex: Int
    )

    private fun splitIntoVisualClusters(items: List<VisualNode>): List<List<VisualNode>> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedWith(VISUAL_NODE_COMPARATOR)
        val clusters = mutableListOf<List<VisualNode>>()
        var current = mutableListOf<VisualNode>()
        var maxDrawnEnd = Long.MIN_VALUE

        for (item in sorted) {
            if (current.isEmpty()) {
                current.add(item)
                maxDrawnEnd = item.drawnEndMs
            } else if (item.startMs >= maxDrawnEnd) {
                clusters.add(current)
                current = mutableListOf(item)
                maxDrawnEnd = item.drawnEndMs
            } else {
                current.add(item)
                if (item.drawnEndMs > maxDrawnEnd) {
                    maxDrawnEnd = item.drawnEndMs
                }
            }
        }
        if (current.isNotEmpty()) {
            clusters.add(current)
        }
        return clusters
    }

    private data class SweepSegment(
        val startMs: Long,
        val endMs: Long,
        val count: Int
    )

    private fun buildSweepSegments(items: List<VisualNode>): List<SweepSegment> {
        if (items.isEmpty()) return emptyList()
        val events = ArrayList<Pair<Long, Int>>(items.size * 2)
        for (item in items) {
            events.add(item.startMs to 1)
            events.add(item.drawnEndMs to -1)
        }
        events.sortWith(compareBy<Pair<Long, Int>>({ it.first }, { it.second }))

        val segments = ArrayList<SweepSegment>(events.size)
        var active = 0
        var idx = 0
        while (idx < events.size) {
            val t = events[idx].first
            while (idx < events.size && events[idx].first == t) {
                active += events[idx].second
                idx++
            }
            if (idx < events.size && active > 0) {
                val nextT = events[idx].first
                if (nextT > t) {
                    segments.add(SweepSegment(t, nextT, active))
                }
            }
        }
        return segments
    }

    private fun allocateLayer(
        items: List<VisualNode>,
        availLeft: Float,
        availRight: Float,
        out: MutableList<AllocatedVisualNode>,
        baseColumnOffset: Int = 0
    ) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            out.add(AllocatedVisualNode(items[0], availLeft, availRight, baseColumnOffset))
            return
        }

        val sorted = items.sortedWith(VISUAL_NODE_COMPARATOR)
        val colEndMs = mutableListOf<Long>()
        val assignedCol = IntArray(sorted.size)

        for (i in sorted.indices) {
            val item = sorted[i]
            var found = -1
            for (c in colEndMs.indices) {
                if (colEndMs[c] <= item.startMs) {
                    found = c
                    colEndMs[c] = item.drawnEndMs
                    break
                }
            }
            if (found == -1) {
                found = colEndMs.size
                colEndMs.add(item.drawnEndMs)
            }
            assignedCol[i] = found
        }

        if (colEndMs.size == 1) {
            for (item in sorted) {
                out.add(AllocatedVisualNode(item, availLeft, availRight, baseColumnOffset))
            }
            return
        }

        val sweep = buildSweepSegments(sorted)
        val layer0Placed = mutableListOf<AllocatedVisualNode>()
        val remaining = mutableListOf<VisualNode>()

        for (i in sorted.indices) {
            val item = sorted[i]
            if (assignedCol[i] == 0) {
                val peak = peakConcurrencyInSweep(sweep, item.startMs, item.drawnEndMs).coerceAtLeast(1)
                val width = (availRight - availLeft) / peak.toFloat()
                val placed = AllocatedVisualNode(
                    node = item,
                    leftFraction = availLeft,
                    rightFraction = (availLeft + width).coerceAtMost(availRight),
                    columnIndex = baseColumnOffset
                )
                layer0Placed.add(placed)
                out.add(placed)
            } else {
                remaining.add(item)
            }
        }

        if (remaining.isEmpty()) return

        val subClusters = splitIntoVisualClusters(remaining)
        for (sub in subClusters) {
            var subLeft = availLeft
            for (l0 in layer0Placed) {
                val overlapsAny = sub.any { s ->
                    s.startMs < l0.node.drawnEndMs && l0.node.startMs < s.drawnEndMs
                }
                if (overlapsAny && l0.rightFraction > subLeft) {
                    subLeft = l0.rightFraction
                }
            }
            allocateLayer(
                items = sub,
                availLeft = subLeft,
                availRight = availRight,
                out = out,
                baseColumnOffset = baseColumnOffset + 1
            )
        }
    }

    private fun peakConcurrencyInSweep(
        segments: List<SweepSegment>,
        startMs: Long,
        endMs: Long
    ): Int {
        if (segments.isEmpty()) return 1
        var lo = 0
        var hi = segments.size - 1
        var firstIdx = segments.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (segments[mid].endMs > startMs) {
                firstIdx = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        var peak = 1
        var i = firstIdx
        while (i < segments.size && segments[i].startMs < endMs) {
            if (segments[i].count > peak) {
                peak = segments[i].count
            }
            i++
        }
        return peak
    }

    private data class CandidateDisplayHit(
        val placed: PlacedTimelineItem,
        val rect: TimelineCardRect,
        val distSq: Float
    )

    fun hitTestDisplayItems(
        layout: UnifiedTimelineLayoutResult,
        tapX: Float,
        tapY: Float,
        rulerWidthPx: Float,
        laneAreaWidthPx: Float,
        cardHorizontalGapPx: Float,
        topTimeMs: Long,
        pxPerMs: Double,
        minTouchPx: Float,
        minClearDirectPx: Float = minTouchPx * 0.25f,
        ambiguitySlackPx: Float = minTouchPx * 0.167f
    ): DisplayHitTarget? {
        if (pxPerMs <= 0.0 || laneAreaWidthPx <= 0f || layout.items.isEmpty()) return null

        val directHits = ArrayList<CandidateDisplayHit>(2)
        val expandedHits = ArrayList<CandidateDisplayHit>(6)

        for (placed in layout.items) {
            val rect = computeCardRect(
                placed = placed,
                rulerWidthPx = rulerWidthPx,
                laneAreaWidthPx = laneAreaWidthPx,
                cardHorizontalGapPx = cardHorizontalGapPx,
                topTimeMs = topTimeMs,
                pxPerMs = pxPerMs
            )

            val isDirect = tapX in rect.left..rect.right && tapY in rect.top..rect.bottom
            if (isDirect) {
                directHits.add(CandidateDisplayHit(placed, rect, distSq = 0f))
                expandedHits.add(CandidateDisplayHit(placed, rect, distSq = 0f))
                continue
            }

            val expandX = max(0f, (minTouchPx - rect.width) / 2f)
            val expandY = max(0f, (minTouchPx - rect.height) / 2f)
            if (tapX in (rect.left - expandX)..(rect.right + expandX) &&
                tapY in (rect.top - expandY)..(rect.bottom + expandY)
            ) {
                val dx = when {
                    tapX < rect.left -> rect.left - tapX
                    tapX > rect.right -> tapX - rect.right
                    else -> 0f
                }
                val dy = when {
                    tapY < rect.top -> rect.top - tapY
                    tapY > rect.bottom -> tapY - rect.bottom
                    else -> 0f
                }
                expandedHits.add(CandidateDisplayHit(placed, rect, distSq = dx * dx + dy * dy))
            }
        }

        if (directHits.size == 1) {
            val direct = directHits[0]
            val clearlyTappable = direct.rect.width >= minClearDirectPx && direct.rect.height >= minClearDirectPx
            if (clearlyTappable || expandedHits.size <= 1) {
                return DisplayHitTarget.SingleItem(direct.placed)
            }
            val nearby = expandedHits.filter { sqrt(it.distSq) <= minClearDirectPx }
            return if (nearby.size >= 2) {
                DisplayHitTarget.AmbiguousItems(
                    nearby.map { it.placed }.sortedWith(PLACED_ITEM_COMPARATOR)
                )
            } else {
                DisplayHitTarget.SingleItem(direct.placed)
            }
        }

        if (directHits.size >= 2) {
            return DisplayHitTarget.AmbiguousItems(
                directHits.map { it.placed }.sortedWith(PLACED_ITEM_COMPARATOR)
            )
        }

        if (expandedHits.isEmpty()) return null
        if (expandedHits.size == 1) return DisplayHitTarget.SingleItem(expandedHits[0].placed)

        val minDist = sqrt(expandedHits.minOf { it.distSq })
        val plausibleThreshold = minDist + ambiguitySlackPx
        val plausible = expandedHits.filter { sqrt(it.distSq) <= plausibleThreshold }

        return if (plausible.size >= 2) {
            DisplayHitTarget.AmbiguousItems(
                plausible.map { it.placed }.sortedWith(PLACED_ITEM_COMPARATOR)
            )
        } else {
            val closest = expandedHits.minBy { it.distSq }
            DisplayHitTarget.SingleItem(closest.placed)
        }
    }

    /**
     * Hit-tests rendered entry cards using the exact visible geometry.
     */
    fun hitTestVisualTimeline(
        layout: TimelineLayoutResult,
        tapX: Float,
        tapY: Float,
        rulerWidthPx: Float,
        laneAreaWidthPx: Float,
        cardHorizontalGapPx: Float,
        topTimeMs: Long,
        pxPerMs: Double,
        minTouchPx: Float,
        minClearDirectPx: Float = minTouchPx * 0.25f, // 12dp when minTouchPx = 48dp
        ambiguitySlackPx: Float = minTouchPx * 0.167f // 8dp slack among expanded hits
    ): TimelineHitTarget? {
        val unified = UnifiedTimelineLayoutResult(
            items = layout.entries.map {
                PlacedTimelineItem(
                    item = TimelineDisplayItem.Entry(it.record),
                    leftFraction = it.leftFraction,
                    rightFraction = it.rightFraction,
                    drawnStartMs = it.drawnStartMs,
                    drawnEndMs = it.drawnEndMs,
                    columnIndex = it.columnIndex,
                    columnCount = it.columnCount
                )
            }
        )
        return when (
            val hit = hitTestDisplayItems(
                layout = unified,
                tapX = tapX,
                tapY = tapY,
                rulerWidthPx = rulerWidthPx,
                laneAreaWidthPx = laneAreaWidthPx,
                cardHorizontalGapPx = cardHorizontalGapPx,
                topTimeMs = topTimeMs,
                pxPerMs = pxPerMs,
                minTouchPx = minTouchPx,
                minClearDirectPx = minClearDirectPx,
                ambiguitySlackPx = ambiguitySlackPx
            )
        ) {
            is DisplayHitTarget.SingleItem -> {
                val entry = hit.placed.item as? TimelineDisplayItem.Entry ?: return null
                TimelineHitTarget.SingleEntry(
                    PlacedTimelineEntry(
                        record = entry.record,
                        leftFraction = hit.placed.leftFraction,
                        rightFraction = hit.placed.rightFraction,
                        drawnStartMs = hit.placed.drawnStartMs,
                        drawnEndMs = hit.placed.drawnEndMs,
                        columnIndex = hit.placed.columnIndex,
                        columnCount = hit.placed.columnCount
                    )
                )
            }

            is DisplayHitTarget.AmbiguousItems -> {
                TimelineHitTarget.AmbiguousCandidates(
                    hit.candidates.mapNotNull { placed ->
                        val entry = placed.item as? TimelineDisplayItem.Entry ?: return@mapNotNull null
                        PlacedTimelineEntry(
                            record = entry.record,
                            leftFraction = placed.leftFraction,
                            rightFraction = placed.rightFraction,
                            drawnStartMs = placed.drawnStartMs,
                            drawnEndMs = placed.drawnEndMs,
                            columnIndex = placed.columnIndex,
                            columnCount = placed.columnCount
                        )
                    }
                )
            }

            null -> null
        }
    }

    fun parseInstantOrNull(iso: String): Instant? {
        return try {
            Instant.parse(iso)
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(iso).toInstant()
            } catch (_: Exception) {
                null
            }
        }
    }

    val RECORD_COMPARATOR = compareBy<TimelineRecord>(
        { it.startMs },
        { -(it.endMs - it.startMs) },
        { it.spaceEntry.spaceName.lowercase() },
        { it.spaceEntry.entry.id }
    )

    private val PLACED_ITEM_COMPARATOR = compareBy<PlacedTimelineItem>(
        { it.item.startMs },
        { -(it.item.endMs - it.item.startMs) },
        { it.leftFraction },
        { it.item.id }
    )

    private val VISUAL_NODE_COMPARATOR = compareBy<VisualNode>(
        { it.startMs },
        { -(it.drawnEndMs - it.startMs) },
        { -(it.realEndMs - it.startMs) },
        { it.id }
    )
}
