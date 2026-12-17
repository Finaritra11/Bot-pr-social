package com.turboabonnes.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object BotLogStore {
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs = _logs.asStateFlow()

    fun add(message: String) {
        _logs.value = (_logs.value.takeLast(199) + message)
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
