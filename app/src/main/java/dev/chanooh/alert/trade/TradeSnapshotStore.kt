package dev.chanooh.alert.trade

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal object SnapshotAnchor {
    private val hash = Regex("(?i)0x[0-9a-f]{64}")
    fun fields(tx: JSONObject, receipt: JSONObject): Pair<String, String>? {
        val block = receipt.optString("blockNumber")
        val blockHash = receipt.optString("blockHash")
        if (!hash.matches(blockHash) || runCatching { EvmRpcClient.quantity(block) }.isFailure) return null
        if (!tx.optString("blockHash").equals(blockHash, true) || tx.optString("blockNumber") != block) return null
        return block to blockHash.lowercase(Locale.ROOT)
    }
    fun matches(block: JSONObject, number: String, hash: String): Boolean =
        block.optString("hash").equals(hash, true) && block.optString("number").equals(number, true)
    fun validBlock(block: JSONObject): Boolean = hash.matches(block.optString("hash")) &&
        runCatching { EvmRpcClient.quantity(block.optString("number")) }.isSuccess
}

internal class TradeSnapshotStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "trade-snapshots.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE snapshots (chain INTEGER NOT NULL, txhash TEXT NOT NULL, owner TEXT NOT NULL, block_number TEXT NOT NULL, block_hash TEXT NOT NULL, tx TEXT NOT NULL, receipt TEXT NOT NULL, PRIMARY KEY(chain, txhash, owner))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun save(chain: Long, hash: String, owner: String, snapshot: EvmTransactionReader.Snapshot) {
        val anchor = SnapshotAnchor.fields(snapshot.transaction, snapshot.receipt) ?: return
        val values = ContentValues().apply {
            put("chain", chain); put("txhash", hash.lowercase(Locale.ROOT)); put("owner", owner.lowercase(Locale.ROOT))
            put("block_number", anchor.first); put("block_hash", anchor.second)
            put("tx", snapshot.transaction.toString()); put("receipt", snapshot.receipt.toString())
        }
        writableDatabase.insertWithOnConflict("snapshots", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun read(chain: Long, hash: String, owner: String, rpc: EvmWalletRpc): EvmTransactionDigest? {
        val args = arrayOf(chain.toString(), hash.lowercase(Locale.ROOT), owner.lowercase(Locale.ROOT))
        val fields = readableDatabase.query("snapshots", arrayOf("block_number", "block_hash", "tx", "receipt"),
            "chain=? AND txhash=? AND owner=?", args, null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) return null
            List(4) { cursor.getString(it) }
        }
        rpc.verify(chain)
        val block = rpc.rpc.call("eth_getBlockByNumber", JSONArray().put(fields[0]).put(false)) as? JSONObject ?: return null
        if (!SnapshotAnchor.validBlock(block)) return null
        if (!SnapshotAnchor.matches(block, fields[0], fields[1])) {
            writableDatabase.delete("snapshots", "chain=? AND txhash=? AND owner=?", args)
            return null
        }
        val tx = JSONObject(fields[2]); val receipt = JSONObject(fields[3])
        if (SnapshotAnchor.fields(tx, receipt) != (fields[0] to fields[1]) || !tx.optString("hash").equals(hash, true)) return null
        return EvmTransactionDigest.parse(tx, receipt, owner.ifBlank { tx.optString("from") }, chain)
    }
}
