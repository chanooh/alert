package dev.chanooh.alert.alert

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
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

private val historyOrder = compareByDescending<AlertHistoryItem> { it.createdAt }.thenBy { it.id }

/** Durable, device-local inbox. Payloads are never uploaded or logged here. */
object AlertHistoryStore {
    private val lock = Any()
    private val state = MutableStateFlow<List<AlertHistoryItem>>(emptyList())
    private var database: AlertHistoryDatabase? = null

    val history: StateFlow<List<AlertHistoryItem>> = state.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (database != null) return
            val app = context.applicationContext
            val db = AlertHistoryDatabase(app)
            try {
                try {
                    db.migrateLegacy {
                        app.getSharedPreferences("alert_history", Context.MODE_PRIVATE).getString("items", null)
                    }
                } catch (_: JSONException) {
                    Log.e("AlertHistory", "Legacy notification history is not readable; original preserved")
                } catch (_: IllegalArgumentException) {
                    Log.e("AlertHistory", "Legacy notification history contains an invalid event; original preserved")
                }
                state.value = db.read()
                database = db
            } catch (error: Exception) {
                db.close()
                Log.e("AlertHistory", "Unable to open or migrate notification history")
                // Preserve the source and try again on the next normal store access.
                throw error
            }
        }
    }

    fun record(context: Context, event: AlertEvent, walletSummary: String? = null) {
        init(context)
        synchronized(lock) {
            val current = state.value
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
            val updated = current.toMutableList()
            if (existing != null) updated.remove(existing)
            val index = updated.binarySearch(item, historyOrder)
            updated.add(if (index < 0) -index - 1 else index, item)
            write(updated, upserts = listOf(item))
        }
    }

    fun markAcknowledged(context: Context, ids: Iterable<String>, alsoMarkRead: Boolean = false) {
        init(context)
        val idSet = ids.toSet()
        if (idSet.isEmpty()) return
        synchronized(lock) {
            update { item ->
                if (item.id in idSet) item.copy(acknowledged = true, read = item.read || alsoMarkRead) else item
            }
        }
    }

    fun markRead(context: Context, eventId: String) {
        if (eventId.isBlank()) return
        init(context)
        synchronized(lock) {
            update { if (it.id == eventId && !it.read) it.copy(read = true) else it }
        }
    }

    fun markReadMany(context: Context, ids: Iterable<String>) {
        val idSet = ids.filter { it.isNotBlank() }.toSet()
        if (idSet.isEmpty()) return
        init(context)
        synchronized(lock) {
            update { if (it.id in idSet && !it.read) it.copy(read = true) else it }
        }
    }

    fun markAllRead(context: Context): Int {
        init(context)
        return synchronized(lock) { update { if (!it.read) it.copy(read = true) else it } }
    }

    fun delete(context: Context, eventId: String): AlertHistoryItem? =
        if (eventId.isBlank()) null else deleteMany(context, setOf(eventId)).firstOrNull()

    fun deleteMany(context: Context, ids: Set<String>): List<AlertHistoryItem> {
        if (ids.isEmpty()) return emptyList()
        init(context)
        return synchronized(lock) { removeMatching { it.id in ids } }
    }

    fun restore(context: Context, items: List<AlertHistoryItem>) {
        if (items.isEmpty()) return
        init(context)
        synchronized(lock) {
            val restoreIds = items.mapTo(HashSet()) { it.id }
            val merged = (state.value.filterNot { it.id in restoreIds } + items).sortedWith(historyOrder)
            write(merged, upserts = items)
        }
    }

    /** Keep unacknowledged critical alerts when applying a bulk cleanup preset. */
    fun clearMatching(context: Context, predicate: (AlertHistoryItem) -> Boolean): List<AlertHistoryItem> {
        init(context)
        return synchronized(lock) {
            removeMatching { !(it.level == AlertLevel.CRITICAL && !it.acknowledged) && predicate(it) }
        }
    }

    private fun update(transform: (AlertHistoryItem) -> AlertHistoryItem): Int {
        val changed = ArrayList<AlertHistoryItem>()
        val updated = state.value.map { item ->
            transform(item).also { if (it != item) changed.add(it) }
        }
        if (changed.isNotEmpty()) write(updated, upserts = changed)
        return changed.size
    }

    private fun removeMatching(predicate: (AlertHistoryItem) -> Boolean): List<AlertHistoryItem> {
        val (removed, retained) = state.value.partition(predicate)
        if (removed.isNotEmpty()) write(retained, deletes = removed.map { it.id })
        return removed
    }

    private fun write(
        items: List<AlertHistoryItem>,
        upserts: List<AlertHistoryItem> = emptyList(),
        deletes: List<String> = emptyList()
    ) {
        database!!.write(upserts, deletes)
        state.value = items
    }
}

internal class AlertHistoryDatabase(context: Context, name: String = "alert_history.db") :
    SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE alerts (id TEXT PRIMARY KEY, created_at INTEGER NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("CREATE INDEX alerts_by_time ON alerts(created_at DESC, id)")
        db.execSQL("CREATE TABLE migrations (id TEXT PRIMARY KEY)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun migrateLegacy(readLegacy: () -> String?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val migrated = db.rawQuery("SELECT 1 FROM migrations WHERE id='prefs-v1'", null).use { it.moveToFirst() }
            if (!migrated) {
                readLegacy()?.let { raw ->
                    val entries = JSONArray(raw)
                    for (index in 0 until entries.length()) upsert(db, decode(entries.getJSONObject(index)))
                }
                db.execSQL("INSERT INTO migrations VALUES ('prefs-v1')")
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun read(): List<AlertHistoryItem> =
        readableDatabase.rawQuery("SELECT payload FROM alerts ORDER BY created_at DESC, id", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(decode(JSONObject(cursor.getString(0)))) }
        }

    fun write(upserts: List<AlertHistoryItem>, deletes: List<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in deletes) db.delete("alerts", "id=?", arrayOf(id))
            for (item in upserts) upsert(db, item)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun upsert(db: SQLiteDatabase, item: AlertHistoryItem) {
        val row = ContentValues().apply {
            put("id", item.id)
            put("created_at", item.createdAt)
            put("payload", encode(item).toString())
        }
        check(db.insertWithOnConflict("alerts", null, row, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    private fun decode(item: JSONObject): AlertHistoryItem {
        val acknowledged = item.optBoolean("acknowledged", false)
        return AlertHistoryItem(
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
    }

    private fun encode(item: AlertHistoryItem): JSONObject = JSONObject()
        .put("id", item.id)
        .put("level", item.level.name)
        .put("title", item.title)
        .put("message", item.message)
        .put("createdAt", item.createdAt)
        .put("acknowledged", item.acknowledged)
        .put("read", item.read)
        .apply { item.trade?.let { put("trade", it.json()) } }
        .apply { item.walletSummary?.let { put("walletSummary", it) } }
}
