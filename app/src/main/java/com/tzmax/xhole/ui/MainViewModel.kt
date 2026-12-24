package com.tzmax.xhole.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.core.bridge.LanAdbEndpoint
import com.tzmax.xhole.core.bridge.PairingSubmitResult
import com.tzmax.xhole.core.bridge.WirelessAdbState
import com.tzmax.xhole.core.bridge.WirelessPairingUiState
import com.tzmax.xhole.core.bridge.usb.RemoteTcpIpResult
import com.tzmax.xhole.core.bridge.usb.UsbAdbDeviceInfo
import com.tzmax.xhole.core.bridge.usb.UsbAdbState
import com.tzmax.xhole.core.cdp.CdpEvalResult
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.monitor.GlobalMonitorState
import com.tzmax.xhole.core.shizuku.ShizukuState
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.CustomEndpointEntity
import com.tzmax.xhole.data.db.ExclusionRuleEntity
import com.tzmax.xhole.data.db.ExclusionRuleType
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.repository.MonitorPolicy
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

enum class LogFilter {
    ALL,
    SUCCESS,
    JS_EXCEPTION,
    OTHER_ERROR
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app: HoleApplication = HoleApplication.from(application)
    private val container = app.container

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val _selectedGroup = MutableStateFlow<String?>(null)
    val selectedGroup: StateFlow<String?> = _selectedGroup.asStateFlow()

    private val _logFilter = MutableStateFlow(LogFilter.ALL)
    val logFilter: StateFlow<LogFilter> = _logFilter.asStateFlow()

    val wirelessAdbState: StateFlow<WirelessAdbState> = container.wirelessAdbBridgeManager.state
    val usbAdbState: StateFlow<UsbAdbState> = container.usbAdbBridgeManager.state
    val usbAttachedDevices: StateFlow<List<UsbAdbDeviceInfo>> = container.usbAdbBridgeManager.attachedDevices
    val lanAdbEndpoints: StateFlow<List<LanAdbEndpoint>> = container.wirelessAdbBridgeManager.lanEndpoints
    val pairingUiState: StateFlow<WirelessPairingUiState> = container.wirelessPairingCoordinator.uiState
    val discoveredPairingPort: StateFlow<Int?> = container.wirelessAdbBridgeManager.discoveredPairingPort
    val shizukuState: StateFlow<ShizukuState> = container.shizukuBridgeManager.shizukuState
    val monitorPolicy: StateFlow<MonitorPolicy> = container.monitorPolicyRepository.policy
    val globalMonitorState: StateFlow<GlobalMonitorState> = container.multiMonitorEngine.state

    val customEndpoints: StateFlow<List<CustomEndpointEntity>> =
        container.customEndpointRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val exclusionRules: StateFlow<List<ExclusionRuleEntity>> =
        container.exclusionRuleRepository.observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    fun getBridgeSummary(): String = container.activeBridgeCoordinator.getActiveSummary()

    fun selectScriptGroup(group: String?) {
        _selectedGroup.value = group
    }

    fun selectLogFilter(filter: LogFilter) {
        _logFilter.value = filter
    }

    // ---- Wireless ADB ----

    fun startPairingPortDiscovery() {
        container.wirelessAdbBridgeManager.startPairingPortDiscovery()
    }

    fun stopPairingPortDiscovery() {
        container.wirelessAdbBridgeManager.stopPairingPortDiscovery()
    }

    fun pairWirelessAdb(host: String, portRaw: String, code: String) {
        val port = portRaw.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            emitToast("请输入有效配对端口 (1-65535)")
            return
        }
        viewModelScope.launch {
            val result = container.wirelessAdbBridgeManager.pair(host, port, code)
            result.onSuccess {
                emitToast("无线调试配对成功！正在自动连接...")
                autoConnectWirelessAdb()
            }.onFailure { error ->
                emitToast(error.message ?: "配对失败")
            }
        }
    }

    fun autoConnectWirelessAdb() {
        viewModelScope.launch {
            val result = container.wirelessAdbBridgeManager.autoConnect()
            result.onSuccess {
                emitToast("无线调试 ADB 已连接")
                container.multiMonitorEngine.triggerImmediateRefresh()
            }.onFailure { error ->
                emitToast(error.message ?: "自动连接失败")
            }
        }
    }

    fun connectDirectAdb(host: String, portRaw: String) {
        val port = portRaw.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            emitToast("请输入有效 ADB 端口 (1-65535)")
            return
        }
        viewModelScope.launch {
            val result = container.wirelessAdbBridgeManager.connectDirect(host, port)
            result.onSuccess {
                emitToast("已直连 ADB: ${host.trim().ifEmpty { "127.0.0.1" }}:$port")
                container.multiMonitorEngine.triggerImmediateRefresh()
            }.onFailure { error ->
                emitToast(error.message ?: "连接失败")
            }
        }
    }

    fun disconnectWirelessAdb() {
        viewModelScope.launch {
            container.wirelessAdbBridgeManager.disconnect()
            emitToast("已断开无线调试 ADB")
            container.multiMonitorEngine.triggerImmediateRefresh()
        }
    }

    // ---- Cross-Device LAN / Hotspot mDNS ----

    fun startLanDiscovery(ownerId: String) {
        container.wirelessAdbBridgeManager.startLanDiscovery(ownerId)
    }

    fun stopLanDiscovery(ownerId: String) {
        container.wirelessAdbBridgeManager.stopLanDiscovery(ownerId)
    }

    fun restartLanDiscovery() {
        container.wirelessAdbBridgeManager.restartLanDiscovery()
    }

    fun pairRemoteWirelessAdb(host: String, port: Int, code: String) {
        viewModelScope.launch {
            when (
                val result = container.wirelessPairingCoordinator.submitExplicit(
                    host = host,
                    portRaw = port.toString(),
                    codeRaw = code
                )
            ) {
                is PairingSubmitResult.Success -> emitToast(result.message)
                is PairingSubmitResult.Failure -> emitToast(result.message)
                PairingSubmitResult.Busy -> emitToast("配对正在进行中，请稍候...")
            }
        }
    }

    // ---- USB OTG ADB (Remote Android Device) ----

    fun refreshUsbDevices() {
        val list = container.usbAdbBridgeManager.refreshDevices()
        if (list.isEmpty()) {
            emitToast("未检测到 USB ADB 设备，请确认对方已开「USB 调试」且本机处于 OTG/主机模式")
        } else {
            emitToast("发现 ${list.size} 台 USB ADB 设备")
        }
    }

    fun connectUsbDevice(deviceId: Int? = null) {
        val result = container.usbAdbBridgeManager.requestConnect(deviceId)
        result.onFailure { error ->
            emitToast(error.message ?: "连接 USB 设备失败")
        }
    }

    fun disconnectUsbDevice() {
        viewModelScope.launch {
            container.usbAdbBridgeManager.disconnect()
            emitToast("已断开 USB ADB 设备")
            container.multiMonitorEngine.triggerImmediateRefresh()
        }
    }

    fun enableRemoteUsbTcpIp(port: Int = 5555, onResult: (Result<RemoteTcpIpResult>) -> Unit) {
        viewModelScope.launch {
            val result = container.usbAdbBridgeManager.enableRemoteTcpIp(port)
            onResult(result)
        }
    }

    // ---- Shizuku ----

    fun refreshShizuku() {
        container.shizukuBridgeManager.refreshStatus()
    }

    fun requestShizukuPermission() {
        val triggered = container.shizukuBridgeManager.requestPermission()
        if (!triggered) {
            emitToast("未检测到运行中的 Shizuku 服务，可使用免 Root 的「无线调试 ADB」通道")
        }
    }

    // ---- Monitor policy & global orchestrator ----

    fun setAutoDiscoverEnabled(enabled: Boolean) {
        container.monitorPolicyRepository.update { it.copy(autoDiscoverEnabled = enabled) }
        container.multiMonitorEngine.triggerImmediateRefresh()
    }

    fun setSkipInvisibleWebViews(skip: Boolean) {
        container.monitorPolicyRepository.update { it.copy(skipInvisibleWebViews = skip) }
    }

    fun setIncludeNonPageTargets(include: Boolean) {
        container.monitorPolicyRepository.update { it.copy(includeNonPageTargets = include) }
    }

    fun startGlobalMonitor() {
        MonitorForegroundService.start(app)
    }

    fun stopGlobalMonitor() {
        MonitorForegroundService.stop(app)
    }

    fun clearInjectionCache() {
        container.multiMonitorEngine.clearInjectionCache()
        emitToast("已清空注入去重缓存，下次轮询将重新匹配注入")
    }

    fun injectManually(target: DevToolsTarget, script: ScriptEntity) {
        viewModelScope.launch {
            val result = container.multiMonitorEngine.injectManually(target, script)
            val msg = when (result) {
                is CdpEvalResult.Success -> "注入成功: ${result.valuePreview.take(80)}"
                is CdpEvalResult.JsException -> "JS 执行异常: ${result.summary}"
                is CdpEvalResult.ProtocolError -> "CDP 协议错误: ${result.message}"
                is CdpEvalResult.NetworkError -> "通信失败: ${result.message}"
            }
            emitToast(msg)
        }
    }

    // ---- Custom Endpoints ----

    fun addCustomEndpoint(name: String, host: String, portRaw: String) {
        val port = portRaw.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            emitToast("请输入有效端口号 (1-65535)")
            return
        }
        viewModelScope.launch {
            runCatching {
                container.customEndpointRepository.addOrUpdate(name = name, host = host, port = port)
            }.onSuccess { ep ->
                emitToast("已添加自定义端口: ${ep.addressLabel}")
                container.multiMonitorEngine.triggerImmediateRefresh()
            }.onFailure { error ->
                emitToast("添加失败: ${error.message}")
            }
        }
    }

    fun setCustomEndpointEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            container.customEndpointRepository.setEnabled(id, enabled)
            container.multiMonitorEngine.triggerImmediateRefresh()
        }
    }

    fun deleteCustomEndpoint(id: String) {
        viewModelScope.launch {
            container.customEndpointRepository.deleteById(id)
            container.multiMonitorEngine.triggerImmediateRefresh()
            emitToast("已删除自定义端口")
        }
    }

    // ---- Quick Exclusion Actions from Monitor list ----

    fun quickToggleAppExclusion(packageName: String?, socketName: String?, currentlyExcluded: Boolean) {
        viewModelScope.launch {
            val type = if (!packageName.isNullOrBlank()) ExclusionRuleType.APP_PACKAGE else ExclusionRuleType.SOCKET_NAME
            val pattern = packageName?.takeIf { it.isNotBlank() } ?: socketName.orEmpty()
            if (pattern.isBlank()) return@launch

            if (currentlyExcluded) {
                container.exclusionRuleRepository.deleteByTypeAndPattern(type, pattern)
                emitToast("已取消排除: $pattern")
            } else {
                container.exclusionRuleRepository.addOrUpdate(
                    type = type,
                    pattern = pattern,
                    note = "来自监控列表一键屏蔽"
                )
                emitToast("已屏蔽: $pattern")
            }
            container.multiMonitorEngine.triggerImmediateRefresh()
        }
    }

    // ---- Scripts & Logs ----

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

    fun importUserScriptSource(rawSource: String, fallbackName: String = "导入的 UserScript") {
        if (rawSource.isBlank()) {
            emitToast("脚本内容为空")
            return
        }
        viewModelScope.launch {
            val entity = AppUserScriptAdapter.fromUserScriptSource(
                rawSource = rawSource,
                fallbackName = fallbackName
            )
            val saved = container.scriptRepository.save(entity)
            val doc = AppUserScriptAdapter.toDocument(saved)
            if (doc.parsed.usesAssets) {
                emitToast("已导入「${saved.name}」，正在预加载 @require/@resource 依赖...")
                val (okCount, failed) = container.userScriptEngine.assetResolver.refreshExternalAssets(doc)
                if (failed.isEmpty()) {
                    emitToast("「${saved.name}」依赖缓存完成 ($okCount 项)")
                } else {
                    emitToast("「${saved.name}」部分依赖拉取失败 (${failed.size} 项)")
                }
            } else {
                val tag = if (saved.isUserScript) "UserScript" else "脚本"
                emitToast("已导入$tag：${saved.name}")
            }
        }
    }

    fun importUserScriptFromUrl(rawUrl: String) {
        val url = rawUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            emitToast("请输入有效的 http:// 或 https:// 脚本地址")
            return
        }
        viewModelScope.launch {
            emitToast("正在下载 UserScript...")
            val result = container.scriptResourceFetcher.fetch(url, binary = false)
            result.onSuccess { asset ->
                val text = asset.text.orEmpty()
                if (text.isBlank()) {
                    emitToast("下载内容为空")
                } else {
                    val fileName = url.substringAfterLast('/').substringBefore('?').ifBlank { "远程 UserScript" }
                    importUserScriptSource(text, fallbackName = fileName)
                }
            }.onFailure { err ->
                emitToast("下载失败: ${err.message ?: err.javaClass.simpleName}")
            }
        }
    }

    fun refreshScriptAssets(script: ScriptEntity) {
        viewModelScope.launch {
            val doc = AppUserScriptAdapter.toDocument(script)
            if (!doc.parsed.usesAssets) {
                emitToast("该脚本未声明 @require 或 @resource")
                return@launch
            }
            emitToast("正在刷新「${script.name}」的外部依赖缓存...")
            val (okCount, failed) = container.userScriptEngine.assetResolver.refreshExternalAssets(doc)
            if (failed.isEmpty()) {
                emitToast("依赖缓存已刷新 ($okCount 项)")
            } else {
                emitToast("刷新完成：成功 $okCount 项，失败 ${failed.size} 项")
            }
        }
    }

    fun clearScriptStorage(script: ScriptEntity) {
        viewModelScope.launch {
            container.scriptValueStore.clear(script.id)
            emitToast("已清空「${script.name}」的 GM 存储数据")
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            container.executionLogRepository.clearAll()
            emitToast("执行日志已清空")
        }
    }

    private fun emitToast(message: String) {
        _toastEvents.tryEmit(message)
    }
}
