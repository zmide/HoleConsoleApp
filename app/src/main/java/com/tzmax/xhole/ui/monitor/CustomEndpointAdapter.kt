package com.tzmax.xhole.ui.monitor

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.data.db.CustomEndpointEntity
import com.tzmax.xhole.databinding.ItemCustomEndpointBinding

class CustomEndpointAdapter(
    private val onToggleEnabled: (CustomEndpointEntity, Boolean) -> Unit,
    private val onDelete: (CustomEndpointEntity) -> Unit
) : ListAdapter<CustomEndpointEntity, CustomEndpointAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemCustomEndpointBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemCustomEndpointBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CustomEndpointEntity) {
            binding.tvEndpointName.text = item.name
            binding.tvEndpointAddress.text = item.addressLabel
            binding.switchEndpointEnabled.setOnCheckedChangeListener(null)
            binding.switchEndpointEnabled.isChecked = item.enabled
            binding.switchEndpointEnabled.setOnCheckedChangeListener { _, checked ->
                onToggleEnabled(item, checked)
            }
            binding.btnEndpointDelete.setOnClickListener { onDelete(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<CustomEndpointEntity>() {
            override fun areItemsTheSame(oldItem: CustomEndpointEntity, newItem: CustomEndpointEntity): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: CustomEndpointEntity, newItem: CustomEndpointEntity): Boolean {
                return oldItem == newItem
            }
        }
    }
}
