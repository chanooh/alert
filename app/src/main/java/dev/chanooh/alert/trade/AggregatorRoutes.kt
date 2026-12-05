package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.net.URLEncoder
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal enum class RouteSource(val display: String) { AUTO("自动比价"), NATIVE("原生 DEX"), KYBER("KyberSwap"), OKX("OKX") }
internal data class OkxAccess(val key: String, val secret: String, val passphrase: String) {
    val configured get() = key.isNotEmpty() && secret.isNotEmpty() && passphrase.isNotEmpty()
}

internal class AggregatorRoutes(
    private val chain: Long, private val http: TradeHttpClient, private val rpc: EvmWalletRpc,
    private val relay: TradeRelay, private val okx: OkxAccess, private val kyberKey: String
) {
    private val z = BigInteger.ZERO
    private val relayBase = relay.base.takeIf(String::isNotEmpty)?.let(TradeProfiles::https)
    fun candidates(source: RouteSource, wallet: String, input: String, output: String, amount: BigInteger,
                   slippage: Int, deadline: Long): List<java.util.concurrent.Callable<Swap?>> = buildList {
        if (source in setOf(RouteSource.AUTO, RouteSource.KYBER) && chain in slugs)
            add(java.util.concurrent.Callable { kyber(wallet, input, output, amount, slippage, deadline) })
        if (source in setOf(RouteSource.AUTO, RouteSource.OKX) && okx.configured)
            add(java.util.concurrent.Callable { okx(wallet, input, output, amount, slippage) })
    }

    private fun read(url: String, target: String, headers: Map<String, String>, data: JSONObject? = null): JSONObject {
        val result = http.execute(TradeProfiles.https(url), if (data == null) "GET" else "POST",
            data?.toString()?.toByteArray(), headers, true, relayBase, target, relay.token)
        if (result.status != 200) throw IOException("行情 API 不可用（HTTP ${result.status}）")
        return JSONObject(result.body.toString(Charsets.UTF_8))
    }
    private fun query(vararg args: Pair<String, Any>) = args.joinToString("&") { (name, value) ->
        "$name=" + URLEncoder.encode(value.toString(), "UTF-8")
    }
    private fun asset(addr: String) = if (addr == NATIVE) API_NATIVE else addr
    private fun raw(value: String): BigInteger {
        val n = if (value.startsWith("0x")) EvmRpcClient.quantity(value) else {
            require(value.matches(Regex("[0-9]{1,78}")))
            value.toBigInteger()
        }
        require(n.signum() >= 0 && n.bitLength() <= 256)
        return n
    }
    private fun threshold(quote: BigInteger, slip: Int) = quote * BigInteger.valueOf((10000 - slip).toLong()) / BigInteger.valueOf(10000)
    private fun contract(addr: String): Boolean {
        val code = rpc.string("eth_getCode", JSONArray().put(addr).put("latest"))
        return EvmRpcClient.hexBytes(code, 1, 131072) && code.drop(2).any { it != '0' }
    }
    private fun kyber(wallet: String, input: String, output: String, amount: BigInteger, slip: Int, deadline: Long): Swap {
        val inAsset = asset(input)
        val outAsset = asset(output)
        val slug = slugs.getValue(chain)
        val host = if (kyberKey.isNotEmpty()) "https://api.kyberswap.com/swap" else "https://aggregator-api.kyberswap.com"
        val base = "$host/$slug/api/v1/"
        val prefix = "kyber-$chain"
        val headers = mutableMapOf("x-client-id" to "alert-app", "content-type" to "application/json")
        if (kyberKey.isNotEmpty()) headers["x-api-key"] = kyberKey
        val route = read(base + "routes?" + query("tokenIn" to inAsset, "tokenOut" to outAsset, "amountIn" to amount,
            "excludeRFQSources" to true), "$prefix-routes", headers)
        require(route.optInt("code", -1) == 0)
        val routeData = route.getJSONObject("data")
        val summary = routeData.getJSONObject("routeSummary")
        require(address(routeData.getString("routerAddress")) == KYBER && address(summary.getString("tokenIn")) == inAsset &&
            address(summary.getString("tokenOut")) == outAsset && raw(summary.getString("amountIn")) == amount &&
            raw(summary.getString("amountOut")) > z && summary.getJSONArray("route").length() > 0)
        val built = read(base + "route/build", "$prefix-build", headers, JSONObject().put("routeSummary", summary)
            .put("sender", wallet).put("recipient", wallet).put("slippageTolerance", slip)
            .put("ignoreCappedSlippage", slip > 2000).put("enableGasEstimation", false).put("deadline", deadline))
        require(built.optInt("code", -1) == 0)
        val row = built.getJSONObject("data")
        val quote = raw(row.getString("amountOut"))
        val value = if (input == NATIVE) amount else z
        val data = row.getString("data")
        require(quote > z && address(row.getString("routerAddress")) == KYBER && raw(row.getString("amountIn")) == amount &&
            raw(row.getString("transactionValue")) == value && contract(KYBER))
        val min = kyberMinimum(data, inAsset, outAsset, wallet, amount, quote, slip)
        return Swap("KyberSwap", KYBER, value, data, input, amount, output, quote, min)
    }

    internal fun kyberMinimum(data: String, input: String, output: String, wallet: String, amount: BigInteger, quote: BigInteger, slip: Int): BigInteger {
        require(EvmRpcClient.hexBytes(data, 4, 131072))
        val args = "0x" + data.drop(10)
        fun offset(i: Int) = number(args, i).intValueExact().let {
            require(it >= 0 && it % 32 == 0 && it < args.length / 2)
            it / 32
        }
        val desc = when (data.take(10).lowercase()) {
            call("swap((address,address,bytes,$DESC,bytes))").take(10) ->
                offset(0).let { it + offset(it + 3) }
            call("swapSimpleMode(address,$DESC,bytes,bytes)").take(10) -> offset(1)
            else -> error("KyberSwap 的合约参数未识别")
        }
        require(decodedAddress(args, desc) == input && decodedAddress(args, desc + 1) == output &&
            decodedAddress(args, desc + 6) == wallet && number(args, desc + 7) == amount)
        require(number(args, desc + 9).and(BigInteger.valueOf(27)) == z && number(args, desc + offset(desc + 10)) == z)
        val feeArray = desc + offset(desc + 5)
        val fees = number(args, feeArray).intValueExact()
        require(fees in 0..32 && (1..fees).all { number(args, feeArray + it) == z })
        val min = number(args, desc + 8)
        require(min > z && min >= threshold(quote, slip))
        return min
    }

    private fun okxRequest(path: String, target: String, query: String): JSONArray {
        val full = "$path?$query"
        val stamp = timestamp.format(Instant.now())
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(okx.secret.toByteArray(), "HmacSHA256")) }
        val sig = Base64.getEncoder().encodeToString(mac.doFinal((stamp + "GET" + full).toByteArray()))
        val result = read("https://web3.okx.com$full", target, mapOf("OK-ACCESS-KEY" to okx.key,
            "OK-ACCESS-SIGN" to sig, "OK-ACCESS-TIMESTAMP" to stamp, "OK-ACCESS-PASSPHRASE" to okx.passphrase))
        require(result.optString("code") == "0") { "OKX 未返回可用路线" }
        return result.getJSONArray("data")
    }

    fun inventory(wallet: String): Map<String, Holding> {
        check(okx.configured)
        val rows = okxRequest("/api/v6/dex/balance/all-token-balances-by-address", "okx-holdings",
            query("address" to wallet, "chains" to chain, "excludeRiskToken" to "1"))
        return buildMap {
            for (i in 0 until rows.length()) {
                val assets = rows.getJSONObject(i).getJSONArray("tokenAssets")
                for (j in 0 until assets.length()) runCatching {
                    val asset = assets.getJSONObject(j)
                    if (asset.optLong("chainIndex") != chain || asset.optBoolean("isRiskToken")) return@runCatching
                    val owner = asset.optString("address")
                    if (owner.isNotEmpty() && !owner.equals(wallet, true)) return@runCatching
                    val address = address(asset.getString("tokenContractAddress"))
                    if (address in setOf(NATIVE, API_NATIVE)) return@runCatching
                    val units = raw(asset.getString("rawBalance"))
                    if (units <= z) return@runCatching
                    val balance = TokenAmounts.format(units, asset.getInt("decimals"))
                    val symbol = asset.optString("symbol").replace(Regex("[\\p{C}]"), "").take(24).ifBlank { address.take(10) }
                    val usd = asset.optString("tokenPrice").takeIf { it.length <= 64 }?.toBigDecimalOrNull()
                        ?.takeIf { it.signum() > 0 }?.multiply(balance.toBigDecimal())
                    put(address, Holding(address, symbol, "$balance $symbol", usd))
                }
            }
        }
    }
    private fun okx(wallet: String, input: String, output: String, amount: BigInteger, slip: Int): Swap {
        val prefix = "/api/v6/dex/aggregator"
        val supported = okxRequest("$prefix/supported/chain", "okx-chains", query("chainIndex" to chain))
        val chainData = (0 until supported.length()).map { supported.getJSONObject(it) }.firstOrNull { it.optLong("chainIndex") == chain }
            ?: error("OKX 不支持当前链")
        val spender = address(chainData.getString("dexTokenApproveAddress"))
        val row = okxRequest("$prefix/swap", "okx-swap", query("chainIndex" to chain, "fromTokenAddress" to asset(input),
            "toTokenAddress" to asset(output), "amount" to amount, "userWalletAddress" to wallet,
            "slippagePercent" to java.math.BigDecimal.valueOf(slip.toLong(), 2).stripTrailingZeros().toPlainString(),
            "swapMode" to "exactIn")).getJSONObject(0)
        val route = row.getJSONObject("routerResult")
        val tx = row.getJSONObject("tx")
        val value = if (input == NATIVE) amount else z
        val expires = route.optString("swapMode", "exactIn")
        val quote = raw(route.getString("toTokenAmount"))
        val min = raw(tx.getString("minReceiveAmount"))
        val target = address(tx.getString("to"))
        val data = tx.getString("data")
        require(route.optLong("chainIndex") == chain && address(route.getJSONObject("fromToken").getString("tokenContractAddress")) == asset(input)
            && address(route.getJSONObject("toToken").getString("tokenContractAddress")) == asset(output)
            && raw(route.getString("fromTokenAmount")) == amount && address(tx.getString("from")) == wallet
            && raw(tx.optString("value", "0")) == value && quote > z && min >= threshold(quote, slip)
            && (slip == 10000 || min > z) && tx.getString("slippagePercent").toBigDecimal().compareTo(java.math.BigDecimal.valueOf(slip.toLong(), 2)) == 0
            && expires.equals("exactIn", true) && route.getJSONArray("dexRouterList").length() > 0 && target != NATIVE
            && EvmRpcClient.hexBytes(data, 4, 131072) && contract(target))
        if (input != NATIVE) {
            val approval = okxRequest("$prefix/approve-transaction", "okx-approve", query("chainIndex" to chain,
                "tokenContractAddress" to input, "approveAmount" to amount)).getJSONObject(0)
            require(address(approval.getString("dexContractAddress")) == spender &&
                approval.getString("data").equals(call("approve(address,uint256)", addr(spender), uint(amount)), true) && contract(spender))
        }
        return Swap("OKX", target, value, data, input, amount, output, quote, min, spender)
    }
    private companion object {
        const val API_NATIVE = "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
        const val KYBER = "0x6131b5fae19ea4f9d964eac0408e4408b66337b5"
        const val DESC = "(address,address,address[],uint256[],address[],uint256[],address,uint256,uint256,uint256,bytes)"
        val timestamp = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
        val slugs = mapOf(1L to "ethereum", 56L to "bsc", 42161L to "arbitrum", 8453L to "base", 43114L to "avalanche",
            999L to "hyperevm", 4663L to "robinhood", 5042L to "arc")
    }
}
