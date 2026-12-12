package dev.chanooh.alert.alert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertTextParserTest {
    @Test
    fun extractsUrlsWithoutTrailingPunctuation() {
        val text = "买入成功，查看 https://solscan.io/tx/5xK9abc123。以及 (https://bscscan.com/tx/0x" +
            "a".repeat(64) + ")!"
        val urls = AlertTextParser.findUrls(text).map { it.url }

        assertEquals(
            listOf(
                "https://solscan.io/tx/5xK9abc123",
                "https://bscscan.com/tx/0x" + "a".repeat(64)
            ),
            urls
        )
    }

    @Test
    fun extractsEvmTxAndAddressSeparately() {
        val tx = "0x" + "1234abcd".repeat(8)
        val addr = "0x" + "deadbeef".repeat(5)
        val text = "Tx: $tx\nCA: $addr"

        val entities = AlertTextParser.extractEntities(text)
        assertTrue(entities.any { it.kind == ExtractedEntityKind.EVM_TX && it.value == tx })
        assertTrue(entities.any { it.kind == ExtractedEntityKind.EVM_ADDRESS && it.value == addr })
        assertFalse(entities.any { it.kind == ExtractedEntityKind.EVM_ADDRESS && tx.startsWith(it.value) })
    }

    @Test
    fun extractsSolanaAddressAndSkipsPlainHexHash() {
        val solMint = "So11111111111111111111111111111111111111112"
        val plainSha256 = "abcdef0123456789".repeat(4)
        val text = "CA: $solMint\nDigest: $plainSha256"

        val entities = AlertTextParser.extractEntities(text)
        assertTrue(entities.any { it.kind == ExtractedEntityKind.SOLANA_ADDRESS && it.value == solMint })
        assertFalse(entities.any { it.value == plainSha256 })
    }

    @Test
    fun filtersByLevelUnreadAndSearchQuery() {
        val items = listOf(
            AlertHistoryItem("1", AlertLevel.CRITICAL, "OneSwap 买入已触发", "Coin: ABC", 300, acknowledged = false, read = false),
            AlertHistoryItem("2", AlertLevel.URGENT, "WalletMonitor 买盘", "BSC Four.meme", 200, acknowledged = true, read = true),
            AlertHistoryItem("3", AlertLevel.INFO, "Codex wake recovered", "Thread ok", 100, acknowledged = true, read = false)
        )

        assertEquals(listOf("1", "3"), AlertTextParser.filterHistory(items, InboxFilter.UNREAD, "").map { it.id })
        assertEquals(listOf("2"), AlertTextParser.filterHistory(items, InboxFilter.URGENT, "").map { it.id })
        assertEquals(listOf("2"), AlertTextParser.filterHistory(items, InboxFilter.ALL, "four.meme").map { it.id })
        assertEquals(listOf("1"), AlertTextParser.filterHistory(items, InboxFilter.ALL, "oneswap").map { it.id })
    }

    @Test
    fun formatsRelativeTimeAndRemainingMute() {
        val now = 1_750_000_000_000L
        assertEquals("刚刚", AlertTextParser.formatRelativeTime(now - 10_000L, now))
        assertEquals("5 分钟前", AlertTextParser.formatRelativeTime(now - 5 * 60_000L, now))
        assertEquals("2 小时前", AlertTextParser.formatRelativeTime(now - 2 * 3_600_000L, now))

        assertEquals("已到期", AlertTextParser.formatRemainingMute(0L))
        assertEquals("1 分钟", AlertTextParser.formatRemainingMute(10_000L))
        assertEquals("30 分钟", AlertTextParser.formatRemainingMute(30 * 60_000L))
        assertEquals("1 小时 15 分钟", AlertTextParser.formatRemainingMute(75 * 60_000L))
        assertEquals("2 小时", AlertTextParser.formatRemainingMute(120 * 60_000L))
    }
}
