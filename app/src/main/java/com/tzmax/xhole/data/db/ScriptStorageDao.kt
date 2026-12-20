package com.tzmax.xhole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ScriptStorageDao {

    @Query("SELECT * FROM script_storage WHERE script_id = :scriptId")
    suspend fun getAllForScript(scriptId: String): List<ScriptStorageEntity>

    @Query("SELECT value_json FROM script_storage WHERE script_id = :scriptId AND storage_key = :key LIMIT 1")
    suspend fun getValue(scriptId: String, key: String): String?

    @Query("SELECT storage_key FROM script_storage WHERE script_id = :scriptId ORDER BY storage_key ASC")
    suspend fun listKeys(scriptId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ScriptStorageEntity)

    @Query("DELETE FROM script_storage WHERE script_id = :scriptId AND storage_key = :key")
    suspend fun deleteKey(scriptId: String, key: String)

    @Query("DELETE FROM script_storage WHERE script_id = :scriptId")
    suspend fun deleteAllForScript(scriptId: String)
}
