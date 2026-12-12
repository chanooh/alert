import Foundation

public enum TradeChain: String, Codable, CaseIterable, Identifiable, Sendable {
    case bsc
    case base
    case ethereum
    case arbitrum
    case xlayer
    case hyperevm
    case solana
    case robinhood
    case arc
    case elysium
    case avalanche
    case zero
    case custom

    public var id: String { rawValue }
    public static let solanaTradeId = -101

    public static func normalizedIdentifier(_ value: String, chainId: Int) -> String {
        chainId == solanaTradeId ? value : value.lowercased()
    }

    public var displayName: String {
        switch self {
        case .bsc: return "BSC"
        case .base: return "Base"
        case .ethereum: return "Ethereum"
        case .arbitrum: return "Arbitrum"
        case .xlayer: return "X Layer"
        case .hyperevm: return "HyperEVM"
        case .solana: return "Solana"
        case .robinhood: return "Robinhood"
        case .arc: return "Arc"
        case .elysium: return "Elysium"
        case .avalanche: return "Avalanche"
        case .zero: return "Zero EVM"
        case .custom: return "自定义 EVM"
        }
    }

    public var nativeSymbol: String {
        switch self {
        case .bsc: return "BNB"
        case .base, .ethereum, .arbitrum: return "ETH"
        case .xlayer: return "OKB"
        case .hyperevm: return "HYPE"
        case .solana: return "SOL"
        case .robinhood: return "ETH"
        case .arc: return "USDC"
        case .elysium: return "HYPE"
        case .avalanche: return "AVAX"
        case .zero: return "ZRO"
        case .custom: return "原生币"
        }
    }

    public var isEvm: Bool {
        self != .solana
    }

    public var defaultQuickAmounts: [String] {
        switch self {
        case .bsc: return ["0.05", "0.1", "0.2", "0.5"]
        case .base, .ethereum, .arbitrum: return ["0.01", "0.03", "0.05", "0.1"]
        case .xlayer: return ["0.2", "0.5", "1", "2"]
        case .hyperevm: return ["0.5", "1", "2", "5"]
        case .solana: return ["0.2", "0.5", "1", "2"]
        case .robinhood: return ["0.01", "0.03", "0.05", "0.1"]
        case .arc: return ["10", "25", "50", "100"]
        case .elysium: return ["0.5", "1", "2", "5"]
        case .avalanche: return ["0.1", "0.5", "1", "2"]
        case .zero: return ["1", "5", "10", "25"]
        case .custom: return ["0.01", "0.05", "0.1", "0.2"]
        }
    }

    public var explorerTxPrefix: String {
        switch self {
        case .bsc: return "https://bscscan.com/tx/"
        case .base: return "https://basescan.org/tx/"
        case .ethereum: return "https://etherscan.io/tx/"
        case .arbitrum: return "https://arbiscan.io/tx/"
        case .xlayer: return "https://www.oklink.com/xlayer/tx/"
        case .hyperevm: return "https://hyperevmscan.io/tx/"
        case .solana: return "https://solscan.io/tx/"
        case .robinhood: return "https://robinhoodchain.blockscout.com/tx/"
        case .avalanche: return "https://snowscan.xyz/tx/"
        case .arc, .elysium, .zero, .custom: return ""
        }
    }

    public var explorerAddressPrefix: String {
        switch self {
        case .bsc: return "https://bscscan.com/address/"
        case .base: return "https://basescan.org/address/"
        case .ethereum: return "https://etherscan.io/address/"
        case .arbitrum: return "https://arbiscan.io/address/"
        case .xlayer: return "https://www.oklink.com/xlayer/address/"
        case .hyperevm: return "https://hyperevmscan.io/address/"
        case .solana: return "https://solscan.io/account/"
        case .robinhood: return "https://robinhoodchain.blockscout.com/address/"
        case .avalanche: return "https://snowscan.xyz/address/"
        case .arc, .elysium, .zero, .custom: return ""
        }
    }

    public var explorerTokenPrefix: String {
        switch self {
        case .bsc: return "https://bscscan.com/token/"
        case .base: return "https://basescan.org/token/"
        case .ethereum: return "https://etherscan.io/token/"
        case .arbitrum: return "https://arbiscan.io/token/"
        case .xlayer: return "https://www.oklink.com/xlayer/token/"
        case .hyperevm: return "https://hyperevmscan.io/token/"
        case .solana: return "https://solscan.io/token/"
        case .robinhood: return "https://robinhoodchain.blockscout.com/token/"
        case .avalanche: return "https://snowscan.xyz/token/"
        case .arc, .elysium, .zero, .custom: return ""
        }
    }

    public var dexScreenerSlug: String? {
        switch self {
        case .bsc: return "bsc"
        case .base: return "base"
        case .ethereum: return "ethereum"
        case .arbitrum: return "arbitrum"
        case .avalanche: return "avalanche"
        case .solana: return "solana"
        case .xlayer: return "xlayer"
        case .hyperevm: return "hyperevm"
        default: return nil
        }
    }

    public var chainId: Int? {
        switch self {
        case .bsc: return 56
        case .base: return 8453
        case .ethereum: return 1
        case .arbitrum: return 42161
        case .xlayer: return 196
        case .hyperevm: return 999
        case .robinhood: return 4663
        case .arc: return 5042
        case .elysium: return 99901
        case .avalanche: return 43114
        case .zero: return 33002
        case .solana: return Self.solanaTradeId
        case .custom: return nil
        }
    }

    public static func from(chainId: Int) -> TradeChain? {
        switch chainId {
        case solanaTradeId: return .solana
        case 56: return .bsc
        case 8453: return .base
        case 1: return .ethereum
        case 42161: return .arbitrum
        case 196: return .xlayer
        case 999: return .hyperevm
        case 4663: return .robinhood
        case 5042: return .arc
        case 99901: return .elysium
        case 43114: return .avalanche
        case 33002: return .zero
        default: return nil
        }
    }

    public static func infer(from text: String) -> TradeChain? {
        let lower = text.lowercased()
        if lower.contains("bscscan.com") || lower.hasPrefix("bsc ") || lower.contains("\nbsc ") || lower.contains("bsc ·") {
            return .bsc
        }
        if lower.contains("basescan.org") || lower.hasPrefix("base ") || lower.contains("base ·") {
            return .base
        }
        if lower.contains("arbiscan.io") || lower.contains("arbitrum ·") || lower.hasPrefix("arbitrum ") {
            return .arbitrum
        }
        if lower.contains("etherscan.io") || lower.contains("ethereum ·") || lower.hasPrefix("ethereum ") {
            return .ethereum
        }
        if lower.contains("oklink.com/xlayer") || lower.contains("xlayer ·") || lower.contains("x layer") {
            return .xlayer
        }
        if lower.contains("hyperevm") {
            return .hyperevm
        }
        if lower.contains("solscan.io") || lower.contains("explorer.solana.com") || lower.contains("pump.fun/coin/") ||
            lower.contains("solana ·") || lower.hasPrefix("solana ") {
            return .solana
        }
        return nil
    }
}

public enum TradeRouteMode: String, Codable, CaseIterable, Identifiable, Sendable {
    case innerCurve
    case outerDex

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .innerCurve: return "内盘跟买"
        case .outerDex: return "外盘 DEX"
        }
    }
}

public enum OuterDexProvider: String, Codable, CaseIterable, Identifiable, Sendable {
    case autoBest
    case nativeDex
    case kyberSwap
    case okx

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .autoBest: return "自动比价"
        case .nativeDex: return "仅原生 DEX（V2/V3）"
        case .kyberSwap: return "KyberSwap"
        case .okx: return "OKX 聚合"
        }
    }

    public var shortLabel: String {
        switch self {
        case .autoBest: return "自动比价"
        case .nativeDex: return "原生 DEX"
        case .kyberSwap: return "KyberSwap"
        case .okx: return "OKX"
        }
    }

    public var feeBadge: String {
        switch self {
        case .autoBest: return "原生优先"
        case .nativeDex: return "0 聚合费"
        case .kyberSwap: return "聚合"
        case .okx: return "兜底聚合"
        }
    }

}

public enum ApprovalMode: String, Codable, CaseIterable, Identifiable, Sendable {
    case exact
    case unlimited

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .exact: return "精确授权（按本次金额）"
        case .unlimited: return "无限授权（MaxUint256）"
        }
    }

    public var shortLabel: String {
        switch self {
        case .exact: return "精确授权"
        case .unlimited: return "无限授权"
        }
    }
}

public struct OuterQuoteCandidate: Identifiable, Equatable, Sendable {
    public let id: String
    public let provider: OuterDexProvider
    public let venueLabel: String
    public let outputDisplay: String
    public let feeTag: String
    public let statusText: String
    public let isAvailable: Bool
    public let isRecommended: Bool

    public init(
        id: String,
        provider: OuterDexProvider,
        venueLabel: String,
        outputDisplay: String,
        feeTag: String,
        statusText: String,
        isAvailable: Bool,
        isRecommended: Bool = false
    ) {
        self.id = id
        self.provider = provider
        self.venueLabel = venueLabel
        self.outputDisplay = outputDisplay
        self.feeTag = feeTag
        self.statusText = statusText
        self.isAvailable = isAvailable
        self.isRecommended = isRecommended
    }
}

public struct OuterQuotePreview: Sendable {
    public let display: String
    public let candidates: [OuterQuoteCandidate]

    public init(_ display: String, candidates: [OuterQuoteCandidate] = []) {
        self.display = display
        self.candidates = candidates
    }
}

public struct NativeDexCatalogEntry: Identifiable, Equatable, Sendable {
    public let chainId: Int
    public let chainName: String
    public let venues: String
    public let bridgeTokens: String

    public var id: Int { chainId }

    public init(chainId: Int, chainName: String, venues: String, bridgeTokens: String) {
        self.chainId = chainId
        self.chainName = chainName
        self.venues = venues
        self.bridgeTokens = bridgeTokens
    }

    public static let defaults: [NativeDexCatalogEntry] = [
        NativeDexCatalogEntry(chainId: 56, chainName: "BSC", venues: "PancakeSwap V2 / V3", bridgeTokens: "WBNB · USDT"),
        NativeDexCatalogEntry(chainId: 8453, chainName: "Base", venues: "Uniswap V2 / V3 · Aerodrome V2", bridgeTokens: "WETH · USDC"),
        NativeDexCatalogEntry(chainId: 1, chainName: "Ethereum", venues: "Uniswap V2 / V3", bridgeTokens: "WETH · USDC"),
        NativeDexCatalogEntry(chainId: 42161, chainName: "Arbitrum", venues: "Uniswap V2 / V3", bridgeTokens: "WETH · USDC")
    ]

    public static func venueSummary(for chainId: Int?) -> String {
        guard let chainId, let hit = defaults.first(where: { $0.chainId == chainId }) else {
            return "此链暂无原生 V2/V3 配置"
        }
        return hit.venues
    }
}

public struct WatchedTokenItem: Codable, Equatable, Identifiable, Sendable {
    public let chainId: Int
    public let token: String
    public var note: String
    public let addedAt: Int64

    public var id: String { "\(chainId):\(TradeChain.normalizedIdentifier(token, chainId: chainId))" }

    public init(chainId: Int, token: String, note: String = "", addedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        self.chainId = chainId
        self.token = TradeChain.normalizedIdentifier(token, chainId: chainId)
        self.note = note
        self.addedAt = addedAt
    }
}

public enum TradeManualInput {
    public static func validToken(_ value: String, chainId: Int) -> Bool {
        if chainId == TradeChain.solanaTradeId { return isBase58(value, bytes: 32) }
        return value.range(of: "^0x[0-9a-fA-F]{40}$", options: .regularExpression) != nil
    }

    public static func validHash(_ value: String, chainId: Int) -> Bool {
        if chainId == TradeChain.solanaTradeId { return isBase58(value, bytes: 64) }
        return value.range(of: "^0x[0-9a-fA-F]{64}$", options: .regularExpression) != nil
    }

    public static func isBase58(_ value: String, bytes: Int) -> Bool {
        guard value.count >= bytes, value.count <= (bytes * 138 / 100 + 1) else { return false }
        let alphabet = Array("123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz".utf8)
        var decoded: [Int] = []
        let leadingZeros = value.utf8.prefix(while: { $0 == 49 }).count
        for char in value.utf8.dropFirst(leadingZeros) {
            guard var digit = alphabet.firstIndex(of: char) else { return false }
            for i in decoded.indices {
                digit += decoded[i] * 58
                decoded[i] = digit & 255
                digit >>= 8
            }
            while digit > 0 {
                decoded.append(digit & 255)
                digit >>= 8
            }
        }
        return leadingZeros + decoded.count == bytes
    }

    public static func context(chainId: Int, route: TradeRouteMode, token rawToken: String, txHash rawHash: String) -> AlertTradeContext? {
        let token = rawToken.trimmingCharacters(in: .whitespacesAndNewlines)
        let hash = rawHash.trimmingCharacters(in: .whitespacesAndNewlines)
        let validToken = Self.validToken(token, chainId: chainId)
        let solana = chainId == TradeChain.solanaTradeId
        let validHash = Self.validHash(hash, chainId: chainId)
        guard (chainId > 0 || solana), token.isEmpty || validToken else { return nil }
        if route == .innerCurve { guard validHash else { return nil } }
        else { guard validToken else { return nil } }
        return AlertTradeContext(chainId: chainId, txHash: validHash ? hash : "", wallet: "", token: token, target: "", kind: "manual")
    }
}

public enum TradeSide: String, Codable, CaseIterable, Identifiable, Sendable {
    case buy
    case sell

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .buy: return "买入"
        case .sell: return "卖出"
        }
    }
}

public enum SlippagePreset: String, Codable, CaseIterable, Identifiable, Sendable {
    case fastZero
    case pct10
    case pct20
    case pct35

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .fastZero: return "极速 (minOut=0)"
        case .pct10: return "滑点 10%"
        case .pct20: return "滑点 20%"
        case .pct35: return "滑点 35%"
        }
    }

    public var shortLabel: String {
        switch self {
        case .fastZero: return "minOut=0"
        case .pct10: return "10%"
        case .pct20: return "20%"
        case .pct35: return "35%"
        }
    }
}

public enum GasPreset: String, Codable, CaseIterable, Identifiable, Sendable {
    case standard
    case fast
    case turbo

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .standard: return "标准 1.0x"
        case .fast: return "快速 1.3x"
        case .turbo: return "抢跑 1.8x"
        }
    }
}

public enum TradeAmountInput {
    public static func isPositiveDecimal(_ text: String) -> Bool {
        text.range(of: "^[0-9]+(\\.[0-9]+)?$", options: .regularExpression) != nil &&
        text.contains(where: { "123456789".contains($0) })
    }
}

public struct ChainTradeProfile: Codable, Equatable, Sendable {
    public var rpcUrl: String
    public var quickAmounts: [String]
    public var assetQuickAmounts: [String: [String]]?

    public init(rpcUrl: String = "", quickAmounts: [String], assetQuickAmounts: [String: [String]]? = nil) {
        self.rpcUrl = rpcUrl
        self.quickAmounts = quickAmounts
        self.assetQuickAmounts = assetQuickAmounts
    }

    public func amounts(for token: String) -> [String] {
        let key = token.hasPrefix("0x") ? token.lowercased() : token
        guard !key.isEmpty, let amounts = assetQuickAmounts?[key], !amounts.isEmpty else { return quickAmounts }
        return amounts
    }
}

public struct CustomChainProfile: Codable, Equatable, Identifiable, Sendable {
    public let chainId: Int
    public var name: String
    public var nativeSymbol: String
    public var nativeDecimals: Int?
    public var rpcUrl: String
    public var quickAmounts: [String]
    public var assetQuickAmounts: [String: [String]]?

    public var id: Int { chainId }

    public init(chainId: Int, name: String, nativeSymbol: String, rpcUrl: String, quickAmounts: [String], assetQuickAmounts: [String: [String]]? = nil, nativeDecimals: Int? = nil) {
        self.chainId = chainId
        self.name = name
        self.nativeSymbol = nativeSymbol
        self.nativeDecimals = nativeDecimals
        self.rpcUrl = rpcUrl
        self.quickAmounts = quickAmounts
        self.assetQuickAmounts = assetQuickAmounts
    }

    public func amounts(for token: String) -> [String] {
        let key = token.lowercased()
        guard !key.isEmpty, let amounts = assetQuickAmounts?[key], !amounts.isEmpty else { return quickAmounts }
        return amounts
    }
}

public enum WalletSourceMode: String, Codable, CaseIterable, Identifiable, Sendable {
    case walletVault
    case manualKey

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .walletVault: return "WalletVault 目录"
        case .manualKey: return "独立热钱包（后续）"
        }
    }
}

public struct TradeSettings: Codable, Equatable, Sendable {
    public var enabled: Bool = true
    public var walletSource: WalletSourceMode = .walletVault
    public var walletVaultDirectory: String = ""
    public var oneClickInstantSend: Bool = false
    public var autoPrefetchOnAlert: Bool = true
    public var defaultSlippage: SlippagePreset = .fastZero
    public var defaultGas: GasPreset = .fast
    public var chainProfiles: [String: ChainTradeProfile] = [:]
    public var customChains: [CustomChainProfile]?
    public var outerCredentialsFile: String?
    public var outerProxyURL: String?
    public var defaultOuterProvider: OuterDexProvider?
    public var approvalMode: ApprovalMode?
    public var preApproveAfterBuy: Bool?
    public var nativeDexToleranceBps: Int?
    public var kyberSwapEnabled: Bool?
    public var watchedHoldings: [WatchedTokenItem]?

    public var resolvedOuterProvider: OuterDexProvider { defaultOuterProvider ?? .autoBest }
    public var resolvedApprovalMode: ApprovalMode { approvalMode ?? .exact }
    public var resolvedPreApproveAfterBuy: Bool { preApproveAfterBuy ?? false }
    public var resolvedNativeDexToleranceBps: Int { nativeDexToleranceBps ?? 30 }
    public var resolvedKyberSwapEnabled: Bool { kyberSwapEnabled ?? true }

    public mutating func upsertWatchedHolding(chainId: Int, token: String, note: String = "") {
        let normalized = TradeChain.normalizedIdentifier(token.trimmingCharacters(in: .whitespacesAndNewlines), chainId: chainId)
        guard TradeManualInput.validToken(normalized, chainId: chainId) else { return }
        var list = watchedHoldings ?? []
        list.removeAll { $0.chainId == chainId && TradeChain.normalizedIdentifier($0.token, chainId: chainId) == normalized }
        list.insert(WatchedTokenItem(chainId: chainId, token: normalized, note: note.trimmingCharacters(in: .whitespacesAndNewlines)), at: 0)
        watchedHoldings = list
    }

    public mutating func removeWatchedHolding(chainId: Int, token: String) {
        let normalized = TradeChain.normalizedIdentifier(token, chainId: chainId)
        watchedHoldings?.removeAll { $0.chainId == chainId && TradeChain.normalizedIdentifier($0.token, chainId: chainId) == normalized }
        if watchedHoldings?.isEmpty == true { watchedHoldings = nil }
    }

    public init(
        enabled: Bool = true,
        walletSource: WalletSourceMode = .walletVault,
        walletVaultDirectory: String = "",
        oneClickInstantSend: Bool = false,
        autoPrefetchOnAlert: Bool = true,
        defaultSlippage: SlippagePreset = .fastZero,
        defaultGas: GasPreset = .fast,
        chainProfiles: [String: ChainTradeProfile] = [:],
        customChains: [CustomChainProfile]? = nil
    ) {
        self.enabled = enabled
        self.walletSource = walletSource
        self.walletVaultDirectory = walletVaultDirectory
        self.oneClickInstantSend = oneClickInstantSend
        self.autoPrefetchOnAlert = autoPrefetchOnAlert
        self.defaultSlippage = defaultSlippage
        self.defaultGas = defaultGas
        self.chainProfiles = chainProfiles
        self.customChains = customChains
    }

    public func profile(for chain: TradeChain) -> ChainTradeProfile {
        if let existing = chainProfiles[chain.rawValue] {
            let amounts = existing.quickAmounts.filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
            return ChainTradeProfile(
                rpcUrl: existing.rpcUrl,
                quickAmounts: amounts.isEmpty ? chain.defaultQuickAmounts : amounts,
                assetQuickAmounts: existing.assetQuickAmounts
            )
        }
        return ChainTradeProfile(rpcUrl: "", quickAmounts: chain.defaultQuickAmounts)
    }

    public mutating func setProfile(_ profile: ChainTradeProfile, for chain: TradeChain) {
        chainProfiles[chain.rawValue] = profile
    }

    public func customChain(id: Int) -> CustomChainProfile? {
        customChains?.first { $0.chainId == id }
    }

    public func chainDisplayName(chainId: Int) -> String {
        if let known = TradeChain.from(chainId: chainId) { return known.displayName }
        if let custom = customChain(id: chainId) { return custom.name }
        return "链 \(chainId)"
    }

    public func chainNativeSymbol(chainId: Int) -> String {
        if let known = TradeChain.from(chainId: chainId) { return known.nativeSymbol }
        if let custom = customChain(id: chainId) { return custom.nativeSymbol }
        return "原生币"
    }
}

public struct PaymentAssetQuickAmountItem: Identifiable, Equatable, Sendable {
    public let chainId: Int
    public let chainName: String
    public let tokenAddress: String
    public let amounts: [String]

    public var id: String { "\(chainId):\(TradeChain.normalizedIdentifier(tokenAddress, chainId: chainId))" }

    public init(chainId: Int, chainName: String, tokenAddress: String, amounts: [String]) {
        self.chainId = chainId
        self.chainName = chainName
        self.tokenAddress = tokenAddress
        self.amounts = amounts
    }
}

public extension TradeSettings {
    var savedPaymentAssetAmounts: [PaymentAssetQuickAmountItem] {
        var rows: [PaymentAssetQuickAmountItem] = []
        for chain in TradeChain.allCases {
            guard let id = chain.chainId,
                  let map = chainProfiles[chain.rawValue]?.assetQuickAmounts else { continue }
            for (addr, amts) in map where !amts.isEmpty {
                rows.append(PaymentAssetQuickAmountItem(chainId: id, chainName: chain.displayName, tokenAddress: addr, amounts: amts))
            }
        }
        for custom in customChains ?? [] {
            guard let map = custom.assetQuickAmounts else { continue }
            for (addr, amts) in map where !amts.isEmpty {
                rows.append(PaymentAssetQuickAmountItem(chainId: custom.chainId, chainName: custom.name, tokenAddress: addr, amounts: amts))
            }
        }
        return rows.sorted { ($0.chainId, $0.tokenAddress) < ($1.chainId, $1.tokenAddress) }
    }

    mutating func removePaymentAssetAmounts(chainId: Int, tokenAddress: String) {
        let key = TradeChain.normalizedIdentifier(tokenAddress, chainId: chainId)
        if let chain = TradeChain.from(chainId: chainId) {
            var profile = profile(for: chain)
            profile.assetQuickAmounts?.removeValue(forKey: key)
            if profile.assetQuickAmounts?.isEmpty == true { profile.assetQuickAmounts = nil }
            setProfile(profile, for: chain)
        } else if let idx = customChains?.firstIndex(where: { $0.chainId == chainId }) {
            customChains?[idx].assetQuickAmounts?.removeValue(forKey: key)
            if customChains?[idx].assetQuickAmounts?.isEmpty == true {
                customChains?[idx].assetQuickAmounts = nil
            }
        }
    }
}

public enum OkxCredentialsStatus: Equatable, Sendable {
    case ready(path: String)
    case missing(detail: String)

    public var isReady: Bool {
        if case .ready = self { return true }
        return false
    }

    public var label: String {
        switch self {
        case .ready: return "OKX 凭据文件就绪"
        case .missing(let detail): return detail
        }
    }

    public static func inspect(file: String?) -> OkxCredentialsStatus {
        let trimmed = (file ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let target = trimmed.isEmpty ? "~/projects/tttbot/.env" : trimmed
        let expanded = (target as NSString).expandingTildeInPath
        guard FileManager.default.isReadableFile(atPath: expanded),
              let content = try? String(contentsOfFile: expanded, encoding: .utf8) else {
            return .missing(detail: "未找到或无法读取凭据文件：\(target)")
        }
        let needed = ["OKX_API_KEY", "OKX_SECRET_KEY", "OKX_PASSPHRASE"]
        var found = Set<String>()
        for line in content.split(whereSeparator: \.isNewline) {
            let s = line.trimmingCharacters(in: .whitespaces)
            let cleaned = s.hasPrefix("export ") ? String(s.dropFirst(7)).trimmingCharacters(in: .whitespaces) : s
            if let eq = cleaned.firstIndex(of: "=") {
                let key = String(cleaned[..<eq]).trimmingCharacters(in: .whitespaces)
                let val = String(cleaned[cleaned.index(after: eq)...]).trimmingCharacters(in: .whitespacesAndNewlines)
                if needed.contains(key) && !val.trimmingCharacters(in: CharacterSet(charactersIn: "\"'")).isEmpty {
                    found.insert(key)
                }
            }
        }
        if found.count == needed.count { return .ready(path: expanded) }
        let lacking = needed.filter { !found.contains($0) }.joined(separator: ", ")
        return .missing(detail: "缺少字段：\(lacking)")
    }
}

public struct QuickPasteParseResult: Equatable, Sendable {
    public let chain: TradeChain?
    public let token: String?
    public let txHash: String?
    public let suggestedRoute: TradeRouteMode

    public init(chain: TradeChain?, token: String?, txHash: String?, suggestedRoute: TradeRouteMode) {
        self.chain = chain
        self.token = token
        self.txHash = txHash
        self.suggestedRoute = suggestedRoute
    }
}

public enum TradeQuickPasteParser {
    public static func parse(_ raw: String) -> QuickPasteParseResult {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        var chain = TradeChain.infer(from: trimmed)
        if chain == nil, TradeManualInput.isBase58(trimmed, bytes: 32) || TradeManualInput.isBase58(trimmed, bytes: 64) { chain = .solana }
        let candidates = chain == .solana ? AlertTextParser.solanaTradeInputCandidates(from: trimmed) : AlertTextParser.tradeInputCandidates(from: trimmed)
        let txHash = candidates.preferredTransaction ?? (chain == .solana ? nil : candidates.transactionHashes.first)
        let token = candidates.preferredToken ?? (chain == .solana ? nil : candidates.tokenAddresses.first)
        let route: TradeRouteMode = (txHash != nil) ? .innerCurve : .outerDex
        return QuickPasteParseResult(chain: chain, token: token, txHash: txHash, suggestedRoute: route)
    }
}

public enum VaultDirectoryStatus: Equatable, Sendable {
    case notConfigured
    case ready(vaultFile: String)
    case missingFiles(detail: String)

    public var label: String {
        switch self {
        case .notConfigured: return "未配置 WalletVault 路径"
        case .ready: return "WalletVault 文件就绪（AES-256-GCM）"
        case .missingFiles(let detail): return detail
        }
    }

    public var isReady: Bool {
        if case .ready = self { return true }
        return false
    }

    public static func inspect(directory: String) -> VaultDirectoryStatus {
        let trimmed = directory.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return .notConfigured }
        let expanded = (trimmed as NSString).expandingTildeInPath
        let dirUrl = URL(fileURLWithPath: expanded, isDirectory: true)
        let keyUrl = dirUrl.appendingPathComponent(".unlock.key")
        let vaultUrl = dirUrl.appendingPathComponent("wallets.enc.json")
        let fm = FileManager.default
        let hasKey = fm.fileExists(atPath: keyUrl.path)
        let hasVault = fm.fileExists(atPath: vaultUrl.path)
        if hasKey && hasVault {
            return .ready(vaultFile: vaultUrl.path)
        }
        if !hasKey && !hasVault {
            return .missingFiles(detail: "未找到 .unlock.key 与 wallets.enc.json（请指向 WalletVault/private）")
        }
        return .missingFiles(detail: hasKey ? "缺少 wallets.enc.json" : "缺少 .unlock.key")
    }
}

public enum TradeSimulationState: Equatable, Sendable {
    case idle
    case analyzing
    case ready(note: String)
    case warning(note: String)
    case stub(note: String)
}

public struct TradeParamDiff: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let original: String
    public let replaced: String

    public init(id: String = UUID().uuidString, name: String, original: String, replaced: String) {
        self.id = id
        self.name = name
        self.original = original
        self.replaced = replaced
    }
}

public struct TradeAnalysisSnapshot: Equatable, Sendable {
    public let alertId: String
    public let analysisId: String
    public let chain: TradeChain
    public let route: TradeRouteMode
    public let sourceTxHash: String
    public let tokenAddress: String
    public let paymentSymbol: String
    public let paymentToken: String
    public let targetContract: String
    public let methodLabel: String
    public let selector: String
    public let originalSpendDisplay: String
    public let walletBalanceDisplay: String
    public let walletAddressDisplay: String
    public let simulationState: TradeSimulationState
    public let paramDiffs: [TradeParamDiff]
    public let calldataPreview: String
    public let canExecute: Bool
    public let canSell: Bool

    public init(
        alertId: String,
        analysisId: String = "",
        chain: TradeChain,
        route: TradeRouteMode,
        sourceTxHash: String = "",
        tokenAddress: String = "",
        paymentSymbol: String = "",
        paymentToken: String = "",
        targetContract: String = "",
        methodLabel: String = "",
        selector: String = "",
        originalSpendDisplay: String = "—",
        walletBalanceDisplay: String = "—",
        walletAddressDisplay: String = "未连接钱包",
        simulationState: TradeSimulationState = .idle,
        paramDiffs: [TradeParamDiff] = [],
        calldataPreview: String = "",
        canExecute: Bool = true,
        canSell: Bool = false
    ) {
        self.alertId = alertId
        self.analysisId = analysisId
        self.chain = chain
        self.route = route
        self.sourceTxHash = sourceTxHash
        self.tokenAddress = tokenAddress
        self.paymentSymbol = paymentSymbol
        self.paymentToken = paymentToken
        self.targetContract = targetContract
        self.methodLabel = methodLabel
        self.selector = selector
        self.originalSpendDisplay = originalSpendDisplay
        self.walletBalanceDisplay = walletBalanceDisplay
        self.walletAddressDisplay = walletAddressDisplay
        self.simulationState = simulationState
        self.paramDiffs = paramDiffs
        self.calldataPreview = calldataPreview
        self.canExecute = canExecute
        self.canSell = canSell
    }
}

public struct TradeExecutionRequest: Equatable, Sendable {
    public let alertId: String
    public let analysisId: String
    public let chain: TradeChain
    public let route: TradeRouteMode
    public let side: TradeSide
    public let amountOrPercent: String
    public let slippage: SlippagePreset
    public let gas: GasPreset
    public let sourceTxHash: String
    public let tokenAddress: String
    public let chainId: Int?

    public init(
        alertId: String,
        chain: TradeChain,
        route: TradeRouteMode,
        side: TradeSide,
        amountOrPercent: String,
        slippage: SlippagePreset,
        gas: GasPreset,
        sourceTxHash: String,
        tokenAddress: String,
        chainId: Int? = nil,
        analysisId: String = ""
    ) {
        self.alertId = alertId
        self.analysisId = analysisId
        self.chain = chain
        self.route = route
        self.side = side
        self.amountOrPercent = amountOrPercent
        self.slippage = slippage
        self.gas = gas
        self.sourceTxHash = sourceTxHash
        self.tokenAddress = tokenAddress
        self.chainId = chainId
    }
}

public enum TradeExecutionStatus: Equatable, Sendable {
    case idle
    case submitting
    case simulatedOnly(summary: String)
    case submitted(txHash: String, explorerUrl: String)
    case confirmed(txHash: String, explorerUrl: String)
    case confirmedWithNotice(txHash: String, explorerUrl: String, notice: String)
    case failed(reason: String)
}

public struct TradeHistoryRecord: Equatable, Sendable {
    public let txHash: String
    public let kind: String
    public let amount: String
    public let status: TradeExecutionStatus

    public init(txHash: String, kind: String, amount: String, status: TradeExecutionStatus) {
        self.txHash = txHash
        self.kind = kind
        self.amount = amount
        self.status = status
    }
}

public struct PortfolioHolding: Identifiable, Equatable, Sendable {
    public let chainId: Int
    public let token: String
    public let symbol: String
    public let balance: String?
    public let balanceRaw: String?
    public let decimals: Int?
    public let balanceError: String?
    public let buyCount: Int
    public let sellCount: Int
    public let pendingCount: Int
    public let lastActivityAt: String
    public let lastEntry: String
    public let lastRoute: String
    public let lastSourceTxHash: String
    public let inventorySource: String
    public let inventoryStale: Bool
    public let risky: Bool
    public let sellableRaw: String?
    public let sellableBalance: String?
    public let valueUsdCents: String?
    public let priceSource: String
    public let priceStale: Bool

    public var id: String { "\(chainId):\(TradeChain.normalizedIdentifier(token, chainId: chainId))" }

    public var hasPositiveBalance: Bool {
        guard let raw = balanceRaw ?? balance, !raw.isEmpty else { return false }
        return raw.contains(where: { "123456789".contains($0) })
    }

    public var meetsWalletValueFloor: Bool { hasPositiveBalance && (valueUsdCents?.count ?? 0) >= 2 }

    public var estimatedUSDDisplay: String? {
        guard let cents = valueUsdCents else { return nil }
        if cents.count == 1 { return "$0.0" + cents }
        return "$" + (cents.count == 2 ? "0" : String(cents.dropLast(2))) + "." + cents.suffix(2)
    }

    public var canSellFromWallet: Bool {
        guard let sellableRaw else { return hasPositiveBalance || balanceError != nil }
        return sellableRaw.contains(where: { "123456789".contains($0) })
    }

    public init(
        chainId: Int,
        token: String,
        symbol: String = "",
        balance: String? = nil,
        balanceRaw: String? = nil,
        decimals: Int? = nil,
        balanceError: String? = nil,
        buyCount: Int = 0,
        sellCount: Int = 0,
        pendingCount: Int = 0,
        lastActivityAt: String = "",
        lastEntry: String = "",
        lastRoute: String = "",
        lastSourceTxHash: String = "",
        inventorySource: String = "",
        inventoryStale: Bool = false,
        risky: Bool = false,
        sellableRaw: String? = nil,
        sellableBalance: String? = nil,
        valueUsdCents: String? = nil,
        priceSource: String = "",
        priceStale: Bool = false
    ) {
        self.chainId = chainId
        self.token = token
        self.symbol = symbol
        self.balance = balance
        self.balanceRaw = balanceRaw
        self.decimals = decimals
        self.balanceError = balanceError
        self.buyCount = buyCount
        self.sellCount = sellCount
        self.pendingCount = pendingCount
        self.lastActivityAt = lastActivityAt
        self.lastEntry = lastEntry
        self.lastRoute = lastRoute
        self.lastSourceTxHash = lastSourceTxHash
        self.inventorySource = inventorySource
        self.inventoryStale = inventoryStale
        self.risky = risky
        self.sellableRaw = sellableRaw
        self.sellableBalance = sellableBalance
        self.valueUsdCents = valueUsdCents.flatMap { text in
            guard !text.isEmpty, text.utf8.allSatisfy({ (48...57).contains($0) }),
                  text.count == 1 || text.first != "0" else { return nil }
            return text
        }
        self.priceSource = priceSource
        self.priceStale = priceStale
    }
}

public struct PortfolioOrder: Identifiable, Equatable, Sendable {
    public let chainId: Int
    public let nonce: Int
    public let txHash: String
    public let status: String
    public let kind: String
    public let token: String
    public let amount: String
    public let entry: String
    public let createdAt: String
    public let sourceTxHash: String
    public let route: String
    public let replacesTxHash: String
    public let replacedBy: String
    public let explorerUrl: String
    public let assetReceivedStatus: String?

    public var id: String { "\(chainId):\(TradeChain.normalizedIdentifier(txHash, chainId: chainId))" }
    public var isUnresolved: Bool { ["signed", "pending", "broadcast_unknown"].contains(status) }
    public var canSpeedUpOrCancel: Bool { chainId != TradeChain.solanaTradeId && isUnresolved && kind != "cancel" }

    public var kindLabel: String {
        switch kind {
        case "buy": return "买入"
        case "sell": return "卖出"
        case "approval": return "授权"
        case "cancel": return "取消"
        default: return kind
        }
    }

    public var statusLabel: String {
        switch status {
        case "confirmed": return "已确认"
        case "reverted": return "已回滚"
        case "pending": return "链上待确认"
        case "signed": return "已签名未确认"
        case "broadcast_unknown": return "广播状态未知"
        case "abandoned": return "已手动解除"
        case "replaced": return "已被替换"
        case "expired": return "区块哈希过期"
        default: return status
        }
    }

    public init(
        chainId: Int,
        nonce: Int,
        txHash: String,
        status: String,
        kind: String,
        token: String,
        amount: String,
        entry: String = "",
        createdAt: String = "",
        sourceTxHash: String = "",
        route: String = "",
        replacesTxHash: String = "",
        replacedBy: String = "",
        explorerUrl: String = "",
        assetReceivedStatus: String? = nil
    ) {
        self.chainId = chainId
        self.nonce = nonce
        self.txHash = txHash
        self.status = status
        self.kind = kind
        self.token = token
        self.amount = amount
        self.entry = entry
        self.createdAt = createdAt
        self.sourceTxHash = sourceTxHash
        self.route = route
        self.replacesTxHash = replacesTxHash
        self.replacedBy = replacedBy
        self.explorerUrl = explorerUrl
        self.assetReceivedStatus = assetReceivedStatus
    }
}

public struct BlockedChainEntry: Identifiable, Equatable, Sendable {
    public let chainId: Int
    public let txHash: String
    public let kind: String

    public var id: String { "\(chainId):\(txHash.lowercased())" }

    public init(chainId: Int, txHash: String, kind: String) {
        self.chainId = chainId
        self.txHash = txHash
        self.kind = kind
    }
}

public struct WalletCoverage: Equatable, Sendable, Identifiable {
    public let chainId: Int
    public let status: String
    public let source: String
    public var id: Int { chainId }
    public var isComplete: Bool { status == "ready" }

    public init(chainId: Int, status: String, source: String) {
        self.chainId = chainId
        self.status = status
        self.source = source
    }
}

public struct TradePortfolioSnapshot: Equatable, Sendable {
    public let account: String
    public let holdings: [PortfolioHolding]
    public let orders: [PortfolioOrder]
    public let blocked: [BlockedChainEntry]
    public let error: String?
    public let walletCoverage: [WalletCoverage]

    public init(
        account: String = "",
        holdings: [PortfolioHolding] = [],
        orders: [PortfolioOrder] = [],
        blocked: [BlockedChainEntry] = [],
        error: String? = nil,
        walletCoverage: [WalletCoverage] = []
    ) {
        self.account = account
        self.holdings = holdings
        self.orders = orders
        self.blocked = blocked
        self.error = error
        self.walletCoverage = walletCoverage
    }
}

public struct TxReplacementResult: Equatable, Sendable {
    public let success: Bool
    public let status: String
    public let txHash: String
    public let explorerUrl: String
    public let message: String

    public init(success: Bool, status: String, txHash: String = "", explorerUrl: String = "", message: String) {
        self.success = success
        self.status = status
        self.txHash = txHash
        self.explorerUrl = explorerUrl
        self.message = message
    }
}
