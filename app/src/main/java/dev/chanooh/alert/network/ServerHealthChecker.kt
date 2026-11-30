package dev.chanooh.alert.network

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ServerHealthResult(
    val reachable: Boolean,
    val mqttConnected: Boolean = false,
    val pendingAlerts: Int = 0,
    val latencyMs: Long = 0,
    val error: String = ""
)

object ServerHealthChecker {
    suspend fun check(serverBaseUrl: String): ServerHealthResult = withContext(Dispatchers.IO) {
        val trimmed = serverBaseUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return@withContext ServerHealthResult(reachable = false, error = "未填写服务器地址")
        }
        val startedAt = System.currentTimeMillis()
        runCatching {
            val connection = (URL("$trimmed/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = connection.responseCode
                val latency = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                if (code !in 200..299) {
                    return@runCatching ServerHealthResult(
                        reachable = false,
                        latencyMs = latency,
                        error = "HTTP $code"
                    )
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(body)
                ServerHealthResult(
                    reachable = json.optBoolean("ok", true),
                    mqttConnected = json.optBoolean("mqtt", false),
                    pendingAlerts = json.optInt("pendingAlerts", 0).coerceAtLeast(0),
                    latencyMs = latency
                )
            } finally {
                connection.disconnect()
            }
        }.getOrElse { error ->
            ServerHealthResult(
                reachable = false,
                latencyMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L),
                error = error.message?.take(80)?.ifBlank { null } ?: error.javaClass.simpleName
            )
        }
    }
}
