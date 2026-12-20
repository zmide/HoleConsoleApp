package com.tzmax.xhole.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ExecutionStatus {
    SUCCESS,
    JS_EXCEPTION,
    PROTOCOL_ERROR,
    NETWORK_ERROR;

    companion object {
        fun fromName(raw: String?): ExecutionStatus {
            return entries.firstOrNull { it.name == raw } ?: NETWORK_ERROR
        }
    }
}

@Entity(
    tableName = "execution_logs",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["status"])
    ]
)
data class ExecutionLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "script_id")
    val scriptId: String?,
    @ColumnInfo(name = "script_name")
    val scriptName: String,
    @ColumnInfo(name = "target_id")
    val targetId: String,
    @ColumnInfo(name = "target_title")
    val targetTitle: String,
    @ColumnInfo(name = "target_url")
    val targetUrl: String,
    val status: String,
    val output: String?,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long
) {
    val executionStatus: ExecutionStatus
        get() = ExecutionStatus.fromName(status)
}
