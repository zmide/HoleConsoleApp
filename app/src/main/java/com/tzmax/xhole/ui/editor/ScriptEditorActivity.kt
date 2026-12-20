package com.tzmax.xhole.ui.editor

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.R
import com.tzmax.xhole.core.matcher.RuleValidationResult
import com.tzmax.xhole.core.matcher.UrlPatternMatcher
import com.tzmax.xhole.data.db.ScriptRunAt
import com.tzmax.xhole.databinding.ActivityScriptEditorBinding
import kotlinx.coroutines.launch

class ScriptEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScriptEditorBinding
    private val viewModel: ScriptEditorViewModel by viewModels()

    private var formPopulated = false
    private var lastMatchTestUrl: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityScriptEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdgeInsets()

        setupToolbarAndActions()
        setupBackNavigation()
        observeViewModel()

        viewModel.load(
            scriptId = intent.getStringExtra(EXTRA_SCRIPT_ID),
            importName = intent.getStringExtra(EXTRA_IMPORT_NAME),
            importGroup = intent.getStringExtra(EXTRA_IMPORT_GROUP),
            importUrlRule = intent.getStringExtra(EXTRA_IMPORT_URL_RULE),
            importScriptContent = intent.getStringExtra(EXTRA_IMPORT_SCRIPT_CONTENT)
        )
    }

    private fun applyEdgeToEdgeInsets() {
        val initialToolbarTop = binding.toolbarEditor.paddingTop
        val initialScrollBottom = binding.scrollEditorContent.paddingBottom
        val initialRootLeft = binding.root.paddingLeft
        val initialRootRight = binding.root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            view.updatePadding(
                left = initialRootLeft + bars.left,
                right = initialRootRight + bars.right
            )
            binding.toolbarEditor.updatePadding(top = initialToolbarTop + bars.top)
            binding.scrollEditorContent.updatePadding(
                bottom = initialScrollBottom + maxOf(bars.bottom, ime.bottom)
            )
            windowInsets
        }
    }

    private fun setupToolbarAndActions() {
        binding.toolbarEditor.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        binding.btnSaveScript.setOnClickListener {
            triggerSave()
        }

        binding.etUrlRule.doAfterTextChanged { text ->
            val rule = text?.toString().orEmpty()
            if (rule.isBlank()) {
                binding.tilUrlRule.error = null
            } else {
                when (val result = viewModel.validateRule(rule)) {
                    RuleValidationResult.Valid -> binding.tilUrlRule.error = null
                    is RuleValidationResult.Invalid -> binding.tilUrlRule.error = result.reason
                }
            }
        }

        binding.etExcludeUrlRule.doAfterTextChanged { text ->
            val rule = text?.toString().orEmpty()
            if (rule.isBlank()) {
                binding.tilExcludeUrlRule.error = null
            } else {
                when (val result = viewModel.validateRule(rule)) {
                    RuleValidationResult.Valid -> binding.tilExcludeUrlRule.error = null
                    is RuleValidationResult.Invalid -> binding.tilExcludeUrlRule.error = result.reason
                }
            }
        }

        binding.btnMatchTest.setOnClickListener {
            showMatchTestDialog()
        }

        binding.btnSelectTargetApps.setOnClickListener {
            showTargetAppsPicker()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val dirty = viewModel.hasUnsavedChanges(
                    name = binding.etScriptName.text?.toString().orEmpty(),
                    groupName = binding.actvScriptGroup.text?.toString().orEmpty(),
                    enabled = binding.switchEditorEnabled.isChecked,
                    runAt = currentRunAt(),
                    urlRule = binding.etUrlRule.text?.toString().orEmpty(),
                    excludeUrlRule = binding.etExcludeUrlRule.text?.toString().orEmpty(),
                    targetPackages = binding.etTargetPackages.text?.toString().orEmpty(),
                    scriptContent = binding.etScriptContent.text?.toString().orEmpty()
                )
                if (!dirty) {
                    finish()
                    return
                }
                MaterialAlertDialogBuilder(this@ScriptEditorActivity)
                    .setTitle("未保存修改")
                    .setMessage("脚本内容已修改，是否保存后再退出？")
                    .setPositiveButton("保存") { _, _ -> triggerSave() }
                    .setNegativeButton("放弃修改") { _, _ -> finish() }
                    .setNeutralButton("继续编辑", null)
                    .show()
            }
        })
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.availableGroups.collect { groups ->
                        val adapter = ArrayAdapter(
                            this@ScriptEditorActivity,
                            android.R.layout.simple_dropdown_item_1line,
                            groups
                        )
                        binding.actvScriptGroup.setAdapter(adapter)
                    }
                }

                launch {
                    viewModel.initialDraft.collect { draft ->
                        if (draft == null || formPopulated) return@collect
                        formPopulated = true
                        binding.etScriptName.setText(draft.name)
                        binding.actvScriptGroup.setText(draft.groupName, false)
                        binding.switchEditorEnabled.isChecked = draft.enabled
                        binding.toggleRunAt.check(
                            if (draft.runAt == ScriptRunAt.DOCUMENT_START) {
                                R.id.btn_run_at_start
                            } else {
                                R.id.btn_run_at_idle
                            }
                        )
                        binding.etUrlRule.setText(draft.urlRule)
                        binding.etExcludeUrlRule.setText(draft.excludeUrlRule)
                        binding.etTargetPackages.setText(draft.targetPackages)
                        binding.etScriptContent.setText(draft.scriptContent)
                        binding.toolbarEditor.title = if (draft.id == null) "新建脚本" else "编辑脚本"
                    }
                }

                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is EditorEvent.ShowMessage -> {
                                Toast.makeText(this@ScriptEditorActivity, event.message, Toast.LENGTH_SHORT).show()
                            }
                            EditorEvent.SavedAndClose -> {
                                Toast.makeText(this@ScriptEditorActivity, "脚本已保存", Toast.LENGTH_SHORT).show()
                                finish()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun currentRunAt(): ScriptRunAt {
        return if (binding.toggleRunAt.checkedButtonId == R.id.btn_run_at_start) {
            ScriptRunAt.DOCUMENT_START
        } else {
            ScriptRunAt.DOCUMENT_IDLE
        }
    }

    private fun triggerSave() {
        viewModel.save(
            name = binding.etScriptName.text?.toString().orEmpty(),
            groupName = binding.actvScriptGroup.text?.toString().orEmpty(),
            enabled = binding.switchEditorEnabled.isChecked,
            runAt = currentRunAt(),
            urlRule = binding.etUrlRule.text?.toString().orEmpty(),
            excludeUrlRule = binding.etExcludeUrlRule.text?.toString().orEmpty(),
            targetPackages = binding.etTargetPackages.text?.toString().orEmpty(),
            scriptContent = binding.etScriptContent.text?.toString().orEmpty()
        )
    }

    private fun showTargetAppsPicker() {
        lifecycleScope.launch {
            val apps = viewModel.loadInstalledApps()
            if (apps.isEmpty()) {
                Toast.makeText(this@ScriptEditorActivity, "未读取到已安装应用列表", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val currentSelected = binding.etTargetPackages.text?.toString().orEmpty()
                .split(',', ';', '\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableSet()

            val labels = apps.map { app ->
                val debugTag = if (app.isDebuggable) "[Debug] " else ""
                "$debugTag${app.label}\n${app.packageName}"
            }.toTypedArray()
            val checked = BooleanArray(apps.size) { idx -> apps[idx].packageName in currentSelected }

            MaterialAlertDialogBuilder(this@ScriptEditorActivity)
                .setTitle("限定生效应用（不选=全局生效）")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setNeutralButton("清空（全局）") { _, _ ->
                    binding.etTargetPackages.setText("")
                }
                .setNegativeButton("取消", null)
                .setPositiveButton("确定") { _, _ ->
                    val chosen = apps.filterIndexed { idx, _ -> checked[idx] }
                        .map { it.packageName }
                    binding.etTargetPackages.setText(chosen.joinToString(","))
                }
                .show()
        }
    }

    private fun showMatchTestDialog() {
        val ruleStr = binding.etUrlRule.text?.toString()?.trim().orEmpty()
        val excludeStr = binding.etExcludeUrlRule.text?.toString()?.trim().orEmpty()
        when (val validation = UrlPatternMatcher.validate(ruleStr)) {
            is RuleValidationResult.Invalid -> {
                Toast.makeText(this, validation.reason, Toast.LENGTH_SHORT).show()
                return
            }
            RuleValidationResult.Valid -> Unit
        }

        val input = EditText(this).apply {
            hint = "请输入待测 URL，例如 https://example.com/page"
            setText(lastMatchTestUrl)
            setPadding(48, 32, 48, 24)
        }

        val message = buildString {
            append("匹配规则：$ruleStr")
            if (excludeStr.isNotEmpty()) {
                append("\n排除规则：$excludeStr")
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("测试 URL 匹配规则")
            .setMessage(message)
            .setView(input)
            .setPositiveButton("测试", null)
            .setNegativeButton("关闭", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = input.text?.toString()?.trim().orEmpty()
                if (url.isEmpty()) {
                    Toast.makeText(this, "测试 URL 不能为空", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                lastMatchTestUrl = url
                val included = UrlPatternMatcher.matches(ruleStr, url)
                val excluded = excludeStr.isNotEmpty() && UrlPatternMatcher.matches(excludeStr, url)
                val tip = when {
                    included && excluded -> "已排除（同时命中排除规则）：$url"
                    included -> "匹配成功：$url"
                    else -> "匹配失败：$url"
                }
                Toast.makeText(this, tip, Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    companion object {
        const val EXTRA_SCRIPT_ID = "script_id"
        const val EXTRA_IMPORT_NAME = "name"
        const val EXTRA_IMPORT_GROUP = "groupName"
        const val EXTRA_IMPORT_URL_RULE = "urlRule"
        const val EXTRA_IMPORT_SCRIPT_CONTENT = "scriptContent"

        fun createNewIntent(context: Context): Intent =
            Intent(context, ScriptEditorActivity::class.java)

        fun createEditIntent(context: Context, scriptId: String): Intent =
            Intent(context, ScriptEditorActivity::class.java).putExtra(EXTRA_SCRIPT_ID, scriptId)
    }
}
