package com.example.domain.tracker

import java.time.Instant
import java.util.UUID
import kotlin.math.abs

/**
 * Pure Kotlin state machine implementing the desktop foreground activity timing rules:
 * - Tracking starts off; starting clears current-run totals while retaining completed history.
 * - Tracks at most one foreground package at a time; same-package activity switches continue the segment.
 * - Package A -> Package B closes A at the switch timestamp and opens B there.
 * - Lock, screen-off, loss of eligible foreground app, or Finish closes the open segment.
 * - Zero-length or negative segments are discarded.
 * - Discontinuity rule: wall moving backwards, observation gap > 5,000 ms, monotonic reset,
 *   or |wallDelta - monoDelta| > 2,000 ms closes at the last trusted observation and starts fresh
 *   at the current observation if eligible, never counting the missing interval.
 * - Idle rule: trustworthy systemIdleMs >= 60,000 ms closes at wallNow - idleMs + 60,000
 *   unless a discontinuity already selected an earlier cutoff.
 * - Retains newest 1,000 completed segments while maintaining current-run totals independently.
 */
class ActivityTrackerEngine(
    initialState: PersistedTrackerState = PersistedTrackerState()
) {
    private var state: PersistedTrackerState = normalizeState(initialState)

    val currentState: PersistedTrackerState
        get() = state

    val historySegments: List<ActivitySegment>
        get() = state.historySegments

    fun replaceState(newState: PersistedTrackerState) {
        state = normalizeState(newState)
    }

    /**
     * Reconciles a persisted state after process interruption, permission revocation, or reboot.
     * Closes any stale open segment at the last trusted observation if a discontinuity occurred,
     * never duplicating segments or inventing elapsed time.
     */
    fun recoverAfterInterruption(
        nowWallMs: Long,
        nowMonoMs: Long,
        hasUsageAccess: Boolean
    ): RecoveryResult {
        if (!state.isTracking) {
            return RecoveryResult(changed = false, closedSegment = null)
        }
        val open = state.openSegment
        val prev = state.lastTrustedObservation
        if (open == null) {
            if (!hasUsageAccess && prev != null) {
                state = state.copy(lastTrustedObservation = TrustedObservation(nowWallMs, nowMonoMs, null))
                return RecoveryResult(changed = true, closedSegment = null)
            }
            return RecoveryResult(changed = false, closedSegment = null)
        }

        val isDiscontinuous = prev == null ||
            isDiscontinuity(prev, nowWallMs, nowMonoMs) ||
            !hasUsageAccess

        return if (isDiscontinuous) {
            val cutoffMs = prev?.wallMs ?: open.startWallMs
            val closed = closeOpenSegmentAt(cutoffMs)
            state = state.copy(
                openSegment = null,
                lastTrustedObservation = TrustedObservation(nowWallMs, nowMonoMs, null)
            )
            RecoveryResult(changed = true, closedSegment = closed)
        } else {
            RecoveryResult(changed = false, closedSegment = null)
        }
    }

    fun startTracking(initialObservation: ActivityObservation): PersistedTrackerState {
        val eligible = isEligibleForTracking(initialObservation)
        val newOpen = if (eligible) {
            val app = initialObservation.foregroundApp!!
            OpenActivitySegment(
                appId = app.appId,
                appName = app.appName,
                startWallMs = initialObservation.wallMs,
                startMonoMs = initialObservation.monoMs
            )
        } else {
            null
        }
        val nextRunId = UUID.randomUUID().toString()
        state = state.copy(
            isTracking = true,
            runStartedAtWallMs = initialObservation.wallMs,
            currentRunId = nextRunId,
            openSegment = newOpen,
            lastTrustedObservation = TrustedObservation(
                wallMs = initialObservation.wallMs,
                monoMs = initialObservation.monoMs,
                appId = newOpen?.appId
            ),
            currentRunTotals = emptyMap(),
            currentRunSegments = emptyList()
        )
        return state
    }

    fun observe(observation: ActivityObservation): ObserveResult {
        if (!state.isTracking) {
            return ObserveResult(state = state, closedSegment = null, discontinuityDetected = false)
        }

        val prev = state.lastTrustedObservation
        val open = state.openSegment
        val discontinuity = prev != null && isDiscontinuity(prev, observation.wallMs, observation.monoMs)

        if (discontinuity) {
            val closed = if (open != null && prev != null) {
                closeOpenSegmentAt(prev.wallMs)
            } else {
                null
            }
            val newOpen = if (isEligibleForTracking(observation)) {
                val app = observation.foregroundApp!!
                OpenActivitySegment(
                    appId = app.appId,
                    appName = app.appName,
                    startWallMs = observation.wallMs,
                    startMonoMs = observation.monoMs
                )
            } else {
                null
            }
            state = state.copy(
                openSegment = newOpen,
                lastTrustedObservation = TrustedObservation(
                    wallMs = observation.wallMs,
                    monoMs = observation.monoMs,
                    appId = newOpen?.appId
                )
            )
            return ObserveResult(
                state = state,
                closedSegment = closed,
                discontinuityDetected = true
            )
        }

        val idleMs = observation.systemIdleMs
        if (idleMs != null && idleMs >= IDLE_THRESHOLD_MS) {
            val idleCutoffWallMs = minOf(
                observation.wallMs,
                observation.wallMs - idleMs + IDLE_THRESHOLD_MS
            )
            val closed = if (open != null) {
                closeOpenSegmentAt(idleCutoffWallMs)
            } else {
                null
            }
            state = state.copy(
                openSegment = null,
                lastTrustedObservation = TrustedObservation(
                    wallMs = observation.wallMs,
                    monoMs = observation.monoMs,
                    appId = null
                )
            )
            return ObserveResult(
                state = state,
                closedSegment = closed,
                discontinuityDetected = false
            )
        }

        val nextApp = observation.foregroundApp
        var closed: ActivitySegment? = null
        val nextOpen: OpenActivitySegment? = when {
            nextApp == null -> {
                if (open != null) {
                    closed = closeOpenSegmentAt(observation.wallMs)
                }
                null
            }

            open == null -> {
                OpenActivitySegment(
                    appId = nextApp.appId,
                    appName = nextApp.appName,
                    startWallMs = observation.wallMs,
                    startMonoMs = observation.monoMs
                )
            }

            open.appId == nextApp.appId -> {
                if (nextApp.appName.isNotBlank() && nextApp.appName != open.appName && nextApp.appName != open.appId) {
                    open.copy(appName = nextApp.appName)
                } else {
                    open
                }
            }

            else -> {
                closed = closeOpenSegmentAt(observation.wallMs)
                OpenActivitySegment(
                    appId = nextApp.appId,
                    appName = nextApp.appName,
                    startWallMs = observation.wallMs,
                    startMonoMs = observation.monoMs
                )
            }
        }

        state = state.copy(
            openSegment = nextOpen,
            lastTrustedObservation = TrustedObservation(
                wallMs = observation.wallMs,
                monoMs = observation.monoMs,
                appId = nextOpen?.appId
            )
        )
        return ObserveResult(
            state = state,
            closedSegment = closed,
            discontinuityDetected = false
        )
    }

    /**
     * Finishes the current tracking session, closing any open segment at most once
     * (respecting discontinuity if a gap occurred right before Finish), and builds the review.
     */
    fun finishSession(wallMs: Long, monoMs: Long): SessionReview {
        if (!state.isTracking) {
            return state.lastCompletedRunReview ?: SessionReview(
                finishedAtUtc = Instant.ofEpochMilli(wallMs).toString(),
                totalDurationMs = 0L,
                appTotals = emptyList()
            )
        }

        val open = state.openSegment
        val prev = state.lastTrustedObservation
        if (open != null) {
            val cutoffMs = if (prev != null && isDiscontinuity(prev, wallMs, monoMs)) {
                prev.wallMs
            } else {
                wallMs
            }
            closeOpenSegmentAt(cutoffMs)
        }

        val sortedTotals = sortedTotals(state.currentRunTotals)
        val totalDuration = sortedTotals.sumOf { it.durationMs }
        val finishedUtc = Instant.ofEpochMilli(wallMs).toString()
        val review = SessionReview(
            finishedAtUtc = finishedUtc,
            totalDurationMs = totalDuration,
            appTotals = sortedTotals
        )

        val runSegments = state.currentRunSegments
        val updatedPendingReviews = if (runSegments.isNotEmpty() && totalDuration > 0L) {
            val startedWall = state.runStartedAtWallMs ?: runSegments.first().startWallMs
            val pendingRun = PendingRunReview(
                runId = state.currentRunId ?: UUID.randomUUID().toString(),
                startedAtUtc = Instant.ofEpochMilli(startedWall).toString(),
                finishedAtUtc = finishedUtc,
                totalDurationMs = totalDuration,
                appTotals = sortedTotals,
                segments = runSegments
            )
            (state.pendingReviews + pendingRun).takeLast(PersistedTrackerState.MAX_PENDING_REVIEWS)
        } else {
            state.pendingReviews
        }

        state = state.copy(
            isTracking = false,
            runStartedAtWallMs = null,
            currentRunId = null,
            openSegment = null,
            lastTrustedObservation = null,
            currentRunSegments = emptyList(),
            lastCompletedRunReview = review,
            pendingReviews = updatedPendingReviews,
            migratedLegacyReviewKey = legacyKeyFor(review)
        )
        return review
    }

    fun resetPartialProgressIfDestinationChanged(
        runId: String,
        spaceId: String,
        actionId: String
    ): Boolean {
        val idx = state.pendingReviews.indexOfFirst { it.runId == runId }
        if (idx < 0) return false
        val target = state.pendingReviews[idx]
        val hasProgress = target.confirmedEntryIdsBySegmentKey.isNotEmpty() ||
            target.uncertainSegmentKeys.isNotEmpty() ||
            target.targetSpaceIdForPartialSave != null ||
            target.targetActionIdForPartialSave != null
        val matchesCurrent = target.targetSpaceIdForPartialSave == spaceId &&
            target.targetActionIdForPartialSave == actionId
        if (!hasProgress && matchesCurrent) return false
        if (hasProgress && matchesCurrent) return false

        val updated = target.copy(
            confirmedEntryIdsBySegmentKey = emptyMap(),
            uncertainSegmentKeys = emptySet(),
            targetSpaceIdForPartialSave = spaceId,
            targetActionIdForPartialSave = actionId
        )
        val list = state.pendingReviews.toMutableList().apply { set(idx, updated) }
        state = state.copy(pendingReviews = list)
        return true
    }

    fun markSegmentUncertain(
        runId: String,
        segmentKey: String,
        spaceId: String,
        actionId: String
    ): Boolean {
        val idx = state.pendingReviews.indexOfFirst { it.runId == runId }
        if (idx < 0) return false
        val target = state.pendingReviews[idx]
        if (target.confirmedEntryIdsBySegmentKey.containsKey(segmentKey)) return false
        val updated = target.copy(
            uncertainSegmentKeys = target.uncertainSegmentKeys + segmentKey,
            targetSpaceIdForPartialSave = spaceId,
            targetActionIdForPartialSave = actionId
        )
        if (updated == target) return false
        val list = state.pendingReviews.toMutableList().apply { set(idx, updated) }
        state = state.copy(pendingReviews = list)
        return true
    }

    fun markSegmentConfirmed(
        runId: String,
        segmentKey: String,
        entryId: String,
        spaceId: String,
        actionId: String
    ): Boolean {
        val idx = state.pendingReviews.indexOfFirst { it.runId == runId }
        if (idx < 0) return false
        val target = state.pendingReviews[idx]
        val updatedConfirmed = target.confirmedEntryIdsBySegmentKey + (segmentKey to entryId)
        val updatedUncertain = target.uncertainSegmentKeys - segmentKey
        val updated = target.copy(
            confirmedEntryIdsBySegmentKey = updatedConfirmed,
            uncertainSegmentKeys = updatedUncertain,
            targetSpaceIdForPartialSave = spaceId,
            targetActionIdForPartialSave = actionId
        )
        val list = state.pendingReviews.toMutableList().apply { set(idx, updated) }
        state = state.copy(pendingReviews = list)
        return true
    }

    fun clearSegmentUncertain(runId: String, segmentKey: String): Boolean {
        val idx = state.pendingReviews.indexOfFirst { it.runId == runId }
        if (idx < 0) return false
        val target = state.pendingReviews[idx]
        if (!target.uncertainSegmentKeys.contains(segmentKey)) return false
        val updated = target.copy(uncertainSegmentKeys = target.uncertainSegmentKeys - segmentKey)
        val list = state.pendingReviews.toMutableList().apply { set(idx, updated) }
        state = state.copy(pendingReviews = list)
        return true
    }

    fun completeAndRemovePendingRun(runId: String): PendingRunReview? {
        val existing = state.pendingReviews.firstOrNull { it.runId == runId } ?: return null
        val remaining = state.pendingReviews.filterNot { it.runId == runId }
        val nextLastReview = if (state.lastCompletedRunReview?.finishedAtUtc == existing.finishedAtUtc && remaining.isEmpty()) {
            null
        } else {
            state.lastCompletedRunReview
        }
        state = state.copy(
            pendingReviews = remaining,
            lastCompletedRunReview = nextLastReview
        )
        return existing
    }

    fun buildLiveSnapshot(
        nowWallMs: Long,
        nowMonoMs: Long,
        hasUsageAccess: Boolean,
        storageWarning: String? = null
    ): TrackerLiveSnapshot {
        val currentState = state
        val open = currentState.openSegment
        val prev = currentState.lastTrustedObservation

        val openElapsedMs = if (currentState.isTracking && open != null) {
            val effectiveNowMs = if (prev != null && isDiscontinuity(prev, nowWallMs, nowMonoMs)) {
                prev.wallMs
            } else {
                nowWallMs
            }
            (effectiveNowMs - open.startWallMs).coerceAtLeast(0L)
        } else {
            0L
        }

        val mergedTotals = LinkedHashMap<String, AppUsageTotal>(currentState.currentRunTotals.size + 1)
        for ((appId, total) in currentState.currentRunTotals) {
            mergedTotals[appId] = total
        }
        if (currentState.isTracking && open != null && openElapsedMs > 0L) {
            val existing = mergedTotals[open.appId]
            val combinedMs = (existing?.durationMs ?: 0L) + openElapsedMs
            val displayName = resolveBestName(existing?.appName, open.appName, open.appId)
            mergedTotals[open.appId] = AppUsageTotal(
                appId = open.appId,
                appName = displayName,
                durationMs = combinedMs
            )
        }

        val currentAppTotalMs = if (open != null) {
            (currentState.currentRunTotals[open.appId]?.durationMs ?: 0L) + openElapsedMs
        } else {
            0L
        }

        val latestIsEmpty = currentState.lastCompletedRunReview?.let {
            it.totalDurationMs <= 0L || it.appTotals.isEmpty()
        } ?: false

        return TrackerLiveSnapshot(
            isTracking = currentState.isTracking,
            isPaused = currentState.isTracking && open == null,
            hasUsageAccess = hasUsageAccess,
            currentApp = open?.let { ForegroundApp(it.appId, it.appName) },
            currentAppTotalDurationMs = currentAppTotalMs,
            currentRunTotals = sortedTotals(mergedTotals),
            lastCompletedRunReview = currentState.lastCompletedRunReview,
            pendingReviews = currentState.pendingReviews,
            latestReviewIsEmptySession = latestIsEmpty,
            historySegmentCount = currentState.historySegments.size,
            storageWarning = storageWarning
        )
    }

    private fun closeOpenSegmentAt(endWallMs: Long): ActivitySegment? {
        val open = state.openSegment ?: return null
        val durationMs = endWallMs - open.startWallMs
        if (durationMs <= 0L) {
            state = state.copy(openSegment = null)
            return null
        }

        val segment = ActivitySegment.fromEpochMillis(
            appId = open.appId,
            appName = open.appName,
            startMs = open.startWallMs,
            endMs = endWallMs,
            source = ActivitySegment.SOURCE_ANDROID
        )

        val updatedRunTotals = state.currentRunTotals.toMutableMap()
        val prevTotal = updatedRunTotals[segment.appId]
        val bestName = resolveBestName(prevTotal?.appName, segment.appName, segment.appId)
        updatedRunTotals[segment.appId] = AppUsageTotal(
            appId = segment.appId,
            appName = bestName,
            durationMs = (prevTotal?.durationMs ?: 0L) + segment.durationMs
        )

        val updatedRunSegments = state.currentRunSegments + segment
        val updatedHistory = (state.historySegments + segment)
            .takeLast(PersistedTrackerState.MAX_HISTORY_SEGMENTS)

        state = state.copy(
            openSegment = null,
            currentRunTotals = updatedRunTotals,
            currentRunSegments = updatedRunSegments,
            historySegments = updatedHistory
        )
        return segment
    }

    private fun isEligibleForTracking(obs: ActivityObservation): Boolean {
        if (obs.foregroundApp == null) return false
        val idleMs = obs.systemIdleMs
        return idleMs == null || idleMs < IDLE_THRESHOLD_MS
    }

    private fun isDiscontinuity(
        prev: TrustedObservation,
        wallMs: Long,
        monoMs: Long
    ): Boolean {
        val wallDelta = wallMs - prev.wallMs
        val monoDelta = monoMs - prev.monoMs
        if (wallDelta < 0L) return true
        if (monoDelta < 0L) return true
        if (wallDelta > MAX_OBSERVATION_GAP_MS) return true
        if (abs(wallDelta - monoDelta) > MAX_CLOCK_DRIFT_MS) return true
        return false
    }

    private fun sortedTotals(totals: Map<String, AppUsageTotal>): List<AppUsageTotal> {
        return totals.values
            .filter { it.durationMs > 0L }
            .sortedWith(
                compareByDescending<AppUsageTotal> { it.durationMs }
                    .thenBy { it.appName.lowercase() }
                    .thenBy { it.appId }
            )
    }

    private fun resolveBestName(existing: String?, incoming: String, appId: String): String {
        return when {
            incoming.isNotBlank() && incoming != appId -> incoming
            !existing.isNullOrBlank() -> existing
            else -> appId
        }
    }

    private fun normalizeState(raw: PersistedTrackerState): PersistedTrackerState {
        val trimmedHistory = if (raw.historySegments.size > PersistedTrackerState.MAX_HISTORY_SEGMENTS) {
            raw.historySegments.takeLast(PersistedTrackerState.MAX_HISTORY_SEGMENTS)
        } else {
            raw.historySegments
        }
        val trimmedPending = if (raw.pendingReviews.size > PersistedTrackerState.MAX_PENDING_REVIEWS) {
            raw.pendingReviews.takeLast(PersistedTrackerState.MAX_PENDING_REVIEWS)
        } else {
            raw.pendingReviews
        }
        val legacyReview = raw.lastCompletedRunReview
        val shouldMigrateLegacy = legacyReview != null &&
            legacyReview.totalDurationMs > 0L &&
            legacyReview.appTotals.isNotEmpty() &&
            trimmedPending.isEmpty() &&
            raw.migratedLegacyReviewKey == null

        if (!shouldMigrateLegacy) {
            return raw.copy(
                version = PersistedTrackerState.CURRENT_VERSION,
                pendingReviews = trimmedPending,
                historySegments = trimmedHistory
            )
        }

        val migratedPending = when (val outcome = recoverLegacyReview(legacyReview!!, trimmedHistory)) {
            is LegacyRecoveryOutcome.Recovered -> PendingRunReview(
                runId = "legacy_${legacyReview.finishedAtUtc}",
                startedAtUtc = outcome.segments.first().start,
                finishedAtUtc = legacyReview.finishedAtUtc,
                totalDurationMs = legacyReview.totalDurationMs,
                appTotals = legacyReview.appTotals,
                segments = outcome.segments,
                isLegacyUnscoped = true,
                legacyRecoveryUnavailableReason = null
            )

            is LegacyRecoveryOutcome.Unavailable -> PendingRunReview(
                runId = "legacy_${legacyReview.finishedAtUtc}",
                startedAtUtc = legacyReview.finishedAtUtc,
                finishedAtUtc = legacyReview.finishedAtUtc,
                totalDurationMs = legacyReview.totalDurationMs,
                appTotals = legacyReview.appTotals,
                segments = emptyList(),
                isLegacyUnscoped = true,
                legacyRecoveryUnavailableReason = outcome.reason
            )
        }

        return raw.copy(
            version = PersistedTrackerState.CURRENT_VERSION,
            pendingReviews = listOf(migratedPending),
            migratedLegacyReviewKey = legacyKeyFor(legacyReview),
            historySegments = trimmedHistory
        )
    }

    private fun legacyKeyFor(review: SessionReview): String {
        return "${review.finishedAtUtc}|${review.totalDurationMs}|${review.appTotals.size}"
    }

    sealed interface LegacyRecoveryOutcome {
        data class Recovered(val segments: List<ActivitySegment>) : LegacyRecoveryOutcome
        data class Unavailable(val reason: String) : LegacyRecoveryOutcome
    }

    data class ObserveResult(
        val state: PersistedTrackerState,
        val closedSegment: ActivitySegment?,
        val discontinuityDetected: Boolean
    )

    data class RecoveryResult(
        val changed: Boolean,
        val closedSegment: ActivitySegment?
    )

    companion object {
        const val SAMPLE_INTERVAL_MS = 1_000L
        const val MAX_OBSERVATION_GAP_MS = 5_000L
        const val MAX_CLOCK_DRIFT_MS = 2_000L
        const val IDLE_THRESHOLD_MS = 60_000L

        /**
         * Attempts conservative recovery of continuous intervals from legacy [historySegments] for a
         * pre-update [SessionReview] that only stored per-app totals and finish time.
         * Returns [LegacyRecoveryOutcome.Recovered] ONLY if a contiguous suffix of segments ending at or
         * before [SessionReview.finishedAtUtc] has non-overlapping positive intervals that sum per app
         * and overall to the exact review totals. Otherwise returns [LegacyRecoveryOutcome.Unavailable].
         */
        fun recoverLegacyReview(
            review: SessionReview,
            historySegments: List<ActivitySegment>
        ): LegacyRecoveryOutcome {
            if (review.totalDurationMs <= 0L || review.appTotals.isEmpty()) {
                return LegacyRecoveryOutcome.Unavailable("No foreground usage recorded in this session.")
            }
            val finishedMs = runCatching { Instant.parse(review.finishedAtUtc).toEpochMilli() }.getOrNull()
                ?: return LegacyRecoveryOutcome.Unavailable("Session finish timestamp is invalid.")

            val expectedByApp = LinkedHashMap<String, Long>(review.appTotals.size)
            for (item in review.appTotals) {
                if (item.durationMs <= 0L) continue
                expectedByApp[item.appId] = (expectedByApp[item.appId] ?: 0L) + item.durationMs
            }
            if (expectedByApp.isEmpty() || expectedByApp.values.sum() != review.totalDurationMs) {
                return LegacyRecoveryOutcome.Unavailable("Session totals could not be reconciled with recorded intervals.")
            }

            val candidates = mutableListOf<ActivitySegment>()
            for (seg in historySegments) {
                val startMs = runCatching { seg.startWallMs }.getOrNull() ?: continue
                val endMs = runCatching { seg.endWallMs }.getOrNull() ?: continue
                if (endMs <= startMs || seg.durationMs <= 0L || (endMs - startMs) != seg.durationMs) continue
                if (endMs <= finishedMs) {
                    candidates.add(seg)
                }
            }
            if (candidates.isEmpty()) {
                return LegacyRecoveryOutcome.Unavailable("Exact start and end intervals for this earlier session are unavailable.")
            }

            val matchedReversed = mutableListOf<ActivitySegment>()
            val accumByApp = LinkedHashMap<String, Long>()
            var accumTotal = 0L
            var nextStartMs = Long.MAX_VALUE

            for (i in candidates.indices.reversed()) {
                val seg = candidates[i]
                val sMs = seg.startWallMs
                val eMs = seg.endWallMs
                if (eMs > nextStartMs) {
                    return LegacyRecoveryOutcome.Unavailable("Recorded intervals overlap and cannot be reliably attributed to this session.")
                }
                val expectedForApp = expectedByApp[seg.appId]
                    ?: return LegacyRecoveryOutcome.Unavailable("Earlier recorded intervals do not match this session's app totals.")
                val nextForApp = (accumByApp[seg.appId] ?: 0L) + seg.durationMs
                if (nextForApp > expectedForApp) {
                    return LegacyRecoveryOutcome.Unavailable("Earlier recorded intervals exceed this session's app totals.")
                }
                accumByApp[seg.appId] = nextForApp
                accumTotal += seg.durationMs
                matchedReversed.add(seg)
                nextStartMs = sMs
                if (accumTotal == review.totalDurationMs) {
                    break
                }
            }

            if (accumTotal != review.totalDurationMs || accumByApp != expectedByApp) {
                return LegacyRecoveryOutcome.Unavailable("Exact intervals for this earlier session were partially evicted or incomplete.")
            }

            return LegacyRecoveryOutcome.Recovered(matchedReversed.asReversed())
        }
    }
}
