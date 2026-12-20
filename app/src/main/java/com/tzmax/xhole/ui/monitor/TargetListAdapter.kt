package com.tzmax.xhole.ui.monitor

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.databinding.ItemTargetBinding

class TargetListAdapter(
    private val onManualInject: (DevToolsTarget) -> Unit
) : ListAdapter<DevToolsTarget, TargetListAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemTargetBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemTargetBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(target: DevToolsTarget) {
            binding.tvTargetType.text = target.type?.ifBlank { "page" } ?: "page"
            binding.tvTargetTitle.text = target.displayTitle
            binding.tvTargetUrl.text = target.url?.ifBlank { "(无 URL)" } ?: "(无 URL)"
            binding.btnTargetInject.isEnabled = target.isAttachable
            binding.btnTargetInject.setOnClickListener { onManualInject(target) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DevToolsTarget>() {
            override fun areItemsTheSame(oldItem: DevToolsTarget, newItem: DevToolsTarget): Boolean {
                return oldItem.safeId == newItem.safeId
            }

            override fun areContentsTheSame(oldItem: DevToolsTarget, newItem: DevToolsTarget): Boolean {
                return oldItem == newItem
            }
        }
    }
}
