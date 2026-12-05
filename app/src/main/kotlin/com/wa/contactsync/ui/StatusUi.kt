package com.wa.contactsync.ui

import com.wa.contactsync.R

/**
 * Single source of truth for how a capture status is labelled and coloured.
 * Keeping this in one place stops the dashboard, list and detail sheet from
 * drifting apart.
 */
object StatusUi {

    fun label(status: String): String = when (status) {
        "SAVED" -> "Saved"
        "PENDING" -> "Pending"
        "FAILED" -> "Failed"
        "EXISTING" -> "Existing"
        "IGNORED" -> "Ignored"
        else -> status.lowercase().replaceFirstChar { it.uppercase() }
    }

    fun textColorRes(status: String): Int = when (status) {
        "SAVED" -> R.color.status_saved
        "PENDING" -> R.color.status_pending
        "FAILED" -> R.color.status_failed
        "EXISTING" -> R.color.status_existing
        else -> R.color.status_ignored
    }

    fun containerColorRes(status: String): Int = when (status) {
        "SAVED" -> R.color.status_saved_container
        "PENDING" -> R.color.status_pending_container
        "FAILED" -> R.color.status_failed_container
        "EXISTING" -> R.color.status_existing_container
        else -> R.color.status_ignored_container
    }
}
