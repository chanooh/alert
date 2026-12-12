package dev.chanooh.alert.alert

import dev.chanooh.alert.trade.EvmChainAssets
import org.json.JSONObject
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs

/**
 * Human-friendly compact formatting for token amounts & native values.
 * Eliminates ugly 18-decimal trailing precision and raw atomic units in the UI.
 */
object AlertAmountFormatter {
    fun compactDecimal(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return cleaned
        val value = cleaned.toDoubleOrNull() ?: return cleaned
        if (!value.isFinite()) return cleaned
        val absVal = abs(value)
        val sign = if (value < 0) "-" else ""
        if (absVal == 0.0) return "0"
        return when {
            absVal >= 1_000_000_000.0 -> "$sign${trimZeros(String.format(Locale.US, "%.2f", absVal / 1_000_000_000.0))}B"
            absVal >= 1_000_000.0 -> "$sign${trimZeros(String.format(Locale.US, "%.2f", absVal / 1_000_000.0))}M"
            absVal >= 10_000.0 -> "$sign${trimZeros(String.format(Locale.US, "%.2f", absVal / 1_000.0))}K"
            absVal >= 100.0 -> "$sign${trimZeros(String.format(Locale.US, "%.2f", absVal))}"
            absVal >= 1.0 -> "$sign${trimZeros(String.format(Locale.US, "%.3f", absVal))}"
            absVal >= 0.001 -> "$sign${trimZeros(String.format(Locale.US, "%.4f", absVal))}"
            absVal >= 0.00001 -> "$sign${trimZeros(String.format(Locale.US, "%.6f", absVal))}"
            else -> "$sign${String.format(Locale.US, "%.2e", absVal)}"
        }
    }

    fun compactBigDecimal(value: BigDecimal): String = compactDecimal(value.stripTrailingZeros().toPlainString())

    private fun trimZeros(s: String): String {
        if (!s.contains('.')) return s
        var end = s.length
        while (end > 0 && s[end - 1] == '0') end--
        if (end > 0 && s[end - 1] == '.') end--
        return s.substring(0, end)
    }
}

enum class AlertActionBadgeKind(val label: String) {
    OUTER_BUY("外盘买入"),
    OUTER_SELL("外盘卖出"),
    OUTER_SWAP("外盘兑换"),
    LAUNCH_BUY("首币买入"),
    INNER_BUY("内盘买入"),
    INNER_SELL("内盘卖出"),
    CURVE_CANDIDATE("疑似内盘"),
    BRIDGE("疑似跨链"),
    IDO("IDO / 认购"),
    PAID_CLUSTER("多组信号"),
    PAID_CONTRACT("付费交互"),
    BATCH_GAS("批量分发"),
    MINT("铸造 Mint"),
    MINT_ASSISTED("协助铸造"),
    GENERIC("系统通知")
}

data class AlertFlowLeg(
    val amountText: String,
    val symbol: String,
    val assetAddress: String = "",
    val isEstimated: Boolean = false
) {
    val displayText: String
        get() {
            val amt = amountText.trim()
            val sym = symbol.trim()
            val prefix = if (isEstimated && amt.isNotEmpty()) "~" else ""
            if (amt.isEmpty()) return sym.ifEmpty { "—" }
            return if (sym.isEmpty()) "$prefix$amt" else "$prefix$amt $sym"
        }
}

data class InboxDisplayEntry(
    val primary: AlertHistoryItem,
    val groupedItems: List<AlertHistoryItem>,
    val foldKey: String? = null
) {
    val id: String get() = primary.id
    val count: Int get() = groupedItems.size
    val isFolded: Boolean get() = groupedItems.size > 1
    val unreadCount: Int get() = groupedItems.count { !it.read }
    val hasUnread: Boolean get() = unreadCount > 0
}

/**
 * High-signal, 0ms scannable digest for Android inbox cards, detail hero cards,
 * and silent repeat folding — aligned with Mac AlertSummaryDigest v0.8.0.
 */
data class AlertSummaryDigest(
    val isWalletMonitorAlert: Boolean,
    val actionKind: AlertActionBadgeKind,
    val isNftMint: Boolean,
    val nftTokenId: String,
    val chainId: Long?,
    val chainDisplayName: String,
    val protocolLabel: String,
    val groups: List<String>,
    val payerWallet: String,
    val targetContract: String,
    val methodSelector: String,
    val tokenAddress: String,
    val tokenSymbol: String,
    val txHash: String,
    val txExplorerUrl: String,
    val destinationChain: String,
    val outLeg: AlertFlowLeg?,
    val inLeg: AlertFlowLeg?,
    val reasonNote: String
) {
    val isBtc: Boolean
        get() = chainDisplayName.equals("BTC", ignoreCase = true)

    val tokenExplorerUrl: String
        get() = if (isBtc) "" else EvmChainAssets.explorerTokenUrl(chainId, tokenAddress)

    val walletExplorerUrl: String
        get() = if (isBtc && payerWallet.isNotBlank()) "https://mempool.space/address/$payerWallet"
        else EvmChainAssets.explorerAddressUrl(chainId, payerWallet)

    val targetExplorerUrl: String
        get() = if (isBtc && targetContract.isNotBlank()) "https://mempool.space/address/$targetContract"
        else EvmChainAssets.explorerAddressUrl(chainId, targetContract)

    val dexScreenerUrl: String
        get() = if (isBtc) "" else EvmChainAssets.dexScreenerUrl(chainId, tokenAddress)

    val flowOneLiner: String?
        get() {
            if (outLeg == null && inLeg == null) return null
            val left = outLeg?.displayText ?: "流出"
            val right = inLeg?.displayText ?: if (destinationChain.isNotEmpty()) "跨链 → $destinationChain" else "目标资产"
            return "$left → $right"
        }

    /** Folding key for same-wallet, same-contract NFT mints. */
    val nftMintFoldKey: String?
        get() {
            if (!isNftMint || tokenAddress.isEmpty()) return null
            val scope = when {
                payerWallet.isNotEmpty() -> payerWallet.lowercase(Locale.ROOT)
                groups.isNotEmpty() -> "group:" + groups.map { it.lowercase(Locale.ROOT) }.sorted().joinToString("/")
                else -> return null
            }
            return "${chainId ?: 0L}:${tokenAddress.lowercase(Locale.ROOT)}:$scope"
        }

    /**
     * Unified inbox folding key:
     * - Same-wallet, same-contract NFT mints
     * - Same-wallet, same-contract, same-selector single-wallet paid-contract interactions
     * Different wallets or multi-group clusters still notify independently.
     */
    val inboxFoldKey: String?
        get() {
            nftMintFoldKey?.let { return "nft:$it" }
            if (actionKind == AlertActionBadgeKind.PAID_CONTRACT && targetContract.isNotEmpty() && payerWallet.isNotEmpty()) {
                return "paid:${chainId ?: 0L}:${targetContract.lowercase(Locale.ROOT)}:${methodSelector.lowercase(Locale.ROOT)}:${payerWallet.lowercase(Locale.ROOT)}"
            }
            return null
        }

    fun compactNotificationLine(): String {
        val parts = buildList {
            if (chainDisplayName.isNotEmpty()) add(chainDisplayName)
            if (actionKind != AlertActionBadgeKind.GENERIC) add(actionKind.label)
            if (groups.isNotEmpty()) add(groups.joinToString("/"))
            flowOneLiner?.let { add(it) }
            if (reasonNote.isNotEmpty()) add(reasonNote)
        }
        return parts.joinToString(" · ")
    }

    companion object {
        private val knownPrefixes = listOf(
            "方向 ", "花费 ", "估计流出 ", "实收 ", "估计流入 ", "资产 ", "付款钱包 ", "交互合约 ", "随交易发送 ",
            "代币净流出 ", "代币净流入 ", "检测到 ", "消息接收地址 ", "首批接收地址 ", "接收地址 ", "参数中每笔 ",
            "同类交互 ", "目标链 ", "收到 ", "NFT #", "NFT 铸入合约金库 ", "执行失败",
            "疑似内盘买入", "http://", "https://"
        )
        private val protocolMarkers = listOf(
            "dex", "four.meme", "openfour", "flap", "rh.fun", "ascii env", "seaport", "pump", "jupiter", "orca",
            "layerzero", "wormhole", "relay", "across", "cctp", "portal", "inbox", "uniswap", "pancake",
            "alkanes", "runes", "ordinals", "ord dropz", "shord", "crc-20", "satflow", "psbt", "brc-20", "qbrc-20"
        )
        private val caRegex = Regex("(?im)^(?:CA|Token CA|资产|代币合约)\\s*[:：]?\\s*(0x[0-9a-f]{40}|[1-9A-HJ-NP-Za-km-z]{32,44}|(?:alkanes|rune|rune-etch|ord|commit|protocol):\\S+)\\b")
        private val btcTxUrlRegex = Regex("(?i)https?://(?:mempool\\.space|blockstream\\.info|ordiscan\\.com|ordpool\\.space)/(?:tx|btc/tx)/([0-9a-f]{64})\\b")
        private val rawBtcTxRegex = Regex("(?m)^([0-9a-f]{64})$", RegexOption.IGNORE_CASE)

        fun foldInboxItems(items: List<AlertHistoryItem>): List<InboxDisplayEntry> {
            val entries = ArrayList<InboxDisplayEntry>(items.size)
            val keyToIndex = HashMap<String, Int>()
            for (item in items) {
                val key = parse(item).inboxFoldKey
                if (key != null) {
                    val idx = keyToIndex[key]
                    if (idx != null) {
                        val existing = entries[idx]
                        entries[idx] = existing.copy(groupedItems = existing.groupedItems + item)
                    } else {
                        keyToIndex[key] = entries.size
                        entries.add(InboxDisplayEntry(item, listOf(item), key))
                    }
                } else {
                    entries.add(InboxDisplayEntry(item, listOf(item), null))
                }
            }
            return entries
        }

        fun shouldSuppressSystemNotification(item: AlertHistoryItem, priorHistory: List<AlertHistoryItem>): Boolean {
            val key = parse(item).inboxFoldKey ?: return false
            return priorHistory.any { existing ->
                existing.id != item.id && parse(existing).inboxFoldKey == key
            }
        }

        fun parse(item: AlertHistoryItem): AlertSummaryDigest {
            val lines = item.message.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val isWm = item.title.startsWith("WalletMonitor · ") || item.trade != null
            val firstFields = lines.firstOrNull()?.split(" · ").orEmpty()
            val headerChainRaw = if (firstFields.size >= 2) firstFields[0] else ""
            val headerKind = if (firstFields.size >= 2) firstFields[1] else ""

            val entities = AlertTextParser.extractEntities(item.message)
            val urlChainId = entities.filter { it.kind == ExtractedEntityKind.URL }
                .mapNotNull { EvmChainAssets.chainIdFromExplorerUrl(it.value) }
                .distinct().singleOrNull()
            val headerChainId = EvmChainAssets.chainIdFromName(headerChainRaw)
            val chainId = item.trade?.chainId?.takeIf { it > 0 } ?: urlChainId ?: headerChainId
            val chainDisplayName = when {
                chainId != null -> EvmChainAssets.chainName(chainId)
                headerChainRaw.equals("solana", ignoreCase = true) -> "Solana"
                headerChainRaw.equals("btc", ignoreCase = true) -> "BTC"
                else -> ""
            }

            var payerWallet = item.trade?.wallet.orEmpty()
            var targetContract = item.trade?.target.orEmpty()
            var methodSelector = ""
            var destinationChain = ""
            var protocolLabel = ""
            var groups = emptyList<String>()
            var nativeSentCompact = ""
            var nativeSentSymbol = EvmChainAssets.nativeSymbol(chainId)
            var parsedSpentLeg: AlertFlowLeg? = null
            var parsedReceivedLeg: AlertFlowLeg? = null
            var directionText = ""
            var reasonNote = ""
            var directExplorerUrl = ""
            var nftTokenId = ""

            fun parseAmountSymbol(text: String, assetAddress: String = ""): AlertFlowLeg? {
                val clean = text
                    .replace("（未扣退款）", "")
                    .replace("（不扣退款）", "")
                    .trim()
                val parts = clean.split(Regex("\\s+"))
                if (parts.size < 2) return null
                val rawAmt = parts[0]
                val isEst = rawAmt.startsWith("~")
                val amtStr = rawAmt.removePrefix("~")
                return AlertFlowLeg(
                    amountText = AlertAmountFormatter.compactDecimal(amtStr),
                    symbol = parts[1],
                    assetAddress = assetAddress,
                    isEstimated = isEst
                )
            }

            lines.forEachIndexed { idx, line ->
                if (idx == 0 && firstFields.size >= 2 && isWm) return@forEachIndexed
                when {
                    line.startsWith("付款钱包 ") -> {
                        if (payerWallet.isEmpty()) payerWallet = line.removePrefix("付款钱包 ").trim()
                    }
                    line.startsWith("交互合约 ") -> {
                        val parts = line.removePrefix("交互合约 ").split(" · ")
                        if (targetContract.isEmpty() && parts.isNotEmpty()) targetContract = parts[0].trim()
                        if (parts.size > 1) methodSelector = parts[1].trim()
                    }
                    line.startsWith("随交易发送 ") -> {
                        val clean = line.removePrefix("随交易发送 ")
                            .replace("（未扣退款）", "")
                            .replace("（不扣退款）", "")
                            .trim()
                        val tokens = clean.split(Regex("\\s+"))
                        if (tokens.isNotEmpty()) {
                            nativeSentCompact = AlertAmountFormatter.compactDecimal(tokens[0])
                            if (tokens.size >= 2) nativeSentSymbol = tokens[1]
                        }
                    }
                    line.startsWith("目标链 ") -> {
                        destinationChain = line.removePrefix("目标链 ").trim()
                    }
                    line.startsWith("http://") || line.startsWith("https://") -> {
                        if (directExplorerUrl.isEmpty()) directExplorerUrl = line
                    }
                    line.contains("原子单位") -> { /* raw fallback ignored when readable lines exist */ }
                    line.startsWith("NFT #") -> {
                        if (nftTokenId.isEmpty()) nftTokenId = line.removePrefix("NFT #").trim()
                    }
                    line.startsWith("NFT 铸入合约金库 ") -> {
                        if (protocolLabel.isEmpty()) protocolLabel = "金库托管"
                    }
                    line.startsWith("花费 ") -> {
                        if (parsedSpentLeg == null) parsedSpentLeg = parseAmountSymbol(line.removePrefix("花费 "))
                    }
                    line.startsWith("支出 ") -> {
                        if (parsedSpentLeg == null) parsedSpentLeg = parseAmountSymbol(line.removePrefix("支出 "))
                    }
                    line.startsWith("估计流出 ") -> {
                        if (parsedSpentLeg == null) parsedSpentLeg = parseAmountSymbol(line.removePrefix("估计流出 "))?.copy(isEstimated = true)
                    }
                    line.startsWith("实收 ") -> {
                        if (parsedReceivedLeg == null) parsedReceivedLeg = parseAmountSymbol(line.removePrefix("实收 "))
                    }
                    line.startsWith("收到 ") -> {
                        if (parsedReceivedLeg == null) parsedReceivedLeg = parseAmountSymbol(line.removePrefix("收到 "))
                    }
                    line.startsWith("估计流入 ") -> {
                        if (parsedReceivedLeg == null) parsedReceivedLeg = parseAmountSymbol(line.removePrefix("估计流入 "))?.copy(isEstimated = true)
                    }
                    line.startsWith("代币净流出 ") -> {
                        val parts = line.removePrefix("代币净流出 ").split(" · ")
                        if (parsedSpentLeg == null) {
                            parsedSpentLeg = parseAmountSymbol(parts[0], parts.getOrNull(1)?.trim().orEmpty())
                        }
                    }
                    line.startsWith("代币净流入 ") -> {
                        val parts = line.removePrefix("代币净流入 ").split(" · ")
                        if (parsedReceivedLeg == null) {
                            parsedReceivedLeg = parseAmountSymbol(parts[0], parts.getOrNull(1)?.trim().orEmpty())
                        }
                    }
                    line.startsWith("方向 ") -> {
                        directionText = line.removePrefix("方向 ").trim()
                        if ((directionText == "计价币互换" || directionText == "币换币") && reasonNote.isEmpty()) {
                            reasonNote = directionText
                        }
                    }
                    line.startsWith("资产 ") || line.startsWith("消息接收地址 ") || line.startsWith("首批接收地址 ") || line.startsWith("接收地址 ") || line.startsWith("参数中每笔 ") || line.startsWith("同类交互 ") -> Unit
                    line.startsWith("疑似内盘买入") || line.startsWith("执行失败") ||
                        line.contains("未核实") || line.contains("待核实") || line.contains("未确认") ||
                        line.contains("匹配") || line.contains("路由事件") || line.contains("交易带付款") ||
                        line.contains("有执行日志") || line.contains("同一入口付款") ||
                        line.contains("疑似") || line.contains("批量分发") || line.contains("监控组") -> {
                        if (reasonNote.isEmpty()) reasonNote = line
                    }
                    isWm && knownPrefixes.none { line.startsWith(it) } -> {
                        if (groups.isEmpty() && !looksLikeProtocol(line)) {
                            groups = line.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
                        } else if (protocolLabel.isEmpty()) {
                            protocolLabel = line
                        }
                    }
                }
            }

            val rawKind = item.trade?.kind?.takeIf { it.isNotBlank() } ?: headerKind
            val isNftMint = rawKind == "nft-mint" || item.title.endsWith("nft-mint")
            val actionKind = when (rawKind) {
                "swap-buy" -> AlertActionBadgeKind.OUTER_BUY
                "swap-sell" -> AlertActionBadgeKind.OUTER_SELL
                "swap" -> when (directionText) {
                    "买入" -> AlertActionBadgeKind.OUTER_BUY
                    "卖出" -> AlertActionBadgeKind.OUTER_SELL
                    else -> AlertActionBadgeKind.OUTER_SWAP
                }
                "launch-buy" -> AlertActionBadgeKind.LAUNCH_BUY
                "curve-buy" -> AlertActionBadgeKind.INNER_BUY
                "curve-sell" -> AlertActionBadgeKind.INNER_SELL
                "curve-candidate", "internal-buy-candidate" -> AlertActionBadgeKind.CURVE_CANDIDATE
                "bridge-start", "bridge-delivered", "bridge-suspected" -> AlertActionBadgeKind.BRIDGE
                "ido-participation" -> AlertActionBadgeKind.IDO
                "paid-contract-cluster", "free-contract-cluster", "buy-consensus-urgent", "mint-consensus-urgent", "btc-anchor-rotation" -> AlertActionBadgeKind.PAID_CLUSTER
                "batch-gas-funding", "batch-distribution", "batch-transfer" -> AlertActionBadgeKind.BATCH_GAS
                "paid-contract", "relay-deposit", "asset-redemption", "liquidity-add", "card-transfer", "card-listing", "btc-protocol" -> AlertActionBadgeKind.PAID_CONTRACT
                "token-mint", "nft-mint", "nft-mint-candidate", "nft-reservation", "mint-ticket", "nft-open-request", "nft-upgrade-request", "btc-mint-commit" -> AlertActionBadgeKind.MINT
                "nft-mint-assisted" -> AlertActionBadgeKind.MINT_ASSISTED
                else -> when {
                    item.title.contains("外盘买入") -> AlertActionBadgeKind.OUTER_BUY
                    item.title.contains("外盘卖出") -> AlertActionBadgeKind.OUTER_SELL
                    item.title.contains("外盘兑换") -> AlertActionBadgeKind.OUTER_SWAP
                    item.title.contains("首币买入") -> AlertActionBadgeKind.LAUNCH_BUY
                    item.title.contains("内盘买入") -> AlertActionBadgeKind.INNER_BUY
                    item.title.contains("内盘卖出") -> AlertActionBadgeKind.INNER_SELL
                    item.title.contains("疑似内盘") -> AlertActionBadgeKind.CURVE_CANDIDATE
                    item.title.contains("跨链") -> AlertActionBadgeKind.BRIDGE
                    item.title.contains("IDO") || item.title.contains("认购") -> AlertActionBadgeKind.IDO
                    item.title.contains("批量发油") || item.title.contains("批量分发") || item.title.contains("批量代币转移") || item.title.contains("小额原生币分发") -> AlertActionBadgeKind.BATCH_GAS
                    item.title.contains("多组钱包") -> AlertActionBadgeKind.PAID_CLUSTER
                    item.title.contains("付费交互") -> AlertActionBadgeKind.PAID_CONTRACT
                    isNftMint || item.title.contains("Mint") -> AlertActionBadgeKind.MINT
                    else -> AlertActionBadgeKind.GENERIC
                }
            }

            val isBtcHeader = headerChainRaw.equals("btc", ignoreCase = true) ||
                item.message.contains("mempool.space/tx/", ignoreCase = true)
            val txHash = item.trade?.txHash?.takeIf { it.isNotBlank() }
                ?: entities.firstOrNull { it.kind == ExtractedEntityKind.EVM_TX || it.kind == ExtractedEntityKind.SOLANA_TX }?.value
                ?: btcTxUrlRegex.find(item.message)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                ?: (if (isBtcHeader) rawBtcTxRegex.find(item.message)?.groupValues?.get(1)?.lowercase(Locale.ROOT) else null)
                ?: ""
            val tokenAddress = item.trade?.token?.takeIf { it.isNotBlank() }
                ?: caRegex.find(item.message)?.groupValues?.get(1)
                ?: ""
            val txExplorerUrl = directExplorerUrl.ifEmpty {
                if (isBtcHeader && txHash.matches(Regex("[0-9a-f]{64}", RegexOption.IGNORE_CASE))) "https://mempool.space/tx/$txHash"
                else EvmChainAssets.explorerTxUrl(chainId, txHash)
            }
            val legTokenSymbol = listOfNotNull(parsedReceivedLeg, parsedSpentLeg)
                .firstOrNull { leg ->
                    tokenAddress.isNotEmpty() &&
                        leg.assetAddress.equals(tokenAddress, ignoreCase = true) &&
                        leg.symbol.isNotBlank() &&
                        !leg.symbol.startsWith("0x", ignoreCase = true)
                }?.symbol.orEmpty()
            val tokenSymbol = EvmChainAssets.knownTokenSymbol(chainId, tokenAddress)?.takeIf { it.isNotBlank() }
                ?: legTokenSymbol
            val tokenShort = if (tokenSymbol.isNotEmpty()) tokenSymbol
                else if (tokenAddress.isNotEmpty()) AlertTextParser.abbreviate(tokenAddress, 6, 4)
                else "目标代币"

            var outLeg = parsedSpentLeg ?: nativeSentCompact.takeIf { it.isNotEmpty() }?.let {
                AlertFlowLeg(it, nativeSentSymbol, isEstimated = true)
            }
            var inLeg = parsedReceivedLeg
            when (actionKind) {
                AlertActionBadgeKind.OUTER_BUY, AlertActionBadgeKind.INNER_BUY,
                AlertActionBadgeKind.LAUNCH_BUY, AlertActionBadgeKind.CURVE_CANDIDATE -> {
                    if (outLeg == null) outLeg = AlertFlowLeg("", nativeSentSymbol)
                    if (inLeg == null && tokenAddress.isNotEmpty()) inLeg = AlertFlowLeg("", tokenShort, tokenAddress)
                }
                AlertActionBadgeKind.OUTER_SELL, AlertActionBadgeKind.INNER_SELL -> {
                    if (outLeg == null && tokenAddress.isNotEmpty()) outLeg = AlertFlowLeg("", tokenShort, tokenAddress)
                    if (inLeg == null) inLeg = AlertFlowLeg("", nativeSentSymbol)
                }
                AlertActionBadgeKind.BRIDGE -> {
                    if (outLeg == null && tokenAddress.isNotEmpty()) outLeg = AlertFlowLeg("", tokenShort, tokenAddress)
                    if (inLeg == null) inLeg = AlertFlowLeg("", if (destinationChain.isEmpty()) "目标链待核实" else "跨链 → $destinationChain")
                }
                AlertActionBadgeKind.IDO, AlertActionBadgeKind.PAID_CONTRACT, AlertActionBadgeKind.PAID_CLUSTER -> {
                    if (inLeg == null && targetContract.isNotEmpty()) {
                        inLeg = AlertFlowLeg("", "合约 ${AlertTextParser.abbreviate(targetContract, 6, 4)}", targetContract)
                    }
                }
                AlertActionBadgeKind.MINT -> {
                    if (inLeg == null) {
                        inLeg = AlertFlowLeg("", if (nftTokenId.isNotEmpty()) "NFT #$nftTokenId" else tokenShort, tokenAddress)
                    }
                }
                else -> Unit
            }

            val finalChainDisplayName = chainDisplayName.ifEmpty { if (isBtcHeader) "BTC" else "" }
            return AlertSummaryDigest(
                isWalletMonitorAlert = isWm,
                actionKind = actionKind,
                isNftMint = isNftMint,
                nftTokenId = nftTokenId,
                chainId = chainId,
                chainDisplayName = finalChainDisplayName,
                protocolLabel = protocolLabel,
                groups = groups,
                payerWallet = payerWallet,
                targetContract = targetContract,
                methodSelector = methodSelector,
                tokenAddress = tokenAddress,
                tokenSymbol = tokenSymbol,
                txHash = txHash,
                txExplorerUrl = txExplorerUrl,
                destinationChain = destinationChain,
                outLeg = outLeg,
                inLeg = inLeg,
                reasonNote = reasonNote
            )
        }

        private fun looksLikeProtocol(line: String): Boolean {
            val lower = line.lowercase(Locale.ROOT)
            return protocolMarkers.any { lower.contains(it) }
        }
    }
}
