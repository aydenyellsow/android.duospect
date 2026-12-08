package com.example.domain

import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.SpaceEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.abs
import kotlin.random.Random

class TimelineEngineTest {

    private fun entry(
        id: String,
        spaceId: String = "space-1",
        spaceName: String = "Personal",
        mode: EntryMode = EntryMode.RETROSPECT,
        start: String,
        end: String,
        label: String? = id
    ) = SpaceEntry(
        entry = EntryItem(
            id = id,
            space_id = spaceId,
            action_id = "act-1",
            created_by = "user-1",
            mode = mode,
            label = label,
            value = 1.0,
            start_time = start,
            end_time = end
        ),
        spaceName = spaceName
    )

    @Test
    fun `deduplicates ids, preserves full timestamp precision across midnight, and orders chronologically`() {
        val overnight = entry(
            id = "e-overnight",
            spaceName = "Sleep",
            start = "2026-12-07T23:15:30Z",
            end = "2026-12-08T06:45:15Z"
        )
        val duplicate = overnight.copy()
        val instant = entry(
            id = "e-instant",
            start = "2026-12-07T16:45:00Z",
            end = "2026-12-07T16:45:00Z"
        )

        val records = TimelineEngine.toTimelineRecords(listOf(overnight, duplicate, instant))
        assertEquals(listOf("e-instant", "e-overnight"), records.map { it.spaceEntry.entry.id })
        assertTrue(records[0].isZeroDuration)
        assertEquals(records[0].startMs, records[0].endMs)
        assertEquals(Instant.parse("2026-12-07T23:15:30Z").toEpochMilli(), records[1].startMs)
        assertEquals(Instant.parse("2026-12-08T06:45:15Z").toEpochMilli(), records[1].endMs)
    }

    @Test
    fun `zoom bounds enforce 5_5h min, 11h max, 8h default, and pinch midpoint anchoring`() {
        val viewportHeightDp = 760f
        val minDpPerSec = TimelineCoordinateMath.minDpPerSecond(viewportHeightDp) // 11h
        val maxDpPerSec = TimelineCoordinateMath.maxDpPerSecond(viewportHeightDp) // 5.5h
        val defaultDpPerSec = TimelineCoordinateMath.defaultDpPerSecond(viewportHeightDp) // 8h

        assertEquals(11.0 * 3600.0, viewportHeightDp / minDpPerSec, 0.01)
        assertEquals(5.5 * 3600.0, viewportHeightDp / maxDpPerSec, 0.01)
        assertEquals(8.0 * 3600.0, viewportHeightDp / defaultDpPerSec, 0.01)

        val oldTopMs = Instant.parse("2026-12-07T15:00:00Z").toEpochMilli()
        val density = 3.0
        val oldPxPerMs = (defaultDpPerSec * density) / 1000.0
        val anchorY = 850f
        val anchoredTimeBefore = TimelineCoordinateMath.yToTimeMs(anchorY, oldTopMs, oldPxPerMs)

        // Zoom in toward 5.5h bound
        val zoomedInDp = (defaultDpPerSec * 1.4).coerceIn(minDpPerSec, maxDpPerSec)
        val zoomedInPxPerMs = (zoomedInDp * density) / 1000.0
        val topAfterIn = TimelineCoordinateMath.zoomAndPanTopTimeMs(
            oldTopTimeMs = oldTopMs,
            oldPxPerMs = oldPxPerMs,
            newPxPerMs = zoomedInPxPerMs,
            prevAnchorY = anchorY,
            currAnchorY = anchorY
        )
        assertTrue(abs(anchoredTimeBefore - TimelineCoordinateMath.yToTimeMs(anchorY, topAfterIn, zoomedInPxPerMs)) <= 5L)

        // Zoom out toward 11h bound
        val zoomedOutDp = (defaultDpPerSec * 0.65).coerceIn(minDpPerSec, maxDpPerSec)
        val zoomedOutPxPerMs = (zoomedOutDp * density) / 1000.0
        val topAfterOut = TimelineCoordinateMath.zoomAndPanTopTimeMs(
            oldTopTimeMs = oldTopMs,
            oldPxPerMs = oldPxPerMs,
            newPxPerMs = zoomedOutPxPerMs,
            prevAnchorY = anchorY,
            currAnchorY = anchorY
        )
        assertTrue(abs(anchoredTimeBefore - TimelineCoordinateMath.yToTimeMs(anchorY, topAfterOut, zoomedOutPxPerMs)) <= 5L)
    }

    @Test
    fun `six-entry fixture places Focus block stably, shares remaining width locally, allows direct hit on Save idea, and reclaims width on edit`() {
        val density = 2.625f // 420dpi
        val viewportHeightDp = 760f
        val laneAreaWidthPx = 357f * density // 411dp - 54dp ruler
        val minCardHeightPx = 20f * density
        val pxPerMs = (TimelineCoordinateMath.defaultDpPerSecond(viewportHeightDp) * density) / 1000.0

        val sixEntries = listOf(
            entry("focus", start = "2026-12-07T17:00:00Z", end = "2026-12-07T18:00:00Z", label = "Focus block"),
            entry("read", start = "2026-12-07T17:10:00Z", end = "2026-12-07T17:15:00Z", label = "Read notes"),
            entry("write", start = "2026-12-07T17:15:00Z", end = "2026-12-07T17:20:00Z", label = "Write draft"),
            entry("design", mode = EntryMode.PROSPECT, start = "2026-12-07T17:30:00Z", end = "2026-12-07T17:50:00Z", label = "Design review"),
            entry("call", start = "2026-12-07T17:30:00Z", end = "2026-12-07T17:35:00Z", label = "Quick call"),
            entry("save", mode = EntryMode.PROSPECT, start = "2026-12-07T17:32:00Z", end = "2026-12-07T17:33:00Z", label = "Save idea")
        )

        val records = TimelineEngine.toTimelineRecords(sixEntries)
        val layout = TimelineEngine.layoutVisualTimeline(
            sortedRecords = records,
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx
        )

        assertEquals(6, layout.entries.size)
        val byId = layout.entries.associateBy { it.record.spaceEntry.entry.id }

        // Focus block occupies stable left column [0.0, 0.25]
        val focus = byId.getValue("focus")
        assertEquals(0f, focus.leftFraction, 0.001f)
        assertEquals(0.25f, focus.rightFraction, 0.001f)

        // Read notes & Write draft share remaining 0.75 two ways -> [0.25, 0.625] & [0.625, 1.0]
        val read = byId.getValue("read")
        val write = byId.getValue("write")
        assertEquals(0.25f, read.leftFraction, 0.001f)
        assertEquals(0.625f, read.rightFraction, 0.001f)
        assertEquals(0.625f, write.leftFraction, 0.001f)
        assertEquals(1.0f, write.rightFraction, 0.001f)

        // Design review, Quick call, Save idea share remaining 0.75 three ways -> 0.25 each
        val design = byId.getValue("design")
        val call = byId.getValue("call")
        val save = byId.getValue("save")
        assertEquals(0.25f, design.leftFraction, 0.001f)
        assertEquals(0.50f, design.rightFraction, 0.001f)
        assertEquals(0.50f, call.leftFraction, 0.001f)
        assertEquals(0.75f, call.rightFraction, 0.001f)
        assertEquals(0.75f, save.leftFraction, 0.001f)
        assertEquals(1.0f, save.rightFraction, 0.001f)

        // Direct hit-test on Save idea's drawn center selects Save idea directly
        val topMs = Instant.parse("2026-12-07T16:00:00Z").toEpochMilli()
        val rulerW = 54f * density
        val saveRect = TimelineEngine.computeCardRect(
            placed = save,
            rulerWidthPx = rulerW,
            laneAreaWidthPx = laneAreaWidthPx,
            cardHorizontalGapPx = 2f * density,
            topTimeMs = topMs,
            pxPerMs = pxPerMs
        )
        val hit = TimelineEngine.hitTestVisualTimeline(
            layout = layout,
            tapX = (saveRect.left + saveRect.right) / 2f,
            tapY = (saveRect.top + saveRect.bottom) / 2f,
            rulerWidthPx = rulerW,
            laneAreaWidthPx = laneAreaWidthPx,
            cardHorizontalGapPx = 2f * density,
            topTimeMs = topMs,
            pxPerMs = pxPerMs,
            minTouchPx = 48f * density
        )
        assertTrue(hit is TimelineHitTarget.SingleEntry)
        assertEquals("save", (hit as TimelineHitTarget.SingleEntry).placed.record.spaceEntry.entry.id)

        // Move Save idea to 17:47-17:48 -> affected cards reclaim width (3 cols total instead of 4!)
        val edited = sixEntries.map {
            if (it.entry.id == "save") {
                it.copy(
                    entry = it.entry.copy(
                        start_time = "2026-12-07T17:47:00Z",
                        end_time = "2026-12-07T17:48:00Z"
                    )
                )
            } else it
        }
        val editedLayout = TimelineEngine.layoutVisualTimeline(
            sortedRecords = TimelineEngine.toTimelineRecords(edited),
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx
        ).entries.associateBy { it.record.spaceEntry.entry.id }

        assertEquals(1f / 3f, editedLayout.getValue("focus").rightFraction - editedLayout.getValue("focus").leftFraction, 0.01f)
        assertEquals(1f / 3f, editedLayout.getValue("design").rightFraction - editedLayout.getValue("design").leftFraction, 0.01f)
        assertEquals(1f / 3f, editedLayout.getValue("call").rightFraction - editedLayout.getValue("call").leftFraction, 0.01f)
        assertEquals(1f / 3f, editedLayout.getValue("save").rightFraction - editedLayout.getValue("save").leftFraction, 0.01f)
    }

    @Test
    fun `two-hour entry aligns strictly to 16_32 and 18_32 regardless of surrounding short entries`() {
        val density = 3.0f
        val pxPerMs = (TimelineCoordinateMath.defaultDpPerSecond(720f) * density) / 1000.0
        val minCardHeightPx = 20f * density
        val recordsList = mutableListOf<SpaceEntry>()

        recordsList.add(
            entry(
                id = "prospect-2h",
                mode = EntryMode.PROSPECT,
                start = "2026-12-07T16:32:00Z",
                end = "2026-12-07T18:32:00Z",
                label = "2h Architecture Prospect"
            )
        )
        val base = Instant.parse("2026-12-07T16:35:00Z")
        for (i in 0 until 60) {
            val s = base.plusSeconds(i * 45L)
            recordsList.add(entry("short-$i", start = s.toString(), end = s.plusSeconds(10L).toString()))
        }
        recordsList.add(entry("later", start = "2026-12-07T18:35:00Z", end = "2026-12-07T18:50:00Z"))

        val layout = TimelineEngine.layoutVisualTimeline(
            sortedRecords = TimelineEngine.toTimelineRecords(recordsList),
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx
        )
        val byId = layout.entries.associateBy { it.record.spaceEntry.entry.id }
        val prospect = byId.getValue("prospect-2h")
        val later = byId.getValue("later")

        val topMs = Instant.parse("2026-12-07T16:00:00Z").toEpochMilli()
        val expected1632Y = TimelineCoordinateMath.timeToY(Instant.parse("2026-12-07T16:32:00Z").toEpochMilli(), topMs, pxPerMs)
        val expected1832Y = TimelineCoordinateMath.timeToY(Instant.parse("2026-12-07T18:32:00Z").toEpochMilli(), topMs, pxPerMs)
        val expected1835Y = TimelineCoordinateMath.timeToY(Instant.parse("2026-12-07T18:35:00Z").toEpochMilli(), topMs, pxPerMs)

        assertEquals(expected1632Y, TimelineCoordinateMath.timeToY(prospect.drawnStartMs, topMs, pxPerMs), 0.001f)
        assertEquals(expected1832Y, TimelineCoordinateMath.timeToY(prospect.drawnEndMs, topMs, pxPerMs), 0.001f)
        // Run of short entries never pushes later entries downward
        assertEquals(expected1835Y, TimelineCoordinateMath.timeToY(later.drawnStartMs, topMs, pxPerMs), 0.001f)
    }

    @Test
    fun `dense cluster renders all entries individually without group cards and crowded minute only affects colliding cards`() {
        val density = 2.625f
        val pxPerMs = (TimelineCoordinateMath.defaultDpPerSecond(700f) * density) / 1000.0
        val minCardHeightPx = 20f * density
        val laneAreaW = 306f * density // Narrow 360dp phone minus 54dp ruler
        val rulerW = 54f * density
        val cardGapPx = 2f * density
        val minTouchPx = 48f * density

        val crowded = mutableListOf<SpaceEntry>()
        crowded.add(entry("long-2h", mode = EntryMode.PROSPECT, start = "2026-12-07T16:32:00Z", end = "2026-12-07T18:32:00Z"))
        // Non-colliding short entry earlier in the Prospect (isolated from 17:00 row)
        crowded.add(entry("quiet-1633", start = "2026-12-07T16:33:00Z", end = "2026-12-07T16:33:05Z"))
        // Crowded minute at 17:00: 6 zero-duration + 6 5s parallel entries (13 concurrent total!)
        for (i in 1..6) {
            crowded.add(entry("z-$i", start = "2026-12-07T17:00:00Z", end = "2026-12-07T17:00:00Z"))
        }
        for (i in 1..6) {
            crowded.add(entry("s-$i", start = "2026-12-07T17:00:00Z", end = "2026-12-07T17:00:05Z"))
        }

        val layout = TimelineEngine.layoutVisualTimeline(
            sortedRecords = TimelineEngine.toTimelineRecords(crowded),
            pxPerMs = pxPerMs,
            minCardHeightPx = minCardHeightPx
        )

        // All 14 entries are drawn individually (no group card collapsing)
        assertEquals(14, layout.entries.size)
        val byId = layout.entries.associateBy { it.record.spaceEntry.entry.id }
        val longProspect = byId.getValue("long-2h")
        val quietEntry = byId.getValue("quiet-1633")

        // Long Prospect stays in stable column 0 across [16:32, 18:32]
        assertEquals(0f, longProspect.leftFraction, 0.001f)
        assertEquals(1f / 13f, longProspect.rightFraction, 0.001f)

        // Crowded minute at 17:00 does NOT squeeze non-colliding quiet-1633 at 16:33!
        assertEquals(longProspect.rightFraction, quietEntry.leftFraction, 0.001f)
        assertEquals(1.0f, quietEntry.rightFraction, 0.001f)

        // Tapping directly inside s-3's visible bounds opens s-3 directly, even though s-2 and s-4 expanded
        // 48dp touch targets overlap s-3's center!
        val topMs = Instant.parse("2026-12-07T16:00:00Z").toEpochMilli()
        val s3Rect = TimelineEngine.computeCardRect(byId.getValue("s-3"), rulerW, laneAreaW, cardGapPx, topMs, pxPerMs)
        val directHit = TimelineEngine.hitTestVisualTimeline(
            layout = layout,
            tapX = (s3Rect.left + s3Rect.right) / 2f,
            tapY = (s3Rect.top + s3Rect.bottom) / 2f,
            rulerWidthPx = rulerW,
            laneAreaWidthPx = laneAreaW,
            cardHorizontalGapPx = cardGapPx,
            topTimeMs = topMs,
            pxPerMs = pxPerMs,
            minTouchPx = minTouchPx
        )
        assertTrue(directHit is TimelineHitTarget.SingleEntry)
        assertEquals("s-3", (directHit as TimelineHitTarget.SingleEntry).placed.record.spaceEntry.entry.id)

        // Tapping in the gap between s-3 and s-4 (outside every visible card) opens AmbiguousCandidates
        // containing only those nearby plausible targets (neither quiet-1633 nor far columns).
        val s4Rect = TimelineEngine.computeCardRect(byId.getValue("s-4"), rulerW, laneAreaW, cardGapPx, topMs, pxPerMs)
        val gapX = (s3Rect.right + s4Rect.left) / 2f
        val gapY = (s3Rect.top + s3Rect.bottom) / 2f
        val gapHit = TimelineEngine.hitTestVisualTimeline(
            layout = layout,
            tapX = gapX,
            tapY = gapY,
            rulerWidthPx = rulerW,
            laneAreaWidthPx = laneAreaW,
            cardHorizontalGapPx = cardGapPx,
            topTimeMs = topMs,
            pxPerMs = pxPerMs,
            minTouchPx = minTouchPx
        )
        assertTrue(gapHit is TimelineHitTarget.AmbiguousCandidates)
        val candidateIds = (gapHit as TimelineHitTarget.AmbiguousCandidates).candidates.map { it.record.spaceEntry.entry.id }.toSet()
        assertTrue("s-3" in candidateIds && "s-4" in candidateIds)
        assertTrue("quiet-1633" !in candidateIds)
        assertTrue("long-2h" !in candidateIds)

        // Tapping slightly below isolated quiet-1633 (within its 48dp touch zone) opens quiet-1633 directly
        val quietRect = TimelineEngine.computeCardRect(quietEntry, rulerW, laneAreaW, cardGapPx, topMs, pxPerMs)
        val expandedSoloHit = TimelineEngine.hitTestVisualTimeline(
            layout = layout,
            tapX = (quietRect.left + quietRect.right) / 2f,
            tapY = quietRect.bottom + 4f * density,
            rulerWidthPx = rulerW,
            laneAreaWidthPx = laneAreaW,
            cardHorizontalGapPx = cardGapPx,
            topTimeMs = topMs,
            pxPerMs = pxPerMs,
            minTouchPx = minTouchPx
        )
        assertTrue(expandedSoloHit is TimelineHitTarget.SingleEntry)
        assertEquals("quiet-1633", (expandedSoloHit as TimelineHitTarget.SingleEntry).placed.record.spaceEntry.entry.id)
    }

    @Test
    fun `randomized collision invariant holds across 200 arbitrary schedules`() {
        val rng = Random(42)
        val density = 3.0f
        val pxPerMs = (TimelineCoordinateMath.defaultDpPerSecond(760f) * density) / 1000.0
        val minCardHeightPx = 20f * density
        val baseMs = Instant.parse("2026-12-07T12:00:00Z").toEpochMilli()

        repeat(200) { seedIdx ->
            val items = (0 until 25).map { idx ->
                val offsetSec = rng.nextInt(0, 3600)
                val durSec = when (rng.nextInt(4)) {
                    0 -> 0
                    1 -> rng.nextInt(5, 120)
                    else -> rng.nextInt(300, 3600)
                }
                val s = Instant.ofEpochMilli(baseMs + offsetSec * 1000L)
                val e = s.plusSeconds(durSec.toLong())
                entry("r-$seedIdx-$idx", start = s.toString(), end = e.toString())
            }
            val layout = TimelineEngine.layoutVisualTimeline(
                sortedRecords = TimelineEngine.toTimelineRecords(items),
                pxPerMs = pxPerMs,
                minCardHeightPx = minCardHeightPx
            )
            val boxes = layout.entries.map {
                listOf(it.leftFraction, it.rightFraction, it.drawnStartMs.toFloat(), it.drawnEndMs.toFloat())
            }
            for (b in boxes) {
                assertTrue(b[0] >= -0.0001f && b[1] <= 1.0001f && b[1] > b[0])
            }
            for (i in boxes.indices) {
                for (j in i + 1 until boxes.size) {
                    val a = boxes[i]
                    val b = boxes[j]
                    val timeOverlap = a[2] < b[3] && b[2] < a[3]
                    val horizOverlap = a[0] < b[1] - 0.0001f && b[0] < a[1] - 0.0001f
                    assertTrue("Overlap in schedule $seedIdx", !(timeOverlap && horizOverlap))
                }
            }
        }
    }

    @Test
    fun `cross-midnight range query includes overnight entry across day boundary`() {
        val overnight = entry("ov", start = "2026-12-07T23:30:00Z", end = "2026-12-08T01:30:00Z")
        val records = TimelineEngine.toTimelineRecords(listOf(overnight))
        val dec8WindowStart = Instant.parse("2026-12-08T00:00:00Z").toEpochMilli()
        val dec8WindowEnd = Instant.parse("2026-12-08T08:00:00Z").toEpochMilli()
        val matched = TimelineEngine.queryRecordsInRange(records, dec8WindowStart, dec8WindowEnd)
        assertEquals(1, matched.size)
        assertEquals("ov", matched.first().spaceEntry.entry.id)
    }
}
