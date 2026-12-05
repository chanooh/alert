package dev.chanooh.alert.trade

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TradeSnapshotTest {
    @Test fun anchorRequiresMatchingMinedBlockAndDetectsReorg() {
        val hash = "0x" + "ab".repeat(32)
        val tx = JSONObject().put("blockNumber", "0x10").put("blockHash", hash)
        val receipt = JSONObject().put("blockNumber", "0x10").put("blockHash", hash)
        val (number, anchor) = requireNotNull(SnapshotAnchor.fields(tx, receipt))
        assertTrue(SnapshotAnchor.matches(JSONObject().put("number", number).put("hash", hash), number, anchor))
        assertTrue(SnapshotAnchor.validBlock(JSONObject().put("number", number).put("hash", hash)))
        assertFalse(SnapshotAnchor.validBlock(JSONObject().put("number", number)))
        assertFalse(SnapshotAnchor.matches(JSONObject().put("number", number).put("hash", "0x" + "12".repeat(32)), number, anchor))
        tx.put("blockNumber", "0x11")
        assertNull(SnapshotAnchor.fields(tx, receipt))
        receipt.remove("blockHash")
        assertNull(SnapshotAnchor.fields(tx, receipt))
    }

    @Test fun ordinaryNotificationRequiresUniqueExplorerChainAndHashForPrefetch() {
        val hash = "0x" + "12".repeat(32)
        val input = requireNotNull(TradeInput.fromMessage("交易 https://bscscan.com/tx/$hash"))
        assertEquals(56L, input.chain)
        assertEquals(hash, input.tx)
        assertNull(TradeInput.fromMessage("https://evil-bscscan.com/tx/$hash")!!.chain)
        assertNull(TradeInput.fromMessage("https://bscscan.com/tx/$hash https://basescan.org/tx/$hash")!!.chain)
        assertNull(TradeInput.fromMessage("https://bscscan.com/tx/$hash 0x" + "34".repeat(32)))
    }
}
