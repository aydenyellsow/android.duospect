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

sealed interface TimelineHitTarget {
    data class SingleEntry(val placed: PlacedTimelineEntry) : TimelineHitTarget
    data class AmbiguousCandidates(val candidates: List<PlacedTimelineEntry>) : TimelineHitTarget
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
    fun zoomAndPanTopTimeMs(
        oldTopTimeMs: Long,
        oldPxPerMs: Double,
        newPxPerMs: Double,
        prevAnchorY: Float,
        currAnchorY: Float
    ): Long {
        if (oldPxPerMs <= 0.0 || newPxPerMs <= 0.0) return oldTopTimeMs
        val timeAtPrevAnchor = oldTopTimeMs.toDouble() + (prevAnchorY.toDouble() / oldPxPerMs)
        val newTop = timeAtPrevAnchor - (currAnchorY.toDouble() / newPxPerMs)
        return newTop.roundToLong()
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
        val rawSliceW = max(0f, (placed.rightFraction - placed.leftFraction) * laneAreaWidthPx)
        val gap = min(cardHorizontalGapPx, rawSliceW * 0.15f)
        val left = rulerWidthPx + placed.leftFraction * laneAreaWidthPx + gap
        val right = max(left + 2f, rulerWidthPx + placed.rightFraction * laneAreaWidthPx - gap)
        val top = TimelineCoordinateMath.timeToY(placed.drawnStartMs, topTimeMs, pxPerMs)
        val bottom = TimelineCoordinateMath.timeToY(placed.drawnEndMs, topTimeMs, pxPerMs)
        return TimelineCardRect(
            left = left,
            top = top,
            right = right,
            bottom = max(top + 2f, bottom)
        )
    }

    /**
     * Resolves visual-rectangle collisions for [sortedRecords] at the current scale:
     * - Every entry is laid out and drawn individually (never collapsed into a group card).
     * - Every entry's top is anchored at its exact startMs.
     * - Drawn interval is [startMs, max(endMs, startMs + minDrawnDurationMs)).
     * - Connected visual-overlap clusters share [0f, 1f] width cleanly:
     *   long entries settle into stable leftmost columns, while shorter entries
     *   share remaining horizontal space according to local sub-interval collisions.
     */
    fun layoutVisualTimeline(
        sortedRecords: List<TimelineRecord>,
        pxPerMs: Double,
        minCardHeightPx: Float,
        alreadySorted: Boolean = true
    ): TimelineLayoutResult {
        if (sortedRecords.isEmpty() || pxPerMs <= 0.0) return TimelineLayoutResult()

        val minDrawnDurationMs = ceil(minCardHeightPx.toDouble() / pxPerMs).toLong().coerceAtLeast(1L)
        val ordered = if (alreadySorted) sortedRecords else sortedRecords.sortedWith(RECORD_COMPARATOR)
        val rawItems = ordered.map { rec ->
            VisualNode(
                id = rec.spaceEntry.entry.id,
                record = rec,
                startMs = rec.startMs,
                realEndMs = rec.endMs,
                drawnEndMs = max(rec.endMs, rec.startMs + minDrawnDurationMs)
            )
        }

        val clusters = splitIntoVisualClusters(rawItems)
        val out = ArrayList<PlacedTimelineEntry>(ordered.size)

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
                    PlacedTimelineEntry(
                        record = node.record,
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

        return TimelineLayoutResult(entries = out)
    }

    private data class VisualNode(
        val id: String,
        val record: TimelineRecord,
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

    private data class CandidateHit(
        val placed: PlacedTimelineEntry,
        val rect: TimelineCardRect,
        val distSq: Float
    )

    /**
     * Hit-tests rendered cards using the exact visible geometry:
     * 1) Checks actual drawn card bounds first. If a tap lands clearly inside one card,
     *    opens that entry directly even if neighboring expanded touch targets overlap the spot.
     * 2) Only when the tap misses clear single-card bounds (or lands on an ultra-narrow sliver
     *    with multiple nearby targets) checks expanded touch targets to either select the sole
     *    plausible entry or return [TimelineHitTarget.AmbiguousCandidates] containing only those
     *    plausible candidates.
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
        if (pxPerMs <= 0.0 || laneAreaWidthPx <= 0f || layout.entries.isEmpty()) return null

        val directHits = ArrayList<CandidateHit>(2)
        val expandedHits = ArrayList<CandidateHit>(6)

        for (placed in layout.entries) {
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
                directHits.add(CandidateHit(placed, rect, distSq = 0f))
                expandedHits.add(CandidateHit(placed, rect, distSq = 0f))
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
                expandedHits.add(CandidateHit(placed, rect, distSq = dx * dx + dy * dy))
            }
        }

        // Step 1: Visible card bounds check
        if (directHits.size == 1) {
            val direct = directHits[0]
            val clearlyTappable = direct.rect.width >= minClearDirectPx && direct.rect.height >= minClearDirectPx
            if (clearlyTappable || expandedHits.size <= 1) {
                return TimelineHitTarget.SingleEntry(direct.placed)
            }
            // Ultra-narrow micro-sliver (< minClearDirectPx wide): check if neighbors are right under fingertip
            val nearby = expandedHits.filter { sqrt(it.distSq) <= minClearDirectPx }
            return if (nearby.size >= 2) {
                TimelineHitTarget.AmbiguousCandidates(
                    nearby.map { it.placed }.sortedWith(PLACED_COMPARATOR)
                )
            } else {
                TimelineHitTarget.SingleEntry(direct.placed)
            }
        }

        if (directHits.size >= 2) {
            return TimelineHitTarget.AmbiguousCandidates(
                directHits.map { it.placed }.sortedWith(PLACED_COMPARATOR)
            )
        }

        // Step 2: Outside visible card bounds -> check expanded touch targets
        if (expandedHits.isEmpty()) return null
        if (expandedHits.size == 1) return TimelineHitTarget.SingleEntry(expandedHits[0].placed)

        val minDist = sqrt(expandedHits.minOf { it.distSq })
        val plausibleThreshold = minDist + ambiguitySlackPx
        val plausible = expandedHits.filter { sqrt(it.distSq) <= plausibleThreshold }

        return if (plausible.size >= 2) {
            TimelineHitTarget.AmbiguousCandidates(
                plausible.map { it.placed }.sortedWith(PLACED_COMPARATOR)
            )
        } else {
            val closest = expandedHits.minBy { it.distSq }
            TimelineHitTarget.SingleEntry(closest.placed)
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

    private val PLACED_COMPARATOR = compareBy<PlacedTimelineEntry>(
        { it.record.startMs },
        { -(it.record.endMs - it.record.startMs) },
        { it.leftFraction },
        { it.record.spaceEntry.entry.id }
    )

    private val VISUAL_NODE_COMPARATOR = compareBy<VisualNode>(
        { it.startMs },
        { -(it.drawnEndMs - it.startMs) },
        { -(it.realEndMs - it.startMs) },
        { it.id }
    )
}
