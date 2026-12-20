package com.tzmax.xhole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExclusionRuleDao {

    @Query("SELECT * FROM exclusion_rules ORDER BY created_at DESC")
    fun observeAll(): Flow<List<ExclusionRuleEntity>>

    @Query("SELECT * FROM exclusion_rules WHERE enabled = 1")
    suspend fun getEnabledSnapshot(): List<ExclusionRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: ExclusionRuleEntity)

    @Query("UPDATE exclusion_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM exclusion_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM exclusion_rules WHERE rule_type = :ruleType AND pattern = :pattern")
    suspend fun deleteByTypeAndPattern(ruleType: String, pattern: String)
}
