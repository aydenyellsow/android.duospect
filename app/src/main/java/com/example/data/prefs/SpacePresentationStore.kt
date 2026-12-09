package com.example.data.prefs

import android.content.Context
import com.example.domain.SpaceDisplayMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

interface SpacePresentationStore {
    fun loadModes(accountKey: String): Map<String, SpaceDisplayMode>
    fun saveMode(accountKey: String, spaceId: String, mode: SpaceDisplayMode)
}

class InMemorySpacePresentationStore(
    initial: Map<String, Map<String, SpaceDisplayMode>> = emptyMap()
) : SpacePresentationStore {
    private val store = LinkedHashMap<String, MutableMap<String, SpaceDisplayMode>>().apply {
        for ((account, modes) in initial) {
            put(account, modes.toMutableMap())
        }
    }

    @Synchronized
    override fun loadModes(accountKey: String): Map<String, SpaceDisplayMode> {
        return store[accountKey]?.toMap().orEmpty()
    }

    @Synchronized
    override fun saveMode(accountKey: String, spaceId: String, mode: SpaceDisplayMode) {
        store.getOrPut(accountKey) { LinkedHashMap() }[spaceId] = mode
    }
}

class SharedPreferencesSpacePresentationStore(context: Context) : SpacePresentationStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun loadModes(accountKey: String): Map<String, SpaceDisplayMode> {
        val raw = prefs.getString(keyForAccount(accountKey), null) ?: return emptyMap()
        return try {
            val obj = json.parseToJsonElement(raw).jsonObject
            buildMap(obj.size) {
                for ((spaceId, value) in obj) {
                    put(spaceId, SpaceDisplayMode.fromStorageKey(value.jsonPrimitive.content))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    @Synchronized
    override fun saveMode(accountKey: String, spaceId: String, mode: SpaceDisplayMode) {
        val current = loadModes(accountKey).toMutableMap()
        current[spaceId] = mode
        val encoded: JsonObject = buildJsonObject {
            for ((id, m) in current) {
                put(id, JsonPrimitive(m.storageKey))
            }
        }
        prefs.edit().putString(keyForAccount(accountKey), encoded.toString()).apply()
    }

    private fun keyForAccount(accountKey: String): String {
        val safe = accountKey.ifBlank { "default" }
        return "modes_$safe"
    }

    private companion object {
        const val PREFS_NAME = "duospect_space_presentation_prefs"
    }
}
