package dev.chanooh.alert.alert

import org.junit.Assert.*
import org.junit.Test

class AlertSummaryDigestTest {
    private val walletA = "0x" + "11".repeat(20)
    private val walletB = "0x" + "22".repeat(20)
    private val contractA = "0x" + "33".repeat(20)
    private val tokenA = "0x" + "44".repeat(20)
    private val hash1 = "0x" + "aa".repeat(32)
    private val hash2 = "0x" + "bb".repeat(32)
    private val hash3 = "0x" + "cc".repeat(32)

    @Test
    fun compactsLargeAndSmallDecimalsCleanly() {
        assertEquals("0", AlertAmountFormatter.compactDecimal("0.000000"))
        assertEquals("12.83M", AlertAmountFormatter.compactDecimal("12834567.89"))
        assertEquals("45.6K", AlertAmountFormatter.compactDecimal("45600"))
        assertEquals("1.23", AlertAmountFormatter.compactDecimal("1.230000000000000000"))
        assertEquals("0.015", AlertAmountFormatter.compactDecimal("0.0150000"))
        assertEquals("2.5B", AlertAmountFormatter.compactDecimal("2500000000"))
    }

    @Test
    fun parsesImmediateServerReadableFlowsAndQuoteSwapDirection() {
        val buyItem = AlertHistoryItem(
            id = "e1",
            level = AlertLevel.WARNING,
            title = "WalletMonitor · bsc · swap-buy",
            message = """
                bsc · swap-buy · PancakeSwap V3
                SmartMoney / Dev
                方向 买入
                花费 0.500000000000000000 BNB
                资产 $tokenA
                付款钱包 $walletA
                https://bscscan.com/tx/$hash1
            """.trimIndent(),
            createdAt = 1000L,
            acknowledged = true
        )
        val digest = AlertSummaryDigest.parse(buyItem)
        assertTrue(digest.isWalletMonitorAlert)
        assertEquals(AlertActionBadgeKind.OUTER_BUY, digest.actionKind)
        assertEquals(56L, digest.chainId)
        assertEquals("BSC", digest.chainDisplayName)
        assertEquals(listOf("SmartMoney", "Dev"), digest.groups)
        assertEquals("0.5 BNB", digest.outLeg?.displayText)
        assertEquals("https://dexscreener.com/bsc/$tokenA", digest.dexScreenerUrl)

        val quoteSwap = AlertHistoryItem(
            id = "e2",
            level = AlertLevel.INFO,
            title = "WalletMonitor · hyperevm · swap",
            message = """
                hyperevm · swap
                Alpha
                方向 计价币互换
                代币净流出 120.639 USDC · 0xb88339cb7199b77e23db6e890353e22632ba630f
                实收 0.9961 HYPE
                付款钱包 $walletA
                https://hyperevmscan.io/tx/$hash2
            """.trimIndent(),
            createdAt = 2000L,
            acknowledged = true
        )
        val qDigest = AlertSummaryDigest.parse(quoteSwap)
        assertEquals(AlertActionBadgeKind.OUTER_SWAP, qDigest.actionKind)
        assertEquals(999L, qDigest.chainId)
        assertEquals("120.64 USDC → 0.9961 HYPE", qDigest.flowOneLiner)
        assertEquals("计价币互换", qDigest.reasonNote)
    }

    @Test
    fun foldsSameWalletNftMintsAndPaidContractsAndSuppressesRepeatAlerts() {
        val nft1 = AlertHistoryItem(
            id = "nft-1", level = AlertLevel.INFO,
            title = "WalletMonitor · base · nft-mint",
            message = "base · nft-mint\nAlpha\n资产 $tokenA\nNFT #101\n付款钱包 $walletA\nhttps://basescan.org/tx/$hash1",
            createdAt = 3000L, acknowledged = true, read = false
        )
        val nft2 = AlertHistoryItem(
            id = "nft-2", level = AlertLevel.INFO,
            title = "WalletMonitor · base · nft-mint",
            message = "base · nft-mint\nAlpha\n资产 $tokenA\nNFT #102\n付款钱包 $walletA\nhttps://basescan.org/tx/$hash2",
            createdAt = 2000L, acknowledged = true, read = true
        )
        val nftOtherWallet = AlertHistoryItem(
            id = "nft-3", level = AlertLevel.INFO,
            title = "WalletMonitor · base · nft-mint",
            message = "base · nft-mint\nAlpha\n资产 $tokenA\nNFT #103\n付款钱包 $walletB\nhttps://basescan.org/tx/$hash3",
            createdAt = 1000L, acknowledged = true, read = false
        )

        val foldedNfts = AlertSummaryDigest.foldInboxItems(listOf(nft1, nft2, nftOtherWallet))
        assertEquals(2, foldedNfts.size)
        assertEquals(2, foldedNfts[0].count)
        assertTrue(foldedNfts[0].isFolded)
        assertTrue(AlertSummaryDigest.shouldSuppressSystemNotification(nft1, listOf(nft2)))
        assertFalse(AlertSummaryDigest.shouldSuppressSystemNotification(nftOtherWallet, listOf(nft2)))

        val paid1 = AlertHistoryItem(
            id = "paid-1", level = AlertLevel.INFO,
            title = "WalletMonitor · bsc · paid-contract",
            message = "bsc · paid-contract\nAlpha\n付款钱包 $walletA\n交互合约 $contractA · 0x12345678\n随交易发送 0.01 BNB\nhttps://bscscan.com/tx/$hash1",
            createdAt = 5000L, acknowledged = true, read = false
        )
        val paid2 = AlertHistoryItem(
            id = "paid-2", level = AlertLevel.INFO,
            title = "WalletMonitor · bsc · paid-contract",
            message = "bsc · paid-contract\nAlpha\n付款钱包 $walletA\n交互合约 $contractA · 0x12345678\n随交易发送 0.01 BNB\nhttps://bscscan.com/tx/$hash2",
            createdAt = 4000L, acknowledged = true, read = true
        )
        val foldedPaid = AlertSummaryDigest.foldInboxItems(listOf(paid1, paid2))
        assertEquals(1, foldedPaid.size)
        assertEquals(2, foldedPaid[0].count)
        assertTrue(AlertSummaryDigest.shouldSuppressSystemNotification(paid1, listOf(paid2)))
    }

    @Test
    fun parsesVaultCustodyMintAndV150ClusterAndBatchGasAlerts() {
        val mintItem = AlertHistoryItem(
            id = "nft-vault-1",
            level = AlertLevel.INFO,
            title = "WalletMonitor · nft-mint",
            message = """
                bsc · nft-mint · 未最终确认
                Alpha
                资产 $contractA
                付款钱包 $walletA
                交互合约 $contractA · 0xfdb4489d
                NFT 铸入合约金库 $contractA
                https://bscscan.com/tx/$hash1
            """.trimIndent(),
            createdAt = 6000L,
            acknowledged = true
        )
        val mintDigest = AlertSummaryDigest.parse(mintItem)
        assertEquals(AlertActionBadgeKind.MINT, mintDigest.actionKind)
        assertEquals(listOf("Alpha"), mintDigest.groups)
        assertEquals("金库托管", mintDigest.protocolLabel)
        assertFalse(mintDigest.protocolLabel.contains("0x"))

        val gasItem = AlertHistoryItem(
            id = "gas-1",
            level = AlertLevel.WARNING,
            title = "WalletMonitor · 母钱包批量发油",
            message = """
                ethereum · batch-gas-funding · 未最终确认
                Beta
                付款钱包 $walletA
                首批接收地址 $walletB
                5 分钟内向 5 个不同地址批量分发小额 Gas；疑似启动脚本矩阵打新
                https://etherscan.io/tx/$hash2
            """.trimIndent(),
            createdAt = 7000L,
            acknowledged = true
        )
        val gasDigest = AlertSummaryDigest.parse(gasItem)
        assertEquals(AlertActionBadgeKind.BATCH_GAS, gasDigest.actionKind)
        assertEquals(listOf("Beta"), gasDigest.groups)
        assertTrue(gasDigest.protocolLabel.isEmpty())
        assertTrue(gasDigest.reasonNote.contains("批量分发"))

        val batchItem = AlertHistoryItem(
            id = "batch-1", level = AlertLevel.WARNING, title = "WalletMonitor · 疑似合约批量分发",
            message = """
                ethereum · batch-distribution · 未最终确认
                Beta
                接收地址 19 个
                参数中每笔 0.003 ETH
                成功调用批量分发方法，参数包含 19 个接收地址；实际逐笔到账待核实
                https://etherscan.io/tx/$hash2
            """.trimIndent(), createdAt = 7000L, acknowledged = true
        )
        val batchDigest = AlertSummaryDigest.parse(batchItem)
        assertEquals(AlertActionBadgeKind.BATCH_GAS, batchDigest.actionKind)
        assertEquals(listOf("Beta"), batchDigest.groups)
        assertTrue(batchDigest.reasonNote.contains("19 个"))

        val assistedItem = AlertHistoryItem(
            id = "assisted-1", level = AlertLevel.WARNING, title = "WalletMonitor · 协助其他预留地址铸造 NFT",
            message = """
                bsc · nft-mint-assisted · 未最终确认
                Beta
                付款钱包 $walletA
                NFT #8835
                受监控钱包为其他预留地址执行铸造；预留发起者不一定是最终持有人
                https://bscscan.com/tx/$hash2
            """.trimIndent(), createdAt = 7000L, acknowledged = true
        )
        val assistedDigest = AlertSummaryDigest.parse(assistedItem)
        assertEquals(AlertActionBadgeKind.MINT_ASSISTED, assistedDigest.actionKind)
        assertFalse(assistedDigest.isNftMint)

        val estimatedItem = AlertHistoryItem(
            id = "estimate-1", level = AlertLevel.INFO, title = "WalletMonitor · swap",
            message = """
                ethereum · swap · 未最终确认
                Beta
                花费 100 USDT
                估计流入 0.068 ETH
                https://etherscan.io/tx/$hash2
            """.trimIndent(), createdAt = 7000L, acknowledged = true
        )
        val estimatedDigest = AlertSummaryDigest.parse(estimatedItem)
        assertTrue(estimatedDigest.inLeg?.isEstimated == true)
        assertEquals(listOf("Beta"), estimatedDigest.groups)

        val clusterItem = AlertHistoryItem(
            id = "cluster-1",
            level = AlertLevel.WARNING,
            title = "WalletMonitor · 多组钱包撞车新合约",
            message = """
                ethereum · free-contract-cluster · 未最终确认
                Alpha / Gamma
                付款钱包 $walletA
                交互合约 $contractA · 0xfdb4489d
                30 分钟内多个监控组交互同一免费新合约；疑似打新/抢白/免费 Mint
                https://etherscan.io/tx/$hash3
            """.trimIndent(),
            createdAt = 8000L,
            acknowledged = true
        )
        val clusterDigest = AlertSummaryDigest.parse(clusterItem)
        assertEquals(AlertActionBadgeKind.PAID_CLUSTER, clusterDigest.actionKind)
        assertEquals(listOf("Alpha", "Gamma"), clusterDigest.groups)
        assertTrue(clusterDigest.protocolLabel.isEmpty())
        assertTrue(clusterDigest.reasonNote.contains("免费新合约"))
    }

    @Test
    fun parsesBtcAlertAndEstimatedOutflow() {
        val btcTx = "d08c612f20068e867c56b723656925c5d4c55b5fd4b2390b30f991562f81b8aa"
        val btcWallet = "bc1pwallet00000000000000000000000000000000000000000000000000"
        val btcItem = AlertHistoryItem(
            id = "btc-1",
            level = AlertLevel.WARNING,
            title = "WalletMonitor · Alkanes 外盘买入",
            message = """
                BTC · swap · 已确认
                Alpha
                付款钱包 $btcWallet
                资产 alkanes:4:8888
                花费 0.003 BTC
                收到 32.78 4:8888
                https://mempool.space/tx/$btcTx
            """.trimIndent(),
            createdAt = 9000L,
            acknowledged = true
        )
        val btcDigest = AlertSummaryDigest.parse(btcItem)
        assertTrue(btcDigest.isBtc)
        assertEquals(btcTx, btcDigest.txHash)
        assertEquals("alkanes:4:8888", btcDigest.tokenAddress)
        assertEquals("https://mempool.space/tx/$btcTx", btcDigest.txExplorerUrl)
        assertEquals("https://mempool.space/address/$btcWallet", btcDigest.walletExplorerUrl)
        assertTrue(btcDigest.dexScreenerUrl.isEmpty())

        val estOutItem = AlertHistoryItem(
            id = "est-out-1",
            level = AlertLevel.WARNING,
            title = "WalletMonitor · 外盘买入",
            message = """
                BSC · swap · 已确认
                Alpha
                支出 ~0.3 BNB（未扣退款）
                收到 524.16 FIST
            """.trimIndent(),
            createdAt = 9100L,
            acknowledged = true
        )
        val estOutDigest = AlertSummaryDigest.parse(estOutItem)
        assertTrue(estOutDigest.outLeg?.isEstimated == true)
        assertEquals("~0.3 BNB", estOutDigest.outLeg?.displayText)
    }
}
