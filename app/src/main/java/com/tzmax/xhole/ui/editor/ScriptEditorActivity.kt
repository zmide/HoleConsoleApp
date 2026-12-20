package com.tzmax.xhole.ui.editor

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import com.tzmax.xhole.databinding.ActivityScriptEditorBinding
import kotlinx.coroutines.launch

class ScriptEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScriptEditorBinding
    private val viewModel: ScriptEditorViewModel by viewModels()

    private var formPopulated = false
    private var autoSyncedHeaderOnce = false
    private var lastMatchTestUrl: String = ""

    private val importFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val text = runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (text.isNullOrBlank()) {
            Toast.makeText(this, "读取脚本文件失败", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        binding.etScriptContent.setText(text)
        applyParsedUserScriptHeader(forceOverwrite = true, silentIfMissing = false)
    }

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
                when (val result = viewModel.validateRule(rule, allowEmpty = true)) {
                    RuleValidationResult.Valid -> binding.tilExcludeUrlRule.error = null
                    is RuleValidationResult.Invalid -> binding.tilExcludeUrlRule.error = result.reason
                }
            }
        }

        binding.etScriptContent.doAfterTextChanged { text ->
            val source = text?.toString().orEmpty()
            updateUserScriptSummary(source)
            // When pasting a UserScript into a blank new editor, auto-fill metadata once
            if (formPopulated && !autoSyncedHeaderOnce &&
                binding.etScriptName.text.isNullOrBlank() &&
                binding.etUrlRule.text.isNullOrBlank() &&
                source.contains("==/UserScript==")
            ) {
                autoSyncedHeaderOnce = true
                applyParsedUserScriptHeader(forceOverwrite = false, silentIfMissing = true)
            }
        }

        binding.btnParseUserscript.setOnClickListener {
            applyParsedUserScriptHeader(forceOverwrite = true, silentIfMissing = false)
        }

        binding.btnImportUserscriptFile.setOnClickListener {
            importFileLauncher.launch(arrayOf("*/*"))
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
                        selectRunAtButton(draft.runAt)
                        binding.etUrlRule.setText(draft.urlRule)
                        binding.etExcludeUrlRule.setText(draft.excludeUrlRule)
                        binding.etTargetPackages.setText(draft.targetPackages)
                        binding.etScriptContent.setText(draft.scriptContent)
                        updateUserScriptSummary(draft.scriptContent)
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

    private fun selectRunAtButton(runAt: ScriptRunAt) {
        val btnId = when (runAt) {
            ScriptRunAt.DOCUMENT_START -> R.id.btn_run_at_start
            ScriptRunAt.DOCUMENT_BODY -> R.id.btn_run_at_body
            ScriptRunAt.DOCUMENT_END -> R.id.btn_run_at_end
            else -> R.id.btn_run_at_idle
        }
        binding.toggleRunAt.check(btnId)
    }

    private fun currentRunAt(): ScriptRunAt {
        return when (binding.toggleRunAt.checkedButtonId) {
            R.id.btn_run_at_start -> ScriptRunAt.DOCUMENT_START
            R.id.btn_run_at_body -> ScriptRunAt.DOCUMENT_BODY
            R.id.btn_run_at_end -> ScriptRunAt.DOCUMENT_END
            else -> ScriptRunAt.DOCUMENT_IDLE
        }
    }

    private fun updateUserScriptSummary(source: String) {
        val summary = viewModel.summarizeUserScript(source)
        if (summary != null) {
            binding.tvUserscriptMetaSummary.text = summary
            binding.tvUserscriptMetaSummary.visibility = View.VISIBLE
        } else {
            binding.tvUserscriptMetaSummary.visibility = View.GONE
        }
    }

    private fun applyParsedUserScriptHeader(forceOverwrite: Boolean, silentIfMissing: Boolean) {
        val source = binding.etScriptContent.text?.toString().orEmpty()
        val parsed = viewModel.parseHeaderForSync(source)
        if (parsed == null) {
            if (!silentIfMissing) {
                Toast.makeText(this, "未检测到 // ==UserScript== 元数据块", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (parsed.name != null && (forceOverwrite || binding.etScriptName.text.isNullOrBlank())) {
            binding.etScriptName.setText(parsed.name)
        }
        if (parsed.urlRule != null && (forceOverwrite || binding.etUrlRule.text.isNullOrBlank())) {
            binding.etUrlRule.setText(parsed.urlRule)
        }
        if (parsed.excludeUrlRule != null && (forceOverwrite || binding.etExcludeUrlRule.text.isNullOrBlank())) {
            binding.etExcludeUrlRule.setText(parsed.excludeUrlRule)
        }
        if (parsed.runAt != null) {
            selectRunAtButton(parsed.runAt)
        }
        binding.tvUserscriptMetaSummary.text = parsed.summary
        binding.tvUserscriptMetaSummary.visibility = View.VISIBLE
        Toast.makeText(this, "已识别并同步 UserScript 元数据", Toast.LENGTH_SHORT).show()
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
        val scriptContent = binding.etScriptContent.text?.toString().orEmpty()

        val previewEntity = ScriptEntity(
            id = "preview",
            name = binding.etScriptName.text?.toString().orEmpty().ifBlank { "Preview" },
            urlRule = ruleStr,
            excludeUrlRule = excludeStr.ifEmpty { null },
            scriptContent = scriptContent
        )
        val previewDoc = AppUserScriptAdapter.toDocument(previewEntity)
        if (!previewDoc.parsed.metadata.hasAnyUrlRules && ruleStr.isEmpty()) {
            Toast.makeText(this, "请先填写 URL 匹配规则或 @match/@include 头", Toast.LENGTH_SHORT).show()
            return
        }
        if (ruleStr.isNotEmpty()) {
            when (val validation = viewModel.validateRule(ruleStr)) {
                is RuleValidationResult.Invalid -> {
                    Toast.makeText(this, validation.reason, Toast.LENGTH_SHORT).show()
                    return
                }
                RuleValidationResult.Valid -> Unit
            }
        }

        val input = EditText(this).apply {
            hint = "请输入待测 URL，例如 https://example.com/page"
            setText(lastMatchTestUrl)
            setPadding(48, 32, 48, 24)
        }

        val message = buildString {
            if (ruleStr.isNotEmpty()) append("匹配规则：\n$ruleStr")
            if (excludeStr.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("排除规则：\n$excludeStr")
            }
            if (previewDoc.parsed.hasMetadataBlock) {
                if (isNotEmpty()) append("\n")
                append("（含 UserScript 头 @match/@include/@exclude 规则）")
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
                val detail = AppUserScriptAdapter.matchesScript(previewEntity, url)
                val tip = when {
                    detail.matched -> "匹配成功 (${detail.matchedRule})：$url"
                    detail.excludedByRule != null -> "已排除 (${detail.excludedByRule})：$url"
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
