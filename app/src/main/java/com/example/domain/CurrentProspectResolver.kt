package com.example.domain

import com.example.data.model.EntryMode
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ActiveProspectSummary(
    val record: TimelineRecord? = null,
    val entryId: String = record?.spaceEntry?.entry?.id ?: "",
    val spaceId: String = record?.spaceEntry?.entry?.space_id ?: "",
    val title: String,
    val dueLabel: String,
    val formattedLine: String,
    val startMs: Long = record?.startMs ?: 0L,
    val endMs: Long = record?.endMs ?: 0L
)

enum class ProspectUnavailableReason {
    SIGNED_OUT,
    LOADING,
    LOAD_ERROR
}

sealed interface CurrentProspectStatus {
    data class Active(val summary: ActiveProspectSummary) : CurrentProspectStatus
    data object Empty : CurrentProspectStatus
    data class Unavailable(val reason: ProspectUnavailableReason) : CurrentProspectStatus
}

@Serializable
data class CachedProspectCandidate(
    val entryId: String,
    val spaceId: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val isZeroDuration: Boolean = startMs == endMs
)

@Serializable
data class PersistedIslandProspectSnapshot(
    val authSignedIn: Boolean = false,
    val hasLoadedNowWindow: Boolean = false,
    val hasNowWindowError: Boolean = false,
    val coveredUntilMs: Long = Long.MIN_VALUE,
    val syncedAtWallMs: Long = 0L,
    val zoneId: String = ZoneId.systemDefault().id,
    val candidates: List<CachedProspectCandidate> = emptyList()
)

object CurrentProspectResolver {

    private val TIME_HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val TIME_HH_MM_SS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
    private val DATE_MMM_D: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
    private val DATE_MMM_D_YYYY: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

    private val ACTIVE_PROSPECT_COMPARATOR = compareBy<TimelineRecord>(
        { it.endMs },
        { it.startMs },
        { it.spaceEntry.entry.id }
    )

    private val CACHED_PROSPECT_COMPARATOR = compareBy<CachedProspectCandidate>(
        { it.endMs },
        { it.startMs },
        { it.entryId }
    )

    /**
     * Resolves the currently active Prospect entry at [nowMs] across visible Spaces
     * (`SpaceDisplayMode != OFF`). An entry is active while `startMs <= nowMs < endMs`
     * (or `startMs == nowMs` for zero-duration entries). If multiple Prospects overlap [nowMs],
     * picks the one due soonest.
     */
    fun resolve(
        records: List<TimelineRecord>,
        spaceModes: Map<String, SpaceDisplayMode>,
        nowMs: Long,
        zoneId: ZoneId
    ): ActiveProspectSummary? {
        if (records.isEmpty()) return null

        var best: TimelineRecord? = null
        for (rec in records) {
            val entry = rec.spaceEntry.entry
            if (entry.mode != EntryMode.PROSPECT) continue
            val mode = spaceModes[entry.space_id] ?: SpaceDisplayMode.ON
            if (mode == SpaceDisplayMode.OFF) continue

            val isActive = if (rec.isZeroDuration) {
                rec.startMs == nowMs
            } else {
                nowMs >= rec.startMs && nowMs < rec.endMs
            }
            if (!isActive) continue

            if (best == null || ACTIVE_PROSPECT_COMPARATOR.compare(rec, best) < 0) {
                best = rec
            }
        }

        val winner = best ?: return null
        val entry = winner.spaceEntry.entry
        val title = entry.label?.takeIf { it.isNotBlank() }
            ?: entry.action_name?.takeIf { it.isNotBlank() }
            ?: "Prospect"

        val dueLabel = formatDueLabel(nowMs = nowMs, endMs = winner.endMs, zoneId = zoneId)
        return ActiveProspectSummary(
            record = winner,
            entryId = entry.id,
            spaceId = entry.space_id,
            title = title,
            dueLabel = dueLabel,
            formattedLine = "$title · $dueLabel",
            startMs = winner.startMs,
            endMs = winner.endMs
        )
    }

    fun extractCandidates(
        records: List<TimelineRecord>,
        spaceModes: Map<String, SpaceDisplayMode>
    ): List<CachedProspectCandidate> {
        if (records.isEmpty()) return emptyList()
        val out = ArrayList<CachedProspectCandidate>()
        for (rec in records) {
            val entry = rec.spaceEntry.entry
            if (entry.mode != EntryMode.PROSPECT) continue
            val mode = spaceModes[entry.space_id] ?: SpaceDisplayMode.ON
            if (mode == SpaceDisplayMode.OFF) continue
            val title = entry.label?.takeIf { it.isNotBlank() }
                ?: entry.action_name?.takeIf { it.isNotBlank() }
                ?: "Prospect"
            out.add(
                CachedProspectCandidate(
                    entryId = entry.id,
                    spaceId = entry.space_id,
                    title = title,
                    startMs = rec.startMs,
                    endMs = rec.endMs,
                    isZeroDuration = rec.isZeroDuration
                )
            )
        }
        return out
    }

    fun resolveStatus(
        snapshot: PersistedIslandProspectSnapshot,
        nowMs: Long,
        zoneIdOverride: ZoneId? = null
    ): CurrentProspectStatus {
        if (!snapshot.authSignedIn) {
            return CurrentProspectStatus.Unavailable(ProspectUnavailableReason.SIGNED_OUT)
        }

        val zoneId = zoneIdOverride ?: runCatching { ZoneId.of(snapshot.zoneId) }
            .getOrElse { ZoneId.systemDefault() }

        var best: CachedProspectCandidate? = null
        for (c in snapshot.candidates) {
            val isActive = if (c.isZeroDuration) {
                c.startMs == nowMs
            } else {
                nowMs >= c.startMs && nowMs < c.endMs
            }
            if (!isActive) continue
            if (best == null || CACHED_PROSPECT_COMPARATOR.compare(c, best) < 0) {
                best = c
            }
        }

        if (best != null) {
            val dueLabel = formatDueLabel(nowMs = nowMs, endMs = best.endMs, zoneId = zoneId)
            return CurrentProspectStatus.Active(
                ActiveProspectSummary(
                    record = null,
                    entryId = best.entryId,
                    spaceId = best.spaceId,
                    title = best.title,
                    dueLabel = dueLabel,
                    formattedLine = "${best.title} · $dueLabel",
                    startMs = best.startMs,
                    endMs = best.endMs
                )
            )
        }

        if (!snapshot.hasLoadedNowWindow) {
            return if (snapshot.hasNowWindowError) {
                CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOAD_ERROR)
            } else {
                CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOADING)
            }
        }

        if (snapshot.hasNowWindowError) {
            return CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOAD_ERROR)
        }

        if (snapshot.coveredUntilMs != Long.MIN_VALUE && nowMs > snapshot.coveredUntilMs) {
            return CurrentProspectStatus.Unavailable(ProspectUnavailableReason.LOAD_ERROR)
        }

        return CurrentProspectStatus.Empty
    }

    fun formatDueLabel(
        nowMs: Long,
        endMs: Long,
        zoneId: ZoneId
    ): String {
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val endZdt = Instant.ofEpochMilli(endMs).atZone(zoneId)
        val timeFmt = if (endZdt.second != 0) TIME_HH_MM_SS else TIME_HH_MM
        val timeText = endZdt.format(timeFmt)

        return when {
            endZdt.toLocalDate() == nowZdt.toLocalDate() -> "Due $timeText"
            endZdt.year == nowZdt.year -> "Due ${endZdt.format(DATE_MMM_D)} $timeText"
            else -> "Due ${endZdt.format(DATE_MMM_D_YYYY)} $timeText"
        }
    }
}
