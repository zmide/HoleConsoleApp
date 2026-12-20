package com.tzmax.xhole.core.userscript

import com.tzmax.userscript.bridge.ScriptValueStore
import com.tzmax.xhole.data.db.ScriptStorageDao
import com.tzmax.xhole.data.db.ScriptStorageEntity

class RoomScriptValueStore(
    private val dao: ScriptStorageDao,
    private val nowProvider: () -> Long = System::currentTimeMillis
) : ScriptValueStore {

    override suspend fun getAll(scriptId: String): Map<String, String> {
        return dao.getAllForScript(scriptId).associate { it.storageKey to it.valueJson }
    }

    override suspend fun get(scriptId: String, key: String): String? {
        return dao.getValue(scriptId, key)
    }

    override suspend fun set(scriptId: String, key: String, valueJson: String) {
        dao.upsert(
            ScriptStorageEntity(
                scriptId = scriptId,
                storageKey = key,
                valueJson = valueJson,
                updatedAt = nowProvider()
            )
        )
    }

    override suspend fun delete(scriptId: String, key: String) {
        dao.deleteKey(scriptId, key)
    }

    override suspend fun listKeys(scriptId: String): List<String> {
        return dao.listKeys(scriptId)
    }

    override suspend fun clear(scriptId: String) {
        dao.deleteAllForScript(scriptId)
    }
}
