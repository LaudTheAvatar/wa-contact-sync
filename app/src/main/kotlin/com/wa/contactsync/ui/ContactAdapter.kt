package com.wa.contactsync.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.databinding.ItemContactBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ContactAdapter(
    private val onContactClick: (CapturedContactEntity) -> Unit
) : ListAdapter<CapturedContactEntity, ContactAdapter.ContactViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ContactViewHolder {
        val binding = ItemContactBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ContactViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ContactViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ContactViewHolder(private val binding: ItemContactBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private val shortDateFormat = SimpleDateFormat("MMM d", Locale.getDefault())

        fun bind(item: CapturedContactEntity) {
            val context = binding.root.context
            val label = StatusUi.label(item.status)
            val statusColor = ContextCompat.getColor(context, StatusUi.textColorRes(item.status))
            val statusBackground =
                ContextCompat.getColor(context, StatusUi.containerColorRes(item.status))

            binding.tvContactName.text = item.displayName
            binding.tvContactPhone.text = item.phoneNumber
            binding.tvContactSource.text = "${item.source} · ${relativeTime(item.timestamp)}"

            binding.tvContactInitial.text = initialsFor(item)
            binding.tvContactInitial.setTextColor(statusColor)
            binding.tvContactInitial.backgroundTintList = ColorStateList.valueOf(statusBackground)

            binding.tvContactStatus.text = label
            binding.tvContactStatus.setTextColor(statusColor)
            binding.tvContactStatus.backgroundTintList = ColorStateList.valueOf(statusBackground)

            if (item.tag.isBlank()) {
                binding.tvContactTag.visibility = View.GONE
            } else {
                binding.tvContactTag.visibility = View.VISIBLE
                binding.tvContactTag.text = item.tag
            }

            binding.root.contentDescription =
                "${item.displayName}, ${item.phoneNumber}, $label, " +
                    "${item.source}, ${relativeTime(item.timestamp)}"
            binding.root.setOnClickListener { onContactClick(item) }
        }

        private fun initialsFor(item: CapturedContactEntity): String {
            val words = item.displayName
                .trim()
                .split(Regex("\\s+"))
                .filter { word -> word.any { it.isLetter() } }
            val letters = words
                .take(2)
                .mapNotNull { word -> word.firstOrNull { it.isLetter() } }
            return if (letters.isEmpty()) {
                "#"
            } else {
                letters.joinToString("").uppercase(Locale.getDefault())
            }
        }

        private fun relativeTime(timestamp: Long): String {
            val diff = System.currentTimeMillis() - timestamp
            return when {
                diff < 60_000L -> "Just now"
                diff < 3_600_000L -> "${diff / 60_000L}m ago"
                diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
                diff < 172_800_000L -> "Yesterday"
                diff < 604_800_000L -> "${diff / 86_400_000L}d ago"
                else -> shortDateFormat.format(Date(timestamp))
            }
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<CapturedContactEntity>() {
        override fun areItemsTheSame(
            oldItem: CapturedContactEntity,
            newItem: CapturedContactEntity
        ): Boolean = oldItem.id == newItem.id

        override fun areContentsTheSame(
            oldItem: CapturedContactEntity,
            newItem: CapturedContactEntity
        ): Boolean = oldItem == newItem
    }
}
