package com.tzmax.xhole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScriptDao {

    @Query("SELECT * FROM scripts ORDER BY updated_at DESC, created_at DESC")
    fun observeAll(): Flow<List<ScriptEntity>>

    @Query("SELECT * FROM scripts WHERE enabled = 1 ORDER BY updated_at DESC")
    fun observeEnabled(): Flow<List<ScriptEntity>>

    @Query("SELECT * FROM scripts WHERE enabled = 1 ORDER BY updated_at DESC")
    suspend fun getEnabledSnapshot(): List<ScriptEntity>

    @Query("SELECT DISTINCT group_name FROM scripts ORDER BY group_name ASC")
    fun observeGroups(): Flow<List<String>>

    @Query("SELECT DISTINCT group_name FROM scripts ORDER BY group_name ASC")
    suspend fun getGroupsSnapshot(): List<String>

    @Query("SELECT * FROM scripts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ScriptEntity?

    @Query("SELECT COUNT(*) FROM scripts")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(script: ScriptEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(scripts: List<ScriptEntity>)

    @Query("UPDATE scripts SET enabled = :enabled, updated_at = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM scripts WHERE id = :id")
    suspend fun deleteById(id: String)
}
