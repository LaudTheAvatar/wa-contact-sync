package com.wa.contactsync.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.wa.contactsync.R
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

        private val dateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())

        fun bind(item: CapturedContactEntity) {
            binding.tvContactName.text = item.displayName
            binding.tvContactPhone.text = item.phoneNumber
            val dateStr = dateFormat.format(Date(item.timestamp))
            binding.tvContactSource.text = "${item.source} • $dateStr"
            binding.tvContactStatus.text = item.status
            binding.tvContactTag.text = item.tag

            val context = binding.root.context
            val statusColor = when (item.status) {
                "SAVED" -> ContextCompat.getColor(context, R.color.status_saved)
                "PENDING" -> ContextCompat.getColor(context, R.color.status_pending)
                "IGNORED" -> ContextCompat.getColor(context, R.color.status_ignored)
                "EXISTING" -> ContextCompat.getColor(context, R.color.status_existing)
                else -> ContextCompat.getColor(context, R.color.status_failed)
            }
            val statusBackground = when (item.status) {
                "SAVED" -> ContextCompat.getColor(context, R.color.success_background)
                "FAILED" -> ContextCompat.getColor(context, R.color.error_background)
                else -> ContextCompat.getColor(context, R.color.surface_variant)
            }
            binding.tvContactStatus.setTextColor(statusColor)
            binding.tvContactStatus.backgroundTintList = ColorStateList.valueOf(statusBackground)

            binding.root.setOnClickListener {
                onContactClick(item)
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
