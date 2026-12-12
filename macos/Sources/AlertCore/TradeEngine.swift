import Foundation

public struct UnresolvedInspection: Sendable {
    public let summary: String
    public let canRelease: Bool
    public init(summary: String, canRelease: Bool) { self.summary = summary; self.canRelease = canRelease }
}

public struct MintAnalysisSnapshot: Equatable, Sendable {
    public let analysisId: String
    public let chainId: Int
    public let txHash: String
    public let to: String
    public let selector: String
    public let methodSignature: String
    public let methodArgsSummary: String
    public let tokenSymbol: String
    public let tokenName: String
    public let valueWei: String
    public let valueFormatted: String
    public let nativeSymbol: String
    public let replayable: Bool
    public let mode: String
    public let replacedWalletCount: Int
    public let simOk: Bool
    public let simError: String
    public let estimatedGas: String
    public let myAddress: String
    public let myNativeBalance: String?
    public let reason: String

    public init(
        analysisId: String = "",
        chainId: Int,
        txHash: String,
        to: String = "",
        selector: String = "",
        methodSignature: String = "",
        methodArgsSummary: String = "",
        tokenSymbol: String = "",
        tokenName: String = "",
        valueWei: String = "0",
        valueFormatted: String = "0",
        nativeSymbol: String = "ETH",
        replayable: Bool = false,
        mode: String = "",
        replacedWalletCount: Int = 0,
        simOk: Bool = false,
        simError: String = "",
        estimatedGas: String = "",
        myAddress: String = "",
        myNativeBalance: String? = nil,
        reason: String = ""
    ) {
        self.analysisId = analysisId
        self.chainId = chainId
        self.txHash = txHash
        self.to = to
        self.selector = selector
        self.methodSignature = methodSignature
        self.methodArgsSummary = methodArgsSummary
        self.tokenSymbol = tokenSymbol
        self.tokenName = tokenName
        self.valueWei = valueWei
        self.valueFormatted = valueFormatted
        self.nativeSymbol = nativeSymbol
        self.replayable = replayable
        self.mode = mode
        self.replacedWalletCount = replacedWalletCount
        self.simOk = simOk
        self.simError = simError
        self.estimatedGas = estimatedGas
        self.myAddress = myAddress
        self.myNativeBalance = myNativeBalance
        self.reason = reason
    }
}

public struct MintBurstTxResult: Identifiable, Equatable, Sendable {
    public let index: Int
    public let nonce: Int
    public let txHash: String
    public let status: String
    public let error: String
    public let explorerUrl: String

    public var id: String { "\(index)-\(nonce)-\(txHash)" }

    public init(index: Int, nonce: Int, txHash: String, status: String, error: String = "", explorerUrl: String = "") {
        self.index = index
        self.nonce = nonce
        self.txHash = txHash
        self.status = status
        self.error = error
        self.explorerUrl = explorerUrl
    }
}

public struct MintBurstExecutionResult: Equatable, Sendable {
    public let chainId: Int
    public let to: String
    public let count: Int
    public let valueFormatted: String
    public let nativeSymbol: String
    public let results: [MintBurstTxResult]
    public let error: String?

    public init(
        chainId: Int,
        to: String = "",
        count: Int = 0,
        valueFormatted: String = "0",
        nativeSymbol: String = "",
        results: [MintBurstTxResult] = [],
        error: String? = nil
    ) {
        self.chainId = chainId
        self.to = to
        self.count = count
        self.valueFormatted = valueFormatted
        self.nativeSymbol = nativeSymbol
        self.results = results
        self.error = error
    }
}

public protocol TradeEngine: Sendable {
    func prepare(settings: TradeSettings) async
    func walletBalance(chain: TradeChain, chainId: Int?, paymentToken: String, paymentSymbol: String, settings: TradeSettings) async -> String
    func inspectUnresolved(chainId: Int, hash: String, settings: TradeSettings) async -> UnresolvedInspection
    func releaseUnresolved(chainId: Int, hash: String, settings: TradeSettings) async -> String
    func outerQuote(analysisId: String, side: TradeSide, amount: String, slippage: SlippagePreset, settings: TradeSettings) async -> OuterQuotePreview
    func holdingQuote(chainId: Int, token: String, settings: TradeSettings) async -> String
    func analyze(
        alert: AlertHistoryItem,
        chainOverride: TradeChain?,
        route: TradeRouteMode,
        amountText: String,
        paymentToken: String,
        settings: TradeSettings
    ) async -> TradeAnalysisSnapshot

    func execute(
        _ request: TradeExecutionRequest,
        settings: TradeSettings
    ) async -> TradeExecutionStatus

    func transactionStatus(chainId: Int, txHash: String, settings: TradeSettings) async -> TradeExecutionStatus?
    func transactionHistory(chainId: Int, token: String, settings: TradeSettings) async -> [TradeHistoryRecord]
    func txDigest(chainId: Int, txHash: String, wallet: String, token: String, blockHeight: Int?, blockHash: String?, settings: TradeSettings) async -> AlertTxEnrichment?
    func inspectBtc(txHash: String, wallet: String) async -> BtcTxInspection?
    func analyzeMint(chainId: Int, txHash: String, wallet: String, settings: TradeSettings) async -> MintAnalysisSnapshot
    func executeMint(analysisId: String, chainId: Int, count: Int, gas: GasPreset, settings: TradeSettings) async -> MintBurstExecutionResult
    func portfolio(chainId: Int?, settings: TradeSettings, discoverHoldings: Bool) async -> TradePortfolioSnapshot
    func speedUp(chainId: Int, txHash: String, gasBumpBps: Int, settings: TradeSettings) async -> TxReplacementResult
    func cancelTx(chainId: Int, txHash: String, gasBumpBps: Int, settings: TradeSettings) async -> TxReplacementResult
}

public extension TradeEngine {
    func prepare(settings: TradeSettings) async { }
    func walletBalance(chain: TradeChain, chainId: Int?, paymentToken: String, paymentSymbol: String, settings: TradeSettings) async -> String { "余额不可用" }
    func inspectUnresolved(chainId: Int, hash: String, settings: TradeSettings) async -> UnresolvedInspection { .init(summary: "此引擎不支持查询", canRelease: false) }
    func releaseUnresolved(chainId: Int, hash: String, settings: TradeSettings) async -> String { "此引擎不支持解除" }
    func outerQuote(analysisId: String, side: TradeSide, amount: String, slippage: SlippagePreset, settings: TradeSettings) async -> OuterQuotePreview { OuterQuotePreview("报价不可用") }
    func holdingQuote(chainId: Int, token: String, settings: TradeSettings) async -> String { "估值不可用" }
    func transactionStatus(chainId: Int, txHash: String, settings: TradeSettings) async -> TradeExecutionStatus? { nil }
    func transactionHistory(chainId: Int, token: String, settings: TradeSettings) async -> [TradeHistoryRecord] { [] }
    func txDigest(chainId: Int, txHash: String, wallet: String, token: String, blockHeight: Int?, blockHash: String?, settings: TradeSettings) async -> AlertTxEnrichment? { nil }
    func inspectBtc(txHash: String, wallet: String) async -> BtcTxInspection? { nil }
    func analyzeMint(chainId: Int, txHash: String, wallet: String, settings: TradeSettings) async -> MintAnalysisSnapshot {
        MintAnalysisSnapshot(chainId: chainId, txHash: txHash, reason: "当前引擎不支持 Mint 解析")
    }
    func executeMint(analysisId: String, chainId: Int, count: Int, gas: GasPreset, settings: TradeSettings) async -> MintBurstExecutionResult {
        MintBurstExecutionResult(chainId: chainId, error: "当前引擎不支持 Mint 执行")
    }
    func portfolio(chainId: Int?, settings: TradeSettings) async -> TradePortfolioSnapshot {
        await portfolio(chainId: chainId, settings: settings, discoverHoldings: false)
    }
    func portfolio(chainId: Int?, settings: TradeSettings, discoverHoldings: Bool) async -> TradePortfolioSnapshot { TradePortfolioSnapshot() }
    func speedUp(chainId: Int, txHash: String, gasBumpBps: Int, settings: TradeSettings) async -> TxReplacementResult {
        TxReplacementResult(success: false, status: "unsupported", message: "当前引擎不支持加速")
    }
    func cancelTx(chainId: Int, txHash: String, gasBumpBps: Int, settings: TradeSettings) async -> TxReplacementResult {
        TxReplacementResult(success: false, status: "unsupported", message: "当前引擎不支持取消")
    }
}

/// UI-first skeleton implementation that extracts chain, txHash, and token CA
/// from alert text and previews the parameter replacement layout.
/// Replace with LiveEvmTradeEngine when wiring RPC, ABI cloning, and signing.
public final class StubTradeEngine: TradeEngine {
    public init() {}

    public func analyze(
        alert: AlertHistoryItem,
        chainOverride: TradeChain?,
        route: TradeRouteMode,
        amountText: String,
        paymentToken: String = "",
        settings: TradeSettings
    ) async -> TradeAnalysisSnapshot {
        let combined = "\(alert.title)\n\(alert.message)"
        let entities = AlertTextParser.extractEntities(from: combined)
        let evmTx = entities.first { $0.kind == .evmTx }?.value ?? ""
        let solTx = entities.first { $0.kind == .solanaTx }?.value ?? ""
        let evmAddr = entities.first { $0.kind == .evmAddress }?.value ?? ""
        let solAddr = entities.first { $0.kind == .solanaAddress }?.value ?? ""

        let inferredChain = chainOverride
            ?? alert.trade.flatMap { TradeChain.from(chainId: $0.chainId) }
            ?? TradeChain.infer(from: combined)
            ?? ((!solTx.isEmpty || !solAddr.isEmpty) ? .solana : .bsc)

        let sourceTx = alert.trade?.txHash ?? (inferredChain.isEvm ? evmTx : solTx)
        let tokenAddr = alert.trade?.token ?? (inferredChain.isEvm ? evmAddr : solAddr)
        let vaultStatus = VaultDirectoryStatus.inspect(directory: settings.walletVaultDirectory)

        let methodLabel: String
        if route == .outerDex {
            methodLabel = "外盘 DEX 聚合路由（待接入）"
        } else if combined.localizedCaseInsensitiveContains("four.meme") {
            methodLabel = "Four.meme 模板（骨架）"
        } else if combined.localizedCaseInsensitiveContains("flap") {
            methodLabel = "Flap 模板（骨架）"
        } else if !sourceTx.isEmpty {
            methodLabel = "Calldata 自动改参（骨架）"
        } else {
            methodLabel = "未检测到原交易哈希"
        }

        let amountLabel = amountText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? (settings.profile(for: inferredChain).quickAmounts.first ?? "0.1")
            : amountText.trimmingCharacters(in: .whitespacesAndNewlines)

        let diffs: [TradeParamDiff] = route == .innerCurve ? [
            TradeParamDiff(name: "recipient / to", original: "原玩家 tx.from", replaced: vaultStatus.isReady ? "WalletVault 主地址" : "待配置钱包"),
            TradeParamDiff(name: "value / funds", original: "原交易买额", replaced: "\(amountLabel) \(inferredChain.nativeSymbol)"),
            TradeParamDiff(name: "minAmountOut", original: "原滑点保护", replaced: settings.defaultSlippage.shortLabel),
            TradeParamDiff(name: "deadline", original: "原区块截止时间", replaced: "now + 300s")
        ] : [
            TradeParamDiff(name: "tokenIn", original: "—", replaced: inferredChain.nativeSymbol),
            TradeParamDiff(name: "tokenOut", original: "—", replaced: tokenAddr.isEmpty ? "待填 CA" : AlertTextParser.abbreviate(tokenAddr)),
            TradeParamDiff(name: "amountIn", original: "—", replaced: "\(amountLabel) \(inferredChain.nativeSymbol)")
        ]

        let simState: TradeSimulationState
        if route == .innerCurve && sourceTx.isEmpty {
            simState = .warning(note: "告警未包含 txHash，可切到「外盘 DEX」或手动粘贴 tx")
        } else if route == .outerDex && tokenAddr.isEmpty {
            simState = .warning(note: "告警未识别到代币 CA，可在下方展开区手动粘贴")
        } else {
            simState = .stub(note: "UI 骨架已就绪 · 待接入 RPC 解析与签名")
        }

        return TradeAnalysisSnapshot(
            alertId: alert.id,
            chain: inferredChain,
            route: route,
            sourceTxHash: sourceTx,
            tokenAddress: tokenAddr,
            targetContract: alert.trade?.target.isEmpty == false ? alert.trade!.target : (sourceTx.isEmpty ? "—" : "待拉取 tx.to"),
            methodLabel: methodLabel,
            selector: sourceTx.isEmpty ? "—" : "待提取 4-byte",
            originalSpendDisplay: sourceTx.isEmpty ? "—" : "待拉取原交易",
            walletBalanceDisplay: vaultStatus.isReady ? "待查链上余额" : "未连接钱包",
            walletAddressDisplay: vaultStatus.isReady ? "WalletVault 已就绪" : "未配置 WalletVault",
            simulationState: simState,
            paramDiffs: diffs,
            calldataPreview: sourceTx.isEmpty ? "" : "接入 RPC 后将在此展示解码后的新 calldata",
            canExecute: true
        )
    }

    public func execute(
        _ request: TradeExecutionRequest,
        settings: TradeSettings
    ) async -> TradeExecutionStatus {
        try? await Task.sleep(nanoseconds: 350_000_000)
        let actionWord = request.side == .buy
            ? "买入 \(request.amountOrPercent) \(request.chain.nativeSymbol)"
            : "卖出 \(request.amountOrPercent)"
        let routeWord = request.route.label
        return .simulatedOnly(
            summary: "骨架演示完成：\(request.chain.displayName) · \(routeWord) · \(actionWord)（\(request.slippage.shortLabel) / \(request.gas.label)）。接入交易引擎后将直接签名广播。"
        )
    }
}
