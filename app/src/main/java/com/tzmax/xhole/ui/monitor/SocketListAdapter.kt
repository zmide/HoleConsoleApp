package com.tzmax.xhole.ui.monitor

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.R
import com.tzmax.xhole.databinding.ItemSocketBinding
import com.tzmax.xhole.ui.SocketItemUi

class SocketListAdapter(
    private val onToggleForward: (SocketItemUi) -> Unit,
    private val onCopySocket: (SocketItemUi) -> Unit,
    private val onCopyAdbCommand: (SocketItemUi) -> Unit
) : ListAdapter<SocketItemUi, SocketListAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSocketBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemSocketBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: SocketItemUi) {
            val ctx = binding.root.context
            binding.tvSocketTitle.text = item.info.displayName
            binding.tvSocketName.text = "@${item.info.socketName}"

            val forward = item.activeForward
            if (forward != null) {
                binding.tvForwardBadge.visibility = View.VISIBLE
                binding.tvForwardBadge.text = "已转发 127.0.0.1:${forward.localPort}"
                binding.tvForwardBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_success))
                binding.btnForwardToggle.setText(R.string.action_stop_forward)
            } else {
                binding.tvForwardBadge.visibility = View.GONE
                binding.btnForwardToggle.setText(R.string.action_start_forward)
            }

            binding.btnForwardToggle.setOnClickListener { onToggleForward(item) }
            binding.root.setOnClickListener { onCopySocket(item) }
            binding.root.setOnLongClickListener {
                onCopyAdbCommand(item)
                true
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<SocketItemUi>() {
            override fun areItemsTheSame(oldItem: SocketItemUi, newItem: SocketItemUi): Boolean {
                return oldItem.info.socketName == newItem.info.socketName
            }

            override fun areContentsTheSame(oldItem: SocketItemUi, newItem: SocketItemUi): Boolean {
                return oldItem == newItem
            }
        }
    }
}
