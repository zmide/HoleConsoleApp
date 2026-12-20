package com.tzmax.xhole.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.core.cdp.CdpEvalResult
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.monitor.MonitorConfig
import com.tzmax.xhole.core.monitor.MonitorState
import com.tzmax.xhole.core.shizuku.DevToolsSocketInfo
import com.tzmax.xhole.core.shizuku.ForwardEntry
import com.tzmax.xhole.core.shizuku.ShizukuState
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.service.MonitorForegroundService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ConnectionMode {
    SHIZUKU_FORWARD,
    MANUAL_DIRECT
}

enum class LogFilter {
    ALL,
    SUCCESS,
    JS_EXCEPTION,
    OTHER_ERROR
}

data class SocketItemUi(
    val info: DevToolsSocketInfo,
    val activeForward: ForwardEntry?
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app: HoleApplication = HoleApplication.from(application)
    private val container = app.container
    private val prefs = container.settingsPrefs

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val _connectionMode = MutableStateFlow(
        if (prefs.getString(KEY_CONNECTION_MODE, null) == ConnectionMode.MANUAL_DIRECT.name) {
            ConnectionMode.MANUAL_DIRECT
        } else {
            ConnectionMode.SHIZUKU_FORWARD
        }
    )
    val connectionMode: StateFlow<ConnectionMode> = _connectionMode.asStateFlow()

    private val _selectedGroup = MutableStateFlow<String?>(null)
    val selectedGroup: StateFlow<String?> = _selectedGroup.asStateFlow()

    private val _logFilter = MutableStateFlow(LogFilter.ALL)
    val logFilter: StateFlow<LogFilter> = _logFilter.asStateFlow()

    val shizukuState: StateFlow<ShizukuState> = container.shizukuBridgeManager.shizukuState
    val activeForwards: StateFlow<List<ForwardEntry>> = container.shizukuBridgeManager.activeForwards
    val monitorState: StateFlow<MonitorState> = container.monitorEngine.state

    val socketItems: StateFlow<List<SocketItemUi>> = combine(
        container.shizukuBridgeManager.sockets,
        container.shizukuBridgeManager.activeForwards
    ) { sockets, forwards ->
        val forwardBySocket = forwards.associateBy { it.socketName }
        sockets.map { info ->
            SocketItemUi(info = info, activeForward = forwardBySocket[info.socketName])
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allScripts: StateFlow<List<ScriptEntity>> = container.scriptRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val scriptGroups: StateFlow<List<String>> = container.scriptRepository.observeGroups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filteredScripts: StateFlow<List<ScriptEntity>> = combine(
        allScripts,
        _selectedGroup
    ) { scripts, group ->
        if (group == null) scripts else scripts.filter { it.groupName == group }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val filteredLogs: StateFlow<List<ExecutionLogEntity>> = combine(
        container.executionLogRepository.observeRecent(300),
        _logFilter
    ) { logs, filter ->
        when (filter) {
            LogFilter.ALL -> logs
            LogFilter.SUCCESS -> logs.filter { it.executionStatus == ExecutionStatus.SUCCESS }
            LogFilter.JS_EXCEPTION -> logs.filter { it.executionStatus == ExecutionStatus.JS_EXCEPTION }
            LogFilter.OTHER_ERROR -> logs.filter {
                it.executionStatus == ExecutionStatus.PROTOCOL_ERROR ||
                    it.executionStatus == ExecutionStatus.NETWORK_ERROR
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun getSavedHost(): String = prefs.getString(KEY_LAST_HOST, "127.0.0.1") ?: "127.0.0.1"
    fun getSavedPort(): String = prefs.getString(KEY_LAST_PORT, "") ?: ""
    fun getSavedIncludeNonPage(): Boolean = prefs.getBoolean(KEY_INCLUDE_NON_PAGE, false)

    fun setConnectionMode(mode: ConnectionMode) {
        _connectionMode.value = mode
        prefs.edit().putString(KEY_CONNECTION_MODE, mode.name).apply()
    }

    fun selectScriptGroup(group: String?) {
        _selectedGroup.value = group
    }

    fun selectLogFilter(filter: LogFilter) {
        _logFilter.value = filter
    }

    fun refreshShizuku() {
        container.shizukuBridgeManager.refreshStatus()
    }

    fun requestShizukuPermission() {
        val triggered = container.shizukuBridgeManager.requestPermission()
        if (!triggered) {
            emitToast("未检测到运行中的 Shizuku 服务，请先启动 Shizuku")
        }
    }

    fun scanSockets() {
        viewModelScope.launch {
            val result = container.shizukuBridgeManager.scanSockets()
            result.onSuccess { list ->
                emitToast(if (list.isEmpty()) "未发现正在运行的可调试进程" else "已扫描到 ${list.size} 个调试通道")
            }.onFailure { error ->
                emitToast("扫描失败: ${error.message}")
            }
        }
    }

    fun startForward(socketName: String, preferredPortText: String, onPortReady: (Int) -> Unit) {
        val preferredPort = if (preferredPortText.isBlank()) {
            0
        } else {
            val parsed = preferredPortText.trim().toIntOrNull()
            if (parsed == null || parsed !in 1..65535) {
                emitToast("转发端口必须在 1-65535 之间（留空则自动分配）")
                return
            }
            parsed
        }

        viewModelScope.launch {
            val result = container.shizukuBridgeManager.startForward(socketName, preferredPort)
            result.onSuccess { entry ->
                saveEndpoint("127.0.0.1", entry.localPort.toString())
                onPortReady(entry.localPort)
                emitToast("已转发至 127.0.0.1:${entry.localPort}")
            }.onFailure { error ->
                emitToast("启动转发失败: ${error.message}")
            }
        }
    }

    fun stopForward(localPort: Int) {
        viewModelScope.launch {
            val result = container.shizukuBridgeManager.stopForward(localPort)
            result.onSuccess {
                emitToast("已停止端口 $localPort 的转发")
            }.onFailure { error ->
                emitToast("停止转发失败: ${error.message}")
            }
        }
    }

    fun stopAllForwards() {
        viewModelScope.launch {
            val result = container.shizukuBridgeManager.stopAllForwards()
            result.onSuccess {
                emitToast("已停止全部内置端口转发")
            }.onFailure { error ->
                emitToast("停止转发失败: ${error.message}")
            }
        }
    }

    fun startMonitor(hostRaw: String, portRaw: String, includeNonPage: Boolean) {
        val host = hostRaw.trim().ifEmpty { "127.0.0.1" }
        val port = portRaw.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            emitToast("请输入有效端口号 (1-65535)")
            return
        }

        saveEndpoint(host, port.toString())
        prefs.edit().putBoolean(KEY_INCLUDE_NON_PAGE, includeNonPage).apply()

        MonitorForegroundService.start(
            app,
            MonitorConfig(
                host = host,
                port = port,
                includeNonPageTargets = includeNonPage
            )
        )
    }

    fun stopMonitor() {
        MonitorForegroundService.stop(app)
    }

    fun clearInjectionCache() {
        container.monitorEngine.clearInjectionCache()
        emitToast("已清空注入去重缓存，下次轮询将重新匹配注入")
    }

    fun injectManually(target: DevToolsTarget, script: ScriptEntity) {
        viewModelScope.launch {
            val result = container.monitorEngine.injectManually(target, script)
            val msg = when (result) {
                is CdpEvalResult.Success -> "注入成功: ${result.valuePreview.take(80)}"
                is CdpEvalResult.JsException -> "JS 执行异常: ${result.summary}"
                is CdpEvalResult.ProtocolError -> "CDP 协议错误: ${result.message}"
                is CdpEvalResult.NetworkError -> "通信失败: ${result.message}"
            }
            emitToast(msg)
        }
    }

    fun setScriptEnabled(scriptId: String, enabled: Boolean) {
        viewModelScope.launch {
            container.scriptRepository.setEnabled(scriptId, enabled)
        }
    }

    fun duplicateScript(scriptId: String) {
        viewModelScope.launch {
            val copy = container.scriptRepository.duplicate(scriptId)
            if (copy != null) {
                emitToast("已复制脚本：${copy.name}")
            }
        }
    }

    fun deleteScript(scriptId: String) {
        viewModelScope.launch {
            container.scriptRepository.deleteById(scriptId)
            emitToast("脚本已删除")
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            container.executionLogRepository.clearAll()
            emitToast("执行日志已清空")
        }
    }

    private fun saveEndpoint(host: String, port: String) {
        prefs.edit()
            .putString(KEY_LAST_HOST, host)
            .putString(KEY_LAST_PORT, port)
            .apply()
    }

    private fun emitToast(message: String) {
        _toastEvents.tryEmit(message)
    }

    companion object {
        private const val KEY_CONNECTION_MODE = "connection_mode"
        private const val KEY_LAST_HOST = "last_host"
        private const val KEY_LAST_PORT = "last_port"
        private const val KEY_INCLUDE_NON_PAGE = "include_non_page"
    }
}
