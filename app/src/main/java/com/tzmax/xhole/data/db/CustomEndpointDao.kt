package com.tzmax.xhole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomEndpointDao {

    @Query("SELECT * FROM custom_endpoints ORDER BY created_at DESC")
    fun observeAll(): Flow<List<CustomEndpointEntity>>

    @Query("SELECT * FROM custom_endpoints WHERE enabled = 1 ORDER BY created_at DESC")
    suspend fun getEnabledSnapshot(): List<CustomEndpointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(endpoint: CustomEndpointEntity)

    @Query("UPDATE custom_endpoints SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM custom_endpoints WHERE id = :id")
    suspend fun deleteById(id: String)
}
