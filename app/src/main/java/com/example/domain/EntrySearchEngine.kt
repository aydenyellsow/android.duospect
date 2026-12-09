package com.example.domain

import com.example.data.model.SpaceLoadFailure
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

data class SearchMatchResult(
    val record: TimelineRecord,
    val matchTier: Int,
    val matchedField: SearchMatchField,
    val noteSnippet: String?
)

enum class SearchMatchField {
    EXACT_LABEL,
    EXACT_ACTION,
    PREFIX_LABEL,
    PREFIX_ACTION,
    LABEL,
    ACTION,
    SPACE,
    NOTES_ONLY
}

data class SearchRangeProgress(
    val records: List<TimelineRecord> = emptyList(),
    val failedSpaces: List<SpaceLoadFailure> = emptyList(),
    val isLoading: Boolean = false,
    val completedSpaces: Int = 0,
    val totalSpaces: Int = 0
)

object EntrySearchEngine {

    const val DEFAULT_WINDOW_DAYS = 7L
    const val MAX_API_WINDOW_DAYS = 90L

    fun defaultCenteredRange(centerDate: LocalDate): Pair<LocalDate, LocalDate> {
        return centerDate.minusDays(3) to centerDate.plusDays(3)
    }

    fun rangeBoundsMs(
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId
    ): Pair<Long, Long> {
        val safeEnd = if (endDate.isBefore(startDate)) startDate else endDate
        val startMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusiveMs = safeEnd.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return startMs to (endExclusiveMs - 1L).coerceAtLeast(startMs)
    }

    fun inclusiveDaysCount(startDate: LocalDate, endDate: LocalDate): Long {
        val safeEnd = if (endDate.isBefore(startDate)) startDate else endDate
        return ChronoUnit.DAYS.between(startDate, safeEnd) + 1L
    }

    fun search(
        records: List<TimelineRecord>,
        rawQuery: String,
        rangeStartMs: Long,
        rangeEndMs: Long
    ): List<SearchMatchResult> {
        val q = rawQuery.trim().lowercase(Locale.getDefault())
        if (q.isEmpty() || records.isEmpty()) return emptyList()

        val matches = ArrayList<SearchMatchResult>()
        val seenIds = HashSet<String>(records.size)
        for (rec in records) {
            val entry = rec.spaceEntry.entry
            if (!seenIds.add(entry.id)) continue
            val overlaps = if (rec.isZeroDuration) {
                rec.startMs in rangeStartMs..rangeEndMs
            } else {
                rec.endMs >= rangeStartMs && rec.startMs <= rangeEndMs
            }
            if (!overlaps) continue

            val scored = scoreRecord(rec, q) ?: continue
            matches.add(scored)
        }

        matches.sortWith(RESULT_COMPARATOR)
        return matches
    }

    private fun scoreRecord(rec: TimelineRecord, qLower: String): SearchMatchResult? {
        val entry = rec.spaceEntry.entry
        val locale = Locale.getDefault()
        val label = entry.label?.trim().orEmpty()
        val labelLower = label.lowercase(locale)
        val actionName = entry.action_name?.trim().orEmpty()
        val actionLower = actionName.lowercase(locale)
        val spaceName = rec.spaceEntry.spaceName.trim()
        val spaceLower = spaceName.lowercase(locale)
        val notes = entry.entry_md?.trim().orEmpty()
        val notesLower = notes.lowercase(locale)

        val field: SearchMatchField
        val tier: Int

        when {
            labelLower.isNotEmpty() && labelLower == qLower -> {
                field = SearchMatchField.EXACT_LABEL
                tier = 0
            }
            actionLower.isNotEmpty() && actionLower == qLower -> {
                field = SearchMatchField.EXACT_ACTION
                tier = 1
            }
            labelLower.isNotEmpty() && labelLower.startsWith(qLower) -> {
                field = SearchMatchField.PREFIX_LABEL
                tier = 2
            }
            actionLower.isNotEmpty() && actionLower.startsWith(qLower) -> {
                field = SearchMatchField.PREFIX_ACTION
                tier = 3
            }
            labelLower.contains(qLower) -> {
                field = SearchMatchField.LABEL
                tier = 4
            }
            actionLower.contains(qLower) -> {
                field = SearchMatchField.ACTION
                tier = 5
            }
            spaceLower.contains(qLower) -> {
                field = SearchMatchField.SPACE
                tier = 6
            }
            notesLower.contains(qLower) -> {
                field = SearchMatchField.NOTES_ONLY
                tier = 7
            }
            else -> return null
        }

        val snippet = if (notesLower.contains(qLower)) {
            buildNoteSnippet(notes, notesLower, qLower)
        } else {
            null
        }

        return SearchMatchResult(
            record = rec,
            matchTier = tier,
            matchedField = field,
            noteSnippet = snippet
        )
    }

    private fun buildNoteSnippet(
        rawNotes: String,
        notesLower: String,
        qLower: String
    ): String? {
        if (rawNotes.isBlank()) return null
        val singleLine = rawNotes.replace('\n', ' ').replace('\r', ' ').trim()
        val matchIdx = notesLower.indexOf(qLower)
        if (matchIdx < 0 || singleLine.length <= 96) {
            return singleLine.take(96)
        }
        val start = (matchIdx - 28).coerceAtLeast(0)
        val end = (start + 96).coerceAtMost(singleLine.length)
        val core = singleLine.substring(start, end).trim()
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < singleLine.length) "…" else ""
        return "$prefix$core$suffix"
    }

    private val RESULT_COMPARATOR = compareBy<SearchMatchResult>(
        { it.matchTier },
        { -it.record.startMs },
        {
            val e = it.record.spaceEntry.entry
            (e.label?.takeIf { l -> l.isNotBlank() } ?: e.action_name ?: "").lowercase(Locale.getDefault())
        },
        { it.record.spaceEntry.entry.id }
    )
}
