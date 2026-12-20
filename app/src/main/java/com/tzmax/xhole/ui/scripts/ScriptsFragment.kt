package com.tzmax.xhole.ui.scripts

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.R
import com.tzmax.xhole.core.userscript.AppUserScriptAdapter
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.databinding.FragmentScriptsBinding
import com.tzmax.xhole.ui.MainViewModel
import com.tzmax.xhole.ui.editor.ScriptEditorActivity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ScriptsFragment : Fragment() {

    private var _binding: FragmentScriptsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var scriptAdapter: ScriptListAdapter

    private val openUserScriptLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importUserScriptFromUri(uri)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentScriptsBinding.inflate(inflater, container, false)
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
        scriptAdapter = ScriptListAdapter(
            onEdit = { script ->
                startActivity(ScriptEditorActivity.createEditIntent(requireContext(), script.id))
            },
            onLongPress = { script -> showScriptActionsDialog(script) },
            onToggleEnabled = { script, enabled ->
                viewModel.setScriptEnabled(script.id, enabled)
            },
            onAuthorClick = { script -> openAuthorWebsiteSafely(script.website) }
        )

        binding.rvScripts.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = scriptAdapter
        }

        binding.btnImportUserscript.setOnClickListener {
            showImportUserScriptDialog()
        }

        binding.fabAddScript.setOnClickListener {
            startActivity(ScriptEditorActivity.createNewIntent(requireContext()))
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        viewModel.scriptGroups,
                        viewModel.selectedGroup
                    ) { groups, selected -> groups to selected }.collect { (groups, selected) ->
                        if (selected != null && selected !in groups) {
                            viewModel.selectScriptGroup(null)
                        } else {
                            renderGroupChips(groups, selected)
                        }
                    }
                }

                launch {
                    viewModel.filteredScripts.collect { scripts ->
                        scriptAdapter.submitList(scripts)
                        binding.tvScriptsEmpty.visibility =
                            if (scripts.isEmpty()) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun renderGroupChips(groups: List<String>, selectedGroup: String?) {
        val chipGroup = binding.chipGroupScriptGroups
        chipGroup.setOnCheckedStateChangeListener(null)
        chipGroup.removeAllViews()

        val allChip = createFilterChip(getString(R.string.chip_all_groups), null, selectedGroup == null)
        chipGroup.addView(allChip)

        for (group in groups) {
            val chip = createFilterChip(group, group, selectedGroup == group)
            chipGroup.addView(chip)
        }

        chipGroup.setOnCheckedStateChangeListener { groupView, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val chip = groupView.findViewById<Chip>(checkedId)
            viewModel.selectScriptGroup(chip?.tag as? String)
        }
    }

    private fun createFilterChip(label: String, groupTag: String?, checked: Boolean): Chip {
        return Chip(requireContext()).apply {
            id = View.generateViewId()
            text = label
            tag = groupTag
            isCheckable = true
            isChecked = checked
        }
    }

    private fun showImportUserScriptDialog() {
        val options = arrayOf(
            "从本地文件导入 (.user.js / .js)",
            "从远程 URL 安装 (GreasyFork / Raw)",
            "粘贴 UserScript 源码导入"
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("导入 UserScript")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openUserScriptLauncher.launch(arrayOf("*/*"))
                    1 -> showImportFromUrlDialog()
                    2 -> showImportFromPasteDialog()
                }
            }
            .show()
    }

    private fun showImportFromUrlDialog() {
        val input = EditText(requireContext()).apply {
            hint = "https://greasyfork.org/scripts/.../code/script.user.js"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("从 URL 安装 UserScript")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("安装") { _, _ ->
                viewModel.importUserScriptFromUrl(input.text?.toString().orEmpty())
            }
            .show()
    }

    private fun showImportFromPasteDialog() {
        val input = EditText(requireContext()).apply {
            hint = "// ==UserScript==\n// @name ...\n// ==/UserScript=="
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 6
            maxLines = 12
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("粘贴 UserScript 源码")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("解析并保存") { _, _ ->
                viewModel.importUserScriptSource(input.text?.toString().orEmpty())
            }
            .show()
    }

    private fun importUserScriptFromUri(uri: Uri) {
        val ctx = requireContext()
        val content = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        if (content.isNullOrBlank()) {
            Toast.makeText(ctx, "无法读取所选脚本文件", Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = resolveDisplayName(uri)?.removeSuffix(".user.js")?.removeSuffix(".js")
            ?: "导入的 UserScript"
        viewModel.importUserScriptSource(content, fallbackName = fileName)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun showScriptActionsDialog(script: ScriptEntity) {
        val parsed = AppUserScriptAdapter.parseCached(script)
        val actions = mutableListOf("编辑脚本", "复制脚本")
        val showAssetRefresh = script.isUserScript || parsed.usesAssets
        val showStorageClear = script.isUserScript || parsed.usesStorage
        if (showAssetRefresh) actions.add("刷新 @require/@resource 缓存")
        if (showStorageClear) actions.add("清空 GM 存储数据")
        actions.add("删除脚本")

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(script.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "编辑脚本" -> startActivity(ScriptEditorActivity.createEditIntent(requireContext(), script.id))
                    "复制脚本" -> viewModel.duplicateScript(script.id)
                    "刷新 @require/@resource 缓存" -> viewModel.refreshScriptAssets(script)
                    "清空 GM 存储数据" -> viewModel.clearScriptStorage(script)
                    "删除脚本" -> confirmDeleteScript(script)
                }
            }
            .show()
    }

    private fun confirmDeleteScript(script: ScriptEntity) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("删除脚本")
            .setMessage("删除“${script.name}”后不可恢复，确认删除？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                viewModel.deleteScript(script.id)
            }
            .show()
    }

    private fun openAuthorWebsiteSafely(rawUrl: String?) {
        val url = rawUrl?.trim().orEmpty()
        if (url.isEmpty()) return
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            Toast.makeText(requireContext(), "无效的网页链接", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), "未找到可打开该链接的浏览器", Toast.LENGTH_SHORT).show()
        }
    }
}
