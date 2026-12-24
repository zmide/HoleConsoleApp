package com.tzmax.xhole.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tzmax.xhole.R
import com.tzmax.xhole.databinding.ActivityMainBinding
import com.tzmax.xhole.service.WirelessPairingService
import com.tzmax.xhole.ui.logs.LogsFragment
import com.tzmax.xhole.ui.monitor.MonitorFragment
import com.tzmax.xhole.ui.scripts.ScriptsFragment
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private var activeTabTag: String = TAG_MONITOR

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Notification permission is optional; foreground service still functions */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdgeInsets()
        setSupportActionBar(binding.toolbar)

        activeTabTag = savedInstanceState?.getString(KEY_ACTIVE_TAB) ?: TAG_MONITOR
        setupBottomNavigation()
        showTab(activeTabTag)
        observeToasts()
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(WirelessPairingService.EXTRA_STOP_PAIRING_SERVICE, false) == true) {
            WirelessPairingService.stop(this)
            intent.removeExtra(WirelessPairingService.EXTRA_STOP_PAIRING_SERVICE)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshShizuku()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_ACTIVE_TAB, activeTabTag)
    }

    private fun applyEdgeToEdgeInsets() {
        val initialToolbarTop = binding.toolbar.paddingTop
        val initialRootLeft = binding.root.paddingLeft
        val initialRootRight = binding.root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = initialRootLeft + bars.left,
                right = initialRootRight + bars.right
            )
            binding.toolbar.updatePadding(top = initialToolbarTop + bars.top)
            windowInsets
        }
    }

    private fun setupBottomNavigation() {
        val selectedItemId = when (activeTabTag) {
            TAG_SCRIPTS -> R.id.nav_scripts
            TAG_LOGS -> R.id.nav_logs
            else -> R.id.nav_monitor
        }
        binding.bottomNav.selectedItemId = selectedItemId

        binding.bottomNav.setOnItemSelectedListener { item ->
            val tag = when (item.itemId) {
                R.id.nav_monitor -> TAG_MONITOR
                R.id.nav_scripts -> TAG_SCRIPTS
                R.id.nav_logs -> TAG_LOGS
                else -> return@setOnItemSelectedListener false
            }
            showTab(tag)
            true
        }
    }

    private fun showTab(tag: String) {
        activeTabTag = tag
        val titleRes = when (tag) {
            TAG_SCRIPTS -> R.string.nav_scripts
            TAG_LOGS -> R.string.nav_logs
            else -> R.string.app_name
        }
        binding.toolbar.setTitle(titleRes)

        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        for (existing in fm.fragments) {
            if (existing.tag != tag) {
                tx.hide(existing)
            }
        }
        val target = fm.findFragmentByTag(tag) ?: createFragment(tag).also {
            tx.add(R.id.fragment_container, it, tag)
        }
        tx.show(target)
        tx.commit()
    }

    private fun createFragment(tag: String): Fragment = when (tag) {
        TAG_SCRIPTS -> ScriptsFragment()
        TAG_LOGS -> LogsFragment()
        else -> MonitorFragment()
    }

    private fun observeToasts() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.toastEvents.collect { msg ->
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        private const val KEY_ACTIVE_TAB = "active_tab"
        private const val TAG_MONITOR = "tab_monitor"
        private const val TAG_SCRIPTS = "tab_scripts"
        private const val TAG_LOGS = "tab_logs"
    }
}
