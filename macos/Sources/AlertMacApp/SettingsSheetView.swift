import AlertCore
import AppKit
import SwiftUI

enum SettingsTabSection: String, CaseIterable, Identifiable {
    case connection
    case trading

    var id: String { rawValue }

    var label: String {
        switch self {
        case .connection: return "连接与通知"
        case .trading: return "交易与钱包"
        }
    }
}

private enum OkxProxyMode: String, CaseIterable, Identifiable {
    case direct
    case local10808
    case custom

    var id: String { rawValue }

    var label: String {
        switch self {
        case .direct: return "直连"
        case .local10808: return "本地 10808"
        case .custom: return "自定义代理"
        }
    }
}

struct SettingsSheetView: View {
    @ObservedObject var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @State private var activeTab: SettingsTabSection = .connection

    // Connection & Notification state
    @State private var mqttBroker = ""
    @State private var mqttUsername = ""
    @State private var mqttPassword = ""
    @State private var clearMqttPassword = false
    @State private var deviceId = ""
    @State private var hmacSecret = ""
    @State private var serverBaseUrl = ""
    @State private var notificationsEnabled = true
    @State private var soundEnabled = true
    @State private var showPassword = false
    @State private var showHmac = false
    @State private var checkingHealth = false
    @State private var healthResult: ServerHealthResult?

    // Trading & Wallet state
    @State private var tradeDraft = TradeSettings()
    @State private var editingChain: TradeChain = .bsc
    @State private var editingRpcUrl = ""
    @State private var editingAmountsText = ""

    // OKX proxy state
    @State private var okxProxyMode: OkxProxyMode = .local10808
    @State private var okxCustomProxy = ""

    // Custom EVM chain state
    @State private var customEditingID: Int?
    @State private var customIDText = ""
    @State private var customName = ""
    @State private var customSymbol = ""
    @State private var customDecimals = "18"
    @State private var customRPCs = ""
    @State private var customAmounts = ""
    @State private var customError = ""

    // Payment asset quick amounts state
    @State private var assetSelectedChainID: Int = 56
    @State private var assetAddress = ""
    @State private var assetAmounts = ""
    @State private var assetError = ""

    private var evmBuiltInChains: [TradeChain] {
        TradeChain.allCases.filter { $0 != .custom }
    }

    private var allSelectableChainChoices: [(id: Int, label: String)] {
        var rows: [(Int, String)] = evmBuiltInChains.compactMap { c in
            guard let id = c.chainId else { return nil }
            return (id, "\(c.displayName) (\(id))")
        }
        for custom in tradeDraft.customChains ?? [] {
            rows.append((custom.chainId, "\(custom.name) (\(custom.chainId))"))
        }
        return rows
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                HStack(spacing: 8) {
                    Text("Alert · Mac 设置")
                        .font(.system(size: 16, weight: .bold))
                    Text("v\(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "dev")")
                        .font(.system(size: 11, weight: .medium, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color.secondary.opacity(0.12), in: Capsule())
                }
                Spacer()
                Picker("", selection: $activeTab) {
                    ForEach(SettingsTabSection.allCases) { tab in
                        Text(tab.label).tag(tab)
                    }
                }
                .pickerStyle(.segmented)
                .frame(width: 220)
                Spacer()
                Button("关闭") { dismiss() }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 14)

            Divider()

            ScrollView {
                if activeTab == .connection {
                    connectionSection
                } else {
                    tradingSection
                }
            }

            Divider()

            HStack {
                if activeTab == .trading {
                    let status = VaultDirectoryStatus.inspect(directory: effectiveVaultDirectory)
                    HStack(spacing: 6) {
                        Circle()
                            .fill(status.isReady ? Color.green : Color.orange)
                            .frame(width: 7, height: 7)
                        Text(status.label)
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer()
                Button("取消") { dismiss() }
                Button("保存并应用") {
                    guard commitCustomDraft(allowEmpty: true) else { activeTab = .trading; return }
                    guard commitAssetDraft(allowEmpty: true) else { activeTab = .trading; return }
                    commitChainDraft(for: editingChain)
                    syncOkxProxyToDraft()
                    appState.saveSettings(
                        mqttBroker: mqttBroker,
                        mqttUsername: mqttUsername,
                        mqttPassword: mqttPassword.isEmpty ? nil : mqttPassword,
                        clearMqttPassword: clearMqttPassword,
                        deviceId: deviceId,
                        hmacSecret: hmacSecret.isEmpty ? nil : hmacSecret,
                        serverBaseUrl: serverBaseUrl,
                        notificationsEnabled: notificationsEnabled,
                        soundEnabled: soundEnabled
                    )
                    appState.saveTradeSettings(tradeDraft)
                    dismiss()
                }
                .buttonStyle(.borderedProminent)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .frame(width: 620, height: 680)
        .onAppear {
            activeTab = appState.settingsInitialTab
            mqttBroker = appState.config.mqttBroker
            mqttUsername = appState.config.mqttUsername
            deviceId = appState.config.deviceId
            serverBaseUrl = appState.config.serverBaseUrl
            notificationsEnabled = appState.config.notificationsEnabled
            soundEnabled = appState.config.soundEnabled
            tradeDraft = appState.config.trade
            loadChainDraft(for: editingChain)
            loadOkxProxyFromDraft()
            Task { await appState.refreshNotificationAuth() }
        }
    }

    // MARK: - Connection & Notification Tab

    private var connectionSection: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("密码与 HMAC 密钥以 0600 权限 AES-256-GCM 加密保存在本机（重编更新 App 无需重复输密码）。Mac 端仅只读订阅 MQTT，绝不向服务端发送 ACK。")
                .font(.system(size: 12))
                .foregroundStyle(.secondary)

            GroupBox("MQTT 与验签配置") {
                VStack(alignment: .leading, spacing: 10) {
                    LabeledField("MQTT 代理地址", placeholder: "mqtts://broker.example:8883 或 mqtt://...", text: $mqttBroker)
                    LabeledField("MQTT 用户名（可选）", placeholder: "可选", text: $mqttUsername)
                    SecretInputRow(
                        label: "MQTT 密码（留空保持不变）",
                        placeholder: appState.hasMqttPassword ? "已加密保存（留空不变）" : "可选",
                        text: $mqttPassword,
                        reveal: $showPassword
                    )
                    if appState.hasMqttPassword {
                        Toggle("保存时清除已存储的 MQTT 密码", isOn: $clearMqttPassword)
                            .font(.system(size: 12))
                    }
                    LabeledField("设备 ID（与手机一致）", placeholder: "必填", text: $deviceId)
                    SecretInputRow(
                        label: "设备 HMAC 密钥（留空保持不变）",
                        placeholder: appState.hasHmacSecret ? "已加密保存（留空不变）" : "必填，与服务端 DEVICE_HMAC_SECRET 一致",
                        text: $hmacSecret,
                        reveal: $showHmac
                    )
                    LabeledField("服务端地址（可选，仅用于 /health 探测）", placeholder: "https://your-server.example", text: $serverBaseUrl)
                }
                .padding(8)
            }

            GroupBox("通知与启动") {
                VStack(alignment: .leading, spacing: 10) {
                    Toggle("启用 macOS 系统桌面通知横幅", isOn: $notificationsEnabled)
                    Toggle("轻提示音（仅短促提示一声，无持续响铃）", isOn: $soundEnabled)
                    Toggle(
                        "登录 Mac 时自动启动",
                        isOn: Binding(
                            get: { appState.launchAtLogin },
                            set: { appState.setLaunchAtLogin($0) }
                        )
                    )

                    if appState.notificationAuth != .authorized {
                        HStack {
                            Text("系统通知权限尚未开启")
                                .font(.system(size: 12))
                                .foregroundStyle(.orange)
                            Spacer()
                            Button("请求通知权限") {
                                appState.requestNotificationPermission()
                            }
                            .controlSize(.small)
                        }
                    }
                }
                .padding(8)
            }

            GroupBox("诊断与本地测试") {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 8) {
                        Button {
                            guard !checkingHealth else { return }
                            checkingHealth = true
                            Task {
                                let target = serverBaseUrl.isEmpty ? appState.config.serverBaseUrl : serverBaseUrl
                                healthResult = await ServerHealthChecker.check(serverBaseUrl: target)
                                checkingHealth = false
                            }
                        } label: {
                            if checkingHealth {
                                ProgressView().controlSize(.small)
                            } else {
                                Label("检测服务端 /health", systemImage: "network")
                            }
                        }
                        .buttonStyle(.bordered)

                        Button("本地测试 Warning") {
                            appState.sendLocalTest(level: .warning)
                        }
                        .buttonStyle(.bordered)

                        Button("本地测试 Urgent") {
                            appState.sendLocalTest(level: .urgent)
                        }
                        .buttonStyle(.bordered)
                    }

                    if let res = healthResult {
                        HStack(spacing: 8) {
                            Image(systemName: res.reachable ? "checkmark.circle.fill" : "xmark.octagon.fill")
                                .foregroundStyle(res.reachable ? .green : .red)
                            if res.reachable {
                                Text("可达 (\(res.latencyMs)ms) · Broker MQTT: \(res.mqttConnected ? "已连接" : "未连接") · 待确认: \(res.pendingAlerts) 条")
                                    .font(.system(size: 12))
                            } else {
                                Text("不可达：\(res.error)")
                                    .font(.system(size: 12))
                                    .foregroundStyle(.red)
                            }
                        }
                        .padding(8)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(
                            (res.reachable ? Color.green : Color.red).opacity(0.12),
                            in: RoundedRectangle(cornerRadius: 8)
                        )
                    }
                }
                .padding(8)
            }
        }
        .padding(20)
    }

    // MARK: - Trading & Wallet Tab

    private var tradingSection: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("支持 EVM 内盘跟买/卖出、历史 ABI 自动推断与 OKX 外盘聚合买卖。所有交易均在本地 Worker 模拟并签名，私钥不出本机。")
                .font(.system(size: 12))
                .foregroundStyle(.secondary)

            GroupBox("面板与钱包来源") {
                VStack(alignment: .leading, spacing: 12) {
                    Toggle("在告警详情页显示「⚡ 快捷交易」卡片", isOn: $tradeDraft.enabled)

                    VStack(alignment: .leading, spacing: 6) {
                        Text("WalletVault 私有目录路径（包含 .unlock.key 与 wallets.enc.json）")
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundStyle(.secondary)
                        HStack(spacing: 8) {
                            TextField("~/projects/tttbot/WalletVault/private", text: $tradeDraft.walletVaultDirectory)
                                .textFieldStyle(.roundedBorder)
                                .font(.system(size: 12, design: .monospaced))
                            Button("选择目录…") {
                                pickWalletVaultDirectory()
                            }
                            .buttonStyle(.bordered)
                        }

                        let status = VaultDirectoryStatus.inspect(directory: effectiveVaultDirectory)
                        HStack(spacing: 6) {
                            Image(systemName: status.isReady ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                                .foregroundStyle(status.isReady ? .green : .orange)
                                .font(.system(size: 12))
                            Text(status.label)
                                .font(.system(size: 11.5))
                                .foregroundStyle(status.isReady ? .green : .orange)
                        }
                    }
                }
                .padding(8)
            }

            GroupBox("下单交互与默认策略") {
                VStack(alignment: .leading, spacing: 10) {
                    Toggle("点击快捷金额 / 买入按钮免弹窗极速发送（仍先模拟）", isOn: $tradeDraft.oneClickInstantSend)
                    Toggle("收到结构化交易通知时后台自动预解析", isOn: $tradeDraft.autoPrefetchOnAlert)

                    HStack(spacing: 16) {
                        Picker("默认滑点", selection: $tradeDraft.defaultSlippage) {
                            ForEach(SlippagePreset.allCases) { p in
                                Text(p.label).tag(p)
                            }
                        }
                        Picker("默认 Gas", selection: $tradeDraft.defaultGas) {
                            ForEach(GasPreset.allCases) { g in
                                Text(g.label).tag(g)
                            }
                        }
                    }

                    Divider()

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("ERC-20 授权模式")
                                .font(.system(size: 11.5, weight: .medium))
                                .foregroundStyle(.secondary)
                        }
                        Picker("", selection: Binding(
                            get: { tradeDraft.resolvedApprovalMode },
                            set: { tradeDraft.approvalMode = $0 }
                        )) {
                            ForEach(ApprovalMode.allCases) { mode in
                                Text(mode.label).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)
                    }

                    Toggle("买入确认且到账核实后预授权卖出合约", isOn: Binding(
                        get: { tradeDraft.resolvedPreApproveAfterBuy },
                        set: { tradeDraft.preApproveAfterBuy = $0 }
                    ))
                    Text("无限授权允许合约在额度内使用代币。买入等待超时或到账未核实时不会自动预授权。")
                        .font(.system(size: 11)).foregroundStyle(.secondary)
                }
                .padding(8)
            }

            GroupBox("外盘 DEX 路由与聚合器") {
                VStack(alignment: .leading, spacing: 12) {
                    HStack(spacing: 14) {
                        Picker("默认路由策略", selection: Binding(
                            get: { tradeDraft.resolvedOuterProvider },
                            set: { tradeDraft.defaultOuterProvider = $0 }
                        )) {
                            ForEach(OuterDexProvider.allCases) { provider in
                                Text(provider.label).tag(provider)
                            }
                        }

                        Picker("原生优先容差", selection: Binding(
                            get: { tradeDraft.resolvedNativeDexToleranceBps },
                            set: { tradeDraft.nativeDexToleranceBps = $0 }
                        )) {
                            Text("0%（严格最高价）").tag(0)
                            Text("0.3%（推荐）").tag(30)
                            Text("0.5%").tag(50)
                            Text("1.0%").tag(100)
                        }
                        .frame(width: 210)
                    }

                    Toggle("KyberSwap 参与自动比价", isOn: Binding(
                        get: { tradeDraft.resolvedKyberSwapEnabled },
                        set: { tradeDraft.kyberSwapEnabled = $0 }
                    ))

                    VStack(alignment: .leading, spacing: 5) {
                        HStack {
                            Text("原生链上 DEX 直连清单")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(.secondary)
                            Spacer()
                            Text("V2/V3 支持最多一跳中转；V3 通常不支持转账税")
                                .font(.system(size: 10.5))
                                .foregroundStyle(.secondary)
                        }
                        ForEach(NativeDexCatalogEntry.defaults) { entry in
                            HStack(spacing: 8) {
                                Text(entry.chainName)
                                    .font(.system(size: 11, weight: .bold))
                                    .frame(width: 68, alignment: .leading)
                                Text(entry.venues)
                                    .font(.system(size: 11.5, weight: .medium))
                                Spacer()
                                Text("中转：\(entry.bridgeTokens)")
                                    .font(.system(size: 10.5))
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 5)
                            .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 7))
                        }
                    }

                    Divider()

                    VStack(alignment: .leading, spacing: 4) {
                        Text("OKX 兜底聚合凭据 .env 文件路径（读取 OKX_API_KEY / OKX_SECRET_KEY / OKX_PASSPHRASE）")
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundStyle(.secondary)
                        HStack(spacing: 8) {
                            TextField("~/projects/tttbot/.env", text: Binding(
                                get: { tradeDraft.outerCredentialsFile ?? "" },
                                set: { tradeDraft.outerCredentialsFile = $0 }
                            ))
                            .textFieldStyle(.roundedBorder)
                            .font(.system(size: 12, design: .monospaced))

                            Button("选择文件…") {
                                pickOkxCredentialsFile()
                            }
                            .buttonStyle(.bordered)
                        }
                        let okxStatus = OkxCredentialsStatus.inspect(file: tradeDraft.outerCredentialsFile)
                        HStack(spacing: 6) {
                            Image(systemName: okxStatus.isReady ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                                .foregroundStyle(okxStatus.isReady ? .green : .orange)
                                .font(.system(size: 11.5))
                            Text(okxStatus.label)
                                .font(.system(size: 11.5))
                                .foregroundStyle(okxStatus.isReady ? .green : .orange)
                        }
                        Text("Solana 外盘：在同一凭据文件配置 JUPITER_API_KEY")
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text("聚合器请求代理方式（OKX / KyberSwap 共用）")
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundStyle(.secondary)
                        Picker("", selection: $okxProxyMode) {
                            ForEach(OkxProxyMode.allCases) { mode in
                                Text(mode.label).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)
                        .onChange(of: okxProxyMode) { _, _ in syncOkxProxyToDraft() }

                        if okxProxyMode == .custom {
                            TextField("http://127.0.0.1:7890 或 socks5://...", text: $okxCustomProxy)
                                .textFieldStyle(.roundedBorder)
                                .font(.system(size: 12, design: .monospaced))
                                .onChange(of: okxCustomProxy) { _, _ in syncOkxProxyToDraft() }
                        }
                    }
                }
                .padding(8)
            }

            GroupBox("内置 EVM 链 RPC 与快捷金额档位") {
                VStack(alignment: .leading, spacing: 10) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(evmBuiltInChains) { chain in
                                let active = editingChain == chain
                                Button {
                                    commitChainDraft(for: editingChain)
                                    editingChain = chain
                                    loadChainDraft(for: chain)
                                } label: {
                                    Text(chain.displayName)
                                        .font(.system(size: 12, weight: active ? .semibold : .medium))
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(
                                            active ? Color.accentColor.opacity(0.18) : Color.primary.opacity(0.06),
                                            in: RoundedRectangle(cornerRadius: 8)
                                        )
                                        .foregroundStyle(active ? Color.accentColor : Color.primary)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    LabeledField(
                        "\(editingChain.displayName) RPC 地址（逗号分隔；留空沿用 runtime.json）",
                        placeholder: "https://..., https://...",
                        text: $editingRpcUrl
                    )
                    LabeledField(
                        "\(editingChain.displayName) 快捷买入档位（\(editingChain.nativeSymbol)，逗号分隔）",
                        placeholder: editingChain.defaultQuickAmounts.joined(separator: ", "),
                        text: $editingAmountsText
                    )
                }
                .padding(8)
            }

            GroupBox("自定义 EVM 链") {
                VStack(alignment: .leading, spacing: 10) {
                    if let customs = tradeDraft.customChains, !customs.isEmpty {
                        VStack(spacing: 6) {
                            ForEach(customs) { chain in
                                HStack(spacing: 8) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("\(chain.name) · Chain ID \(chain.chainId) · \(chain.nativeSymbol)")
                                            .font(.system(size: 12, weight: .semibold))
                                        Text("档位：\(chain.quickAmounts.joined(separator: ", "))")
                                            .font(.system(size: 11))
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Button(customEditingID == chain.chainId ? "编辑中" : "编辑") {
                                        loadCustomDraft(chain)
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.mini)

                                    Button(role: .destructive) {
                                        tradeDraft.customChains?.removeAll { $0.chainId == chain.chainId }
                                        if customEditingID == chain.chainId { clearCustomDraft() }
                                    } label: {
                                        Image(systemName: "trash")
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.mini)
                                    .help("删除此自定义链")
                                }
                                .padding(8)
                                .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 8))
                            }
                        }
                    }

                    HStack {
                        Text(customEditingID == nil ? "新增自定义链" : "编辑 Chain ID \(customEditingID!)")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        if customEditingID != nil {
                            Button("取消编辑") { clearCustomDraft() }
                                .buttonStyle(.borderless)
                                .font(.system(size: 11.5))
                        }
                    }

                    HStack {
                        LabeledField("Chain ID", placeholder: "正整数", text: $customIDText)
                        LabeledField("名称", placeholder: "链名称", text: $customName)
                        LabeledField("原生币符号", placeholder: "ETH", text: $customSymbol)
                        LabeledField("精度", placeholder: "18", text: $customDecimals)
                            .frame(width: 72)
                    }
                    LabeledField("RPC 地址（多个 HTTPS 地址用逗号分隔）", placeholder: "https://..., https://...", text: $customRPCs)
                    LabeledField("快捷买入金额（逗号分隔）", placeholder: "0.01, 0.05, 0.1", text: $customAmounts)
                    if !customError.isEmpty {
                        Text(customError).font(.system(size: 11.5)).foregroundStyle(.red)
                    }
                    HStack {
                        Button(customEditingID == nil ? "添加自定义链" : "更新此链") {
                            if commitCustomDraft(allowEmpty: false) {
                                clearCustomDraft()
                            }
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        Text("也可直接填完后点右下角「保存并应用」一并保存")
                            .font(.system(size: 11))
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(8)
            }

            GroupBox("付款代币专属快捷金额（如 USDC / USDT / USD1）") {
                VStack(alignment: .leading, spacing: 10) {
                    let saved = tradeDraft.savedPaymentAssetAmounts
                    if !saved.isEmpty {
                        VStack(spacing: 6) {
                            ForEach(saved) { entry in
                                HStack(spacing: 8) {
                                    Text(entry.chainName)
                                        .font(.system(size: 11, weight: .semibold))
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color.accentColor.opacity(0.14), in: Capsule())
                                        .foregroundStyle(Color.accentColor)
                                    Text(AlertTextParser.abbreviate(entry.tokenAddress, head: 8, tail: 6))
                                        .font(.system(size: 11.5, design: .monospaced))
                                        .help(entry.tokenAddress)
                                    Text("→  \(entry.amounts.joined(separator: ", "))")
                                        .font(.system(size: 11.5, weight: .medium, design: .monospaced))
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    Button("编辑") {
                                        assetSelectedChainID = entry.chainId
                                        assetAddress = entry.tokenAddress
                                        assetAmounts = entry.amounts.joined(separator: ", ")
                                        assetError = ""
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.mini)

                                    Button(role: .destructive) {
                                        tradeDraft.removePaymentAssetAmounts(chainId: entry.chainId, tokenAddress: entry.tokenAddress)
                                    } label: {
                                        Image(systemName: "trash")
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.mini)
                                    .help("删除此代币档位")
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 6)
                                .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 8))
                            }
                        }
                    } else {
                        Text("尚未配置任何付款代币专属档位。添加后在对应付款代币交易时将自动切换到专属金额。")
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                    }

                    HStack(alignment: .bottom, spacing: 8) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("所属链")
                                .font(.system(size: 11.5, weight: .medium))
                                .foregroundStyle(.secondary)
                            Picker("", selection: $assetSelectedChainID) {
                                ForEach(allSelectableChainChoices, id: \.id) { choice in
                                    Text(choice.label).tag(choice.id)
                                }
                            }
                            .labelsHidden()
                            .frame(width: 150)
                        }
                        LabeledField("付款代币 CA 或 Mint", placeholder: "0x... / Solana Mint", text: $assetAddress)
                    }
                    LabeledField("快捷金额档位（逗号分隔）", placeholder: "10, 50, 100, 200", text: $assetAmounts)
                    if !assetError.isEmpty {
                        Text(assetError).font(.system(size: 11.5)).foregroundStyle(.red)
                    }
                    HStack {
                        Button("添加 / 更新代币档位") {
                            if commitAssetDraft(allowEmpty: false) {
                                assetAddress = ""
                                assetAmounts = ""
                            }
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                        Text("填完后也可直接点右下角「保存并应用」一并保存")
                            .font(.system(size: 11))
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(8)
            }
        }
        .padding(20)
    }

    // MARK: - Helpers

    private func loadChainDraft(for chain: TradeChain) {
        let profile = tradeDraft.profile(for: chain)
        editingRpcUrl = profile.rpcUrl
        editingAmountsText = profile.quickAmounts.joined(separator: ", ")
    }

    private func loadOkxProxyFromDraft() {
        let raw = (tradeDraft.outerProxyURL ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.lowercased() == "direct" {
            okxProxyMode = .direct
            okxCustomProxy = ""
        } else if raw.isEmpty || raw == "http://127.0.0.1:10808" {
            okxProxyMode = .local10808
            okxCustomProxy = ""
        } else {
            okxProxyMode = .custom
            okxCustomProxy = raw
        }
    }

    private func syncOkxProxyToDraft() {
        switch okxProxyMode {
        case .direct:
            tradeDraft.outerProxyURL = "direct"
        case .local10808:
            tradeDraft.outerProxyURL = ""
        case .custom:
            tradeDraft.outerProxyURL = okxCustomProxy.trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    private var effectiveVaultDirectory: String {
        let directory = tradeDraft.walletVaultDirectory.trimmingCharacters(in: .whitespacesAndNewlines)
        return directory.isEmpty ? "~/projects/tttbot/WalletVault/private" : directory
    }

    private func clearCustomDraft() {
        customEditingID = nil
        customIDText = ""
        customName = ""
        customSymbol = ""
        customDecimals = "18"
        customRPCs = ""
        customAmounts = ""
        customError = ""
    }

    private func loadCustomDraft(_ chain: CustomChainProfile) {
        customEditingID = chain.chainId
        customIDText = String(chain.chainId)
        customName = chain.name
        customSymbol = chain.nativeSymbol
        customDecimals = String(chain.nativeDecimals ?? 18)
        customRPCs = chain.rpcUrl
        customAmounts = chain.quickAmounts.joined(separator: ", ")
        customError = ""
    }

    private func commitCustomDraft(allowEmpty: Bool) -> Bool {
        let fields = [customIDText, customName, customSymbol, customRPCs, customAmounts]
        if allowEmpty && customEditingID == nil && fields.allSatisfy({ $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) {
            customError = ""
            return true
        }
        guard let id = Int(customIDText.trimmingCharacters(in: .whitespacesAndNewlines)), id > 0,
              TradeChain.from(chainId: id) == nil,
              !(tradeDraft.customChains ?? []).contains(where: { $0.chainId == id && $0.chainId != customEditingID }) else {
            customError = "Chain ID 必须为正整数，且不能与内置链或其他自定义链重复。"
            return false
        }
        let name = customName.trimmingCharacters(in: .whitespacesAndNewlines)
        let symbol = customSymbol.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let decimals = Int(customDecimals.trimmingCharacters(in: .whitespacesAndNewlines)), (0...255).contains(decimals) else {
            customError = "原生币精度必须是 0 至 255 的整数。"
            return false
        }
        let rpcs = customRPCs.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard !name.isEmpty, !symbol.isEmpty, !rpcs.isEmpty,
              rpcs.allSatisfy({ raw in
                  guard let url = URLComponents(string: raw) else { return false }
                  return url.scheme?.lowercased() == "https" && !(url.host ?? "").isEmpty
              }) else {
            customError = "请填写名称、原生币符号和有效的 HTTPS RPC 地址。"
            return false
        }
        let amounts = customAmounts.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard !amounts.isEmpty, amounts.allSatisfy(TradeAmountInput.isPositiveDecimal) else {
            customError = "快捷金额必须是以逗号分隔的正数。"
            return false
        }
        var chains = tradeDraft.customChains ?? []
        if let oldID = customEditingID { chains.removeAll { $0.chainId == oldID } }
        let assetAmounts = tradeDraft.customChain(id: customEditingID ?? id)?.assetQuickAmounts
        chains.append(CustomChainProfile(chainId: id, name: name, nativeSymbol: symbol, rpcUrl: rpcs.joined(separator: ", "), quickAmounts: amounts, assetQuickAmounts: assetAmounts, nativeDecimals: decimals))
        tradeDraft.customChains = chains
        customEditingID = id
        customError = ""
        return true
    }

    private func commitChainDraft(for chain: TradeChain) {
        let amounts = editingAmountsText
            .split(separator: ",")
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        let profile = ChainTradeProfile(
            rpcUrl: editingRpcUrl.trimmingCharacters(in: .whitespacesAndNewlines),
            quickAmounts: amounts.isEmpty ? chain.defaultQuickAmounts : amounts,
            assetQuickAmounts: tradeDraft.profile(for: chain).assetQuickAmounts
        )
        tradeDraft.setProfile(profile, for: chain)
    }

    private func commitAssetDraft(allowEmpty: Bool) -> Bool {
        let id = assetSelectedChainID
        let address = TradeChain.normalizedIdentifier(assetAddress.trimmingCharacters(in: .whitespacesAndNewlines), chainId: id)
        let rawAmounts = assetAmounts.trimmingCharacters(in: .whitespacesAndNewlines)
        if allowEmpty && address.isEmpty && rawAmounts.isEmpty {
            assetError = ""
            return true
        }
        let amounts = assetAmounts.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard TradeManualInput.validToken(address, chainId: id),
              !amounts.isEmpty, amounts.allSatisfy(TradeAmountInput.isPositiveDecimal) else {
            assetError = "请填写有效的合约地址或 Mint，以及逗号分隔的正数金额。"
            return false
        }
        if let chain = TradeChain.from(chainId: id) {
            var profile = tradeDraft.profile(for: chain)
            var values = profile.assetQuickAmounts ?? [:]
            values[address] = amounts
            profile.assetQuickAmounts = values
            tradeDraft.setProfile(profile, for: chain)
        } else if let index = tradeDraft.customChains?.firstIndex(where: { $0.chainId == id }) {
            var values = tradeDraft.customChains?[index].assetQuickAmounts ?? [:]
            values[address] = amounts
            tradeDraft.customChains?[index].assetQuickAmounts = values
        } else {
            assetError = "所选链尚未配置，请先添加该自定义链。"
            return false
        }
        assetError = ""
        return true
    }

    private func pickWalletVaultDirectory() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.showsHiddenFiles = true
        panel.message = "选择包含 .unlock.key 和 wallets.enc.json 的 WalletVault/private 目录"
        if panel.runModal() == .OK, let url = panel.url {
            tradeDraft.walletVaultDirectory = url.path
        }
    }

    private func pickOkxCredentialsFile() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = false
        panel.canChooseFiles = true
        panel.allowsMultipleSelection = false
        panel.showsHiddenFiles = true
        panel.message = "选择包含 OKX_API_KEY / OKX_SECRET_KEY / OKX_PASSPHRASE 的 .env 文件"
        if panel.runModal() == .OK, let url = panel.url {
            tradeDraft.outerCredentialsFile = url.path
        }
    }
}

private struct LabeledField: View {
    let label: String
    let placeholder: String
    @Binding var text: String

    init(_ label: String, placeholder: String, text: Binding<String>) {
        self.label = label
        self.placeholder = placeholder
        self._text = text
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.system(size: 11.5, weight: .medium))
                .foregroundStyle(.secondary)
            TextField(placeholder, text: $text)
                .textFieldStyle(.roundedBorder)
        }
    }
}

private struct SecretInputRow: View {
    let label: String
    let placeholder: String
    @Binding var text: String
    @Binding var reveal: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.system(size: 11.5, weight: .medium))
                .foregroundStyle(.secondary)
            HStack(spacing: 6) {
                if reveal {
                    TextField(placeholder, text: $text)
                        .textFieldStyle(.roundedBorder)
                } else {
                    SecureField(placeholder, text: $text)
                        .textFieldStyle(.roundedBorder)
                }
                Button {
                    reveal.toggle()
                } label: {
                    Image(systemName: reveal ? "eye.slash" : "eye")
                }
                .buttonStyle(.borderless)
            }
        }
    }
}
