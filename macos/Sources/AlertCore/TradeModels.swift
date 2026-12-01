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
        case .arc, .elysium, .avalanche, .zero, .custom: return ""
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
        case .solana, .custom: return nil
        }
    }

    public static func from(chainId: Int) -> TradeChain? {
        switch chainId {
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
        if lower.contains("solscan.io") || lower.contains("solana ·") || lower.hasPrefix("solana ") {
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

public enum TradeManualInput {
    public static func context(chainId: Int, route: TradeRouteMode, token rawToken: String, txHash rawHash: String) -> AlertTradeContext? {
        let token = rawToken.trimmingCharacters(in: .whitespacesAndNewlines)
        let hash = rawHash.trimmingCharacters(in: .whitespacesAndNewlines)
        let validToken = token.range(of: "^0x[0-9a-fA-F]{40}$", options: .regularExpression) != nil
        let validHash = hash.range(of: "^0x[0-9a-fA-F]{64}$", options: .regularExpression) != nil
        guard chainId > 0, token.isEmpty || validToken else { return nil }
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
        let key = token.lowercased()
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
