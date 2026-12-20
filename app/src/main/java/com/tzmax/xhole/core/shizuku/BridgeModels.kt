package com.tzmax.xhole.core.shizuku

data class DevToolsSocketInfo(
    val socketName: String = "",
    val pid: Int? = null,
    val processName: String? = null
) {
    val displayName: String
        get() = when {
            !processName.isNullOrBlank() && pid != null -> "$processName (PID $pid)"
            !processName.isNullOrBlank() -> processName
            pid != null -> "$socketName (PID $pid)"
            else -> socketName
        }

    fun toAdbForwardCommand(port: Int = 9222): String =
        "adb forward tcp:$port localabstract:$socketName"
}

data class ForwardEntry(
    val localPort: Int = 0,
    val socketName: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class ForwardResultPayload(
    val success: Boolean = false,
    val localPort: Int = 0,
    val socketName: String = "",
    val errorMessage: String? = null
)

sealed interface ShizukuState {
    data object Unavailable : ShizukuState
    data object PermissionRequired : ShizukuState
    data object Binding : ShizukuState
    data class Connected(val uid: Int) : ShizukuState
    data class Error(val message: String) : ShizukuState
}
