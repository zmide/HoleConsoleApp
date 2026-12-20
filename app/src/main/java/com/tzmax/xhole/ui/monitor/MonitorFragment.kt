package com.tzmax.xhole.ui.monitor

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.R
import com.tzmax.xhole.core.bridge.WirelessAdbState
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.monitor.EndpointHealth
import com.tzmax.xhole.core.shizuku.ShizukuState
import com.tzmax.xhole.databinding.FragmentMonitorBinding
import com.tzmax.xhole.ui.MainViewModel
import com.tzmax.xhole.ui.exclusions.ExclusionRulesActivity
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
        binding.btnAdbPair.setOnClickListener { showWirelessPairingDialog() }
        binding.btnAdbDirect.setOnClickListener { showDirectAdbConnectDialog() }
        binding.btnAdbDisconnect.setOnClickListener { viewModel.disconnectWirelessAdb() }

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
            WirelessAdbState.PairingRequired -> "首次使用请先点击「无线配对」，在系统开发者选项 -> 无线调试中获取 6 位配对码"
            else -> viewModel.getBridgeSummary()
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

    private fun showWirelessPairingDialog() {
        val ctx = requireContext()
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etHost = EditText(ctx).apply {
            hint = "主机地址 (默认 127.0.0.1)"
            setText("127.0.0.1")
        }
        val etPort = EditText(ctx).apply {
            hint = "配对端口（自动探测中，也可手动填写）"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etCode = EditText(ctx).apply {
            hint = "6 位无线配对码"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        layout.addView(etHost)
        layout.addView(etPort)
        layout.addView(etCode)

        viewModel.startPairingPortDiscovery()
        val discoveryJob: Job = viewLifecycleOwner.lifecycleScope.launch {
            viewModel.discoveredPairingPort.collect { port ->
                if (port != null && etPort.text.isNullOrBlank()) {
                    etPort.setText(port.toString())
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("无线调试配对 (Android 11+)")
            .setMessage("请在「开发者选项 -> 无线调试 -> 使用配对码配对设备」中查看端口与 6 位配对码（建议分屏操作）。")
            .setView(layout)
            .setNeutralButton("打开开发者选项") { _, _ ->
                runCatching {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }.onFailure {
                    Toast.makeText(ctx, "无法直接跳转，请手动打开系统开发者选项", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("配对") { _, _ ->
                viewModel.pairWirelessAdb(
                    host = etHost.text?.toString().orEmpty(),
                    portRaw = etPort.text?.toString().orEmpty(),
                    code = etCode.text?.toString().orEmpty()
                )
            }
            .create()

        dialog.setOnDismissListener {
            discoveryJob.cancel()
            viewModel.stopPairingPortDiscovery()
        }
        dialog.show()
    }

    private fun showDirectAdbConnectDialog() {
        val ctx = requireContext()
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etHost = EditText(ctx).apply {
            hint = "主机地址 (默认 127.0.0.1)"
            setText("127.0.0.1")
        }
        val etPort = EditText(ctx).apply {
            hint = "ADB 端口（无线调试端口或 tcpip 5555）"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("5555")
        }
        layout.addView(etHost)
        layout.addView(etPort)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("直连 ADB 端口")
            .setView(layout)
            .setNegativeButton("取消", null)
            .setPositiveButton("连接") { _, _ ->
                viewModel.connectDirectAdb(
                    host = etHost.text?.toString().orEmpty(),
                    portRaw = etPort.text?.toString().orEmpty()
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
