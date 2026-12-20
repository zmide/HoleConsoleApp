package com.tzmax.xhole.ui.scripts

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.R
import com.tzmax.xhole.data.db.ScriptEntity
import com.tzmax.xhole.data.db.ScriptRunAt
import com.tzmax.xhole.databinding.ItemScriptBinding

class ScriptListAdapter(
    private val onEdit: (ScriptEntity) -> Unit,
    private val onLongPress: (ScriptEntity) -> Unit,
    private val onToggleEnabled: (ScriptEntity, Boolean) -> Unit,
    private val onAuthorClick: (ScriptEntity) -> Unit
) : ListAdapter<ScriptEntity, ScriptListAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemScriptBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemScriptBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(script: ScriptEntity) {
            val ctx = binding.root.context
            binding.tvScriptName.text = script.name
            binding.tvScriptGroup.text = script.groupName

            if (script.runAtMode == ScriptRunAt.DOCUMENT_START) {
                binding.tvScriptRunAt.visibility = View.VISIBLE
                binding.tvScriptRunAt.text = "document_start"
                binding.tvScriptRunAt.setTextColor(ContextCompat.getColor(ctx, R.color.status_success))
                binding.tvScriptRunAt.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_success_bg))
            } else {
                binding.tvScriptRunAt.visibility = View.GONE
            }

            val scopedApps = script.targetPackageList
            val ruleSummary = buildString {
                append(script.urlRule)
                if (scopedApps.isNotEmpty()) {
                    append(" · 限定 ${scopedApps.size} 个应用")
                }
            }
            binding.tvScriptRule.text = ruleSummary

            binding.tvScriptAuthor.text = if (!script.author.isNullOrBlank()) {
                "@${script.author}"
            } else {
                ctx.getString(R.string.default_local_author)
            }

            binding.switchScriptEnabled.setOnCheckedChangeListener(null)
            binding.switchScriptEnabled.isChecked = script.enabled
            binding.switchScriptEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggleEnabled(script, isChecked)
            }

            binding.cardScript.alpha = if (script.enabled) 1.0f else 0.65f
            binding.cardScript.setOnClickListener { onEdit(script) }
            binding.cardScript.setOnLongClickListener {
                onLongPress(script)
                true
            }
            binding.tvScriptAuthor.setOnClickListener {
                if (!script.website.isNullOrBlank()) {
                    onAuthorClick(script)
                }
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ScriptEntity>() {
            override fun areItemsTheSame(oldItem: ScriptEntity, newItem: ScriptEntity): Boolean {
                return oldItem.id == newItem.id
            }

            override fun areContentsTheSame(oldItem: ScriptEntity, newItem: ScriptEntity): Boolean {
                return oldItem == newItem
            }
        }
    }
}
