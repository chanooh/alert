package dev.chanooh.alert.trade

import dev.chanooh.alert.trade.EvmAbi.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.math.BigInteger

class AggregatorRoutesTest {
    private val wallet = "0x" + "11".repeat(20)
    private val token = "0x" + "22".repeat(20)
    private val router = "0x" + "33".repeat(20)
    private val native = "0x" + "ee".repeat(20)
    private val amount = BigInteger.valueOf(1000)
    private val rpc = EvmWalletRpc(EvmRpcClient(URL("https://rpc.invalid")) { _, bytes, _ ->
        val request = JSONObject(bytes.toString(Charsets.UTF_8))
        TradeHttpClient.Response(200, JSONObject().put("jsonrpc", "2.0").put("id", request.getLong("id"))
            .put("result", "0x6000").toString().toByteArray(), "test")
    })

    private fun kyberData(recipient: String = wallet, min: Long = 90, flags: Long = 512): String {
        val desc = "(address,address,address[],uint256[],address[],uint256[],address,uint256,uint256,uint256,bytes)"
        return call("swapSimpleMode(address,$desc,bytes,bytes)", addr(router), uint(128), uint(640), uint(672),
            addr(native), addr(token), uint(352), uint(384), uint(416), uint(448), addr(recipient), uint(amount),
            uint(min), uint(flags), uint(480), uint(0), uint(0), uint(0), uint(0), uint(0), uint(0), uint(0))
    }

    @Test fun kyberChecksRecipientMinimumAndFlags() {
        val client = AggregatorRoutes(56, TradeHttpClient(), rpc, TradeRelay(), OkxAccess("", "", ""), "")
        assertEquals(BigInteger.valueOf(90), client.kyberMinimum(kyberData(), native, token, wallet, amount, BigInteger.valueOf(100), 1000))
        assertThrows(IllegalArgumentException::class.java) {
            client.kyberMinimum(kyberData(recipient = router), native, token, wallet, amount, BigInteger.valueOf(100), 1000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            client.kyberMinimum(kyberData(min = 89), native, token, wallet, amount, BigInteger.valueOf(100), 1000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            client.kyberMinimum(kyberData(flags = 513), native, token, wallet, amount, BigInteger.valueOf(100), 1000)
        }
    }

    @Test fun okxRouteAccepts100PercentAndRejectsMismatchedAmount() {
        var mismatch = false
        val http = TradeHttpClient { url, _ -> object : HttpURLConnection(url) {
            override fun disconnect() {}
            override fun usingProxy() = true
            override fun connect() {}
            override fun getResponseCode() = 200
            override fun getInputStream(): ByteArrayInputStream {
                val data = if (url.path.endsWith("supported/chain")) """[{"chainIndex":"56","dexTokenApproveAddress":"$router"}]"""
                else {
                    assertTrue(url.query.contains("slippagePercent=100"))
                    val inAmount = if (mismatch) "999" else "1000"
                    """[{"routerResult":{"chainIndex":"56","fromToken":{"tokenContractAddress":"$native"},"toToken":{"tokenContractAddress":"$token"},"fromTokenAmount":"$inAmount","toTokenAmount":"100","dexRouterList":[{}]},"tx":{"from":"$wallet","to":"$router","value":"1000","data":"0x12345678","minReceiveAmount":"0","slippagePercent":"100"}}]"""
                }
                return ByteArrayInputStream("""{"code":"0","data":$data}""".toByteArray())
            }
        } }
        val client = AggregatorRoutes(56, http, rpc, TradeRelay(), OkxAccess("key", "secret", "pass"), "")
        val route = { client.candidates(RouteSource.OKX, wallet, NATIVE, token, amount, 10000, 123).single().call() }
        val swap = requireNotNull(route())
        assertEquals("OKX", swap.label)
        assertEquals(amount, swap.value)
        assertEquals(BigInteger.ZERO, swap.minimum)
        mismatch = true
        assertThrows(IllegalArgumentException::class.java) { route() }
    }

    @Test fun okxInventoryKeepsFormattedOnlyTokenBalance() {
        val http = TradeHttpClient { url, _ -> object : HttpURLConnection(url) {
            override fun disconnect() {}
            override fun usingProxy() = true
            override fun connect() {}
            override fun getResponseCode() = 200
            override fun getInputStream() = ByteArrayInputStream(
                """{"code":"0","data":[{"tokenAssets":[{"chainIndex":"56","address":"$wallet","tokenContractAddress":"$token","balance":"1.2345","symbol":"TEST","tokenPrice":"2"}]}]}""".toByteArray())
        } }
        val inventory = AggregatorRoutes(56, http, rpc, TradeRelay(), OkxAccess("key", "secret", "pass"), "").inventory(wallet)
        assertEquals("1.2345 TEST", inventory.getValue(token).balance)
        assertEquals("2.4690", inventory.getValue(token).usd.toString())
    }
}
