package com.tzmax.xhole.ui.logs

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.R
import com.tzmax.xhole.data.db.ExecutionLogEntity
import com.tzmax.xhole.data.db.ExecutionStatus
import com.tzmax.xhole.databinding.ItemLogBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogListAdapter(
    private val onLogClick: (ExecutionLogEntity) -> Unit
) : ListAdapter<ExecutionLogEntity, LogListAdapter.ViewHolder>(DIFF) {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemLogBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(log: ExecutionLogEntity) {
            val ctx = binding.root.context
            val (label, textColorRes, bgColorRes) = when (log.executionStatus) {
                ExecutionStatus.SUCCESS -> Triple("成功", R.color.status_success, R.color.status_success_bg)
                ExecutionStatus.JS_EXCEPTION -> Triple("JS 异常", R.color.status_warning, R.color.status_warning_bg)
                ExecutionStatus.PROTOCOL_ERROR -> Triple("协议错误", R.color.status_error, R.color.status_error_bg)
                ExecutionStatus.NETWORK_ERROR -> Triple("通信错误", R.color.status_error, R.color.status_error_bg)
            }

            binding.tvLogStatus.text = label
            binding.tvLogStatus.setTextColor(ContextCompat.getColor(ctx, textColorRes))
            binding.tvLogStatus.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColorRes))

            binding.tvLogScriptName.text = log.scriptName
            binding.tvLogTime.text = "${timeFormat.format(Date(log.timestamp))} · ${log.durationMs}ms"
            binding.tvLogTarget.text = "${log.targetTitle} (${log.targetUrl})"
            binding.tvLogOutput.text = log.output?.takeIf { it.isNotBlank() } ?: "(无输出)"

            binding.cardLog.setOnClickListener { onLogClick(log) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ExecutionLogEntity>() {
            override fun areItemsTheSame(oldItem: ExecutionLogEntity, newItem: ExecutionLogEntity): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: ExecutionLogEntity, newItem: ExecutionLogEntity): Boolean {
                return oldItem == newItem
            }
        }
    }
}
