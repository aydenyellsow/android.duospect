package com.example.domain.tracker

import com.example.data.model.ActionItem
import com.example.data.model.EntryMode
import com.example.data.tracker.ActivitySignalSource
import com.example.data.tracker.InMemoryActivityTrackerStore
import com.example.data.tracker.InMemoryIslandStateStore
import com.example.data.tracker.IslandSystemAccessChecker
import com.example.data.tracker.NoOpActivitySignalSource
import com.example.data.tracker.SignalBatch
import com.example.domain.EntryValidator
import com.example.domain.ValidationResult
import com.example.tracker.ActivityTrackerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ActivityRetrospectConverterAndEngineTest {

    private val firefox = ForegroundApp("org.mozilla.firefox", "Firefox")
    private val youtube = ForegroundApp("com.google.android.youtube", "YouTube")

    @Test
    fun `time unit detection and duration formatting cover seconds, minutes, hours, and non-time actions`() {
        val secAction = ActionItem("a-s", "s1", "Track s", unit = "s")
        val minAction = ActionItem("a-m", "s1", "Track min", unit = "minutes")
        val hrAction = ActionItem("a-h", "s1", "Track hr", unit = "Hours")
        val countAction = ActionItem("a-c", "s1", "Pomodoros", unit = "count")
        val nullAction = ActionItem("a-n", "s1", "Unmeasured", unit = null)

        assertTrue(ActivityRetrospectConverter.isTimeBasedAction(secAction))
        assertTrue(ActivityRetrospectConverter.isTimeBasedAction(minAction))
        assertTrue(ActivityRetrospectConverter.isTimeBasedAction(hrAction))
        assertFalse(ActivityRetrospectConverter.isTimeBasedAction(countAction))
        assertFalse(ActivityRetrospectConverter.isTimeBasedAction(nullAction))

        // 90 seconds = 90s / 1.5 min / 0.025 hr
        assertEquals("90", ActivityRetrospectConverter.formatValueForTimeUnit(90_000L, TimeActionUnit.SECONDS))
        assertEquals("1.5", ActivityRetrospectConverter.formatValueForTimeUnit(90_000L, TimeActionUnit.MINUTES))
        assertEquals("0.025", ActivityRetrospectConverter.formatValueForTimeUnit(90_000L, TimeActionUnit.HOURS))

        // Sub-minute precision preserves up to 4 decimals cleanly
        assertEquals("0.25", ActivityRetrospectConverter.formatValueForTimeUnit(15_000L, TimeActionUnit.MINUTES))
        assertEquals("0.0167", ActivityRetrospectConverter.formatValueForTimeUnit(1_000L, TimeActionUnit.MINUTES))
    }

    @Test
    fun `multi-segment example produces aggregated review totals and exact per-segment Retrospect payloads without internal tracker IDs`() {
        val engine = ActivityTrackerEngine()
        val t0900 = Instant.parse("2026-12-09T09:00:00Z").toEpochMilli()
        val t0902 = Instant.parse("2026-12-09T09:02:00Z").toEpochMilli()
        val t0903 = Instant.parse("2026-12-09T09:03:00Z").toEpochMilli()
        val t0904 = Instant.parse("2026-12-09T09:04:00Z").toEpochMilli()

        var mono = 1_000L
        engine.startTracking(ActivityObservation(t0900, mono, firefox))
        var t = t0900
        while (t + 1_000L < t0902) {
            t += 1_000L
            mono += 1_000L
            engine.observe(ActivityObservation(t, mono, firefox))
        }
        mono += 1_000L
        engine.observe(ActivityObservation(t0902, mono, youtube))

        t = t0902
        while (t + 1_000L < t0903) {
            t += 1_000L
            mono += 1_000L
            engine.observe(ActivityObservation(t, mono, youtube))
        }
        mono += 1_000L
        engine.observe(ActivityObservation(t0903, mono, firefox))

        t = t0903
        while (t + 1_000L < t0904) {
            t += 1_000L
            mono += 1_000L
            engine.observe(ActivityObservation(t, mono, firefox))
        }
        mono += 1_000L
        val review = engine.finishSession(wallMs = t0904, monoMs = mono)

        // Review shows one row per app with total active time (Firefox 3 min, YouTube 1 min)
        assertEquals(2, review.appTotals.size)
        assertEquals(180_000L, review.appTotals.first { it.appId == firefox.appId }.durationMs)
        assertEquals(60_000L, review.appTotals.first { it.appId == youtube.appId }.durationMs)

        // Pending run preserves all 3 distinct segments cleanly
        assertEquals(1, engine.currentState.pendingReviews.size)
        val pending = engine.currentState.pendingReviews.single()
        assertEquals(3, pending.segments.size)

        val minAction = ActionItem(id = "act-min", space_id = "sp-1", name = "Screen Time", unit = "minutes")
        val payloads = pending.segments.map { seg ->
            val validated = ActivityRetrospectConverter.buildValidatedRetrospectInput("sp-1", minAction, seg)
            assertTrue(validated is ValidationResult.Valid)
            val input = (validated as ValidationResult.Valid).value
            assertEquals(EntryMode.RETROSPECT, input.mode)
            assertEquals("sp-1", input.spaceId)
            assertEquals("act-min", input.actionId)
            assertTrue(input.metadata.isEmpty())
            assertNull(input.entryMd)
            input to EntryValidator.buildCreatePayload(input)
        }

        assertEquals("Firefox", payloads[0].first.label)
        assertEquals(2.0, payloads[0].first.value, 0.0001)
        assertEquals("2026-12-09T09:00:00Z", payloads[0].first.startTime.toString())
        assertEquals("2026-12-09T09:02:00Z", payloads[0].first.endTime.toString())

        assertEquals("YouTube", payloads[1].first.label)
        assertEquals(1.0, payloads[1].first.value, 0.0001)
        assertEquals("2026-12-09T09:02:00Z", payloads[1].first.startTime.toString())
        assertEquals("2026-12-09T09:03:00Z", payloads[1].first.endTime.toString())

        assertEquals("Firefox", payloads[2].first.label)
        assertEquals(1.0, payloads[2].first.value, 0.0001)
        assertEquals("2026-12-09T09:03:00Z", payloads[2].first.startTime.toString())
        assertEquals("2026-12-09T09:04:00Z", payloads[2].first.endTime.toString())

        // Verify JSON payloads never leak package/tracker internal identifiers
        payloads.forEach { (_, json) ->
            val raw = json.toString()
            assertFalse(raw.contains("org.mozilla.firefox"))
            assertFalse(raw.contains("com.google.android.youtube"))
            assertFalse(raw.contains("runId"))
            assertFalse(raw.contains("segmentId"))
            assertFalse(raw.contains("appId"))
            assertFalse(raw.contains("\"source\""))
        }
    }

    @Test
    fun `pending runs survive dismiss, reopen, new runs, and empty runs without dropping unsaved intervals`() {
        val store = InMemoryActivityTrackerStore()
        var wall = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli()
        var mono = 1_000L
        var activeApp: ForegroundApp? = firefox

        val controller = ActivityTrackerController(
            store = store,
            signalSource = object : ActivitySignalSource {
                override fun hasUsageAccess(): Boolean = true
                override fun observeCurrent(
                    sinceWallMs: Long?,
                    nowWallMs: Long,
                    nowMonoMs: Long,
                    lastKnownWallMs: Long?,
                    lastKnownMonoMs: Long?,
                    appInForeground: Boolean
                ) = SignalBatch(
                    hasUsageAccess = true,
                    observations = listOf(ActivityObservation(nowWallMs, nowMonoMs, activeApp)),
                    latestEventWallMs = nowWallMs
                )
            },
            islandStore = InMemoryIslandStateStore(),
            systemAccessChecker = object : IslandSystemAccessChecker {
                override fun canDrawOverlays() = true
                override fun isScreenInteractiveAndUnlocked() = true
            },
            wallClockMs = { wall },
            monoClockMs = { mono }
        )

        // Run 1: 45s Firefox (sampled every 1s)
        assertTrue(controller.startTracking())
        repeat(45) {
            wall += 1_000L
            mono += 1_000L
            controller.sampleNow()
        }
        controller.finishSession()
        val run1 = controller.snapshot.value.pendingReviews.single()
        assertEquals(45_000L, run1.totalDurationMs)

        // Reopen / recreate controller from store -> pending run 1 is still preserved
        val reopened = ActivityTrackerController(
            store = store,
            signalSource = NoOpActivitySignalSource(),
            islandStore = InMemoryIslandStateStore(),
            wallClockMs = { wall },
            monoClockMs = { mono }
        )
        assertEquals(1, reopened.snapshot.value.pendingReviews.size)
        assertEquals(run1.runId, reopened.snapshot.value.pendingReviews.single().runId)

        // Start Run 2 BEFORE saving Run 1 -> both runs stay preserved
        activeApp = youtube
        wall += 2_000L
        mono += 2_000L
        assertTrue(controller.startTracking())
        repeat(30) {
            wall += 1_000L
            mono += 1_000L
            controller.sampleNow()
        }
        controller.finishSession()
        assertEquals(2, controller.snapshot.value.pendingReviews.size)

        // Start and finish an empty Run 3 -> Run 1 & Run 2 remain pending, empty notice flag turns true
        activeApp = null
        wall += 2_000L
        mono += 2_000L
        assertTrue(controller.startTracking())
        wall += 1_000L
        mono += 1_000L
        val emptyReview = controller.finishSession()
        assertEquals(0L, emptyReview.totalDurationMs)
        assertTrue(controller.snapshot.value.latestReviewIsEmptySession)
        assertEquals(2, controller.snapshot.value.pendingReviews.size)
    }

    @Test
    fun `legacy review migrates intervals only when reliably attributable and reports unavailable otherwise`() {
        val t1Start = Instant.parse("2026-12-09T08:00:00Z").toEpochMilli()
        val t1End = Instant.parse("2026-12-09T08:02:00Z").toEpochMilli()
        val t2Start = Instant.parse("2026-12-09T08:02:00Z").toEpochMilli()
        val t2End = Instant.parse("2026-12-09T08:03:00Z").toEpochMilli()

        val seg1 = ActivitySegment.fromEpochMillis(
            appId = firefox.appId,
            appName = firefox.appName,
            startMs = t1Start,
            endMs = t1End
        )
        val seg2 = ActivitySegment.fromEpochMillis(
            appId = youtube.appId,
            appName = youtube.appName,
            startMs = t2Start,
            endMs = t2End
        )
        val legacyReview = SessionReview(
            appTotals = listOf(
                AppUsageTotal(firefox.appId, firefox.appName, 120_000L),
                AppUsageTotal(youtube.appId, youtube.appName, 60_000L)
            ),
            totalDurationMs = 180_000L,
            finishedAtUtc = Instant.ofEpochMilli(t2End).toString()
        )

        // Case A: Exact suffix in historySegments -> cleanly attributable
        val attributableEngine = ActivityTrackerEngine(
            PersistedTrackerState(
                version = 1,
                lastCompletedRunReview = legacyReview,
                historySegments = listOf(seg1, seg2)
            )
        )
        val migratedExact = attributableEngine.currentState.pendingReviews.single()
        assertTrue(migratedExact.isLegacyUnscoped)
        assertNull(migratedExact.legacyRecoveryUnavailableReason)
        assertEquals(listOf(seg1, seg2), migratedExact.segments)

        // Case B: History missing/truncated -> do NOT fabricate timestamps; mark unavailable cleanly
        val unattributableEngine = ActivityTrackerEngine(
            PersistedTrackerState(
                version = 1,
                lastCompletedRunReview = legacyReview,
                historySegments = listOf(seg2) // Missing seg1!
            )
        )
        val migratedPartial = unattributableEngine.currentState.pendingReviews.single()
        assertTrue(migratedPartial.isLegacyUnscoped)
        assertTrue(migratedPartial.segments.isEmpty())
        assertNotNull(migratedPartial.legacyRecoveryUnavailableReason)
    }
}
