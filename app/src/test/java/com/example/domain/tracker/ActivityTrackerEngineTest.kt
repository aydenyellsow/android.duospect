package com.example.domain.tracker

import android.app.usage.UsageEvents
import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import com.example.data.model.SpaceEntry
import com.example.data.tracker.ActivitySignalSource
import com.example.data.tracker.FileActivityTrackerStore
import com.example.data.tracker.InMemoryActivityTrackerStore
import com.example.data.tracker.RawUsageEvent
import com.example.data.tracker.SignalBatch
import com.example.data.tracker.TrackerLoadResult
import com.example.data.tracker.UsageEventsReducer
import com.example.domain.CurrentProspectResolver
import com.example.domain.SpaceDisplayMode
import com.example.domain.TimelineRecord
import com.example.tracker.ActivityTrackerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class ActivityTrackerEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val appA = ForegroundApp("com.example.alpha", "Alpha")
    private val appB = ForegroundApp("com.example.beta", "Beta")

    @Test
    fun `controlled A 8s B 5s A 4s Finish produces 3 segments, 2 sorted rows, and continues A live counter from 8s`() {
        val engine = ActivityTrackerEngine()
        val t0 = 1_765_267_200_000L // 2025-12-09T08:00:00Z
        var mono = 10_000L

        engine.startTracking(ActivityObservation(t0, mono, appA))
        for (s in 1..7) {
            engine.observe(ActivityObservation(t0 + s * 1_000L, mono + s * 1_000L, appA))
        }
        val at8 = t0 + 8_000L
        mono += 8_000L
        engine.observe(ActivityObservation(at8, mono, appB))

        // Live immediately after switch to B: A has 8s, B has 0s
        val snapBStart = engine.buildLiveSnapshot(at8, mono, hasUsageAccess = true)
        assertEquals(appB, snapBStart.currentApp)
        assertEquals(0L, snapBStart.currentAppTotalDurationMs)
        assertEquals(8_000L, snapBStart.currentRunTotals.first { it.appId == appA.appId }.durationMs)

        // Advance B for 5s
        for (s in 1..4) {
            engine.observe(ActivityObservation(at8 + s * 1_000L, mono + s * 1_000L, appB))
        }
        val at13 = at8 + 5_000L
        mono += 5_000L

        // Switch back to A -> A live counter continues from 8s!
        engine.observe(ActivityObservation(at13, mono, appA))
        val snapA2Start = engine.buildLiveSnapshot(at13, mono, hasUsageAccess = true)
        assertEquals(appA, snapA2Start.currentApp)
        assertEquals(8_000L, snapA2Start.currentAppTotalDurationMs)

        // 2s into second A visit -> live A counter is 10s
        val at15 = at13 + 2_000L
        engine.observe(ActivityObservation(at15, mono + 2_000L, appA))
        val snapA2Mid = engine.buildLiveSnapshot(at15, mono + 2_000L, hasUsageAccess = true)
        assertEquals(10_000L, snapA2Mid.currentAppTotalDurationMs)

        // Finish at +4s (total t0 + 17s)
        val at17 = at13 + 4_000L
        mono += 4_000L
        val review = engine.finishSession(wallMs = at17, monoMs = mono)

        assertEquals(3, engine.historySegments.size)
        assertTrue(engine.historySegments.all { it.source == "android" })
        assertEquals(8_000L, engine.historySegments[0].durationMs)
        assertEquals(5_000L, engine.historySegments[1].durationMs)
        assertEquals(4_000L, engine.historySegments[2].durationMs)

        assertEquals(2, review.appTotals.size)
        assertEquals(appA.appId, review.appTotals[0].appId)
        assertEquals(12_000L, review.appTotals[0].durationMs)
        assertEquals(appB.appId, review.appTotals[1].appId)
        assertEquals(5_000L, review.appTotals[1].durationMs)
        assertEquals(17_000L, review.totalDurationMs)

        // Calling finish again is idempotent (no duplicate segments)
        val secondFinish = engine.finishSession(wallMs = at17 + 2_000L, monoMs = mono + 2_000L)
        assertEquals(3, engine.historySegments.size)
        assertEquals(review, secondFinish)
    }

    @Test
    fun `lock, unlock, static reading, and idle rules behave deterministically`() {
        val engine = ActivityTrackerEngine()
        val t0 = 1_765_267_200_000L
        val m0 = 5_000L

        engine.startTracking(ActivityObservation(t0, m0, appA))

        // Reading a static page for 125s with no app switches must NOT trigger idle
        var t = t0
        var m = m0
        for (sec in 1..125) {
            t += 1_000L
            m += 1_000L
            engine.observe(ActivityObservation(t, m, appA, systemIdleMs = null))
        }
        val liveStatic = engine.buildLiveSnapshot(t, m, hasUsageAccess = true)
        assertEquals(125_000L, liveStatic.currentAppTotalDurationMs)
        assertEquals(0, engine.historySegments.size) // Still same open segment

        // Lock screen -> closes segment at lock timestamp, pauses tracking
        val tLock = t + 1_000L
        val mLock = m + 1_000L
        engine.observe(ActivityObservation(tLock, mLock, foregroundApp = null))
        assertEquals(1, engine.historySegments.size)
        assertEquals(126_000L, engine.historySegments[0].durationMs)
        val pausedSnap = engine.buildLiveSnapshot(tLock + 2_000L, mLock + 2_000L, hasUsageAccess = true)
        assertTrue(pausedSnap.isTracking)
        assertTrue(pausedSnap.isPaused)
        assertNull(pausedSnap.currentApp)

        // Unlock after 4s of gap -> starts fresh at unlock, missing locked interval discarded
        val tUnlock = tLock + 4_000L
        val mUnlock = mLock + 4_000L
        engine.observe(ActivityObservation(tUnlock, mUnlock, appA))

        // Trustworthy idle >= 60s observed later -> closes at wallNow - idleMs + 60_000
        val tSample = tUnlock + 2_000L
        val mSample = mUnlock + 2_000L
        engine.observe(ActivityObservation(tSample, mSample, appA))
        val tIdleSample = tUnlock + 70_000L //Wait: test continuous 1s sampling up to idle threshold
        var ti = tSample
        var mi = mSample
        while (ti + 1_000L < tIdleSample) {
            ti += 1_000L
            mi += 1_000L
            engine.observe(ActivityObservation(ti, mi, appA, systemIdleMs = null))
        }
        engine.observe(ActivityObservation(tIdleSample, mUnlock + 70_000L, appA, systemIdleMs = 65_000L))
        // Expected cutoff = tIdleSample - 65_000 + 60_000 = tIdleSample - 5_000 = tUnlock + 65_000
        assertEquals(2, engine.historySegments.size)
        assertEquals(65_000L, engine.historySegments[1].durationMs)
    }

    @Test
    fun `discontinuity rules handle wall jump, clock backwards, and observation gaps without inventing time`() {
        val engine = ActivityTrackerEngine()
        val t0 = 1_765_267_200_000L
        val m0 = 1_000L

        engine.startTracking(ActivityObservation(t0, m0, appA))
        engine.observe(ActivityObservation(t0 + 4_000L, m0 + 4_000L, appA))

        // 1. Gap > 5000ms -> closes at t0 + 4000, starts fresh at t0 + 15000 (duration 4s)
        engine.observe(ActivityObservation(t0 + 15_000L, m0 + 15_000L, appA))
        assertEquals(1, engine.historySegments.size)
        assertEquals(4_000L, engine.historySegments[0].durationMs)

        // 2. Wall vs mono delta differs by > 2000ms -> closes at t0 + 15000 (0s segment discarded), starts fresh
        engine.observe(ActivityObservation(t0 + 18_000L, m0 + 18_000L, appA))
        // Now wall jumps +10s while mono advances +1s
        engine.observe(ActivityObservation(t0 + 28_000L, m0 + 19_000L, appA))
        assertEquals(2, engine.historySegments.size)
        assertEquals(3_000L, engine.historySegments[1].durationMs)

        // 3. Wall moves backwards -> closes at last trusted (t0 + 28_000), discards 0ms open segment, starts fresh
        engine.observe(ActivityObservation(t0 + 30_000L, m0 + 21_000L, appA))
        engine.observe(ActivityObservation(t0 + 20_000L, m0 + 22_000L, appA))
        assertEquals(3, engine.historySegments.size)
        assertEquals(2_000L, engine.historySegments[2].durationMs)

        // 4. Finish after >5000ms gap closes at last trusted observation, not now
        val review = engine.finishSession(wallMs = t0 + 60_000L, monoMs = m0 + 62_000L)
        assertEquals(3, engine.historySegments.size) // 0ms segment discarded
        assertEquals(9_000L, review.totalDurationMs)
    }

    @Test
    fun `history caps at 1000 segments while current run totals remain exact and next run clears run totals`() {
        val engine = ActivityTrackerEngine()
        var t = 1_765_267_200_000L
        var m = 1_000L

        engine.startTracking(ActivityObservation(t, m, appA))
        for (i in 1..1_004) {
            t += 1_000L
            m += 1_000L
            val nextApp = if (i % 2 == 0) appA else appB
            engine.observe(ActivityObservation(t, m, nextApp))
        }
        t += 1_000L
        m += 1_000L
        val review = engine.finishSession(t, m)

        // History retains newest 1,000 completed segments
        assertEquals(PersistedTrackerState.MAX_HISTORY_SEGMENTS, engine.historySegments.size)
        // Current run total still holds all 1,005 seconds (independent of history cap!)
        assertEquals(1_005_000L, review.totalDurationMs)

        // Starting a second run clears current-run totals/review while keeping 1,000 history items
        t += 2_000L
        m += 2_000L
        engine.startTracking(ActivityObservation(t, m, appB))
        val secondSnap = engine.buildLiveSnapshot(t, m, hasUsageAccess = true)
        assertEquals(0L, secondSnap.currentAppTotalDurationMs)
        assertTrue(secondSnap.currentRunTotals.isEmpty())
        assertEquals(1_000, engine.historySegments.size)
    }

    @Test
    fun `controller handles process interruption, reboot, permission revocation, and unreadable file preservation`() {
        val dir = tempFolder.newFolder("tracker_store")
        val primary = File(dir, "activity_tracker_state.json")
        val corruptText = "{not valid json preserving legacy history"
        primary.writeText(corruptText)

        val store = FileActivityTrackerStore(dir)
        val loadRes = store.load()
        assertTrue(loadRes is TrackerLoadResult.UnreadablePreserved)

        var wall = 1_765_267_200_000L
        var mono = 50_000L
        var hasPerm = true
        var activeApp: ForegroundApp? = appA
        val fakeSignals = object : ActivitySignalSource {
            override fun hasUsageAccess(): Boolean = hasPerm
            override fun observeCurrent(
                sinceWallMs: Long?,
                nowWallMs: Long,
                nowMonoMs: Long,
                lastKnownWallMs: Long?,
                lastKnownMonoMs: Long?,
                appInForeground: Boolean
            ): SignalBatch {
                return SignalBatch(
                    hasUsageAccess = hasPerm,
                    observations = listOf(ActivityObservation(nowWallMs, nowMonoMs, if (hasPerm) activeApp else null)),
                    latestEventWallMs = nowWallMs
                )
            }
        }

        val controller = ActivityTrackerController(
            store = store,
            signalSource = fakeSignals,
            wallClockMs = { wall },
            monoClockMs = { mono }
        )
        assertNotNull(controller.snapshot.value.storageWarning)
        assertTrue(controller.startTracking())
        // Saving should NOT overwrite corrupt primary file on disk!
        assertEquals(corruptText, primary.readText())

        wall += 3_000L
        mono += 3_000L
        controller.sampleNow()
        assertEquals(3_000L, controller.snapshot.value.currentAppTotalDurationMs)

        // Revoke permission mid-run -> closes segment cleanly at 3s, pauses tracking
        hasPerm = false
        controller.refreshPermissionAndResumeServiceIfNeeded()
        val afterRevoke = controller.snapshot.value
        assertFalse(afterRevoke.hasUsageAccess)
        assertTrue(afterRevoke.isPaused)
        assertNull(afterRevoke.currentApp)

        // Reboot simulation: mono drops below lastTrustedMonoMs (53_000 -> 2_000)
        val memStore = InMemoryActivityTrackerStore(
            PersistedTrackerState(
                isTracking = true,
                openSegment = OpenActivitySegment(appA.appId, appA.appName, 1_000L, 50_000L),
                lastTrustedObservation = TrustedObservation(4_000L, 53_000L, appA.appId),
                currentRunTotals = mapOf(appA.appId to AppUsageTotal(appA.appId, appA.appName, 0L))
            )
        )
        hasPerm = true
        val recovered = ActivityTrackerController(
            store = memStore,
            signalSource = fakeSignals,
            wallClockMs = { 9_000L },
            monoClockMs = { 2_000L } // Reboot!
        )
        val rev = recovered.finishSession()
        // Only the 3s prior to reboot (1_000..4_000) is credited, zero invented time across reboot gap
        assertEquals(3_000L, rev.totalDurationMs)
        assertEquals(1, recovered.historySegmentsSnapshot().size)
    }

    @Test
    fun `usage events reducer continues open segment across same-package activities and resolves ambiguous events deterministically`() {
        val reducer = UsageEventsReducer { pkg ->
            when (pkg) {
                "com.browser" -> "Firefox"
                "com.notes" -> "Notes"
                else -> pkg
            }
        }
        val t0 = 1_000_000L
        val events = listOf(
            RawUsageEvent("com.browser", ".MainActivity", UsageEvents.Event.ACTIVITY_RESUMED, t0 + 100),
            RawUsageEvent("com.browser", ".SettingsActivity", UsageEvents.Event.ACTIVITY_RESUMED, t0 + 500),
            // Ambiguous simultaneous resumes on two packages at same timestamp -> deterministic winner
            RawUsageEvent("com.systemui", ".Shade", UsageEvents.Event.ACTIVITY_RESUMED, t0 + 600),
            RawUsageEvent("com.notes", ".Editor", UsageEvents.Event.ACTIVITY_RESUMED, t0 + 600)
        )
        // Confirm systemui is ineligible even when resumed
        val (obs, _) = reducer.processEvents(
            events = events,
            windowStartWallMs = t0,
            nowWallMs = t0 + 1_000,
            nowMonoMs = 2_000L,
            lastKnownWallMs = t0,
            lastKnownMonoMs = 1_000L,
            liveInteractive = true,
            liveUnlocked = true,
            ownPackageIfInForeground = null
        )
        // Same-package switch (.MainActivity -> .SettingsActivity) should emit browser cleanly, then switch to notes at t0+600
        assertEquals("com.browser", obs[0].foregroundApp?.appId)
        assertEquals(t0 + 100, obs[0].wallMs)
        assertEquals("com.notes", obs[1].foregroundApp?.appId)
        assertEquals(t0 + 600, obs[1].wallMs)
        assertEquals("com.notes", obs.last().foregroundApp?.appId)
    }

    @Test
    fun `current prospect resolver formats active due today and other day, filters hidden spaces, and handles empty`() {
        val nowMs = Instant.parse("2026-12-09T14:00:00Z").toEpochMilli()
        val zone = ZoneOffset.UTC
        fun rec(id: String, mode: EntryMode, label: String, startIso: String, endIso: String, spaceId: String = "s1"): TimelineRecord {
            val sInst = Instant.parse(startIso)
            val eInst = Instant.parse(endIso)
            val s = sInst.toEpochMilli()
            val e = eInst.toEpochMilli()
            return TimelineRecord(
                spaceEntry = SpaceEntry(
                    EntryItem(id, spaceId, "a1", "u1", mode, label, 1.0, startIso, endIso, action_name = "Work"),
                    spaceName = "Space"
                ),
                startInstant = sInst,
                endInstant = eInst,
                startMs = s,
                endMs = e,
                isZeroDuration = s == e
            )
        }

        val rHidden = rec("p0", EntryMode.PROSPECT, "Hidden Prospect", "2026-12-09T13:00:00Z", "2026-12-09T15:00:00Z", spaceId = "s-off")
        val rRetro = rec("r1", EntryMode.RETROSPECT, "Past Retro", "2026-12-09T13:00:00Z", "2026-12-09T16:00:00Z")
        val rLater = rec("p2", EntryMode.PROSPECT, "Multi-day plan", "2026-12-09T12:00:00Z", "2026-12-10T09:00:00Z")
        val rSoon = rec("p1", EntryMode.PROSPECT, "Design review", "2026-12-09T13:30:00Z", "2026-12-09T16:30:00Z")

        val modes = mapOf("s1" to SpaceDisplayMode.ON, "s-off" to SpaceDisplayMode.OFF)
        val soonSummary = CurrentProspectResolver.resolve(listOf(rHidden, rRetro, rLater, rSoon), modes, nowMs, zone)
        assertEquals("Design review · Due 16:30", soonSummary?.formattedLine)

        val otherDaySummary = CurrentProspectResolver.resolve(listOf(rLater), modes, nowMs, zone)
        assertEquals("Multi-day plan · Due Dec 10 09:00", otherDaySummary?.formattedLine)

        val emptySummary = CurrentProspectResolver.resolve(listOf(rHidden, rRetro), modes, nowMs, zone)
        assertNull(emptySummary)
    }
}
