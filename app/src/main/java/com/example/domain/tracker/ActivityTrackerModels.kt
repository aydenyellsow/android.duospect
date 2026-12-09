package com.example.domain.tracker

import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class ForegroundApp(
    val appId: String,
    val appName: String
)

data class ActivityObservation(
    val wallMs: Long,
    val monoMs: Long,
    val foregroundApp: ForegroundApp? = null,
    val systemIdleMs: Long? = null
)

@Serializable
data class OpenActivitySegment(
    val appId: String,
    val appName: String,
    val startWallMs: Long,
    val startMonoMs: Long
)

@Serializable
data class TrustedObservation(
    val wallMs: Long,
    val monoMs: Long,
    val appId: String? = null
)

@Serializable
data class ActivitySegment(
    val appId: String,
    val appName: String,
    val start: String,
    val end: String,
    val durationMs: Long,
    val source: String = SOURCE_ANDROID
) {
    val startWallMs: Long
        get() = Instant.parse(start).toEpochMilli()

    val endWallMs: Long
        get() = Instant.parse(end).toEpochMilli()

    companion object {
        const val SOURCE_ANDROID = "android"

        fun fromEpochMillis(
            appId: String,
            appName: String,
            startMs: Long,
            endMs: Long,
            source: String = SOURCE_ANDROID
        ): ActivitySegment {
            val safeEnd = maxOf(startMs, endMs)
            return ActivitySegment(
                appId = appId,
                appName = appName,
                start = Instant.ofEpochMilli(startMs).toString(),
                end = Instant.ofEpochMilli(safeEnd).toString(),
                durationMs = safeEnd - startMs,
                source = source
            )
        }
    }
}

@Serializable
data class AppUsageTotal(
    val appId: String,
    val appName: String,
    val durationMs: Long
)

@Serializable
data class SessionReview(
    val finishedAtUtc: String,
    val totalDurationMs: Long,
    val appTotals: List<AppUsageTotal>
)

@Serializable
data class PersistedTrackerState(
    val version: Int = CURRENT_VERSION,
    val isTracking: Boolean = false,
    val runStartedAtWallMs: Long? = null,
    val openSegment: OpenActivitySegment? = null,
    val lastTrustedObservation: TrustedObservation? = null,
    val currentRunTotals: Map<String, AppUsageTotal> = emptyMap(),
    val lastCompletedRunReview: SessionReview? = null,
    val historySegments: List<ActivitySegment> = emptyList()
) {
    companion object {
        const val CURRENT_VERSION = 1
        const val MAX_HISTORY_SEGMENTS = 1_000
    }
}

data class TrackerLiveSnapshot(
    val isTracking: Boolean = false,
    val isPaused: Boolean = false,
    val hasUsageAccess: Boolean = false,
    val currentApp: ForegroundApp? = null,
    val currentAppTotalDurationMs: Long = 0L,
    val currentRunTotals: List<AppUsageTotal> = emptyList(),
    val lastCompletedRunReview: SessionReview? = null,
    val historySegmentCount: Int = 0,
    val storageWarning: String? = null
)

object TrackerDurationFormatter {
    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
        if (totalSeconds < 60L) {
            return "${totalSeconds}s"
        }
        val totalMinutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0L) {
            "${hours}h ${minutes.toString().padStart(2, '0')}m ${seconds.toString().padStart(2, '0')}s"
        } else {
            "${minutes}m ${seconds.toString().padStart(2, '0')}s"
        }
    }
}
