package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "scripts",
    indices = [
        Index(value = ["group_name"]),
        Index(value = ["enabled"])
    ]
)
data class ScriptEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    @ColumnInfo(name = "url_rule")
    val urlRule: String,
    @ColumnInfo(name = "script_content")
    val scriptContent: String,
    @ColumnInfo(name = "group_name")
    val groupName: String = DEFAULT_GROUP,
    val enabled: Boolean = true,
    val author: String? = null,
    val website: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val DEFAULT_GROUP = "默认分组"
    }
}
