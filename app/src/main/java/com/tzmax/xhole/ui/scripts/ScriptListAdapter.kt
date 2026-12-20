package com.tzmax.xhole.ui.scripts

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.R
import com.tzmax.xhole.data.db.ScriptEntity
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
            binding.tvScriptRule.text = script.urlRule
            binding.tvScriptAuthor.text = if (!script.author.isNullOrBlank()) {
                "@${script.author}"
            } else {
                ctx.getString(R.string.default_local_author)
            }

            // Avoid triggering listener during recycled view binding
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
