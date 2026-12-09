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
    val color: Color,
    val activity: Float = 0f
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

    private const val GRADIENT_BUCKETS = 192
    private const val MIN_ACTIVE_WEIGHT = 0.002f
    private const val EDGE_END_PINCH_WIDTH = 0.022f
    private val NEUTRAL_TINT = Color(0xFFA1A1AA)

    private data class NormalizedInterval(
        val startFrac: Float,
        val endFrac: Float,
        val isZeroDuration: Boolean
    )

    private val NORMALIZED_INTERVAL_COMPARATOR = compareBy<NormalizedInterval>(
        { it.startFrac },
        { it.endFrac },
        { it.isZeroDuration }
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
            return listOf(DailyGradientStop(0f, bg, 0f), DailyGradientStop(1f, bg, 0f))
        }

        val bucketCount = GRADIENT_BUCKETS + 1
        val sumR = FloatArray(bucketCount)
        val sumG = FloatArray(bucketCount)
        val sumB = FloatArray(bucketCount)
        val sumW = FloatArray(bucketCount)
        val maxSpanActivity = FloatArray(bucketCount)
        val densityAcc = FloatArray(bucketCount)

        // Sort spaceIds and per-space intervals deterministically so accumulation is order-independent
        val sortedSpaceIds = intervalsBySpaceAndMode.keys.sorted()
        val prospectWeights = FloatArray(bucketCount)
        val retrospectWeights = FloatArray(bucketCount)
        val primaryWeights = FloatArray(bucketCount)

        for (spaceId in sortedSpaceIds) {
            val (rawProspect, rawRetrospect) = intervalsBySpaceAndMode[spaceId] ?: continue
            val prospectList = rawProspect.sortedWith(NORMALIZED_INTERVAL_COMPARATOR)
            val retrospectList = rawRetrospect.sortedWith(NORMALIZED_INTERVAL_COMPARATOR)
            val palette = spaceColorsById[spaceId]
            val primaryColor = palette?.primaryColor
            val prospectColor = palette?.prospectColor ?: primaryColor ?: NEUTRAL_TINT
            val retrospectColor = palette?.retrospectColor ?: primaryColor ?: NEUTRAL_TINT

            prospectWeights.fill(0f)
            retrospectWeights.fill(0f)
            primaryWeights.fill(0f)

            for (iv in prospectList) {
                accumulateIntervalProfile(
                    iv = iv,
                    outModeWeights = prospectWeights,
                    outMaxActivity = maxSpanActivity,
                    outDensityAcc = densityAcc,
                    peakWeight = 1.0f,
                    includePrimary = primaryColor != null,
                    outPrimaryWeights = primaryWeights
                )
            }
            for (iv in retrospectList) {
                accumulateIntervalProfile(
                    iv = iv,
                    outModeWeights = retrospectWeights,
                    outMaxActivity = maxSpanActivity,
                    outDensityAcc = densityAcc,
                    peakWeight = 1.0f,
                    includePrimary = primaryColor != null,
                    outPrimaryWeights = primaryWeights
                )
            }

            for (b in 0 until bucketCount) {
                val pw = prospectWeights[b]
                if (pw > 0.001f) {
                    sumR[b] += prospectColor.red * pw
                    sumG[b] += prospectColor.green * pw
                    sumB[b] += prospectColor.blue * pw
                    sumW[b] += pw
                }
                val rw = retrospectWeights[b]
                if (rw > 0.001f) {
                    sumR[b] += retrospectColor.red * rw
                    sumG[b] += retrospectColor.green * rw
                    sumB[b] += retrospectColor.blue * rw
                    sumW[b] += rw
                }
                if (primaryColor != null) {
                    val bw = primaryWeights[b]
                    if (bw > 0.001f) {
                        sumR[b] += primaryColor.red * bw
                        sumG[b] += primaryColor.green * bw
                        sumB[b] += primaryColor.blue * bw
                        sumW[b] += bw
                    }
                }
            }
        }

        // Smooth raw contour activity across adjacent buckets for C2-like curves without flat plateaus
        val rawActivity = FloatArray(bucketCount)
        for (b in 0 until bucketCount) {
            if (sumW[b] > MIN_ACTIVE_WEIGHT) {
                val peak = maxSpanActivity[b].coerceIn(0f, 1f)
                val overlapBoost = (1f - exp(-densityAcc[b] * 0.62f)).coerceIn(0f, 1f)
                // Long single spans swell moderately; dense overlapping clusters swell fuller
                val combined = (peak * 0.62f + overlapBoost * 0.44f).coerceIn(0f, 1f)
                val x = b.toFloat() / GRADIENT_BUCKETS.toFloat()
                val edgePinch = min(
                    smoothStep((x / EDGE_END_PINCH_WIDTH).coerceIn(0f, 1f)),
                    smoothStep(((1f - x) / EDGE_END_PINCH_WIDTH).coerceIn(0f, 1f))
                )
                rawActivity[b] = combined * edgePinch
            }
        }

        // Multi-pass zero-preserving binomial smooth so transitions curve gracefully yet stay calm in gaps
        var currAct = rawActivity
        var scratchAct = FloatArray(bucketCount)
        repeat(3) {
            scratchAct[0] = 0f
            scratchAct[bucketCount - 1] = 0f
            for (b in 1 until bucketCount - 1) {
                if (currAct[b] <= 0.0005f && currAct[b - 1] <= 0.0005f && currAct[b + 1] <= 0.0005f) {
                    scratchAct[b] = 0f
                } else {
                    scratchAct[b] = currAct[b - 1] * 0.22f + currAct[b] * 0.56f + currAct[b + 1] * 0.22f
                }
            }
            val tmp = currAct
            currAct = scratchAct
            scratchAct = tmp
        }

        // Trim tiny smoothing tails back to exact 0f and preserve saturated blended hue at active samples
        val sampledColors = Array(bucketCount) { bg }
        val sampledActivities = FloatArray(bucketCount)
        for (b in 0 until bucketCount) {
            val smoothed = currAct[b]
            val cleanedActivity = if (smoothed <= 0.012f) {
                0f
            } else {
                ((smoothed - 0.012f) / 0.988f).coerceIn(0f, 1f)
            }
            sampledActivities[b] = cleanedActivity
            if (cleanedActivity <= MIN_ACTIVE_WEIGHT) {
                sampledColors[b] = bg
                sampledActivities[b] = 0f
            } else {
                // Find weighted hue from this bucket or nearest active neighbor within smoothing skirt
                val hueColor = resolveBlendedHueNear(b, sumR, sumG, sumB, sumW, bucketCount) ?: bg
                // Keep hue luminous along tapered tips so thickness + Canvas alpha control the fade cleanly
                val vibrancy = (0.64f + 0.36f * cleanedActivity).coerceIn(0.64f, 1.0f)
                sampledColors[b] = lerp(bg, hueColor, vibrancy)
            }
        }

        val compressed = ArrayList<DailyGradientStop>(bucketCount)
        compressed.add(DailyGradientStop(0f, sampledColors[0], sampledActivities[0]))
        var lastColor = sampledColors[0]
        var lastActivity = sampledActivities[0]
        for (b in 1 until bucketCount - 1) {
            val c = sampledColors[b]
            val a = sampledActivities[b]
            val nextC = sampledColors[b + 1]
            val nextA = sampledActivities[b + 1]
            val samePrev = colorClose(c, lastColor) && abs(a - lastActivity) < 0.004f
            val sameNext = colorClose(c, nextC) && abs(a - nextA) < 0.004f
            if (!(samePrev && sameNext)) {
                compressed.add(DailyGradientStop(b.toFloat() / GRADIENT_BUCKETS.toFloat(), c, a))
                lastColor = c
                lastActivity = a
            }
        }
        compressed.add(DailyGradientStop(1f, sampledColors[bucketCount - 1], sampledActivities[bucketCount - 1]))
        return compressed
    }

    private fun resolveBlendedHueNear(
        bucket: Int,
        sumR: FloatArray,
        sumG: FloatArray,
        sumB: FloatArray,
        sumW: FloatArray,
        bucketCount: Int
    ): Color? {
        val tw = sumW[bucket]
        if (tw > MIN_ACTIVE_WEIGHT) {
            val invW = 1f / tw
            return Color(
                red = (sumR[bucket] * invW).coerceIn(0f, 1f),
                green = (sumG[bucket] * invW).coerceIn(0f, 1f),
                blue = (sumB[bucket] * invW).coerceIn(0f, 1f),
                alpha = 1f
            )
        }
        for (offset in 1..4) {
            val left = bucket - offset
            if (left >= 0 && sumW[left] > MIN_ACTIVE_WEIGHT) {
                val invW = 1f / sumW[left]
                return Color(
                    red = (sumR[left] * invW).coerceIn(0f, 1f),
                    green = (sumG[left] * invW).coerceIn(0f, 1f),
                    blue = (sumB[left] * invW).coerceIn(0f, 1f),
                    alpha = 1f
                )
            }
            val right = bucket + offset
            if (right < bucketCount && sumW[right] > MIN_ACTIVE_WEIGHT) {
                val invW = 1f / sumW[right]
                return Color(
                    red = (sumR[right] * invW).coerceIn(0f, 1f),
                    green = (sumG[right] * invW).coerceIn(0f, 1f),
                    blue = (sumB[right] * invW).coerceIn(0f, 1f),
                    alpha = 1f
                )
            }
        }
        return null
    }

    private fun accumulateIntervalProfile(
        iv: NormalizedInterval,
        outModeWeights: FloatArray,
        outMaxActivity: FloatArray,
        outDensityAcc: FloatArray,
        peakWeight: Float,
        includePrimary: Boolean,
        outPrimaryWeights: FloatArray
    ) {
        val lastIdx = outModeWeights.lastIndex
        val spanLen = if (iv.isZeroDuration) 0f else (iv.endFrac - iv.startFrac).coerceAtLeast(0f)
        // Wide, gentle skirts so tails glide smoothly into the background; short points get a slightly wider tail to remain legible ripples
        val modeSkirt = if (iv.isZeroDuration || spanLen < 0.014f) {
            0.028f
        } else {
            (0.024f + min(spanLen * 0.12f, 0.018f))
        }
        val haloSkirt = modeSkirt * 1.35f

        val sMin = iv.startFrac - haloSkirt
        val eMax = (if (iv.isZeroDuration) iv.startFrac else iv.endFrac) + haloSkirt
        val bStart = max(0, (sMin * lastIdx).toInt() - 1)
        val bEnd = min(lastIdx, (eMax * lastIdx).toInt() + 1)

        // Duration scale: isolated ~20m point -> ~0.36 delicate ripple; 3h session -> ~0.68 broad swell; 7h+ -> ~0.78 dome
        val durationScale = if (iv.isZeroDuration) {
            0.34f
        } else {
            (0.38f + 0.42f * smoothStep((spanLen / 0.20f).coerceIn(0f, 1f))).coerceIn(0.38f, 0.80f)
        }

        for (b in bStart..bEnd) {
            val x = b.toFloat() / lastIdx.toFloat()
            val modeEnvelope = if (iv.isZeroDuration) {
                val d = abs(x - iv.startFrac)
                if (d >= modeSkirt) 0f else {
                    smoothStep(1f - d / modeSkirt)
                }
            } else {
                when {
                    x in iv.startFrac..iv.endFrac -> {
                        val distStart = x - iv.startFrac
                        val distEnd = iv.endFrac - x
                        val shoulder = min(spanLen * 0.42f, 0.048f).coerceAtLeast(0.006f)
                        val edgeT = smoothStep((min(distStart, distEnd) / shoulder).coerceIn(0f, 1f))
                        // Seam at boundary matches skirt peak (0.48) cleanly so the upper contour bends smoothly
                        val shoulderShape = 0.48f + 0.52f * edgeT
                        // Subtle convex crown so long stretches stay gently curved without pinching to a point
                        val mid = (iv.startFrac + iv.endFrac) * 0.5f
                        val normDist = if (spanLen > 0.001f) abs(x - mid) / (spanLen * 0.5f) else 0f
                        val arch = 0.87f + 0.13f * smoothStep((1f - normDist).coerceIn(0f, 1f))
                        shoulderShape * arch
                    }
                    x < iv.startFrac -> {
                        val d = iv.startFrac - x
                        if (d >= modeSkirt) 0f else {
                            smoothStep(1f - d / modeSkirt) * 0.48f
                        }
                    }
                    else -> {
                        val d = x - iv.endFrac
                        if (d >= modeSkirt) 0f else {
                            smoothStep(1f - d / modeSkirt) * 0.48f
                        }
                    }
                }
            }

            if (modeEnvelope > 0.001f) {
                val mw = modeEnvelope * peakWeight
                if (mw > outModeWeights[b]) {
                    outModeWeights[b] = mw
                }
                val shapedActivity = modeEnvelope * durationScale
                if (shapedActivity > outMaxActivity[b]) {
                    outMaxActivity[b] = shapedActivity
                }
                outDensityAcc[b] += modeEnvelope * (0.28f + 0.36f * durationScale)
            }

            if (includePrimary) {
                val haloEnvelope = if (iv.isZeroDuration) {
                    val d = abs(x - iv.startFrac)
                    if (d >= haloSkirt) 0f else {
                        smoothStep(1f - d / haloSkirt) * 0.34f
                    }
                } else {
                    when {
                        x in iv.startFrac..iv.endFrac -> 0.32f
                        x < iv.startFrac -> {
                            val d = iv.startFrac - x
                            if (d >= haloSkirt) 0f else smoothStep(1f - d / haloSkirt) * 0.32f
                        }
                        else -> {
                            val d = x - iv.endFrac
                            if (d >= haloSkirt) 0f else smoothStep(1f - d / haloSkirt) * 0.32f
                        }
                    }
                }
                if (haloEnvelope > outPrimaryWeights[b]) {
                    outPrimaryWeights[b] = haloEnvelope
                }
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
            return listOf(DailyGradientStop(0f, bg, 0f), DailyGradientStop(1f, bg, 0f))
        }
        val sorted = stops.map {
            DailyGradientStop(
                fraction = it.fraction.coerceIn(0f, 1f),
                color = it.color,
                activity = it.activity.coerceIn(0f, 1f)
            )
        }.sortedBy { it.fraction }
        val out = ArrayList<DailyGradientStop>(sorted.size + 2)
        if (sorted.first().fraction > 0.0001f) {
            out.add(DailyGradientStop(0f, sorted.first().color, sorted.first().activity))
        }
        for (s in sorted) {
            if (out.isEmpty() || abs(out.last().fraction - s.fraction) > 0.0001f) {
                out.add(s)
            }
        }
        if (out.last().fraction < 0.9999f) {
            out.add(DailyGradientStop(1f, out.last().color, out.last().activity))
        }
        if (out.size == 1) {
            out.add(DailyGradientStop(1f, out[0].color, out[0].activity))
        }
        return out
    }

    fun evaluateGradientSampleAt(stops: List<DailyGradientStop>, fraction: Float): DailyGradientStop {
        if (stops.isEmpty()) return DailyGradientStop(fraction.coerceIn(0f, 1f), DuospectColors.Background, 0f)
        val x = fraction.coerceIn(0f, 1f)
        if (stops.size == 1 || x <= stops.first().fraction) {
            return stops.first().copy(fraction = x)
        }
        if (x >= stops.last().fraction) {
            return stops.last().copy(fraction = x)
        }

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
        if (span <= 1e-6f) return a.copy(fraction = x)
        val t = ((x - a.fraction) / span).coerceIn(0f, 1f)
        return DailyGradientStop(
            fraction = x,
            color = lerp(a.color, b.color, t),
            activity = a.activity + (b.activity - a.activity) * t
        )
    }

    fun evaluateGradientColorAt(stops: List<DailyGradientStop>, fraction: Float): Color {
        return evaluateGradientSampleAt(stops, fraction).color
    }

    fun evaluateGradientActivityAt(stops: List<DailyGradientStop>, fraction: Float): Float {
        return evaluateGradientSampleAt(stops, fraction).activity
    }

    /**
     * Smoothly blends two compressed stop lists of potentially different lengths by merging the
     * sorted union of stop coordinates and evaluating both contour activity and color at every x.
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
                val sA = evaluateGradientSampleAt(normA, x)
                val sB = evaluateGradientSampleAt(normB, x)
                val blendedActivity = sA.activity + (sB.activity - sA.activity) * f
                val blendedColor = if (sA.activity <= 0.001f && sB.activity <= 0.001f) {
                    lerp(sA.color, sB.color, f)
                } else if (blendedActivity <= 0.002f) {
                    DuospectColors.Background
                } else {
                    val wA = (1f - f) * sA.activity
                    val wB = f * sB.activity
                    val totalW = wA + wB
                    if (totalW <= 1e-5f) {
                        lerp(sA.color, sB.color, f)
                    } else {
                        lerp(sA.color, sB.color, (wB / totalW).coerceIn(0f, 1f))
                    }
                }
                merged.add(DailyGradientStop(x, blendedColor, blendedActivity))
                lastX = x
            }
        }
        if (merged.size == 1) {
            merged.add(DailyGradientStop(1f, merged[0].color, merged[0].activity))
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
