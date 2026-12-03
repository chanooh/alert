import AlertCore
import AppKit
import SwiftUI

struct QuickTradeCardView: View {
    @ObservedObject var appState: AppState
    let item: AlertHistoryItem?
    let standaloneSeed: TradeDeskSeed?

    @StateObject private var vm = TradeCardViewModel()

    init(appState: AppState, item: AlertHistoryItem) {
        self.appState = appState
        self.item = item
        self.standaloneSeed = nil
    }

    init(appState: AppState, standaloneSeed: TradeDeskSeed?) {
        self.appState = appState
        self.item = nil
        self.standaloneSeed = standaloneSeed
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            headerBar

            if vm.standaloneMode {
                quickPasteBar
            }

            statusBar
            if let intent = vm.noticeIntent, intent.route == .outerDex {
                Label(intent.label, systemImage: "arrow.triangle.swap")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(.secondary)
            }
            metricsGrid

            if !vm.paymentToken.isEmpty {
                HStack(spacing: 6) {
                    Image(systemName: "dollarsign.circle")
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                    Text("付款代币：\(vm.paymentToken)" + (vm.selectedChain == .solana ? "" : " · 授权不足时将自动发起授权"))
                        .font(.system(size: 11.5))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                        .textSelection(.enabled)
                }
            }

            if vm.routeMode == .outerDex {
                if vm.selectedChain == .solana {
                    Label("Jupiter", systemImage: "arrow.triangle.swap")
                        .font(.system(size: 11, weight: .semibold))
                } else {
                    outerRoutingSection
                }

                HStack(spacing: 8) {
                    TextField("付款 / 收款代币合约（留空为原生币）", text: $vm.outerPaymentToken)
                        .textFieldStyle(.roundedBorder)
                        .font(.system(size: 11.5, design: .monospaced))
                        .onChange(of: vm.outerPaymentToken) { _, _ in
                            vm.paymentContext = nil
                            vm.triggerAnalyze()
                        }
                    if !vm.outerPaymentToken.isEmpty {
                        Button("原生币") {
                            vm.outerPaymentToken = ""
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                    }
                }
            }

            manualInputsSection
            tradeControlsBar
            actionArea
            executionsSection
            advancedInspector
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
            bindViewModel()
        }
        .onChange(of: item?.id) { _, _ in
            bindViewModel()
        }
        .onChange(of: standaloneSeed?.id) { _, _ in
            if let seed = standaloneSeed {
                vm.bindStandalone(appState: appState, seed: seed)
            }
        }
        .onChange(of: vm.amountText) { _, _ in
            vm.scheduleQuote()
        }
        .onChange(of: vm.sellPercentText) { _, _ in
            vm.scheduleQuote()
        }
        .onChange(of: appState.config.trade) { _, _ in
            vm.handleTradeSettingsChanged()
        }
        .onDisappear {
            vm.teardown()
        }
        .alert(vm.confirmTitle, isPresented: $vm.showConfirmDialog) {
            Button("取消", role: .cancel) {}
            Button("确认发送") {
                vm.confirmPendingExecution()
            }
        } message: {
            Text(vm.confirmMessage)
        }
        .alert("确认解除本地阻塞？", isPresented: $vm.showReleaseConfirm) {
            Button("取消", role: .cancel) {}
            Button("确认解除", role: .destructive) {
                vm.confirmReleaseUnresolved()
            }
        } message: {
            Text("节点查不到不代表原交易永久失效。原交易可能稍后上链，与新交易竞争同一个 nonce。请先自行核实；解除不会取消或重发原交易。")
        }
    }

    private func bindViewModel() {
        if let item {
            vm.bind(appState: appState, item: item)
        } else {
            vm.bindStandalone(appState: appState, seed: standaloneSeed)
        }
    }

    // MARK: - Subviews

    private var headerBar: some View {
        HStack(spacing: 10) {
            HStack(spacing: 6) {
                Image(systemName: "bolt.fill")
                    .foregroundStyle(Color.orange)
                    .font(.system(size: 14, weight: .bold))
                Text(vm.standaloneMode ? "快速交易台" : "快捷交易")
                    .font(.system(size: 14.5, weight: .bold))
            }

            Menu {
                ForEach(vm.evmBuiltInChains) { chain in
                    Button {
                        vm.selectBuiltInChain(chain)
                    } label: {
                        HStack {
                            Text("\(chain.displayName) (\(chain.nativeSymbol))")
                            if chain == vm.selectedChain {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
                if let customs = appState.config.trade.customChains, !customs.isEmpty {
                    Divider()
                    ForEach(customs) { custom in
                        Button {
                            vm.selectCustomChain(custom)
                        } label: {
                            HStack {
                                Text("\(custom.name) (\(custom.nativeSymbol)) · \(custom.chainId)")
                                if vm.selectedChain == .custom && vm.selectedCustomChainID == custom.chainId {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(vm.chainName)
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

            Picker("", selection: Binding(
                get: { vm.routeMode },
                set: { vm.switchRoute($0) }
            )) {
                Text(TradeRouteMode.innerCurve.label).tag(TradeRouteMode.innerCurve)
                Text("外盘兑换").tag(TradeRouteMode.outerDex)
            }
            .pickerStyle(.segmented)
            .frame(width: 170)

            Button {
                vm.refreshBalance()
                vm.triggerAnalyze(refresh: true)
            } label: {
                if vm.isAnalyzing {
                    ProgressView().controlSize(.small)
                } else {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 12, weight: .semibold))
                }
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
            .help("重新解析交易与余额")
        }
    }

    private var quickPasteBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "doc.on.clipboard")
                .font(.system(size: 12.5))
                .foregroundStyle(Color.accentColor)
            TextField("粘贴任意 CA、TxHash 或浏览器链接，自动识别链与路由…", text: $vm.quickPasteText)
                .textFieldStyle(.plain)
                .font(.system(size: 12.5, design: .monospaced))
                .onSubmit {
                    vm.applyQuickPaste(vm.quickPasteText)
                }
                .onChange(of: vm.quickPasteText) { _, newValue in
                    let trimmed = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
                    if trimmed.hasPrefix("0x") && (trimmed.count == 42 || trimmed.count == 66)
                        || trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
                        vm.applyQuickPaste(trimmed)
                    }
                }
            if !vm.quickPasteText.isEmpty {
                Button {
                    vm.quickPasteText = ""
                    vm.manualToken = ""
                    vm.manualTxHash = ""
                    vm.triggerAnalyze()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
            Button("粘贴并解析") {
                if let str = NSPasteboard.general.string(forType: .string)?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !str.isEmpty {
                    vm.applyQuickPaste(str)
                } else if !vm.quickPasteText.isEmpty {
                    vm.applyQuickPaste(vm.quickPasteText)
                } else {
                    appState.showToast("剪贴板为空")
                }
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.small)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .stroke(Color.accentColor.opacity(0.32), lineWidth: 1)
        )
    }

    private var statusBar: some View {
        HStack(spacing: 8) {
            SimulationBadge(state: vm.analysisState)

            if vm.canSwitchToOuterFallback {
                Button {
                    vm.switchRoute(.outerDex, preserveToken: true)
                } label: {
                    Label("切外盘兑换", systemImage: "arrow.triangle.2.circlepath")
                        .font(.system(size: 11, weight: .semibold))
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            }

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
                    Text(vaultStatus.isReady ? "钱包就绪" : "配置钱包")
                        .font(.system(size: 11.5, weight: .medium))
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(Color.primary.opacity(0.06), in: Capsule())
            }
            .buttonStyle(.plain)
        }
    }

    private var metricsGrid: some View {
        LazyVGrid(
            columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 4),
            spacing: 8
        ) {
            MetricTile(
                label: "解析方式",
                value: vm.snapshot?.methodLabel.ifEmpty("—") ?? (vm.isAnalyzing ? "解析中…" : "—")
            )
            MetricTile(
                label: "Token CA",
                value: vm.effectiveTokenAddress.isEmpty ? "未识别" : AlertTextParser.abbreviate(vm.effectiveTokenAddress),
                monospace: !vm.effectiveTokenAddress.isEmpty,
                copyValue: vm.effectiveTokenAddress.isEmpty ? nil : vm.effectiveTokenAddress,
                onCopied: { appState.showToast("已复制 Token CA") }
            )
            MetricTile(
                label: vm.routeMode == .innerCurve ? "原玩家买额" : "实时参考报价",
                value: vm.routeMode == .innerCurve
                    ? (vm.snapshot?.originalSpendDisplay ?? "—")
                    : vm.quoteDisplay
            )
            MetricTile(
                label: vm.side == .sell ? "代币持仓余额" : "钱包余额",
                value: vm.balanceDisplay
            )
        }
    }

    @ViewBuilder
    private var manualInputsSection: some View {
        if !vm.standaloneMode && item?.trade != nil {
            Toggle("覆盖为手动输入 CA / TxHash", isOn: $vm.useManualInput)
                .font(.system(size: 11.5))
                .foregroundStyle(.secondary)
                .onChange(of: vm.useManualInput) { _, _ in vm.triggerAnalyze() }
        }

        if vm.shouldShowManualInputs {
            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    TextField(
                        vm.selectedChain == .solana ? "代币 Mint" : vm.routeMode == .innerCurve ? "代币合约 CA（可留空，由原交易自动推导）" : "代币合约 CA（0x...）",
                        text: $vm.manualToken
                    )
                    .textFieldStyle(.roundedBorder)
                    .font(.system(size: 12, design: .monospaced))
                    .onChange(of: vm.manualToken) { _, _ in vm.triggerAnalyze() }

                    if vm.detectedInputs.tokenAddresses.count > 1 || (vm.manualToken.isEmpty && !vm.detectedInputs.tokenAddresses.isEmpty) {
                        Menu("选择地址") {
                            ForEach(vm.detectedInputs.tokenAddresses, id: \.self) { address in
                                Button(AlertTextParser.abbreviate(address, head: 10, tail: 8)) {
                                    vm.manualToken = address
                                }
                            }
                        }
                        .controlSize(.small)
                    }
                }

                if vm.routeMode == .innerCurve {
                    HStack(spacing: 8) {
                        TextField(vm.selectedChain == .solana ? "来源交易签名" : "来源交易 TxHash（0x...）", text: $vm.manualTxHash)
                            .textFieldStyle(.roundedBorder)
                            .font(.system(size: 12, design: .monospaced))
                            .onChange(of: vm.manualTxHash) { _, _ in vm.triggerAnalyze() }

                        if vm.detectedInputs.transactionHashes.count > 1 {
                            Menu("选择交易") {
                                ForEach(vm.detectedInputs.transactionHashes, id: \.self) { hash in
                                    Button(AlertTextParser.abbreviate(hash, head: 10, tail: 8)) {
                                        vm.manualTxHash = hash
                                    }
                                }
                            }
                            .controlSize(.small)
                        }
                    }
                }
            }
        }
    }

    private var outerRoutingSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Text("外盘路由")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.secondary)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 5) {
                        ForEach(OuterDexProvider.allCases) { provider in
                            let active = vm.outerProvider == provider
                            Button {
                                vm.selectOuterProvider(provider)
                            } label: {
                                HStack(spacing: 4) {
                                    Text(provider.shortLabel)
                                        .font(.system(size: 11, weight: active ? .bold : .medium))
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(
                                    active ? Color.accentColor.opacity(0.18) : Color.primary.opacity(0.05),
                                    in: RoundedRectangle(cornerRadius: 7, style: .continuous)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                                        .stroke(active ? Color.accentColor.opacity(0.6) : Color.clear, lineWidth: 1)
                                )
                                .foregroundStyle(active ? Color.accentColor : .primary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            VStack(spacing: 4) {
                ForEach(vm.outerQuoteCandidates) { candidate in
                    let isLocked = vm.outerProvider == candidate.provider
                    let isActiveInAuto = vm.outerProvider == .autoBest && candidate.isRecommended
                    let highlighted = isLocked || isActiveInAuto
                    Button {
                        vm.selectOuterProvider(candidate.provider)
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: highlighted ? "checkmark.circle.fill" : "circle")
                                .font(.system(size: 11))
                                .foregroundStyle(highlighted ? Color.accentColor : .secondary)

                            Text(candidate.venueLabel)
                                .font(.system(size: 11.5, weight: highlighted ? .semibold : .medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)

                            Text(candidate.feeTag)
                                .font(.system(size: 9.5, weight: .semibold))
                                .padding(.horizontal, 5)
                                .padding(.vertical, 1.5)
                                .background(
                                    (candidate.provider == .nativeDex ? Color.green : candidate.isAvailable ? Color.accentColor : Color.secondary).opacity(0.14),
                                    in: Capsule()
                                )
                                .foregroundStyle(candidate.provider == .nativeDex ? Color(red: 0.14, green: 0.68, blue: 0.38) : candidate.isAvailable ? Color.accentColor : .secondary)

                            Spacer(minLength: 6)

                            Text(candidate.outputDisplay)
                                .font(.system(size: 11, design: candidate.isAvailable ? .monospaced : .default))
                                .foregroundStyle(candidate.isAvailable ? .primary : .secondary)
                                .lineLimit(1)
                                .truncationMode(.middle)
                                .help(candidate.outputDisplay)
                        }
                        .padding(.horizontal, 9)
                        .padding(.vertical, 6)
                        .background(
                            highlighted ? Color.accentColor.opacity(0.09) : Color.primary.opacity(0.035),
                            in: RoundedRectangle(cornerRadius: 8, style: .continuous)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .stroke(highlighted ? Color.accentColor.opacity(0.35) : Color.clear, lineWidth: 1)
                        )
                    }
                    .buttonStyle(.plain)
                }
            }

            Text("报价未折算 Gas 或转账税。KyberSwap 100% 滑点的链上最低输出为 1 个最小单位。")
                .font(.system(size: 10.5))
                .foregroundStyle(.secondary)
        }
        .padding(10)
        .background(Color.primary.opacity(0.025), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(Color.primary.opacity(0.07), lineWidth: 1)
        )
    }

    private var tradeControlsBar: some View {
        HStack(spacing: 8) {
            Picker("", selection: Binding(
                get: { vm.side },
                set: { vm.switchSide($0) }
            )) {
                Text("买入").tag(TradeSide.buy)
                Text("卖出").tag(TradeSide.sell)
            }
            .pickerStyle(.segmented)
            .frame(width: 120)

            Spacer()

            Menu {
                ForEach(ApprovalMode.allCases) { mode in
                    Button {
                        appState.updateQuickApprovalPolicy(
                            mode: mode,
                            preApproveAfterBuy: appState.config.trade.resolvedPreApproveAfterBuy
                        )
                    } label: {
                        HStack {
                            Text(mode.label)
                            if appState.config.trade.resolvedApprovalMode == mode {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
                Divider()
                Button {
                    appState.updateQuickApprovalPolicy(
                        mode: appState.config.trade.resolvedApprovalMode,
                        preApproveAfterBuy: !appState.config.trade.resolvedPreApproveAfterBuy
                    )
                } label: {
                    HStack {
                        Text("买入后自动预授权（抢卖提速）")
                        if appState.config.trade.resolvedPreApproveAfterBuy {
                            Image(systemName: "checkmark")
                        }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: appState.config.trade.resolvedPreApproveAfterBuy ? "checkmark.shield.fill" : "checkmark.shield")
                        .font(.system(size: 10.5))
                    Text(appState.config.trade.resolvedApprovalMode.shortLabel)
                        .font(.system(size: 11, weight: .medium))
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 7))
            }
            .menuStyle(.borderlessButton)
            .fixedSize()
            .help("ERC-20 授权策略；买入确认且到账核实后才尝试预授权")

            Menu {
                ForEach(SlippagePreset.allCases) { preset in
                    Button {
                        vm.setSlippage(preset)
                    } label: {
                        HStack {
                            Text(preset.label)
                            if preset == vm.slippage { Image(systemName: "checkmark") }
                        }
                    }
                }
            } label: {
                Label(vm.slippage.shortLabel, systemImage: "slider.horizontal.3")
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
                        vm.setGas(preset)
                    } label: {
                        HStack {
                            Text(preset.label)
                            if preset == vm.gasPreset { Image(systemName: "checkmark") }
                        }
                    }
                }
            } label: {
                Label(vm.gasPreset.label, systemImage: "flame")
                    .font(.system(size: 11.5, weight: .medium))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 7))
            }
            .menuStyle(.borderlessButton)
            .fixedSize()
        }
    }

    @ViewBuilder
    private var actionArea: some View {
        if vm.side == .buy {
            if vm.routeMode == .outerDex && vm.quoteDisplay != "—" {
                Text(vm.quoteDisplay)
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.accentColor.opacity(0.08), in: RoundedRectangle(cornerRadius: 8))
            }
            if !vm.paymentToken.isEmpty {
                Text(vm.hasPaymentAssetAmounts ? "已使用该付款代币专属快捷档位" : "未设置该代币专属档位，沿用默认档位数值（单位：\(vm.paymentSymbol)）")
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
            }

            HStack(spacing: 8) {
                ForEach(Array(vm.activeQuickAmounts.enumerated()), id: \.offset) { _, amt in
                    let selected = vm.trimmedAmount == amt
                    Button {
                        vm.selectQuickAmount(amt)
                    } label: {
                        Text("\(amt) \(vm.paymentSymbol)")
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
                    .disabled(!vm.canStartAnalysis || vm.paymentContext == nil)
                }
            }

            HStack(spacing: 10) {
                HStack(spacing: 6) {
                    TextField("自定义金额", text: $vm.amountText)
                        .textFieldStyle(.plain)
                        .font(.system(size: 13.5, weight: .semibold, design: .monospaced))
                    Text(vm.paymentSymbol)
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 11)
                .padding(.vertical, 8)
                .frame(width: 175)
                .background(Color(nsColor: .textBackgroundColor), in: RoundedRectangle(cornerRadius: 9))
                .overlay(
                    RoundedRectangle(cornerRadius: 9)
                        .stroke(Color.primary.opacity(0.12), lineWidth: 1)
                )

                Button {
                    vm.handleActionTap()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: appState.config.trade.oneClickInstantSend ? "bolt.fill" : "paperplane.fill")
                        Text(vm.primaryBuyButtonLabel)
                            .font(.system(size: 13.5, weight: .bold))
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 4)
                }
                .buttonStyle(.borderedProminent)
                .tint(Color(red: 0.14, green: 0.68, blue: 0.38))
                .disabled(!vm.canExecute)
            }
        } else {
            if vm.routeMode == .outerDex && vm.quoteDisplay != "—" {
                Text(vm.quoteDisplay)
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.orange.opacity(0.08), in: RoundedRectangle(cornerRadius: 8))
            }

            HStack(spacing: 8) {
                ForEach(vm.sellPercents, id: \.self) { pct in
                    let selected = vm.sellPercentText == pct
                    Button {
                        vm.sellPercentText = pct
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
                vm.handleActionTap()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "arrow.down.right.circle.fill")
                    Text("卖出 \(vm.sellPercentText)")
                        .font(.system(size: 13.5, weight: .bold))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 4)
            }
            .buttonStyle(.borderedProminent)
            .tint(Color(red: 0.90, green: 0.36, blue: 0.22))
            .disabled(!vm.canExecute)
        }
    }

    @ViewBuilder
    private var executionsSection: some View {
        if !vm.executions.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(vm.executions.prefix(6)) { execution in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(execution.description)
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(.secondary)
                        ExecutionFeedbackBanner(
                            status: execution.status,
                            chainId: execution.chainId ?? vm.activeChainId,
                            isReplacing: {
                                if case .submitted(let h, _) = execution.status { return vm.replacingTxHash == h }
                                return false
                            }(),
                            onFeedback: { appState.showToast($0) },
                            onRefreshReceipt: { cid, hash in
                                vm.refreshExecutionStatus(recordID: execution.id, chainId: cid, txHash: hash)
                            },
                            onSpeedUp: { cid, hash in
                                vm.speedUpExecution(chainId: cid, txHash: hash)
                            },
                            onCancelTx: { cid, hash in
                                vm.cancelExecution(chainId: cid, txHash: hash)
                            }
                        )
                    }
                }
            }
        }
    }

    private var advancedInspector: some View {
        DisclosureGroup(isExpanded: $vm.showAdvanced) {
            VStack(alignment: .leading, spacing: 10) {
                Text("来源 TxHash：\(vm.effectiveTxHash.ifEmpty("未识别"))")
                    .font(.system(size: 11.5, design: .monospaced))
                    .textSelection(.enabled)

                HStack {
                    TextField("广播状态未知的交易哈希（核查/解除阻塞）", text: $vm.unresolvedHash)
                        .textFieldStyle(.roundedBorder)
                        .font(.system(size: 11.5, design: .monospaced))
                        .onChange(of: vm.unresolvedHash) { _, _ in vm.unresolvedResult = nil }
                    Button("核查未决") {
                        vm.inspectUnresolvedTx()
                    }
                    .controlSize(.small)
                    if vm.unresolvedResult?.canRelease == true {
                        Button("解除阻塞") {
                            vm.showReleaseConfirm = true
                        }
                        .controlSize(.small)
                        .tint(.red)
                    }
                }
                if let result = vm.unresolvedResult {
                    Text(result.summary)
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                        .textSelection(.enabled)
                }

                if let snap = vm.snapshot {
                    HStack(spacing: 16) {
                        Text("目标合约：\(snap.targetContract.ifEmpty("—"))")
                            .font(.system(size: 11.5, design: .monospaced))
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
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
                                        .frame(width: 115, alignment: .leading)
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
            Text("解析参数对照、Calldata 与阻塞核查")
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.secondary)
        }
    }
}

private struct MetricTile: View {
    let label: String
    let value: String
    var monospace: Bool = false
    var copyValue: String? = nil
    var onCopied: (() -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 4) {
                Text(label)
                    .font(.system(size: 10.5))
                    .foregroundStyle(.secondary)
                if copyValue != nil {
                    Image(systemName: "doc.on.doc")
                        .font(.system(size: 9))
                        .foregroundStyle(.secondary)
                }
            }
            Text(value)
                .font(monospace ? .system(size: 12, weight: .semibold, design: .monospaced) : .system(size: 12, weight: .semibold))
                .lineLimit(1)
                .truncationMode(.middle)
                .help(copyValue ?? value)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 9)
        .padding(.vertical, 7)
        .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
        .contentShape(Rectangle())
        .onTapGesture {
            if let copyValue {
                MacSystemActions.copyToPasteboard(copyValue)
                onCopied?()
            }
        }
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
    let chainId: Int?
    let isReplacing: Bool
    let onFeedback: (String) -> Void
    let onRefreshReceipt: (Int, String) -> Void
    let onSpeedUp: (Int, String) -> Void
    let onCancelTx: (Int, String) -> Void

    var body: some View {
        switch status {
        case .idle:
            EmptyView()
        case .submitting:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("正在模拟并提交交易…")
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

        case .submitted(let txHash, let url), .confirmed(let txHash, let url), .confirmedWithNotice(let txHash, let url, _):
            let isConfirmed: Bool = {
                if case .confirmed = status { return true }
                if case .confirmedWithNotice = status { return true }
                return false
            }()
            HStack(spacing: 8) {
                Image(systemName: isConfirmed ? "checkmark.circle.fill" : "paperplane.circle.fill")
                    .foregroundStyle(isConfirmed ? .green : .orange)
                VStack(alignment: .leading, spacing: 2) {
                    Text(isConfirmed ? "交易已上链确认" : "交易已广播 · 等待确认")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(isConfirmed ? .green : .orange)
                    Text(AlertTextParser.abbreviate(txHash, head: 10, tail: 8))
                        .font(.system(size: 11.5, design: .monospaced))
                    if case .confirmedWithNotice(_, _, let notice) = status {
                        Text(notice).font(.system(size: 11)).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if !isConfirmed, let cid = chainId {
                    Button("查回执") { onRefreshReceipt(cid, txHash) }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                    Button("加速") { onSpeedUp(cid, txHash) }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                        .disabled(isReplacing)
                    Button("取消") { onCancelTx(cid, txHash) }
                        .buttonStyle(.bordered)
                        .controlSize(.mini)
                        .tint(.red)
                        .disabled(isReplacing)
                }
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
            .background((isConfirmed ? Color.green : Color.orange).opacity(0.12), in: RoundedRectangle(cornerRadius: 10))

        case .failed(let reason):
            HStack(spacing: 8) {
                Image(systemName: "xmark.octagon.fill")
                    .foregroundStyle(.red)
                Text("发送失败：\(reason)")
                    .font(.system(size: 12))
                    .foregroundStyle(.red)
                    .textSelection(.enabled)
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
