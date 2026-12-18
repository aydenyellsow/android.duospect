package com.example.tracker

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.data.tracker.ActivitySignalSource
import com.example.data.tracker.ActivityTrackerStore
import com.example.data.tracker.AndroidActivitySignalSource
import com.example.data.tracker.AndroidIslandSystemAccessChecker
import com.example.data.tracker.FileActivityTrackerStore
import com.example.data.tracker.InMemoryIslandStateStore
import com.example.data.tracker.IslandStateStore
import com.example.data.tracker.IslandSystemAccessChecker
import com.example.data.tracker.SharedPreferencesIslandStateStore
import com.example.data.tracker.TrackerLoadResult
import com.example.data.tracker.TrackerSaveResult
import com.example.domain.CurrentProspectResolver
import com.example.domain.CurrentProspectStatus
import com.example.domain.PersistedIslandProspectSnapshot
import com.example.domain.ProspectUnavailableReason
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ActivityTrackerEngine
import com.example.domain.tracker.PendingRunReview
import com.example.domain.tracker.SessionReview
import com.example.domain.tracker.TrackerLiveSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDate

data class DuospectIslandState(
    val isIslandEnabled: Boolean = false,
    val canDrawOverlays: Boolean = false,
    val hasUsageAccess: Boolean = false,
    val overlayNeedsAttention: Boolean = false,
    val usageNeedsAttention: Boolean = false,
    val isScreenInteractiveAndUnlocked: Boolean = true,
    val isSnoozed: Boolean = false,
    val prospectStatus: CurrentProspectStatus = CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOADING),
    val timelineSelectedDate: LocalDate? = null,
    val isTracking: Boolean = false
) {
    val shouldRunService: Boolean
        get() = isIslandEnabled || isTracking

    val shouldShowOverlayWindow: Boolean
        get() = isIslandEnabled && canDrawOverlays && isScreenInteractiveAndUnlocked && !isSnoozed
}

class ActivityTrackerController(
    private val store: ActivityTrackerStore,
    private val signalSource: ActivitySignalSource,
    private val islandStore: IslandStateStore = InMemoryIslandStateStore(),
    private val systemAccessChecker: IslandSystemAccessChecker = object : IslandSystemAccessChecker {
        override fun canDrawOverlays(): Boolean = false
        override fun isScreenInteractiveAndUnlocked(): Boolean = true
    },
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val monoClockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val onServiceStateRequested: (shouldRun: Boolean) -> Unit = {}
) {
    private val lock = Any()
    private val engine = ActivityTrackerEngine()

    @Volatile
    private var appInForeground: Boolean = false

    private var pendingSave: Boolean = false
    private var storageWarning: String? = null
    private var lastPersistedMonoMs: Long = Long.MIN_VALUE
    private var overlayNeedsAttention: Boolean = false
    private var usageNeedsAttention: Boolean = false
    private var selectedTimelineDate: LocalDate? = null
    private var snoozedUntilMonoMs: Long? = null
    private var cachedProspectSnapshot: PersistedIslandProspectSnapshot = islandStore.loadProspectSnapshot()

    private val _snapshot = MutableStateFlow(
        TrackerLiveSnapshot(hasUsageAccess = false)
    )
    val snapshot: StateFlow<TrackerLiveSnapshot> = _snapshot.asStateFlow()

    private val _islandState = MutableStateFlow(DuospectIslandState())
    val islandState: StateFlow<DuospectIslandState> = _islandState.asStateFlow()

    init {
        initializeFromStore()
    }

    private fun initializeFromStore() {
        synchronized(lock) {
            when (val loaded = store.load()) {
                is TrackerLoadResult.Success -> {
                    engine.replaceState(loaded.state)
                    storageWarning = null
                }
                is TrackerLoadResult.UnreadablePreserved -> {
                    engine.replaceState(loaded.fallbackState)
                    storageWarning = loaded.message
                }
            }
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            if (islandStore.isIslandEnabled() && !canOverlay) {
                islandStore.setIslandEnabled(false)
                overlayNeedsAttention = true
                if (engine.currentState.isTracking) {
                    engine.finishSession(nowWall, nowMono)
                    persistLocked(nowMono)
                }
            } else {
                val recovery = engine.recoverAfterInterruption(
                    nowWallMs = nowWall,
                    nowMonoMs = nowMono,
                    hasUsageAccess = hasPerm
                )
                if (recovery.changed) {
                    persistLocked(nowMono)
                }
            }
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
        }
    }

    fun setAppInForeground(inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            refreshPermissionAndResumeServiceIfNeeded()
        }
    }

    fun refreshPermissionAndResumeServiceIfNeeded() {
        var shouldRun = false
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()

            if (canOverlay) {
                overlayNeedsAttention = false
            } else if (islandStore.isIslandEnabled()) {
                // Overlay access revoked while Island enabled: shut Island down cleanly
                // and finalize any active tracking session once preserving its review.
                islandStore.setIslandEnabled(false)
                snoozedUntilMonoMs = null
                overlayNeedsAttention = true
                if (engine.currentState.isTracking) {
                    engine.finishSession(nowWall, nowMono)
                    persistLocked(nowMono)
                }
            }

            if (hasPerm) {
                usageNeedsAttention = false
            } else if (engine.currentState.isTracking) {
                // Usage Access revoked mid-run: close open segment cleanly without inventing time
                engine.observe(
                    ActivityObservation(
                        wallMs = nowWall,
                        monoMs = nowMono,
                        foregroundApp = null,
                        systemIdleMs = null
                    )
                )
                usageNeedsAttention = true
                persistLocked(nowMono)
            } else if (islandStore.isIslandEnabled()) {
                usageNeedsAttention = true
            }

            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
            shouldRun = _islandState.value.shouldRunService
        }
        onServiceStateRequested(shouldRun)
    }

    fun setIslandEnabled(enabled: Boolean): Boolean {
        val shouldRun: Boolean
        val result: Boolean
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()

            if (enabled) {
                if (!canOverlay) {
                    islandStore.setIslandEnabled(false)
                    overlayNeedsAttention = true
                    publishStatesLocked(nowWall, nowMono, hasPerm, false)
                    shouldRun = _islandState.value.shouldRunService
                    result = false
                } else {
                    islandStore.setIslandEnabled(true)
                    overlayNeedsAttention = false
                    usageNeedsAttention = !hasPerm
                    publishStatesLocked(nowWall, nowMono, hasPerm, true)
                    shouldRun = true
                    result = true
                }
            } else {
                islandStore.setIslandEnabled(false)
                snoozedUntilMonoMs = null
                overlayNeedsAttention = false
                if (engine.currentState.isTracking) {
                    engine.finishSession(nowWall, nowMono)
                    persistLocked(nowMono)
                }
                publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
                shouldRun = false
                result = true
            }
        }
        onServiceStateRequested(shouldRun)
        return result
    }

    fun turnOffIsland(): SessionReview? {
        var review: SessionReview? = null
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()

            islandStore.setIslandEnabled(false)
            snoozedUntilMonoMs = null
            overlayNeedsAttention = false
            if (engine.currentState.isTracking) {
                review = engine.finishSession(nowWall, nowMono)
                persistLocked(nowMono)
            }
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
        }
        onServiceStateRequested(false)
        return review
    }

    fun updateProspectSnapshot(prospectSnapshot: PersistedIslandProspectSnapshot) {
        synchronized(lock) {
            cachedProspectSnapshot = prospectSnapshot
            islandStore.saveProspectSnapshot(prospectSnapshot)
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
        }
    }

    fun updateSelectedTimelineDate(date: LocalDate) {
        synchronized(lock) {
            if (selectedTimelineDate == date) return
            selectedTimelineDate = date
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
        }
    }

    fun snoozeIsland(durationMs: Long = SNOOZE_DURATION_MS): Boolean {
        synchronized(lock) {
            if (!islandStore.isIslandEnabled()) return false
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            if (!canOverlay) return false
            snoozedUntilMonoMs = nowMono + durationMs.coerceAtLeast(1L)
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
            return true
        }
    }

    fun remainingSnoozeDelayMs(): Long? {
        synchronized(lock) {
            val until = snoozedUntilMonoMs ?: return null
            if (!islandStore.isIslandEnabled()) {
                snoozedUntilMonoMs = null
                return null
            }
            val nowMono = monoClockMs()
            val rem = until - nowMono
            return if (rem > 0L) rem else null
        }
    }

    fun currentProspectSnapshot(): PersistedIslandProspectSnapshot {
        return synchronized(lock) { cachedProspectSnapshot }
    }

    fun startTracking(): Boolean {
        val shouldStartService: Boolean
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            if (!hasPerm) {
                usageNeedsAttention = true
                publishStatesLocked(nowWall, nowMono, false, canOverlay)
                return false
            }
            usageNeedsAttention = false

            signalSource.resetSessionCursor()
            val initialBatch = signalSource.observeCurrent(
                sinceWallMs = null,
                nowWallMs = nowWall,
                nowMonoMs = nowMono,
                lastKnownWallMs = null,
                lastKnownMonoMs = null,
                appInForeground = appInForeground
            )
            val initialObs = initialBatch.observations.lastOrNull()
                ?: ActivityObservation(wallMs = nowWall, monoMs = nowMono, foregroundApp = null)

            engine.startTracking(initialObs)
            persistLocked(nowMono)
            publishStatesLocked(nowWall, nowMono, true, canOverlay)
            shouldStartService = true
        }
        if (shouldStartService) {
            onServiceStateRequested(true)
        }
        return true
    }

    fun sampleNow() {
        var shouldRunAfter = true
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()

            if (islandStore.isIslandEnabled() && !canOverlay) {
                islandStore.setIslandEnabled(false)
                snoozedUntilMonoMs = null
                overlayNeedsAttention = true
                if (engine.currentState.isTracking) {
                    engine.finishSession(nowWall, nowMono)
                    persistLocked(nowMono)
                }
                publishStatesLocked(nowWall, nowMono, hasPerm, false)
                shouldRunAfter = false
            } else {
                val state = engine.currentState
                if (!state.isTracking) {
                    publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
                    return
                }

                val prev = state.lastTrustedObservation
                val batch = signalSource.observeCurrent(
                    sinceWallMs = prev?.wallMs,
                    nowWallMs = nowWall,
                    nowMonoMs = nowMono,
                    lastKnownWallMs = prev?.wallMs,
                    lastKnownMonoMs = prev?.monoMs,
                    appInForeground = appInForeground
                )

                if (!batch.hasUsageAccess) {
                    usageNeedsAttention = true
                }

                var needsPersist = pendingSave
                val prevOpenAppId = state.openSegment?.appId
                for (obs in batch.observations) {
                    val res = engine.observe(obs)
                    if (res.closedSegment != null || res.discontinuityDetected) {
                        needsPersist = true
                    }
                }
                val newOpenAppId = engine.currentState.openSegment?.appId
                if (newOpenAppId != prevOpenAppId) {
                    needsPersist = true
                }
                if (!needsPersist && (lastPersistedMonoMs == Long.MIN_VALUE || (nowMono - lastPersistedMonoMs) >= CHECKPOINT_INTERVAL_MS)) {
                    needsPersist = true
                }

                if (needsPersist) {
                    persistLocked(nowMono)
                }
                publishStatesLocked(nowWall, nowMono, batch.hasUsageAccess, canOverlay)
                shouldRunAfter = _islandState.value.shouldRunService
            }
        }
        if (!shouldRunAfter) {
            onServiceStateRequested(false)
        }
    }

    fun refreshLiveDisplayTick() {
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            if (hasPerm) {
                usageNeedsAttention = false
            }
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
        }
    }

    fun finishSession(): SessionReview {
        val review: SessionReview
        val shouldKeepService: Boolean
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            review = engine.finishSession(nowWall, nowMono)
            persistLocked(nowMono)
            val hasPerm = signalSource.hasUsageAccess()
            val canOverlay = systemAccessChecker.canDrawOverlays()
            publishStatesLocked(nowWall, nowMono, hasPerm, canOverlay)
            shouldKeepService = _islandState.value.shouldRunService
        }
        onServiceStateRequested(shouldKeepService)
        return review
    }

    fun flushPendingWrites(): Boolean {
        synchronized(lock) {
            if (!pendingSave) return true
            persistLocked(monoClockMs())
            return !pendingSave
        }
    }

    fun pendingReviewById(runId: String): PendingRunReview? {
        return synchronized(lock) {
            engine.currentState.pendingReviews.firstOrNull { it.runId == runId }
        }
    }

    fun resetPartialProgressIfDestinationChanged(
        runId: String,
        spaceId: String,
        actionId: String
    ) {
        synchronized(lock) {
            if (engine.resetPartialProgressIfDestinationChanged(runId, spaceId, actionId)) {
                val nowWall = wallClockMs()
                val nowMono = monoClockMs()
                persistLocked(nowMono)
                publishStatesLocked(
                    nowWall,
                    nowMono,
                    signalSource.hasUsageAccess(),
                    systemAccessChecker.canDrawOverlays()
                )
            }
        }
    }

    fun markSegmentUncertain(
        runId: String,
        segmentKey: String,
        spaceId: String,
        actionId: String
    ) {
        synchronized(lock) {
            if (engine.markSegmentUncertain(runId, segmentKey, spaceId, actionId)) {
                val nowWall = wallClockMs()
                val nowMono = monoClockMs()
                persistLocked(nowMono)
                publishStatesLocked(
                    nowWall,
                    nowMono,
                    signalSource.hasUsageAccess(),
                    systemAccessChecker.canDrawOverlays()
                )
            }
        }
    }

    fun markSegmentConfirmed(
        runId: String,
        segmentKey: String,
        entryId: String,
        spaceId: String,
        actionId: String
    ) {
        synchronized(lock) {
            if (engine.markSegmentConfirmed(runId, segmentKey, entryId, spaceId, actionId)) {
                val nowWall = wallClockMs()
                val nowMono = monoClockMs()
                persistLocked(nowMono)
                publishStatesLocked(
                    nowWall,
                    nowMono,
                    signalSource.hasUsageAccess(),
                    systemAccessChecker.canDrawOverlays()
                )
            }
        }
    }

    fun clearSegmentUncertain(runId: String, segmentKey: String) {
        synchronized(lock) {
            if (engine.clearSegmentUncertain(runId, segmentKey)) {
                val nowWall = wallClockMs()
                val nowMono = monoClockMs()
                persistLocked(nowMono)
                publishStatesLocked(
                    nowWall,
                    nowMono,
                    signalSource.hasUsageAccess(),
                    systemAccessChecker.canDrawOverlays()
                )
            }
        }
    }

    fun completePendingRunSaved(runId: String): PendingRunReview? {
        synchronized(lock) {
            val removed = engine.completeAndRemovePendingRun(runId) ?: return null
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            persistLocked(nowMono)
            publishStatesLocked(
                nowWall,
                nowMono,
                signalSource.hasUsageAccess(),
                systemAccessChecker.canDrawOverlays()
            )
            return removed
        }
    }

    fun historySegmentsSnapshot() = synchronized(lock) { engine.historySegments }

    private fun persistLocked(nowMono: Long) {
        when (val res = store.save(engine.currentState)) {
            is TrackerSaveResult.Success -> {
                pendingSave = false
                lastPersistedMonoMs = nowMono
            }
            is TrackerSaveResult.Failure -> {
                pendingSave = true
                if (storageWarning == null) {
                    storageWarning = res.message
                }
            }
        }
    }

    private fun publishStatesLocked(
        nowWall: Long,
        nowMono: Long,
        hasUsageAccess: Boolean,
        canDrawOverlays: Boolean
    ) {
        _snapshot.value = engine.buildLiveSnapshot(
            nowWallMs = nowWall,
            nowMonoMs = nowMono,
            hasUsageAccess = hasUsageAccess,
            storageWarning = storageWarning
        )
        val unlocked = systemAccessChecker.isScreenInteractiveAndUnlocked()
        val enabled = islandStore.isIslandEnabled()
        val until = snoozedUntilMonoMs
        val isSnoozed = when {
            !enabled || !canDrawOverlays -> {
                snoozedUntilMonoMs = null
                false
            }
            until != null && nowMono >= until -> {
                snoozedUntilMonoMs = null
                false
            }
            until != null -> true
            else -> false
        }
        val prospectStatus = CurrentProspectResolver.resolveStatus(
            snapshot = cachedProspectSnapshot,
            nowMs = nowWall
        )
        _islandState.value = DuospectIslandState(
            isIslandEnabled = enabled,
            canDrawOverlays = canDrawOverlays,
            hasUsageAccess = hasUsageAccess,
            overlayNeedsAttention = overlayNeedsAttention,
            usageNeedsAttention = usageNeedsAttention,
            isScreenInteractiveAndUnlocked = unlocked,
            isSnoozed = isSnoozed,
            prospectStatus = prospectStatus,
            timelineSelectedDate = selectedTimelineDate,
            isTracking = engine.currentState.isTracking
        )
    }

    companion object {
        private const val CHECKPOINT_INTERVAL_MS = 3_000L
        const val SNOOZE_DURATION_MS = 30_000L
    }
}

object DuospectTrackerHolder {
    @Volatile
    private var instance: ActivityTrackerController? = null

    fun get(context: Context): ActivityTrackerController {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: buildDefault(context.applicationContext).also { instance = it }
        }
    }

    private fun buildDefault(appContext: Context): ActivityTrackerController {
        val storeDir = File(appContext.filesDir, "activity_tracker")
        val store = FileActivityTrackerStore(storeDir)
        val signalSource = AndroidActivitySignalSource(appContext)
        val islandStore = SharedPreferencesIslandStateStore(appContext)
        val systemAccessChecker = AndroidIslandSystemAccessChecker(appContext)
        return ActivityTrackerController(
            store = store,
            signalSource = signalSource,
            islandStore = islandStore,
            systemAccessChecker = systemAccessChecker,
            onServiceStateRequested = { shouldRun ->
                val intent = Intent(appContext, ActivityTrackingService::class.java)
                try {
                    if (shouldRun) {
                        ContextCompat.startForegroundService(appContext, intent)
                    } else {
                        appContext.stopService(intent)
                    }
                } catch (_: Exception) {
                    // Background FGS start restrictions on some OEM states; controller will retry on foreground resume
                }
            }
        )
    }
}
