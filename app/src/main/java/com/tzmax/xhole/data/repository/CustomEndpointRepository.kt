package com.tzmax.xhole.data.repository

import com.tzmax.xhole.data.db.CustomEndpointDao
import com.tzmax.xhole.data.db.CustomEndpointEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

interface CustomEndpointStore {
    fun observeAll(): Flow<List<CustomEndpointEntity>>
    suspend fun getEnabledSnapshot(): List<CustomEndpointEntity>
    suspend fun addOrUpdate(name: String, host: String, port: Int, enabled: Boolean = true): CustomEndpointEntity
    suspend fun setEnabled(id: String, enabled: Boolean)
    suspend fun deleteById(id: String)
}

class CustomEndpointRepository(
    private val dao: CustomEndpointDao,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : CustomEndpointStore {

    override fun observeAll(): Flow<List<CustomEndpointEntity>> = dao.observeAll()

    override suspend fun getEnabledSnapshot(): List<CustomEndpointEntity> = dao.getEnabledSnapshot()

    override suspend fun addOrUpdate(
        name: String,
        host: String,
        port: Int,
        enabled: Boolean
    ): CustomEndpointEntity {
        val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        val cleanName = name.trim().ifEmpty { "$cleanHost:$port" }
        val entity = CustomEndpointEntity(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            host = cleanHost,
            port = port,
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
}
