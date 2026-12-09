package com.example.tracker

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.data.tracker.ActivitySignalSource
import com.example.data.tracker.ActivityTrackerStore
import com.example.data.tracker.AndroidActivitySignalSource
import com.example.data.tracker.FileActivityTrackerStore
import com.example.data.tracker.TrackerLoadResult
import com.example.data.tracker.TrackerSaveResult
import com.example.domain.tracker.ActivityObservation
import com.example.domain.tracker.ActivityTrackerEngine
import com.example.domain.tracker.SessionReview
import com.example.domain.tracker.TrackerLiveSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class ActivityTrackerController(
    private val store: ActivityTrackerStore,
    private val signalSource: ActivitySignalSource,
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

    private val _snapshot = MutableStateFlow(
        TrackerLiveSnapshot(hasUsageAccess = false)
    )
    val snapshot: StateFlow<TrackerLiveSnapshot> = _snapshot.asStateFlow()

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
            val recovery = engine.recoverAfterInterruption(
                nowWallMs = nowWall,
                nowMonoMs = nowMono,
                hasUsageAccess = hasPerm
            )
            if (recovery.changed) {
                persistLocked(nowMono)
            }
            publishSnapshotLocked(nowWall, nowMono, hasPerm)
        }
    }

    fun setAppInForeground(inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            refreshPermissionAndResumeServiceIfNeeded()
        }
    }

    fun refreshPermissionAndResumeServiceIfNeeded() {
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            if (engine.currentState.isTracking && !hasPerm) {
                // Permission revoked: close any open segment cleanly without inventing time
                engine.observe(
                    ActivityObservation(
                        wallMs = nowWall,
                        monoMs = nowMono,
                        foregroundApp = null,
                        systemIdleMs = null
                    )
                )
                persistLocked(nowMono)
            } else if (engine.currentState.isTracking && hasPerm) {
                onServiceStateRequested(true)
            }
            publishSnapshotLocked(nowWall, nowMono, hasPerm)
        }
    }

    fun startTracking(): Boolean {
        val shouldStartService: Boolean
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            if (!hasPerm) {
                publishSnapshotLocked(nowWall, nowMono, false)
                return false
            }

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
            publishSnapshotLocked(nowWall, nowMono, true)
            shouldStartService = true
        }
        if (shouldStartService) {
            onServiceStateRequested(true)
        }
        return true
    }

    fun sampleNow() {
        var stopService = false
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            val state = engine.currentState
            if (!state.isTracking) {
                publishSnapshotLocked(nowWall, nowMono, hasPerm)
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
            publishSnapshotLocked(nowWall, nowMono, batch.hasUsageAccess)
            stopService = !engine.currentState.isTracking
        }
        if (stopService) {
            onServiceStateRequested(false)
        }
    }

    fun refreshLiveDisplayTick() {
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            val hasPerm = signalSource.hasUsageAccess()
            publishSnapshotLocked(nowWall, nowMono, hasPerm)
        }
    }

    fun finishSession(): SessionReview {
        val review: SessionReview
        synchronized(lock) {
            val nowWall = wallClockMs()
            val nowMono = monoClockMs()
            review = engine.finishSession(nowWall, nowMono)
            persistLocked(nowMono)
            val hasPerm = signalSource.hasUsageAccess()
            publishSnapshotLocked(nowWall, nowMono, hasPerm)
        }
        onServiceStateRequested(false)
        return review
    }

    fun flushPendingWrites(): Boolean {
        synchronized(lock) {
            if (!pendingSave) return true
            persistLocked(monoClockMs())
            return !pendingSave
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

    private fun publishSnapshotLocked(nowWall: Long, nowMono: Long, hasUsageAccess: Boolean) {
        _snapshot.value = engine.buildLiveSnapshot(
            nowWallMs = nowWall,
            nowMonoMs = nowMono,
            hasUsageAccess = hasUsageAccess,
            storageWarning = storageWarning
        )
    }

    companion object {
        private const val CHECKPOINT_INTERVAL_MS = 3_000L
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
        return ActivityTrackerController(
            store = store,
            signalSource = signalSource,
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
