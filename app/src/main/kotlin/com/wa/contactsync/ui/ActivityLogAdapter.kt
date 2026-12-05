package com.wa.contactsync.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.wa.contactsync.R
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.databinding.ItemActivityLogBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ActivityLogAdapter : ListAdapter<ActivityLogEntity, ActivityLogAdapter.LogViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LogViewHolder {
        val binding = ItemActivityLogBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return LogViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LogViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class LogViewHolder(private val binding: ItemActivityLogBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private val dateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())

        fun bind(item: ActivityLogEntity) {
            binding.tvLogTitle.text = item.title
            binding.tvLogDescription.text = item.description
            binding.tvLogMeta.text = "${typeLabel(item.type)} · ${dateFormat.format(Date(item.timestamp))}"

            val dotColor = when (item.type) {
                "SUCCESS" -> R.color.status_saved
                "WARNING" -> R.color.status_pending
                "ERROR" -> R.color.status_failed
                else -> R.color.text_secondary
            }
            binding.viewLogDot.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(binding.root.context, dotColor)
            )
        }

        private fun typeLabel(type: String): String = when (type) {
            "SUCCESS" -> "Success"
            "WARNING" -> "Warning"
            "ERROR" -> "Error"
            else -> "Info"
        }
    }

    companion object DiffCallback : DiffUtil.ItemCallback<ActivityLogEntity>() {
        override fun areItemsTheSame(oldItem: ActivityLogEntity, newItem: ActivityLogEntity): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: ActivityLogEntity, newItem: ActivityLogEntity): Boolean {
            return oldItem == newItem
        }
    }
}
