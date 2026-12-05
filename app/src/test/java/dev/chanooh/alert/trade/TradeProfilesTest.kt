package dev.chanooh.alert.trade

import org.junit.Assert.*
import org.junit.Test

class TradeProfilesTest {
    @Test fun importsMacAndRegistryWithoutAnyNonTradeSettings() {
        val rows = TradeProfiles.importJson("""
            {"deviceId":"ignored","trade":{"chainProfiles":{"bsc":{"rpcUrl":"https://one.example/rpc,https://two.example", "quickAmounts":["0.1","0.2"]}},
            "chains":[{"chainId":56,"endpoints":[{"url":"https://registry.example"}]}],
            "customChains":[{"chainId":4343,"name":"Example","nativeSymbol":"EX","nativeDecimals":6,"rpcUrl":"https://custom.example","quickAmounts":["1"]}]}}
        """.trimIndent())
        assertEquals(2, rows.size)
        assertEquals(listOf("https://one.example/rpc", "https://two.example", "https://registry.example"), rows.first().rpcs)
        assertEquals(listOf("0.1", "0.2"), rows.first().quickAmounts)
        assertEquals(6, rows.last().decimals)
        assertThrows(IllegalArgumentException::class.java) { TradeProfiles.https("http://example.invalid") }
        assertThrows(IllegalArgumentException::class.java) { TradeProfiles.https("https://user:password@example.invalid") }
    }
}
