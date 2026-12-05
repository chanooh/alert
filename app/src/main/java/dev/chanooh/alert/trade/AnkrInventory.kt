package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

internal class AnkrInventory(private val http: TradeHttpClient, private val relay: TradeRelay) {
    fun read(chain: Long, wallet: String, key: String): Pair<Map<String, Holding>, Boolean>? {
        val network = networks[chain] ?: return null
        require(key.matches(Regex("[A-Za-z0-9_-]{1,256}"))) { "Ankr API Key 格式无效" }
        val owner = EvmAbi.address(wallet)
        val url = URL("https://rpc.ankr.com/multichain/$key")
        val rows = linkedMapOf<String, Holding>()
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        repeat(6) { page ->
            val params = JSONObject().put("blockchain", JSONArray().put(network)).put("walletAddress", owner)
                .put("onlyWhitelisted", false).put("pageSize", 200)
            cursor?.let { params.put("pageToken", it) }
            val body = JSONObject().put("jsonrpc", "2.0").put("id", page + 1)
                .put("method", "ankr_getAccountBalance").put("params", params)
            val base = relay.base.takeIf(String::isNotBlank)?.let(TradeProfiles::https)
            val response = http.execute(url, "POST", body.toString().toByteArray(Charsets.UTF_8),
                mapOf("Content-Type" to "application/json"), true, base, if (base != null) "ankr" else null,
                if (base != null) relay.token else null)
            check(response.status == 200) { "Ankr HTTP 错误" }
            val result = JSONObject(response.body.toString(Charsets.UTF_8))
            check(result.optString("jsonrpc") == "2.0" && result.optInt("id") == page + 1 && !result.has("error"))
            val data = result.getJSONObject("result")
            val assets = data.getJSONArray("assets")
            for (i in 0 until assets.length()) runCatching {
                val asset = assets.getJSONObject(i)
                if (asset.optString("blockchain") != network || !asset.optString("holderAddress").equals(owner, true) ||
                    !asset.optString("tokenType").equals("ERC20", true)) return@runCatching
                val holding = IndexedHolding.from(asset.getString("contractAddress"), asset.optString("balanceRawInteger"),
                    asset.optString("balance"), asset.optString("tokenDecimals"), asset.optString("tokenSymbol"), asset.optString("tokenPrice"))
                if (holding != null) rows[holding.address] = holding
            }
            cursor = data.optString("nextPageToken").takeIf { it.isNotBlank() && it != "null" }
            if (cursor == null) return rows to false
            if (!seen.add(cursor!!)) return rows to true
        }
        return rows to true
    }

    companion object {
        private val networks = mapOf(1L to "eth", 56L to "bsc", 8453L to "base", 42161L to "arbitrum",
            43114L to "avalanche", 196L to "xlayer")
    }
}
