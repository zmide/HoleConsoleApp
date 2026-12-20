package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "script_asset_cache")
data class ScriptAssetCacheEntity(
    @PrimaryKey
    val url: String,
    @ColumnInfo(name = "content_text")
    val contentText: String? = null,
    @ColumnInfo(name = "content_base64")
    val contentBase64: String? = null,
    @ColumnInfo(name = "mime_type")
    val mimeType: String? = null,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long = System.currentTimeMillis()
)
