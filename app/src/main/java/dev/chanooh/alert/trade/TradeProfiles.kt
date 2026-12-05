package dev.chanooh.alert.trade

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.math.BigDecimal

internal data class TradeChainProfile(
    val id: Long, val name: String, val symbol: String, val decimals: Int, val rpcs: List<String>,
    val quickAmounts: List<String>, val assetAmounts: Map<String, List<String>> = emptyMap(),
    val relayTarget: String = ""
) {
    fun json() = JSONObject()
        .put("chainId", id).put("name", name).put("nativeSymbol", symbol).put("nativeDecimals", decimals)
        .put("rpcUrls", JSONArray(rpcs)).put("quickAmounts", JSONArray(quickAmounts))
        .put("assetQuickAmounts", JSONObject().apply { assetAmounts.forEach { (asset, values) -> put(asset, JSONArray(values)) } })
        .put("relayTarget", relayTarget)
}

internal data class TradeRelay(val base: String = "", val token: String = "")
internal data class Holding(val address: String, val label: String, val balance: String, val usd: BigDecimal? = null)
internal object TradeProfiles {
    private data class BuiltIn(val id: Long, val name: String, val symbol: String, val amounts: String, val url: String = "")
    private val eth = "0.01,0.03,0.05,0.1"
    private val builtIns = linkedMapOf(
        "bsc" to BuiltIn(56, "BSC", "BNB", "0.05,0.1,0.2,0.5", "https://bsc-dataseed.binance.org"),
        "base" to BuiltIn(8453, "Base", "ETH", eth, "https://mainnet.base.org"),
        "ethereum" to BuiltIn(1, "Ethereum", "ETH", eth, "https://ethereum.publicnode.com"),
        "arbitrum" to BuiltIn(42161, "Arbitrum", "ETH", eth, "https://arb1.arbitrum.io/rpc"),
        "xlayer" to BuiltIn(196, "X Layer", "OKB", "0.2,0.5,1,2"),
        "hyperevm" to BuiltIn(999, "HyperEVM", "HYPE", "0.5,1,2,5"),
        "robinhood" to BuiltIn(4663, "Robinhood", "ETH", eth),
        "arc" to BuiltIn(5042, "Arc", "USDC", "10,25,50,100"),
        "elysium" to BuiltIn(99901, "Elysium", "HYPE", "0.5,1,2,5", "https://rpc.elysium.kinetiq.xyz"),
        "avalanche" to BuiltIn(43114, "Avalanche", "AVAX", "0.1,0.5,1,2", "https://api.avax.network/ext/bc/C/rpc"),
        "zero" to BuiltIn(33002, "Zero EVM", "ZRO", "1,5,10,25", "https://public.evm.zero.layerzero.network")
    )
    fun defaults() = builtIns.values.map { TradeChainProfile(it.id, it.name, it.symbol, 18, split(it.url), split(it.amounts)) }
    fun split(value: String) = value.split(',', '\n').map(String::trim).filter(String::isNotEmpty).distinct()
    private fun strings(row: JSONObject, key: String): List<String> {
        val values = row.optJSONArray(key) ?: return split(row.optString(key))
        return (0 until values.length()).map { values.getString(it) }
    }
    fun https(url: String): URL {
        try {
            val uri = URI(url)
            require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null && uri.fragment == null)
            return uri.toURL()
        } catch (_: Exception) { throw IllegalArgumentException("RPC 必须使用有效的 HTTPS 地址") }
    }
    fun validate(profile: TradeChainProfile): TradeChainProfile {
        require(profile.id > 0 && profile.name.isNotBlank() && profile.name.length <= 48 &&
            profile.symbol.isNotBlank() && profile.symbol.length <= 16 && profile.decimals in 0..255 &&
            profile.rpcs.size <= 12 && profile.quickAmounts.size <= 8) { "链配置格式不正确" }
        profile.rpcs.forEach(::https)
        require(profile.relayTarget.isEmpty() || profile.relayTarget.matches(Regex("[a-z0-9][a-z0-9_-]{0,63}"))) { "中转目标 ID 无效" }
        require(profile.quickAmounts.all { TokenAmounts.parse(it, profile.decimals).signum() > 0 }) { "快捷金额必须大于零" }
        require(profile.assetAmounts.size <= 128 && profile.assetAmounts.all { (asset, values) ->
            EvmAbi.address(asset) == asset && values.size <= 8 && values.all { it.length <= 80 && it.matches(Regex("[0-9]+(\\.[0-9]+)?")) }
        }) { "代币快捷金额无效" }
        return profile
    }
    private fun row(value: JSONObject, builtIn: BuiltIn? = null): TradeChainProfile {
        val id = builtIn?.id ?: value.getLong("chainId")
        val quick = strings(value, "quickAmounts").ifEmpty { split(builtIn?.amounts ?: eth) }
        val assets = value.optJSONObject("assetQuickAmounts")
        val assetAmounts = assets?.keys()?.asSequence()?.associate { EvmAbi.address(it) to strings(assets, it) }.orEmpty()
        val endpoints = value.optJSONArray("endpoints")
        val registryUrls = endpoints?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("url")?.takeIf(String::isNotBlank) } }.orEmpty()
        return validate(TradeChainProfile(id, builtIn?.name ?: value.optString("name", "EVM $id"), builtIn?.symbol ?: value.optString("nativeSymbol", "ETH"),
            value.optInt("nativeDecimals", 18),
            (strings(value, "rpcUrls") + strings(value, "rpcUrl") + registryUrls).distinct().take(12),
            quick, assetAmounts, value.optString("relayTarget")))
    }
    fun importJson(input: String): List<TradeChainProfile> {
        require(input.toByteArray(Charsets.UTF_8).size <= 2 * 1024 * 1024) { "配置文件过大" }
        val parsed = if (input.trimStart().startsWith("[")) JSONObject().put("chains", JSONArray(input)) else JSONObject(input)
        val trade = parsed.optJSONObject("trade") ?: parsed
        val out = linkedMapOf<Long, TradeChainProfile>()
        trade.optJSONObject("chainProfiles")?.let { profiles ->
            profiles.keys().forEach { key -> builtIns[key]?.let { b -> out[b.id] = row(profiles.getJSONObject(key), b) } }
        }
        for (key in listOf("chains", "customChains")) {
            val rows = trade.optJSONArray(key) ?: continue
            require(rows.length() <= 100) { "链配置过多" }
            for (i in 0 until rows.length()) {
                val value = rows.getJSONObject(i)
                val id = value.optLong("chainId", -1)
                if (id <= 0 || value.optString("name").equals("solana", true)) continue
                val b = builtIns.values.find { it.id == id }
                val current = row(value, b)
                val prior = out[id]
                out[id] = if (prior == null) current else prior.copy(rpcs = (prior.rpcs + current.rpcs).distinct().take(12))
            }
        }
        require(out.isNotEmpty()) { "未找到 EVM 链配置" }
        return out.values.toList()
    }
}

internal class TradeStorage(context: Context) : TradeOrders {
    private val profiles = context.getSharedPreferences("evm_trade_profiles", Context.MODE_PRIVATE)
    private val orders = context.getSharedPreferences("evm_trade_orders", Context.MODE_PRIVATE)
    private val relaySecrets = dev.chanooh.alert.security.SecretStore(context)
    fun chains(): List<TradeChainProfile> = profiles.getString("chains", null)?.let(TradeProfiles::importJson) ?: TradeProfiles.defaults()
    fun writeChains(list: List<TradeChainProfile>) {
        require(list.isNotEmpty() && list.size <= 100)
        check(profiles.edit().putString("chains", JSONObject().put("chains", JSONArray(list.map { it.json() })).toString()).commit())
    }
    fun relay() = TradeRelay(profiles.getString("relay_base", "").orEmpty(), relaySecrets.getTradeRelayToken())
    fun tradeFlag(key: String) = profiles.getBoolean(key, false)
    fun defaultRoute() = runCatching { RouteSource.valueOf(profiles.getString("outer_route", "AUTO").orEmpty()) }.getOrDefault(RouteSource.AUTO)
    fun writeOptions(unlimited: Boolean, preApprove: Boolean, source: RouteSource) {
        profiles.edit().putBoolean("unlimited", unlimited).putBoolean("pre_approve", preApprove).putString("outer_route", source.name).apply()
    }
    fun okx() = OkxAccess(relaySecrets.getTradingApiSecret("okx_key"), relaySecrets.getTradingApiSecret("okx_secret"),
        relaySecrets.getTradingApiSecret("okx_passphrase"))
    fun kyberKey() = relaySecrets.getTradingApiSecret("kyber_key")
    fun ankrKey() = relaySecrets.getTradingApiSecret("ankr_key")
    fun writeAnkrKey(key: String) { relaySecrets.setTradingApiSecret("ankr_key", key) }
    fun writeAggregators(okx: OkxAccess, kyber: String) {
        require(okx.configured || listOf(okx.key, okx.secret, okx.passphrase).all(String::isEmpty)) { "OKX 凭据必须填齐" }
        relaySecrets.setTradingApiSecret("okx_key", okx.key)
        relaySecrets.setTradingApiSecret("okx_secret", okx.secret)
        relaySecrets.setTradingApiSecret("okx_passphrase", okx.passphrase)
        relaySecrets.setTradingApiSecret("kyber_key", kyber)
    }
    fun tracked(chain: Long): Set<String> = profiles.getStringSet("tracked:$chain", emptySet()).orEmpty().toSet()
    fun track(chain: Long, token: String) {
        val next = tracked(chain) + EvmAbi.address(token)
        require(next.size <= 200) { "自选持仓已满" }
        check(profiles.edit().putStringSet("tracked:$chain", next).commit())
    }
    fun untrack(chain: Long, token: String) {
        check(profiles.edit().putStringSet("tracked:$chain", tracked(chain) - token).commit())
    }
    fun writeRelay(value: TradeRelay) {
        if (value.base.isNotEmpty()) {
            val base = TradeProfiles.https(value.base)
            require(base.query == null && base.path in listOf("", "/") && value.token.length >= 32) { "中转需要 HTTPS 根地址和有效令牌" }
        }
        relaySecrets.setTradeRelayToken(if (value.base.isEmpty()) "" else value.token)
        check(profiles.edit().putString("relay_base", value.base).commit())
    }
    override fun all(): List<TradeOrder> = orders.all.values.map { decodeOrder(JSONObject(it as String)) }.sortedByDescending { it.createdAt }
    override fun write(order: TradeOrder) {
        check(orders.edit().putString("${order.chainId}:${order.hash}", encodeOrder(order).toString()).commit()) { "订单无法保存" }
    }
    private fun encodeOrder(r: TradeOrder) = JSONObject().put("chain", r.chainId).put("hash", r.hash).put("raw", r.raw)
        .put("wallet", r.wallet).put("to", r.to).put("data", r.data).put("value", r.value.toString()).put("nonce", r.nonce.toString())
        .put("gas", r.gas.toString()).put("price", r.gasPrice.toString()).put("action", r.action).put("token", r.token)
        .put("created", r.createdAt).put("status", r.status.name).put("replaces", r.replaces).put("priorityFee", r.priorityFee?.toString())
    private fun decodeOrder(r: JSONObject) = TradeOrder(r.getLong("chain"), r.getString("hash"), r.getString("raw"),
        r.getString("wallet"), r.getString("to"), r.getString("data"), r.getString("value").toBigInteger(), r.getString("nonce").toBigInteger(),
        r.getString("gas").toBigInteger(), r.getString("price").toBigInteger(), r.getString("action"), r.getString("token"), r.getLong("created"),
        OrderStatus.valueOf(r.getString("status")), r.optString("replaces").ifEmpty { null },
        r.optString("priorityFee").takeIf { it.isNotBlank() && it != "null" }?.toBigInteger())
}
