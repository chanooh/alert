import Foundation

/// Human-friendly compact formatting for token amounts & native values.
/// Eliminates ugly 18-decimal trailing precision and raw atomic units in the UI.
public enum AlertAmountFormatter {
    public static func compactDecimal(_ raw: String) -> String {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty, let value = Double(cleaned), value.isFinite else { return cleaned }
        let absVal = abs(value)
        let sign = value < 0 ? "-" : ""
        if absVal == 0 { return "0" }
        if absVal >= 1_000_000_000 {
            return "\(sign)\(trimZeros(String(format: "%.2f", absVal / 1_000_000_000)))B"
        }
        if absVal >= 1_000_000 {
            return "\(sign)\(trimZeros(String(format: "%.2f", absVal / 1_000_000)))M"
        }
        if absVal >= 10_000 {
            return "\(sign)\(trimZeros(String(format: "%.2f", absVal / 1_000)))K"
        }
        if absVal >= 100 {
            return "\(sign)\(trimZeros(String(format: "%.2f", absVal)))"
        }
        if absVal >= 1 {
            return "\(sign)\(trimZeros(String(format: "%.3f", absVal)))"
        }
        if absVal >= 0.001 {
            return "\(sign)\(trimZeros(String(format: "%.4f", absVal)))"
        }
        if absVal >= 0.00001 {
            return "\(sign)\(trimZeros(String(format: "%.6f", absVal)))"
        }
        return "\(sign)\(String(format: "%.2e", absVal))"
    }

    private static func trimZeros(_ s: String) -> String {
        guard s.contains(".") else { return s }
        var out = s
        while out.last == "0" { out.removeLast() }
        if out.last == "." { out.removeLast() }
        return out
    }
}

public enum AlertActionBadgeKind: String, Equatable, Sendable {
    case outerBuy
    case outerSell
    case outerSwap
    case launchBuy
    case innerBuy
    case innerSell
    case curveCandidate
    case bridge
    case ido
    case paidCluster
    case paidContract
    case batchGas
    case mint
    case mintAssisted
    case generic

    public var label: String {
        switch self {
        case .outerBuy: return "外盘买入"
        case .outerSell: return "外盘卖出"
        case .outerSwap: return "外盘兑换"
        case .launchBuy: return "首币买入"
        case .innerBuy: return "内盘买入"
        case .innerSell: return "内盘卖出"
        case .curveCandidate: return "疑似内盘"
        case .bridge: return "疑似跨链"
        case .ido: return "IDO / 认购"
        case .paidCluster: return "多组信号"
        case .paidContract: return "付费交互"
        case .batchGas: return "批量分发"
        case .mint: return "铸造 Mint"
        case .mintAssisted: return "协助铸造"
        case .generic: return "系统通知"
        }
    }

    public var systemImage: String {
        switch self {
        case .outerBuy: return "arrow.up.right.circle.fill"
        case .outerSell, .innerSell: return "arrow.down.right.circle.fill"
        case .outerSwap: return "arrow.triangle.2.circlepath.circle.fill"
        case .launchBuy, .innerBuy: return "flame.fill"
        case .curveCandidate: return "sparkle.magnifyingglass"
        case .bridge: return "arrow.left.arrow.right.circle.fill"
        case .ido: return "star.circle.fill"
        case .paidCluster: return "person.2.wave.2.fill"
        case .paidContract: return "doc.text.magnifyingglass"
        case .batchGas: return "fuelpump.fill"
        case .mint: return "wand.and.stars"
        case .mintAssisted: return "person.2.fill"
        case .generic: return "bell.fill"
        }
    }
}

public struct AlertFlowLeg: Codable, Equatable, Sendable {
    public let amountText: String
    public let symbol: String
    public let assetAddress: String
    public let isEstimated: Bool
    public let rawAmount: String?

    public var displayText: String {
        let amt = amountText.trimmingCharacters(in: .whitespacesAndNewlines)
        let sym = symbol.trimmingCharacters(in: .whitespacesAndNewlines)
        if amt.isEmpty { return sym.isEmpty ? "—" : sym }
        return sym.isEmpty ? amt : "\(amt) \(sym)"
    }

    public init(amountText: String, symbol: String, assetAddress: String = "", isEstimated: Bool = false, rawAmount: String? = nil) {
        self.amountText = amountText
        self.symbol = symbol
        self.assetAddress = assetAddress
        self.isEstimated = isEstimated
        self.rawAmount = rawAmount
    }
}

/// Optional on-chain enrichment (populated by TradeRuntime `txDigest` or future WalletMonitor structured payload).
public struct AlertTxEnrichment: Codable, Equatable, Sendable {
    public let chainId: Int
    public let txHash: String
    public let tokenAddress: String
    public let tokenSymbol: String
    public let tokenName: String
    public let walletAddress: String
    public let targetContract: String
    public let methodSelector: String
    public let methodSignature: String
    public let methodArgsSummary: String
    public let outLeg: AlertFlowLeg?
    public let inLeg: AlertFlowLeg?
    public let walletTokenBalance: String?
    public let myTokenBalance: String?
    public let note: String?
    public let blockHeight: Int?
    public let blockHash: String?
    public let isFinalized: Bool

    public init(
        chainId: Int,
        txHash: String,
        tokenAddress: String = "",
        tokenSymbol: String = "",
        tokenName: String = "",
        walletAddress: String = "",
        targetContract: String = "",
        methodSelector: String = "",
        methodSignature: String = "",
        methodArgsSummary: String = "",
        outLeg: AlertFlowLeg? = nil,
        inLeg: AlertFlowLeg? = nil,
        walletTokenBalance: String? = nil,
        myTokenBalance: String? = nil,
        note: String? = nil,
        blockHeight: Int? = nil,
        blockHash: String? = nil,
        isFinalized: Bool = false
    ) {
        self.chainId = chainId
        self.txHash = txHash
        self.tokenAddress = tokenAddress
        self.tokenSymbol = tokenSymbol
        self.tokenName = tokenName
        self.walletAddress = walletAddress
        self.targetContract = targetContract
        self.methodSelector = methodSelector
        self.methodSignature = methodSignature
        self.methodArgsSummary = methodArgsSummary
        self.outLeg = outLeg
        self.inLeg = inLeg
        self.walletTokenBalance = walletTokenBalance
        self.myTokenBalance = myTokenBalance
        self.note = note
        self.blockHeight = blockHeight
        self.blockHash = blockHash
        self.isFinalized = isFinalized
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        chainId = try c.decode(Int.self, forKey: .chainId)
        txHash = try c.decode(String.self, forKey: .txHash)
        tokenAddress = try c.decodeIfPresent(String.self, forKey: .tokenAddress) ?? ""
        tokenSymbol = try c.decodeIfPresent(String.self, forKey: .tokenSymbol) ?? ""
        tokenName = try c.decodeIfPresent(String.self, forKey: .tokenName) ?? ""
        walletAddress = try c.decodeIfPresent(String.self, forKey: .walletAddress) ?? ""
        targetContract = try c.decodeIfPresent(String.self, forKey: .targetContract) ?? ""
        methodSelector = try c.decodeIfPresent(String.self, forKey: .methodSelector) ?? ""
        methodSignature = try c.decodeIfPresent(String.self, forKey: .methodSignature) ?? ""
        methodArgsSummary = try c.decodeIfPresent(String.self, forKey: .methodArgsSummary) ?? ""
        outLeg = try c.decodeIfPresent(AlertFlowLeg.self, forKey: .outLeg)
        inLeg = try c.decodeIfPresent(AlertFlowLeg.self, forKey: .inLeg)
        walletTokenBalance = try c.decodeIfPresent(String.self, forKey: .walletTokenBalance)
        myTokenBalance = try c.decodeIfPresent(String.self, forKey: .myTokenBalance)
        note = try c.decodeIfPresent(String.self, forKey: .note)
        blockHeight = try c.decodeIfPresent(Int.self, forKey: .blockHeight)
        blockHash = try c.decodeIfPresent(String.self, forKey: .blockHash)
        isFinalized = try c.decodeIfPresent(Bool.self, forKey: .isFinalized) ?? false
    }

    public func historicalSummary(showCachedStatus: Bool = false) -> AlertTxEnrichment {
        let notes = [note, showCachedStatus && !isFinalized ? "上次解析，链上状态待核对" : nil].compactMap { $0 }
        return AlertTxEnrichment(
            chainId: chainId, txHash: txHash, tokenAddress: tokenAddress, tokenSymbol: tokenSymbol, tokenName: tokenName,
            walletAddress: walletAddress, targetContract: targetContract, methodSelector: methodSelector,
            methodSignature: methodSignature, methodArgsSummary: methodArgsSummary,
            outLeg: outLeg, inLeg: inLeg, note: notes.isEmpty ? nil : notes.joined(separator: " · "),
            blockHeight: blockHeight, blockHash: blockHash, isFinalized: isFinalized
        )
    }
}

public struct InboxDisplayEntry: Identifiable, Equatable, Sendable {
    public let primary: AlertHistoryItem
    public let groupedItems: [AlertHistoryItem]
    public let foldKey: String?

    public var id: String { primary.id }
    public var count: Int { groupedItems.count }
    public var isFolded: Bool { groupedItems.count > 1 }
    public var unreadCount: Int { groupedItems.reduce(0) { $0 + ($1.read ? 0 : 1) } }
    public var hasUnread: Bool { unreadCount > 0 }

    public init(primary: AlertHistoryItem, groupedItems: [AlertHistoryItem], foldKey: String? = nil) {
        self.primary = primary
        self.groupedItems = groupedItems
        self.foldKey = foldKey
    }
}

/// High-signal, scannable digest for the right-hand DetailView hero card and inbox row badges.
public struct AlertSummaryDigest: Equatable, Sendable {
    public let isWalletMonitorAlert: Bool
    public let actionKind: AlertActionBadgeKind
    public let isNftMint: Bool
    public let nftTokenId: String
    public let chain: TradeChain?
    public let chainId: Int?
    public let chainDisplayName: String
    public let protocolLabel: String
    public let groups: [String]
    public let payerWallet: String
    public let targetContract: String
    public let methodSelector: String
    public let methodSignature: String
    public let methodArgsSummary: String
    public let tokenAddress: String
    public let tokenSymbol: String
    public let tokenName: String
    public let txHash: String
    public let txExplorerUrl: String
    public let destinationChain: String
    public let outLeg: AlertFlowLeg?
    public let inLeg: AlertFlowLeg?
    public let walletTokenBalance: String?
    public let myTokenBalance: String?
    public let reasonNote: String
    public let hasRawAtomicUnits: Bool
    public private(set) var blockHeight: Int? = nil
    public private(set) var blockHash: String? = nil

    public var isBtc: Bool {
        chainDisplayName.caseInsensitiveCompare("BTC") == .orderedSame
    }

    public var tokenExplorerUrl: String {
        guard !isBtc, !tokenAddress.isEmpty, let prefix = chain?.explorerTokenPrefix, !prefix.isEmpty else { return "" }
        return prefix + tokenAddress
    }

    public var walletExplorerUrl: String {
        guard !payerWallet.isEmpty else { return "" }
        if isBtc { return "https://mempool.space/address/\(payerWallet)" }
        guard let prefix = chain?.explorerAddressPrefix, !prefix.isEmpty else { return "" }
        return prefix + payerWallet
    }

    public var targetExplorerUrl: String {
        guard !targetContract.isEmpty else { return "" }
        if isBtc { return "https://mempool.space/address/\(targetContract)" }
        guard let prefix = chain?.explorerAddressPrefix, !prefix.isEmpty else { return "" }
        return prefix + targetContract
    }

    public var dexScreenerUrl: String {
        guard !isBtc, !tokenAddress.isEmpty, let slug = chain?.dexScreenerSlug else { return "" }
        return "https://dexscreener.com/\(slug)/\(tokenAddress)"
    }

    public var tokenDisplayLabel: String {
        if !tokenSymbol.isEmpty && !tokenName.isEmpty && tokenName.lowercased() != tokenSymbol.lowercased() {
            return "\(tokenSymbol) (\(tokenName))"
        }
        if !tokenSymbol.isEmpty { return tokenSymbol }
        if !tokenName.isEmpty { return tokenName }
        if !tokenAddress.isEmpty { return AlertTextParser.abbreviate(tokenAddress, head: 6, tail: 4) }
        return "—"
    }

    public var methodDisplayTitle: String {
        if !methodSignature.isEmpty { return methodSignature }
        return methodSelector
    }

    public var compactCallBadge: String {
        guard !methodSignature.isEmpty else { return "" }
        let fnName = methodSignature.split(separator: "(", maxSplits: 1).first.map(String.init) ?? methodSignature
        if methodArgsSummary.isEmpty { return "\(fnName)()" }
        let clipped = methodArgsSummary.count > 28 ? String(methodArgsSummary.prefix(27)) + "…" : methodArgsSummary
        return "\(fnName)(\(clipped))"
    }

    public var canEnrichOnChain: Bool {
        guard let chain, let id = chainId, chain.isEvm || chain == .solana else { return false }
        return TradeManualInput.validHash(txHash, chainId: id)
    }

    /// Folding key for same-wallet, same-contract NFT mints.
    /// Different wallets minting the same contract intentionally get distinct keys so each wallet notifies once.
    public var nftMintFoldKey: String? {
        guard isNftMint, !tokenAddress.isEmpty else { return nil }
        let walletScope: String
        if !payerWallet.isEmpty {
            walletScope = payerWallet.lowercased()
        } else if !groups.isEmpty {
            walletScope = "group:" + groups.map { $0.lowercased() }.sorted().joined(separator: "/")
        } else {
            return nil
        }
        return "\(chainId ?? 0):\(tokenAddress.lowercased()):\(walletScope)"
    }

    /// Unified inbox folding key:
    /// - Same-wallet, same-contract NFT mints
    /// - Same-wallet, same-contract, same-selector single-wallet paid-contract interactions
    /// Different wallets or multi-group clusters still notify independently.
    public var inboxFoldKey: String? {
        if let nftKey = nftMintFoldKey { return "nft:\(nftKey)" }
        if actionKind == .paidContract, !targetContract.isEmpty, !payerWallet.isEmpty {
            return "paid:\(chainId ?? 0):\(targetContract.lowercased()):\(methodSelector.lowercased()):\(payerWallet.lowercased())"
        }
        return nil
    }

    public static func foldInboxItems(_ items: [AlertHistoryItem]) -> [InboxDisplayEntry] {
        var entries: [InboxDisplayEntry] = []
        var keyToIndex: [String: Int] = [:]
        for item in items {
            let digest = AlertSummaryDigest.parse(item)
            if let key = digest.inboxFoldKey {
                if let idx = keyToIndex[key] {
                    let existing = entries[idx]
                    entries[idx] = InboxDisplayEntry(
                        primary: existing.primary,
                        groupedItems: existing.groupedItems + [item],
                        foldKey: key
                    )
                } else {
                    keyToIndex[key] = entries.count
                    entries.append(InboxDisplayEntry(primary: item, groupedItems: [item], foldKey: key))
                }
            } else {
                entries.append(InboxDisplayEntry(primary: item, groupedItems: [item], foldKey: nil))
            }
        }
        return entries
    }

    public static func shouldSuppressSystemNotification(for item: AlertHistoryItem, priorHistory: [AlertHistoryItem]) -> Bool {
        let digest = AlertSummaryDigest.parse(item)
        guard let key = digest.inboxFoldKey else { return false }
        return priorHistory.contains { existing in
            existing.id != item.id && AlertSummaryDigest.parse(existing).inboxFoldKey == key
        }
    }

    public func merged(with enrichment: AlertTxEnrichment) -> AlertSummaryDigest {
        let resolvedToken = tokenAddress.isEmpty ? enrichment.tokenAddress : tokenAddress
        let resolvedSymbol = !enrichment.tokenSymbol.isEmpty ? enrichment.tokenSymbol : tokenSymbol
        let resolvedName = !enrichment.tokenName.isEmpty ? enrichment.tokenName : tokenName
        let resolvedWallet = payerWallet.isEmpty ? enrichment.walletAddress : payerWallet
        let resolvedTarget = targetContract.isEmpty ? enrichment.targetContract : targetContract
        let resolvedSelector = methodSelector.isEmpty ? enrichment.methodSelector : methodSelector
        let resolvedSignature = !enrichment.methodSignature.isEmpty ? enrichment.methodSignature : methodSignature
        let resolvedArgsSummary = !enrichment.methodArgsSummary.isEmpty ? enrichment.methodArgsSummary : methodArgsSummary
        func upgradeFallbackLeg(_ leg: AlertFlowLeg?) -> AlertFlowLeg? {
            guard let leg, !resolvedSymbol.isEmpty, !resolvedToken.isEmpty else { return leg }
            if leg.assetAddress.lowercased() == resolvedToken.lowercased() && (leg.symbol.hasPrefix("0x") || leg.symbol.contains("...")) {
                return AlertFlowLeg(
                    amountText: leg.amountText,
                    symbol: resolvedSymbol,
                    assetAddress: leg.assetAddress,
                    isEstimated: leg.isEstimated,
                    rawAmount: leg.rawAmount
                )
            }
            return leg
        }
        let resolvedOut = upgradeFallbackLeg(enrichment.outLeg ?? outLeg)
        var resolvedIn = upgradeFallbackLeg(enrichment.inLeg ?? inLeg)
        if actionKind == .mint, resolvedOut != nil, resolvedIn == nil {
            let label = !resolvedSymbol.isEmpty ? resolvedSymbol
                : (!resolvedName.isEmpty ? resolvedName : (nftTokenId.isEmpty ? "" : "NFT #\(nftTokenId)"))
            if !label.isEmpty {
                resolvedIn = AlertFlowLeg(amountText: "", symbol: label, assetAddress: resolvedToken)
            }
        }
        return AlertSummaryDigest(
            isWalletMonitorAlert: isWalletMonitorAlert,
            actionKind: actionKind,
            isNftMint: isNftMint,
            nftTokenId: nftTokenId,
            chain: chain,
            chainId: chainId,
            chainDisplayName: chainDisplayName,
            protocolLabel: protocolLabel,
            groups: groups,
            payerWallet: resolvedWallet,
            targetContract: resolvedTarget,
            methodSelector: resolvedSelector,
            methodSignature: resolvedSignature,
            methodArgsSummary: resolvedArgsSummary,
            tokenAddress: resolvedToken,
            tokenSymbol: resolvedSymbol,
            tokenName: resolvedName,
            txHash: txHash,
            txExplorerUrl: txExplorerUrl,
            destinationChain: destinationChain,
            outLeg: resolvedOut,
            inLeg: resolvedIn,
            walletTokenBalance: enrichment.walletTokenBalance ?? walletTokenBalance,
            myTokenBalance: enrichment.myTokenBalance ?? myTokenBalance,
            reasonNote: [reasonNote, enrichment.note ?? ""].filter { !$0.isEmpty }.joined(separator: " · "),
            hasRawAtomicUnits: [resolvedOut, resolvedIn].compactMap { $0 }.contains { $0.symbol.contains("原子单位") },
            blockHeight: blockHeight, blockHash: blockHash
        )
    }

    public static func parse(_ item: AlertHistoryItem, customChains: [CustomChainProfile]? = nil) -> AlertSummaryDigest {
        if let event = item.walletEvent { return structured(event, customChains: customChains) }
        let intent = TradeNoticeIntent.resolve(item)
        let lines = item.message
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        let isWm = item.title.hasPrefix("WalletMonitor · ") || item.trade != nil

        // 1. Chain & Chain ID
        let firstFields = lines.first?.components(separatedBy: " · ") ?? []
        let headerChainRaw = firstFields.count >= 2 ? firstFields[0].lowercased() : ""
        let isBtcHeader = headerChainRaw == "btc" || item.message.lowercased().contains("mempool.space/tx/")
        let headerChain = firstFields.count >= 2 ? TradeChain(rawValue: headerChainRaw) : nil
        let headerKind = firstFields.count >= 2 ? firstFields[1] : ""

        let chainId = isBtcHeader ? nil : (intent?.chainId ?? item.trade?.chainId ?? headerChain?.chainId ?? TradeChain.infer(from: "\(item.title)\n\(item.message)")?.chainId)
        let chain: TradeChain? = {
            if isBtcHeader { return nil }
            if let id = chainId, let known = TradeChain.from(chainId: id) { return known }
            if let headerChain { return headerChain }
            if let id = chainId, customChains?.contains(where: { $0.chainId == id }) == true { return .custom }
            return TradeChain.infer(from: "\(item.title)\n\(item.message)")
        }()
        let chainDisplayName: String = {
            if isBtcHeader { return "BTC" }
            if let id = chainId, let custom = customChains?.first(where: { $0.chainId == id }) { return custom.name }
            if let chain { return chain.displayName }
            if let id = chainId { return "链 \(id)" }
            return ""
        }()

        // 2. Action Kind
        let rawKind = item.trade?.kind ?? headerKind
        let actionKind: AlertActionBadgeKind = {
            if let intent {
                switch (intent.route, intent.side) {
                case (.outerDex, .buy): return .outerBuy
                case (.outerDex, .sell): return .outerSell
                case (.outerDex, nil): return .outerSwap
                case (.innerCurve, _):
                    if rawKind == "launch-buy" { return .launchBuy }
                    if rawKind == "curve-candidate" { return .curveCandidate }
                    return .innerBuy
                }
            }
            switch rawKind {
            case "swap-buy": return .outerBuy
            case "swap-sell": return .outerSell
            case "swap": return .outerSwap
            case "launch-buy": return .launchBuy
            case "curve-buy": return .innerBuy
            case "curve-sell": return .innerSell
            case "curve-candidate", "internal-buy-candidate": return .curveCandidate
            case "bridge-start", "bridge-delivered", "bridge-suspected": return .bridge
            case "ido-participation": return .ido
            case "paid-contract-cluster", "free-contract-cluster", "buy-consensus-urgent", "mint-consensus-urgent", "btc-anchor-rotation": return .paidCluster
            case "batch-gas-funding", "batch-distribution", "batch-transfer": return .batchGas
            case "paid-contract", "relay-deposit", "asset-redemption", "liquidity-add", "card-transfer", "card-listing", "btc-protocol": return .paidContract
            case "token-mint", "nft-mint", "nft-mint-candidate", "nft-reservation", "mint-ticket", "nft-open-request", "nft-upgrade-request", "btc-mint-commit": return .mint
            case "nft-mint-assisted": return .mintAssisted
            default:
                if item.title.contains("内盘卖出") { return .innerSell }
                if item.title.contains("跨链") { return .bridge }
                if item.title.contains("IDO") || item.title.contains("认购") { return .ido }
                if item.title.contains("批量发油") || item.title.contains("批量分发") || item.title.contains("批量代币转移") || item.title.contains("小额原生币分发") { return .batchGas }
                if item.title.contains("多组钱包") { return .paidCluster }
                if item.title.contains("付费交互") { return .paidContract }
                return .generic
            }
        }()

        // 3. Extract structured lines from WalletMonitor message
        let isNftMint = rawKind == "nft-mint" || item.title.hasSuffix("nft-mint")
        var nftTokenId = ""
        var payerWallet = item.trade?.wallet ?? ""
        var targetContract = item.trade?.target ?? ""
        var methodSelector = ""
        var destinationChain = ""
        var protocolLabel = ""
        var groups: [String] = []
        var nativeSentCompact = ""
        var nativeSentSymbol = isBtcHeader ? "BTC" : (chain?.nativeSymbol ?? "原生币")
        var parsedSpentLeg: AlertFlowLeg? = nil
        var parsedReceivedLeg: AlertFlowLeg? = nil
        var reasonNote = ""
        var hasRawAtomicUnits = false
        var directExplorerUrl = ""

        let knownPrefixes = [
            "方向 ", "花费 ", "支出 ", "估计流出 ", "实收 ", "收到 ", "估计流入 ", "资产 ", "付款钱包 ", "交互合约 ", "随交易发送 ",
            "代币净流出 ", "代币净流入 ", "代币合约 ", "检测到 ", "消息接收地址 ", "首批接收地址 ", "接收地址 ", "参数中每笔 ",
            "同类交互 ", "目标链 ", "NFT #", "NFT 铸入合约金库 ", "执行失败",
            "疑似内盘买入", "http://", "https://"
        ]

        var btcAssetSlug = ""
        func parseAmountSymbol(_ text: String, assetAddress: String = "") -> AlertFlowLeg? {
            let clean = text
                .replacingOccurrences(of: "（未扣退款）", with: "")
                .replacingOccurrences(of: "（不扣退款）", with: "")
                .trimmingCharacters(in: .whitespaces)
            let parts = clean.split(separator: " ")
            guard parts.count >= 2 else { return nil }
            let rawAmt = String(parts[0])
            let isEst = rawAmt.hasPrefix("~")
            let amt = isEst ? String(rawAmt.dropFirst()) : rawAmt
            return AlertFlowLeg(
                amountText: AlertAmountFormatter.compactDecimal(amt),
                symbol: String(parts[1]),
                assetAddress: assetAddress,
                isEstimated: isEst
            )
        }

        for (idx, line) in lines.enumerated() {
            if idx == 0 && firstFields.count >= 2 && isWm { continue }

            if line.hasPrefix("付款钱包 ") {
                if payerWallet.isEmpty {
                    payerWallet = String(line.dropFirst("付款钱包 ".count)).trimmingCharacters(in: .whitespaces)
                }
                continue
            }
            if line.hasPrefix("交互合约 ") {
                let rest = String(line.dropFirst("交互合约 ".count))
                let parts = rest.components(separatedBy: " · ")
                if targetContract.isEmpty, let first = parts.first {
                    targetContract = first.trimmingCharacters(in: .whitespaces)
                }
                if parts.count > 1 {
                    methodSelector = parts[1].trimmingCharacters(in: .whitespaces)
                }
                continue
            }
            if line.hasPrefix("随交易发送 ") {
                let rest = String(line.dropFirst("随交易发送 ".count))
                let clean = rest.replacingOccurrences(of: "（不扣退款）", with: "").trimmingCharacters(in: .whitespaces)
                let tokens = clean.split(separator: " ")
                if let first = tokens.first {
                    nativeSentCompact = AlertAmountFormatter.compactDecimal(String(first))
                    if tokens.count >= 2 { nativeSentSymbol = String(tokens[1]) }
                }
                continue
            }
            if line.hasPrefix("目标链 ") {
                destinationChain = String(line.dropFirst("目标链 ".count)).trimmingCharacters(in: .whitespaces)
                continue
            }
            if line.hasPrefix("http://") || line.hasPrefix("https://") {
                if directExplorerUrl.isEmpty { directExplorerUrl = line }
                continue
            }
            if line.contains("原子单位") {
                hasRawAtomicUnits = true
                continue
            }
            if line.hasPrefix("NFT #") {
                if nftTokenId.isEmpty {
                    nftTokenId = String(line.dropFirst("NFT #".count)).trimmingCharacters(in: .whitespaces)
                }
                continue
            }
            if line.hasPrefix("NFT 铸入合约金库 ") {
                if protocolLabel.isEmpty {
                    protocolLabel = "金库托管"
                }
                continue
            }
            if line.hasPrefix("花费 ") {
                if parsedSpentLeg == nil {
                    parsedSpentLeg = parseAmountSymbol(String(line.dropFirst("花费 ".count)))
                }
                continue
            }
            if line.hasPrefix("支出 ") {
                if parsedSpentLeg == nil {
                    parsedSpentLeg = parseAmountSymbol(String(line.dropFirst("支出 ".count)))
                }
                continue
            }
            if line.hasPrefix("估计流出 ") {
                if parsedSpentLeg == nil, let leg = parseAmountSymbol(String(line.dropFirst("估计流出 ".count))) {
                    parsedSpentLeg = AlertFlowLeg(amountText: leg.amountText, symbol: leg.symbol, assetAddress: leg.assetAddress, isEstimated: true)
                }
                continue
            }
            if line.hasPrefix("实收 ") {
                if parsedReceivedLeg == nil {
                    parsedReceivedLeg = parseAmountSymbol(String(line.dropFirst("实收 ".count)))
                }
                continue
            }
            if line.hasPrefix("收到 ") {
                if parsedReceivedLeg == nil {
                    parsedReceivedLeg = parseAmountSymbol(String(line.dropFirst("收到 ".count)))
                }
                continue
            }
            if line.hasPrefix("估计流入 ") {
                if parsedReceivedLeg == nil, let leg = parseAmountSymbol(String(line.dropFirst("估计流入 ".count))) {
                    parsedReceivedLeg = AlertFlowLeg(amountText: leg.amountText, symbol: leg.symbol, assetAddress: leg.assetAddress, isEstimated: true)
                }
                continue
            }
            if line.hasPrefix("代币净流出 ") && !line.contains("原子单位") {
                let parts = String(line.dropFirst("代币净流出 ".count)).components(separatedBy: " · ")
                if parsedSpentLeg == nil, let leg = parseAmountSymbol(parts[0], assetAddress: parts.count > 1 ? parts[1].trimmingCharacters(in: .whitespaces) : "") {
                    parsedSpentLeg = leg
                }
                continue
            }
            if line.hasPrefix("代币净流入 ") && !line.contains("原子单位") {
                let parts = String(line.dropFirst("代币净流入 ".count)).components(separatedBy: " · ")
                if parsedReceivedLeg == nil, let leg = parseAmountSymbol(parts[0], assetAddress: parts.count > 1 ? parts[1].trimmingCharacters(in: .whitespaces) : "") {
                    parsedReceivedLeg = leg
                }
                continue
            }
            if line.hasPrefix("方向 ") {
                let dir = String(line.dropFirst("方向 ".count)).trimmingCharacters(in: .whitespaces)
                if (dir == "计价币互换" || dir == "币换币"), reasonNote.isEmpty {
                    reasonNote = dir
                }
                continue
            }
            if line.hasPrefix("资产 ") {
                if isBtcHeader && btcAssetSlug.isEmpty {
                    btcAssetSlug = String(line.dropFirst("资产 ".count)).trimmingCharacters(in: .whitespaces)
                }
                continue
            }
            if line.hasPrefix("消息接收地址 ") || line.hasPrefix("首批接收地址 ") || line.hasPrefix("接收地址 ") || line.hasPrefix("参数中每笔 ") || line.hasPrefix("同类交互 ") || line.hasPrefix("代币合约 ") {
                continue
            }
            if line.hasPrefix("疑似内盘买入") || line.hasPrefix("执行失败")
                || line.contains("未核实") || line.contains("待核实") || line.contains("未确认")
                || line.contains("匹配") || line.contains("路由事件") || line.contains("交易带付款")
                || line.contains("有执行日志") || line.contains("同一入口付款")
                || line.contains("疑似") || line.contains("批量分发") || line.contains("监控组") {
                if reasonNote.isEmpty { reasonNote = line }
                continue
            }

            if isWm && !knownPrefixes.contains(where: { line.hasPrefix($0) }) {
                if groups.isEmpty && !looksLikeProtocol(line) {
                    groups = line.components(separatedBy: " / ")
                        .map { $0.trimmingCharacters(in: .whitespaces) }
                        .filter { !$0.isEmpty }
                } else if protocolLabel.isEmpty {
                    protocolLabel = line
                }
            }
        }

        // 4. Token & TxHash
        let candidates = (chain == .solana)
            ? AlertTextParser.solanaTradeInputCandidates(from: item.message)
            : AlertTextParser.tradeInputCandidates(from: item.message)
        let btcTxHash: String? = {
            guard isBtcHeader else { return nil }
            let patterns = [
                #"(?i)https?://(?:mempool\.space|blockstream\.info|ordiscan\.com|ordpool\.space|unisat\.io)/tx/([0-9a-f]{64})\b"#,
                #"(?i)(?<![0-9a-fx])([0-9a-f]{64})(?![0-9a-f])"#
            ]
            let ns = item.message as NSString
            let range = NSRange(location: 0, length: ns.length)
            for pat in patterns {
                if let rx = try? NSRegularExpression(pattern: pat),
                   let m = rx.firstMatch(in: item.message, range: range),
                   m.numberOfRanges > 1 {
                    return ns.substring(with: m.range(at: 1)).lowercased()
                }
            }
            return nil
        }()
        let txHash = intent?.sourceHash(in: item)
            ?? (item.trade?.txHash.isEmpty == false ? item.trade!.txHash : nil)
            ?? btcTxHash
            ?? candidates.preferredTransaction
            ?? candidates.transactionHashes.first
            ?? ""
        let tokenAddress = intent?.token(in: item)
            ?? (item.trade?.token.isEmpty == false ? item.trade!.token : nil)
            ?? (btcAssetSlug.isEmpty ? nil : btcAssetSlug)
            ?? candidates.preferredToken
            ?? ""

        let txExplorerUrl: String = {
            if !directExplorerUrl.isEmpty { return directExplorerUrl }
            if isBtcHeader && txHash.count == 64 { return "https://mempool.space/tx/\(txHash)" }
            guard !txHash.isEmpty, let prefix = chain?.explorerTxPrefix, !prefix.isEmpty else { return "" }
            return prefix + txHash
        }()

        // 5. Initial Flow Legs (before on-chain enrichment arrives)
        let tokenShort = tokenAddress.isEmpty ? "目标代币" : AlertTextParser.abbreviate(tokenAddress, head: 6, tail: 4)
        var outLeg: AlertFlowLeg? = nil
        var inLeg: AlertFlowLeg? = nil

        if let parsedSpentLeg {
            outLeg = parsedSpentLeg
        } else if !nativeSentCompact.isEmpty {
            outLeg = AlertFlowLeg(amountText: nativeSentCompact, symbol: nativeSentSymbol)
        }
        if let parsedReceivedLeg {
            inLeg = parsedReceivedLeg
        }
        switch actionKind {
        case .outerBuy, .innerBuy, .launchBuy, .curveCandidate:
            if outLeg == nil {
                outLeg = AlertFlowLeg(amountText: "", symbol: nativeSentSymbol)
            }
            if inLeg == nil, !tokenAddress.isEmpty {
                inLeg = AlertFlowLeg(amountText: "", symbol: tokenShort, assetAddress: tokenAddress)
            }
        case .outerSell:
            if outLeg == nil, !tokenAddress.isEmpty {
                outLeg = AlertFlowLeg(amountText: "", symbol: tokenShort, assetAddress: tokenAddress)
            }
            if inLeg == nil {
                inLeg = AlertFlowLeg(amountText: "", symbol: nativeSentSymbol)
            }
        case .bridge:
            if outLeg == nil, !tokenAddress.isEmpty {
                outLeg = AlertFlowLeg(amountText: "", symbol: tokenShort, assetAddress: tokenAddress)
            }
            if inLeg == nil {
                inLeg = AlertFlowLeg(amountText: "", symbol: destinationChain.isEmpty ? "目标链待核实" : "跨链 → \(destinationChain)")
            }
        case .ido, .paidContract, .paidCluster:
            if inLeg == nil, !targetContract.isEmpty {
                inLeg = AlertFlowLeg(amountText: "", symbol: "合约 \(AlertTextParser.abbreviate(targetContract, head: 6, tail: 4))", assetAddress: targetContract)
            }
        default:
            break
        }

        return AlertSummaryDigest(
            isWalletMonitorAlert: isWm,
            actionKind: actionKind,
            isNftMint: isNftMint,
            nftTokenId: nftTokenId,
            chain: chain,
            chainId: chainId,
            chainDisplayName: chainDisplayName,
            protocolLabel: protocolLabel,
            groups: groups,
            payerWallet: payerWallet,
            targetContract: targetContract,
            methodSelector: methodSelector,
            methodSignature: "",
            methodArgsSummary: "",
            tokenAddress: tokenAddress,
            tokenSymbol: knownQuoteSymbol(tokenAddress, chainId: chainId) ?? "",
            tokenName: "",
            txHash: txHash,
            txExplorerUrl: txExplorerUrl,
            destinationChain: destinationChain,
            outLeg: outLeg,
            inLeg: inLeg,
            walletTokenBalance: nil,
            myTokenBalance: nil,
            reasonNote: reasonNote,
            hasRawAtomicUnits: hasRawAtomicUnits
        )
    }

    private static func structured(_ event: WalletEvent, customChains: [CustomChainProfile]?) -> AlertSummaryDigest {
        let id = event.family == "solana" ? TradeChain.solanaTradeId : event.chainId
        let custom = customChains?.first { $0.chainId == id }
        let chain = id.flatMap(TradeChain.from(chainId:)) ?? (custom == nil ? nil : .custom)
        let kind: AlertActionBadgeKind
        switch event.kind {
        case "swap": kind = event.direction == "buy" ? .outerBuy : event.direction == "sell" ? .outerSell : .outerSwap
        case "curve-buy": kind = .innerBuy
        case "curve-sell": kind = .innerSell
        case "launch-buy": kind = .launchBuy
        case "curve-candidate", "internal-buy-candidate": kind = .curveCandidate
        case "bridge-start", "bridge-delivered", "bridge-suspected": kind = .bridge
        case "ido-participation": kind = .ido
        case "paid-contract-cluster", "free-contract-cluster", "buy-consensus-urgent", "mint-consensus-urgent", "btc-anchor-rotation": kind = .paidCluster
        case "batch-gas-funding", "batch-distribution", "batch-transfer": kind = .batchGas
        case "paid-contract", "relay-deposit", "asset-redemption", "liquidity-add", "card-transfer", "card-listing", "btc-protocol": kind = .paidContract
        case "nft-mint", "token-mint", "nft-mint-candidate", "nft-reservation", "mint-ticket", "nft-open-request", "nft-upgrade-request", "btc-mint-commit": kind = .mint
        case "nft-mint-assisted": kind = .mintAssisted
        default: kind = .generic
        }
        let token = event.asset == "native" ? "" : (event.asset ?? "")
        func primary(_ direction: String) -> WalletEvent.Flow? {
            let legs = event.flows.filter { $0.direction == direction }
            return legs.first { $0.asset == token } ?? legs.first
        }
        let outgoing = primary("out"), incoming = primary("in")
        let estimatedIncoming = incoming?.asset == "native" && [
            "swap-log+token-outflow+unwrap", "v4-swap+token-outflow",
            "okx-v3-receiver+swap+token-flow+unwrap", "okx-order+token-flow+unwrap",
            "router-swap+wallet-flow+unwrap", "router-swap+wallet-flow+wrapped-burn",
            "lifi-swap+wallet-flow+native-estimated"
        ].contains(event.confidence ?? "")
        let incomingLeg: AlertFlowLeg? = incoming.map { flow in
            let leg = flow.display
            return AlertFlowLeg(amountText: leg.amountText, symbol: leg.symbol, assetAddress: leg.assetAddress,
                                isEstimated: estimatedIncoming, rawAmount: leg.rawAmount)
        }
        let estimatedOutgoing = outgoing?.asset == "native" && (
            ["lifi-swap+wallet-flow+native-estimated", "dbc-swap+mint-account+asset-flow"].contains(event.confidence ?? "") ||
            (event.reason?.contains("估计流出") ?? false) ||
            (event.reason?.contains("未扣退款") ?? false) ||
            (event.reason?.contains("可能包含费用") ?? false)
        )
        let outgoingLeg: AlertFlowLeg? = outgoing.map { flow in
            let leg = flow.display
            return AlertFlowLeg(amountText: leg.amountText, symbol: leg.symbol, assetAddress: leg.assetAddress,
                                isEstimated: estimatedOutgoing, rawAmount: leg.rawAmount)
        }
        let isBtc = event.family == "btc" || event.chain == "btc"
        let explorer = isBtc ? "https://mempool.space/tx/" : (chain?.explorerTxPrefix ?? "")
        let chainLabel = isBtc ? "BTC" : (custom?.name ?? chain?.displayName ?? event.chain)
        return AlertSummaryDigest(
            isWalletMonitorAlert: true, actionKind: kind, isNftMint: event.kind == "nft-mint",
            nftTokenId: event.tokenId ?? "", chain: chain, chainId: id, chainDisplayName: chainLabel,
            protocolLabel: event.protocol ?? "", groups: event.groups, payerWallet: event.wallet ?? "", targetContract: event.target ?? "",
            methodSelector: event.selector ?? "", methodSignature: "", methodArgsSummary: "", tokenAddress: token,
            tokenSymbol: event.flows.first { $0.asset == token }?.symbol ?? knownQuoteSymbol(token, chainId: id) ?? "",
            tokenName: "", txHash: event.txId, txExplorerUrl: explorer.isEmpty ? "" : explorer + event.txId,
            destinationChain: event.destination ?? "", outLeg: outgoingLeg, inLeg: incomingLeg,
            walletTokenBalance: nil, myTokenBalance: nil, reasonNote: event.reason ?? "",
            hasRawAtomicUnits: [outgoing, incoming].compactMap { $0 }.contains { $0.decimals == nil },
            blockHeight: event.blockHeight, blockHash: event.blockHash
        )
    }

    private static func looksLikeProtocol(_ line: String) -> Bool {
        let lower = line.lowercased()
        let markers = [
            "dex", "four.meme", "openfour", "flap", "rh.fun", "ascii env", "seaport", "pump", "jupiter", "orca",
            "layerzero", "wormhole", "relay", "across", "cctp", "portal", "inbox", "uniswap", "pancake",
            "alkanes", "ordinals", "ord dropz", "qbrc-20", "brc-20", "crc-20", "shord", "satflow", "taproot", "btc psbt"
        ]
        return markers.contains { lower.contains($0) }
    }

    private static func knownQuoteSymbol(_ address: String, chainId: Int?) -> String? {
        let lower = address.lowercased()
        let map: [String: String] = [
            "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c": "WBNB",
            "0x55d398326f99059ff775485246999027b3197955": "USDT",
            "0x8ac76a51cc950d9822d68b83fe1ad97b32cd580d": "USDC",
            "0x8d0d000ee44948fc98c9b98a4fa4921476f08b0d": "USD1",
            "0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2": "WETH",
            "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48": "USDC",
            "0xdac17f958d2ee523a2206206994597c13d831ec7": "USDT",
            "0x6b175474e89094c44da98b954eedeac495271d0f": "DAI",
            "0x4200000000000000000000000000000000000006": "WETH",
            "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913": "USDC",
            "0x82af49447d8a07e3bd95bd0d56f35241523fbab1": "WETH",
            "0xaf88d065e77c8cc2239327c5edb3a432268e5831": "USDC",
            "0xfd086bc7cd5c481dcc9c85ebe478a1c0b69fcbb9": "USDT",
            "0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7": "WAVAX",
            "0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e": "USDC",
            "0x9702230a8ea53601f5cd2dc00fdbc13d4df4a8c7": "USDT",
            "0x0bd7d308f8e1639fab988df18a8011f41eacad73": "WETH",
            "0x5fc5360d0400a0fd4f2af552add042d716f1d168": "USDG",
            "0xba876237b0f021a6c6d852d6c26e107997cc5e81": "WHYPE",
            "0x5555555555555555555555555555555555555555": "WHYPE",
            "0xb88339cb7199b77e23db6e890353e22632ba630f": "USDC",
            "0xe538905cf8410324e03a5a23c1c177a474d59b2b": "WOKB"
        ]
        return map[lower]
    }
}
