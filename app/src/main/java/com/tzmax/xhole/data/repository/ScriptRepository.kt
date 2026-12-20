package com.tzmax.xhole.data.repository

import com.tzmax.xhole.data.db.ScriptDao
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptStorageDao
import kotlinx.coroutines.flow.Flow
import java.util.UUID

interface ScriptStore {
    fun observeAll(): Flow<List<ScriptEntity>>
    fun observeGroups(): Flow<List<String>>
    suspend fun getEnabledSnapshot(): List<ScriptEntity>
    suspend fun getGroupsSnapshot(): List<String>
    suspend fun getById(id: String): ScriptEntity?
    suspend fun save(script: ScriptEntity): ScriptEntity
    suspend fun saveAll(scripts: List<ScriptEntity>)
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun duplicate(id: String): ScriptEntity?
    suspend fun deleteById(id: String)
}

class ScriptRepository(
    private val dao: ScriptDao,
    private val storageDao: ScriptStorageDao? = null,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : ScriptStore {

    override fun observeAll(): Flow<List<ScriptEntity>> = dao.observeAll()

    override fun observeGroups(): Flow<List<String>> = dao.observeGroups()

    override suspend fun getEnabledSnapshot(): List<ScriptEntity> = dao.getEnabledSnapshot()

    override suspend fun getGroupsSnapshot(): List<String> = dao.getGroupsSnapshot()

    override suspend fun getById(id: String): ScriptEntity? = dao.getById(id)

    override suspend fun save(script: ScriptEntity): ScriptEntity {
        val now = nowProvider()
        val normalized = script.copy(
            name = script.name.trim(),
            urlRule = script.urlRule.trim(),
            groupName = script.groupName.trim().ifEmpty { ScriptEntity.DEFAULT_GROUP },
            author = script.author?.trim()?.takeIf { it.isNotEmpty() },
            website = script.website?.trim()?.takeIf { it.isNotEmpty() },
            excludeUrlRule = script.excludeUrlRule?.trim()?.takeIf { it.isNotEmpty() },
            targetPackages = script.targetPackageList.distinct().joinToString(","),
            updatedAt = now
        )
        dao.upsert(normalized)
        return normalized
    }

    override suspend fun saveAll(scripts: List<ScriptEntity>) {
        if (scripts.isEmpty()) return
        dao.upsertAll(scripts)
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id = id, enabled = enabled, updatedAt = nowProvider())
    }

    override suspend fun duplicate(id: String): ScriptEntity? {
        val existing = dao.getById(id) ?: return null
        val now = nowProvider()
        val copy = existing.copy(
            id = UUID.randomUUID().toString(),
            name = "${existing.name} (副本)",
            createdAt = now,
            updatedAt = now
        )
        dao.upsert(copy)
        return copy
    }

    override suspend fun deleteById(id: String) {
        dao.deleteById(id)
        storageDao?.deleteAllForScript(id)
    }
}
