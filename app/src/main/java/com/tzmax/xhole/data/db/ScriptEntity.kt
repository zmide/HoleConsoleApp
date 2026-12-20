package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.tzmax.userscript.model.UserScriptRunAt
import java.util.UUID

enum class ScriptRunAt {
    DOCUMENT_IDLE,
    DOCUMENT_START,
    DOCUMENT_BODY,
    DOCUMENT_END,
    CONTEXT_MENU;

    val requiresNewDocumentRegistration: Boolean
        get() = this == DOCUMENT_START || this == DOCUMENT_BODY || this == DOCUMENT_END

    val displayLabel: String
        get() = when (this) {
            DOCUMENT_START -> "document-start"
            DOCUMENT_BODY -> "document-body"
            DOCUMENT_END -> "document-end"
            DOCUMENT_IDLE -> "document-idle"
            CONTEXT_MENU -> "context-menu"
        }

    fun toUserScriptRunAt(): UserScriptRunAt = when (this) {
        DOCUMENT_START -> UserScriptRunAt.DOCUMENT_START
        DOCUMENT_BODY -> UserScriptRunAt.DOCUMENT_BODY
        DOCUMENT_END -> UserScriptRunAt.DOCUMENT_END
        DOCUMENT_IDLE -> UserScriptRunAt.DOCUMENT_IDLE
        CONTEXT_MENU -> UserScriptRunAt.CONTEXT_MENU
    }

    companion object {
        fun fromName(raw: String?): ScriptRunAt {
            if (raw.isNullOrBlank()) return DOCUMENT_IDLE
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }?.let { return it }
            return UserScriptRunAt.parse(raw)?.let { fromUserScriptRunAt(it) } ?: DOCUMENT_IDLE
        }

        fun fromUserScriptRunAt(runAt: UserScriptRunAt): ScriptRunAt = when (runAt) {
            UserScriptRunAt.DOCUMENT_START -> DOCUMENT_START
            UserScriptRunAt.DOCUMENT_BODY -> DOCUMENT_BODY
            UserScriptRunAt.DOCUMENT_END -> DOCUMENT_END
            UserScriptRunAt.DOCUMENT_IDLE -> DOCUMENT_IDLE
            UserScriptRunAt.CONTEXT_MENU -> CONTEXT_MENU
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
    val targetPackages: String = "",
    @ColumnInfo(name = "is_userscript", defaultValue = "0")
    val isUserScript: Boolean = false,
    val namespace: String? = null,
    val version: String? = null,
    val description: String? = null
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
