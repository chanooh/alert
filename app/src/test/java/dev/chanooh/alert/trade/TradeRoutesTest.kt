package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.net.URL

class TradeRoutesTest {
    @Test fun configuredRouteAddressesAreCompleteEvmAddresses() {
        for (value in configuredRouteAddresses()) assertTrue(value, value.matches(Regex("0x[0-9a-fA-F]{40}")))
    }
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

    @Test fun v3BuildsNativeBuyAndSellWithRefundAndUnwrap() {
        val v3Router = "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45"
        val v3Factory = "0x1f98431c8ad98523631ae4a59f267346ea31f984"
        val v3Wrapped = "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"
        val quoter = "0x61ffe014ba17989e743c5f6cb21bf9697530b21e"
        val mock = rpc { method, args ->
            assertEquals("eth_call", method)
            val tx = args.getJSONObject(0)
            val target = tx.getString("to")
            val selector = tx.getString("data").take(10)
            when {
                target == v3Router && selector == call("factory()").take(10) -> "0x" + addr(v3Factory)
                target == v3Router && selector == call("WETH9()").take(10) -> "0x" + addr(v3Wrapped)
                target == quoter -> "0x" + uint(3000)
                else -> "0x"
            }
        }
        val routes = TradeRoutes(mock, 1)
        val buy = routes.swap(Market(token, "Outer", NATIVE, source = RouteSource.NATIVE), wallet, true, amount, 1000)
        assertEquals(v3Router, buy.target)
        assertEquals(amount, buy.value)
        assertEquals(BigInteger.valueOf(2700), buy.minimum)
        assertTrue(buy.data.contains(call("refundETH()").drop(2)))
        val sell = routes.swap(Market(token, "Outer", NATIVE, source = RouteSource.NATIVE), wallet, false, amount, 1000)
        assertEquals(BigInteger.ZERO, sell.value)
        assertTrue(sell.data.contains(call("unwrapWETH9(uint256,address)", uint(2700), addr(wallet)).drop(2)))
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
        val feeMarket = requireNotNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
        val feeSwap = TradeRoutes(rpc { _, _ -> error("No RPC expected") }, 56).swap(feeMarket, wrapped, true, BigInteger.valueOf(1002), 10000)
        assertEquals(call(signature, addr(token), uint(1000), uint(0), addr(wrapped)), feeSwap.data)
        assertEquals(BigInteger.valueOf(1002), feeSwap.value)
    }

    @Test fun catalogUsesErc20PaymentAndContractWalletRecipient() {
        val signature = "buy(address,uint256,uint256,address)"
        val aliases = JSONArray(listOf(listOf("token"), listOf("amountIn"), listOf("minOut"), listOf("recipient")))
        val catalog = TradeCatalog(JSONObject().put("entries", JSONArray().put(JSONObject().put("signature", signature).put("names", aliases))).toString())
        val hash = "0x" + "44".repeat(32)
        val tx = JSONObject().put("hash", hash).put("from", wrapped).put("to", router).put("value", "0x0")
            .put("input", call(signature, addr(token), uint(amount), uint(2), addr(wallet)))
        fun transfer(asset: String, from: String, to: String, value: Long) = JSONObject().put("address", asset).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(from)).put("0x" + addr(to))).put("data", "0x" + uint(value))
        val receipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray()
            .put(transfer(token, router, wallet, 50)).put(transfer(wrapped, wallet, router, 1000)))
        val market = requireNotNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
        assertEquals(wrapped, market.payment)
        val swap = TradeRoutes(rpc { _, _ -> error("No RPC expected") }, 56).swap(market, wrapped, true, BigInteger.TEN, 10000)
        assertEquals(BigInteger.ZERO, swap.value)
        assertEquals(wrapped, swap.inputAsset)
        assertEquals(call(signature, addr(token), uint(10), uint(0), addr(wrapped)), swap.data)
    }

    @Test fun catalogRebuildsTupleBuyButRejectsNonemptyPermit() {
        val signature = "swapExactInput((address,address,uint256,uint256,bytes))"
        val catalog = TradeCatalog(JSONObject().put("entries", JSONArray()).toString())
        val hash = "0x" + "44".repeat(32)
        val tx = JSONObject().put("hash", hash).put("from", wallet).put("to", router).put("value", "0x3e8")
            .put("input", call(signature, uint(32), addr(NATIVE), addr(token), uint(amount), uint(2), uint(160), uint(0)))
        val transfer = JSONObject().put("address", token).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(router)).put("0x" + addr(wallet))).put("data", "0x" + uint(50))
        val receipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray().put(transfer))
        val market = requireNotNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
        val swap = TradeRoutes(rpc { _, _ -> error("No RPC expected") }, 56).swap(market, wrapped, true, BigInteger.TEN, 10000)
        assertEquals(call(signature, uint(32), addr(NATIVE), addr(token), uint(10), uint(0), uint(160), uint(0)), swap.data)
        tx.put("input", call(signature, uint(32), addr(NATIVE), addr(token), uint(amount), uint(2), uint(160), uint(1), uint(7)))
        assertNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
    }

    @Test fun catalogRecognizesBuyDirectionAndEnforcesIntegerWidth() {
        val signature = "swapExactInput(address,uint128,uint128,bool)"
        val aliases = JSONArray(listOf(listOf("token"), listOf("amountIn"), listOf("minOut"), listOf("buy")))
        val catalog = TradeCatalog(JSONObject().put("entries", JSONArray().put(JSONObject().put("signature", signature).put("names", aliases))).toString())
        val hash = "0x" + "44".repeat(32)
        val tx = JSONObject().put("hash", hash).put("from", wallet).put("to", router).put("value", "0x3e8")
            .put("input", call(signature, addr(token), uint(amount), uint(2), uint(1)))
        val transfer = JSONObject().put("address", token).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(router)).put("0x" + addr(wallet))).put("data", "0x" + uint(50))
        val receipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray().put(transfer))
        val market = requireNotNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
        val routes = TradeRoutes(rpc { _, _ -> error("No RPC expected") }, 56)
        assertEquals(call(signature, addr(token), uint(10), uint(0), uint(1)), routes.swap(market, wallet, true, BigInteger.TEN, 10000).data)
        assertThrows(IllegalArgumentException::class.java) { routes.swap(market, wallet, true, BigInteger.ONE.shiftLeft(128), 10000) }
        tx.put("input", call(signature, addr(token), uint(amount), uint(2), uint(0)))
        assertNull(catalog.infer(token, EvmTransactionDigest.parse(tx, receipt, wallet)))
    }
}
