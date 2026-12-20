package com.tzmax.xhole.ui.monitor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.monitor.MonitorPhase
import com.tzmax.xhole.core.shizuku.ShizukuState
import com.tzmax.xhole.databinding.FragmentMonitorBinding
import com.tzmax.xhole.ui.ConnectionMode
import com.tzmax.xhole.ui.MainViewModel
import com.tzmax.xhole.ui.SocketItemUi
import kotlinx.coroutines.launch

class MonitorFragment : Fragment() {

    private var _binding: FragmentMonitorBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var socketAdapter: SocketListAdapter
    private lateinit var targetAdapter: TargetListAdapter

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
        binding.etHost.setText(viewModel.getSavedHost())
        binding.etPort.setText(viewModel.getSavedPort())
        binding.cbIncludeNonPage.isChecked = viewModel.getSavedIncludeNonPage()

        socketAdapter = SocketListAdapter(
            onToggleForward = { item -> handleToggleForward(item) },
            onCopySocket = { item ->
                copyToClipboard("socket", item.info.socketName, "已复制 Socket 名称: ${item.info.socketName}")
            },
            onCopyAdbCommand = { item ->
                val port = item.activeForward?.localPort ?: 9222
                val cmd = item.info.toAdbForwardCommand(port)
                copyToClipboard("adb_cmd", cmd, "已复制参考命令: $cmd")
            }
        )
        binding.rvSockets.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = socketAdapter
            addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        }

        targetAdapter = TargetListAdapter(
            onManualInject = { target -> showManualInjectDialog(target) }
        )
        binding.rvTargets.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = targetAdapter
            addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        }

        binding.toggleConnectionMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = if (checkedId == R.id.btn_mode_manual) {
                ConnectionMode.MANUAL_DIRECT
            } else {
                ConnectionMode.SHIZUKU_FORWARD
            }
            viewModel.setConnectionMode(mode)
        }

        binding.btnShizukuAction.setOnClickListener {
            when (viewModel.shizukuState.value) {
                ShizukuState.PermissionRequired -> viewModel.requestShizukuPermission()
                else -> viewModel.refreshShizuku()
            }
        }

        binding.btnScanSockets.setOnClickListener {
            viewModel.scanSockets()
        }

        binding.btnStopAllForwards.setOnClickListener {
            viewModel.stopAllForwards()
        }

        binding.btnToggleMonitor.setOnClickListener {
            if (viewModel.monitorState.value.isRunning) {
                viewModel.stopMonitor()
            } else {
                val host = binding.etHost.text?.toString().orEmpty()
                val port = binding.etPort.text?.toString().orEmpty()
                viewModel.startMonitor(
                    hostRaw = host,
                    portRaw = port,
                    includeNonPage = binding.cbIncludeNonPage.isChecked
                )
            }
        }

        binding.btnClearCache.setOnClickListener {
            viewModel.clearInjectionCache()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.connectionMode.collect { mode ->
                        val targetBtnId = if (mode == ConnectionMode.MANUAL_DIRECT) {
                            R.id.btn_mode_manual
                        } else {
                            R.id.btn_mode_shizuku
                        }
                        if (binding.toggleConnectionMode.checkedButtonId != targetBtnId) {
                            binding.toggleConnectionMode.check(targetBtnId)
                        }
                        binding.cardShizuku.visibility =
                            if (mode == ConnectionMode.SHIZUKU_FORWARD) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.shizukuState.collect { state -> renderShizukuState(state) }
                }

                launch {
                    viewModel.socketItems.collect { items ->
                        socketAdapter.submitList(items)
                        binding.tvSocketsEmpty.visibility =
                            if (items.isEmpty()) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.activeForwards.collect { forwards ->
                        binding.btnStopAllForwards.visibility =
                            if (forwards.isEmpty()) View.GONE else View.VISIBLE
                    }
                }

                launch {
                    viewModel.monitorState.collect { state ->
                        val isRunning = state.isRunning
                        binding.btnToggleMonitor.setText(
                            if (isRunning) R.string.action_stop_monitor else R.string.action_start_monitor
                        )
                        binding.etHost.isEnabled = !isRunning
                        binding.etPort.isEnabled = !isRunning
                        binding.cbIncludeNonPage.isEnabled = !isRunning

                        binding.tvMonitorStatus.text = state.statusMessage
                        val statusColor = when (state.phase) {
                            MonitorPhase.CONNECTED -> R.color.status_success
                            MonitorPhase.WAITING_PORT -> R.color.status_warning
                            MonitorPhase.ERROR -> R.color.status_error
                            MonitorPhase.IDLE -> R.color.badge_neutral
                        }
                        binding.tvMonitorStatus.setTextColor(
                            ContextCompat.getColor(requireContext(), statusColor)
                        )
                        binding.tvMonitorMetrics.text = getString(
                            R.string.notif_content_summary,
                            state.targets.size,
                            state.injectedCount,
                            state.failedCount
                        )

                        targetAdapter.submitList(state.targets)
                        binding.tvTargetsEmpty.visibility =
                            if (state.targets.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun renderShizukuState(state: ShizukuState) {
        val ctx = requireContext()
        val (badgeText, textColorRes, bgColorRes, detail, actionTextRes, scanEnabled) = when (state) {
            ShizukuState.Unavailable -> Tuple6(
                "未运行",
                R.color.status_error,
                R.color.status_error_bg,
                "未检测到 Shizuku 服务，请先在 Shizuku 应用中启动服务，或切换至“手动直连”模式",
                R.string.action_reconnect_shizuku,
                false
            )
            ShizukuState.PermissionRequired -> Tuple6(
                "未授权",
                R.color.status_warning,
                R.color.status_warning_bg,
                "Shizuku 已运行，请授予权限以读取可调试 WebView 并开启内置端口转发",
                R.string.action_request_permission,
                false
            )
            ShizukuState.Binding -> Tuple6(
                "连接中",
                R.color.status_warning,
                R.color.status_warning_bg,
                "正在绑定 Shizuku UserService 桥接进程...",
                R.string.action_reconnect_shizuku,
                false
            )
            is ShizukuState.Connected -> {
                val role = when (state.uid) {
                    0 -> "root (UID 0)"
                    2000 -> "shell (UID 2000)"
                    else -> "UID ${state.uid}"
                }
                Tuple6(
                    "已连接",
                    R.color.status_success,
                    R.color.status_success_bg,
                    "特权转发桥接已就绪 · $role（纯 Java LocalSocket 转发，无需外部 adb）",
                    R.string.action_reconnect_shizuku,
                    true
                )
            }
            is ShizukuState.Error -> Tuple6(
                "异常",
                R.color.status_error,
                R.color.status_error_bg,
                state.message,
                R.string.action_reconnect_shizuku,
                false
            )
        }

        binding.tvShizukuBadge.text = badgeText
        binding.tvShizukuBadge.setTextColor(ContextCompat.getColor(ctx, textColorRes))
        binding.tvShizukuBadge.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColorRes))
        binding.tvShizukuDetail.text = detail
        binding.btnShizukuAction.setText(actionTextRes)
        binding.btnScanSockets.isEnabled = scanEnabled
    }

    private fun handleToggleForward(item: SocketItemUi) {
        val active = item.activeForward
        if (active != null) {
            viewModel.stopForward(active.localPort)
        } else {
            val preferredPort = binding.etPreferredPort.text?.toString().orEmpty()
            viewModel.startForward(item.info.socketName, preferredPort) { boundPort ->
                if (_binding != null && !viewModel.monitorState.value.isRunning) {
                    binding.etHost.setText("127.0.0.1")
                    binding.etPort.setText(boundPort.toString())
                }
            }
        }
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

    private fun copyToClipboard(label: String, text: String, toastMessage: String) {
        val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(requireContext(), toastMessage, Toast.LENGTH_SHORT).show()
    }

    private data class Tuple6<A, B, C, D, E, F>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E,
        val sixth: F
    )
}
