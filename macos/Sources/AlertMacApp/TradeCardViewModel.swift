import AlertCore
import Combine
import Foundation

struct TradeExecutionRecord: Identifiable {
    let id: UUID
    var chainId: Int?
    var description: String
    var status: TradeExecutionStatus
}

@MainActor
final class TradeCardViewModel: ObservableObject {
    @Published var selectedChain: TradeChain?
    @Published var selectedCustomChainID: Int?
    @Published var routeMode: TradeRouteMode = .innerCurve
    @Published var outerProvider: OuterDexProvider = .autoBest
    @Published var side: TradeSide = .buy
    @Published var amountText: String = "0.1"
    @Published var outerPaymentToken: String = ""
    @Published var manualToken: String = ""
    @Published var manualTxHash: String = ""
    @Published var useManualInput: Bool = false
    @Published var quickPasteText: String = ""
    @Published var quoteDisplay: String = "—"
    @Published var sellPercentText: String = "50%"
    @Published var slippage: SlippagePreset = .fastZero
    @Published var gasPreset: GasPreset = .fast
    @Published var showAdvanced: Bool = false
    @Published var showConfirmDialog: Bool = false
    @Published var isAnalyzing: Bool = false
    @Published var snapshot: TradeAnalysisSnapshot?
    @Published var paymentContext: TradeAnalysisSnapshot?
    @Published var executions: [TradeExecutionRecord] = []
    @Published var balanceDisplay: String = "待查询"
    @Published var unresolvedHash: String = ""
    @Published var unresolvedResult: UnresolvedInspection?
    @Published var showReleaseConfirm: Bool = false
    @Published var replacingTxHash: String?

    private(set) var standaloneMode: Bool = false
    private weak var appState: AppState?
    private var boundAlert: AlertHistoryItem?

    private var analysisGeneration: UInt64 = 0
    private var balanceGeneration: UInt64 = 0
    private var analysisTask: Task<Void, Never>?
    private var balanceTask: Task<Void, Never>?
    private var quoteTask: Task<Void, Never>?
    private var trackingTasks: [UUID: Task<Void, Never>] = [:]
    private var pendingRequest: TradeExecutionRequest?
    private var pendingSettings: TradeSettings?
    private var loadedHistory = false
    private var unresolvedCheckedHash = ""
    private var unresolvedCheckedChain: Int?

    let sellPercents = ["25%", "50%", "75%", "100%"]

    deinit {
        analysisTask?.cancel()
        balanceTask?.cancel()
        quoteTask?.cancel()
        trackingTasks.values.forEach { $0.cancel() }
    }

    // MARK: - Binding & Lifecycle

    func bind(appState: AppState, item: AlertHistoryItem) {
        self.appState = appState
        self.standaloneMode = false
        guard boundAlert?.id != item.id else { return }
        self.boundAlert = item
        resetForCurrentAlert()
    }

    func bindStandalone(appState: AppState, seed: TradeDeskSeed?) {
        self.appState = appState
        let firstBind = !standaloneMode || boundAlert == nil
        self.standaloneMode = true
        if firstBind {
            self.boundAlert = AlertHistoryItem(
                id: "trade-desk-standalone",
                level: .info,
                title: "独立交易台",
                message: "",
                createdAt: Int64(Date().timeIntervalSince1970 * 1000)
            )
            resetStandalone(seed: seed)
        } else if let seed {
            applySeed(seed)
        }
    }

    func handleTradeSettingsChanged() {
        if selectedChain == nil {
            if standaloneMode {
                selectedChain = .bsc
                selectedCustomChainID = nil
            } else {
                resetForCurrentAlert()
                return
            }
        }
        refreshBalance()
        triggerAnalyze()
    }

    func teardown() {
        analysisGeneration &+= 1
        balanceGeneration &+= 1
        analysisTask?.cancel()
        balanceTask?.cancel()
        quoteTask?.cancel()
        trackingTasks.values.forEach { $0.cancel() }
        trackingTasks.removeAll()
    }

    // MARK: - Computed Properties

    var currentTradeSettings: TradeSettings {
        appState?.config.trade ?? TradeSettings()
    }

    var detectedInputs: TradeInputCandidates {
        guard let item = boundAlert, !standaloneMode else {
            return TradeInputCandidates(tokenAddresses: [], transactionHashes: [], preferredToken: nil, preferredTransaction: nil)
        }
        return AlertTextParser.tradeInputCandidates(from: "\(item.title)\n\(item.message)")
    }

    var activeChainId: Int? {
        selectedChain == .custom ? selectedCustomChainID : selectedChain?.chainId
    }

    var evmBuiltInChains: [TradeChain] {
        TradeChain.allCases.filter { $0.isEvm && $0 != .custom }
    }

    var activeQuickAmounts: [String] {
        if selectedChain == .custom, let id = selectedCustomChainID {
            return currentTradeSettings.customChain(id: id)?.amounts(for: paymentToken) ?? []
        }
        return selectedChain.map { currentTradeSettings.profile(for: $0).amounts(for: paymentToken) } ?? []
    }

    var chainName: String {
        if selectedChain == .custom, let id = selectedCustomChainID {
            return currentTradeSettings.customChain(id: id)?.name ?? "自定义链 \(id)"
        }
        return selectedChain?.displayName ?? boundAlert?.trade.map { "未配置链 \($0.chainId)" } ?? "选择链"
    }

    var paymentSymbol: String {
        let symbol = paymentContext?.paymentSymbol.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !symbol.isEmpty { return symbol }
        let token = paymentContext?.paymentToken.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !token.isEmpty { return AlertTextParser.abbreviate(token) }
        if routeMode == .outerDex && outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            if let id = activeChainId { return currentTradeSettings.chainNativeSymbol(chainId: id) }
        }
        return "付款币待确认"
    }

    var paymentToken: String {
        let token = paymentContext?.paymentToken.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let lower = token.lowercased()
        if lower.isEmpty || lower == "native" || lower == "0x0000000000000000000000000000000000000000"
            || lower == "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee" { return "" }
        return token
    }

    var trimmedAmount: String {
        amountText.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var hasPaymentAssetAmounts: Bool {
        let key = paymentToken.lowercased()
        guard !key.isEmpty else { return false }
        if selectedChain == .custom, let id = selectedCustomChainID {
            return !(currentTradeSettings.customChain(id: id)?.assetQuickAmounts?[key]?.isEmpty ?? true)
        }
        guard let chain = selectedChain else { return false }
        return !(currentTradeSettings.profile(for: chain).assetQuickAmounts?[key]?.isEmpty ?? true)
    }

    var effectiveTxHash: String {
        snapshot?.sourceTxHash.isEmpty == false ? snapshot!.sourceTxHash : manualTxHash.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var effectiveTokenAddress: String {
        snapshot?.tokenAddress.isEmpty == false ? snapshot!.tokenAddress : manualToken.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var shouldShowManualInputs: Bool {
        standaloneMode || useManualInput || boundAlert?.trade == nil
    }

    var canSwitchToOuterFallback: Bool {
        guard routeMode == .innerCurve else { return false }
        let ca = effectiveTokenAddress
        guard ca.range(of: "^0x[0-9a-fA-F]{40}$", options: .regularExpression) != nil else { return false }
        if side == .sell, let snap = snapshot, !snap.canSell { return true }
        if let snap = snapshot, !snap.canExecute { return true }
        return false
    }

    var primaryBuyButtonLabel: String {
        let modeTag = currentTradeSettings.oneClickInstantSend ? "极速买入" : "买入"
        return "\(modeTag) \(trimmedAmount.isEmpty ? "0" : trimmedAmount) \(paymentSymbol)"
    }

    var confirmTitle: String {
        side == .buy
            ? "确认\(routeMode.label) \(trimmedAmount) \(paymentSymbol)？"
            : "确认卖出 \(sellPercentText)？"
    }

    var confirmMessage: String {
        let target = effectiveTokenAddress.isEmpty
            ? (effectiveTxHash.isEmpty ? "当前交易" : "原交易 \(AlertTextParser.abbreviate(effectiveTxHash))")
            : "代币 \(AlertTextParser.abbreviate(effectiveTokenAddress))"
        return "链：\(chainName) · 路由：\(routeMode.label)\n目标：\(target)\n策略：\(slippage.label) / \(gasPreset.label)"
    }

    var effectiveItem: AlertHistoryItem? {
        guard let item = boundAlert else { return nil }
        if !standaloneMode && !useManualInput, let trade = item.trade, !item.localTest, trade.version == 1 {
            return item
        }
        guard shouldShowManualInputs, let id = activeChainId else { return nil }
        guard let trade = TradeManualInput.context(chainId: id, route: routeMode, token: manualToken, txHash: manualTxHash) else { return nil }
        return AlertHistoryItem(id: item.id, level: item.level, title: item.title, message: item.message, createdAt: item.createdAt, trade: trade)
    }

    var hasTrustedTrade: Bool {
        guard let trade = effectiveItem?.trade else { return false }
        return (routeMode == .outerDex || !trade.txHash.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            && (TradeChain.from(chainId: trade.chainId) != nil || currentTradeSettings.customChain(id: trade.chainId) != nil)
    }

    var validAmount: Bool {
        TradeAmountInput.isPositiveDecimal(trimmedAmount)
    }

    var canStartAnalysis: Bool {
        hasTrustedTrade && selectedChain?.isEvm == true
            && (selectedChain != .custom || (selectedCustomChainID == effectiveItem?.trade?.chainId
                && selectedCustomChainID.flatMap { currentTradeSettings.customChain(id: $0) } != nil))
    }

    var nativeToleranceText: String {
        let bps = currentTradeSettings.resolvedNativeDexToleranceBps
        if bps == 0 { return "0%" }
        let pct = Double(bps) / 100.0
        return String(format: "%.1f%%", pct)
    }

    var outerQuoteCandidates: [OuterQuoteCandidate] {
        let nativeVenue = "原生 V2/V3 · ETH / BSC / Base / Arbitrum"
        let nativeReady = outerProvider == .nativeDex && snapshot?.canExecute == true && routeMode == .outerDex
        var rows: [OuterQuoteCandidate] = []
        if outerProvider == .autoBest {
            rows.append(OuterQuoteCandidate(id: "auto", provider: .autoBest, venueLabel: "原生 / OKX 自动选择",
                outputDisplay: quoteDisplay == "—" ? "等待报价" : quoteDisplay, feeTag: "参考输出量",
                statusText: "自动", isAvailable: snapshot?.canExecute == true, isRecommended: true))
        }
        rows.append(contentsOf: [
            OuterQuoteCandidate(
                id: "native",
                provider: .nativeDex,
                venueLabel: nativeVenue,
                outputDisplay: outerProvider == .nativeDex ? quoteDisplay : "切换原生 DEX 查看报价",
                feeTag: "链上直连",
                statusText: nativeReady ? "V2/V3 可用" : "V2/V3",
                isAvailable: nativeReady
            )
        ])
        if currentTradeSettings.resolvedKyberSwapEnabled || outerProvider == .kyberSwap {
            rows.append(
                OuterQuoteCandidate(
                    id: "kyber",
                    provider: .kyberSwap,
                    venueLabel: "KyberSwap 聚合",
                    outputDisplay: "待接入报价",
                    feeTag: "待接入",
                    statusText: "骨架",
                    isAvailable: false
                )
            )
        }
        let okxReady = outerProvider == .okx && snapshot?.canExecute == true && routeMode == .outerDex
        rows.append(
            OuterQuoteCandidate(
                id: "okx",
                provider: .okx,
                venueLabel: "OKX 聚合",
                outputDisplay: okxReady ? (quoteDisplay == "—" ? "等待报价" : quoteDisplay) : "切换 OKX 查看报价",
                feeTag: "已接入",
                statusText: okxReady ? "实盘可用" : "待解析",
                isAvailable: okxReady,
                isRecommended: false
            )
        )
        return rows
    }

    func selectOuterProvider(_ provider: OuterDexProvider) {
        outerProvider = provider
        triggerAnalyze(refresh: true)
    }

    var canExecute: Bool {
        guard let item = boundAlert,
              canStartAnalysis, (side == .sell || validAmount), !isAnalyzing, let snapshot,
              snapshot.alertId == item.id, snapshot.chain == selectedChain,
              snapshot.route == routeMode, snapshot.canExecute, (side != .sell || snapshot.canSell) else { return false }
        if routeMode == .outerDex && !outerProvider.isBackendWired { return false }
        if case .stub = snapshot.simulationState { return false }
        return true
    }

    var analysisState: TradeSimulationState {
        if routeMode == .outerDex && !outerProvider.isBackendWired {
            return .stub(note: "「\(outerProvider.shortLabel)」尚未接入，请切换 OKX")
        }
        if !hasTrustedTrade {
            return .warning(note: routeMode == .innerCurve ? "请粘贴来源交易哈希（代币地址可留空）" : "请填写代币合约地址（CA）")
        }
        if !canStartAnalysis { return .warning(note: "当前链或交易方向暂不支持") }
        if side == .sell, let snapshot, !snapshot.canSell { return .warning(note: "此内盘未接入卖出，可一键切外盘卖出") }
        if side == .buy && !validAmount { return .warning(note: "请输入有效的买入金额") }
        return isAnalyzing ? .analyzing : (snapshot?.simulationState ?? .idle)
    }

    var executionSettings: TradeSettings {
        var settings = currentTradeSettings
        settings.defaultSlippage = slippage
        settings.defaultGas = gasPreset
        settings.defaultOuterProvider = outerProvider
        return settings
    }

    // MARK: - User Actions

    func selectBuiltInChain(_ chain: TradeChain) {
        selectedChain = chain
        selectedCustomChainID = nil
        paymentContext = nil
        amountText = currentTradeSettings.profile(for: chain).quickAmounts.first ?? "0.1"
        refreshBalance()
        triggerAnalyze()
    }

    func selectCustomChain(_ custom: CustomChainProfile) {
        selectedChain = .custom
        selectedCustomChainID = custom.chainId
        paymentContext = nil
        amountText = custom.quickAmounts.first ?? ""
        refreshBalance()
        triggerAnalyze()
    }

    func switchRoute(_ nextRoute: TradeRouteMode, preserveToken: Bool = false) {
        if preserveToken {
            let ca = effectiveTokenAddress
            if !ca.isEmpty && manualToken.isEmpty {
                manualToken = ca
            }
            if !standaloneMode && boundAlert?.trade == nil {
                useManualInput = true
            }
        }
        routeMode = nextRoute
        paymentContext = nil
        refreshBalance()
        triggerAnalyze(refresh: true)
    }

    func switchSide(_ nextSide: TradeSide) {
        side = nextSide
        refreshBalance()
        triggerAnalyze()
    }

    func setSlippage(_ preset: SlippagePreset) {
        slippage = preset
        triggerAnalyze()
    }

    func setGas(_ preset: GasPreset) {
        gasPreset = preset
        triggerAnalyze()
    }

    func selectQuickAmount(_ amt: String) {
        amountText = amt
        scheduleQuote()
        if currentTradeSettings.oneClickInstantSend {
            quickBuy()
        }
    }

    func applyQuickPaste(_ raw: String) {
        quickPasteText = raw
        let parsed = TradeQuickPasteParser.parse(raw)
        guard parsed.token != nil || parsed.txHash != nil else { return }
        if let inferredChain = parsed.chain, inferredChain.isEvm {
            selectedChain = inferredChain
            selectedCustomChainID = nil
            if amountText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                amountText = currentTradeSettings.profile(for: inferredChain).quickAmounts.first ?? "0.1"
            }
        }
        if let token = parsed.token {
            manualToken = token
        } else if parsed.txHash != nil {
            manualToken = ""
        }
        if let hash = parsed.txHash {
            manualTxHash = hash
        } else {
            manualTxHash = ""
        }
        routeMode = parsed.suggestedRoute
        useManualInput = true
        paymentContext = nil
        loadedHistory = false
        executions = []
        refreshBalance()
        triggerAnalyze(refresh: true)
    }

    func applySeed(_ seed: TradeDeskSeed) {
        selectedChain = seed.chain
        selectedCustomChainID = seed.customChainId
        routeMode = seed.route
        side = seed.side
        manualToken = seed.token
        manualTxHash = seed.txHash
        useManualInput = true
        quickPasteText = seed.txHash.isEmpty ? seed.token : seed.txHash
        paymentContext = nil
        loadedHistory = false
        executions = []
        amountText = activeQuickAmounts.first ?? "0.1"
        refreshBalance()
        triggerAnalyze(refresh: true)
    }

    func handleActionTap() {
        guard canExecute, let request = makeRequest() else { return }
        if currentTradeSettings.oneClickInstantSend {
            submitExecution(request, settings: executionSettings)
        } else {
            pendingRequest = request
            pendingSettings = executionSettings
            showConfirmDialog = true
        }
    }

    func confirmPendingExecution() {
        defer {
            pendingRequest = nil
            pendingSettings = nil
        }
        if let request = pendingRequest, let settings = pendingSettings, canExecute,
           request == makeRequest(), settings == executionSettings {
            submitExecution(request, settings: settings)
        }
    }

    func inspectUnresolvedTx() {
        guard let appState, let id = activeChainId else { return }
        let hash = unresolvedHash.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !hash.isEmpty else { return }
        unresolvedCheckedHash = hash
        unresolvedCheckedChain = id
        Task {
            let result = await appState.inspectUnresolved(chainId: id, hash: hash)
            if unresolvedHash.trimmingCharacters(in: .whitespacesAndNewlines) == hash && id == activeChainId {
                unresolvedResult = result
            }
        }
    }

    func confirmReleaseUnresolved() {
        guard let appState, let id = activeChainId,
              unresolvedCheckedChain == id,
              unresolvedCheckedHash == unresolvedHash.trimmingCharacters(in: .whitespacesAndNewlines) else { return }
        let hash = unresolvedCheckedHash
        Task {
            let message = await appState.releaseUnresolved(chainId: id, hash: hash)
            unresolvedResult = nil
            appState.showToast(message)
            await appState.refreshPortfolio()
        }
    }

    func speedUpExecution(chainId: Int, txHash: String) {
        guard let appState, replacingTxHash == nil else { return }
        replacingTxHash = txHash
        Task {
            let result = await appState.speedUpTransaction(chainId: chainId, txHash: txHash)
            replacingTxHash = nil
            if !result.txHash.isEmpty {
                let status: TradeExecutionStatus = result.status == "confirmed"
                    ? .confirmed(txHash: result.txHash, explorerUrl: result.explorerUrl)
                    : result.status == "reverted" || !result.success
                        ? .failed(reason: result.message)
                        : .submitted(txHash: result.txHash, explorerUrl: result.explorerUrl)
                let id = UUID()
                executions.insert(TradeExecutionRecord(id: id, chainId: chainId, description: "提 Gas 加速", status: status), at: 0)
                trackPending(status, recordID: id, chainID: chainId, settings: executionSettings)
            }
        }
    }

    func cancelExecution(chainId: Int, txHash: String) {
        guard let appState, replacingTxHash == nil else { return }
        replacingTxHash = txHash
        Task {
            let result = await appState.cancelTransaction(chainId: chainId, txHash: txHash)
            replacingTxHash = nil
            if !result.txHash.isEmpty {
                let status: TradeExecutionStatus = result.status == "confirmed"
                    ? .confirmed(txHash: result.txHash, explorerUrl: result.explorerUrl)
                    : result.status == "reverted" || !result.success
                        ? .failed(reason: result.message)
                        : .submitted(txHash: result.txHash, explorerUrl: result.explorerUrl)
                let id = UUID()
                executions.insert(TradeExecutionRecord(id: id, chainId: chainId, description: "同 Nonce 取消", status: status), at: 0)
                trackPending(status, recordID: id, chainID: chainId, settings: executionSettings)
            }
        }
    }

    func refreshExecutionStatus(recordID: UUID, chainId: Int, txHash: String) {
        guard let appState else { return }
        let settings = executionSettings
        Task {
            if let next = await appState.tradeStatus(chainId: chainId, txHash: txHash, settings: settings) {
                if let index = executions.firstIndex(where: { $0.id == recordID }) {
                    executions[index].status = next
                }
                refreshBalance()
                await appState.refreshPortfolio()
            } else {
                appState.showToast("暂未查到更新回执")
            }
        }
    }

    // MARK: - Internal Engine Calls

    private func resetForCurrentAlert() {
        teardown()
        executions = []
        loadedHistory = false
        snapshot = nil
        quoteDisplay = "—"
        paymentContext = nil
        outerPaymentToken = ""
        unresolvedHash = ""
        unresolvedResult = nil

        let detected = detectedInputs
        manualToken = detected.preferredToken ?? ""
        manualTxHash = detected.preferredTransaction ?? ""
        useManualInput = false
        routeMode = (boundAlert?.trade != nil || !manualTxHash.isEmpty) ? .innerCurve : (manualToken.isEmpty ? .innerCurve : .outerDex)
        outerProvider = currentTradeSettings.resolvedOuterProvider
        side = .buy
        slippage = currentTradeSettings.defaultSlippage
        gasPreset = currentTradeSettings.defaultGas

        selectedCustomChainID = nil
        if let trade = boundAlert?.trade {
            selectedChain = TradeChain.from(chainId: trade.chainId)
            if selectedChain == nil, currentTradeSettings.customChain(id: trade.chainId) != nil {
                selectedChain = .custom
                selectedCustomChainID = trade.chainId
            }
        } else if let item = boundAlert {
            let inferred = TradeChain.infer(from: "\(item.title)\n\(item.message)")
            selectedChain = (inferred?.isEvm == true) ? inferred : .bsc
        }
        amountText = activeQuickAmounts.first ?? "0.1"
        refreshBalance()
        triggerAnalyze()
    }

    private func resetStandalone(seed: TradeDeskSeed?) {
        teardown()
        executions = []
        loadedHistory = false
        snapshot = nil
        quoteDisplay = "—"
        paymentContext = nil
        outerPaymentToken = ""
        unresolvedHash = ""
        unresolvedResult = nil
        slippage = currentTradeSettings.defaultSlippage
        gasPreset = currentTradeSettings.defaultGas
        outerProvider = currentTradeSettings.resolvedOuterProvider
        useManualInput = true

        if let seed {
            applySeed(seed)
            return
        }
        selectedChain = .bsc
        selectedCustomChainID = nil
        routeMode = .outerDex
        side = .buy
        manualToken = ""
        manualTxHash = ""
        quickPasteText = ""
        amountText = activeQuickAmounts.first ?? "0.1"
        refreshBalance()
    }

    func refreshBalance() {
        balanceTask?.cancel()
        balanceGeneration &+= 1
        let gen = balanceGeneration
        guard let appState, let chain = selectedChain else { balanceDisplay = "请先选择链"; return }
        let chainID = activeChainId
        let token = side == .sell ? effectiveTokenAddress : paymentToken
        let symbol = side == .sell ? AlertTextParser.abbreviate(token) : paymentSymbol
        balanceDisplay = "查询中…"
        balanceTask = Task {
            let result = await appState.walletBalance(chain: chain, chainId: chainID, paymentToken: token, paymentSymbol: symbol)
            guard !Task.isCancelled, gen == self.balanceGeneration else { return }
            self.balanceDisplay = result
        }
    }

    func scheduleQuote() {
        quoteTask?.cancel()
        guard let appState, routeMode == .outerDex, let snapshot, snapshot.canExecute else { quoteDisplay = "—"; return }
        let id = snapshot.analysisId
        let quoteSide = side
        let amount = side == .buy ? trimmedAmount : sellPercentText
        let currentSlippage = slippage
        guard side == .sell || validAmount else { quoteDisplay = "—"; return }
        quoteDisplay = "报价中…"
        quoteTask = Task {
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled else { return }
            let result = await appState.outerQuote(analysisId: id, side: quoteSide, amount: amount, slippage: currentSlippage)
            guard !Task.isCancelled, self.snapshot?.analysisId == id, self.routeMode == .outerDex, self.side == quoteSide else { return }
            self.quoteDisplay = result
        }
    }

    func triggerAnalyze(refresh: Bool = false) {
        analysisTask?.cancel()
        analysisGeneration &+= 1
        let gen = analysisGeneration
        guard let appState, canStartAnalysis, let chain = selectedChain, let currentItem = effectiveItem else {
            isAnalyzing = false
            snapshot = nil
            quoteDisplay = "—"
            return
        }
        isAnalyzing = true
        snapshot = nil
        let route = routeMode
        let amt = trimmedAmount
        let currentSlippage = slippage
        let currentGas = gasPreset
        let currentProvider = outerProvider
        let requestedPaymentToken = route == .outerDex ? outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let settings = executionSettings

        analysisTask = Task {
            let result = await appState.analyzeTrade(
                for: currentItem,
                chain: chain,
                route: route,
                amountText: amt,
                paymentToken: requestedPaymentToken,
                outerProvider: route == .outerDex ? currentProvider : nil,
                slippage: currentSlippage,
                gas: currentGas,
                refresh: refresh
            )
            guard !Task.isCancelled, gen == self.analysisGeneration, currentItem.id == self.boundAlert?.id,
                  chain == self.selectedChain, route == self.routeMode,
                  currentSlippage == self.slippage, currentGas == self.gasPreset,
                  requestedPaymentToken == (self.routeMode == .outerDex ? self.outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""),
                  settings == self.executionSettings else { return }
            let previousPaymentToken = self.paymentToken
            let previousPaymentSymbol = self.paymentSymbol
            self.snapshot = result
            self.paymentContext = result
            self.scheduleQuote()
            if previousPaymentToken != self.paymentToken || (!self.paymentToken.isEmpty && previousPaymentSymbol != self.paymentSymbol) || self.side == .sell {
                self.refreshBalance()
            }
            self.isAnalyzing = false
            self.restoreHistoryIfNeeded(result, chainID: currentItem.trade?.chainId)
        }
    }

    private func quickBuy() {
        guard let appState, canStartAnalysis, validAmount, let chain = selectedChain, let alert = effectiveItem else { return }
        let route = routeMode
        let amount = trimmedAmount
        let currentSlippage = slippage
        let currentGas = gasPreset
        let currentProvider = outerProvider
        let requestedPaymentToken = route == .outerDex ? outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let settings = executionSettings
        let chainID = chain == .custom ? alert.trade?.chainId : chain.chainId
        let displayChain = chainName
        let recordID = UUID()
        executions.insert(TradeExecutionRecord(id: recordID, chainId: chainID, description: "\(displayChain) · 买入 \(amount)", status: .submitting), at: 0)
        analysisTask?.cancel()
        analysisGeneration &+= 1
        let gen = analysisGeneration
        snapshot = nil
        isAnalyzing = true

        Task {
            let result = await appState.analyzeTrade(
                for: alert, chain: chain, route: route, amountText: amount,
                paymentToken: requestedPaymentToken, outerProvider: route == .outerDex ? currentProvider : nil, slippage: currentSlippage, gas: currentGas
            )
            if gen == self.analysisGeneration, alert.id == self.boundAlert?.id, chain == self.selectedChain,
               route == self.routeMode, amount == self.trimmedAmount, currentSlippage == self.slippage,
               currentGas == self.gasPreset,
               requestedPaymentToken == (self.routeMode == .outerDex ? self.outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""),
               settings == self.executionSettings {
                self.snapshot = result
                self.paymentContext = result
                self.isAnalyzing = false
                self.restoreHistoryIfNeeded(result, chainID: chainID)
            }
            let usable: Bool
            if case .stub = result.simulationState { usable = false } else { usable = result.canExecute }
            guard result.alertId == alert.id, result.chain == chain, result.route == route, usable else {
                let reason: String
                switch result.simulationState {
                case .warning(let note), .stub(let note): reason = note
                default: reason = "解析结果不可执行"
                }
                if let index = self.executions.firstIndex(where: { $0.id == recordID }) {
                    self.executions[index].status = .failed(reason: reason)
                }
                return
            }
            let symbol = result.paymentSymbol.trimmingCharacters(in: .whitespacesAndNewlines)
            if let index = self.executions.firstIndex(where: { $0.id == recordID }) {
                self.executions[index].description = "\(displayChain) · 买入 \(amount) \(symbol.isEmpty ? "付款币待确认" : symbol)"
            }
            let request = TradeExecutionRequest(
                alertId: alert.id, chain: chain, route: route, side: .buy,
                amountOrPercent: amount, slippage: currentSlippage, gas: currentGas,
                sourceTxHash: result.sourceTxHash, tokenAddress: result.tokenAddress,
                chainId: chainID, analysisId: result.analysisId
            )
            let status = await appState.executeTrade(request, settings: settings)
            self.refreshBalance()
            if let index = self.executions.firstIndex(where: { $0.id == recordID }) {
                self.executions[index].status = status
            }
            await appState.refreshPortfolio()
            if let chainID { self.trackPending(status, recordID: recordID, chainID: chainID, settings: settings) }
        }
    }

    private func makeRequest() -> TradeExecutionRequest? {
        guard let item = boundAlert, let chain = selectedChain else { return nil }
        return TradeExecutionRequest(
            alertId: item.id,
            chain: chain,
            route: routeMode,
            side: side,
            amountOrPercent: side == .buy ? trimmedAmount : sellPercentText,
            slippage: slippage,
            gas: gasPreset,
            sourceTxHash: effectiveTxHash,
            tokenAddress: effectiveTokenAddress,
            chainId: activeChainId,
            analysisId: snapshot?.analysisId ?? ""
        )
    }

    private func submitExecution(_ request: TradeExecutionRequest, settings: TradeSettings) {
        guard let appState else { return }
        let id = UUID()
        let chainID = request.chainId ?? request.chain.chainId
        let description = "\(chainName) · \(request.side == .buy ? "买入" : "卖出") \(request.amountOrPercent) \(request.side == .buy ? paymentSymbol : "")"
        executions.insert(TradeExecutionRecord(id: id, chainId: chainID, description: description, status: .submitting), at: 0)
        Task {
            let result = await appState.executeTrade(request, settings: settings)
            self.refreshBalance()
            if let index = self.executions.firstIndex(where: { $0.id == id }) {
                self.executions[index].status = result
            }
            await appState.refreshPortfolio()
            if let chainID {
                self.trackPending(result, recordID: id, chainID: chainID, settings: settings)
            }
        }
    }

    private func trackPending(_ status: TradeExecutionStatus, recordID: UUID, chainID: Int, settings: TradeSettings) {
        guard let appState, case .submitted(let hash, _) = status else { return }
        trackingTasks[recordID]?.cancel()
        trackingTasks[recordID] = Task {
            for _ in 0..<120 {
                try? await Task.sleep(for: .seconds(5))
                guard !Task.isCancelled, self.executions.contains(where: { $0.id == recordID }) else { return }
                if let next = await appState.tradeStatus(chainId: chainID, txHash: hash, settings: settings) {
                    guard let index = self.executions.firstIndex(where: { $0.id == recordID }) else { return }
                    self.executions[index].status = next
                    if case .submitted = next { continue }
                    self.refreshBalance()
                    await appState.refreshPortfolio()
                    self.trackingTasks[recordID] = nil
                    return
                }
            }
        }
    }

    private func restoreHistoryIfNeeded(_ result: TradeAnalysisSnapshot, chainID: Int?) {
        guard let appState, !loadedHistory, let chainID, !result.tokenAddress.isEmpty, let alertID = boundAlert?.id else { return }
        loadedHistory = true
        let settings = executionSettings
        Task {
            let history = await appState.tradeHistory(chainId: chainID, token: result.tokenAddress, settings: settings)
            guard self.boundAlert?.id == alertID else { return }
            let existingHashes = Set(self.executions.compactMap { rec -> String? in
                switch rec.status {
                case .submitted(let h, _), .confirmed(let h, _), .confirmedWithNotice(let h, _, _): return h.lowercased()
                default: return nil
                }
            })
            for record in history.prefix(12) where !existingHashes.contains(record.txHash.lowercased()) {
                let id = UUID()
                let title = record.kind == "approval" ? "历史授权" : record.kind == "sell" ? "历史卖出" : "历史买入"
                self.executions.append(TradeExecutionRecord(id: id, chainId: chainID, description: "\(title) · \(record.amount)", status: record.status))
                if record.kind == "buy" || record.kind == "sell" {
                    self.trackPending(record.status, recordID: id, chainID: chainID, settings: settings)
                }
            }
        }
    }
}
