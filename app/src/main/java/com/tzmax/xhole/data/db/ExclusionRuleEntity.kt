package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

enum class ExclusionRuleType {
    APP_PACKAGE,
    SOCKET_NAME,
    TARGET_URL;

    companion object {
        fun fromName(raw: String?): ExclusionRuleType {
            return entries.firstOrNull { it.name == raw } ?: APP_PACKAGE
        }
    }
}

@Entity(
    tableName = "exclusion_rules",
    indices = [
        Index(value = ["rule_type"]),
        Index(value = ["rule_type", "pattern"], unique = true)
    ]
)
data class ExclusionRuleEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "rule_type")
    val ruleType: String,
    val pattern: String,
    val note: String? = null,
    val enabled: Boolean = true,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
) {
    val type: ExclusionRuleType
        get() = ExclusionRuleType.fromName(ruleType)
}
