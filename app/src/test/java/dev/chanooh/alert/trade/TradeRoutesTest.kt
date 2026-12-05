package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.net.URL

class TradeRoutesTest {
    private val wallet = "0x" + "11".repeat(20)
    private val token = "0x" + "22".repeat(20)
    private val wrapped = "0x" + "33".repeat(20)
    private val amount = BigInteger.valueOf(1000)
    private val router = "0x10ed43c718714eb63d5aa57b78b54704e256024e"
    private val factory = "0xca143ce32fe78f1f7019d7d551a6402fc5350c73"

    private fun rpc(answer: (String, JSONArray) -> Any): EvmWalletRpc = EvmWalletRpc(EvmRpcClient(URL("https://mock.invalid")) { _, bytes, _ ->
        val req = JSONObject(bytes.toString(Charsets.UTF_8))
        val value = answer(req.getString("method"), req.getJSONArray("params"))
        val row = JSONObject().put("jsonrpc", "2.0").put("id", req.getLong("id")).put("result", value)
        TradeHttpClient.Response(200, row.toString().toByteArray(), "fixture")
    })

    @Test fun selectsBetterV2HopAndProducesAConstrainedSwap() {
        val mock = rpc { method, args ->
            assertEquals("eth_call", method)
            val order = args.getJSONObject(0)
            if (order.getString("to") != router) "0x"
            else {
                val data = order.getString("data")
                when (data.take(10)) {
                    call("factory()").take(10) -> "0x" + addr(factory)
                    call("WETH()").take(10) -> "0x" + addr(wrapped)
                    else -> {
                        val len = number("0x" + data.drop(10), 2).toInt()
                        "0x" + uint(32) + uint(len.toLong()) + uint(amount) + if (len == 2) uint(2300) else uint(1700) + uint(2500)
                    }
                }
            }
        }
        val quote = TradeRoutes(mock, 56).swap(Market(token, "Outer", NATIVE, source = RouteSource.NATIVE),
            wallet, true, amount, 100)
        assertEquals(router, quote.target)
        assertEquals(amount, quote.value)
        assertEquals(BigInteger.valueOf(2500), quote.output)
        assertEquals(BigInteger.valueOf(2475), quote.minimum)
        val data = quote.data
        assertEquals(call("swapExactETHForTokensSupportingFeeOnTransferTokens(uint256,address[],address,uint256)").take(10), data.take(10))
        val args = "0x" + data.drop(10)
        assertEquals(wallet, decodedAddress(args, 2))
        assertEquals(wrapped, decodedAddress(args, 5))
        assertEquals(token, decodedAddress(args, 7))
    }

    @Test fun catalogBindsWalletAndAmountButRejectsAmbiguousPayment() {
        val signature = "buy(address,uint256,uint256,address)"
        val aliases = JSONArray(listOf(listOf("token"), listOf("amountIn"), listOf("minOut"), listOf("recipient")))
        val catalog = TradeCatalog(JSONObject().put("entries", JSONArray().put(JSONObject().put("signature", signature).put("names", aliases))).toString())
        val hash = "0x" + "44".repeat(32)
        val tx = JSONObject().put("hash", hash).put("from", wallet).put("to", router).put("value", "0x3e8")
            .put("input", call(signature, addr(token), uint(amount), uint(2), addr(wallet)))
        val transfer = JSONObject().put("address", token).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(router)).put("0x" + addr(wallet))).put("data", "0x" + uint(50))
        val receipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray().put(transfer))
        val digest = EvmTransactionDigest.parse(tx, receipt, wallet)
        val market = requireNotNull(catalog.infer(token, digest))
        assertEquals(listOf("token", "amount", "min", "wallet"), market.inner!!.roles)
        val swap = TradeRoutes(rpc { _, _ -> error("No RPC expected") }, 56).swap(market, wrapped, true, BigInteger.TEN, 10000)
        assertEquals(call(signature, addr(token), uint(10), uint(0), addr(wrapped)), swap.data)
        tx.put("value", "0x3ea")
        assertNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
    }
}
