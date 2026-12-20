package com.tzmax.xhole.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExecutionLogDao {

    @Query("SELECT * FROM execution_logs ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 300): Flow<List<ExecutionLogEntity>>

    @Query("SELECT * FROM execution_logs WHERE status = :status ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeByStatus(status: String, limit: Int = 300): Flow<List<ExecutionLogEntity>>

    @Insert
    suspend fun insert(log: ExecutionLogEntity): Long

    @Query(
        """
        DELETE FROM execution_logs
        WHERE id NOT IN (
            SELECT id FROM execution_logs ORDER BY timestamp DESC, id DESC LIMIT :maxRows
        )
        """
    )
    suspend fun trimToLimit(maxRows: Int = 500)

    @Query("DELETE FROM execution_logs")
    suspend fun clearAll()
}
