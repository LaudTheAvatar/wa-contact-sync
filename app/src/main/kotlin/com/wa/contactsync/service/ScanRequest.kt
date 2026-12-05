package com.wa.contactsync.service

/**
 * A one-shot request from the dashboard to scan whatever WhatsApp screen is visible next.
 * The accessibility service consumes the flag on its next window event.
 */
object ScanRequest {
    @Volatile
    private var requested = false

    fun request() {
        requested = true
    }

    fun consume(): Boolean {
        if (requested) {
            requested = false
            return true
        }
        return false
    }
}
