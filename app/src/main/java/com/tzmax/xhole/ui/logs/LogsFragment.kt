package com.tzmax.xhole.ui.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tzmax.xhole.R
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.databinding.FragmentLogsBinding
import com.tzmax.xhole.ui.LogFilter
import com.tzmax.xhole.ui.MainViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogsFragment : Fragment() {

    private var _binding: FragmentLogsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var logAdapter: LogListAdapter
    private val fullTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLogsBinding.inflate(inflater, container, false)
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
        logAdapter = LogListAdapter(
            onLogClick = { log -> showLogDetailDialog(log) }
        )
        binding.rvLogs.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = logAdapter
        }

        binding.chipGroupLogFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val filter = when (checkedIds.firstOrNull()) {
                R.id.chip_log_success -> LogFilter.SUCCESS
                R.id.chip_log_js_error -> LogFilter.JS_EXCEPTION
                R.id.chip_log_other_error -> LogFilter.OTHER_ERROR
                else -> LogFilter.ALL
            }
            viewModel.selectLogFilter(filter)
        }

        binding.btnClearLogs.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("清空执行日志")
                .setMessage("确认清空所有脚本执行记录？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空") { _, _ ->
                    viewModel.clearLogs()
                }
                .show()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.filteredLogs.collect { logs ->
                    logAdapter.submitList(logs)
                    binding.tvLogsEmpty.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    private fun showLogDetailDialog(log: ExecutionLogEntity) {
        val detailText = buildString {
            appendLine("状态: ${log.status}")
            appendLine("脚本: ${log.scriptName}")
            appendLine("时间: ${fullTimeFormat.format(Date(log.timestamp))} (${log.durationMs}ms)")
            appendLine("页面: ${log.targetTitle}")
            appendLine("URL: ${log.targetUrl}")
            appendLine()
            appendLine("执行输出 / 异常信息:")
            append(log.output?.takeIf { it.isNotBlank() } ?: "(无输出)")
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("执行详情")
            .setMessage(detailText)
            .setNeutralButton("复制") { _, _ ->
                val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("cdp_log", detailText))
                Toast.makeText(requireContext(), "已复制执行日志", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("关闭", null)
            .show()
    }
}
