package com.tzmax.xhole.core.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tzmax.xhole.BuildConfig
import com.tzmax.xhole.bridge.IDevToolsBridge
import com.tzmax.xhole.core.bridge.DeviceBridgeProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages Shizuku binder lifecycle, permission requests, UserService binding,
 * socket discovery, and built-in LocalSocket port forwarding.
 */
class ShizukuBridgeManager(
    context: Context,
    private val gson: Gson = Gson(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : DeviceBridgeProvider {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val initialized = AtomicBoolean(false)

    override val providerId: String = PROVIDER_ID
    override val displayName: String
        get() {
            val st = _shizukuState.value
            return if (st is ShizukuState.Connected && st.uid == 0) {
                "Shizuku (Root)"
            } else {
                "Shizuku (Shell)"
            }
        }
    override val isReady: Boolean
        get() = _shizukuState.value is ShizukuState.Connected && getAliveBridge() != null

    private val _shizukuState = MutableStateFlow<ShizukuState>(ShizukuState.Unavailable)
    val shizukuState: StateFlow<ShizukuState> = _shizukuState.asStateFlow()

    private val _sockets = MutableStateFlow<List<DevToolsSocketInfo>>(emptyList())
    val sockets: StateFlow<List<DevToolsSocketInfo>> = _sockets.asStateFlow()

    private val _activeForwards = MutableStateFlow<List<ForwardEntry>>(emptyList())
    override val activeForwards: StateFlow<List<ForwardEntry>> = _activeForwards.asStateFlow()

    @Volatile
    private var bridgeService: IDevToolsBridge? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, DevToolsBridgeService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("devtools_bridge")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null || !service.pingBinder()) {
                _shizukuState.value = ShizukuState.Error("UserService Binder 无效")
                return
            }
            val bridge = IDevToolsBridge.Stub.asInterface(service)
            bridgeService = bridge
            scope.launch {
                val uid = runCatching { bridge.uid }.getOrDefault(-1)
                _shizukuState.value = ShizukuState.Connected(uid = uid)
                refreshActiveForwards()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bridgeService = null
            _activeForwards.value = emptyList()
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        bridgeService = null
        _activeForwards.value = emptyList()
        _shizukuState.value = ShizukuState.Unavailable
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != PERMISSION_REQUEST_CODE) return@OnRequestPermissionResultListener
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                bindServiceIfPermitted()
            } else {
                _shizukuState.value = ShizukuState.PermissionRequired
            }
        }

    fun initialize() {
        if (!initialized.compareAndSet(false, true)) return
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshStatus()
    }

    fun release() {
        if (!initialized.compareAndSet(true, false)) return
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        unbindServiceSafely()
    }

    fun refreshStatus() {
        val pingOk = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!pingOk) {
            bridgeService = null
            _activeForwards.value = emptyList()
            _shizukuState.value = ShizukuState.Unavailable
            return
        }

        if (Shizuku.isPreV11()) {
            _shizukuState.value = ShizukuState.Error("Shizuku 版本过低（需 v11 及以上）")
            return
        }

        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!granted) {
            _shizukuState.value = ShizukuState.PermissionRequired
            return
        }

        val current = bridgeService
        if (current != null && current.asBinder().pingBinder()) {
            scope.launch {
                val uid = runCatching { current.uid }.getOrDefault(-1)
                _shizukuState.value = ShizukuState.Connected(uid = uid)
                refreshActiveForwards()
            }
        } else {
            bindServiceIfPermitted()
        }
    }

    fun requestPermission(): Boolean {
        val pingOk = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!pingOk) {
            _shizukuState.value = ShizukuState.Unavailable
            return false
        }
        if (Shizuku.isPreV11()) {
            _shizukuState.value = ShizukuState.Error("Shizuku 版本过低（需 v11 及以上）")
            return false
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (granted) {
            bindServiceIfPermitted()
            return true
        }

        runCatching {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        }.onFailure { error ->
            Log.e(TAG, "requestPermission failed", error)
            _shizukuState.value = ShizukuState.Error("申请 Shizuku 权限失败: ${error.message}")
        }
        return true
    }

    fun bindServiceIfPermitted() {
        val pingOk = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!pingOk) {
            _shizukuState.value = ShizukuState.Unavailable
            return
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            _shizukuState.value = ShizukuState.PermissionRequired
            return
        }

        val current = bridgeService
        if (current != null && current.asBinder().pingBinder()) {
            return
        }

        _shizukuState.value = ShizukuState.Binding
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure { error ->
            Log.e(TAG, "bindUserService failed", error)
            _shizukuState.value = ShizukuState.Error("绑定 Shizuku 服务失败: ${error.message}")
        }
    }

    override suspend fun scanSockets(): Result<List<DevToolsSocketInfo>> = withContext(ioDispatcher) {
        val service = getAliveBridge()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku 桥接服务未连接"))

        runCatching {
            val json = service.listDevToolsSocketsJson()
            val type = object : TypeToken<List<DevToolsSocketInfo>>() {}.type
            val list = gson.fromJson<List<DevToolsSocketInfo>>(json, type) ?: emptyList()
            _sockets.value = list
            list
        }.onFailure { handleRemoteFailure(it) }
    }

    override suspend fun ensureForward(
        socketName: String,
        preferredPort: Int
    ): Result<ForwardEntry> = startForward(socketName, preferredPort)

    suspend fun startForward(
        socketName: String,
        preferredPort: Int = 0
    ): Result<ForwardEntry> = withContext(ioDispatcher) {
        val service = getAliveBridge()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku 桥接服务未连接"))

        runCatching {
            val json = service.startForwardJson(socketName, preferredPort)
            val payload = gson.fromJson(json, ForwardResultPayload::class.java)
                ?: throw IllegalStateException("无效的转发返回数据")
            if (!payload.success || payload.localPort <= 0) {
                throw IllegalStateException(payload.errorMessage ?: "启动端口转发失败")
            }
            val entry = ForwardEntry(
                localPort = payload.localPort,
                socketName = payload.socketName
            )
            refreshActiveForwardsInternal(service)
            entry
        }.onFailure { handleRemoteFailure(it) }
    }

    override suspend fun stopForward(localPort: Int): Result<Boolean> = withContext(ioDispatcher) {
        val service = getAliveBridge()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku 桥接服务未连接"))

        runCatching {
            val stopped = service.stopForward(localPort)
            refreshActiveForwardsInternal(service)
            stopped
        }.onFailure { handleRemoteFailure(it) }
    }

    override suspend fun stopAllForwards(): Result<Unit> = withContext(ioDispatcher) {
        val service = getAliveBridge()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku 桥接服务未连接"))

        runCatching {
            service.stopAllForwards()
            _activeForwards.value = emptyList()
        }.onFailure { handleRemoteFailure(it) }
    }

    suspend fun refreshActiveForwards() = withContext(ioDispatcher) {
        val service = getAliveBridge() ?: return@withContext
        runCatching {
            refreshActiveForwardsInternal(service)
        }.onFailure { handleRemoteFailure(it) }
    }

    private fun refreshActiveForwardsInternal(service: IDevToolsBridge) {
        val json = service.getActiveForwardsJson()
        val type = object : TypeToken<List<ForwardEntry>>() {}.type
        val list = gson.fromJson<List<ForwardEntry>>(json, type) ?: emptyList()
        _activeForwards.value = list
    }

    private fun getAliveBridge(): IDevToolsBridge? {
        val current = bridgeService ?: return null
        if (!current.asBinder().pingBinder()) {
            bridgeService = null
            refreshStatus()
            return null
        }
        return current
    }

    private fun handleRemoteFailure(error: Throwable) {
        if (error is RemoteException) {
            bridgeService = null
            _activeForwards.value = emptyList()
            refreshStatus()
        }
    }

    private fun unbindServiceSafely() {
        runCatching {
            if (Shizuku.pingBinder()) {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
            }
        }
        bridgeService = null
    }

    companion object {
        private const val TAG = "ShizukuBridgeManager"
        const val PROVIDER_ID = "shizuku"
        private const val PERMISSION_REQUEST_CODE = 10086
    }
}
