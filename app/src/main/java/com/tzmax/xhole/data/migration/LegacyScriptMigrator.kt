package com.tzmax.xhole.data.migration

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.ScriptStore
import java.util.UUID

internal data class LegacyScriptDto(
    val name: String? = null,
    val urlRule: String? = null,
    val scriptContent: String? = null,
    val author: String? = null,
    val website: String? = null
)

interface LegacyMigrationStateStore {
    fun isMigrated(): Boolean
    fun markMigrated()
    fun readLegacyScriptJson(): String?
}

class AndroidLegacyMigrationStateStore(
    context: Context
) : LegacyMigrationStateStore {
    private val appContext = context.applicationContext
    private val metaPrefs = appContext.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)

    override fun isMigrated(): Boolean = metaPrefs.getBoolean(KEY_SCRIPTS_MIGRATED, false)

    override fun markMigrated() {
        metaPrefs.edit().putBoolean(KEY_SCRIPTS_MIGRATED, true).apply()
    }

    override fun readLegacyScriptJson(): String? = legacyPrefs.getString(KEY_LEGACY_SCRIPT_LIST, null)

    companion object {
        const val META_PREFS_NAME = "hole_migration_meta"
        const val KEY_SCRIPTS_MIGRATED = "legacy_scripts_migrated_v1"
        const val LEGACY_PREFS_NAME = "com.tzmax.xhole"
        const val KEY_LEGACY_SCRIPT_LIST = "script_list"
    }
}

class LegacyScriptMigrator(
    private val stateStore: LegacyMigrationStateStore,
    private val scriptStore: ScriptStore,
    private val gson: Gson = Gson(),
    private val nowProvider: () -> Long = System::currentTimeMillis
) {
    /**
     * Migrates scripts from legacy SharedPreferences JSON into Room once (idempotent).
     * Returns the number of migrated valid scripts.
     */
    suspend fun migrateIfNeeded(): Int {
        if (stateStore.isMigrated()) {
            return 0
        }

        val rawJson = stateStore.readLegacyScriptJson()
        if (rawJson.isNullOrBlank()) {
            stateStore.markMigrated()
            return 0
        }

        val parsed = runCatching {
            val type = object : TypeToken<List<LegacyScriptDto?>>() {}.type
            gson.fromJson<List<LegacyScriptDto?>>(rawJson, type)
        }.onFailure { error ->
            Log.w(TAG, "Failed to parse legacy script_list JSON; skipping corrupted payload", error)
        }.getOrNull()

        if (parsed.isNullOrEmpty()) {
            stateStore.markMigrated()
            return 0
        }

        val baseTimestamp = nowProvider()
        val entities = parsed.mapIndexedNotNull { idx, dto ->
            val name = dto?.name?.trim().orEmpty()
            val rule = dto?.urlRule?.trim().orEmpty()
            val content = dto?.scriptContent.orEmpty()
            if (name.isEmpty() || rule.isEmpty() || content.isBlank()) {
                null
            } else {
                ScriptEntity(
                    id = UUID.randomUUID().toString(),
                    name = name,
                    urlRule = rule,
                    scriptContent = content,
                    groupName = ScriptEntity.DEFAULT_GROUP,
                    enabled = true,
                    author = dto?.author?.trim()?.takeIf { it.isNotEmpty() },
                    website = dto?.website?.trim()?.takeIf { it.isNotEmpty() },
                    createdAt = baseTimestamp + idx,
                    updatedAt = baseTimestamp + idx
                )
            }
        }

        if (entities.isNotEmpty()) {
            scriptStore.saveAll(entities)
        }
        stateStore.markMigrated()
        return entities.size
    }

    companion object {
        private const val TAG = "LegacyScriptMigrator"
    }
}
