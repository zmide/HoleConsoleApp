package com.tzmax.xhole.ui.monitor

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tzmax.xhole.R
import com.tzmax.xhole.core.cdp.DevToolsTarget
import com.tzmax.xhole.core.cdp.WebViewDescriptionParser
import com.tzmax.xhole.core.monitor.EndpointHealth
import com.tzmax.xhole.core.monitor.EndpointSource
import com.tzmax.xhole.core.monitor.ManagedEndpointUi
import com.tzmax.xhole.databinding.ItemManagedEndpointBinding
import com.tzmax.xhole.databinding.ItemTargetBinding

class ManagedEndpointAdapter(
    private val onQuickExclude: (ManagedEndpointUi) -> Unit,
    private val onManualInject: (DevToolsTarget) -> Unit
) : ListAdapter<ManagedEndpointUi, ManagedEndpointAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemManagedEndpointBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemManagedEndpointBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ManagedEndpointUi) {
            val ctx = binding.root.context
            binding.tvManagedSource.text = when (item.source) {
                EndpointSource.AUTO_APP -> "自动发现"
                EndpointSource.CUSTOM_PORT -> "自定义端口"
            }
            binding.tvManagedName.text = item.displayName

            val (healthText, textColor, bgColor) = when (item.health) {
                EndpointHealth.CONNECTED -> Triple("在线", R.color.status_success, R.color.status_success_bg)
                EndpointHealth.CONNECTING -> Triple("连接中", R.color.status_warning, R.color.status_warning_bg)
                EndpointHealth.WAITING -> Triple("等待", R.color.status_warning, R.color.status_warning_bg)
                EndpointHealth.FROZEN_OR_UNREACHABLE -> Triple("冻结/不可达", R.color.status_error, R.color.status_error_bg)
                EndpointHealth.EXCLUDED -> Triple("已排除", R.color.badge_neutral, R.color.badge_neutral_bg)
            }
            binding.tvManagedHealth.text = healthText
            binding.tvManagedHealth.setTextColor(ContextCompat.getColor(ctx, textColor))
            binding.tvManagedHealth.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColor))

            val metaParts = buildList {
                if (item.port > 0) add("${item.host}:${item.port}")
                item.socketName?.let { add("@$it") }
                item.browser?.let { add(it) }
            }
            binding.tvManagedMeta.text = metaParts.joinToString(" · ")
            binding.tvManagedMeta.visibility = if (metaParts.isEmpty()) View.GONE else View.VISIBLE

            binding.tvManagedStatusMsg.text = item.healthMessage

            val canExclude = item.source == EndpointSource.AUTO_APP || !item.packageName.isNullOrBlank()
            if (canExclude) {
                binding.btnManagedExclude.visibility = View.VISIBLE
                binding.btnManagedExclude.setText(
                    if (item.health == EndpointHealth.EXCLUDED) {
                        R.string.action_unexclude_app
                    } else {
                        R.string.action_exclude_app
                    }
                )
                binding.btnManagedExclude.setOnClickListener { onQuickExclude(item) }
            } else {
                binding.btnManagedExclude.visibility = View.GONE
            }

            // Render nested WebView / page targets cleanly
            val container = binding.containerTargets
            container.removeAllViews()
            val inflater = LayoutInflater.from(ctx)
            for (target in item.targets) {
                val targetBinding = ItemTargetBinding.inflate(inflater, container, false)
                val meta = WebViewDescriptionParser.parse(target.description)
                val baseType = target.type?.ifBlank { "page" } ?: "page"
                val visSuffix = when {
                    meta?.empty == true -> "·空"
                    meta?.visible == false -> "·隐藏"
                    else -> ""
                }
                targetBinding.tvTargetType.text = "$baseType$visSuffix"
                targetBinding.tvTargetTitle.text = target.displayTitle
                targetBinding.tvTargetUrl.text = target.url?.ifBlank { "(无 URL)" } ?: "(无 URL)"
                targetBinding.btnTargetInject.isEnabled = target.isAttachable
                targetBinding.btnTargetInject.setOnClickListener { onManualInject(target) }
                container.addView(targetBinding.root)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ManagedEndpointUi>() {
            override fun areItemsTheSame(oldItem: ManagedEndpointUi, newItem: ManagedEndpointUi): Boolean {
                return oldItem.endpointId == newItem.endpointId
            }

            override fun areContentsTheSame(oldItem: ManagedEndpointUi, newItem: ManagedEndpointUi): Boolean {
                return oldItem == newItem
            }
        }
    }
}
