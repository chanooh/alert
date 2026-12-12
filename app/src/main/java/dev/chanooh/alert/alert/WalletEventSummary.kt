package dev.chanooh.alert.alert

import java.math.BigDecimal
import java.math.BigInteger
import org.json.JSONObject

internal fun walletEventSummary(event: JSONObject): String? {
    val chain = event.optString("chain").takeIf { it.isNotBlank() } ?: return null
    val kind = when (event.optString("kind")) {
        "swap" -> when (event.optString("direction")) {
            "buy" -> "外盘买入"
            "sell" -> "外盘卖出"
            else -> "外盘兑换"
        }
        "curve-buy", "launch-buy" -> "内盘买入"
        "curve-sell" -> "内盘卖出"
        "curve-candidate", "internal-buy-candidate" -> "疑似内盘买入"
        "bridge-start" -> "发起跨链"
        "bridge-suspected" -> "疑似跨链"
        "bridge-delivered" -> "跨链已到账"
        "token-mint", "nft-mint", "nft-mint-candidate", "nft-reservation", "mint-ticket", "nft-open-request", "nft-upgrade-request" -> "铸造"
        "btc-mint-commit" -> "BTC 铸造 Commit"
        "btc-protocol" -> "BTC 协议交互"
        "btc-anchor-rotation" -> "BTC 疑似换号"
        "nft-mint-assisted" -> "协助铸造"
        "batch-gas-funding", "batch-distribution", "batch-transfer" -> "批量分发"
        "buy-consensus-urgent" -> "多组扎堆买入"
        "mint-consensus-urgent" -> "多组扎堆 Mint"
        "paid-contract-cluster", "free-contract-cluster" -> "多组信号"
        "ido-participation" -> "疑似认购"
        else -> event.optString("kind")
    }
    val groups = event.optJSONArray("groups")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    val flows = event.optJSONArray("flows")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
    fun legs(direction: String) = flows.filter { it.optString("direction") == direction }.take(2).mapNotNull { leg ->
        val digits = leg.optString("atoms")
        if (!digits.matches(Regex("[1-9][0-9]{0,77}"))) return@mapNotNull null
        val decimal = leg.optInt("decimals", -1)
        val asset = leg.optString("symbol").ifBlank { leg.optString("asset").let {
            if (it == "native") "" else if (it.length > 14) "${it.take(6)}…${it.takeLast(4)}" else it
        } }
        if (decimal !in 0..255) {
            return@mapNotNull if (asset.isNotBlank()) asset else "$digits 原子单位"
        }
        val amount = AlertAmountFormatter.compactBigDecimal(BigDecimal(BigInteger(digits), decimal))
        val confidence = event.optString("confidence")
        val reason = event.optString("reason")
        val estimatedIn = direction == "in" && leg.optString("asset") == "native" && confidence in setOf(
            "swap-log+token-outflow+unwrap", "v4-swap+token-outflow",
            "okx-v3-receiver+swap+token-flow+unwrap", "okx-order+token-flow+unwrap",
            "router-swap+wallet-flow+unwrap", "router-swap+wallet-flow+wrapped-burn",
            "lifi-swap+wallet-flow+native-estimated"
        )
        val estimatedOut = direction == "out" && leg.optString("asset") == "native" && (
            confidence in setOf("lifi-swap+wallet-flow+native-estimated", "dbc-swap+mint-account+asset-flow") ||
                reason.contains("估计流出") || reason.contains("未扣退款") || reason.contains("可能包含费用")
        )
        "${if (estimatedIn || estimatedOut) "~" else ""}$amount $asset".trim()
    }
    val out = legs("out").joinToString(" + ")
    val incoming = legs("in").joinToString(" + ")
    return listOfNotNull(
        listOf(chain, kind, event.optString("protocol"), event.optString("destination")).filter { it.isNotBlank() }.joinToString(" · "),
        groups.joinToString(" / ").takeIf { it.isNotBlank() },
        listOf(out, incoming).filter { it.isNotBlank() }.joinToString(" → ").takeIf { it.isNotBlank() },
        event.optString("reason").takeIf { it.isNotBlank() }
    ).joinToString("\n")
}
