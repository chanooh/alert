import AlertCore
import SwiftUI

private struct TradeExecutionRecord: Identifiable {
    let id: UUID
    var description: String
    var status: TradeExecutionStatus
}

struct QuickTradeCardView: View {
    @ObservedObject var appState: AppState
    let item: AlertHistoryItem

    @State private var selectedChain: TradeChain?
    @State private var selectedCustomChainID: Int?
    @State private var routeMode: TradeRouteMode = .innerCurve
    @State private var side: TradeSide = .buy
    @State private var amountText: String = "0.1"
    @State private var outerPaymentToken = ""
    @State private var manualToken = ""
    @State private var manualTxHash = ""
    @State private var useManualInput = false
    @State private var quoteDisplay = "—"
    @State private var quoteTask: Task<Void, Never>?
    @State private var sellPercentText: String = "50%"
    @State private var slippage: SlippagePreset = .fastZero
    @State private var gasPreset: GasPreset = .fast
    @State private var showAdvanced = false
    @State private var showConfirmDialog = false
    @State private var isAnalyzing = false
    @State private var snapshot: TradeAnalysisSnapshot?
    @State private var paymentContext: TradeAnalysisSnapshot?
    @State private var executions: [TradeExecutionRecord] = []
    @State private var analysisID = UUID()
    @State private var balanceRequestID = UUID()
    @State private var balanceDisplay = "待查询"
    @State private var pendingRequest: TradeExecutionRequest?
    @State private var pendingSettings: TradeSettings?
    @State private var loadedHistory = false
    @State private var unresolvedHash = ""
    @State private var unresolvedResult: UnresolvedInspection?
    @State private var unresolvedCheckedHash = ""
    @State private var unresolvedCheckedChain: Int?
    @State private var showReleaseConfirm = false

    private var activeQuickAmounts: [String] {
        if selectedChain == .custom, let id = selectedCustomChainID {
            return appState.config.trade.customChain(id: id)?.amounts(for: paymentToken) ?? []
        }
        return selectedChain.map { appState.config.trade.profile(for: $0).amounts(for: paymentToken) } ?? []
    }

    private var chainName: String {
        if selectedChain == .custom, let id = selectedCustomChainID {
            return appState.config.trade.customChain(id: id)?.name ?? "未知链 \(id)"
        }
        return selectedChain?.displayName ?? item.trade.map { "未配置链 \($0.chainId)" } ?? "未知链"
    }

    private var paymentSymbol: String {
        let symbol = paymentContext?.paymentSymbol.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !symbol.isEmpty { return symbol }
        let token = paymentContext?.paymentToken.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return token.isEmpty ? "付款币待确认" : AlertTextParser.abbreviate(token)
    }

    private var paymentToken: String {
        let token = paymentContext?.paymentToken.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let lower = token.lowercased()
        if lower.isEmpty || lower == "native" || lower == "0x0000000000000000000000000000000000000000"
            || lower == "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee" { return "" }
        return token
    }

    private let sellPercents = ["25%", "50%", "75%", "100%"]
    private var detectedInputs: TradeInputCandidates {
        AlertTextParser.tradeInputCandidates(from: "\(item.title)\n\(item.message)")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            // Header: title + chain picker + route switcher + refresh
            HStack(spacing: 10) {
                HStack(spacing: 6) {
                    Image(systemName: "bolt.fill")
                        .foregroundStyle(Color.orange)
                        .font(.system(size: 14, weight: .bold))
                    Text("快捷交易")
                        .font(.system(size: 14.5, weight: .bold))
                }

                Menu {
                    ForEach(TradeChain.allCases.filter { $0 != .custom }) { chain in
                        Button {
                            selectedChain = chain
                            selectedCustomChainID = nil
                            paymentContext = nil
                            amountText = appState.config.trade.profile(for: chain).quickAmounts.first ?? "0.1"
                            refreshBalance()
                            triggerAnalyze()
                        } label: {
                            HStack {
                                Text("\(chain.displayName) (\(chain.nativeSymbol))")
                                if chain == selectedChain {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                    ForEach(appState.config.trade.customChains ?? [], id: \.chainId) { custom in
                        Button {
                            selectedChain = .custom
                            selectedCustomChainID = custom.chainId
                            paymentContext = nil
                            amountText = custom.quickAmounts.first ?? ""
                            refreshBalance()
                            triggerAnalyze()
                        } label: {
                            Text("\(custom.name) (\(custom.nativeSymbol))")
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(chainName)
                            .font(.system(size: 12, weight: .semibold))
                        Image(systemName: "chevron.down")
                            .font(.system(size: 9, weight: .bold))
                    }
                    .padding(.horizontal, 9)
                    .padding(.vertical, 4)
                    .background(Color.accentColor.opacity(0.15), in: Capsule())
                    .foregroundStyle(Color.accentColor)
                }
                .menuStyle(.borderlessButton)
                .fixedSize()

                Spacer()

                Picker("", selection: $routeMode) {
                    Text(TradeRouteMode.innerCurve.label).tag(TradeRouteMode.innerCurve)
                    Text("外盘兑换").tag(TradeRouteMode.outerDex)
                }
                .pickerStyle(.segmented)
                .frame(width: 170)
                .onChange(of: routeMode) { _, _ in
                    paymentContext = nil
                    refreshBalance()
                    triggerAnalyze(refresh: true)
                }

                Button {
                    refreshBalance()
                    triggerAnalyze()
                } label: {
                    if isAnalyzing {
                        ProgressView().controlSize(.small)
                    } else {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 12, weight: .semibold))
                    }
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .help("重新解析原交易与参数")
            }

            // Status bar: simulation status + wallet shortcut
            HStack(spacing: 8) {
                SimulationBadge(state: analysisState)
                Spacer()
                Button {
                    appState.openTradeSettings()
                } label: {
                    let directory = appState.config.trade.walletVaultDirectory.trimmingCharacters(in: .whitespacesAndNewlines)
                    let vaultStatus = VaultDirectoryStatus.inspect(directory: directory.isEmpty ? "~/projects/tttbot/WalletVault/private" : directory)
                    HStack(spacing: 5) {
                        Circle()
                            .fill(vaultStatus.isReady ? Color.green : Color.orange)
                            .frame(width: 7, height: 7)
                        Text(vaultStatus.isReady ? "钱包文件已配置" : "配置钱包")
                            .font(.system(size: 11.5, weight: .medium))
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Color.primary.opacity(0.06), in: Capsule())
                }
                .buttonStyle(.plain)
            }

            // 4-cell compact overview grid
            LazyVGrid(
                columns: [
                    GridItem(.flexible(), spacing: 8),
                    GridItem(.flexible(), spacing: 8),
                    GridItem(.flexible(), spacing: 8),
                    GridItem(.flexible(), spacing: 8)
                ],
                spacing: 8
            ) {
                MetricTile(
                    label: "解析方式",
                    value: snapshot?.methodLabel.ifEmpty("—") ?? "解析中…"
                )
                MetricTile(
                    label: "Token CA",
                    value: effectiveTokenAddress.isEmpty ? "未识别" : AlertTextParser.abbreviate(effectiveTokenAddress),
                    monospace: !effectiveTokenAddress.isEmpty
                )
                MetricTile(
                    label: routeMode == .innerCurve ? "原玩家买额" : "报价路由",
                    value: routeMode == .innerCurve
                        ? (snapshot?.originalSpendDisplay ?? "—")
                        : quoteDisplay
                )
                MetricTile(
                    label: "钱包余额",
                    value: balanceDisplay
                )
            }

            if !paymentToken.isEmpty {
                Text("付款代币：\(paymentToken) · ERC-20 授权不足时需先授权")
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .textSelection(.enabled)
            }

            if routeMode == .outerDex {
                TextField("付款 / 收款代币地址（留空为原生币）", text: $outerPaymentToken)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 11.5, design: .monospaced))
                    .onChange(of: outerPaymentToken) { _, _ in
                        paymentContext = nil
                        triggerAnalyze()
                    }
            }
            Toggle("手动输入交易信息", isOn: $useManualInput)
                .font(.system(size: 11.5))
                .onChange(of: useManualInput) { _, _ in triggerAnalyze() }
            if useManualInput || item.trade == nil {
                HStack {
                    TextField(routeMode == .innerCurve ? "代币合约地址（可留空）" : "代币合约地址", text: $manualToken)
                        .textFieldStyle(.roundedBorder)
                        .onChange(of: manualToken) { _, _ in triggerAnalyze() }
                    if detectedInputs.tokenAddresses.count > 1 || (manualToken.isEmpty && !detectedInputs.tokenAddresses.isEmpty) {
                        Menu("选择地址") {
                            ForEach(detectedInputs.tokenAddresses, id: \.self) { address in
                                Button(AlertTextParser.abbreviate(address, head: 10, tail: 8)) { manualToken = address }
                            }
                        }
                        .help("从通知中选择地址")
                    }
                }
                if routeMode == .innerCurve {
                    HStack {
                        TextField("来源交易哈希", text: $manualTxHash)
                            .textFieldStyle(.roundedBorder)
                            .onChange(of: manualTxHash) { _, _ in triggerAnalyze() }
                        if detectedInputs.transactionHashes.count > 1 {
                            Menu("选择交易") {
                                ForEach(detectedInputs.transactionHashes, id: \.self) { hash in
                                    Button(AlertTextParser.abbreviate(hash, head: 10, tail: 8)) { manualTxHash = hash }
                                }
                            }
                            .help("从通知中选择交易")
                        }
                    }
                }
            }

            // Side switch + slippage + gas
            HStack(spacing: 8) {
                Picker("", selection: $side) {
                    Text("买入").tag(TradeSide.buy)
                    Text("卖出").tag(TradeSide.sell)
                }
                .pickerStyle(.segmented)
                .frame(width: 120)
                .onChange(of: side) { _, _ in refreshBalance(); triggerAnalyze() }

                Spacer()

                Menu {
                    ForEach(SlippagePreset.allCases) { preset in
                        Button {
                            slippage = preset
                            triggerAnalyze()
                        } label: {
                            HStack {
                                Text(preset.label)
                                if preset == slippage { Image(systemName: "checkmark") }
                            }
                        }
                    }
                } label: {
                    Label(slippage.shortLabel, systemImage: "slider.horizontal.3")
                        .font(.system(size: 11.5, weight: .medium))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 7))
                }
                .menuStyle(.borderlessButton)
                .fixedSize()

                Menu {
                    ForEach(GasPreset.allCases) { preset in
                        Button {
                            gasPreset = preset
                            triggerAnalyze()
                        } label: {
                            HStack {
                                Text(preset.label)
                                if preset == gasPreset { Image(systemName: "checkmark") }
                            }
                        }
                    }
                } label: {
                    Label(gasPreset.label, systemImage: "flame")
                        .font(.system(size: 11.5, weight: .medium))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 7))
                }
                .menuStyle(.borderlessButton)
                .fixedSize()
            }

            // Quick amount chips + custom input + primary action button
            if side == .buy {
                if routeMode == .outerDex { Text("参考报价，交易时重新获取").font(.system(size: 11)).foregroundStyle(.secondary) }
                if !paymentToken.isEmpty {
                    Text(hasPaymentAssetAmounts ? "付款代币快捷档" : "未设置此付款代币快捷档，使用原生币档位数值（单位为 \(paymentSymbol)）")
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                }
                HStack(spacing: 8) {
                    ForEach(Array(activeQuickAmounts.enumerated()), id: \.offset) { _, amt in
                        let selected = amountText.trimmingCharacters(in: .whitespaces) == amt
                        Button {
                            amountText = amt
                            if appState.config.trade.oneClickInstantSend { quickBuy() }
                        } label: {
                            Text("\(amt) \(paymentSymbol)")
                                .font(.system(size: 12, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .background(
                                    selected ? Color.accentColor.opacity(0.22) : Color.primary.opacity(0.06),
                                    in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                                        .stroke(selected ? Color.accentColor : Color.clear, lineWidth: 1.2)
                                )
                                .foregroundStyle(selected ? Color.accentColor : Color.primary)
                        }
                        .buttonStyle(.plain)
                        .disabled(!canStartAnalysis || paymentContext == nil)
                    }
                }

                HStack(spacing: 10) {
                    HStack(spacing: 6) {
                        TextField("自定义金额", text: Binding(
                            get: { amountText },
                            set: { amountText = $0 }
                        ))
                            .textFieldStyle(.plain)
                            .font(.system(size: 13.5, weight: .semibold, design: .monospaced))
                        Text(paymentSymbol)
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 8)
                    .frame(width: 165)
                    .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: 9))
                    .overlay(
                        RoundedRectangle(cornerRadius: 9)
                            .stroke(Color.primary.opacity(0.12), lineWidth: 1)
                    )

                    Button {
                        handleActionTap()
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: appState.config.trade.oneClickInstantSend ? "bolt.fill" : "paperplane.fill")
                            Text(primaryBuyButtonLabel)
                                .font(.system(size: 13.5, weight: .bold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(Color(red: 0.14, green: 0.68, blue: 0.38))
                    .disabled(!canExecute)
                }
            } else {
                HStack(spacing: 8) {
                    ForEach(sellPercents, id: \.self) { pct in
                        let selected = sellPercentText == pct
                        Button {
                            sellPercentText = pct
                        } label: {
                            Text(pct)
                                .font(.system(size: 12, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .background(
                                    selected ? Color.orange.opacity(0.22) : Color.primary.opacity(0.06),
                                    in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                                        .stroke(selected ? Color.orange : Color.clear, lineWidth: 1.2)
                                )
                                .foregroundStyle(selected ? Color.orange : Color.primary)
                        }
                        .buttonStyle(.plain)
                    }
                }

                Button {
                    handleActionTap()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.down.right.circle.fill")
                        Text("卖出 \(sellPercentText)")
                            .font(.system(size: 13.5, weight: .bold))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 4)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.90, green: 0.36, blue: 0.22))
                .disabled(!canExecute)
            }

            // Execution status banner
            ForEach(executions) { execution in
                VStack(alignment: .leading, spacing: 4) {
                    Text(execution.description).font(.system(size: 11, weight: .medium)).foregroundStyle(.secondary)
                    ExecutionFeedbackBanner(status: execution.status) { message in
                        appState.showToast(message)
                    }
                }
            }

            // Collapsible advanced parameter & calldata preview
            DisclosureGroup(isExpanded: $showAdvanced) {
                VStack(alignment: .leading, spacing: 10) {
                    Text("来源 TxHash：\(effectiveTxHash.ifEmpty("未识别"))")
                        .font(.system(size: 11.5, design: .monospaced))
                        .textSelection(.enabled)

                    HStack {
                        TextField("广播未知的交易哈希", text: $unresolvedHash)
                            .textFieldStyle(.roundedBorder)
                            .onChange(of: unresolvedHash) { _, _ in unresolvedResult = nil }
                        Button("查询未决交易") {
                            guard let id = selectedChain == .custom ? selectedCustomChainID : selectedChain?.chainId else { return }
                            let hash = unresolvedHash.trimmingCharacters(in: .whitespacesAndNewlines)
                            unresolvedCheckedHash = hash
                            unresolvedCheckedChain = id
                            Task {
                                let result = await appState.inspectUnresolved(chainId: id, hash: hash)
                                if unresolvedHash.trimmingCharacters(in: .whitespacesAndNewlines) == hash && id == (selectedChain == .custom ? selectedCustomChainID : selectedChain?.chainId) { unresolvedResult = result }
                            }
                        }
                        if unresolvedResult?.canRelease == true {
                            Button("解除本地阻塞") { showReleaseConfirm = true }
                        }
                    }
                    if let result = unresolvedResult { Text(result.summary).font(.system(size: 11)).textSelection(.enabled) }

                    if let snap = snapshot {
                        HStack(spacing: 16) {
                            Text("目标合约：\(snap.targetContract)")
                                .font(.system(size: 11.5, design: .monospaced))
                                .foregroundStyle(.secondary)
                            Text("Selector：\(snap.selector)")
                                .font(.system(size: 11.5, design: .monospaced))
                                .foregroundStyle(.secondary)
                        }

                        if !snap.paramDiffs.isEmpty {
                            VStack(spacing: 5) {
                                ForEach(snap.paramDiffs) { diff in
                                    HStack(spacing: 8) {
                                        Text(diff.name)
                                            .font(.system(size: 11.5, weight: .semibold, design: .monospaced))
                                            .frame(width: 110, alignment: .leading)
                                        Text(diff.original)
                                            .font(.system(size: 11.5))
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                        Image(systemName: "arrow.right")
                                            .font(.system(size: 10))
                                            .foregroundStyle(.secondary)
                                        Text(diff.replaced)
                                            .font(.system(size: 11.5, weight: .semibold))
                                            .foregroundStyle(Color.accentColor)
                                            .lineLimit(1)
                                        Spacer()
                                    }
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 5)
                                    .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 6))
                                }
                            }
                        }

                        if !snap.calldataPreview.isEmpty {
                            HStack {
                                Text(snap.calldataPreview)
                                    .font(.system(size: 11, design: .monospaced))
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                                Spacer()
                                Button("复制") {
                                    MacSystemActions.copyToPasteboard(snap.calldataPreview)
                                    appState.showToast("已复制 Calldata 预览")
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.mini)
                            }
                            .padding(8)
                            .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 8))
                        }
                    }
                }
                .padding(.top, 8)
            } label: {
                Text("解析参数对照与 Calldata 预览")
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(.secondary)
            }
        }
        .padding(16)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color(nsColor: .controlBackgroundColor))
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .stroke(Color.accentColor.opacity(0.28), lineWidth: 1)
        )
        .onAppear {
            resetForAlert()
        }
        .onChange(of: item.id) { _, _ in
            resetForAlert()
        }
        .onChange(of: amountText) { _, _ in scheduleQuote() }
        .onChange(of: sellPercentText) { _, _ in scheduleQuote() }
        .onChange(of: appState.config.trade) { _, _ in
            if selectedChain == nil { resetForAlert() } else { refreshBalance(); triggerAnalyze() }
        }
        .onDisappear {
            analysisID = UUID()
            balanceRequestID = UUID()
            quoteTask?.cancel()
        }
        .alert(confirmTitle, isPresented: $showConfirmDialog) {
            Button("取消", role: .cancel) {}
            Button("确认发送") {
                if let request = pendingRequest, let settings = pendingSettings, canExecute,
                   request == makeRequest(), settings == executionSettings {
                    submitExecution(request, settings: settings)
                }
                pendingRequest = nil
                pendingSettings = nil
            }
        } message: {
            Text(confirmMessage)
        }
        .alert("确认解除本地阻塞？", isPresented: $showReleaseConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认解除", role: .destructive) {
                guard let id = selectedChain == .custom ? selectedCustomChainID : selectedChain?.chainId,
                      unresolvedCheckedChain == id,
                      unresolvedCheckedHash == unresolvedHash.trimmingCharacters(in: .whitespacesAndNewlines) else { return }
                let hash = unresolvedCheckedHash
                Task { let message = await appState.releaseUnresolved(chainId: id, hash: hash); unresolvedResult = nil; appState.showToast(message) }
            }
        } message: {
            Text("节点查不到不代表原交易永久失效。原交易可能稍后上链，与新交易竞争同一个 nonce。请先自行核实；解除不会取消或重发原交易。")
        }
    }

    private var trimmedAmount: String {
        amountText.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var hasPaymentAssetAmounts: Bool {
        let key = paymentToken.lowercased()
        guard !key.isEmpty else { return false }
        if selectedChain == .custom, let id = selectedCustomChainID {
            return !(appState.config.trade.customChain(id: id)?.assetQuickAmounts?[key]?.isEmpty ?? true)
        }
        guard let chain = selectedChain else { return false }
        return !(appState.config.trade.profile(for: chain).assetQuickAmounts?[key]?.isEmpty ?? true)
    }

    private var effectiveTxHash: String {
        snapshot?.sourceTxHash ?? ""
    }

    private var effectiveTokenAddress: String {
        snapshot?.tokenAddress ?? ""
    }

    private var primaryBuyButtonLabel: String {
        let modeTag = appState.config.trade.oneClickInstantSend ? "极速买入" : "买入"
        return "\(modeTag) \(trimmedAmount.ifEmpty("0")) \(paymentSymbol)"
    }

    private var confirmTitle: String {
        side == .buy
            ? "确认\(routeMode.label) \(trimmedAmount) \(paymentSymbol)？"
            : "确认卖出 \(sellPercentText)？"
    }

    private var confirmMessage: String {
        let target = effectiveTokenAddress.isEmpty
            ? (effectiveTxHash.isEmpty ? "当前告警" : "原交易 \(AlertTextParser.abbreviate(effectiveTxHash))")
            : "代币 \(AlertTextParser.abbreviate(effectiveTokenAddress))"
        return "链：\(chainName) · 路由：\(routeMode.label)\n目标：\(target)\n策略：\(slippage.label) / \(gasPreset.label)"
    }

    private func resetForAlert() {
        analysisID = UUID()
        executions = []
        loadedHistory = false
        snapshot = nil
        quoteTask?.cancel()
        quoteDisplay = "—"
        paymentContext = nil
        outerPaymentToken = ""
        let detected = detectedInputs
        manualToken = detected.preferredToken ?? ""
        manualTxHash = detected.preferredTransaction ?? ""
        useManualInput = false
        routeMode = .innerCurve
        side = .buy
        slippage = appState.config.trade.defaultSlippage
        gasPreset = appState.config.trade.defaultGas
        let combined = "\(item.title)\n\(item.message)"
        selectedCustomChainID = nil
        if let trade = item.trade {
            selectedChain = TradeChain.from(chainId: trade.chainId)
            if selectedChain == nil, appState.config.trade.customChain(id: trade.chainId) != nil {
                selectedChain = .custom
                selectedCustomChainID = trade.chainId
            }
        } else {
            selectedChain = TradeChain.infer(from: combined)
        }
        amountText = activeQuickAmounts.first ?? ""
        refreshBalance()
        triggerAnalyze()
    }

    private func refreshBalance() {
        balanceRequestID = UUID()
        let requestID = balanceRequestID
        guard let chain = selectedChain else { balanceDisplay = "请先选择链"; return }
        let chainID = chain == .custom ? selectedCustomChainID : chain.chainId
        let token = side == .sell ? effectiveTokenAddress : paymentToken
        let symbol = side == .sell ? AlertTextParser.abbreviate(token) : paymentSymbol
        balanceDisplay = "查询中…"
        Task {
            let result = await appState.walletBalance(chain: chain, chainId: chainID, paymentToken: token, paymentSymbol: symbol)
            guard requestID == balanceRequestID else { return }
            balanceDisplay = result
        }
    }

    private func scheduleQuote() {
        quoteTask?.cancel()
        guard routeMode == .outerDex, let snapshot, snapshot.canExecute else { quoteDisplay = "—"; return }
        let id = snapshot.analysisId, quoteSide = side, amount = side == .buy ? trimmedAmount : sellPercentText, currentSlippage = slippage
        guard side == .sell || validAmount else { quoteDisplay = "—"; return }
        quoteDisplay = "报价中…"
        quoteTask = Task {
            try? await Task.sleep(for: .milliseconds(500))
            guard !Task.isCancelled else { return }
            let result = await appState.outerQuote(analysisId:id, side:quoteSide, amount:amount, slippage:currentSlippage)
            guard !Task.isCancelled, snapshot.analysisId == id, routeMode == .outerDex, side == quoteSide else { return }
            quoteDisplay = result
        }
    }

    private var effectiveItem: AlertHistoryItem? {
        if !useManualInput, let trade = item.trade, !item.localTest, trade.version == 1 { return item }
        guard (useManualInput || item.trade == nil), let chain = selectedChain, let id = chain == .custom ? selectedCustomChainID : chain.chainId else { return nil }
        guard let trade = TradeManualInput.context(chainId: id, route: routeMode, token: manualToken, txHash: manualTxHash) else { return nil }
        return AlertHistoryItem(id:item.id, level:item.level, title:item.title, message:item.message, createdAt:item.createdAt, trade:trade)
    }

    private var hasTrustedTrade: Bool {
        guard let trade = effectiveItem?.trade else { return false }
        return (routeMode == .outerDex || !trade.txHash.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            && (TradeChain.from(chainId: trade.chainId) != nil || appState.config.trade.customChain(id: trade.chainId) != nil)
    }

    private var validAmount: Bool {
        TradeAmountInput.isPositiveDecimal(trimmedAmount)
    }

    private var canStartAnalysis: Bool {
        hasTrustedTrade && selectedChain?.isEvm == true
            && (selectedChain != .custom || (selectedCustomChainID == effectiveItem?.trade?.chainId
                && selectedCustomChainID.flatMap { appState.config.trade.customChain(id: $0) } != nil))
    }

    private var canExecute: Bool {
        guard canStartAnalysis, (side == .sell || validAmount), !isAnalyzing, let snapshot,
              snapshot.alertId == item.id, snapshot.chain == selectedChain,
              snapshot.route == routeMode, snapshot.canExecute, (side != .sell || snapshot.canSell) else { return false }
        if case .stub = snapshot.simulationState { return false }
        return true
    }

    private var analysisState: TradeSimulationState {
        if !hasTrustedTrade { return .warning(note: routeMode == .innerCurve ? "请填写来源交易哈希；代币地址可留空" : "请填写代币合约地址") }
        if !canStartAnalysis { return .warning(note: "当前链或交易方向暂不支持") }
        if side == .sell, let snapshot, !snapshot.canSell { return .warning(note: "此内盘尚未接入卖出") }
        if side == .buy && !validAmount { return .warning(note: "请输入有效的买入金额") }
        return isAnalyzing ? .analyzing : (snapshot?.simulationState ?? .idle)
    }

    private var executionSettings: TradeSettings {
        var settings = appState.config.trade
        settings.defaultSlippage = slippage
        settings.defaultGas = gasPreset
        return settings
    }

    private func triggerAnalyze(refresh: Bool = false) {
        guard canStartAnalysis, let chain = selectedChain, let currentItem = effectiveItem else {
            analysisID = UUID()
            isAnalyzing = false
            snapshot = nil
            return
        }
        analysisID = UUID()
        let currentID = analysisID
        isAnalyzing = true
        snapshot = nil
        let route = routeMode
        let amt = trimmedAmount
        let currentSlippage = slippage
        let currentGas = gasPreset
        let requestedPaymentToken = route == .outerDex ? outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let settings = executionSettings
        Task {
            let result = await appState.analyzeTrade(
                for: currentItem,
                chain: chain,
                route: route,
                amountText: amt,
                paymentToken: requestedPaymentToken,
                slippage: currentSlippage,
                gas: currentGas,
                refresh: refresh
            )
            guard currentID == analysisID, currentItem.id == item.id, chain == selectedChain,
                  route == routeMode, currentSlippage == slippage,
                  currentGas == gasPreset, requestedPaymentToken == (routeMode == .outerDex ? outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""), settings == executionSettings else { return }
            let previousPaymentToken = paymentToken
            let previousPaymentSymbol = paymentSymbol
            snapshot = result
            paymentContext = result
            scheduleQuote()
            if previousPaymentToken != paymentToken || (!paymentToken.isEmpty && previousPaymentSymbol != paymentSymbol) || side == .sell {
                refreshBalance()
            }
            isAnalyzing = false
            restoreHistoryIfNeeded(result, chainID: currentItem.trade?.chainId)
        }
    }

    private func quickBuy() {
        guard canStartAnalysis, validAmount, let chain = selectedChain, let alert = effectiveItem else { return }
        let route = routeMode
        let amount = trimmedAmount
        let currentSlippage = slippage
        let currentGas = gasPreset
        let requestedPaymentToken = route == .outerDex ? outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let settings = executionSettings
        let chainID = chain == .custom ? alert.trade?.chainId : chain.chainId
        let displayChain = chainName
        let recordID = UUID()
        executions.append(TradeExecutionRecord(id: recordID, description: "\(displayChain) · 买入 \(amount)", status: .submitting))
        analysisID = UUID()
        let currentID = analysisID
        snapshot = nil
        isAnalyzing = true

        Task {
            let result = await appState.analyzeTrade(for: alert, chain: chain, route: route, amountText: amount,
                                                     paymentToken: requestedPaymentToken, slippage: currentSlippage, gas: currentGas)
            if currentID == analysisID, alert.id == item.id, chain == selectedChain,
               route == routeMode, amount == trimmedAmount, currentSlippage == slippage,
               currentGas == gasPreset, requestedPaymentToken == (routeMode == .outerDex ? outerPaymentToken.trimmingCharacters(in: .whitespacesAndNewlines) : ""), settings == executionSettings {
                snapshot = result
                paymentContext = result
                isAnalyzing = false
                restoreHistoryIfNeeded(result, chainID: chainID)
            }
            let usable: Bool
            if case .stub = result.simulationState { usable = false } else { usable = result.canExecute }
            guard result.alertId == alert.id, result.chain == chain, result.route == route, usable else {
                let reason: String
                switch result.simulationState {
                case .warning(let note), .stub(let note): reason = note
                default: reason = "解析结果不可执行"
                }
                if let index = executions.firstIndex(where: { $0.id == recordID }) {
                    executions[index].status = .failed(reason: reason)
                }
                return
            }
            let symbol = result.paymentSymbol.trimmingCharacters(in: .whitespacesAndNewlines)
            if let index = executions.firstIndex(where: { $0.id == recordID }) {
                executions[index].description = "\(displayChain) · 买入 \(amount) \(symbol.isEmpty ? "付款币待确认" : symbol)"
            }
            let request = TradeExecutionRequest(alertId: alert.id, chain: chain, route: route, side: .buy,
                amountOrPercent: amount, slippage: currentSlippage, gas: currentGas,
                sourceTxHash: result.sourceTxHash, tokenAddress: result.tokenAddress, chainId: chainID, analysisId: result.analysisId)
            let status = await appState.executeTrade(request, settings: settings)
            refreshBalance()
            if let index = executions.firstIndex(where: { $0.id == recordID }) {
                executions[index].status = status
            }
            if let chainID { trackPending(status, recordID: recordID, chainID: chainID, settings: settings) }
        }
    }

    private func handleActionTap() {
        guard canExecute, let request = makeRequest() else { return }
        if appState.config.trade.oneClickInstantSend {
            submitExecution(request, settings: executionSettings)
        } else {
            pendingRequest = request
            pendingSettings = executionSettings
            showConfirmDialog = true
        }
    }

    private func makeRequest() -> TradeExecutionRequest? {
        guard let chain = selectedChain else { return nil }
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
            chainId: selectedChain == .custom ? selectedCustomChainID : selectedChain?.chainId,
            analysisId: snapshot?.analysisId ?? ""
        )
    }

    private func submitExecution(_ request: TradeExecutionRequest, settings: TradeSettings) {
        let id = UUID()
        let description = "\(chainName) · \(request.side == .buy ? "买入" : "卖出") \(request.amountOrPercent) \(request.side == .buy ? paymentSymbol : "")"
        executions.append(TradeExecutionRecord(id: id, description: description, status: .submitting))
        Task {
            let result = await appState.executeTrade(request, settings: settings)
            refreshBalance()
            if let index = executions.firstIndex(where: { $0.id == id }) {
                executions[index].status = result
            }
            if let chainID = request.chainId ?? request.chain.chainId {
                trackPending(result, recordID: id, chainID: chainID, settings: settings)
            }
        }
    }

    private func trackPending(_ status: TradeExecutionStatus, recordID: UUID, chainID: Int, settings: TradeSettings) {
        guard case .submitted(let hash, _) = status else { return }
        Task {
            for _ in 0..<120 {
                try? await Task.sleep(for: .seconds(5))
                guard executions.contains(where: { $0.id == recordID }) else { return }
                if let next = await appState.tradeStatus(chainId: chainID, txHash: hash, settings: settings) {
                    guard let index = executions.firstIndex(where: { $0.id == recordID }) else { return }
                    executions[index].status = next
                    if case .submitted = next { continue }
                    refreshBalance()
                    return
                }
            }
        }
    }

    private func restoreHistoryIfNeeded(_ result: TradeAnalysisSnapshot, chainID: Int?) {
        guard !loadedHistory, let chainID, !result.tokenAddress.isEmpty else { return }
        loadedHistory = true
        let alertID = item.id
        let settings = executionSettings
        Task {
            let history = await appState.tradeHistory(chainId: chainID, token: result.tokenAddress, settings: settings)
            guard item.id == alertID else { return }
            for record in history.prefix(20) {
                let id = UUID()
                let title = record.kind == "approval" ? "历史授权" : record.kind == "sell" ? "历史卖出" : "历史买入"
                executions.append(TradeExecutionRecord(id: id, description: "\(title) · \(record.amount)", status: record.status))
                if record.kind == "buy" || record.kind == "sell" { trackPending(record.status, recordID: id, chainID: chainID, settings: settings) }
            }
        }
    }
}

private struct MetricTile: View {
    let label: String
    let value: String
    var monospace: Bool = false

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(label)
                .font(.system(size: 10.5))
                .foregroundStyle(.secondary)
            Text(value)
                .font(monospace ? .system(size: 12, weight: .semibold, design: .monospaced) : .system(size: 12, weight: .semibold))
                .lineLimit(1)
                .truncationMode(.middle)
                .help(value)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 9)
        .padding(.vertical, 7)
        .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
    }
}

private struct SimulationBadge: View {
    let state: TradeSimulationState

    var body: some View {
        let (icon, text, color): (String, String, Color) = {
            switch state {
            case .idle: return ("circle.dashed", "等待解析", .secondary)
            case .analyzing: return ("hourglass", "正在解析交易…", .accentColor)
            case .ready(let note): return ("checkmark.seal.fill", note, Color(red: 0.16, green: 0.72, blue: 0.38))
            case .warning(let note): return ("exclamationmark.triangle.fill", note, .orange)
            case .stub(let note): return ("wrench.and.screwdriver.fill", note, Color(red: 0.20, green: 0.62, blue: 0.96))
            }
        }()

        HStack(spacing: 5) {
            Image(systemName: icon)
                .font(.system(size: 11, weight: .semibold))
            Text(text)
                .font(.system(size: 11.5, weight: .medium))
                .fixedSize(horizontal: false, vertical: true)
        }
        .foregroundStyle(color)
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(color.opacity(0.13), in: Capsule())
    }
}

private struct ExecutionFeedbackBanner: View {
    let status: TradeExecutionStatus
    let onFeedback: (String) -> Void

    var body: some View {
        switch status {
        case .idle:
            EmptyView()
        case .submitting:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("正在处理交易：模拟及后续提交…")
                    .font(.system(size: 12, weight: .medium))
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))

        case .simulatedOnly(let summary):
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "info.circle.fill")
                    .foregroundStyle(Color.accentColor)
                Text(summary)
                    .font(.system(size: 12))
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))

        case .submitted(let txHash, let url), .confirmed(let txHash, let url):
            let isConfirmed: Bool = {
                if case .confirmed = status { return true }
                return false
            }()
            HStack(spacing: 8) {
                Image(systemName: isConfirmed ? "checkmark.circle.fill" : "paperplane.circle.fill")
                    .foregroundStyle(.green)
                VStack(alignment: .leading, spacing: 2) {
                    Text(isConfirmed ? "交易已上链确认" : "交易已广播")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(.green)
                    Text(AlertTextParser.abbreviate(txHash, head: 10, tail: 8))
                        .font(.system(size: 11.5, design: .monospaced))
                }
                Spacer()
                Button("浏览器") {
                    _ = MacSystemActions.openUrl(url)
                }
                .buttonStyle(.bordered)
                .controlSize(.mini)
                .disabled(url.isEmpty)
                Button("复制") {
                    MacSystemActions.copyToPasteboard(txHash)
                    onFeedback("已复制 TxHash")
                }
                .buttonStyle(.bordered)
                .controlSize(.mini)
            }
            .padding(10)
            .background(Color.green.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))

        case .failed(let reason):
            HStack(spacing: 8) {
                Image(systemName: "xmark.octagon.fill")
                    .foregroundStyle(.red)
                Text("发送失败：\(reason)")
                    .font(.system(size: 12))
                    .foregroundStyle(.red)
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.red.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))
        }
    }
}

private extension String {
    func ifEmpty(_ fallback: String) -> String {
        isEmpty ? fallback : self
    }
}
