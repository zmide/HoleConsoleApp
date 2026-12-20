package com.tzmax.xhole.core.userscript

import com.tzmax.userscript.bridge.FetchedAsset
import com.tzmax.userscript.bridge.ScriptAssetCache
import com.tzmax.xhole.data.db.ScriptAssetCacheDao
import com.tzmax.xhole.data.db.ScriptAssetCacheEntity

class RoomScriptAssetCache(
    private val dao: ScriptAssetCacheDao
) : ScriptAssetCache {

    override suspend fun get(url: String): FetchedAsset? {
        val entity = dao.getByUrl(url) ?: return null
        return FetchedAsset(
            url = entity.url,
            text = entity.contentText,
            bytesBase64 = entity.contentBase64,
            mimeType = entity.mimeType,
            fetchedAt = entity.fetchedAt
        )
    }

    override suspend fun put(asset: FetchedAsset) {
        dao.upsert(
            ScriptAssetCacheEntity(
                url = asset.url,
                contentText = asset.text,
                contentBase64 = asset.bytesBase64,
                mimeType = asset.mimeType,
                fetchedAt = asset.fetchedAt
            )
        )
    }

    override suspend fun delete(url: String) {
        dao.deleteByUrl(url)
    }

    override suspend fun clearAll() {
        dao.clearAll()
    }
}
