package com.example.domain

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.example.data.model.EntryMode
import com.example.ui.theme.DuospectColors
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class SpaceDisplayMode(val storageKey: String, val label: String) {
    OFF("off", "Off"),
    BLOCK("block", "Block"),
    ON("on", "On");

    companion object {
        fun fromStorageKey(raw: String?): SpaceDisplayMode {
            return entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: ON
        }
    }
}

data class SpaceBlock(
    val id: String,
    val spaceId: String,
    val spaceName: String,
    val startMs: Long,
    val endMs: Long,
    val isZeroDuration: Boolean,
    val records: List<TimelineRecord>
)

sealed interface TimelineDisplayItem {
    val id: String
    val spaceId: String
    val spaceName: String
    val startMs: Long
    val endMs: Long
    val isZeroDuration: Boolean

    data class Entry(val record: TimelineRecord) : TimelineDisplayItem {
        override val id: String = "entry_${record.spaceEntry.entry.id}"
        override val spaceId: String = record.spaceEntry.entry.space_id
        override val spaceName: String = record.spaceEntry.spaceName
        override val startMs: Long = record.startMs
        override val endMs: Long = record.endMs
        override val isZeroDuration: Boolean = record.isZeroDuration
    }

    data class Block(val block: SpaceBlock) : TimelineDisplayItem {
        override val id: String = block.id
        override val spaceId: String = block.spaceId
        override val spaceName: String = block.spaceName
        override val startMs: Long = block.startMs
        override val endMs: Long = block.endMs
        override val isZeroDuration: Boolean = block.isZeroDuration
    }
}

data class DailyIntervalFraction(
    val startFraction: Float,
    val endFraction: Float,
    val isZeroDuration: Boolean
)

data class DailyModeSummary(
    val mode: EntryMode,
    val occupiedIntervals: List<DailyIntervalFraction> = emptyList(),
    val totalDurationMs: Long = 0L
)

data class DailyGradientStop(
    val fraction: Float,
    val color: Color
)

data class DailySummaryState(
    val date: LocalDate,
    val isLoading: Boolean = false,
    val hasError: Boolean = false,
    val prospect: DailyModeSummary = DailyModeSummary(EntryMode.PROSPECT),
    val retrospect: DailyModeSummary = DailyModeSummary(EntryMode.RETROSPECT),
    val gradientStops: List<DailyGradientStop> = listOf(
        DailyGradientStop(0f, DuospectColors.Background),
        DailyGradientStop(1f, DuospectColors.Background)
    )
)

object SpaceBlockEngine {

    /**
     * Converts deduplicated [records] into sorted [TimelineDisplayItem]s according to [spaceModes]:
     * - [SpaceDisplayMode.OFF]: entries are omitted.
     * - [SpaceDisplayMode.ON]: each entry remains an individual [TimelineDisplayItem.Entry].
     * - [SpaceDisplayMode.BLOCK]: overlapping or touching intervals within the same Space merge
     *   into a [SpaceBlock] using actual timestamps only (minimum visual height never bridges gaps).
     *   Entries from different Spaces never merge. Isolated zero-duration entries stay point blocks.
     */
    fun buildDisplayItems(
        records: List<TimelineRecord>,
        spaceModes: Map<String, SpaceDisplayMode>
    ): List<TimelineDisplayItem> {
        TimelineTraceCounters.onSpaceBlockBuild()
        if (records.isEmpty()) return emptyList()

        val seenEntryIds = HashSet<String>(records.size)
        val onItems = ArrayList<TimelineDisplayItem>()
        val blockRecordsBySpace = LinkedHashMap<String, MutableList<TimelineRecord>>()

        for (rec in records) {
            if (!seenEntryIds.add(rec.spaceEntry.entry.id)) continue
            val spaceId = rec.spaceEntry.entry.space_id
            when (spaceModes[spaceId] ?: SpaceDisplayMode.ON) {
                SpaceDisplayMode.OFF -> Unit
                SpaceDisplayMode.ON -> onItems.add(TimelineDisplayItem.Entry(rec))
                SpaceDisplayMode.BLOCK -> {
                    blockRecordsBySpace.getOrPut(spaceId) { ArrayList() }.add(rec)
                }
            }
        }

        val blockItems = ArrayList<TimelineDisplayItem>()
        for ((spaceId, spaceRecords) in blockRecordsBySpace) {
            val blocks = mergeSpaceBlocks(spaceId, spaceRecords)
            for (block in blocks) {
                blockItems.add(TimelineDisplayItem.Block(block))
            }
        }

        val combined = ArrayList<TimelineDisplayItem>(onItems.size + blockItems.size)
        combined.addAll(onItems)
        combined.addAll(blockItems)
        combined.sortWith(DISPLAY_ITEM_COMPARATOR)
        return combined
    }

    fun mergeSpaceBlocks(
        spaceId: String,
        spaceRecords: List<TimelineRecord>
    ): List<SpaceBlock> {
        if (spaceRecords.isEmpty()) return emptyList()
        val ordered = spaceRecords.sortedWith(BLOCK_MERGE_COMPARATOR)

        val blocks = ArrayList<SpaceBlock>()
        var curStartMs = ordered[0].startMs
        var curEndMs = ordered[0].endMs
        var curGroup = ArrayList<TimelineRecord>().apply { add(ordered[0]) }

        fun flushGroup() {
            val sortedGroup = curGroup.sortedWith(TimelineEngine.RECORD_COMPARATOR)
            val spaceName = sortedGroup.first().spaceEntry.spaceName
            val firstId = sortedGroup.first().spaceEntry.entry.id
            blocks.add(
                SpaceBlock(
                    id = "block_${spaceId}_${curStartMs}_${curEndMs}_$firstId",
                    spaceId = spaceId,
                    spaceName = spaceName,
                    startMs = curStartMs,
                    endMs = curEndMs,
                    isZeroDuration = curStartMs == curEndMs,
                    records = sortedGroup
                )
            )
        }

        for (i in 1 until ordered.size) {
            val rec = ordered[i]
            if (rec.startMs <= curEndMs) {
                if (rec.endMs > curEndMs) {
                    curEndMs = rec.endMs
                }
                curGroup.add(rec)
            } else {
                flushGroup()
                curStartMs = rec.startMs
                curEndMs = rec.endMs
                curGroup = ArrayList<TimelineRecord>().apply { add(rec) }
            }
        }
        flushGroup()
        return blocks
    }

    fun queryDisplayItemsInRange(
        sortedItems: List<TimelineDisplayItem>,
        rangeStartMs: Long,
        rangeEndMs: Long
    ): List<TimelineDisplayItem> {
        if (sortedItems.isEmpty()) return emptyList()
        val result = ArrayList<TimelineDisplayItem>()
        for (item in sortedItems) {
            if (item.startMs > rangeEndMs) break
            val intersects = if (item.isZeroDuration) {
                item.startMs in rangeStartMs..rangeEndMs
            } else {
                item.endMs > rangeStartMs && item.startMs < rangeEndMs
            }
            if (intersects) {
                result.add(item)
            }
        }
        return result
    }

    private val BLOCK_MERGE_COMPARATOR = compareBy<TimelineRecord>(
        { it.startMs },
        { -it.endMs },
        { it.spaceEntry.entry.id }
    )

    val DISPLAY_ITEM_COMPARATOR = compareBy<TimelineDisplayItem>(
        { it.startMs },
        { -(it.endMs - it.startMs) },
        { it.spaceName.lowercase() },
        { it.id }
    )
}

object DailySummaryEngine {

    private const val GRADIENT_BUCKETS = 144
    private const val MODE_FADE_WIDTH = 0.032f
    private const val POINT_HALF_WIDTH = 0.024f
    private const val PRIMARY_HALO_WIDTH = 0.056f
    private val NEUTRAL_TINT = Color(0xFFA1A1AA)

    private data class NormalizedInterval(
        val startFrac: Float,
        val endFrac: Float,
        val isZeroDuration: Boolean
    )

    fun compute(
        date: LocalDate,
        zoneId: ZoneId,
        records: List<TimelineRecord>,
        spaceModes: Map<String, SpaceDisplayMode>,
        isLoading: Boolean,
        hasError: Boolean = false,
        spaceColorsById: Map<String, SpaceColorPalette> = emptyMap()
    ): DailySummaryState {
        TimelineTraceCounters.onDailySummaryCompute()
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayLengthMs = (dayEndMs - dayStartMs).coerceAtLeast(1L)

        val prospectSpans = ArrayList<Pair<Long, Long>>()
        val prospectPoints = ArrayList<Long>()
        val retrospectSpans = ArrayList<Pair<Long, Long>>()
        val retrospectPoints = ArrayList<Long>()

        val intervalsBySpaceAndMode = LinkedHashMap<String, Pair<MutableList<NormalizedInterval>, MutableList<NormalizedInterval>>>()

        val seenIds = HashSet<String>(records.size)
        for (rec in records) {
            val entry = rec.spaceEntry.entry
            if (!seenIds.add(entry.id)) continue
            val mode = spaceModes[entry.space_id] ?: SpaceDisplayMode.ON
            if (mode == SpaceDisplayMode.OFF) continue

            if (rec.isZeroDuration) {
                if (rec.startMs in dayStartMs until dayEndMs) {
                    if (entry.mode == EntryMode.PROSPECT) {
                        prospectPoints.add(rec.startMs)
                    } else {
                        retrospectPoints.add(rec.startMs)
                    }
                    val f = ((rec.startMs - dayStartMs).toDouble() / dayLengthMs.toDouble()).toFloat().coerceIn(0f, 1f)
                    val pair = intervalsBySpaceAndMode.getOrPut(entry.space_id) { ArrayList<NormalizedInterval>() to ArrayList() }
                    val target = if (entry.mode == EntryMode.PROSPECT) pair.first else pair.second
                    target.add(NormalizedInterval(f, f, isZeroDuration = true))
                }
            } else if (rec.endMs > dayStartMs && rec.startMs < dayEndMs) {
                val clippedStart = max(rec.startMs, dayStartMs)
                val clippedEnd = min(rec.endMs, dayEndMs)
                if (clippedEnd > clippedStart) {
                    if (entry.mode == EntryMode.PROSPECT) {
                        prospectSpans.add(clippedStart to clippedEnd)
                    } else {
                        retrospectSpans.add(clippedStart to clippedEnd)
                    }
                    val sf = ((clippedStart - dayStartMs).toDouble() / dayLengthMs.toDouble()).toFloat().coerceIn(0f, 1f)
                    val ef = ((clippedEnd - dayStartMs).toDouble() / dayLengthMs.toDouble()).toFloat().coerceIn(0f, 1f)
                    val pair = intervalsBySpaceAndMode.getOrPut(entry.space_id) { ArrayList<NormalizedInterval>() to ArrayList() }
                    val target = if (entry.mode == EntryMode.PROSPECT) pair.first else pair.second
                    target.add(NormalizedInterval(sf, ef, isZeroDuration = false))
                }
            }
        }

        val gradientStops = computeGradientStops(
            intervalsBySpaceAndMode = intervalsBySpaceAndMode,
            spaceColorsById = spaceColorsById
        )

        return DailySummaryState(
            date = date,
            isLoading = isLoading,
            hasError = hasError,
            prospect = buildModeSummary(
                mode = EntryMode.PROSPECT,
                spans = prospectSpans,
                points = prospectPoints,
                dayStartMs = dayStartMs,
                dayLengthMs = dayLengthMs
            ),
            retrospect = buildModeSummary(
                mode = EntryMode.RETROSPECT,
                spans = retrospectSpans,
                points = retrospectPoints,
                dayStartMs = dayStartMs,
                dayLengthMs = dayLengthMs
            ),
            gradientStops = gradientStops
        )
    }

    private fun computeGradientStops(
        intervalsBySpaceAndMode: Map<String, Pair<List<NormalizedInterval>, List<NormalizedInterval>>>,
        spaceColorsById: Map<String, SpaceColorPalette>
    ): List<DailyGradientStop> {
        val bg = DuospectColors.Background
        if (intervalsBySpaceAndMode.isEmpty()) {
            return listOf(DailyGradientStop(0f, bg), DailyGradientStop(1f, bg))
        }

        val bucketCount = GRADIENT_BUCKETS + 1
        val sumR = FloatArray(bucketCount)
        val sumG = FloatArray(bucketCount)
        val sumB = FloatArray(bucketCount)
        val sumW = FloatArray(bucketCount)
        val maxW = FloatArray(bucketCount)

        // Sort spaceIds deterministically so floating-point accumulation is 100% order-independent
        val sortedSpaceIds = intervalsBySpaceAndMode.keys.sorted()
        val prospectWeights = FloatArray(bucketCount)
        val retrospectWeights = FloatArray(bucketCount)
        val primaryWeights = FloatArray(bucketCount)

        for (spaceId in sortedSpaceIds) {
            val (prospectList, retrospectList) = intervalsBySpaceAndMode[spaceId] ?: continue
            val palette = spaceColorsById[spaceId]
            val primaryColor = palette?.primaryColor
            val prospectColor = palette?.prospectColor ?: primaryColor ?: NEUTRAL_TINT
            val retrospectColor = palette?.retrospectColor ?: primaryColor ?: NEUTRAL_TINT

            prospectWeights.fill(0f)
            retrospectWeights.fill(0f)
            primaryWeights.fill(0f)

            for (iv in prospectList) {
                accumulateIntervalWeights(iv, prospectWeights, MODE_FADE_WIDTH, POINT_HALF_WIDTH, 1.0f)
                if (primaryColor != null) {
                    accumulateIntervalWeights(iv, primaryWeights, PRIMARY_HALO_WIDTH, PRIMARY_HALO_WIDTH * 0.9f, 0.38f)
                }
            }
            for (iv in retrospectList) {
                accumulateIntervalWeights(iv, retrospectWeights, MODE_FADE_WIDTH, POINT_HALF_WIDTH, 1.0f)
                if (primaryColor != null) {
                    accumulateIntervalWeights(iv, primaryWeights, PRIMARY_HALO_WIDTH, PRIMARY_HALO_WIDTH * 0.9f, 0.38f)
                }
            }

            for (b in 0 until bucketCount) {
                val pw = prospectWeights[b]
                if (pw > 0.001f) {
                    sumR[b] += prospectColor.red * pw
                    sumG[b] += prospectColor.green * pw
                    sumB[b] += prospectColor.blue * pw
                    sumW[b] += pw
                    if (pw > maxW[b]) maxW[b] = pw
                }
                val rw = retrospectWeights[b]
                if (rw > 0.001f) {
                    sumR[b] += retrospectColor.red * rw
                    sumG[b] += retrospectColor.green * rw
                    sumB[b] += retrospectColor.blue * rw
                    sumW[b] += rw
                    if (rw > maxW[b]) maxW[b] = rw
                }
                if (primaryColor != null) {
                    val bw = primaryWeights[b]
                    if (bw > 0.001f) {
                        sumR[b] += primaryColor.red * bw
                        sumG[b] += primaryColor.green * bw
                        sumB[b] += primaryColor.blue * bw
                        sumW[b] += bw
                        if (bw > maxW[b]) maxW[b] = bw
                    }
                }
            }
        }

        val sampledColors = Array(bucketCount) { b ->
            val tw = sumW[b]
            if (tw <= 0.002f) {
                bg
            } else {
                val invW = 1f / tw
                val blended = Color(
                    red = (sumR[b] * invW).coerceIn(0f, 1f),
                    green = (sumG[b] * invW).coerceIn(0f, 1f),
                    blue = (sumB[b] * invW).coerceIn(0f, 1f),
                    alpha = 1f
                )
                val intensity = (maxW[b].coerceIn(0f, 1f) * 0.44f + (1f - exp(-tw * 0.42f)) * 0.18f)
                    .coerceIn(0f, 0.62f)
                lerp(bg, blended, intensity)
            }
        }

        val compressed = ArrayList<DailyGradientStop>(bucketCount)
        compressed.add(DailyGradientStop(0f, sampledColors[0]))
        var lastEmitted = sampledColors[0]
        for (b in 1 until bucketCount - 1) {
            val c = sampledColors[b]
            val next = sampledColors[b + 1]
            val sameAsPrev = colorClose(c, lastEmitted)
            val sameAsNext = colorClose(c, next)
            if (!(sameAsPrev && sameAsNext)) {
                compressed.add(DailyGradientStop(b.toFloat() / GRADIENT_BUCKETS.toFloat(), c))
                lastEmitted = c
            }
        }
        compressed.add(DailyGradientStop(1f, sampledColors[bucketCount - 1]))
        return compressed
    }

    private fun accumulateIntervalWeights(
        iv: NormalizedInterval,
        outWeights: FloatArray,
        fadeWidth: Float,
        pointHalfWidth: Float,
        peakWeight: Float
    ) {
        val lastIdx = outWeights.lastIndex
        val sMin = if (iv.isZeroDuration) (iv.startFrac - pointHalfWidth) else (iv.startFrac - fadeWidth)
        val eMax = if (iv.isZeroDuration) (iv.startFrac + pointHalfWidth) else (iv.endFrac + fadeWidth)
        val bStart = max(0, (sMin * lastIdx).toInt() - 1)
        val bEnd = min(lastIdx, (eMax * lastIdx).toInt() + 1)

        for (b in bStart..bEnd) {
            val x = b.toFloat() / lastIdx.toFloat()
            val w = if (iv.isZeroDuration) {
                val d = abs(x - iv.startFrac)
                if (d >= pointHalfWidth) 0f else smoothStep(1f - d / pointHalfWidth) * peakWeight * 0.9f
            } else {
                when {
                    x in iv.startFrac..iv.endFrac -> peakWeight
                    x < iv.startFrac -> {
                        val d = iv.startFrac - x
                        if (d >= fadeWidth) 0f else smoothStep(1f - d / fadeWidth) * peakWeight
                    }
                    else -> {
                        val d = x - iv.endFrac
                        if (d >= fadeWidth) 0f else smoothStep(1f - d / fadeWidth) * peakWeight
                    }
                }
            }
            if (w > outWeights[b]) {
                outWeights[b] = w
            }
        }
    }

    private fun smoothStep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun colorClose(a: Color, b: Color): Boolean {
        val dr = abs(a.red - b.red)
        val dg = abs(a.green - b.green)
        val db = abs(a.blue - b.blue)
        return dr < 0.004f && dg < 0.004f && db < 0.004f
    }

    fun normalizeGradientStops(stops: List<DailyGradientStop>): List<DailyGradientStop> {
        val bg = DuospectColors.Background
        if (stops.isEmpty()) {
            return listOf(DailyGradientStop(0f, bg), DailyGradientStop(1f, bg))
        }
        val sorted = stops.map { DailyGradientStop(it.fraction.coerceIn(0f, 1f), it.color) }
            .sortedBy { it.fraction }
        val out = ArrayList<DailyGradientStop>(sorted.size + 2)
        if (sorted.first().fraction > 0.0001f) {
            out.add(DailyGradientStop(0f, sorted.first().color))
        }
        for (s in sorted) {
            if (out.isEmpty() || abs(out.last().fraction - s.fraction) > 0.0001f) {
                out.add(s)
            }
        }
        if (out.last().fraction < 0.9999f) {
            out.add(DailyGradientStop(1f, out.last().color))
        }
        if (out.size == 1) {
            out.add(DailyGradientStop(1f, out[0].color))
        }
        return out
    }

    fun evaluateGradientColorAt(stops: List<DailyGradientStop>, fraction: Float): Color {
        if (stops.isEmpty()) return DuospectColors.Background
        val x = fraction.coerceIn(0f, 1f)
        if (stops.size == 1 || x <= stops.first().fraction) return stops.first().color
        if (x >= stops.last().fraction) return stops.last().color

        var lo = 0
        var hi = stops.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (stops[mid].fraction <= x) {
                lo = mid
            } else {
                hi = mid
            }
        }
        val a = stops[lo]
        val b = stops[hi]
        val span = b.fraction - a.fraction
        if (span <= 1e-6f) return a.color
        val t = ((x - a.fraction) / span).coerceIn(0f, 1f)
        return lerp(a.color, b.color, t)
    }

    /**
     * Smoothly blends two compressed stop lists of potentially different lengths by merging the
     * sorted union of stop coordinates and evaluating each list piecewise-linearly at every stop.
     */
    fun blendGradientStops(
        stopsA: List<DailyGradientStop>,
        stopsB: List<DailyGradientStop>,
        fraction: Float
    ): List<DailyGradientStop> {
        val f = fraction.coerceIn(0f, 1f)
        val normA = normalizeGradientStops(stopsA)
        val normB = normalizeGradientStops(stopsB)
        if (f <= 0.001f) return normA
        if (f >= 0.999f) return normB

        val merged = ArrayList<DailyGradientStop>(normA.size + normB.size)
        var i = 0
        var j = 0
        var lastX = -1f
        while (i < normA.size || j < normB.size) {
            val x = when {
                i >= normA.size -> normB[j++].fraction
                j >= normB.size -> normA[i++].fraction
                normA[i].fraction < normB[j].fraction - 0.0001f -> normA[i++].fraction
                normB[j].fraction < normA[i].fraction - 0.0001f -> normB[j++].fraction
                else -> {
                    val v = normA[i].fraction
                    i++
                    j++
                    v
                }
            }
            if (lastX < 0f || x - lastX > 0.0001f) {
                val cA = evaluateGradientColorAt(normA, x)
                val cB = evaluateGradientColorAt(normB, x)
                merged.add(DailyGradientStop(x, lerp(cA, cB, f)))
                lastX = x
            }
        }
        if (merged.size == 1) {
            merged.add(DailyGradientStop(1f, merged[0].color))
        }
        return merged
    }

    private fun buildModeSummary(
        mode: EntryMode,
        spans: List<Pair<Long, Long>>,
        points: List<Long>,
        dayStartMs: Long,
        dayLengthMs: Long
    ): DailyModeSummary {
        val merged = mergeSpans(spans)
        var totalDurationMs = 0L
        val fractions = ArrayList<DailyIntervalFraction>(merged.size + points.size)

        for ((s, e) in merged) {
            totalDurationMs += (e - s)
            val sf = ((s - dayStartMs).toDouble() / dayLengthMs.toDouble()).toFloat().coerceIn(0f, 1f)
            val ef = ((e - dayStartMs).toDouble() / dayLengthMs.toDouble()).toFloat().coerceIn(0f, 1f)
            fractions.add(DailyIntervalFraction(startFraction = sf, endFraction = ef, isZeroDuration = false))
        }

        for (pt in points) {
            val coveredBySpan = merged.any { (s, e) -> pt in s..e }
            if (!coveredBySpan) {
                val frac = ((pt - dayStartMs).toDouble() / dayLengthMs.toDouble()).toFloat().coerceIn(0f, 1f)
                fractions.add(DailyIntervalFraction(startFraction = frac, endFraction = frac, isZeroDuration = true))
            }
        }

        fractions.sortBy { it.startFraction }
        return DailyModeSummary(
            mode = mode,
            occupiedIntervals = fractions,
            totalDurationMs = totalDurationMs
        )
    }

    private fun mergeSpans(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.sortedWith(compareBy<Pair<Long, Long>>({ it.first }, { -it.second }))
        val out = ArrayList<Pair<Long, Long>>(sorted.size)
        var curStart = sorted[0].first
        var curEnd = sorted[0].second
        for (i in 1 until sorted.size) {
            val (s, e) = sorted[i]
            if (s <= curEnd) {
                if (e > curEnd) curEnd = e
            } else {
                out.add(curStart to curEnd)
                curStart = s
                curEnd = e
            }
        }
        out.add(curStart to curEnd)
        return out
    }

    fun formatSummaryDuration(durationMs: Long): String {
        val totalSeconds = durationMs.coerceAtLeast(0L) / 1000L
        if (totalSeconds == 0L) return "0m"
        if (totalSeconds < 60L) return "${totalSeconds}s"
        val totalMinutes = totalSeconds / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
            hours > 0L -> "${hours}h"
            else -> "${minutes}m"
        }
    }
}
