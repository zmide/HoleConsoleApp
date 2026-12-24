package com.tzmax.xhole.ui.monitor

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.R
import com.tzmax.xhole.core.bridge.LanAdbEndpoint
import com.tzmax.xhole.core.bridge.LanAdbServiceKind
import com.tzmax.xhole.core.bridge.PairingSessionPhase
import com.tzmax.xhole.core.bridge.WirelessAdbState
import com.tzmax.xhole.core.bridge.WirelessPairingUiState
import com.tzmax.xhole.core.bridge.usb.UsbAdbState
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.monitor.EndpointHealth
import com.tzmax.xhole.core.shizuku.ShizukuState
import com.tzmax.xhole.databinding.FragmentMonitorBinding
import com.tzmax.xhole.ui.MainViewModel
import com.tzmax.xhole.ui.exclusions.ExclusionRulesActivity
import com.tzmax.xhole.ui.pairing.WirelessPairingActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MonitorFragment : Fragment() {

    private var _binding: FragmentMonitorBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var customEndpointAdapter: CustomEndpointAdapter
    private lateinit var managedEndpointAdapter: ManagedEndpointAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMonitorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews()
        observeState()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun initViews() {
        customEndpointAdapter = CustomEndpointAdapter(
            onToggleEnabled = { ep, enabled -> viewModel.setCustomEndpointEnabled(ep.id, enabled) },
            onDelete = { ep -> viewModel.deleteCustomEndpoint(ep.id) }
        )
        binding.rvCustomEndpoints.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = customEndpointAdapter
            addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        }

        managedEndpointAdapter = ManagedEndpointAdapter(
            onQuickExclude = { endpoint ->
                viewModel.quickToggleAppExclusion(
                    packageName = endpoint.packageName,
                    socketName = endpoint.socketName,
                    currentlyExcluded = endpoint.health == EndpointHealth.EXCLUDED
                )
            },
            onManualInject = { target -> showManualInjectDialog(target) }
        )
        binding.rvLiveEndpoints.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = managedEndpointAdapter
        }

        // Wireless ADB buttons
        binding.btnAdbAutoConnect.setOnClickListener { viewModel.autoConnectWirelessAdb() }
        binding.btnAdbPair.setOnClickListener {
            startActivity(WirelessPairingActivity.createIntent(requireContext()))
        }
        binding.btnAdbDirect.setOnClickListener { showDirectAdbConnectDialog() }
        binding.btnAdbDisconnect.setOnClickListener { viewModel.disconnectWirelessAdb() }

        // USB OTG ADB buttons
        binding.btnUsbConnect.setOnClickListener { handleUsbConnectClick() }
        binding.btnUsbRefresh.setOnClickListener { viewModel.refreshUsbDevices() }
        binding.btnUsbDisconnect.setOnClickListener { viewModel.disconnectUsbDevice() }
        binding.btnUsbTcpip.setOnClickListener { handleEnableRemoteTcpIpClick() }

        // Shizuku button
        binding.btnShizukuAction.setOnClickListener {
            when (viewModel.shizukuState.value) {
                ShizukuState.PermissionRequired -> viewModel.requestShizukuPermission()
                else -> viewModel.refreshShizuku()
            }
        }

        // Global monitor policy controls
        binding.switchAutoDiscover.setOnCheckedChangeListener { _, checked ->
            viewModel.setAutoDiscoverEnabled(checked)
        }
        binding.cbSkipInvisibleWebview.setOnCheckedChangeListener { _, checked ->
            viewModel.setSkipInvisibleWebViews(checked)
        }
        binding.cbIncludeNonPage.setOnCheckedChangeListener { _, checked ->
            viewModel.setIncludeNonPageTargets(checked)
        }

        binding.btnToggleMonitor.setOnClickListener {
            if (viewModel.globalMonitorState.value.isRunning) {
                viewModel.stopGlobalMonitor()
            } else {
                viewModel.startGlobalMonitor()
            }
        }
        binding.btnClearCache.setOnClickListener { viewModel.clearInjectionCache() }
        binding.btnManageExclusions.setOnClickListener {
            startActivity(Intent(requireContext(), ExclusionRulesActivity::class.java))
        }
        binding.btnAddCustomPort.setOnClickListener { showAddCustomEndpointDialog() }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.wirelessAdbState.collect { state -> renderWirelessAdbState(state) }
                }

                launch {
                    viewModel.usbAdbState.collect { state -> renderUsbAdbState(state) }
                }

                launch {
                    viewModel.pairingUiState.collect { pairingState ->
                        renderPairingSessionHint(pairingState)
                    }
                }

                launch {
                    viewModel.shizukuState.collect { state -> renderShizukuState(state) }
                }

                launch {
                    viewModel.monitorPolicy.collect { policy ->
                        binding.switchAutoDiscover.setOnCheckedChangeListener(null)
                        binding.switchAutoDiscover.isChecked = policy.autoDiscoverEnabled
                        binding.switchAutoDiscover.setOnCheckedChangeListener { _, c ->
                            viewModel.setAutoDiscoverEnabled(c)
                        }

                        binding.cbSkipInvisibleWebview.setOnCheckedChangeListener(null)
                        binding.cbSkipInvisibleWebview.isChecked = policy.skipInvisibleWebViews
                        binding.cbSkipInvisibleWebview.setOnCheckedChangeListener { _, c ->
                            viewModel.setSkipInvisibleWebViews(c)
                        }

                        binding.cbIncludeNonPage.setOnCheckedChangeListener(null)
                        binding.cbIncludeNonPage.isChecked = policy.includeNonPageTargets
                        binding.cbIncludeNonPage.setOnCheckedChangeListener { _, c ->
                            viewModel.setIncludeNonPageTargets(c)
                        }
                    }
                }

                launch {
                    viewModel.exclusionRules.collect { rules ->
                        val enabledCount = rules.count { it.enabled }
                        binding.btnManageExclusions.text =
                            getString(R.string.action_manage_exclusions, enabledCount)
                    }
                }

                launch {
                    viewModel.customEndpoints.collect { list ->
                        customEndpointAdapter.submitList(list)
                        binding.tvCustomEndpointsEmpty.visibility =
                            if (list.isEmpty()) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.globalMonitorState.collect { state ->
                        binding.btnToggleMonitor.setText(
                            if (state.isRunning) R.string.action_stop_monitor else R.string.action_start_monitor
                        )
                        binding.tvMonitorStatus.text = state.summaryMessage
                        val statusColor = when {
                            !state.isRunning -> R.color.badge_neutral
                            state.activeEndpointCount > 0 -> R.color.status_success
                            else -> R.color.status_warning
                        }
                        binding.tvMonitorStatus.setTextColor(
                            ContextCompat.getColor(requireContext(), statusColor)
                        )
                        val bridgeText = state.activeBridgeName ?: getString(R.string.notif_bridge_custom_only)
                        binding.tvMonitorMetrics.text = getString(
                            R.string.notif_global_summary,
                            bridgeText,
                            state.injectedCount,
                            state.failedCount
                        )

                        managedEndpointAdapter.submitList(state.endpoints)
                        binding.tvLiveEndpointsEmpty.visibility =
                            if (state.endpoints.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun renderWirelessAdbState(state: WirelessAdbState) {
        val ctx = requireContext()
        val (badge, textColor, bgColor, showDisconnect) = when (state) {
            WirelessAdbState.Disconnected -> Quad("未连接", R.color.badge_neutral, R.color.badge_neutral_bg, false)
            WirelessAdbState.Pairing -> Quad("配对中", R.color.status_warning, R.color.status_warning_bg, false)
            WirelessAdbState.Connecting -> Quad("连接中", R.color.status_warning, R.color.status_warning_bg, false)
            WirelessAdbState.PairingRequired -> Quad("需先配对", R.color.status_warning, R.color.status_warning_bg, false)
            is WirelessAdbState.Connected -> Quad("ADB 已连接", R.color.status_success, R.color.status_success_bg, true)
            is WirelessAdbState.Error -> Quad("异常", R.color.status_error, R.color.status_error_bg, false)
        }

        binding.tvAdbBadge.text = badge
        binding.tvAdbBadge.setTextColor(ContextCompat.getColor(ctx, textColor))
        binding.tvAdbBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))
        binding.btnAdbAutoConnect.visibility = if (showDisconnect) View.GONE else View.VISIBLE
        binding.btnAdbDisconnect.visibility = if (showDisconnect) View.VISIBLE else View.GONE
        binding.tvBridgeSummary.text = when (state) {
            is WirelessAdbState.Error -> "无线调试异常：${state.message}"
            WirelessAdbState.PairingRequired -> "首次使用请先点击「无线配对」，支持通知栏直接回复或悬浮窗输入 6 位配对码"
            else -> viewModel.getBridgeSummary()
        }
        renderPairingSessionHint(viewModel.pairingUiState.value)
    }

    private fun renderPairingSessionHint(pairingState: WirelessPairingUiState) {
        if (!pairingState.isServiceRunning) {
            binding.btnAdbPair.setText(R.string.action_adb_pair)
            return
        }
        binding.btnAdbPair.text = "配对中"
        if (viewModel.wirelessAdbState.value !is WirelessAdbState.Connected) {
            binding.tvBridgeSummary.text = when (val phase = pairingState.phase) {
                is PairingSessionPhase.ServiceFound ->
                    "配对助手运行中：已发现端口 ${phase.service.port}，请在通知栏或悬浮窗输入 6 位配对码"
                is PairingSessionPhase.Pairing ->
                    "正在校验配对码 (${phase.host}:${phase.port})..."
                is PairingSessionPhase.PairedConnecting ->
                    "配对成功，正在自动连接无线调试 ADB..."
                else ->
                    "配对助手运行中：正在搜索本机无线调试配对服务（可在通知栏或悬浮窗输入配对码）"
            }
        }
    }

    private fun renderShizukuState(state: ShizukuState) {
        val ctx = requireContext()
        val (badge, textColor, bgColor, detail, actionRes) = when (state) {
            ShizukuState.Unavailable -> Quint(
                "未运行",
                R.color.badge_neutral,
                R.color.badge_neutral_bg,
                "未运行（非 Root 设备推荐直接使用上方无线调试 ADB）",
                R.string.action_reconnect_shizuku
            )
            ShizukuState.PermissionRequired -> Quint(
                "未授权",
                R.color.status_warning,
                R.color.status_warning_bg,
                "点击授权以启用 Shizuku 通道",
                R.string.action_request_permission
            )
            ShizukuState.Binding -> Quint(
                "连接中",
                R.color.status_warning,
                R.color.status_warning_bg,
                "正在绑定 UserService...",
                R.string.action_reconnect_shizuku
            )
            is ShizukuState.Connected -> {
                val role = if (state.uid == 0) "Root (UID 0) 直连就绪" else "Shell (UID ${state.uid}) 已就绪"
                Quint("已连接", R.color.status_success, R.color.status_success_bg, role, R.string.action_reconnect_shizuku)
            }
            is ShizukuState.Error -> Quint(
                "异常",
                R.color.status_error,
                R.color.status_error_bg,
                state.message,
                R.string.action_reconnect_shizuku
            )
        }

        binding.tvShizukuBadge.text = badge
        binding.tvShizukuBadge.setTextColor(ContextCompat.getColor(ctx, textColor))
        binding.tvShizukuBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))
        binding.tvShizukuDetail.text = detail
        binding.btnShizukuAction.setText(actionRes)
        binding.tvBridgeSummary.text = viewModel.getBridgeSummary()
    }

    private fun renderUsbAdbState(state: UsbAdbState) {
        val ctx = requireContext()
        val (badge, textColor, bgColor, detail, isConnected) = when (state) {
            UsbAdbState.NoDevice -> Quint(
                "未插入",
                R.color.badge_neutral,
                R.color.badge_neutral_bg,
                "通过 OTG/C-to-C 线连接开启「USB 调试」的另一台 Android 设备（支持 Android 5–16；OPPO/vivo 主控需先在系统设置开启 OTG）",
                false
            )
            is UsbAdbState.DeviceAvailable -> {
                val names = state.devices.joinToString("、") { it.displayTitle }
                Quint(
                    "发现 ${state.devices.size} 台",
                    R.color.status_warning,
                    R.color.status_warning_bg,
                    "检测到 USB ADB 设备：$names，点击「连接 USB」建立调试通道",
                    false
                )
            }
            is UsbAdbState.RequestingPermission -> Quint(
                "请求授权",
                R.color.status_warning,
                R.color.status_warning_bg,
                "请在系统弹窗中点击「确定」授予 USB 访问权限 (${state.device.displayTitle})",
                false
            )
            is UsbAdbState.Connecting -> Quint(
                "握手中",
                R.color.status_warning,
                R.color.status_warning_bg,
                "正在与 ${state.deviceLabel} 建立 USB ADB 连接…",
                false
            )
            is UsbAdbState.AwaitingDeviceAuthorization -> Quint(
                "等待对方允许",
                R.color.status_warning,
                R.color.status_warning_bg,
                "请在被调试设备「${state.deviceLabel}」屏幕上点击「允许 USB 调试」（建议勾选始终允许）",
                false
            )
            is UsbAdbState.Connected -> {
                val serialPart = state.device.serialNumber?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                Quint(
                    "USB 已连接",
                    R.color.status_success,
                    R.color.status_success_bg,
                    "已连接「${state.device.modelLabel}$serialPart」，将优先自动发现并监控该设备的 Chrome / WebView",
                    true
                )
            }
            is UsbAdbState.Error -> Quint(
                "异常",
                R.color.status_error,
                R.color.status_error_bg,
                state.message,
                false
            )
        }

        binding.tvUsbBadge.text = badge
        binding.tvUsbBadge.setTextColor(ContextCompat.getColor(ctx, textColor))
        binding.tvUsbBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))
        binding.tvUsbDetail.text = detail

        val busy = state is UsbAdbState.Connecting ||
            state is UsbAdbState.RequestingPermission ||
            state is UsbAdbState.AwaitingDeviceAuthorization
        binding.btnUsbConnect.visibility = if (isConnected) View.GONE else View.VISIBLE
        binding.btnUsbRefresh.visibility = if (isConnected) View.GONE else View.VISIBLE
        binding.btnUsbConnect.isEnabled = !busy
        binding.btnUsbDisconnect.visibility = if (isConnected) View.VISIBLE else View.GONE
        binding.btnUsbTcpip.visibility = if (isConnected) View.VISIBLE else View.GONE

        binding.tvBridgeSummary.text = viewModel.getBridgeSummary()
        renderPairingSessionHint(viewModel.pairingUiState.value)
    }

    private fun handleUsbConnectClick() {
        val devices = viewModel.usbAttachedDevices.value
        if (devices.size <= 1) {
            viewModel.connectUsbDevice(devices.firstOrNull()?.deviceId)
            return
        }
        val items = devices.map { dev ->
            val perm = if (dev.hasPermission) " [已授权]" else ""
            "${dev.displayTitle}$perm"
        }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("选择要连接的 USB 设备")
            .setItems(items) { _, which ->
                devices.getOrNull(which)?.let { selected ->
                    viewModel.connectUsbDevice(selected.deviceId)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handleEnableRemoteTcpIpClick() {
        val ctx = requireContext()
        Toast.makeText(ctx, "正在为对方设备开启 tcpip:5555…", Toast.LENGTH_SHORT).show()
        viewModel.enableRemoteUsbTcpIp(5555) { result ->
            if (!isAdded) return@enableRemoteUsbTcpIp
            result.onSuccess { info ->
                val ip = info.ipAddress
                val msg = if (!ip.isNullOrBlank()) {
                    "已通过 USB 为对方设备开启无线调试端口 5555。\n\n检测到对方局域网 IP：$ip:5555\n现在可以拔掉 USB 线，点击下方「立即无线直连」继续调试。"
                } else {
                    "已向对方设备下发 tcpip:5555（${info.rawOutput.ifBlank { "完成" }}）。\n未自动读取到对方 Wi-Fi IP，请确认两台手机在同一 Wi-Fi 后点击「局域网/直连」手动连接。"
                }
                val builder = MaterialAlertDialogBuilder(ctx)
                    .setTitle("已开启对方无线端口 5555")
                    .setMessage(msg)
                    .setNegativeButton("关闭", null)
                if (!ip.isNullOrBlank()) {
                    builder.setPositiveButton("断开 USB 并无线直连") { _, _ ->
                        viewModel.disconnectUsbDevice()
                        viewModel.connectDirectAdb(ip, info.port.toString())
                    }
                }
                builder.show()
            }.onFailure { err ->
                Toast.makeText(ctx, "开启 5555 失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showDirectAdbConnectDialog() {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
        }

        val tvLanTitle = TextView(ctx).apply {
            text = "局域网 / 热点自动发现的设备（点击连接或配对）"
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvLanEmpty = TextView(ctx).apply {
            text = "正在通过 mDNS 扫描同一 Wi-Fi / 热点下的 Android 无线调试设备…"
            textSize = 12f
            setPadding(0, 8, 0, 12)
        }
        val lanListContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val tvManualTitle = TextView(ctx).apply {
            text = "手动直连指定 IP 与端口"
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 16, 0, 4)
        }
        val etHost = EditText(ctx).apply {
            hint = "主机地址（本机 127.0.0.1 或对方局域网 IP）"
            setText("127.0.0.1")
        }
        val etPort = EditText(ctx).apply {
            hint = "ADB 端口（无线调试端口或 tcpip 5555）"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("5555")
        }

        root.addView(tvLanTitle)
        root.addView(tvLanEmpty)
        root.addView(lanListContainer)
        root.addView(tvManualTitle)
        root.addView(etHost)
        root.addView(etPort)

        val scroll = ScrollView(ctx).apply { addView(root) }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("局域网发现 / 直连 ADB")
            .setView(scroll)
            .setNeutralButton("刷新扫描", null)
            .setNegativeButton("取消", null)
            .setPositiveButton("手动连接") { _, _ ->
                viewModel.connectDirectAdb(
                    host = etHost.text?.toString().orEmpty(),
                    portRaw = etPort.text?.toString().orEmpty()
                )
            }
            .create()

        val ownerId = "monitor_lan_dialog"
        viewModel.startLanDiscovery(ownerId)
        val lanJob: Job = viewLifecycleOwner.lifecycleScope.launch {
            viewModel.lanAdbEndpoints.collect { endpoints ->
                lanListContainer.removeAllViews()
                tvLanEmpty.visibility = if (endpoints.isEmpty()) View.VISIBLE else View.GONE
                endpoints.forEach { ep ->
                    val rowBtn = MaterialButton(
                        ctx,
                        null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle
                    ).apply {
                        val scopeTag = if (ep.isLocalDevice) "本机" else "局域网"
                        val actionHint = if (ep.kind == LanAdbServiceKind.TLS_PAIRING) "点此配对" else "点此连接"
                        text = "[$scopeTag] ${ep.addressLabel} · ${ep.kind.label}（$actionHint）"
                        textSize = 12f
                        isAllCaps = false
                        setOnClickListener {
                            dialog.dismiss()
                            if (ep.kind == LanAdbServiceKind.TLS_PAIRING) {
                                showRemotePairingCodeDialog(ep)
                            } else {
                                viewModel.connectDirectAdb(ep.host, ep.port.toString())
                            }
                        }
                    }
                    lanListContainer.addView(rowBtn)
                }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener {
                viewModel.restartLanDiscovery()
                Toast.makeText(ctx, "正在重新扫描局域网 ADB 设备…", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.setOnDismissListener {
            lanJob.cancel()
            viewModel.stopLanDiscovery(ownerId)
        }
        dialog.show()
    }

    private fun showRemotePairingCodeDialog(endpoint: LanAdbEndpoint) {
        val ctx = requireContext()
        val etCode = EditText(ctx).apply {
            hint = "输入对方屏幕显示的 6 位配对码"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 8)
            addView(etCode)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("与 ${endpoint.addressLabel} 无线配对")
            .setMessage("输入目标设备无线调试弹窗中的 6 位配对码，配对成功后将自动搜索并连接该设备。")
            .setView(container)
            .setNegativeButton("取消", null)
            .setPositiveButton("配对并连接") { _, _ ->
                viewModel.pairRemoteWirelessAdb(
                    host = endpoint.host,
                    port = endpoint.port,
                    code = etCode.text?.toString().orEmpty()
                )
            }
            .show()
    }

    private fun showAddCustomEndpointDialog() {
        val ctx = requireContext()
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etName = EditText(ctx).apply {
            hint = "备注名称（可选，如：本地 Chrome）"
        }
        val etHost = EditText(ctx).apply {
            hint = "主机地址 (默认 127.0.0.1)"
            setText("127.0.0.1")
        }
        val etPort = EditText(ctx).apply {
            hint = "CDP 调试端口 (1-65535，如 9222)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(etName)
        layout.addView(etHost)
        layout.addView(etPort)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("添加自定义调试端口")
            .setView(layout)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                viewModel.addCustomEndpoint(
                    name = etName.text?.toString().orEmpty(),
                    host = etHost.text?.toString().orEmpty(),
                    portRaw = etPort.text?.toString().orEmpty()
                )
            }
            .show()
    }

    private fun showManualInjectDialog(target: DevToolsTarget) {
        val scripts = viewModel.allScripts.value
        if (scripts.isEmpty()) {
            Toast.makeText(requireContext(), "暂无可注入脚本，请先在“脚本”页添加", Toast.LENGTH_SHORT).show()
            return
        }
        val names = scripts.map { script ->
            val prefix = if (script.enabled) "" else "[已停用] "
            "$prefix${script.name} (${script.groupName})"
        }.toTypedArray()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("选择脚本手动注入")
            .setItems(names) { _, which ->
                scripts.getOrNull(which)?.let { selected ->
                    viewModel.injectManually(target, selected)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
    private data class Quint<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
