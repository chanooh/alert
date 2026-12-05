package dev.chanooh.alert.trade

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AnkrInventoryTest {
    @Test fun paginatesAndPricesOnlyMatchingWalletTokens() {
        val owner = "0x" + "11".repeat(20)
        val token = "0x" + "22".repeat(20)
        var calls = 0
        val http = TradeHttpClient { url, _ -> object : HttpURLConnection(url) {
            val bytes = ByteArrayOutputStream()
            override fun disconnect() {}
            override fun usingProxy() = true
            override fun connect() {}
            override fun getOutputStream() = bytes
            override fun getResponseCode() = 200
            override fun getInputStream(): ByteArrayInputStream {
                val req = JSONObject(bytes.toString("UTF-8"))
                calls++
                assertEquals("ankr_getAccountBalance", req.getString("method"))
                val asset = JSONObject().put("blockchain", "base").put("holderAddress", owner).put("tokenType", "ERC20")
                    .put("contractAddress", token).put("balanceRawInteger", "1234567").put("tokenDecimals", 6)
                    .put("tokenSymbol", "USDC").put("tokenPrice", "1")
                val result = JSONObject().put("assets", if (calls == 1) JSONArray().put(asset) else JSONArray())
                if (calls == 1) result.put("nextPageToken", "second")
                else assertEquals("second", req.getJSONObject("params").getString("pageToken"))
                val reply = JSONObject().put("jsonrpc", "2.0").put("id", req.getInt("id")).put("result", result)
                return ByteArrayInputStream(reply.toString().toByteArray())
            }
        } }
        val (rows, partial) = requireNotNull(AnkrInventory(http, TradeRelay()).read(8453, owner, "test-key"))
        assertEquals(2, calls)
        assertFalse(partial)
        assertEquals("1.234567 USDC", rows.getValue(token).balance)
        assertEquals("1.234567", rows.getValue(token).usd.toString())
    }

    @Test fun unsupportedNetworkDoesNotMakeRequests() {
        val client = TradeHttpClient { _: URL, _ -> error("unexpected request") }
        assertNull(AnkrInventory(client, TradeRelay()).read(999, "0x" + "11".repeat(20), "test-key"))
    }
}
