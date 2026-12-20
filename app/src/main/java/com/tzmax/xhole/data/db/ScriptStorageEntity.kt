package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "script_storage",
    primaryKeys = ["script_id", "storage_key"],
    indices = [Index(value = ["script_id"])]
)
data class ScriptStorageEntity(
    @ColumnInfo(name = "script_id")
    val scriptId: String,
    @ColumnInfo(name = "storage_key")
    val storageKey: String,
    @ColumnInfo(name = "value_json")
    val valueJson: String,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
)
