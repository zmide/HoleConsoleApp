package com.tzmax.xhole.ui.exclusions

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.HoleApplication
import com.tzmax.xhole.R
import com.tzmax.xhole.core.matcher.RuleValidationResult
import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.data.db.ExclusionRuleType
import com.tzmax.xhole.data.repository.AppFilterMode
import com.tzmax.xhole.databinding.ActivityExclusionsBinding
import kotlinx.coroutines.launch

class ExclusionRulesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityExclusionsBinding
    private lateinit var adapter: ExclusionRuleAdapter

    private val container by lazy { HoleApplication.from(this).container }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityExclusionsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdgeInsets()
        initViews()
        observeState()
    }

    private fun applyEdgeToEdgeInsets() {
        val initialToolbarTop = binding.toolbarExclusions.paddingTop
        val initialContentBottom = binding.contentExclusions.paddingBottom
        val initialLeft = binding.root.paddingLeft
        val initialRight = binding.root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = initialLeft + bars.left,
                right = initialRight + bars.right
            )
            binding.toolbarExclusions.updatePadding(top = initialToolbarTop + bars.top)
            binding.contentExclusions.updatePadding(bottom = initialContentBottom + bars.bottom)
            windowInsets
        }
    }

    private fun initViews() {
        binding.toolbarExclusions.setNavigationOnClickListener { finish() }

        adapter = ExclusionRuleAdapter(
            onToggleEnabled = { rule, enabled ->
                lifecycleScope.launch {
                    container.exclusionRuleRepository.setEnabled(rule.id, enabled)
                    container.multiMonitorEngine.triggerImmediateRefresh()
                }
            },
            onDelete = { rule ->
                lifecycleScope.launch {
                    container.exclusionRuleRepository.deleteById(rule.id)
                    container.multiMonitorEngine.triggerImmediateRefresh()
                    Toast.makeText(this@ExclusionRulesActivity, "已删除规则", Toast.LENGTH_SHORT).show()
                }
            }
        )
        binding.rvExclusionRules.apply {
            layoutManager = LinearLayoutManager(this@ExclusionRulesActivity)
            adapter = this@ExclusionRulesActivity.adapter
        }

        binding.toggleFilterMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = if (checkedId == R.id.btn_mode_whitelist) {
                AppFilterMode.WHITELIST
            } else {
                AppFilterMode.BLACKLIST
            }
            container.monitorPolicyRepository.update { it.copy(appFilterMode = mode) }
            container.multiMonitorEngine.triggerImmediateRefresh()
        }

        binding.btnPickApp.setOnClickListener { showInstalledAppsPicker() }
        binding.btnAddPatternRule.setOnClickListener { showAddPatternRuleDialog() }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    container.monitorPolicyRepository.policy.collect { policy ->
                        val targetBtn = if (policy.appFilterMode == AppFilterMode.WHITELIST) {
                            R.id.btn_mode_whitelist
                        } else {
                            R.id.btn_mode_blacklist
                        }
                        if (binding.toggleFilterMode.checkedButtonId != targetBtn) {
                            binding.toggleFilterMode.check(targetBtn)
                        }
                    }
                }

                launch {
                    container.exclusionRuleRepository.observeAll().collect { rules ->
                        adapter.submitList(rules)
                        binding.tvExclusionsEmpty.visibility =
                            if (rules.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun showInstalledAppsPicker() {
        lifecycleScope.launch {
            val apps = container.installedAppsProvider.loadInstalledApps(includeSystemApps = false)
            if (apps.isEmpty()) {
                Toast.makeText(this@ExclusionRulesActivity, "未读取到已安装应用列表", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val existingPkgs = container.exclusionRuleRepository.getEnabledSnapshot()
                .filter { it.type == ExclusionRuleType.APP_PACKAGE }
                .mapTo(HashSet()) { it.pattern }

            val labels = apps.map { app ->
                val debugTag = if (app.isDebuggable) "[Debug] " else ""
                "$debugTag${app.label}\n${app.packageName}"
            }.toTypedArray()
            val checked = BooleanArray(apps.size) { idx -> apps[idx].packageName in existingPkgs }

            val modeTitle = if (container.monitorPolicyRepository.policy.value.appFilterMode == AppFilterMode.WHITELIST) {
                "选择允许注入的应用（白名单）"
            } else {
                "选择不注入的应用（黑名单）"
            }

            MaterialAlertDialogBuilder(this@ExclusionRulesActivity)
                .setTitle(modeTitle)
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setNegativeButton("取消", null)
                .setPositiveButton("应用选择") { _, _ ->
                    lifecycleScope.launch {
                        apps.forEachIndexed { idx, app ->
                            val wasSelected = app.packageName in existingPkgs
                            val nowSelected = checked[idx]
                            if (nowSelected && !wasSelected) {
                                container.exclusionRuleRepository.addOrUpdate(
                                    type = ExclusionRuleType.APP_PACKAGE,
                                    pattern = app.packageName,
                                    note = app.label
                                )
                            } else if (!nowSelected && wasSelected) {
                                container.exclusionRuleRepository.deleteByTypeAndPattern(
                                    ExclusionRuleType.APP_PACKAGE,
                                    app.packageName
                                )
                            }
                        }
                        container.multiMonitorEngine.triggerImmediateRefresh()
                        Toast.makeText(this@ExclusionRulesActivity, "应用过滤列表已更新", Toast.LENGTH_SHORT).show()
                    }
                }
                .show()
        }
    }

    private fun showAddPatternRuleDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }
        val rbUrl = RadioButton(this).apply {
            id = View.generateViewId()
            text = "WebView URL 排除规则（如 *://*/pay/*）"
            isChecked = true
        }
        val rbSocket = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Socket 名称排除（如 chrome_devtools_remote）"
        }
        val rbPkg = RadioButton(this).apply {
            id = View.generateViewId()
            text = "手动输入应用包名（如 com.example.*）"
        }
        radioGroup.addView(rbUrl)
        radioGroup.addView(rbSocket)
        radioGroup.addView(rbPkg)

        val etPattern = EditText(this).apply {
            hint = "输入匹配规则或名称（支持 * 通配符 / regex:）"
        }
        val etNote = EditText(this).apply {
            hint = "备注（可选）"
        }

        layout.addView(radioGroup)
        layout.addView(etPattern)
        layout.addView(etNote)

        MaterialAlertDialogBuilder(this)
            .setTitle("添加排除规则")
            .setView(layout)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                val pattern = etPattern.text?.toString()?.trim().orEmpty()
                if (pattern.isEmpty()) {
                    Toast.makeText(this, "规则内容不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val validation = UrlPatternMatcher.validate(pattern)
                if (validation is RuleValidationResult.Invalid) {
                    Toast.makeText(this, validation.reason, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val type = when (radioGroup.checkedRadioButtonId) {
                    rbSocket.id -> ExclusionRuleType.SOCKET_NAME
                    rbPkg.id -> ExclusionRuleType.APP_PACKAGE
                    else -> ExclusionRuleType.TARGET_URL
                }
                val note = etNote.text?.toString()
                lifecycleScope.launch {
                    container.exclusionRuleRepository.addOrUpdate(
                        type = type,
                        pattern = pattern,
                        note = note
                    )
                    container.multiMonitorEngine.triggerImmediateRefresh()
                    Toast.makeText(this@ExclusionRulesActivity, "规则已添加", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }
}
