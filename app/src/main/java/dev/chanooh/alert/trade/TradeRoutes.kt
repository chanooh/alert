package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import java.math.BigInteger
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private val Z = BigInteger.ZERO
internal const val NATIVE = "0x0000000000000000000000000000000000000000"

internal data class Market(val token: String, val label: String, val payment: String, val inner: InnerMarket? = null, val source: RouteSource = RouteSource.AUTO)
internal data class InnerMarket(val protocol: String, val router: String, val version: Int = 0, val signature: String? = null, val roles: List<String> = emptyList(),
    val amountNumerator: BigInteger? = null, val amountDenominator: BigInteger? = null, val types: List<String> = emptyList())
internal data class Swap(
    val label: String, val target: String, val value: BigInteger, val data: String,
    val inputAsset: String, val input: BigInteger, val outputAsset: String, val output: BigInteger?,
    val minimum: BigInteger, val spender: String = target,
    val candidates: List<Pair<String, BigInteger>> = emptyList()
)

private data class V2(val label: String, val router: String, val factory: String, val bridge: String? = null)
private val v2 = mapOf(
    1L to V2("Uniswap V2", "0x7a250d5630b4cf539739df2c5dacb4c659f2488d", "0x5c69bee701ef814a2b6a3edd4b1652cb9cc5aa6f", "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"),
    56L to V2("PancakeSwap V2", "0x10ed43c718714eb63d5aa57b78b54704e256024e", "0xca143ce32fe78f1f7019d7d551a6402fc5350c73", "0x55d398326f99059ff775485246999027b3197955"),
    999L to V2("HyperSwap V2", "0xb4a9c4e6ea8e2191d2fa5b380452a634fb21240a", "0x724412c00059bf7d6ee7d4a1d0d5cd4de3ea1c48", "0xb88339cb7199b77e23db6e890353e22632ba630f"),
    8453L to V2("Uniswap V2", "0x4752ba5dbc23f44d87826276bf6fd6b1c372ad24", "0x8909dc15e40173ff4699343b6eb8132c65e18ec6", "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913"),
    42161L to V2("Uniswap V2", "0x4752ba5dbc23f44d87826276bf6fd6b1c372ad24", "0xf1d7cc64fb4452f05c498126312ebe29f30fbcf9", "0xaf88d065e77c8cc2239327c5edb3a432268e5831"),
    43114L to V2("Uniswap V2", "0x4752ba5dbc23f44d87826276bf6fd6b1c372ad24", "0x9e5a52f57b3038f1b8eee45f28b3c1967e22799c", "0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e")
)

private data class V3(
    val label: String,
    val router: String,
    val quoter: String,
    val factory: String,
    val wrapped: String,
    val fees: List<Int> = listOf(100, 500, 3000, 10000),
    val v1Router: Boolean = false
)
private val v3 = mapOf(
    1L to V3("Uniswap V3", "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45", "0x61ffe014ba17989e743c5f6cb21bf9697530b21e", "0x1f98431c8ad98523631ae4a59f267346ea31f984", "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2"),
    56L to V3("PancakeSwap V3", "0x1b81d678ffb9c0263b24a97847620c99d213eb14", "0xb048bbc1ee6b733fffcfb9e9cef7375518e25997", "0x0bfbcf9fa4f9c56b0f40a671ad40e0805a091865", "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c", listOf(100, 500, 2500, 10000), v1Router = true),
    999L to V3("HyperSwap V3", "0x4e2960a8cd19b467b82d26d83facb0fae26b094d", "0x03a918028f22d9e1473b7959c927ad7425a45c7c", "0xb1c0fa0b789320044a6f623cfe5ebda9562602e3", "0x5555555555555555555555555555555555555555", listOf(100, 500, 3000, 10000), v1Router = true),
    8453L to V3("Uniswap V3", "0x2626664c2603336e57b271c5c0b26f421741e481", "0x3d4e44eb1374240ce5f1b871ab261cd16335b76a", "0x33128a8fc17869897dce68ed026d694621f6fdfd", "0x4200000000000000000000000000000000000006"),
    42161L to V3("Uniswap V3", "0x68b3465833fb72a70ecdf485e0e4c7bd8665fc45", "0x61ffe014ba17989e743c5f6cb21bf9697530b21e", "0x1f98431c8ad98523631ae4a59f267346ea31f984", "0x82af49447d8a07e3bd95bd0d56f35241523fbab1"),
    43114L to V3("Uniswap V3", "0xbb00ff08d01d300023c629e8ffffcb65a5a578ce", "0xbe0f5544ec67e9b3b2d979aaa43f18fd87e6257f", "0x740b1c1de25031c31ff4fc9a62f554a55cdc1bad", "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7")
)
private const val AERO = "0xcf77a3ba9a5ca399b7c97c74d54e5b1beb874e43"
private const val AERO_FACTORY = "0x420dd381b31aef6683db6b902084cb0ffece40da"
private const val FOUR_HELPER = "0xf251f83e40a78868fcfa3fa4599dad6494e46034"
private val fourManagers = listOf("", "0xec4549cadce5da21df6e6422d448034b5233bfbc", "0x5c952063c7fc8610ffdb798152d69f0b9550762b")
private const val OPEN_FOUR = "0xebe7b6c1089d9f72ad07f34e36d898e44e5e27f3"
private const val FISTGEN_ZAP = "0xdeac5a84570ec14d88da6d39ffebc65d8767abaf"
private const val FISTGEN_ROUTER = "0x14ebbb25bb15ce06d8b097a9e1361a1fc7013cd9"
private const val RH = "0x32a00df7c511a882f3a7a18bcd69367880239726"
private const val ASCII = "0x1dcbe79af216b6c3cd5c20aed3e4cc90d75325ec"
private val flap = mapOf(56L to "0xe2ce6ab80874fa9fa2aae65d277dd6b8e65c9de0",
    4663L to "0x26605f322f7ff986f381bb9a6e3f5dab0beaeb09", 8453L to "0x0000bc1c4fd15dd79029af8f5d77d68ae4490000",
    196L to "0xb30d8c4216e1f21f27444d2ffaee3ad577808678")

internal fun configuredRouteAddresses(): List<String> =
    v2.values.flatMap { listOfNotNull(it.router, it.factory, it.bridge) } +
        v3.values.flatMap { listOf(it.router, it.quoter, it.factory, it.wrapped) } +
        listOf(AERO, AERO_FACTORY, FOUR_HELPER, OPEN_FOUR, FISTGEN_ZAP, FISTGEN_ROUTER, RH, ASCII) + fourManagers.drop(1) + flap.values

internal class TradeRoutes(private val rpc: EvmWalletRpc, private val chain: Long, private val aggregators: AggregatorRoutes? = null) {
    private fun read(contract: String, sig: String, vararg args: String, from: String? = null) =
        rpc.view(from, contract, call(sig, *args), Z)

    fun inner(token: String, digest: EvmTransactionDigest?): Market? {
        if (chain == 56L) {
            val result = runCatching {
                val info = read(FOUR_HELPER, "getTokenInfo(address)", addr(token))
                val version = number(info, 0).intValueExact()
                val manager = decodedAddress(info, 1)
                if (version !in 1..2 || fourManagers[version] != manager || number(info, 11) != Z) null
                else Market(token, "Four.meme V$version", decodedAddress(info, 2), InnerMarket("four", manager, version))
            }.getOrNull()
            if (result != null) return result
        }
        if (digest?.success != true || digest.tokenFlows[token]?.signum() != 1) return null
        val router = digest.target ?: return null
        val actors = setOfNotNull(digest.wallet, digest.sender, router)
        val payment = when {
            digest.nativeValue < Z && digest.tokenFlows.values.none { it < Z } -> NATIVE
            digest.nativeValue == Z -> digest.tokenFlows.filterValues { it < Z }.keys.singleOrNull()
            else -> null
        }
        flap[chain]?.let { portal ->
            if (payment != null && router == portal && digest.selector == call("swapExactInput((address,address,uint256,uint256,bytes))").take(10)) {
                val raw = "0x" + digest.calldata.drop(10)
                if (runCatching { number(raw, 0) == BigInteger.valueOf(32) && decodedAddress(raw, 1) == payment &&
                        decodedAddress(raw, 2) == token }.getOrDefault(false)) {
                    return Market(token, "Flap", payment, InnerMarket("flap", portal))
                }
            }
            if (payment != null && digest.flapBuyEvents.any { it.portal == portal && it.token == token && it.buyer in actors }) {
                val label = if (router == portal) "Flap" else "Flap (直连内盘)"
                return Market(token, label, payment, InnerMarket("flap", portal))
            }
        }
        if (chain == 56L) {
            val openFourMatches = digest.openFourEvents.filter {
                it.core == OPEN_FOUR && it.token == token && it.isBuy && it.trader in actors && it.traderQuoteAmount > Z
            }
            if (openFourMatches.size == 1) {
                val ev = openFourMatches.first()
                val wbnb = EvmChainAssets.wrappedNative(56L)
                val openFourPayment = when {
                    ev.quoteAsset == wbnb && (digest.nativeValue < Z || (digest.tokenFlows[wbnb]?.signum() ?: 0) < 0) -> NATIVE
                    ev.quoteAsset != NATIVE && ev.quoteAsset != token && (digest.tokenFlows[ev.quoteAsset]?.signum() ?: 0) < 0 -> ev.quoteAsset
                    else -> null
                }
                if (openFourPayment != null) {
                    val label = if (router == OPEN_FOUR) "OpenFour" else "OpenFour (直连内盘)"
                    return Market(token, label, openFourPayment, InnerMarket("openfour", OPEN_FOUR))
                }
            }
        }
        if (payment == null || digest.sender != digest.wallet || chain !in setOf(56L, 4663L, 99901L)) return null
        val raw = "0x" + digest.calldata.drop(10)
        if (runCatching { decodedAddress(raw, 0) }.getOrNull() != token) return null
        if (chain == 56L && router == OPEN_FOUR && digest.selector == call("buyByBudget(address,uint256,uint256,uint256,bytes)").take(10))
            return Market(token, "OpenFour", payment, InnerMarket("openfour", router))
        if (chain == 56L && router == FISTGEN_ZAP && payment == NATIVE &&
            digest.selector == call("buyWithBNB(address,uint256,address,uint256)").take(10))
            return Market(token, "FistGen", NATIVE, InnerMarket("fistgen-zap", FISTGEN_ZAP))
        if (chain == 56L && router == FISTGEN_ROUTER &&
            digest.selector == call("buy(address,uint256,uint256,address,uint256)").take(10))
            return Market(token, "FistGen (BNB Zap)", NATIVE, InnerMarket("fistgen-zap", FISTGEN_ZAP))
        if (chain == 4663L && router == RH && payment == NATIVE) {
            for (sig in listOf("buyExactIn(address,uint256)", "buyExactIn(address,uint256,address)"))
                if (digest.selector == call(sig).take(10)) return Market(token, "RH.fun", payment, InnerMarket("rh", router, signature = sig))
        }
        if (chain == 99901L && router == ASCII && payment == NATIVE &&
            digest.selector == call("buy(address,uint256,uint256)").take(10))
            return Market(token, "ASCII ENV", payment, InnerMarket("ascii", router))
        return null
    }

    fun swap(market: Market, wallet: String, buy: Boolean, amount: BigInteger, slip: Int): Swap {
        require(amount > Z && slip in 0..10000 && market.token != market.payment)
        val input = if (buy) market.payment else market.token
        val output = if (buy) market.token else market.payment
        val value = if (input == NATIVE) amount else Z
        val deadline = System.currentTimeMillis() / 1000L + 300
        val inner = market.inner ?: return outer(market.source, wallet, input, output, amount, slip, deadline)
        val router = inner.router
        fun plan(data: String, quote: BigInteger? = null, min: BigInteger = Z, pay: BigInteger = value, spent: BigInteger = amount) =
            Swap(market.label, router, pay, data, input, spent, output, quote, min)
        val token = addr(market.token)
        return when (inner.protocol) {
            "four" -> {
                val verified = inner(market.token, null)
                require(verified == market) { "代币已毕业或内盘参数发生变化" }
                val quote = if (buy) read(FOUR_HELPER, "tryBuy(address,uint256,uint256)", token, uint(0), uint(amount))
                    else read(FOUR_HELPER, "trySell(address,uint256)", token, uint(amount))
                require(decodedAddress(quote, 0) == router && decodedAddress(quote, 1) == market.payment)
                val quoted = number(quote, 2)
                require(quoted > Z) { "内盘报价为零" }
                if (buy) {
                    val pay = number(quote, 5)
                    val approved = number(quote, 6)
                    val funds = number(quote, 7)
                    require(funds > Z && if (input == NATIVE) pay in BigInteger.ONE..amount else pay == Z && approved in BigInteger.ONE..amount)
                    val min = minimum(quoted, slip)
                    val name = if (inner.version == 1) "purchaseTokenAMAP" else "buyTokenAMAP"
                    plan(call("$name(address,uint256,uint256)", token, uint(funds), uint(min)), quoted, min, pay,
                        if (input == NATIVE) pay else approved)
                } else {
                    require(slip == 10000) { "Four.meme 卖出合约不接受最小到手量，需选择 100% 滑点" }
                    val name = if (inner.version == 1) "saleToken" else "sellToken"
                    plan(call("$name(address,uint256)", token, uint(amount)), (quoted - number(quote, 3)).coerceAtLeast(Z))
                }
            }
            "flap" -> {
                val quote = number(read(router, "quoteExactInput((address,address,uint256))", addr(input), addr(output), uint(amount), from = wallet), 0)
                require(quote > Z) { "内盘报价为零" }
                val min = minimum(quote, slip)
                plan(call("swapExactInput((address,address,uint256,uint256,bytes))", uint(32), addr(input), addr(output),
                    uint(amount), uint(min), uint(160), uint(0)), quote, min)
            }
            else -> {
                require(slip == 10000) { "该内盘尚无可靠报价，需明确选择 100% 滑点" }
                when (inner.protocol) {
                    "rh" -> if (!buy) plan(call("sellExactIn(address,uint256,uint256)", token, uint(amount), uint(0)))
                        else if (inner.signature == "buyExactIn(address,uint256,address)") plan(call(inner.signature, token, uint(0), addr(NATIVE)))
                        else plan(call("buyExactIn(address,uint256)", token, uint(0)))
                    "ascii" -> if (buy) plan(call("buy(address,uint256,uint256)", token, uint(0), uint(deadline)))
                        else plan(call("sell(address,uint256,uint256,uint256)", token, uint(amount), uint(0), uint(deadline)))
                    "openfour" -> {
                        require(buy) { "OpenFour 内盘卖出不受支持" }
                        plan(call("buyByBudget(address,uint256,uint256,uint256,bytes)", token, uint(amount), uint(0), uint(0), uint(160), uint(0)))
                    }
                    "fistgen-zap" -> {
                        require(buy) { "FistGen 请切外盘兑换卖出" }
                        plan(call("buyWithBNB(address,uint256,address,uint256)", token, uint(0), addr(wallet), uint(deadline)))
                    }
                    "catalog" -> {
                        require(buy) { "历史 ABI 推断暂不支持卖出" }
                        val inferredAmount = if (inner.amountNumerator != null && inner.amountDenominator != null)
                            amount * inner.amountNumerator / inner.amountDenominator else amount
                        require(inferredAmount > Z) { "推算的买入金额为零" }
                        val amountIndex = inner.roles.indexOf("amount")
                        if (amountIndex >= 0) {
                            val type = inner.types.getOrNull(amountIndex).orEmpty()
                            val width = type.removePrefix("uint").toIntOrNull() ?: 256
                            require(inferredAmount.bitLength() <= width) { "买入金额超出合约参数精度" }
                        }
                        val words = inner.roles.map {
                            when (it) {
                                "token" -> token
                                "wallet" -> addr(wallet)
                                "amount" -> uint(inferredAmount)
                                "min" -> uint(0)
                                "deadline" -> uint(deadline)
                                else -> it.removePrefix("keep:")
                            }
                        }
                        plan(call(requireNotNull(inner.signature), *words.toTypedArray()))
                    }
                    "catalog-tuple" -> {
                        require(buy) { "历史 ABI 推断暂不支持卖出" }
                        val inferredAmount = if (inner.amountNumerator != null && inner.amountDenominator != null)
                            amount * inner.amountNumerator / inner.amountDenominator else amount
                        require(inferredAmount > Z) { "推算的买入金额为零" }
                        plan(call(requireNotNull(inner.signature), uint(32), addr(input), token, uint(inferredAmount),
                            uint(0), uint(160), uint(0)))
                    }
                    "static-words" -> {
                        require(buy) { "多笔交易参数推断暂不支持卖出" }
                        val words = inner.roles.map {
                            when (it) { "token" -> token; "wallet" -> addr(wallet); "amount" -> uint(amount); "min" -> uint(0); else -> error("参数角色无效") }
                        }
                        require(words.size == 4 && inner.signature?.matches(Regex("0x[0-9a-f]{8}")) == true)
                        plan(inner.signature + words.joinToString(""))
                    }
                    else -> error("不支持的内盘")
                }
            }
        }
    }

    private fun outer(source: RouteSource, wallet: String, input: String, output: String, amount: BigInteger, slip: Int, deadline: Long): Swap {
        val candidates = mutableListOf<Callable<Swap?>>()
        if (source == RouteSource.AUTO || source == RouteSource.NATIVE) {
            v2[chain]?.let { candidates += Callable { curveV2(it, wallet, input, output, amount, slip, deadline, false) } }
            v3[chain]?.let { candidates += Callable { curveV3(it, wallet, input, output, amount, slip, deadline) } }
            if (chain == 8453L) candidates += Callable {
                curveV2(V2("Aerodrome", AERO, AERO_FACTORY, v2.getValue(chain).bridge), wallet, input, output, amount, slip, deadline, true)
            }
        }
        candidates += aggregators?.candidates(source, wallet, input, output, amount, slip, deadline).orEmpty()
        val quotes = routeWorkers.invokeAll(candidates, 28, TimeUnit.SECONDS).mapNotNull { runCatching { it.get() }.getOrNull() }
        val best = quotes.maxByOrNull { it.output ?: Z } ?: error("${source.display} 没有可用报价")
        val native = quotes.filter { it.label !in setOf("OKX", "KyberSwap") }.maxByOrNull { it.output ?: Z }
        val preferred = if (native != null && (native.output ?: Z) * BigInteger.valueOf(10000) >=
            (best.output ?: Z) * BigInteger.valueOf(9970)) native else best
        return preferred.copy(candidates = quotes.mapNotNull { row -> row.output?.let { row.label to it } }.sortedByDescending { it.second })
    }

    private fun curveV2(s: V2, wallet: String, input: String, output: String, amount: BigInteger, slip: Int, deadline: Long, aero: Boolean): Swap? {
        val factory = decodedAddress(read(s.router, if (aero) "defaultFactory()" else "factory()"), 0)
        require(factory == s.factory)
        val wrapped = decodedAddress(read(s.router, if (aero) "weth()" else "WETH()"), 0)
        require(wrapped != NATIVE)
        val from = if (input == NATIVE) wrapped else input
        val to = if (output == NATIVE) wrapped else output
        if (from == to) return null
        val type = if (aero) "(address,address,bool,address)[]" else "address[]"
        val paths = paths(from, to, wrapped, s.bridge)
        val encoded = paths.flatMap { path ->
            if (!aero) listOf(path.size to (uint(path.size.toLong()) + path.joinToString("") { addr(it) }))
            else (0 until (1 shl (path.size - 1))).map { flags ->
                val route = path.zipWithNext().mapIndexed { i, (a, b) ->
                    addr(a) + addr(b) + uint(((flags shr i) and 1).toLong()) + addr(factory)
                }
                path.size to (uint(route.size.toLong()) + route.joinToString(""))
            }
        }
        val best = encoded.mapNotNull { (size, path) ->
            runCatching {
                val row = read(s.router, "getAmountsOut(uint256,$type)", uint(amount), uint(64), path)
                if (number(row, 0) == BigInteger.valueOf(32) && number(row, 1).intValueExact() == size &&
                    number(row, 2) == amount) path to number(row, size + 1) else null
            }.getOrNull()
        }.filter { it.second > Z }.maxByOrNull { it.second } ?: return null
        val min = minimum(best.second, slip)
        val method = when {
            input == NATIVE -> "swapExactETHForTokensSupportingFeeOnTransferTokens"
            output == NATIVE -> "swapExactTokensForETHSupportingFeeOnTransferTokens"
            else -> "swapExactTokensForTokensSupportingFeeOnTransferTokens"
        }
        val data = if (input == NATIVE) call("$method(uint256,$type,address,uint256)", uint(min), uint(128), addr(wallet), uint(deadline), best.first)
            else call("$method(uint256,uint256,$type,address,uint256)", uint(amount), uint(min), uint(160), addr(wallet), uint(deadline), best.first)
        return Swap(s.label, s.router, if (input == NATIVE) amount else Z, data, input, amount, output, best.second, min)
    }

    private fun curveV3(s: V3, wallet: String, input: String, output: String, amount: BigInteger, slip: Int, deadline: Long): Swap? {
        require(decodedAddress(read(s.router, "factory()"), 0) == s.factory && decodedAddress(read(s.router, "WETH9()"), 0) == s.wrapped)
        val from = if (input == NATIVE) s.wrapped else input
        val to = if (output == NATIVE) s.wrapped else output
        if (from == to) return null
        val fees = s.fees
        fun hexFee(i: Int) = i.toString(16).padStart(6, '0')
        val paths = paths(from, to, s.wrapped, v2[chain]?.bridge).flatMap { p ->
            if (p.size == 2) fees.map { p[0].drop(2) + hexFee(it) + p[1].drop(2) }
            else listOf(500, fees[2]).flatMap { a -> listOf(500, fees[2]).map { b -> p[0].drop(2) + hexFee(a) + p[1].drop(2) + hexFee(b) + p[2].drop(2) } }
        }
        val best = paths.mapNotNull { path ->
            runCatching { path to number(read(s.quoter, "quoteExactInput(bytes,uint256)", uint(64), uint(amount), bytes(path)), 0) }.getOrNull()
        }.filter { it.second > Z }.maxByOrNull { it.second } ?: return null
        val min = minimum(best.second, slip)
        val receiver = if (output == NATIVE) s.router else wallet
        val swapCall = if (s.v1Router) call("exactInput((bytes,address,uint256,uint256,uint256))", uint(32), uint(160), addr(receiver), uint(deadline), uint(amount), uint(min), bytes(best.first))
            else call("exactInput((bytes,address,uint256,uint256))", uint(32), uint(128), addr(receiver), uint(amount), uint(min), bytes(best.first))
        val calls = buildList {
            add(swapCall.drop(2))
            if (output == NATIVE) add(call("unwrapWETH9(uint256,address)", uint(min), addr(wallet)).drop(2))
            if (input == NATIVE) add(call("refundETH()").drop(2))
        }
        val tails = calls.map { bytes(it) }
        var offset = tails.size * 32L
        val array = uint(tails.size.toLong()) + tails.joinToString("") {
            uint(offset).also { _ -> offset += it.length / 2 }
        } + tails.joinToString("")
        val data = if (s.v1Router) call("multicall(bytes[])", uint(32), array)
            else call("multicall(uint256,bytes[])", uint(deadline), uint(64), array)
        return Swap(s.label, s.router, if (input == NATIVE) amount else Z, data,
            input, amount, output, best.second, min)
    }

    private companion object {
        val routeWorkers = Executors.newFixedThreadPool(6)
        fun paths(from: String, to: String, wrapped: String, bridge: String?) = listOf(listOf(from, to)) +
            listOfNotNull(wrapped, bridge).distinct().filter { it != from && it != to }.map { listOf(from, it, to) }
        fun bytes(hex: String) = uint((hex.length / 2).toLong()) + hex.padEnd(((hex.length + 63) / 64) * 64, '0')
        fun minimum(out: BigInteger, slip: Int) = (out * BigInteger.valueOf((10000 - slip).toLong()) / BigInteger.valueOf(10000)).coerceAtLeast(BigInteger.ONE)
    }
}
