package com.example.domain

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.example.data.model.ActionItem
import com.example.ui.theme.DuospectColors
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

data class EntryCardPalette(
    val fillColor: Color,
    val borderColor: Color,
    val accentBarColor: Color?,
    val titleColor: Color,
    val secondaryColor: Color,
    val dotColor: Color
)

object ActionColorHelper {

    private val STRICT_HEX_REGEX = Regex("^#[0-9A-Fa-f]{6}$")
    private val LENIENT_HEX_REGEX = Regex("^#?([0-9A-Fa-f]{6})$")

    val PRESET_SWATCHES: List<String> = listOf(
        "#64A8FF",
        "#34D399",
        "#FBBF24",
        "#F87171",
        "#A78BFA",
        "#2DD4BF",
        "#FB923C",
        "#F472B6",
        "#E4E4E7",
        "#1E293B"
    )

    /**
     * Validates user hex input (with or without leading '#') and normalizes to "#RRGGBB".
     * Returns null for blank or invalid inputs.
     */
    fun normalizeHexInput(raw: String): String? {
        val trimmed = raw.trim()
        val match = LENIENT_HEX_REGEX.matchEntire(trimmed) ?: return null
        return "#${match.groupValues[1].uppercase(Locale.US)}"
    }

    /**
     * Extracts and validates metadata.color as a 6-digit "#RRGGBB" string.
     * Missing, null, non-string, or malformed values return null.
     */
    fun extractColorHex(metadata: JsonObject?): String? {
        if (metadata == null) return null
        val element = metadata["color"] ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        val raw = primitive.content.trim()
        if (!STRICT_HEX_REGEX.matches(raw)) return null
        return raw.uppercase(Locale.US)
    }

    fun parseComposeColor(hex: String?): Color? {
        if (hex == null) return null
        val trimmed = hex.trim()
        if (!STRICT_HEX_REGEX.matches(trimmed)) return null
        return try {
            val rgb = trimmed.substring(1).toLong(16)
            Color((0xFF000000L or rgb).toInt())
        } catch (_: Exception) {
            null
        }
    }

    fun resolveActionColor(action: ActionItem?): Color? {
        return parseComposeColor(extractColorHex(action?.metadata))
    }

    fun stripColorKey(metadata: JsonObject): JsonObject {
        if (!metadata.containsKey("color")) return metadata
        return buildJsonObject {
            for ((k, v) in metadata) {
                if (k != "color") put(k, v)
            }
        }
    }

    fun mergeColorIntoMetadata(
        baseMetadata: JsonObject,
        normalizedColorHex: String?,
        preservedRawColorIfUnchanged: kotlinx.serialization.json.JsonElement? = null
    ): JsonObject {
        return buildJsonObject {
            for ((k, v) in baseMetadata) {
                if (k != "color") {
                    put(k, v)
                }
            }
            if (normalizedColorHex != null) {
                put("color", JsonPrimitive(normalizedColorHex))
            } else if (preservedRawColorIfUnchanged != null) {
                put("color", preservedRawColorIfUnchanged)
            }
        }
    }

    /**
     * Computes card fill, border, left accent edge, and contrast-safe text colors
     * for both monochrome fallback and colored Actions, preserving Prospect vs Retrospect.
     */
    fun computeCardPalette(actionColor: Color?, isProspect: Boolean): EntryCardPalette {
        if (actionColor == null) {
            return if (isProspect) {
                EntryCardPalette(
                    fillColor = DuospectColors.ProspectSurface,
                    borderColor = DuospectColors.ProspectBorder,
                    accentBarColor = null,
                    titleColor = DuospectColors.TextPrimary,
                    secondaryColor = DuospectColors.TextSecondary,
                    dotColor = DuospectColors.ProspectBorder
                )
            } else {
                EntryCardPalette(
                    fillColor = DuospectColors.RetrospectSurface,
                    borderColor = DuospectColors.RetrospectBorder,
                    accentBarColor = null,
                    titleColor = DuospectColors.TextPrimary,
                    secondaryColor = DuospectColors.TextSecondary,
                    dotColor = DuospectColors.RetrospectBorder
                )
            }
        }

        // Lift near-black colors slightly for the edge/border so they stay visible against #09090B
        val rawLum = actionColor.luminance()
        val edgeBase = if (rawLum < 0.08f) {
            lerp(actionColor, Color(0xFF94A3B8), 0.38f)
        } else {
            actionColor
        }

        val baseSurface = if (isProspect) DuospectColors.ProspectSurface else DuospectColors.RetrospectSurface
        val tintAlpha = if (isProspect) 0.14f else 0.25f
        val fillBase = if (rawLum < 0.04f) edgeBase else actionColor
        val fillColor = fillBase.copy(alpha = tintAlpha).compositeOver(baseSurface)

        val borderColor = if (isProspect) edgeBase.copy(alpha = 0.85f) else edgeBase
        val accentBarColor = if (isProspect) edgeBase.copy(alpha = 0.72f) else edgeBase

        val fillLum = fillColor.luminance()
        val isLightFill = fillLum > 0.36f
        val titleColor = if (isLightFill) Color(0xFF09090B) else DuospectColors.TextPrimary
        val secondaryColor = if (isLightFill) Color(0xFF27272A) else Color(0xFFD4D4D8)

        return EntryCardPalette(
            fillColor = fillColor,
            borderColor = borderColor,
            accentBarColor = accentBarColor,
            titleColor = titleColor,
            secondaryColor = secondaryColor,
            dotColor = borderColor
        )
    }
}

enum class SpaceColorSlot(val jsonKey: String, val label: String) {
    PRIMARY("primary", "Primary"),
    PROSPECT("prospect", "Prospect"),
    RETROSPECT("retrospect", "Retrospect")
}

data class SpaceColorPalette(
    val primaryHex: String? = null,
    val prospectHex: String? = null,
    val retrospectHex: String? = null
) {
    val primaryColor: Color? get() = ActionColorHelper.parseComposeColor(primaryHex)
    val prospectColor: Color? get() = ActionColorHelper.parseComposeColor(prospectHex)
    val retrospectColor: Color? get() = ActionColorHelper.parseComposeColor(retrospectHex)
    val isEmpty: Boolean get() = primaryHex == null && prospectHex == null && retrospectHex == null
}

object SpaceColorHelper {

    private val STRICT_HEX_REGEX = Regex("^#[0-9A-Fa-f]{6}$")

    fun extractColorsObject(metadata: JsonObject?): JsonObject? {
        if (metadata == null) return null
        return metadata["colors"] as? JsonObject
    }

    fun extractColorHex(metadata: JsonObject?, slot: SpaceColorSlot): String? {
        val colorsObj = extractColorsObject(metadata) ?: return null
        val element = colorsObj[slot.jsonKey] ?: return null
        val primitive = element as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        val raw = primitive.content.trim()
        if (!STRICT_HEX_REGEX.matches(raw)) return null
        return raw.uppercase(Locale.US)
    }

    fun extractPalette(metadata: JsonObject?): SpaceColorPalette {
        return SpaceColorPalette(
            primaryHex = extractColorHex(metadata, SpaceColorSlot.PRIMARY),
            prospectHex = extractColorHex(metadata, SpaceColorSlot.PROSPECT),
            retrospectHex = extractColorHex(metadata, SpaceColorSlot.RETROSPECT)
        )
    }

    fun buildColorMap(spaces: List<com.example.data.model.Space>): Map<String, SpaceColorPalette> {
        if (spaces.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, SpaceColorPalette>(spaces.size)
        for (space in spaces) {
            out[space.id] = extractPalette(space.metadata)
        }
        return out
    }

    /**
     * Deep-copies [latestMetadata], updating or removing ONLY keys present in [changes]
     * inside `metadata.colors`. Preserves sibling colors, unknown keys within `colors`,
     * and unrelated top-level keys inside `metadata`.
     * If `colors` becomes empty and there are no other top-level keys, returns `{}` (which
     * clears metadata under backend commit 0dedd31).
     */
    fun mergeSpaceColorChanges(
        latestMetadata: JsonObject?,
        changes: Map<SpaceColorSlot, String?>
    ): JsonObject {
        val baseMeta = latestMetadata ?: JsonObject(emptyMap())
        val baseColors = (baseMeta["colors"] as? JsonObject) ?: JsonObject(emptyMap())
        val changedJsonKeys = changes.keys.mapTo(HashSet()) { it.jsonKey }

        val mergedColors = buildJsonObject {
            for ((k, v) in baseColors) {
                if (k !in changedJsonKeys) {
                    put(k, v)
                }
            }
            for ((slot, hexOrNull) in changes) {
                if (hexOrNull != null) {
                    put(slot.jsonKey, JsonPrimitive(hexOrNull))
                }
            }
        }

        return buildJsonObject {
            for ((k, v) in baseMeta) {
                if (k != "colors") {
                    put(k, v)
                }
            }
            if (mergedColors.isNotEmpty()) {
                put("colors", mergedColors)
            }
        }
    }

    fun verifyColorsApplied(
        metadata: JsonObject?,
        changes: Map<SpaceColorSlot, String?>
    ): Boolean {
        for ((slot, expectedHex) in changes) {
            val actualHex = extractColorHex(metadata, slot)
            if (expectedHex == null) {
                if (actualHex != null) return false
            } else {
                if (!expectedHex.equals(actualHex, ignoreCase = true)) return false
            }
        }
        return true
    }
}

data class ValidatedActionInput(
    val spaceId: String,
    val name: String,
    val unit: String?,
    val actionMd: String,
    val metadata: JsonObject
)

object ActionValidator {

    const val MAX_NAME_LENGTH = 120
    const val MAX_UNIT_LENGTH = 32
    const val MAX_MARKDOWN_LENGTH = 100_000

    fun validateActionForm(
        spaceId: String?,
        nameText: String,
        unitText: String,
        colorHexInput: String,
        colorTouched: Boolean,
        existingRawColorElement: kotlinx.serialization.json.JsonElement?,
        actionMdText: String,
        additionalMetadataText: String
    ): ValidationResult<ValidatedActionInput> {
        val errors = linkedMapOf<String, String>()

        if (spaceId.isNullOrBlank()) {
            errors["space"] = "Please choose a space."
        }

        val trimmedName = nameText.trim()
        if (trimmedName.isEmpty()) {
            errors["name"] = "Action name is required."
        } else if (trimmedName.length > MAX_NAME_LENGTH) {
            errors["name"] = "Action name cannot exceed $MAX_NAME_LENGTH characters."
        }

        val trimmedUnit = unitText.trim()
        if (trimmedUnit.length > MAX_UNIT_LENGTH) {
            errors["unit"] = "Unit cannot exceed $MAX_UNIT_LENGTH characters."
        }
        val normalizedUnit = trimmedUnit.ifEmpty { null }

        val trimmedColor = colorHexInput.trim()
        val normalizedColor: String? = if (trimmedColor.isEmpty()) {
            null
        } else {
            val parsed = ActionColorHelper.normalizeHexInput(trimmedColor)
            if (parsed == null) {
                errors["color"] = "Enter a 6-digit hex color like #64A8FF."
            }
            parsed
        }

        if (actionMdText.length > MAX_MARKDOWN_LENGTH) {
            errors["action_md"] = "Description cannot exceed $MAX_MARKDOWN_LENGTH characters."
        }

        var mergedMetadata = JsonObject(emptyMap())
        when (val metaRes = EntryValidator.parseAndValidateMetadata(additionalMetadataText)) {
            is EntryValidator.MetadataValidation.Invalid -> {
                errors["metadata"] = metaRes.message
            }
            is EntryValidator.MetadataValidation.Valid -> {
                val preserved = if (!colorTouched && normalizedColor == null) {
                    existingRawColorElement
                } else {
                    null
                }
                mergedMetadata = ActionColorHelper.mergeColorIntoMetadata(
                    baseMetadata = metaRes.jsonObject,
                    normalizedColorHex = normalizedColor,
                    preservedRawColorIfUnchanged = preserved
                )
                if (mergedMetadata.keys.size > EntryValidator.MAX_METADATA_KEYS) {
                    errors["metadata"] = "Metadata cannot have more than ${EntryValidator.MAX_METADATA_KEYS} keys."
                } else {
                    val bytes = mergedMetadata.toString().toByteArray(Charsets.UTF_8).size
                    if (bytes > EntryValidator.MAX_METADATA_BYTES) {
                        errors["metadata"] = "Metadata serialized size exceeds 16 KB ($bytes bytes)."
                    }
                }
            }
        }

        return if (errors.isEmpty()) {
            ValidationResult.Valid(
                ValidatedActionInput(
                    spaceId = spaceId!!,
                    name = trimmedName,
                    unit = normalizedUnit,
                    actionMd = actionMdText,
                    metadata = mergedMetadata
                )
            )
        } else {
            ValidationResult.Invalid(errors)
        }
    }

    fun buildCreatePayload(input: ValidatedActionInput): JsonObject = buildJsonObject {
        put("space_id", input.spaceId)
        put("name", input.name)
        if (input.unit != null) {
            put("unit", input.unit)
        } else {
            put("unit", JsonNull)
        }
        put("action_md", input.actionMd)
        put("metadata", input.metadata)
    }

    fun buildUpdatePayload(existing: ActionItem, input: ValidatedActionInput): JsonObject = buildJsonObject {
        put("action_id", existing.id)
        put("name", input.name)
        if (existing.unit != input.unit) {
            if (input.unit != null) {
                put("unit", input.unit)
            } else {
                put("unit", JsonNull)
            }
        }
        put("action_md", input.actionMd)
        put("metadata", input.metadata)
    }
}

object SpaceValidator {
    const val MAX_NAME_LENGTH = 120
    const val INVITE_CODE_LENGTH = 8

    fun validateName(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "Space name is required."
            trimmed.length > MAX_NAME_LENGTH -> "Space name cannot exceed $MAX_NAME_LENGTH characters."
            else -> null
        }
    }

    fun validateSpaceMd(spaceMd: String): String? {
        return if (spaceMd.length > EntryValidator.MAX_MARKDOWN_LENGTH) {
            "Space description cannot exceed ${EntryValidator.MAX_MARKDOWN_LENGTH} characters."
        } else {
            null
        }
    }

    fun validateInviteCode(code: String): String? {
        val trimmed = code.trim()
        return if (trimmed.length != INVITE_CODE_LENGTH) {
            "Invite code must be $INVITE_CODE_LENGTH characters."
        } else {
            null
        }
    }
}

object ActionSuggestionEngine {

    /**
     * Computes filtered & ranked suggestions for the Action autocomplete field.
     * - Blank query: up to [maxInitialCount] (5) actions, preferring recently used actions
     *   in the selected Space, falling back alphabetically.
     * - Non-blank query: local case-insensitive filter with prefix matches first, then
     *   substring matches, breaking ties by recency then alphabetical order.
     */
    fun suggestionsFor(
        actions: List<ActionItem>,
        rawQuery: String,
        recentUsageMsByActionId: Map<String, Long>,
        maxInitialCount: Int = 5
    ): List<ActionItem> {
        if (actions.isEmpty()) return emptyList()
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            return actions.sortedWith(
                compareByDescending<ActionItem> { recentUsageMsByActionId[it.id] ?: Long.MIN_VALUE }
                    .thenBy { it.name.lowercase(Locale.getDefault()) }
            ).take(maxInitialCount)
        }

        val qLower = query.lowercase(Locale.getDefault())
        return actions
            .filter { it.name.lowercase(Locale.getDefault()).contains(qLower) }
            .sortedWith(
                compareBy<ActionItem> {
                    !it.name.lowercase(Locale.getDefault()).startsWith(qLower)
                }
                    .thenByDescending { recentUsageMsByActionId[it.id] ?: Long.MIN_VALUE }
                    .thenBy { it.name.lowercase(Locale.getDefault()) }
            )
    }

    fun hasExactMatch(actions: List<ActionItem>, rawQuery: String): Boolean {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return false
        return actions.any { it.name.trim().equals(trimmed, ignoreCase = true) }
    }
}

object ActionValueDefaults {

    private val COUNT_OR_COMPLETION_UNITS = setOf(
        "count", "counts",
        "rep", "reps",
        "set", "sets",
        "time", "times",
        "session", "sessions",
        "item", "items",
        "step", "steps",
        "check", "checks",
        "done",
        "x",
        "completion", "completions",
        "tick", "ticks",
        "task", "tasks",
        "unit", "units"
    )

    private val METADATA_DEFAULT_KEYS = listOf("default_value", "defaultValue", "default")

    /**
     * Resolves an appropriate initial Value text for [action]:
     * - Checks explicit finite numeric metadata defaults (`default_value`, `defaultValue`, `default`) first.
     * - Returns `"1"` for unitless or count/completion Actions.
     * - Returns `""` (empty, ready for user entry) for measurement Actions such as km, kcal, min, score,
     *   so an invented measurement is never recorded silently.
     */
    fun defaultValueTextForAction(action: ActionItem?): String {
        if (action == null) return ""

        val meta = action.metadata
        if (meta.isNotEmpty()) {
            for (key in METADATA_DEFAULT_KEYS) {
                val prim = meta[key] as? JsonPrimitive ?: continue
                if (prim.isString && prim.content.trim().isEmpty()) continue
                if (prim.content.equals("true", ignoreCase = true) || prim.content.equals("false", ignoreCase = true)) {
                    continue
                }
                val num = prim.content.trim().toDoubleOrNull()
                if (num != null && num.isFinite()) {
                    return if (num % 1.0 == 0.0 && num in -1e12..1e12) {
                        num.toLong().toString()
                    } else {
                        num.toString()
                    }
                }
            }
        }

        val unitNorm = action.unit?.trim()?.lowercase(Locale.US).orEmpty()
        return if (unitNorm.isEmpty() || unitNorm in COUNT_OR_COMPLETION_UNITS) {
            "1"
        } else {
            ""
        }
    }
}
