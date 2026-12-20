package com.tzmax.xhole.data.repository

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppFilterMode {
    BLACKLIST,
    WHITELIST;

    companion object {
        fun fromName(raw: String?): AppFilterMode {
            return entries.firstOrNull { it.name == raw } ?: BLACKLIST
        }
    }
}

data class MonitorPolicy(
    val autoDiscoverEnabled: Boolean = true,
    val appFilterMode: AppFilterMode = AppFilterMode.BLACKLIST,
    val skipInvisibleWebViews: Boolean = true,
    val includeNonPageTargets: Boolean = false,
    val pollIntervalMs: Long = 1_500L
)

interface MonitorPolicyStore {
    val policy: StateFlow<MonitorPolicy>
    fun update(transform: (MonitorPolicy) -> MonitorPolicy)
}

class PrefsMonitorPolicyRepository(
    private val prefs: SharedPreferences
) : MonitorPolicyStore {

    private val _policy = MutableStateFlow(load())
    override val policy: StateFlow<MonitorPolicy> = _policy.asStateFlow()

    override fun update(transform: (MonitorPolicy) -> MonitorPolicy) {
        val next = transform(_policy.value)
        _policy.value = next
        prefs.edit()
            .putBoolean(KEY_AUTO_DISCOVER, next.autoDiscoverEnabled)
            .putString(KEY_APP_FILTER_MODE, next.appFilterMode.name)
            .putBoolean(KEY_SKIP_INVISIBLE_WV, next.skipInvisibleWebViews)
            .putBoolean(KEY_INCLUDE_NON_PAGE, next.includeNonPageTargets)
            .putLong(KEY_POLL_INTERVAL_MS, next.pollIntervalMs)
            .apply()
    }

    private fun load(): MonitorPolicy {
        return MonitorPolicy(
            autoDiscoverEnabled = prefs.getBoolean(KEY_AUTO_DISCOVER, true),
            appFilterMode = AppFilterMode.fromName(prefs.getString(KEY_APP_FILTER_MODE, null)),
            skipInvisibleWebViews = prefs.getBoolean(KEY_SKIP_INVISIBLE_WV, true),
            includeNonPageTargets = prefs.getBoolean(KEY_INCLUDE_NON_PAGE, false),
            pollIntervalMs = prefs.getLong(KEY_POLL_INTERVAL_MS, 1_500L).coerceIn(500L, 10_000L)
        )
    }

    companion object {
        private const val KEY_AUTO_DISCOVER = "policy_auto_discover"
        private const val KEY_APP_FILTER_MODE = "policy_app_filter_mode"
        private const val KEY_SKIP_INVISIBLE_WV = "policy_skip_invisible_webview"
        private const val KEY_INCLUDE_NON_PAGE = "policy_include_non_page"
        private const val KEY_POLL_INTERVAL_MS = "policy_poll_interval_ms"
    }
}
