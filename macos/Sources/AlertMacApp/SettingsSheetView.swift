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
    @State private var customEditingID: Int?
    @State private var customIDText = ""
    @State private var customName = ""
    @State private var customSymbol = ""
    @State private var customDecimals = "18"
    @State private var customRPCs = ""
    @State private var customAmounts = ""
    @State private var customError = ""
    @State private var assetChainID = ""
    @State private var assetAddress = ""
    @State private var assetAmounts = ""
    @State private var assetError = ""

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("Alert · Mac 设置")
                    .font(.system(size: 16, weight: .bold))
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
                    guard commitCustomDraft() else { activeTab = .trading; return }
                    commitChainDraft(for: editingChain)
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
        .frame(width: 580, height: 640)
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
            Task { await appState.refreshNotificationAuth() }
        }
    }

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

    private var tradingSection: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("交易能力取决于当前接入的交易引擎；点击后由引擎先模拟，模拟成功才可广播。外盘和卖出暂不可用。")
                .font(.system(size: 12))
                .foregroundStyle(.secondary)

            GroupBox("面板与钱包来源") {
                VStack(alignment: .leading, spacing: 12) {
                    Toggle("在告警详情页显示「⚡ 快捷交易」卡片", isOn: $tradeDraft.enabled)

                    Picker("钱包来源", selection: $tradeDraft.walletSource) {
                        ForEach(WalletSourceMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)

                    if tradeDraft.walletSource == .walletVault {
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
                    } else {
                        Text("独立小额热钱包导入将在后续接入执行引擎时开放，私钥同样采用本地 0600 AES-GCM 加密。")
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(8)
            }

            GroupBox("下单交互与默认策略") {
                VStack(alignment: .leading, spacing: 10) {
                    Toggle("手动金额买入不弹确认框（先模拟）", isOn: $tradeDraft.oneClickInstantSend)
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
                }
                .padding(8)
            }

            GroupBox("外盘 OKX 连接") {
                VStack(alignment: .leading, spacing: 10) {
                    LabeledField("凭据文件路径", placeholder: "~/projects/tttbot/.env", text: Binding(
                        get: { tradeDraft.outerCredentialsFile ?? "" }, set: { tradeDraft.outerCredentialsFile = $0 }))
                    LabeledField("代理 URL（留空使用 10808；填写 direct 使用直连）", placeholder: "http://127.0.0.1:10808", text: Binding(
                        get: { tradeDraft.outerProxyURL ?? "" }, set: { tradeDraft.outerProxyURL = $0 }))
                }.padding(8)
            }

            GroupBox("各链 RPC 与快捷金额档位") {
                VStack(alignment: .leading, spacing: 10) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(TradeChain.allCases.filter { $0 != .custom }) { chain in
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
                        "\(editingChain.displayName) RPC 地址（多个 HTTPS 地址用逗号分隔）",
                        placeholder: "https://..., https://...",
                        text: $editingRpcUrl
                    )
                    LabeledField(
                        "\(editingChain.displayName) 快捷买入档位（按实际付款资产计，逗号分隔）",
                        placeholder: editingChain.defaultQuickAmounts.joined(separator: ", "),
                        text: $editingAmountsText
                    )
                }
                .padding(8)
            }

            GroupBox("自定义 EVM 链") {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Menu(customEditingID.flatMap { id in tradeDraft.customChain(id: id)?.name } ?? "新增链") {
                            Button("新增链") {
                                if commitCustomDraft() { clearCustomDraft() }
                            }
                            ForEach(tradeDraft.customChains ?? []) { chain in
                                Button("\(chain.name) (\(chain.chainId))") {
                                    if commitCustomDraft() { loadCustomDraft(chain) }
                                }
                            }
                        }
                        Spacer()
                        if let id = customEditingID {
                            Button(role: .destructive) {
                                tradeDraft.customChains?.removeAll { $0.chainId == id }
                                clearCustomDraft()
                            } label: {
                                Image(systemName: "trash")
                            }
                            .help("移除此自定义链")
                        }
                    }
                    HStack {
                        LabeledField("Chain ID", placeholder: "正整数", text: $customIDText)
                        LabeledField("名称", placeholder: "链名称", text: $customName)
                        LabeledField("原生币符号", placeholder: "ETH", text: $customSymbol)
                    }
                    LabeledField("原生币精度（0–255）", placeholder: "18", text: $customDecimals)
                    LabeledField("RPC 地址（多个 HTTPS 地址用逗号分隔）", placeholder: "https://..., https://...", text: $customRPCs)
                    LabeledField("快捷买入金额（按实际付款资产计，逗号分隔）", placeholder: "0.01, 0.05, 0.1", text: $customAmounts)
                    if !customError.isEmpty {
                        Text(customError).font(.system(size: 11.5)).foregroundStyle(.red)
                    }
                    Button("保存此链到草稿") {
                        if commitCustomDraft() { clearCustomDraft() }
                    }
                    .controlSize(.small)
                }
                .padding(8)
            }

            GroupBox("付款代币快捷金额") {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        LabeledField("Chain ID", placeholder: "例如 56", text: $assetChainID)
                        LabeledField("付款代币合约", placeholder: "0x...", text: $assetAddress)
                    }
                    LabeledField("快捷金额（逗号分隔）", placeholder: "10, 50, 100", text: $assetAmounts)
                    if !assetError.isEmpty { Text(assetError).font(.system(size: 11.5)).foregroundStyle(.red) }
                    Button("保存此代币档位到草稿") { saveAssetAmounts() }.controlSize(.small)
                }
                .padding(8)
            }
        }
        .padding(20)
    }

    private func loadChainDraft(for chain: TradeChain) {
        let profile = tradeDraft.profile(for: chain)
        editingRpcUrl = profile.rpcUrl
        editingAmountsText = profile.quickAmounts.joined(separator: ", ")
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

    private func commitCustomDraft() -> Bool {
        let fields = [customIDText, customName, customSymbol, customRPCs, customAmounts]
        if customEditingID == nil && fields.allSatisfy({ $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) {
            customError = ""
            return true
        }
        guard let id = Int(customIDText.trimmingCharacters(in: .whitespacesAndNewlines)), id > 0,
              TradeChain.from(chainId: id) == nil,
              !(tradeDraft.customChains ?? []).contains(where: { $0.chainId == id && $0.chainId != customEditingID }) else {
            customError = "Chain ID 必须为正整数，且不能与已知链或其他自定义链重复。"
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

    private func saveAssetAmounts() {
        let address = assetAddress.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let amounts = assetAmounts.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard let id = Int(assetChainID.trimmingCharacters(in: .whitespacesAndNewlines)), id > 0,
              address.range(of: "^0x[0-9a-f]{40}$", options: .regularExpression) != nil,
              !amounts.isEmpty, amounts.allSatisfy(TradeAmountInput.isPositiveDecimal) else { assetError = "请填写有效的链 ID、代币合约和正数金额。"; return }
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
        } else { assetError = "请先添加此链。"; return }
        assetError = "已保存到草稿，请点击保存并应用。"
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
