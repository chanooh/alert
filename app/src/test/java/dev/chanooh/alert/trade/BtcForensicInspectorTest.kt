package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class BtcForensicInspectorTest {
    @Test
    fun decodesRunestoneMintEtchingCapAmountAndCenotaph() {
        val ug = BtcForensicInspector.decodeRunestone("6a5d0414011400")
        assertNotNull(ug)
        assertEquals("mint", ug!!.action)
        assertFalse(ug.cenotaph)
        assertEquals("1:0", ug.mint?.id)
        assertEquals("UNCOMMON•GOODS", ug.mint?.name)

        assertEquals(
            "UNCOMMON•GOODS",
            BtcForensicInspector.decodeRuneName(BigInteger("2055900680524219742"), BigInteger.valueOf(128))
        )

        // Tag 8 = Cap (100), Tag 10 = Amount (1000)
        val etch = BtcForensicInspector.decodeRunestone("6a5d090203040008640ae807")
        assertNotNull(etch)
        assertEquals("etch", etch!!.action)
        assertEquals("A", etch.etching?.name)
        assertEquals("100", etch.etching?.cap)
        assertEquals("1000", etch.etching?.amount)

        // Truncated varint -> Cenotaph
        val bad = BtcForensicInspector.decodeRunestone("6a5d0714c0a233140380")
        assertNotNull(bad)
        assertTrue(bad!!.cenotaph)
        assertNull(bad.mint)
    }

    @Test
    fun decodesAlkanesProtostoneLayoutBAndWrapUnwrap() {
        // Real mainnet tx d08c612f20068e...: Edict 4:8888 -> AMM Swap op=13 Layout B (4:8888 -> 2:68479 -> 32:0) -> Unwrap 32:0
        val hex = "6a5d4c61ff7f8192ec82d08b808084f0968abbf5e5cd0cff7f8682a0d8f5a09780d18892ffff93f4f08001ff7f82f1aecc88ffbbc981a1c48afbdab7eec901ff7fe1d5b68fc9f7e6ef838298d885a0978051ff7fa081e2d58890a4d0c0818694c890a2c810"
        val steps = BtcForensicInspector.decodeProtostones(hex)
        assertEquals(3, steps.size)
        assertEquals("4:65522", steps[1].contract)
        assertEquals("swap-sell", steps[1].action)
        assertEquals(listOf("4:8888", "2:68479", "32:0"), steps[1].path)
        assertEquals("32.78230961", steps[1].amountIn)
        assertEquals("0.00290091", steps[1].minOut)
        assertEquals("979806", steps[1].deadline)
        assertEquals("unwrap", steps[2].action)

        // Pure protostone carrier returns null from decodeRunestone
        assertNull(BtcForensicInspector.decodeRunestone(hex))
    }

    @Test
    fun parsesOrdinalsTextAndAnnotatedUtxos() {
        val tx = JSONObject()
            .put("txid", "a".repeat(64))
            .put("fee", 500)
            .put("weight", 1000)
            .put("status", JSONObject().put("confirmed", true).put("block_height", 979786))
            .put("vin", JSONArray().put(
                JSONObject()
                    .put("sequence", 0xfffffffdL)
                    .put("prevout", JSONObject()
                        .put("scriptpubkey_address", "bc1pwallet00000000000000000000000000000000000000000000000000")
                        .put("scriptpubkey_type", "v1_p2tr")
                        .put("value", 20000))
                    .put("witness", JSONArray().put("0063036f7264010118746578742f706c61696e3b636861727365743d7574662d3800013168"))
            ))
            .put("vout", JSONArray().put(
                JSONObject()
                    .put("scriptpubkey_address", "bc1pwallet00000000000000000000000000000000000000000000000000")
                    .put("scriptpubkey_type", "v1_p2tr")
                    .put("value", 546)
            ))
        val parsed = BtcForensicInspector.parseTxJson(tx, "test", "bc1pwallet00000000000000000000000000000000000000000000000000")
        assertTrue(parsed.rbf)
        assertEquals(1, parsed.ordinals.size)
        assertEquals("text/plain;charset=utf-8", parsed.ordinals[0].contentType)
        assertEquals("1", parsed.ordinals[0].textPreview)
        assertTrue(parsed.outputs[0].tags.contains("监控钱包"))
        assertTrue(parsed.outputs[0].tags.contains("邮资 546 sats"))
    }

    @Test
    fun tracesTransferredOrdinalsAcrossHopsWithPointerOffset() {
        val revealTxid = "1".repeat(64)
        val hop1Txid = "2".repeat(64)
        val currentTxid = "3".repeat(64)

        // Two envelopes in one batch reveal: #0 at pointer 0 ("A"), #1 at pointer 1500 (0x05dc -> le dc05) ("B")
        val env0 = "0063036f726401010a746578742f706c61696e00014168"
        val env1 = "0063036f726401010a746578742f706c61696e010202dc0500014268"
        val revealTx = JSONObject()
            .put("txid", revealTxid)
            .put("status", JSONObject().put("confirmed", true).put("block_height", 978911))
            .put("vin", JSONArray().put(JSONObject().put("witness", JSONArray().put(env0 + env1))))
            .put("vout", JSONArray()
                .put(JSONObject().put("value", 1500).put("scriptpubkey_type", "v0_p2wsh").put("scriptpubkey_address", "bc1qvault0"))
                .put(JSONObject().put("value", 1500).put("scriptpubkey_type", "v0_p2wsh").put("scriptpubkey_address", "bc1qvault1"))
            )
        val hop1Tx = JSONObject()
            .put("txid", hop1Txid)
            .put("status", JSONObject().put("confirmed", true).put("block_height", 979378))
            .put("vin", JSONArray().put(
                JSONObject().put("txid", revealTxid).put("vout", 1)
                    .put("prevout", JSONObject().put("value", 1500).put("scriptpubkey_type", "v0_p2wsh").put("scriptpubkey_address", "bc1qvault1"))
            ))
            .put("vout", JSONArray().put(
                JSONObject().put("value", 546).put("scriptpubkey_type", "v1_p2tr").put("scriptpubkey_address", "bc1pseller")
            ))
        val currentTx = JSONObject()
            .put("txid", currentTxid)
            .put("status", JSONObject().put("confirmed", true).put("block_height", 979786))
            .put("vin", JSONArray().put(
                JSONObject().put("txid", hop1Txid).put("vout", 0)
                    .put("prevout", JSONObject().put("value", 546).put("scriptpubkey_type", "v1_p2tr").put("scriptpubkey_address", "bc1pseller"))
            ))
            .put("vout", JSONArray().put(
                JSONObject().put("value", 546).put("scriptpubkey_type", "v1_p2tr").put("scriptpubkey_address", "bc1pbuyer")
            ))

        val store = mapOf(revealTxid to revealTx, hop1Txid to hop1Tx)
        val traced = BtcForensicInspector.traceTransferredAssets(currentTx, maxHops = 5) { store[it] }
        assertEquals(1, traced.size)
        assertEquals("ordinals", traced[0].assetType)
        assertEquals("${revealTxid}i1", traced[0].inscriptionId)
        assertEquals(2, traced[0].hops)
        assertEquals(978911L, traced[0].originBlockHeight)
        assertEquals("B", traced[0].ordinals?.textPreview)
        assertEquals("bc1pbuyer", traced[0].recipient)
    }
}
