package com.tzmax.xhole.ui.scripts

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.R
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

    private fun showScriptActionsDialog(script: ScriptEntity) {
        val actions = arrayOf("编辑脚本", "复制脚本", "删除脚本")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(script.name)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> startActivity(ScriptEditorActivity.createEditIntent(requireContext(), script.id))
                    1 -> viewModel.duplicateScript(script.id)
                    2 -> confirmDeleteScript(script)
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
