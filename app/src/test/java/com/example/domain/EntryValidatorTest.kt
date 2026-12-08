package com.example.domain

import com.example.data.model.EntryItem
import com.example.data.model.EntryMode
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class EntryValidatorTest {

    @Test
    fun `rejects missing space, missing action, bad value, reversed time, and invalid metadata`() {
        val t1 = Instant.parse("2026-12-07T10:00:00Z")
        val t0 = Instant.parse("2026-12-07T09:00:00Z")

        val result = EntryValidator.validateCreateOrEdit(
            spaceId = null,
            actionId = "",
            mode = EntryMode.PROSPECT,
            labelText = "a".repeat(201),
            valueText = "not-a-number",
            startTime = t1,
            endTime = t0,
            entryMdText = "note",
            metadataText = "[1, 2, 3]"
        )

        assertTrue(result is ValidationResult.Invalid)
        val errors = (result as ValidationResult.Invalid).errors
        assertTrue(errors.containsKey("space"))
        assertTrue(errors.containsKey("action"))
        assertTrue(errors.containsKey("label"))
        assertTrue(errors.containsKey("value"))
        assertTrue(errors.containsKey("time"))
        assertTrue(errors.containsKey("metadata"))
    }

    @Test
    fun `rejects metadata exceeding 100 keys or 16KB`() {
        val tooManyKeys = (1..101).joinToString(",", "{", "}") { "\"k$it\":1" }
        val resKeys = EntryValidator.parseAndValidateMetadata(tooManyKeys)
        assertTrue(resKeys is EntryValidator.MetadataValidation.Invalid)

        val tooBig = "{\"big\":\"${"x".repeat(17000)}\"}"
        val resBytes = EntryValidator.parseAndValidateMetadata(tooBig)
        assertTrue(resBytes is EntryValidator.MetadataValidation.Invalid)
    }

    @Test
    fun `accepts zero-duration entry, trims blank label, and builds immutable-safe update payload`() {
        val t = Instant.parse("2026-12-07T10:00:00Z")
        val valid = EntryValidator.validateCreateOrEdit(
            spaceId = "space-1",
            actionId = "act-1",
            mode = EntryMode.RETROSPECT,
            labelText = "   ",
            valueText = "4.5",
            startTime = t,
            endTime = t,
            entryMdText = "## Felt good",
            metadataText = "{\"source\":\"phone\"}"
        )

        assertTrue(valid is ValidationResult.Valid)
        val input = (valid as ValidationResult.Valid).value
        assertEquals(null, input.label)
        assertEquals(4.5, input.value, 0.0001)

        val existing = EntryItem(
            id = "entry-99",
            space_id = "space-1",
            action_id = "act-1",
            created_by = "user-1",
            mode = EntryMode.RETROSPECT,
            start_time = t.toString(),
            end_time = t.toString()
        )
        val patchPayload = EntryValidator.buildUpdatePayload(existing, input)
        assertEquals("entry-99", patchPayload["entry_id"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, patchPayload["label"])
        assertFalse(patchPayload.containsKey("space_id"))
        assertFalse(patchPayload.containsKey("action_id"))
        assertFalse(patchPayload.containsKey("mode"))
        assertFalse(patchPayload.containsKey("created_by"))
    }
}
