package dev.chanooh.alert.alert

import org.json.JSONObject

data class AlertTradeContext(
    val version: Int,
    val chainId: Long,
    val txHash: String,
    val wallet: String,
    val token: String,
    val target: String,
    val kind: String
) {
    fun json(): JSONObject = JSONObject().put("version", version).put("chainId", chainId)
        .put("txHash", txHash).put("wallet", wallet).put("token", token).put("target", target).put("kind", kind)

    companion object {
        fun fromJson(json: JSONObject): AlertTradeContext = AlertTradeContext(
            json.getInt("version"), json.getLong("chainId"), json.getString("txHash"),
            json.getString("wallet"), json.getString("token"), json.getString("target"), json.getString("kind")
        )
    }
}

data class AlertEvent(
    val id: String,
    val deviceId: String,
    val level: AlertLevel,
    val title: String,
    val message: String,
    val createdAt: Long,
    val signature: String,
    val trade: AlertTradeContext? = null,
    val walletEvent: String? = null,
    val walletEventSignature: String? = null
) {
    fun canonical(): String = (listOf(
        id,
        deviceId,
        level.name.lowercase(),
        createdAt.toString(),
        title,
        message
    ) + (trade?.let { listOf("trade-v1", it.version.toString(), it.chainId.toString(),
        it.txHash, it.wallet, it.token, it.target, it.kind) } ?: emptyList())).joinToString("\n")

    companion object {
        fun fromJson(bytes: ByteArray): AlertEvent {
            val json = JSONObject(String(bytes, Charsets.UTF_8))
            return AlertEvent(
                id = json.getString("id"),
                deviceId = json.getString("deviceId"),
                level = AlertLevel.valueOf(json.getString("level").uppercase()),
                title = json.getString("title"),
                message = json.getString("message"),
                createdAt = json.getLong("createdAt"),
                signature = json.getString("signature"),
                trade = if (json.has("trade")) AlertTradeContext.fromJson(json.getJSONObject("trade")) else null,
                walletEvent = json.opt("walletEvent") as? String,
                walletEventSignature = json.opt("walletEventSignature") as? String
            )
        }
    }
}
