package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger

class EvmChainAssetsAndInputTest {
    private val owner = "0x" + "11".repeat(20)
    private val router = "0x" + "22".repeat(20)
    private val meme = "0x" + "33".repeat(20)
    private val hash = "0x" + "44".repeat(32)
    private val usdtBsc = "0x55d398326f99059ff775485246999027b3197955"
    private val transferTopic = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef"

    private fun topic(addr: String) = "0x" + "0".repeat(24) + addr.removePrefix("0x")
    private fun transfer(token: String, from: String, to: String, amount: Long) = JSONObject()
        .put("address", token)
        .put("topics", JSONArray().put(transferTopic).put(topic(from)).put(topic(to)))
        .put("data", String.format("0x%064x", amount))

    @Test fun selectTargetTokenSkipsQuoteTokenOnSell() {
        val tx = JSONObject().put("hash", hash).put("from", owner).put("to", router).put("value", "0x0").put("input", "0x12345678")
        // Wallet sells MEME (-1000) and receives USDT (+500)
        val receipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray()
            .put(transfer(meme, owner, router, 1000))
            .put(transfer(usdtBsc, router, owner, 500)))
        val digest = EvmTransactionDigest.parse(tx, receipt, owner, 56L)
        assertEquals(meme, selectTargetToken(56L, "", digest))
        assertTrue(EvmChainAssets.isQuoteToken(56L, usdtBsc))
        assertFalse(EvmChainAssets.isQuoteToken(56L, meme))
    }

    @Test fun tradeInputInfersAllChainsFromExplorersAndHeaders() {
        val rh = TradeInput.fromMessage(
            "robinhood · swap · 买\n付款钱包 $owner\n资产 $meme\nhttps://robinhoodchain.blockscout.com/tx/$hash"
        )
        assertNotNull(rh)
        assertEquals(4663L, rh!!.chain)
        assertEquals(hash, rh.tx)
        assertEquals(meme, rh.token)
        assertEquals(owner, rh.owner)

        val xlayer = TradeInput.fromMessage(
            "xlayer · swap\nhttps://www.oklink.com/xlayer/tx/$hash"
        )
        assertEquals(196L, xlayer?.chain)

        val elysium = TradeInput.fromMessage(
            "elysium · curve-buy · ASCII ENV\n资产 $meme\nTx: $hash"
        )
        assertEquals(99901L, elysium?.chain)

        val hyperevm = TradeInput.fromMessage(
            "hyperevm · swap\nhttps://www.hyperscan.com/tx/$hash"
        )
        assertEquals(999L, hyperevm?.chain)
    }

    @Test fun tradeCatalogRecognizesCommonNonSwapSelectors() {
        val catalog = TradeCatalog(JSONObject().put("entries", JSONArray()).toString())
        val depositSelector = EvmAbi.call("depositERC20(address,address,uint256,bytes32)").take(10)
        assertTrue(catalog.matchingSignatures(depositSelector).contains("depositERC20(address,address,uint256,bytes32)"))
        val executeSelector = EvmAbi.call("execute(bytes,bytes[],uint256)").take(10)
        assertTrue(catalog.matchingSignatures(executeSelector).contains("execute(bytes,bytes[],uint256)"))
    }

    @Test fun chainAssetsSyncedAcrossAllVerifiedChains() {
        assertEquals("0x0bd7d308f8e1639fab988df18a8011f41eacad73", EvmChainAssets.wrappedNative(4663L))
        assertEquals("USDG", EvmChainAssets.knownTokenSymbol(4663L, "0x5fc5360d0400a0fd4f2af552add042d716f1d168"))
        assertEquals("0xba876237b0f021a6c6d852d6c26e107997cc5e81", EvmChainAssets.wrappedNative(99901L))
        assertEquals("0x5555555555555555555555555555555555555555", EvmChainAssets.wrappedNative(999L))
        assertEquals("USDC", EvmChainAssets.knownTokenSymbol(999L, "0xb88339cb7199b77e23db6e890353e22632ba630f"))
        assertEquals("https://dexscreener.com/hyperevm/$meme", EvmChainAssets.dexScreenerUrl(999L, meme))
    }
}
