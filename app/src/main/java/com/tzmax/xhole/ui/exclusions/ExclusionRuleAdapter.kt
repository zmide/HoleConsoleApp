package com.tzmax.xhole.ui.exclusions

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.R
import com.tzmax.xhole.data.db.ExclusionRuleEntity
import com.tzmax.xhole.data.db.ExclusionRuleType
import com.tzmax.xhole.databinding.ItemExclusionRuleBinding

class ExclusionRuleAdapter(
    private val onToggleEnabled: (ExclusionRuleEntity, Boolean) -> Unit,
    private val onDelete: (ExclusionRuleEntity) -> Unit
) : ListAdapter<ExclusionRuleEntity, ExclusionRuleAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemExclusionRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemExclusionRuleBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ExclusionRuleEntity) {
            val ctx = binding.root.context
            val (label, textColor, bgColor) = when (item.type) {
                ExclusionRuleType.APP_PACKAGE -> Triple("应用包名", R.color.primary, R.color.badge_neutral_bg)
                ExclusionRuleType.SOCKET_NAME -> Triple("Socket", R.color.status_warning, R.color.status_warning_bg)
                ExclusionRuleType.TARGET_URL -> Triple("WebView URL", R.color.status_error, R.color.status_error_bg)
            }
            binding.tvRuleType.text = label
            binding.tvRuleType.setTextColor(ContextCompat.getColor(ctx, textColor))
            binding.tvRuleType.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))

            binding.tvRulePattern.text = item.pattern
            if (!item.note.isNullOrBlank()) {
                binding.tvRuleNote.visibility = View.VISIBLE
                binding.tvRuleNote.text = item.note
            } else {
                binding.tvRuleNote.visibility = View.GONE
            }

            binding.switchRuleEnabled.setOnCheckedChangeListener(null)
            binding.switchRuleEnabled.isChecked = item.enabled
            binding.switchRuleEnabled.setOnCheckedChangeListener { _, checked ->
                onToggleEnabled(item, checked)
            }
            binding.btnRuleDelete.setOnClickListener { onDelete(item) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ExclusionRuleEntity>() {
            override fun areItemsTheSame(oldItem: ExclusionRuleEntity, newItem: ExclusionRuleEntity): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: ExclusionRuleEntity, newItem: ExclusionRuleEntity): Boolean {
                return oldItem == newItem
            }
        }
    }
}
