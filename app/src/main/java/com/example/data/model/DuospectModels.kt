package com.example.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class EntryMode {
    @SerialName("prospect")
    PROSPECT,

    @SerialName("retrospect")
    RETROSPECT;

    val displayLabel: String
        get() = when (this) {
            PROSPECT -> "Prospect"
            RETROSPECT -> "Retrospect"
        }

    val apiValue: String
        get() = when (this) {
            PROSPECT -> "prospect"
            RETROSPECT -> "retrospect"
        }
}

@Serializable
data class Profile(
    val id: String,
    val display_name: String,
    val profile_md: String = "",
    val created_at: String = "",
    val updated_at: String = ""
)

@Serializable
data class Space(
    val id: String,
    val name: String,
    val invite_code: String? = null,
    val space_md: String = "",
    val metadata: JsonObject? = null,
    val created_at: String = "",
    val updated_at: String = ""
) {
    val hasMetadataField: Boolean
        get() = metadata != null
}

@Serializable
data class ActionItem(
    val id: String,
    val space_id: String,
    val name: String,
    val unit: String? = null,
    val action_md: String = "",
    val metadata: JsonObject = JsonObject(emptyMap()),
    val created_at: String = ""
)

@Serializable
data class EntryItem(
    val id: String,
    val space_id: String,
    val action_id: String,
    val created_by: String,
    val mode: EntryMode,
    val label: String? = null,
    val value: Double = 0.0,
    val start_time: String,
    val end_time: String,
    val entry_md: String? = null,
    val metadata: JsonObject = JsonObject(emptyMap()),
    val created_at: String = "",
    val action_name: String? = null,
    val action_unit: String? = null,
    val created_by_name: String? = null
)

@Serializable
data class SpaceMember(
    val user_id: String,
    val display_name: String,
    val joined_at: String = ""
)

@Serializable
data class DeleteEntryResponse(
    val success: Boolean = false,
    val message: String = "",
    val id: String = ""
)

@Serializable
data class OperationSuccessResponse(
    val success: Boolean = false,
    val message: String = "",
    val id: String = ""
)

@Serializable
data class ApiErrorBody(
    val error: String = "",
    val message: String? = null
)

data class SpaceEntry(
    val entry: EntryItem,
    val spaceName: String
)

data class SpaceLoadFailure(
    val spaceId: String,
    val spaceName: String,
    val reason: String
)
