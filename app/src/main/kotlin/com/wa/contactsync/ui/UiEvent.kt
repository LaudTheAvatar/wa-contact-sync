package com.wa.contactsync.ui

import com.wa.contactsync.data.entity.CapturedContactEntity

class Event<out T>(private val content: T) {
    private var handled = false

    fun getIfNotHandled(): T? {
        if (handled) return null
        handled = true
        return content
    }
}

sealed class UiEvent {
    data class Message(val text: String) : UiEvent()
    data class Saved(val contact: CapturedContactEntity) : UiEvent()
    data class Deleted(val contact: CapturedContactEntity) : UiEvent()
}
