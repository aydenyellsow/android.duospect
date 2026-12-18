package com.example.domain.tracker

import com.example.data.model.ActionItem
import com.example.data.model.EntryMode
import com.example.domain.EntryValidator
import com.example.domain.ValidatedEntryInput
import com.example.domain.ValidationResult
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.Locale

enum class TimeActionUnit(
    val displayShort: String,
    val millisPerUnit: Long
) {
    SECONDS(displayShort = "s", millisPerUnit = 1_000L),
    MINUTES(displayShort = "min", millisPerUnit = 60_000L),
    HOURS(displayShort = "hr", millisPerUnit = 3_600_000L)
}

object ActivityRetrospectConverter {

    private const val DECIMAL_SCALE = 4

    private val SECONDS_UNITS = setOf("s", "sec", "secs", "second", "seconds")
    private val MINUTES_UNITS = setOf("m", "min", "mins", "minute", "minutes")
    private val HOURS_UNITS = setOf("h", "hr", "hrs", "hour", "hours")

    fun parseTimeUnit(unit: String?): TimeActionUnit? {
        val normalized = unit?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalized.isEmpty()) return null
        return when (normalized) {
            in SECONDS_UNITS -> TimeActionUnit.SECONDS
            in MINUTES_UNITS -> TimeActionUnit.MINUTES
            in HOURS_UNITS -> TimeActionUnit.HOURS
            else -> null
        }
    }

    fun isTimeBasedAction(action: ActionItem?): Boolean {
        if (action == null) return false
        return parseTimeUnit(action.unit) != null
    }

    fun formatValueForTimeUnit(durationMs: Long, unit: TimeActionUnit): String {
        val safeMs = durationMs.coerceAtLeast(0L)
        val raw = BigDecimal.valueOf(safeMs).divide(
            BigDecimal.valueOf(unit.millisPerUnit),
            DECIMAL_SCALE,
            RoundingMode.HALF_UP
        )
        val stripped = raw.stripTrailingZeros()
        return if (stripped.compareTo(BigDecimal.ZERO) == 0) {
            "0"
        } else {
            stripped.toPlainString()
        }
    }

    fun computeValueForAction(durationMs: Long, action: ActionItem): Double? {
        val timeUnit = parseTimeUnit(action.unit) ?: return null
        return formatValueForTimeUnit(durationMs, timeUnit).toDoubleOrNull()
    }

    fun sanitizeAppLabel(appName: String): String {
        return appName.trim()
            .ifEmpty { "App" }
            .take(EntryValidator.MAX_LABEL_LENGTH)
    }

    fun segmentKey(index: Int, segment: ActivitySegment): String {
        return "$index|${segment.appId}|${segment.start}|${segment.end}"
    }

    fun buildValidatedRetrospectInput(
        spaceId: String,
        action: ActionItem,
        segment: ActivitySegment
    ): ValidationResult<ValidatedEntryInput> {
        val timeUnit = parseTimeUnit(action.unit)
            ?: return ValidationResult.Invalid(
                mapOf("action" to "Choose an Action with a time unit (such as s, min, or hr).")
            )

        val startInstant = runCatching { Instant.parse(segment.start) }.getOrNull()
            ?: return ValidationResult.Invalid(mapOf("time" to "Segment start time is invalid."))
        val endInstant = runCatching { Instant.parse(segment.end) }.getOrNull()
            ?: return ValidationResult.Invalid(mapOf("time" to "Segment end time is invalid."))

        val durationMs = (endInstant.toEpochMilli() - startInstant.toEpochMilli())
            .takeIf { it > 0L }
            ?: segment.durationMs
        if (durationMs <= 0L) {
            return ValidationResult.Invalid(mapOf("time" to "Segment duration must be greater than zero."))
        }

        val valueText = formatValueForTimeUnit(durationMs, timeUnit)
        val cleanLabel = sanitizeAppLabel(segment.appName)

        // Keep internal tracker IDs (appId, runId, segmentId, source) out of user-visible metadata and notes.
        return EntryValidator.validateCreateOrEdit(
            spaceId = spaceId,
            actionId = action.id,
            mode = EntryMode.RETROSPECT,
            labelText = cleanLabel,
            valueText = valueText,
            startTime = startInstant,
            endTime = endInstant,
            entryMdText = "",
            metadataText = ""
        )
    }
}
