package dev.chanooh.alert.alert

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class AlertHistoryItem(
    val id: String,
    val level: AlertLevel,
    val title: String,
    val message: String,
    val createdAt: Long,
    val acknowledged: Boolean,
    val read: Boolean = false,
    val trade: AlertTradeContext? = null,
    val walletSummary: String? = null
)

/**
 * Durable, device-local inbox for the control-center home tab.
 * It intentionally never uploads or logs event content.
 */
object AlertHistoryStore {
    private const val PREFS = "alert_history"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 300
    private val lock = Any()
    private val state = MutableStateFlow<List<AlertHistoryItem>>(emptyList())
    private var preferences: android.content.SharedPreferences? = null

    val history: StateFlow<List<AlertHistoryItem>> = state.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (preferences == null) {
                preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                state.value = read(preferences!!)
            }
        }
    }

    fun record(context: Context, event: AlertEvent, walletSummary: String? = null) {
        init(context)
        synchronized(lock) {
            val current = read(preferences!!)
            val existing = current.firstOrNull { it.id == event.id }
            val item = AlertHistoryItem(
                id = event.id,
                level = event.level,
                title = event.title,
                message = event.message,
                createdAt = event.createdAt,
                acknowledged = existing?.acknowledged ?: false,
                read = existing?.read ?: false,
                trade = event.trade,
                walletSummary = walletSummary
            )
            val updated = (current.filterNot { it.id == event.id } + item)
                .sortedByDescending { it.createdAt }
                .take(MAX_ITEMS)
            write(updated)
        }
    }

    fun markAcknowledged(context: Context, ids: Iterable<String>, alsoMarkRead: Boolean = false) {
        init(context)
        val idSet = ids.toSet()
        if (idSet.isEmpty()) return
        synchronized(lock) {
            val updated = read(preferences!!).map { item ->
                if (item.id in idSet) {
                    item.copy(
                        acknowledged = true,
                        read = item.read || alsoMarkRead
                    )
                } else {
                    item
                }
            }
            write(updated)
        }
    }

    fun markRead(context: Context, eventId: String) {
        init(context)
        if (eventId.isBlank()) return
        synchronized(lock) {
            val current = read(preferences!!)
            var changed = false
            val updated = current.map { item ->
                if (item.id == eventId && !item.read) {
                    changed = true
                    item.copy(read = true)
                } else {
                    item
                }
            }
            if (changed) write(updated)
        }
    }

    fun markAllRead(context: Context): Int {
        init(context)
        synchronized(lock) {
            val current = read(preferences!!)
            val unreadCount = current.count { !it.read }
            if (unreadCount == 0) return 0
            write(current.map { it.copy(read = true) })
            return unreadCount
        }
    }

    fun delete(context: Context, eventId: String): AlertHistoryItem? {
        init(context)
        if (eventId.isBlank()) return null
        synchronized(lock) {
            val current = read(preferences!!)
            val removed = current.firstOrNull { it.id == eventId } ?: return null
            write(current.filterNot { it.id == eventId })
            return removed
        }
    }

    fun deleteMany(context: Context, ids: Set<String>): List<AlertHistoryItem> {
        init(context)
        if (ids.isEmpty()) return emptyList()
        synchronized(lock) {
            val current = read(preferences!!)
            val removed = current.filter { it.id in ids }
            if (removed.isEmpty()) return emptyList()
            write(current.filterNot { it.id in ids })
            return removed
        }
    }

    fun restore(context: Context, items: List<AlertHistoryItem>) {
        init(context)
        if (items.isEmpty()) return
        synchronized(lock) {
            val current = read(preferences!!)
            val restoreIds = items.map { it.id }.toSet()
            val merged = (current.filterNot { it.id in restoreIds } + items)
                .sortedByDescending { it.createdAt }
                .take(MAX_ITEMS)
            write(merged)
        }
    }

    /**
     * Deletes items matching [predicate] while always protecting unacknowledged
     * CRITICAL alerts from accidental bulk cleanup.
     */
    fun clearMatching(
        context: Context,
        predicate: (AlertHistoryItem) -> Boolean
    ): List<AlertHistoryItem> {
        init(context)
        synchronized(lock) {
            val current = read(preferences!!)
            val removable = current.filter { item ->
                !(item.level == AlertLevel.CRITICAL && !item.acknowledged) && predicate(item)
            }
            if (removable.isEmpty()) return emptyList()
            val removeIds = removable.map { it.id }.toSet()
            write(current.filterNot { it.id in removeIds })
            return removable
        }
    }

    private fun read(prefs: android.content.SharedPreferences): List<AlertHistoryItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            buildList {
                for (index in 0 until json.length()) {
                    val item = json.getJSONObject(index)
                    val acknowledged = item.optBoolean("acknowledged", false)
                    add(
                        AlertHistoryItem(
                            id = item.getString("id"),
                            level = AlertLevel.valueOf(item.getString("level")),
                            title = item.getString("title"),
                            message = item.getString("message"),
                            createdAt = item.getLong("createdAt"),
                            acknowledged = acknowledged,
                            read = item.optBoolean("read", acknowledged),
                            trade = item.optJSONObject("trade")?.let(AlertTradeContext::fromJson),
                            walletSummary = item.opt("walletSummary") as? String
                        )
                    )
                }
            }.sortedByDescending { it.createdAt }.take(MAX_ITEMS)
        }.getOrDefault(emptyList())
    }

    private fun write(items: List<AlertHistoryItem>) {
        val json = JSONArray()
        items.forEach { item ->
            json.put(
                JSONObject()
                    .put("id", item.id)
                    .put("level", item.level.name)
                    .put("title", item.title)
                    .put("message", item.message)
                    .put("createdAt", item.createdAt)
                    .put("acknowledged", item.acknowledged)
                    .put("read", item.read)
                    .apply { item.trade?.let { put("trade", it.json()) } }
                    .apply { item.walletSummary?.let { put("walletSummary", it) } }
            )
        }
        check(preferences!!.edit().putString(KEY_ITEMS, json.toString()).commit()) {
            "Unable to persist alert history"
        }
        state.value = items
    }
}
