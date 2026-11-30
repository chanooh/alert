package dev.chanooh.alert.alert

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ActiveAlertStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("active_alert", Context.MODE_PRIVATE)

    init {
        synchronized(LOCK) {
            state.value = readIds()
        }
    }

    fun add(eventId: String) = synchronized(LOCK) {
        if (eventId.isBlank()) return@synchronized
        val ids = readIds().toMutableList()
        if (eventId !in ids) ids.add(eventId)
        writeIds(ids)
    }

    fun contains(eventId: String): Boolean = synchronized(LOCK) {
        eventId in readIds()
    }

    fun list(): List<String> = synchronized(LOCK) {
        readIds()
    }

    fun remove(eventId: String) = synchronized(LOCK) {
        writeIds(readIds().filterNot { it == eventId })
    }

    fun drain(): List<String> = synchronized(LOCK) {
        val ids = readIds()
        prefs.edit().remove(KEY_EVENT_IDS).commit()
        state.value = emptyList()
        ids
    }

    private fun readIds(): List<String> = prefs.getString(KEY_EVENT_IDS, "")
        .orEmpty()
        .lineSequence()
        .filter { it.isNotBlank() }
        .distinct()
        .toList()

    private fun writeIds(ids: List<String>) {
        val unique = ids.distinct()
        prefs.edit().putString(KEY_EVENT_IDS, unique.joinToString("\n")).commit()
        state.value = unique
    }

    companion object {
        private val LOCK = Any()
        private const val KEY_EVENT_IDS = "event_ids"
        private val state = MutableStateFlow<List<String>>(emptyList())

        val activeIds: StateFlow<List<String>> = state.asStateFlow()

        fun refresh(context: Context) {
            ActiveAlertStore(context)
        }
    }
}
