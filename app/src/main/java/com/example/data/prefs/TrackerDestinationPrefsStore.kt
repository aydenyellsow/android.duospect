package com.example.data.prefs

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class TrackerDestinationChoice(
    val spaceId: String,
    val actionId: String
)

interface TrackerDestinationPrefsStore {
    fun loadChoice(accountKey: String): TrackerDestinationChoice?
    fun saveChoice(accountKey: String, spaceId: String, actionId: String)
    fun clearChoice(accountKey: String)
}

class InMemoryTrackerDestinationPrefsStore(
    initial: Map<String, TrackerDestinationChoice> = emptyMap()
) : TrackerDestinationPrefsStore {
    private val map = LinkedHashMap<String, TrackerDestinationChoice>().apply {
        putAll(initial)
    }

    @Synchronized
    override fun loadChoice(accountKey: String): TrackerDestinationChoice? {
        return map[accountKey.ifBlank { "default" }]
    }

    @Synchronized
    override fun saveChoice(accountKey: String, spaceId: String, actionId: String) {
        map[accountKey.ifBlank { "default" }] = TrackerDestinationChoice(
            spaceId = spaceId,
            actionId = actionId
        )
    }

    @Synchronized
    override fun clearChoice(accountKey: String) {
        map.remove(accountKey.ifBlank { "default" })
    }
}

class SharedPreferencesTrackerDestinationPrefsStore(
    context: Context
) : TrackerDestinationPrefsStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun loadChoice(accountKey: String): TrackerDestinationChoice? {
        val raw = prefs.getString(keyForAccount(accountKey), null) ?: return null
        return runCatching {
            val decoded = json.decodeFromString<TrackerDestinationChoice>(raw)
            if (decoded.spaceId.isBlank() || decoded.actionId.isBlank()) null else decoded
        }.getOrNull()
    }

    @Synchronized
    override fun saveChoice(accountKey: String, spaceId: String, actionId: String) {
        if (spaceId.isBlank() || actionId.isBlank()) return
        val encoded = json.encodeToString(
            TrackerDestinationChoice(spaceId = spaceId, actionId = actionId)
        )
        prefs.edit().putString(keyForAccount(accountKey), encoded).apply()
    }

    @Synchronized
    override fun clearChoice(accountKey: String) {
        prefs.edit().remove(keyForAccount(accountKey)).apply()
    }

    private fun keyForAccount(accountKey: String): String {
        val safe = accountKey.ifBlank { "default" }
        return "dest_choice_$safe"
    }

    private companion object {
        const val PREFS_NAME = "duospect_tracker_destination_prefs"
    }
}
