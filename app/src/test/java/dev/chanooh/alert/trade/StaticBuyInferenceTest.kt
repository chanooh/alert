package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.net.URL

class StaticBuyInferenceTest {
    private val token = "0x" + "11".repeat(20)
    private val router = "0x" + "22".repeat(20)
    private val wallet = "0x" + "33".repeat(20)
    private val other = "0x" + "44".repeat(20)
    private val payment = "0x" + "55".repeat(20)
    private val selector = "0x12345678"
    private val runtime = "0x63" + selector.drop(2) + "00"

    private fun digest(owner: String, n: Long, id: String, erc20: Boolean = false, direct: Boolean = true): EvmTransactionDigest {
        val hash = "0x" + id.repeat(32)
        val tx = JSONObject().put("hash", hash).put("from", owner).put("to", router)
            .put("blockNumber", "0x64")
            .put("value", if (erc20) "0x0" else "0x" + n.toString(16))
            .put("input", selector + addr(token) + uint(n) + uint(0) + addr(owner))
        fun transfer(asset: String, from: String, to: String, value: Long) = JSONObject().put("address", asset).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(from)).put("0x" + addr(to))).put("data", "0x" + uint(value))
        val logs = JSONArray().put(transfer(token, router, owner, 500))
        if (erc20) logs.put(transfer(payment, owner, if (direct) router else other, n))
        return EvmTransactionDigest.parse(tx, JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", logs), owner)
    }

    @Test fun corroboratesUnknownSelectorAndBuildsNewNativeBuy() {
        val source = digest(wallet, 100, "aa")
        val sample = digest(other, 200, "bb")
        val market = requireNotNull(StaticBuyInference.infer(token, source, listOf(sample), runtime))
        assertEquals(NATIVE, market.payment)
        val rpc = EvmWalletRpc(EvmRpcClient(URL("https://unused.invalid")) { _, _, _ -> error("unexpected RPC") })
        val swap = TradeRoutes(rpc, 56).swap(market, other, true, BigInteger.TEN, 10000)
        assertEquals(selector + addr(token) + uint(10) + uint(0) + addr(other), swap.data)
        assertEquals(BigInteger.TEN, swap.value)
        assertNull(StaticBuyInference.infer(token, source, listOf(sample), "0x64" + selector.drop(2) + "00"))
        assertNull(StaticBuyInference.infer(token, source, listOf(digest(other, 100, "cc")), runtime))
    }

    @Test fun tokenPaymentMustBeDirectForEachCorroboratingSample() {
        val source = digest(wallet, 100, "aa", erc20 = true)
        val sample = digest(other, 200, "bb", erc20 = true)
        assertEquals(payment, requireNotNull(StaticBuyInference.infer(token, source, listOf(sample), runtime)).payment)
        assertNull(StaticBuyInference.infer(token, source, listOf(digest(other, 200, "cc", erc20 = true, direct = false)), runtime))
    }

    @Test fun discoversNearbySampleThroughProxyImplementation() {
        val source = digest(wallet, 100, "aa")
        val sample = digest(other, 200, "bb")
        val impl = "0x" + "66".repeat(20)
        val blockHash = "0x" + "77".repeat(32)
        val sampleTx = JSONObject().put("hash", sample.transactionHash).put("from", other).put("to", router)
            .put("value", "0xc8").put("input", sample.calldata).put("blockNumber", "0x64").put("blockHash", blockHash)
        val transfer = JSONObject().put("address", token).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(router)).put("0x" + addr(other))).put("data", "0x" + uint(500))
        val receipt = JSONObject().put("transactionHash", sample.transactionHash).put("status", "0x1")
            .put("blockNumber", "0x64").put("blockHash", blockHash).put("logs", JSONArray().put(transfer))
        var wrongBlock = false
        val methods = mutableListOf<String>()
        val rpc = EvmWalletRpc(EvmRpcClient(URL("https://mock.invalid")) { _, bytes, _ ->
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            val method = request.getString("method"); methods.add(method)
            val params = request.getJSONArray("params")
            val result = when (method) {
                "eth_getCode" -> if (params.getString(0) == impl) runtime else "0x6000"
                "eth_getStorageAt" -> "0x" + addr(impl)
                "eth_getBlockByNumber" -> JSONObject().put("number", "0x64").put("hash", blockHash).put("transactions", JSONArray().put(sampleTx))
                "eth_getTransactionReceipt" -> if (wrongBlock) JSONObject(receipt.toString()).put("blockHash", "0x" + "88".repeat(32)) else receipt
                else -> error(method)
            }
            TradeHttpClient.Response(200, JSONObject().put("jsonrpc", "2.0").put("id", request.getLong("id"))
                .put("result", result).toString().toByteArray(), "fixture")
        })
        assertEquals("static-words", requireNotNull(StaticBuyInference.discover(token, source, rpc)).inner?.protocol)
        assertTrue(methods.contains("eth_getStorageAt"))
        assertEquals(1, methods.count { it == "eth_getTransactionReceipt" })
        wrongBlock = true
        assertNull(StaticBuyInference.discover(token, source, rpc))
    }

    @Test fun discoversDirectLaunchpadBuyThroughProxyBypass() {
        val rhRouter = "0x32a00df7c511a882f3a7a18bcd69367880239726"
        val botProxy = "0x" + "88".repeat(20)
        val blockHash = "0x" + "77".repeat(32)
        val proxyHash = "0x" + "aa".repeat(32)
        val directHash = "0x" + "bb".repeat(32)
        fun transfer(asset: String, from: String, to: String, value: Long) = JSONObject().put("address", asset).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(from)).put("0x" + addr(to))).put("data", "0x" + uint(value))
        val proxyTx = JSONObject().put("hash", proxyHash).put("from", wallet).put("to", botProxy)
            .put("value", "0x64").put("input", "0xdeadbeef").put("blockNumber", "0x64").put("blockHash", blockHash)
        val proxyReceipt = JSONObject().put("transactionHash", proxyHash).put("status", "0x1")
            .put("blockNumber", "0x64").put("blockHash", blockHash).put("logs", JSONArray().put(transfer(token, rhRouter, wallet, 500)))
        val proxyDigest = EvmTransactionDigest.parse(proxyTx, proxyReceipt, wallet, 4663L)

        val directTx = JSONObject().put("hash", directHash).put("from", other).put("to", rhRouter)
            .put("value", "0xc8").put("input", call("buyExactIn(address,uint256)", addr(token), uint(1)))
            .put("blockNumber", "0x64").put("blockHash", blockHash)
        val directReceipt = JSONObject().put("transactionHash", directHash).put("status", "0x1")
            .put("blockNumber", "0x64").put("blockHash", blockHash).put("logs", JSONArray().put(transfer(token, rhRouter, other, 900)))
        val rpc = EvmWalletRpc(EvmRpcClient(URL("https://mock.invalid")) { _, bytes, _ ->
            val request = JSONObject(bytes.toString(Charsets.UTF_8))
            val result = when (request.getString("method")) {
                "eth_getBlockByNumber" -> JSONObject().put("number", "0x64").put("hash", blockHash).put("transactions", JSONArray().put(proxyTx).put(directTx))
                "eth_getTransactionReceipt" -> directReceipt
                else -> "0x"
            }
            TradeHttpClient.Response(200, JSONObject().put("jsonrpc", "2.0").put("id", request.getLong("id"))
                .put("result", result).toString().toByteArray(), "fixture")
        })
        val market = requireNotNull(StaticBuyInference.discoverProxyBypass(4663L, token, proxyDigest, rpc))
        assertEquals("rh", market.inner?.protocol)
        assertEquals(rhRouter, market.inner?.router)
        assertTrue(market.label.contains("直连内盘"))
    }
}
