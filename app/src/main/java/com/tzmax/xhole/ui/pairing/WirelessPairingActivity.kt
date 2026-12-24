package com.tzmax.xhole.ui.pairing

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.R
import com.tzmax.xhole.core.bridge.LanAdbEndpoint
import com.tzmax.xhole.core.bridge.LanAdbServiceKind
import com.tzmax.xhole.core.bridge.PairingSessionPhase
import com.tzmax.xhole.core.bridge.PairingSubmitResult
import com.tzmax.xhole.core.bridge.WirelessPairingUiState
import com.tzmax.xhole.databinding.ActivityWirelessPairingBinding
import com.tzmax.xhole.service.WirelessPairingService
import kotlinx.coroutines.launch

/**
 * Dedicated Shizuku-style Wireless ADB Pairing Center supporting multiple input methods
 * without forcing the user to leave Android Settings' pairing code dialog:
 * 1. Notification Bar Direct Reply (RemoteInput + background mDNS discovery)
 * 2. Draggable Floating Overlay Window (focus-free numeric keypad + optional IME)
 * 3. Quick Settings Tile
 * 4. Manual / Split-screen / LAN remote pairing form
 */
class WirelessPairingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWirelessPairingBinding
    private val container by lazy { HoleApplication.from(this).container }

    private var pendingStartNotificationAfterGrant: Boolean = false
    private var lastAutoFilledManualPort: Int? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshPermissionBadges()
        if (granted) {
            if (pendingStartNotificationAfterGrant) {
                pendingStartNotificationAfterGrant = false
                startNotificationPairingAndOpenSettings()
            } else {
                Toast.makeText(this, "通知权限已开启", Toast.LENGTH_SHORT).show()
            }
        } else {
            pendingStartNotificationAfterGrant = false
            Toast.makeText(
                this,
                "未授予通知权限，可前往系统设置开启或直接使用悬浮窗配对",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityWirelessPairingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdgeInsets()
        initViews()
        observeState()
    }

    override fun onStart() {
        super.onStart()
        container.wirelessAdbBridgeManager.startPairingPortDiscovery(ACTIVITY_DISCOVERY_OWNER)
        container.wirelessAdbBridgeManager.startLanDiscovery(ACTIVITY_LAN_DISCOVERY_OWNER)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionBadges()
    }

    override fun onStop() {
        super.onStop()
        container.wirelessAdbBridgeManager.stopPairingPortDiscovery(ACTIVITY_DISCOVERY_OWNER)
        container.wirelessAdbBridgeManager.stopLanDiscovery(ACTIVITY_LAN_DISCOVERY_OWNER)
    }

    private fun applyEdgeToEdgeInsets() {
        val initialToolbarTop = binding.toolbarWirelessPairing.paddingTop
        val initialScrollBottom = binding.scrollWirelessPairing.paddingBottom
        val initialLeft = binding.root.paddingLeft
        val initialRight = binding.root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = initialLeft + bars.left,
                right = initialRight + bars.right
            )
            binding.toolbarWirelessPairing.updatePadding(top = initialToolbarTop + bars.top)
            binding.scrollWirelessPairing.updatePadding(bottom = initialScrollBottom + bars.bottom)
            windowInsets
        }
    }

    private fun initViews() {
        binding.toolbarWirelessPairing.setNavigationOnClickListener { finish() }

        binding.cardAndroidVersionWarning.visibility =
            if (WirelessSettingsNavigator.isAndroid11OrAbove()) View.GONE else View.VISIBLE

        binding.btnOpenDevOptions.setOnClickListener {
            openDeveloperOptionsWithFeedback()
        }

        binding.btnStopPairingService.setOnClickListener {
            WirelessPairingService.stop(this)
            Toast.makeText(this, "已停止无线配对服务", Toast.LENGTH_SHORT).show()
        }

        binding.btnPairingDoneBack.setOnClickListener {
            WirelessPairingService.stop(this)
            finish()
        }

        // Method 1: Notification Bar Direct Reply
        binding.btnGrantNotifPerm.setOnClickListener {
            requestOrOpenNotificationPermission(startPairingOnGrant = false)
        }

        binding.btnStartNotifPairing.setOnClickListener {
            if (!WirelessSettingsNavigator.arePairingNotificationsEnabled(this)) {
                requestOrOpenNotificationPermission(startPairingOnGrant = true)
            } else {
                startNotificationPairingAndOpenSettings()
            }
        }

        binding.btnRestartMdns.setOnClickListener {
            WirelessPairingService.restartDiscovery(this)
            Toast.makeText(this, "正在重新探测本机配对端口...", Toast.LENGTH_SHORT).show()
        }

        // Method 2: Floating Overlay Window
        binding.btnGrantOverlayPerm.setOnClickListener {
            val opened = WirelessSettingsNavigator.openOverlayPermissionSettings(this)
            if (!opened) {
                Toast.makeText(this, "无法自动打开悬浮窗权限设置，请手动在系统权限管理中授予", Toast.LENGTH_LONG).show()
            }
        }

        binding.btnOverlayAndSettings.setOnClickListener {
            if (!WirelessSettingsNavigator.canDrawOverlays(this)) {
                WirelessSettingsNavigator.openOverlayPermissionSettings(this)
                return@setOnClickListener
            }
            val alreadyFound = container.wirelessPairingCoordinator.uiState.value.discoveredService != null
            WirelessPairingService.showOverlay(
                context = this,
                startMinimized = !alreadyFound
            )
            openDeveloperOptionsWithFeedback()
        }

        binding.btnToggleOverlay.setOnClickListener {
            if (!WirelessSettingsNavigator.canDrawOverlays(this)) {
                WirelessSettingsNavigator.openOverlayPermissionSettings(this)
                return@setOnClickListener
            }
            val currentlyVisible = container.wirelessPairingCoordinator.uiState.value.isOverlayVisible
            if (currentlyVisible) {
                WirelessPairingService.hideOverlay(this)
            } else {
                WirelessPairingService.showOverlay(this, startMinimized = false)
            }
        }

        // LAN / Hotspot cross-device mDNS discovery refresh
        binding.btnRefreshLanMdns.setOnClickListener {
            container.wirelessAdbBridgeManager.restartLanDiscovery()
            Toast.makeText(this, "正在重新扫描局域网 / 热点中的 ADB 设备…", Toast.LENGTH_SHORT).show()
        }

        // Method 3: Manual / Split-screen / LAN pairing
        binding.btnManualPair.setOnClickListener {
            val host = binding.etManualHost.text?.toString().orEmpty()
            val port = binding.etManualPort.text?.toString().orEmpty()
            val code = binding.etManualCode.text?.toString().orEmpty()
            lifecycleScope.launch {
                when (val result = container.wirelessPairingCoordinator.submitExplicit(host, port, code)) {
                    is PairingSubmitResult.Success -> {
                        Toast.makeText(this@WirelessPairingActivity, result.message, Toast.LENGTH_SHORT).show()
                    }
                    is PairingSubmitResult.Failure -> {
                        Toast.makeText(this@WirelessPairingActivity, result.message, Toast.LENGTH_LONG).show()
                    }
                    PairingSubmitResult.Busy -> {
                        Toast.makeText(this@WirelessPairingActivity, "配对正在进行中，请稍候...", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    container.wirelessPairingCoordinator.uiState.collect { state ->
                        renderState(state)
                    }
                }
                launch {
                    container.wirelessAdbBridgeManager.lanEndpoints.collect { endpoints ->
                        renderLanEndpoints(endpoints)
                    }
                }
            }
        }
    }

    private fun renderLanEndpoints(endpoints: List<LanAdbEndpoint>) {
        val remoteEndpoints = endpoints.filter { !it.isLocalDevice }
        binding.containerLanEndpoints.removeAllViews()
        binding.tvLanEndpointsEmpty.visibility = if (remoteEndpoints.isEmpty()) View.VISIBLE else View.GONE

        remoteEndpoints.forEach { ep ->
            val btn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                val actionLabel = if (ep.kind == LanAdbServiceKind.TLS_PAIRING) "输入配对码" else "一键直连"
                text = "${ep.addressLabel} · ${ep.kind.label}（$actionLabel）"
                textSize = 12f
                isAllCaps = false
                setOnClickListener {
                    if (ep.kind == LanAdbServiceKind.TLS_PAIRING) {
                        showLanPairingCodeDialog(ep)
                    } else {
                        connectLanEndpoint(ep)
                    }
                }
            }
            binding.containerLanEndpoints.addView(btn)
        }
    }

    private fun showLanPairingCodeDialog(endpoint: LanAdbEndpoint) {
        val etCode = EditText(this).apply {
            hint = "输入对方屏幕显示的 6 位配对码"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 8)
            addView(etCode)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("与 ${endpoint.addressLabel} 配对")
            .setMessage("输入目标手机「使用配对码配对设备」弹窗中的 6 位数字，配对成功后会自动探测并连接该设备。")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("配对并连接") { _, _ ->
                val code = etCode.text?.toString().orEmpty()
                lifecycleScope.launch {
                    when (
                        val res = container.wirelessPairingCoordinator.submitExplicit(
                            host = endpoint.host,
                            portRaw = endpoint.port.toString(),
                            codeRaw = code
                        )
                    ) {
                        is PairingSubmitResult.Success ->
                            Toast.makeText(this@WirelessPairingActivity, res.message, Toast.LENGTH_SHORT).show()
                        is PairingSubmitResult.Failure ->
                            Toast.makeText(this@WirelessPairingActivity, res.message, Toast.LENGTH_LONG).show()
                        PairingSubmitResult.Busy ->
                            Toast.makeText(this@WirelessPairingActivity, "配对正在进行中，请稍候…", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun connectLanEndpoint(endpoint: LanAdbEndpoint) {
        lifecycleScope.launch {
            Toast.makeText(this@WirelessPairingActivity, "正在连接 ${endpoint.addressLabel}…", Toast.LENGTH_SHORT).show()
            val result = container.wirelessAdbBridgeManager.connectDirect(endpoint.host, endpoint.port)
            result.onSuccess {
                container.multiMonitorEngine.triggerImmediateRefresh()
                Toast.makeText(this@WirelessPairingActivity, "已连接局域网设备：${endpoint.addressLabel}", Toast.LENGTH_SHORT).show()
                finish()
            }.onFailure { err ->
                Toast.makeText(this@WirelessPairingActivity, err.message ?: "连接失败", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun renderState(state: WirelessPairingUiState) {
        val (badge, textColorRes, bgColorRes, detail) = when (val phase = state.phase) {
            PairingSessionPhase.Idle -> {
                val discovered = state.discoveredService
                if (discovered != null) {
                    Quad(
                        "发现端口 ${discovered.port}",
                        R.color.status_success,
                        R.color.status_success_bg,
                        "已探测到本机配对端口 ${discovered.port}，可直接开启通知栏/悬浮窗或下方手动输入 6 位配对码。"
                    )
                } else {
                    Quad(
                        "待开始",
                        R.color.badge_neutral,
                        R.color.badge_neutral_bg,
                        "请选择「通知栏输入」或「悬浮窗配对助手」，然后前往系统开发者选项打开「无线调试 -> 使用配对码配对设备」。"
                    )
                }
            }

            PairingSessionPhase.Searching -> Quad(
                "搜索配对中",
                R.color.status_warning,
                R.color.status_warning_bg,
                "后台 mDNS 服务运行中，请打开系统「无线调试 -> 使用配对码配对设备」，发现端口后将自动弹出输入入口。"
            )

            is PairingSessionPhase.ServiceFound -> Quad(
                "已发现端口 ${phase.service.port}",
                R.color.status_success,
                R.color.status_success_bg,
                "已检测到本机配对端口 ${phase.service.port}！停留在系统配对弹窗页，通过通知栏快捷回复或悬浮窗输入 6 位配对码即可。"
            )

            is PairingSessionPhase.Pairing -> Quad(
                "配对中",
                R.color.status_warning,
                R.color.status_warning_bg,
                "正在向 ${phase.host}:${phase.port} 发送配对校验..."
            )

            is PairingSessionPhase.PairedConnecting -> Quad(
                "自动连接中",
                R.color.status_success,
                R.color.status_success_bg,
                "配对校验通过！正在自动搜索并连接无线调试 ADB..."
            )

            is PairingSessionPhase.Completed -> Quad(
                if (phase.autoConnected) "配对并已连接" else "配对成功",
                R.color.status_success,
                R.color.status_success_bg,
                phase.message
            )

            is PairingSessionPhase.Failed -> Quad(
                "配对失败",
                R.color.status_error,
                R.color.status_error_bg,
                phase.message
            )
        }

        binding.tvPairingStatusBadge.text = badge
        binding.tvPairingStatusBadge.setTextColor(ContextCompat.getColor(this, textColorRes))
        binding.tvPairingStatusBadge.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
        binding.tvPairingStatusDetail.text = detail

        binding.btnStopPairingService.visibility = if (state.isServiceRunning) View.VISIBLE else View.GONE
        binding.btnRestartMdns.visibility = if (state.isServiceRunning) View.VISIBLE else View.GONE
        binding.btnPairingDoneBack.visibility =
            if (state.phase is PairingSessionPhase.Completed) View.VISIBLE else View.GONE

        val isBusy = state.phase is PairingSessionPhase.Pairing ||
            state.phase is PairingSessionPhase.PairedConnecting
        binding.btnManualPair.isEnabled = !isBusy

        binding.btnToggleOverlay.setText(
            if (state.isOverlayVisible) R.string.pairing_action_hide_overlay
            else R.string.pairing_action_show_overlay
        )

        // Sync discovered port into the manual form if empty or previously auto-filled
        val discoveredPort = state.discoveredService?.port
        val currentManualPort = binding.etManualPort.text?.toString()?.trim().orEmpty()
        if (discoveredPort != null) {
            if (currentManualPort.isEmpty() || currentManualPort == lastAutoFilledManualPort?.toString()) {
                lastAutoFilledManualPort = discoveredPort
                binding.etManualPort.setText(discoveredPort.toString())
            }
        } else if (lastAutoFilledManualPort != null && currentManualPort == lastAutoFilledManualPort.toString()) {
            lastAutoFilledManualPort = null
            binding.etManualPort.setText("")
        }
    }

    private fun refreshPermissionBadges() {
        val notifReady = WirelessSettingsNavigator.arePairingNotificationsEnabled(this)
        applyBadge(
            badgeView = binding.tvNotifPermBadge,
            text = if (notifReady) "已就绪" else "需开启通知",
            textColorRes = if (notifReady) R.color.status_success else R.color.status_warning,
            bgColorRes = if (notifReady) R.color.status_success_bg else R.color.status_warning_bg
        )
        binding.btnGrantNotifPerm.visibility = if (notifReady) View.GONE else View.VISIBLE

        val overlayReady = WirelessSettingsNavigator.canDrawOverlays(this)
        applyBadge(
            badgeView = binding.tvOverlayPermBadge,
            text = if (overlayReady) "已授权" else "需悬浮窗权限",
            textColorRes = if (overlayReady) R.color.status_success else R.color.status_warning,
            bgColorRes = if (overlayReady) R.color.status_success_bg else R.color.status_warning_bg
        )
        binding.btnGrantOverlayPerm.visibility = if (overlayReady) View.GONE else View.VISIBLE
        binding.btnOverlayAndSettings.visibility = if (overlayReady) View.VISIBLE else View.GONE
        binding.btnToggleOverlay.visibility = if (overlayReady) View.VISIBLE else View.GONE
    }

    private fun applyBadge(
        badgeView: android.widget.TextView,
        text: String,
        textColorRes: Int,
        bgColorRes: Int
    ) {
        badgeView.text = text
        badgeView.setTextColor(ContextCompat.getColor(this, textColorRes))
        badgeView.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
    }

    private fun requestOrOpenNotificationPermission(startPairingOnGrant: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !WirelessSettingsNavigator.isNotificationPermissionGranted(this)
        ) {
            pendingStartNotificationAfterGrant = startPairingOnGrant
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        // Permission was granted or API < 33, but notifications or channel are turned off in Settings
        Toast.makeText(this, "请在系统设置中开启「无线调试配对」通知及横幅权限", Toast.LENGTH_LONG).show()
        WirelessSettingsNavigator.openPairingNotificationSettings(this)
    }

    private fun startNotificationPairingAndOpenSettings() {
        WirelessPairingService.startSearch(this)
        Toast.makeText(
            this,
            "已启动通知栏配对搜索，请在系统设置打开「使用配对码配对设备」",
            Toast.LENGTH_SHORT
        ).show()
        openDeveloperOptionsWithFeedback()
    }

    private fun openDeveloperOptionsWithFeedback() {
        when (WirelessSettingsNavigator.openWirelessDebuggingSettings(this)) {
            SettingsLaunchResult.OPENED_DEVELOPER_OPTIONS -> Unit
            SettingsLaunchResult.OPENED_ABOUT_PHONE_NEED_DEV_MODE -> {
                Toast.makeText(
                    this,
                    "未检测到开发者选项，请在「关于手机」连续点击版本号 7 次后进入开发者选项",
                    Toast.LENGTH_LONG
                ).show()
            }
            SettingsLaunchResult.OPENED_GENERAL_SETTINGS -> {
                Toast.makeText(
                    this,
                    "请手动进入「开发者选项 -> 无线调试」",
                    Toast.LENGTH_SHORT
                ).show()
            }
            SettingsLaunchResult.FAILED -> {
                Toast.makeText(
                    this,
                    "无法自动跳转，请手动打开系统「开发者选项 -> 无线调试」",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object {
        private const val ACTIVITY_DISCOVERY_OWNER = "wireless_pairing_activity"
        private const val ACTIVITY_LAN_DISCOVERY_OWNER = "wireless_pairing_activity_lan"

        fun createIntent(context: Context): Intent =
            Intent(context, WirelessPairingActivity::class.java)
    }
}
