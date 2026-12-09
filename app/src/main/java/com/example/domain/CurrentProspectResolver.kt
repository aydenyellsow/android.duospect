package com.example.domain

import com.example.data.model.EntryMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ActiveProspectSummary(
    val record: TimelineRecord,
    val title: String,
    val dueLabel: String,
    val formattedLine: String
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

        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val endZdt = Instant.ofEpochMilli(winner.endMs).atZone(zoneId)
        val timeFmt = if (endZdt.second != 0) TIME_HH_MM_SS else TIME_HH_MM
        val timeText = endZdt.format(timeFmt)

        val dueLabel = when {
            endZdt.toLocalDate() == nowZdt.toLocalDate() -> "Due $timeText"
            endZdt.year == nowZdt.year -> "Due ${endZdt.format(DATE_MMM_D)} $timeText"
            else -> "Due ${endZdt.format(DATE_MMM_D_YYYY)} $timeText"
        }

        return ActiveProspectSummary(
            record = winner,
            title = title,
            dueLabel = dueLabel,
            formattedLine = "$title · $dueLabel"
        )
    }
}
