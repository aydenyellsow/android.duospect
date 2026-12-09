package com.example.domain

import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

sealed interface ValidationResult<out T> {
    data class Valid<T>(val value: T) : ValidationResult<T>
    data class Invalid(val errors: Map<String, String>) : ValidationResult<Nothing>
}

data class ValidatedEntryInput(
    val spaceId: String,
    val actionId: String,
    val mode: EntryMode,
    val label: String?,
    val value: Double,
    val startTime: Instant,
    val endTime: Instant,
    val entryMd: String?,
    val metadata: JsonObject
)

object EntryValidator {

    const val MAX_LABEL_LENGTH = 200
    const val MAX_MARKDOWN_LENGTH = 100_000
    const val MAX_METADATA_KEYS = 100
    const val MAX_METADATA_BYTES = 16_384

    private val json = Json { ignoreUnknownKeys = true }

    fun validateCreateOrEdit(
        spaceId: String?,
        actionId: String?,
        mode: EntryMode,
        labelText: String,
        valueText: String,
        startTime: Instant,
        endTime: Instant,
        entryMdText: String,
        metadataText: String
    ): ValidationResult<ValidatedEntryInput> {
        val errors = linkedMapOf<String, String>()

        if (spaceId.isNullOrBlank()) {
            errors["space"] = "Please choose a space."
        }
        if (actionId.isNullOrBlank()) {
            errors["action"] = "Please choose an action."
        }

        val trimmedLabel = labelText.trim()
        if (trimmedLabel.length > MAX_LABEL_LENGTH) {
            errors["label"] = "Label cannot exceed $MAX_LABEL_LENGTH characters."
        }
        val normalizedLabel = trimmedLabel.ifEmpty { null }

        val parsedValue = valueText.trim().toDoubleOrNull()
        if (parsedValue == null || !parsedValue.isFinite()) {
            errors["value"] = "Enter a valid finite number."
        }

        if (endTime.isBefore(startTime)) {
            errors["time"] = "End time must be on or after start time."
        }

        if (entryMdText.length > MAX_MARKDOWN_LENGTH) {
            errors["entry_md"] = "Notes cannot exceed $MAX_MARKDOWN_LENGTH characters."
        }
        val normalizedMd = entryMdText.ifBlank { null }

        val metadataResult = parseAndValidateMetadata(metadataText)
        var parsedMetadata = JsonObject(emptyMap())
        when (metadataResult) {
            is MetadataValidation.Valid -> parsedMetadata = metadataResult.jsonObject
            is MetadataValidation.Invalid -> errors["metadata"] = metadataResult.message
        }

        return if (errors.isEmpty()) {
            ValidationResult.Valid(
                ValidatedEntryInput(
                    spaceId = spaceId!!,
                    actionId = actionId!!,
                    mode = mode,
                    label = normalizedLabel,
                    value = parsedValue!!,
                    startTime = startTime,
                    endTime = endTime,
                    entryMd = normalizedMd,
                    metadata = parsedMetadata
                )
            )
        } else {
            ValidationResult.Invalid(errors)
        }
    }

    sealed interface MetadataValidation {
        data class Valid(val jsonObject: JsonObject) : MetadataValidation
        data class Invalid(val message: String) : MetadataValidation
    }

    fun parseAndValidateMetadata(rawText: String): MetadataValidation {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return MetadataValidation.Valid(JsonObject(emptyMap()))
        }
        val element = try {
            json.parseToJsonElement(trimmed)
        } catch (_: Exception) {
            return MetadataValidation.Invalid("Metadata must be valid JSON.")
        }
        if (element !is JsonObject) {
            return MetadataValidation.Invalid("Metadata must be a JSON object (e.g. {\"source\": \"phone\"}).")
        }
        if (element.keys.size > MAX_METADATA_KEYS) {
            return MetadataValidation.Invalid("Metadata cannot have more than $MAX_METADATA_KEYS keys.")
        }
        val serializedBytes = element.toString().toByteArray(Charsets.UTF_8).size
        if (serializedBytes > MAX_METADATA_BYTES) {
            return MetadataValidation.Invalid("Metadata serialized size exceeds 16 KB ($serializedBytes bytes).")
        }
        return MetadataValidation.Valid(element)
    }

    fun buildCreatePayload(input: ValidatedEntryInput): JsonObject = buildJsonObject {
        put("space_id", input.spaceId)
        put("action_id", input.actionId)
        put("mode", input.mode.apiValue)
        if (input.label != null) {
            put("label", input.label)
        } else {
            put("label", JsonNull)
        }
        put("value", input.value)
        put("start_time", input.startTime.toString())
        put("end_time", input.endTime.toString())
        if (input.entryMd != null) {
            put("entry_md", input.entryMd)
        } else {
            put("entry_md", JsonNull)
        }
        put("metadata", input.metadata)
    }

    fun buildUpdatePayload(existing: EntryItem, input: ValidatedEntryInput): JsonObject = buildJsonObject {
        put("entry_id", existing.id)
        if (input.label != null) {
            put("label", input.label)
        } else {
            put("label", JsonNull)
        }
        put("value", input.value)
        val existingStart = TimelineEngine.parseInstantOrNull(existing.start_time)
        val existingEnd = TimelineEngine.parseInstantOrNull(existing.end_time)
        if (existingStart == null || input.startTime != existingStart) {
            put("start_time", input.startTime.toString())
        }
        if (existingEnd == null || input.endTime != existingEnd) {
            put("end_time", input.endTime.toString())
        }
        if (input.entryMd != null) {
            put("entry_md", input.entryMd)
        } else {
            put("entry_md", JsonNull)
        }
        put("metadata", input.metadata)
    }
}
