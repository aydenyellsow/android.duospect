package com.example.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.SpaceEntry
import com.example.data.prefs.SharedPreferencesSpacePresentationStore
import com.example.ui.components.isValueMarkedPlaceholder
import com.example.ui.theme.DuospectColors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimelinePresentationTest {

    private fun record(
        id: String,
        spaceId: String = "sA",
        spaceName: String = "Space A",
        mode: EntryMode = EntryMode.RETROSPECT,
        startIso: String,
        endIso: String,
        label: String? = id,
        value: Double = 1.0,
        metadata: JsonObject = JsonObject(emptyMap())
    ): TimelineRecord {
        val se = SpaceEntry(
            entry = EntryItem(
                id = id,
                space_id = spaceId,
                action_id = "act-$spaceId",
                created_by = "u1",
                mode = mode,
                label = label,
                value = value,
                start_time = startIso,
                end_time = endIso,
                metadata = metadata
            ),
            spaceName = spaceName
        )
        return TimelineEngine.toTimelineRecords(listOf(se)).single()
    }

    @Test
    fun `section 6 Space A scenario merges into two blocks, keeps totals 1h and 50m, and keeps Space B independent`() {
        val records = listOf(
            record("a-p1", "sA", "Space A", EntryMode.PROSPECT, "2026-12-06T09:00:00Z", "2026-12-06T10:00:00Z"),
            record("a-r1", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T09:30:00Z", "2026-12-06T10:15:00Z"),
            record("a-r2", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T11:00:00Z", "2026-12-06T11:05:00Z"),
            // Simultaneous entry in Space B
            record("b-r1", "sB", "Space B", EntryMode.RETROSPECT, "2026-12-06T09:45:00Z", "2026-12-06T10:30:00Z")
        )

        val date = LocalDate.of(2026, 12, 6)
        val utc = ZoneId.of("UTC")

        // Only Space A included in Block mode, Space B Off
        val onlyABlockModes = mapOf("sA" to SpaceDisplayMode.BLOCK, "sB" to SpaceDisplayMode.OFF)
        val itemsABlock = SpaceBlockEngine.buildDisplayItems(records, onlyABlockModes)
        assertEquals(2, itemsABlock.size)
        val b1 = (itemsABlock[0] as TimelineDisplayItem.Block).block
        val b2 = (itemsABlock[1] as TimelineDisplayItem.Block).block
        assertEquals(Instant.parse("2026-12-06T09:00:00Z").toEpochMilli(), b1.startMs)
        assertEquals(Instant.parse("2026-12-06T10:15:00Z").toEpochMilli(), b1.endMs)
        assertEquals(listOf("a-p1", "a-r1"), b1.records.map { it.spaceEntry.entry.id })
        assertEquals(Instant.parse("2026-12-06T11:00:00Z").toEpochMilli(), b2.startMs)
        assertEquals(Instant.parse("2026-12-06T11:05:00Z").toEpochMilli(), b2.endMs)
        assertEquals(listOf("a-r2"), b2.records.map { it.spaceEntry.entry.id })

        val summaryABlock = DailySummaryEngine.compute(date, utc, records, onlyABlockModes, isLoading = false, hasError = false)
        assertEquals(3_600_000L, summaryABlock.prospect.totalDurationMs) // 1h
        assertEquals(3_000_000L, summaryABlock.retrospect.totalDurationMs) // 50m (45m + 5m)
        assertEquals("1h", DailySummaryEngine.formatSummaryDuration(summaryABlock.prospect.totalDurationMs))
        assertEquals("50m", DailySummaryEngine.formatSummaryDuration(summaryABlock.retrospect.totalDurationMs))

        // Switch Space A to On -> 3 individual entries, identical totals
        val onlyAOnModes = mapOf("sA" to SpaceDisplayMode.ON, "sB" to SpaceDisplayMode.OFF)
        val itemsAOn = SpaceBlockEngine.buildDisplayItems(records, onlyAOnModes)
        assertEquals(3, itemsAOn.size)
        assertTrue(itemsAOn.all { it is TimelineDisplayItem.Entry })
        val summaryAOn = DailySummaryEngine.compute(date, utc, records, onlyAOnModes, isLoading = false, hasError = false)
        assertEquals(summaryABlock.prospect.totalDurationMs, summaryAOn.prospect.totalDurationMs)
        assertEquals(summaryABlock.retrospect.totalDurationMs, summaryAOn.retrospect.totalDurationMs)

        // Include Space B in Block mode simultaneously -> Space B never merges into Space A!
        val bothBlockModes = mapOf("sA" to SpaceDisplayMode.BLOCK, "sB" to SpaceDisplayMode.BLOCK)
        val itemsBoth = SpaceBlockEngine.buildDisplayItems(records, bothBlockModes)
        assertEquals(3, itemsBoth.size)
        val blockSpaceIds = itemsBoth.map { (it as TimelineDisplayItem.Block).block.spaceId }
        assertEquals(listOf("sA", "sB", "sA"), blockSpaceIds)

        // With Space B included (09:45-10:30 Retrospect overlaps a-r1 09:30-10:15):
        // Retrospect union = [09:30..10:30] (60m) + [11:00..11:05] (5m) = 65m (1h 5m), NOT 45+5+45 = 95m
        val summaryBoth = DailySummaryEngine.compute(date, utc, records, bothBlockModes, isLoading = false, hasError = false)
        assertEquals(3_600_000L, summaryBoth.prospect.totalDurationMs)
        assertEquals(65L * 60_000L, summaryBoth.retrospect.totalDurationMs)
    }

    @Test
    fun `block mode merges chains and touching intervals, keeps small gaps separate, and preserves isolated zero-duration point blocks`() {
        val items = listOf(
            // Chain of 3 entries in sA ending by touching
            record("c1", "sA", "Space A", EntryMode.PROSPECT, "2026-12-06T08:00:00Z", "2026-12-06T08:20:00Z"),
            record("c2", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T08:15:00Z", "2026-12-06T08:30:00Z"),
            record("c3", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T08:30:00Z", "2026-12-06T08:45:00Z"),
            // 10-second real gap after 08:45 -> 08:45:10..08:45:20 must NOT merge even if visual minCardHeight > 10s
            record("gap1", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T08:45:10Z", "2026-12-06T08:45:20Z"),
            // Isolated zero-duration ping inside its own point block
            record("z-iso", "sA", "Space A", EntryMode.PROSPECT, "2026-12-06T09:00:00Z", "2026-12-06T09:00:00Z"),
            // Zero-duration ping inside c1..c3 span is included without breaking merge
            record("z-in", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T08:25:00Z", "2026-12-06T08:25:00Z"),
            // Same zero-duration ping in sB never merges with sA
            record("z-b", "sB", "Space B", EntryMode.RETROSPECT, "2026-12-06T09:00:00Z", "2026-12-06T09:00:00Z")
        )

        val display = SpaceBlockEngine.buildDisplayItems(
            records = items,
            spaceModes = mapOf("sA" to SpaceDisplayMode.BLOCK, "sB" to SpaceDisplayMode.BLOCK)
        )
        assertEquals(4, display.size)
        val bChain = (display[0] as TimelineDisplayItem.Block).block
        val bGap = (display[1] as TimelineDisplayItem.Block).block
        val bZeroA = (display[2] as TimelineDisplayItem.Block).block
        val bZeroB = (display[3] as TimelineDisplayItem.Block).block

        assertEquals(Instant.parse("2026-12-06T08:00:00Z").toEpochMilli(), bChain.startMs)
        assertEquals(Instant.parse("2026-12-06T08:45:00Z").toEpochMilli(), bChain.endMs)
        assertEquals(listOf("c1", "c2", "z-in", "c3"), bChain.records.map { it.spaceEntry.entry.id })

        assertEquals(Instant.parse("2026-12-06T08:45:10Z").toEpochMilli(), bGap.startMs)
        assertEquals(Instant.parse("2026-12-06T08:45:20Z").toEpochMilli(), bGap.endMs)
        assertFalse(bGap.isZeroDuration)

        assertTrue(bZeroA.isZeroDuration)
        assertEquals("sA", bZeroA.spaceId)
        assertTrue(bZeroB.isZeroDuration)
        assertEquals("sB", bZeroB.spaceId)

        // Visual layout handles minCardHeight collision cleanly without losing either item
        val pxPerMs = (TimelineCoordinateMath.defaultDpPerSecond(760f) * 3.0) / 1000.0
        val placed = TimelineEngine.layoutDisplayItems(display, pxPerMs, minCardHeightPx = 60f)
        assertEquals(4, placed.items.size)
        val boxes = placed.items
        assertTrue(boxes[0].rightFraction <= boxes[1].leftFraction + 0.001f || boxes[1].drawnStartMs >= boxes[0].drawnEndMs)
    }

    @Test
    fun `overnight clipping and DST 23h and 25h day lengths are calculated accurately`() {
        val nyZone = ZoneId.of("America/New_York")
        val records = listOf(
            // Crosses midnight on Dec 6 -> Dec 7 UTC, test in UTC first
            record("ov1", "sA", "Space A", EntryMode.RETROSPECT, "2026-12-06T22:30:00Z", "2026-12-07T02:00:00Z")
        )
        val dec6Summary = DailySummaryEngine.compute(
            date = LocalDate.of(2026, 12, 6),
            zoneId = ZoneId.of("UTC"),
            records = records,
            spaceModes = mapOf("sA" to SpaceDisplayMode.ON),
            isLoading = false,
            hasError = false
        )
        assertEquals(90L * 60_000L, dec6Summary.retrospect.totalDurationMs) // 1h 30m clipped to 22:30..24:00
        assertEquals(0f, dec6Summary.retrospect.occupiedIntervals.single().startFraction.let { it - (22.5f / 24f) }, 0.001f)
        assertEquals(1f, dec6Summary.retrospect.occupiedIntervals.single().endFraction, 0.001f)

        // DST Spring Forward in America/New_York: 2026-03-08 has 23 hours (02:00 jumps to 03:00)
        val dstSpringDay = LocalDate.of(2026, 3, 8)
        val springFullDayRecord = record(
            "spring",
            startIso = "2026-03-08T05:00:00Z", // 00:00 EST
            endIso = "2026-03-09T04:00:00Z", // 00:00 EDT (23 hours later)
            mode = EntryMode.PROSPECT
        )
        val springSummary = DailySummaryEngine.compute(
            date = dstSpringDay,
            zoneId = nyZone,
            records = listOf(springFullDayRecord),
            spaceModes = mapOf("sA" to SpaceDisplayMode.ON),
            isLoading = false,
            hasError = false
        )
        assertEquals(23L * 3_600_000L, springSummary.prospect.totalDurationMs)
        assertEquals(1f, springSummary.prospect.occupiedIntervals.single().endFraction, 0.0001f)

        // DST Fall Back in America/New_York: 2026-11-01 has 25 hours
        val dstFallDay = LocalDate.of(2026, 11, 1)
        val fallHalfRecord = record(
            "fall",
            startIso = "2026-11-01T04:00:00Z", // 00:00 EDT
            endIso = "2026-11-01T16:30:00Z", // 11:30 EST -> 12.5 hours = exactly half of a 25-hour day!
            mode = EntryMode.RETROSPECT
        )
        val fallSummary = DailySummaryEngine.compute(
            date = dstFallDay,
            zoneId = nyZone,
            records = listOf(fallHalfRecord),
            spaceModes = mapOf("sA" to SpaceDisplayMode.ON),
            isLoading = false,
            hasError = false
        )
        assertEquals(12L * 3_600_000L + 30L * 60_000L, fallSummary.retrospect.totalDurationMs)
        assertEquals(0.5f, fallSummary.retrospect.occupiedIntervals.single().endFraction, 0.0001f)
    }

    @Test
    fun `placeholder value detection and per-account space mode persistence work reliably`() {
        assertFalse(isValueMarkedPlaceholder(JsonObject(emptyMap())))
        assertFalse(isValueMarkedPlaceholder(buildJsonObject { put("source", JsonPrimitive("manual")) }))
        assertTrue(isValueMarkedPlaceholder(buildJsonObject { put("placeholder", JsonPrimitive(true)) }))
        assertTrue(isValueMarkedPlaceholder(buildJsonObject { put("is_placeholder", JsonPrimitive(true)) }))
        assertTrue(isValueMarkedPlaceholder(buildJsonObject { put("value_status", JsonPrimitive("placeholder")) }))

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = SharedPreferencesSpacePresentationStore(ctx)
        store.saveMode("acct-1", "s1", SpaceDisplayMode.BLOCK)
        store.saveMode("acct-1", "s2", SpaceDisplayMode.OFF)
        store.saveMode("acct-2", "s1", SpaceDisplayMode.OFF)

        val reloaded = SharedPreferencesSpacePresentationStore(ctx)
        assertEquals(
            mapOf("s1" to SpaceDisplayMode.BLOCK, "s2" to SpaceDisplayMode.OFF),
            reloaded.loadModes("acct-1")
        )
        assertEquals(
            mapOf("s1" to SpaceDisplayMode.OFF),
            reloaded.loadModes("acct-2")
        )
        // Newly joined s3 defaults to ON
        assertEquals(SpaceDisplayMode.ON, reloaded.loadModes("acct-1")["s3"] ?: SpaceDisplayMode.ON)
    }

    @Test
    fun `continuous daily gradient excludes OFF spaces, matches Block vs On, blends deterministically, and fades quiet periods`() {
        val date = LocalDate.of(2026, 12, 6)
        val utc = ZoneId.of("UTC")
        val rA = record("rA", "sA", "Alpha", EntryMode.PROSPECT, "2026-12-06T08:00:00Z", "2026-12-06T10:00:00Z")
        val rB = record("rB", "sB", "Beta", EntryMode.RETROSPECT, "2026-12-06T09:00:00Z", "2026-12-06T11:00:00Z")
        val rC = record("rC", "sC", "Gamma", EntryMode.RETROSPECT, "2026-12-06T16:00:00Z", "2026-12-06T17:00:00Z")

        val colors = mapOf(
            "sA" to SpaceColorPalette(primaryHex = "#64A8FF", prospectHex = "#34D399", retrospectHex = null),
            // sB has primary only -> retrospect falls back to primary
            "sB" to SpaceColorPalette(primaryHex = "#FBBF24", prospectHex = null, retrospectHex = null),
            // sC omitted -> neutral tint fallback
        )

        val onModes = mapOf("sA" to SpaceDisplayMode.ON, "sB" to SpaceDisplayMode.ON, "sC" to SpaceDisplayMode.OFF)
        val blockModes = mapOf("sA" to SpaceDisplayMode.BLOCK, "sB" to SpaceDisplayMode.BLOCK, "sC" to SpaceDisplayMode.OFF)

        val summaryOn = DailySummaryEngine.compute(date, utc, listOf(rA, rB, rC), onModes, isLoading = false, spaceColorsById = colors)
        val summaryBlock = DailySummaryEngine.compute(date, utc, listOf(rA, rB, rC), blockModes, isLoading = false, spaceColorsById = colors)
        val summaryReversedInput = DailySummaryEngine.compute(date, utc, listOf(rC, rB, rA), onModes, isLoading = false, spaceColorsById = colors)

        // Switching between Block and On produces identical gradient stops
        assertEquals(summaryOn.gradientStops, summaryBlock.gradientStops)
        // Input record order never changes blended stops
        assertEquals(summaryOn.gradientStops, summaryReversedInput.gradientStops)
        assertTrue(summaryOn.gradientStops.size > 10)

        // Quiet midnight/evening stretch (when sC is OFF at 16:30) fades to dark background
        val eveningStops = summaryOn.gradientStops.filter { it.fraction in 0.68f..0.72f }
        assertTrue(eveningStops.all { it.color == DuospectColors.Background })

        // Turning sC ON illuminates 16:00..17:00 with neutral tint instead of dark background
        val withGammaOn = DailySummaryEngine.compute(
            date,
            utc,
            listOf(rA, rB, rC),
            onModes + ("sC" to SpaceDisplayMode.ON),
            isLoading = false,
            spaceColorsById = colors
        )
        val litEveningStop = withGammaOn.gradientStops.first { it.fraction in 0.68f..0.71f }
        assertTrue(litEveningStop.color != DuospectColors.Background)
    }

    @Test
    fun `ribbon activity contour tapers cleanly at quiet ends, differentiates short vs dense swells, and blends contours across days`() {
        val date = LocalDate.of(2026, 12, 7)
        val utc = ZoneId.of("UTC")
        val colors = mapOf(
            "s1" to SpaceColorPalette(primaryHex = "#10B981", prospectHex = "#2DD4BF", retrospectHex = "#14B8A6")
        )
        val modes = mapOf("s1" to SpaceDisplayMode.ON)

        // 1. Empty day -> zero activity everywhere
        val empty = DailySummaryEngine.compute(date, utc, emptyList(), modes, isLoading = false, spaceColorsById = colors)
        assertTrue(empty.gradientStops.all { it.activity == 0f && it.color == DuospectColors.Background })

        // 2. Single short 20m entry -> small ripple peak, smaller than multi-hour cluster, tapering to 0 on both sides
        val shortRec = record("short", "s1", "Focus", EntryMode.RETROSPECT, "2026-12-07T12:10:00Z", "2026-12-07T12:30:00Z")
        val shortSummary = DailySummaryEngine.compute(date, utc, listOf(shortRec), modes, isLoading = false, spaceColorsById = colors)
        val shortPeak = DailySummaryEngine.evaluateGradientActivityAt(shortSummary.gradientStops, 12.33f / 24f)
        assertTrue("Short entry ripple should be visible ($shortPeak)", shortPeak in 0.15f..0.52f)
        assertEquals(0f, shortSummary.gradientStops.first().activity, 0.001f)
        assertEquals(0f, shortSummary.gradientStops.last().activity, 0.001f)
        assertEquals(0f, DailySummaryEngine.evaluateGradientActivityAt(shortSummary.gradientStops, 0.2f), 0.001f)
        assertEquals(0f, DailySummaryEngine.evaluateGradientActivityAt(shortSummary.gradientStops, 0.8f), 0.001f)

        // 3. Two separated dense clusters -> higher swells with completely quiet 0-activity gap between them
        val c1 = record("c1", "s1", "Focus", EntryMode.RETROSPECT, "2026-12-07T07:00:00Z", "2026-12-07T10:30:00Z")
        val c2 = record("c2", "s1", "Focus", EntryMode.RETROSPECT, "2026-12-07T08:00:00Z", "2026-12-07T09:45:00Z")
        val c3 = record("c3", "s1", "Focus", EntryMode.PROSPECT, "2026-12-07T15:30:00Z", "2026-12-07T19:00:00Z")
        val twoClusterSummary = DailySummaryEngine.compute(date, utc, listOf(c1, c2, c3), modes, isLoading = false, spaceColorsById = colors)
        val morningPeak = DailySummaryEngine.evaluateGradientActivityAt(twoClusterSummary.gradientStops, 8.75f / 24f)
        val midGap = DailySummaryEngine.evaluateGradientActivityAt(twoClusterSummary.gradientStops, 13.0f / 24f)
        val afternoonPeak = DailySummaryEngine.evaluateGradientActivityAt(twoClusterSummary.gradientStops, 17.25f / 24f)
        assertTrue("Cluster swell ($morningPeak) should clearly rise above short ripple ($shortPeak)", morningPeak > shortPeak + 0.12f)
        assertTrue("Afternoon swell should be active ($afternoonPeak)", afternoonPeak > 0.40f)
        assertEquals("Quiet gap should narrow completely to zero", 0f, midGap, 0.001f)
        assertEquals(DuospectColors.Background, DailySummaryEngine.evaluateGradientColorAt(twoClusterSummary.gradientStops, 13.0f / 24f))

        // 4. Nearly full day -> still tapers smoothly at 00:00 & 24:00 (no vertical caps)
        val fullRec = record("full", "s1", "Focus", EntryMode.RETROSPECT, "2026-12-07T00:00:00Z", "2026-12-08T00:00:00Z")
        val fullSummary = DailySummaryEngine.compute(date, utc, listOf(fullRec), modes, isLoading = false, spaceColorsById = colors)
        assertEquals(0f, fullSummary.gradientStops.first().activity, 0.001f)
        assertEquals(0f, fullSummary.gradientStops.last().activity, 0.001f)
        assertTrue(DailySummaryEngine.evaluateGradientActivityAt(fullSummary.gradientStops, 0.5f) > 0.5f)

        // 5. Cross-day interpolation blends BOTH contour activity & color smoothly without muddy dark artifacts
        val blendedHalf = DailySummaryEngine.blendGradientStops(twoClusterSummary.gradientStops, shortSummary.gradientStops, 0.5f)
        val halfMorningAct = DailySummaryEngine.evaluateGradientActivityAt(blendedHalf, 8.75f / 24f)
        val halfShortAct = DailySummaryEngine.evaluateGradientActivityAt(blendedHalf, 12.33f / 24f)
        assertEquals(morningPeak * 0.5f, halfMorningAct, 0.03f)
        assertEquals(shortPeak * 0.5f, halfShortAct, 0.03f)
        val halfMorningColor = DailySummaryEngine.evaluateGradientColorAt(blendedHalf, 8.75f / 24f)
        val expectedMorningColor = DailySummaryEngine.evaluateGradientColorAt(twoClusterSummary.gradientStops, 8.75f / 24f)
        assertEquals(expectedMorningColor.green, halfMorningColor.green, 0.03f)
    }
}
