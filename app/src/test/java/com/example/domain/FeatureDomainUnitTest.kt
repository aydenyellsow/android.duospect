package com.example.domain

import androidx.compose.ui.graphics.Color
import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.SpaceEntry
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class FeatureDomainUnitTest {

    @Test
    fun `search ranks exact and prefix label or action matches ahead of note-only matches`() {
        val entries = listOf(
            rec("e-note", label = "Daily check", action = "Review", space = "Work", notes = "Had a deep focus sprint session", startIso = "2026-12-07T08:00:00Z"),
            rec("e-space", label = "Morning routine", action = "Journal", space = "Focus Hub", notes = null, startIso = "2026-12-07T09:00:00Z"),
            rec("e-sub-label", label = "Afternoon focus block", action = "Work", space = "Personal", notes = null, startIso = "2026-12-07T09:30:00Z"),
            rec("e-prefix-action", label = "Build feature", action = "Focus Timer", space = "Personal", notes = null, startIso = "2026-12-07T07:00:00Z"),
            rec("e-prefix-label", label = "Focused reading", action = "Read", space = "Personal", notes = null, startIso = "2026-12-07T10:00:00Z"),
            rec("e-exact-action", label = "Code review", action = "Focus", space = "Personal", notes = null, startIso = "2026-12-07T06:00:00Z"),
            rec("e-exact-label", label = "Focus", action = "Deep Work", space = "Personal", notes = null, startIso = "2026-12-07T05:00:00Z"),
            // Duplicate ID should deduplicate cleanly
            rec("e-exact-label", label = "Focus", action = "Deep Work", space = "Personal", notes = null, startIso = "2026-12-07T05:00:00Z")
        )

        val (rangeStart, rangeEnd) = EntrySearchEngine.rangeBoundsMs(
            LocalDate.of(2026, 12, 7),
            LocalDate.of(2026, 12, 7),
            ZoneOffset.UTC
        )
        val results = EntrySearchEngine.search(
            records = entries,
            rawQuery = "FOCUS",
            rangeStartMs = rangeStart,
            rangeEndMs = rangeEnd
        )

        assertEquals(
            listOf(
                "e-exact-label",
                "e-exact-action",
                "e-prefix-label",
                "e-prefix-action",
                "e-sub-label",
                "e-space",
                "e-note"
            ),
            results.map { it.record.spaceEntry.entry.id }
        )
        assertNotNull(results.last().noteSnippet)
        assertTrue(results.last().noteSnippet!!.contains("focus", ignoreCase = true))
    }

    @Test
    fun `defaultCenteredRange returns 7 days centered on viewed date`() {
        val (start, end) = EntrySearchEngine.defaultCenteredRange(LocalDate.of(2026, 12, 7))
        assertEquals(LocalDate.of(2026, 12, 4), start)
        assertEquals(LocalDate.of(2026, 12, 10), end)
        assertEquals(7L, EntrySearchEngine.inclusiveDaysCount(start, end))
    }

    @Test
    fun `blendGradientStops handles stop lists of differing lengths smoothly`() {
        val stopsA = listOf(
            DailyGradientStop(0f, Color.Red),
            DailyGradientStop(1f, Color.Red)
        )
        val stopsB = listOf(
            DailyGradientStop(0f, Color.Blue),
            DailyGradientStop(0.25f, Color.Green),
            DailyGradientStop(0.75f, Color.Yellow),
            DailyGradientStop(1f, Color.Blue)
        )

        val mid = DailySummaryEngine.blendGradientStops(stopsA, stopsB, 0.5f)
        assertTrue(mid.size >= 4)
        assertEquals(0f, mid.first().fraction, 0.0001f)
        assertEquals(1f, mid.last().fraction, 0.0001f)

        val colorAtQuarter = DailySummaryEngine.evaluateGradientColorAt(mid, 0.25f)
        val expectedHalf = androidx.compose.ui.graphics.lerp(Color.Red, Color.Green, 0.5f)
        assertEquals(expectedHalf.red, colorAtQuarter.red, 0.02f)
        assertEquals(expectedHalf.green, colorAtQuarter.green, 0.02f)
        assertEquals(expectedHalf.blue, colorAtQuarter.blue, 0.02f)
    }

    @Test
    fun `buildUpdatePayload omits timestamps when unchanged and keeps zero-duration valid`() {
        val existing = EntryItem(
            id = "e1",
            space_id = "s1",
            action_id = "a1",
            created_by = "u1",
            mode = EntryMode.RETROSPECT,
            label = "Old",
            value = 1.0,
            start_time = "2026-12-07T09:15:42.450Z",
            end_time = "2026-12-07T09:15:47.450Z",
            entry_md = null,
            metadata = buildJsonObject {}
        )
        val unchangedStart = Instant.parse(existing.start_time)
        val unchangedEnd = Instant.parse(existing.end_time)

        val validated = EntryValidator.validateCreateOrEdit(
            spaceId = "s1",
            actionId = "a1",
            mode = EntryMode.RETROSPECT,
            labelText = "Renamed",
            valueText = "1",
            startTime = unchangedStart,
            endTime = unchangedEnd,
            entryMdText = "",
            metadataText = ""
        )
        assertTrue(validated is ValidationResult.Valid)
        val payload = EntryValidator.buildUpdatePayload(
            existing = existing,
            input = (validated as ValidationResult.Valid).value
        )
        assertEquals("Renamed", payload["label"]?.toString()?.trim('"'))
        assertFalse(payload.containsKey("start_time"))
        assertFalse(payload.containsKey("end_time"))

        // Zero-duration stays valid
        val zeroDur = EntryValidator.validateCreateOrEdit(
            spaceId = "s1",
            actionId = "a1",
            mode = EntryMode.RETROSPECT,
            labelText = "Marker",
            valueText = "1",
            startTime = unchangedStart,
            endTime = unchangedStart,
            entryMdText = "",
            metadataText = ""
        )
        assertTrue(zeroDur is ValidationResult.Valid)

        // End < Start produces time error
        val invalidOrder = EntryValidator.validateCreateOrEdit(
            spaceId = "s1",
            actionId = "a1",
            mode = EntryMode.RETROSPECT,
            labelText = "Invalid",
            valueText = "1",
            startTime = unchangedEnd,
            endTime = unchangedStart,
            entryMdText = "",
            metadataText = ""
        )
        assertTrue(invalidOrder is ValidationResult.Invalid)
        assertTrue((invalidOrder as ValidationResult.Invalid).errors.containsKey("time"))
    }

    private fun rec(
        id: String,
        label: String?,
        action: String?,
        space: String,
        notes: String?,
        startIso: String
    ): TimelineRecord {
        val s = Instant.parse(startIso)
        val e = s.plusSeconds(1800)
        return TimelineRecord(
            spaceEntry = SpaceEntry(
                spaceName = space,
                entry = EntryItem(
                    id = id,
                    space_id = "s-$space",
                    action_id = "a-$id",
                    created_by = "u1",
                    mode = EntryMode.RETROSPECT,
                    label = label,
                    value = 1.0,
                    start_time = startIso,
                    end_time = e.toString(),
                    entry_md = notes,
                    action_name = action
                )
            ),
            startInstant = s,
            endInstant = e,
            startMs = s.toEpochMilli(),
            endMs = e.toEpochMilli(),
            isZeroDuration = false
        )
    }
}
