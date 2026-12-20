package com.tzmax.xhole.data.migration

import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.ScriptStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyScriptMigratorTest {

    private class InMemoryStateStore(private val json: String?) : LegacyMigrationStateStore {
        var migrated = false
        override fun isMigrated(): Boolean = migrated
        override fun markMigrated() {
            migrated = true
        }
        override fun readLegacyScriptJson(): String? = json
    }

    private class InMemoryScriptStore : ScriptStore {
        val items = mutableListOf<ScriptEntity>()
        override fun observeAll(): Flow<List<ScriptEntity>> = MutableStateFlow(items)
        override fun observeGroups(): Flow<List<String>> = MutableStateFlow(emptyList())
        override suspend fun getEnabledSnapshot(): List<ScriptEntity> = items.filter { it.enabled }
        override suspend fun getGroupsSnapshot(): List<String> = items.map { it.groupName }.distinct()
        override suspend fun getById(id: String): ScriptEntity? = items.firstOrNull { it.id == id }
        override suspend fun save(script: ScriptEntity): ScriptEntity {
            items.add(script)
            return script
        }
        override suspend fun saveAll(scripts: List<ScriptEntity>) {
            items.addAll(scripts)
        }
        override suspend fun setEnabled(id: String, enabled: Boolean) = Unit
        override suspend fun duplicate(id: String): ScriptEntity? = null
        override suspend fun deleteById(id: String) = Unit
    }

    @Test
    fun migrateIfNeeded_importsValidScriptsAndIsIdempotent() = runTest {
        val legacyJson = """
            [
              {
                "name": "Auto Fill",
                "urlRule": "https://example.com/*",
                "scriptContent": "console.log('hi')",
                "author": "tzmax",
                "website": "https://example.com"
              },
              {
                "name": "",
                "urlRule": "*",
                "scriptContent": "invalid-no-name"
              },
              null
            ]
        """.trimIndent()

        val stateStore = InMemoryStateStore(legacyJson)
        val scriptStore = InMemoryScriptStore()
        val migrator = LegacyScriptMigrator(stateStore, scriptStore)

        val migratedCount = migrator.migrateIfNeeded()
        assertEquals(1, migratedCount)
        assertTrue(stateStore.migrated)
        assertEquals(1, scriptStore.items.size)
        assertEquals("Auto Fill", scriptStore.items[0].name)
        assertEquals(ScriptEntity.DEFAULT_GROUP, scriptStore.items[0].groupName)
        assertTrue(scriptStore.items[0].enabled)

        // Second invocation must be a no-op
        assertEquals(0, migrator.migrateIfNeeded())
        assertEquals(1, scriptStore.items.size)
    }

    @Test
    fun migrateIfNeeded_handlesCorruptedOrNullJsonSafely() = runTest {
        for (badPayload in listOf(null, "", "null", "{not-an-array", "corrupted!!!")) {
            val stateStore = InMemoryStateStore(badPayload)
            val scriptStore = InMemoryScriptStore()
            val count = LegacyScriptMigrator(stateStore, scriptStore).migrateIfNeeded()
            assertEquals(0, count)
            assertTrue(stateStore.migrated)
            assertTrue(scriptStore.items.isEmpty())
        }
    }
}
