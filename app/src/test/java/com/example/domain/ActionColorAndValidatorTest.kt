package com.example.domain

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.data.model.ActionItem
import com.example.ui.theme.DuospectColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ActionColorAndValidatorTest {

    @Test
    fun `normalizes and validates six-digit hex colors cleanly`() {
        assertEquals("#64A8FF", ActionColorHelper.normalizeHexInput("64a8ff"))
        assertEquals("#64A8FF", ActionColorHelper.normalizeHexInput("  #64a8ff "))
        assertNull(ActionColorHelper.normalizeHexInput(""))
        assertNull(ActionColorHelper.normalizeHexInput("#12345"))
        assertNull(ActionColorHelper.normalizeHexInput("#1234567"))
        assertNull(ActionColorHelper.normalizeHexInput("#GGGGGG"))
        assertNull(ActionColorHelper.normalizeHexInput("red"))
    }

    @Test
    fun `extractColorHex ignores missing, null, non-string, and malformed values`() {
        assertNull(ActionColorHelper.extractColorHex(null))
        assertNull(ActionColorHelper.extractColorHex(JsonObject(emptyMap())))
        assertNull(ActionColorHelper.extractColorHex(Json.parseToJsonElement("""{"color":null}""").jsonObject))
        assertNull(ActionColorHelper.extractColorHex(Json.parseToJsonElement("""{"color":123456}""").jsonObject))
        assertNull(ActionColorHelper.extractColorHex(Json.parseToJsonElement("""{"color":"#fff"}""").jsonObject))
        assertNull(ActionColorHelper.extractColorHex(Json.parseToJsonElement("""{"color":"rgb(1,2,3)"}""").jsonObject))
        assertEquals(
            "#64A8FF",
            ActionColorHelper.extractColorHex(Json.parseToJsonElement("""{"color":"#64a8ff"}""").jsonObject)
        )
    }

    @Test
    fun `setting and clearing color preserves unrelated nested metadata`() {
        val original = Json.parseToJsonElement(
            """{"goal_km": 120, "nested": {"route": "river", "flags": [1, 2]}}"""
        ).jsonObject

        val existingAction = ActionItem(
            id = "a1",
            space_id = "s1",
            name = "Cycling",
            unit = "km",
            metadata = original
        )

        val additionalText = ActionColorHelper.stripColorKey(existingAction.metadata).toString()

        // 1) Set color to #64A8FF
        val setRes = ActionValidator.validateActionForm(
            spaceId = "s1",
            nameText = "Cycling",
            unitText = "km",
            colorHexInput = "#64a8ff",
            colorTouched = true,
            existingRawColorElement = existingAction.metadata["color"],
            actionMdText = "Road bike",
            additionalMetadataText = additionalText
        ) as ValidationResult.Valid

        assertEquals(JsonPrimitive("#64A8FF"), setRes.value.metadata["color"])
        assertEquals(original["goal_km"], setRes.value.metadata["goal_km"])
        assertEquals(original["nested"], setRes.value.metadata["nested"])

        // 2) Clear color removes only "color" and preserves nested keys
        val clearRes = ActionValidator.validateActionForm(
            spaceId = "s1",
            nameText = "Cycling",
            unitText = "km",
            colorHexInput = "",
            colorTouched = true,
            existingRawColorElement = setRes.value.metadata["color"],
            actionMdText = "Road bike",
            additionalMetadataText = ActionColorHelper.stripColorKey(setRes.value.metadata).toString()
        ) as ValidationResult.Valid

        assertFalse(clearRes.value.metadata.containsKey("color"))
        assertEquals(original["goal_km"], clearRes.value.metadata["goal_km"])
        assertEquals(original["nested"], clearRes.value.metadata["nested"])
    }

    @Test
    fun `untouched unknown raw color element is preserved when editing other action fields`() {
        val raw = buildJsonObject {
            put("color", "palette-token-x")
            put("tag", "health")
        }
        val extraText = ActionColorHelper.stripColorKey(raw).toString()
        val res = ActionValidator.validateActionForm(
            spaceId = "s1",
            nameText = "Stretch",
            unitText = "min",
            colorHexInput = "",
            colorTouched = false,
            existingRawColorElement = raw["color"],
            actionMdText = "",
            additionalMetadataText = extraText
        ) as ValidationResult.Valid

        assertEquals(JsonPrimitive("palette-token-x"), res.value.metadata["color"])
        assertEquals(JsonPrimitive("health"), res.value.metadata["tag"])
    }

    @Test
    fun `card palette maintains legibility across white, black, blue, and monochrome fallback`() {
        val monoRetro = ActionColorHelper.computeCardPalette(null, isProspect = false)
        assertNull(monoRetro.accentBarColor)
        assertEquals(DuospectColors.RetrospectSurface, monoRetro.fillColor)

        val monoProspect = ActionColorHelper.computeCardPalette(null, isProspect = true)
        assertNull(monoProspect.accentBarColor)
        assertEquals(DuospectColors.ProspectSurface, monoProspect.fillColor)

        val blueRetro = ActionColorHelper.computeCardPalette(Color(0xFF64A8FF), isProspect = false)
        val blueProspect = ActionColorHelper.computeCardPalette(Color(0xFF64A8FF), isProspect = true)
        assertNotNull(blueRetro.accentBarColor)
        assertNotNull(blueProspect.accentBarColor)
        assertTrue(blueRetro.fillColor != blueProspect.fillColor)

        listOf(Color.White, Color.Black, Color(0xFF64A8FF), Color(0xFFFBBF24)).forEach { color ->
            val p = ActionColorHelper.computeCardPalette(color, isProspect = false)
            val fillLum = p.fillColor.luminance()
            val textLum = p.titleColor.luminance()
            val contrastRatio = (maxOf(fillLum, textLum) + 0.05f) / (minOf(fillLum, textLum) + 0.05f)
            assertTrue("Contrast ratio $contrastRatio too low for $color", contrastRatio >= 4.5f)
        }

        // Pure black gets lifted slightly so edge stays visible against dark canvas
        val blackPalette = ActionColorHelper.computeCardPalette(Color.Black, isProspect = false)
        assertTrue(abs(blackPalette.borderColor.luminance() - Color.Black.luminance()) > 0.01f)
    }

    @Test
    fun `action suggestions rank recent first, cap initial at five, and prioritize prefixes`() {
        val actions = listOf(
            ActionItem("a1", "s1", "Alpha"),
            ActionItem("a2", "s1", "Cycling", "km"),
            ActionItem("a3", "s1", "Deep Cycling", "km"),
            ActionItem("a4", "s1", "meditation", "min"),
            ActionItem("a5", "s1", "Running", "km"),
            ActionItem("a6", "s1", "Walking", "km"),
            ActionItem("a7", "s1", "Yoga", "min")
        )
        val recents = mapOf("a7" to 2000L, "a5" to 1000L)

        // Blank query: max 5, recents first (a7, a5), then alphabetical (a1, a2, a3)
        val initial = ActionSuggestionEngine.suggestionsFor(actions, "", recents, maxInitialCount = 5)
        assertEquals(listOf("a7", "a5", "a1", "a2", "a3"), initial.map { it.id })

        // Typed query: prefix match ("Cycling") comes before substring match ("Deep Cycling")
        val filtered = ActionSuggestionEngine.suggestionsFor(actions, "cyc", recents)
        assertEquals(listOf("a2", "a3"), filtered.map { it.id })

        assertTrue(ActionSuggestionEngine.hasExactMatch(actions, "  CYCLING "))
        assertFalse(ActionSuggestionEngine.hasExactMatch(actions, "cyc"))
    }

    @Test
    fun `space color metadata merge preserves sibling colors, unknown colors keys, and unrelated metadata`() {
        val latest = Json.parseToJsonElement(
            """
            {
              "theme": "calm",
              "nested": {"flag": true},
              "colors": {
                "primary": "#64A8FF",
                "retrospect": "#FBBF24",
                "extra_badge": "sky",
                "version": 2
              }
            }
            """.trimIndent()
        ).jsonObject

        // Update only prospect -> sibling colors, extra_badge, version, theme, nested are all preserved
        val withProspect = SpaceColorHelper.mergeSpaceColorChanges(
            latestMetadata = latest,
            changes = mapOf(SpaceColorSlot.PROSPECT to "#34D399")
        )
        val colors1 = withProspect["colors"]!!.jsonObject
        assertEquals(JsonPrimitive("#64A8FF"), colors1["primary"])
        assertEquals(JsonPrimitive("#34D399"), colors1["prospect"])
        assertEquals(JsonPrimitive("#FBBF24"), colors1["retrospect"])
        assertEquals(JsonPrimitive("sky"), colors1["extra_badge"])
        assertEquals(JsonPrimitive(2), colors1["version"])
        assertEquals(JsonPrimitive("calm"), withProspect["theme"])
        assertEquals(latest["nested"], withProspect["nested"])

        // Clear primary & retrospect -> only those keys removed; prospect + extra_badge + top-level preserved
        val clearedTwo = SpaceColorHelper.mergeSpaceColorChanges(
            latestMetadata = withProspect,
            changes = mapOf(
                SpaceColorSlot.PRIMARY to null,
                SpaceColorSlot.RETROSPECT to null
            )
        )
        val colors2 = clearedTwo["colors"]!!.jsonObject
        assertFalse(colors2.containsKey("primary"))
        assertFalse(colors2.containsKey("retrospect"))
        assertEquals(JsonPrimitive("#34D399"), colors2["prospect"])
        assertEquals(JsonPrimitive("sky"), colors2["extra_badge"])
        assertEquals(JsonPrimitive("calm"), clearedTwo["theme"])

        // Clearing the final known color when only known colors exist removes metadata.colors -> {}
        val onlyColors = Json.parseToJsonElement("""{"colors":{"primary":"#112233"}}""").jsonObject
        val clearedAll = SpaceColorHelper.mergeSpaceColorChanges(
            latestMetadata = onlyColors,
            changes = mapOf(SpaceColorSlot.PRIMARY to null)
        )
        assertEquals(JsonObject(emptyMap()), clearedAll)
    }

    @Test
    fun `space color extractPalette validates strict six-digit hex strings and ignores malformed values`() {
        val raw = Json.parseToJsonElement(
            """{"colors":{"primary":"#64a8ff","prospect":"invalid","retrospect":123}}"""
        ).jsonObject
        val palette = SpaceColorHelper.extractPalette(raw)
        assertEquals("#64A8FF", palette.primaryHex)
        assertNull(palette.prospectHex)
        assertNull(palette.retrospectHex)
    }
}
