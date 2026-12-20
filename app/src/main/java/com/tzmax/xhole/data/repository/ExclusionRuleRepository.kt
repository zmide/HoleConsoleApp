package com.tzmax.xhole.data.repository

import com.tzmax.xhole.data.db.ExclusionRuleDao
import com.tzmax.xhole.data.db.ExclusionRuleEntity
import com.tzmax.xhole.data.db.ExclusionRuleType
import kotlinx.coroutines.flow.Flow
import java.util.UUID

interface ExclusionRuleStore {
    fun observeAll(): Flow<List<ExclusionRuleEntity>>
    suspend fun getEnabledSnapshot(): List<ExclusionRuleEntity>
    suspend fun addOrUpdate(
        type: ExclusionRuleType,
        pattern: String,
        note: String? = null,
        enabled: Boolean = true
    ): ExclusionRuleEntity
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun deleteById(id: String)
    suspend fun deleteByTypeAndPattern(type: ExclusionRuleType, pattern: String)
}

class ExclusionRuleRepository(
    private val dao: ExclusionRuleDao,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : ExclusionRuleStore {

    override fun observeAll(): Flow<List<ExclusionRuleEntity>> = dao.observeAll()

    override suspend fun getEnabledSnapshot(): List<ExclusionRuleEntity> = dao.getEnabledSnapshot()

    override suspend fun addOrUpdate(
        type: ExclusionRuleType,
        pattern: String,
        note: String?,
        enabled: Boolean
    ): ExclusionRuleEntity {
        val cleanPattern = pattern.trim()
        require(cleanPattern.isNotEmpty()) { "Exclusion pattern cannot be blank" }
        val entity = ExclusionRuleEntity(
            id = UUID.randomUUID().toString(),
            ruleType = type.name,
            pattern = cleanPattern,
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            enabled = enabled,
            createdAt = nowProvider()
        )
        dao.upsert(entity)
        return entity
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        dao.setEnabled(id, enabled)
    }

    override suspend fun deleteById(id: String) {
        dao.deleteById(id)
    }

    override suspend fun deleteByTypeAndPattern(type: ExclusionRuleType, pattern: String) {
        dao.deleteByTypeAndPattern(type.name, pattern.trim())
    }
}
