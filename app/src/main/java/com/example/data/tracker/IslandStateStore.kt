package com.example.data.tracker

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.PersistedIslandProspectSnapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface IslandStateStore {
    fun isIslandEnabled(): Boolean
    fun setIslandEnabled(enabled: Boolean)
    fun loadProspectSnapshot(): PersistedIslandProspectSnapshot
    fun saveProspectSnapshot(snapshot: PersistedIslandProspectSnapshot)
}

class InMemoryIslandStateStore(
    initialEnabled: Boolean = false,
    initialProspect: PersistedIslandProspectSnapshot = PersistedIslandProspectSnapshot()
) : IslandStateStore {
    private var enabled: Boolean = initialEnabled
    private var prospectSnapshot: PersistedIslandProspectSnapshot = initialProspect

    @Synchronized
    override fun isIslandEnabled(): Boolean = enabled

    @Synchronized
    override fun setIslandEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    @Synchronized
    override fun loadProspectSnapshot(): PersistedIslandProspectSnapshot = prospectSnapshot

    @Synchronized
    override fun saveProspectSnapshot(snapshot: PersistedIslandProspectSnapshot) {
        this.prospectSnapshot = snapshot
    }
}

class SharedPreferencesIslandStateStore(
    context: Context
) : IslandStateStore {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Synchronized
    override fun isIslandEnabled(): Boolean = prefs.getBoolean(KEY_ISLAND_ENABLED, false)

    @Synchronized
    override fun setIslandEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ISLAND_ENABLED, enabled).apply()
    }

    @Synchronized
    override fun loadProspectSnapshot(): PersistedIslandProspectSnapshot {
        val raw = prefs.getString(KEY_PROSPECT_SNAPSHOT, null) ?: return PersistedIslandProspectSnapshot()
        return runCatching {
            json.decodeFromString<PersistedIslandProspectSnapshot>(raw)
        }.getOrElse {
            PersistedIslandProspectSnapshot()
        }
    }

    @Synchronized
    override fun saveProspectSnapshot(snapshot: PersistedIslandProspectSnapshot) {
        val encoded = json.encodeToString(snapshot)
        prefs.edit().putString(KEY_PROSPECT_SNAPSHOT, encoded).apply()
    }

    companion object {
        private const val PREFS_NAME = "duospect_island_prefs"
        private const val KEY_ISLAND_ENABLED = "island_enabled"
        private const val KEY_PROSPECT_SNAPSHOT = "prospect_snapshot_json"
    }
}
