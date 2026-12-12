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

    @Test fun hyperEvmUsesVerifiedHyperSwapV2AndV3WithV1RouterAbi() {
        val hsV2Router = "0xb4a9c4e6ea8e2191d2fa5b380452a634fb21240a"
        val hsV2Factory = "0x724412c00059bf7d6ee7d4a1d0d5cd4de3ea1c48"
        val hsV3Router = "0x4e2960a8cd19b467b82d26d83facb0fae26b094d"
        val hsV3Quoter = "0x03a918028f22d9e1473b7959c927ad7425a45c7c"
        val hsV3Factory = "0xb1c0fa0b789320044a6f623cfe5ebda9562602e3"
        val whype = "0x5555555555555555555555555555555555555555"
        val mock = rpc { _, args ->
            val tx = args.getJSONObject(0)
            val target = tx.getString("to")
            val sel = tx.getString("data").take(10)
            when {
                target == hsV2Router && sel == call("factory()").take(10) -> "0x" + addr(hsV2Factory)
                target == hsV2Router && sel == call("WETH()").take(10) -> "0x" + addr(whype)
                target == hsV2Router -> "0x" + uint(32) + uint(2) + uint(amount) + uint(1500)
                target == hsV3Router && sel == call("factory()").take(10) -> "0x" + addr(hsV3Factory)
                target == hsV3Router && sel == call("WETH9()").take(10) -> "0x" + addr(whype)
                target == hsV3Quoter -> "0x" + uint(4000)
                else -> "0x"
            }
        }
        val swap = TradeRoutes(mock, 999L).swap(Market(token, "Outer", NATIVE, source = RouteSource.NATIVE), wallet, true, amount, 100)
        assertEquals("HyperSwap V3", swap.label)
        assertEquals(hsV3Router, swap.target)
        assertEquals(BigInteger.valueOf(4000), swap.output)
        assertEquals(call("multicall(bytes[])").take(10), swap.data.take(10))
    }

    @Test fun avalancheUsesVerifiedUniswapV3SwapRouter02() {
        val avaxV3Router = "0xbb00ff08d01d300023c629e8ffffcb65a5a578ce"
        val avaxV3Quoter = "0xbe0f5544ec67e9b3b2d979aaa43f18fd87e6257f"
        val avaxV3Factory = "0x740b1c1de25031c31ff4fc9a62f554a55cdc1bad"
        val wavax = "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7"
        val mock = rpc { _, args ->
            val tx = args.getJSONObject(0)
            val target = tx.getString("to")
            val sel = tx.getString("data").take(10)
            when {
                target == avaxV3Router && sel == call("factory()").take(10) -> "0x" + addr(avaxV3Factory)
                target == avaxV3Router && sel == call("WETH9()").take(10) -> "0x" + addr(wavax)
                target == avaxV3Quoter -> "0x" + uint(3200)
                else -> "0x"
            }
        }
        val swap = TradeRoutes(mock, 43114L).swap(Market(token, "Outer", NATIVE, source = RouteSource.NATIVE), wallet, true, amount, 100)
        assertEquals("Uniswap V3", swap.label)
        assertEquals(avaxV3Router, swap.target)
        assertEquals(call("multicall(uint256,bytes[])").take(10), swap.data.take(10))
    }

    @Test fun detectsOpenFourAndFlapBuyThroughProxyContract() {
        val proxy = "0x" + "99".repeat(20)
        val openFourCore = "0xebe7b6c1089d9f72ad07f34e36d898e44e5e27f3"
        val wbnb = "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c"
        val hash = "0x" + "55".repeat(32)
        val transferLog = JSONObject().put("address", token).put("topics", JSONArray()
            .put(topic("Transfer(address,address,uint256)")).put("0x" + addr(openFourCore)).put("0x" + addr(wallet)))
            .put("data", "0x" + uint(5000))
        val openFourLog = JSONObject().put("address", openFourCore).put("topics", JSONArray()
            .put("0x8728ba77a8dc0cbf185f23fe65b61fc658a37975e027062c3114394222a10f3f")
            .put("0x" + addr(token)).put("0x" + addr(proxy)).put("0x" + uint(0)))
            .put("data", "0x" + uint(1) + addr(wbnb) + addr(openFourCore) + uint(5000) + uint(5000) + uint(1000) + uint(1000))
        val tx = JSONObject().put("hash", hash).put("from", wallet).put("to", proxy).put("value", "0x3e8").put("input", "0xdeadbeef")
        val receipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray().put(transferLog).put(openFourLog))
        val digest = EvmTransactionDigest.parse(tx, receipt, wallet, 56L)
        val mock = rpc { _, _ -> "0x" }
        val openFourMarket = requireNotNull(TradeRoutes(mock, 56L).inner(token, digest))
        assertEquals("openfour", openFourMarket.inner?.protocol)
        assertEquals(openFourCore, openFourMarket.inner?.router)
        assertEquals(NATIVE, openFourMarket.payment)

        // Flap proxy-bypass
        val flapPortal = "0xe2ce6ab80874fa9fa2aae65d277dd6b8e65c9de0"
        val flapLog = JSONObject().put("address", flapPortal).put("topics", JSONArray()
            .put("0xa800a2038683844fac66747f771bfdfae862eb28b16bcfa387afa9fbacce8ff7"))
            .put("data", "0x" + uint(1) + addr(token) + addr(proxy) + uint(5000) + uint(1000) + uint(10) + uint(2))
        val flapReceipt = JSONObject().put("transactionHash", hash).put("status", "0x1").put("logs", JSONArray().put(transferLog).put(flapLog))
        val flapDigest = EvmTransactionDigest.parse(tx, flapReceipt, wallet, 56L)
        val flapMarket = requireNotNull(TradeRoutes(mock, 56L).inner(token, flapDigest))
        assertEquals("flap", flapMarket.inner?.protocol)
        assertEquals(flapPortal, flapMarket.inner?.router)
    }
}
