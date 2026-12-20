package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

enum class ScriptRunAt {
    DOCUMENT_IDLE,
    DOCUMENT_START;

    companion object {
        fun fromName(raw: String?): ScriptRunAt {
            return entries.firstOrNull { it.name == raw } ?: DOCUMENT_IDLE
        }
    }
}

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
    val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "run_at", defaultValue = "'DOCUMENT_IDLE'")
    val runAt: String = ScriptRunAt.DOCUMENT_IDLE.name,
    @ColumnInfo(name = "exclude_url_rule")
    val excludeUrlRule: String? = null,
    @ColumnInfo(name = "target_packages", defaultValue = "''")
    val targetPackages: String = ""
) {
    val runAtMode: ScriptRunAt
        get() = ScriptRunAt.fromName(runAt)

    val targetPackageList: List<String>
        get() = targetPackages
            .split(',', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    companion object {
        const val DEFAULT_GROUP = "默认分组"
    }
}
