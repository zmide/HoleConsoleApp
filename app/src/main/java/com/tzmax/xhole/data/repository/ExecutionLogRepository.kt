package com.tzmax.xhole.data.repository

import com.tzmax.xhole.data.db.ExecutionLogDao
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import kotlinx.coroutines.flow.Flow

interface ExecutionLogStore {
    fun observeRecent(limit: Int = 300): Flow<List<ExecutionLogEntity>>
    fun observeByStatus(status: ExecutionStatus, limit: Int = 300): Flow<List<ExecutionLogEntity>>
    suspend fun record(log: ExecutionLogEntity)
    suspend fun clearAll()
}

class ExecutionLogRepository(
    private val dao: ExecutionLogDao,
    private val maxRetentionRows: Int = 500
) : ExecutionLogStore {

    override fun observeRecent(limit: Int): Flow<List<ExecutionLogEntity>> =
        dao.observeRecent(limit)

    override fun observeByStatus(status: ExecutionStatus, limit: Int): Flow<List<ExecutionLogEntity>> =
        dao.observeByStatus(status.name, limit)

    override suspend fun record(log: ExecutionLogEntity) {
        dao.insert(log)
        dao.trimToLimit(maxRetentionRows)
    }

    override suspend fun clearAll() {
        dao.clearAll()
    }
}
