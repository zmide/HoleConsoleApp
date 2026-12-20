package com.tzmax.xhole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ScriptAssetCacheDao {

    @Query("SELECT * FROM script_asset_cache WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): ScriptAssetCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScriptAssetCacheEntity)

    @Query("DELETE FROM script_asset_cache WHERE url = :url")
    suspend fun deleteByUrl(url: String)

    @Query("DELETE FROM script_asset_cache")
    suspend fun clearAll()
}
