import AlertCore
import AppKit
import Combine
import Foundation
import ServiceManagement
import UserNotifications

enum MainWorkspaceTab: String, CaseIterable, Identifiable {
    case alerts
    case tradeDesk

    var id: String { rawValue }

    var label: String {
        switch self {
        case .alerts: return "通知"
        case .tradeDesk: return "交易 / 持仓"
        }
    }

    var systemImage: String {
        switch self {
        case .alerts: return "bell.badge"
        case .tradeDesk: return "bolt.horizontal.circle"
        }
    }
}

struct TradeDeskSeed: Equatable {
    let id = UUID()
    let chain: TradeChain
    let customChainId: Int?
    let route: TradeRouteMode
    let side: TradeSide
    let token: String
    let txHash: String
}

struct ToastBanner: Equatable {
    let id = UUID()
    let message: String
    let undoItems: [AlertHistoryItem]?
}

private struct TradeAnalysisInput: Equatable {
    let alert: AlertHistoryItem
    let chain: TradeChain
    let route: TradeRouteMode
    let amount: String
    let paymentToken: String
    let settings: TradeSettings

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.alert.id == rhs.alert.id && lhs.alert.title == rhs.alert.title
            && lhs.alert.message == rhs.alert.message && lhs.alert.trade == rhs.alert.trade
            && lhs.alert.localTest == rhs.alert.localTest && lhs.chain == rhs.chain
            && lhs.route == rhs.route && lhs.amount == rhs.amount && lhs.paymentToken == rhs.paymentToken && lhs.settings == rhs.settings
    }
}

private struct TradeAnalysisWork {
    let id: UUID
    let input: TradeAnalysisInput
    let task: Task<TradeAnalysisSnapshot, Never>
}

@MainActor
final class AppState: ObservableObject {
    @Published var config: AppConfig
    @Published var history: [AlertHistoryItem] { didSet { invalidateInboxViews() } }
    @Published var mqttStatus: MqttRuntimeStatus = MqttRuntimeStatus()
    @Published var activeWorkspace: MainWorkspaceTab = .alerts
    @Published var tradeDeskSeed: TradeDeskSeed?
    @Published var portfolio: TradePortfolioSnapshot = TradePortfolioSnapshot()
    @Published var isLoadingPortfolio: Bool = false
    @Published private(set) var walletRefreshDate: Date?
    @Published private(set) var txEnrichments: [String: AlertTxEnrichment] = [:]
    private var txEnrichmentInFlight: Set<String> = []
    @Published private(set) var btcInspections: [String: BtcTxInspection] = [:]
    @Published private(set) var btcInspectionErrors: [String: String] = [:]
    private var btcInspectionInFlight: Set<String> = []
    private var txEnrichmentTimes: [String: Date] = [:]
    private var walletRefreshAttempt: Date?
    private var queuedPortfolioSync = false
    @Published var selectedFilter: InboxFilter = .all { didSet { invalidateInboxViews() } }
    @Published var selectedCategoryFilter: InboxCategoryFilter = InboxCategoryFilter(rawValue: UserDefaults.standard.string(forKey: "alert.inboxCategoryFilter") ?? "") ?? .all {
        didSet {
            UserDefaults.standard.set(selectedCategoryFilter.rawValue, forKey: "alert.inboxCategoryFilter")
            invalidateInboxViews()
        }
    }
    @Published var searchQuery: String = "" { didSet { invalidateInboxViews() } }
    @Published var selectedAlertId: String?
    @Published var selectionMode: Bool = false
    @Published var selectedIds: Set<String> = []
    @Published var showSettingsSheet: Bool = false
    @Published var settingsInitialTab: SettingsTabSection = .connection
    @Published var showCleanupSheet: Bool = false
    @Published var toast: ToastBanner?
    @Published var nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    @Published var notificationAuth: UNAuthorizationStatus = .notDetermined
    @Published var launchAtLogin: Bool = false

    /// Hook invoked when an external notification or menu bar click wants the main window frontmost.
    var openMainWindowHandler: (() -> Void)?

    private let configRepo: ConfigRepository
    private let keychain: KeychainStore
    private let historyStore: HistoryStore
    private let txEnrichmentStore: TxEnrichmentStore
    private let notificationManager: NotificationManager
    private let tradeEngine: TradeEngine
    private var receiver: NativeMqttReceiver!
    private var clockTimer: Timer?
    private var toastDismissTask: Task<Void, Never>?
    private var tradeAnalysisCache: [String: (TradeAnalysisInput, TradeAnalysisSnapshot)] = [:]
    private var tradeAnalysisWork: [String: TradeAnalysisWork] = [:]
    private var filteredInboxCache: [AlertHistoryItem]?
    private var foldedInboxCache: [InboxDisplayEntry]?

    init(
        configRepo: ConfigRepository = ConfigRepository(),
        keychain: KeychainStore = KeychainStore(),
        historyStore: HistoryStore = HistoryStore(fileUrl: AppStoragePaths.historyFileUrl),
        txEnrichmentStore: TxEnrichmentStore = TxEnrichmentStore(fileUrl: AppStoragePaths.txEnrichmentFileUrl, parserVersion: 5),
        tradeEngine: TradeEngine = LiveTradeEngine()
    ) {
        self.configRepo = configRepo
        self.keychain = keychain
        self.historyStore = historyStore
        self.txEnrichmentStore = txEnrichmentStore
        self.notificationManager = NotificationManager()
        self.tradeEngine = tradeEngine
        self.config = configRepo.load()
        self.history = historyStore.list()
        self.selectedAlertId = self.history.first?.id
        self.hydrateCachedEnrichments()

        let initialTradeSettings = self.config.trade
        Task.detached {
            await tradeEngine.prepare(settings: initialTradeSettings)
        }

        if Bundle.main.bundleURL.pathExtension == "app" {
            self.launchAtLogin = SMAppService.mainApp.status == .enabled
        }

        self.notificationManager.onOpenAlert = { [weak self] eventId in
            self?.selectAndFocusAlert(eventId)
        }
        self.notificationManager.onOpenUrl = { rawUrl in
            _ = MacSystemActions.openUrl(rawUrl)
        }

        self.receiver = NativeMqttReceiver(
            onAlert: { [weak self] event in
                Task { @MainActor [weak self] in
                    self?.handleIncoming(event, localTest: false)
                }
            },
            onStatus: { [weak self] status in
                Task { @MainActor [weak self] in
                    self?.mqttStatus = status
                }
            }
        )

        connectMqttFromStoredCredentials()

        Task {
            await refreshNotificationAuth()
            if notificationAuth == .notDetermined {
                _ = await notificationManager.requestAuthorization()
                await refreshNotificationAuth()
            }
        }

        clockTimer = Timer.scheduledTimer(withTimeInterval: 15, repeats: true) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
            }
        }
    }

    deinit {
        clockTimer?.invalidate()
        receiver?.stop()
    }

    var unreadCount: Int {
        history.reduce(0) { $0 + ($1.read ? 0 : 1) }
    }

    var isConfigured: Bool {
        !config.mqttBroker.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !config.deviceId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !keychain.get(.deviceHmacSecret).isEmpty
    }

    var hasMqttPassword: Bool {
        !keychain.get(.mqttPassword).isEmpty
    }

    var hasHmacSecret: Bool {
        !keychain.get(.deviceHmacSecret).isEmpty
    }

    var isEffectivelySilent: Bool {
        config.isEffectivelySilent(nowMillis: nowMillis)
    }

    var filteredHistory: [AlertHistoryItem] {
        if let filteredInboxCache { return filteredInboxCache }
        let result = AlertTextParser.filterHistory(history, filter: selectedFilter, category: selectedCategoryFilter, query: searchQuery)
        filteredInboxCache = result
        return result
    }

    var foldedFilteredHistory: [InboxDisplayEntry] {
        if let foldedInboxCache { return foldedInboxCache }
        let result = AlertSummaryDigest.foldInboxItems(filteredHistory)
        foldedInboxCache = result
        return result
    }

    private func invalidateInboxViews() {
        filteredInboxCache = nil
        foldedInboxCache = nil
    }

    func foldedSiblings(for item: AlertHistoryItem) -> [AlertHistoryItem] {
        guard let key = AlertSummaryDigest.parse(item).inboxFoldKey else { return [item] }
        let matched = history.filter { AlertSummaryDigest.parse($0).inboxFoldKey == key }
        return matched.isEmpty ? [item] : matched
    }

    var selectedAlert: AlertHistoryItem? {
        guard let selectedAlertId else { return nil }
        return history.first { $0.id == selectedAlertId }
    }

    func countForFilter(_ filter: InboxFilter) -> Int {
        switch filter {
        case .all: return history.count
        case .unread: return unreadCount
        case .critical: return history.filter { $0.level == .critical }.count
        case .urgent: return history.filter { $0.level == .urgent }.count
        case .warning: return history.filter { $0.level == .warning }.count
        case .info: return history.filter { $0.level == .info }.count
        }
    }

    func countForCleanup(_ preset: CleanupPreset) -> Int {
        history.filter { AlertTextParser.matchesCleanup($0, preset: preset, nowMillis: nowMillis) }.count
    }

    func refreshNotificationAuth() async {
        notificationAuth = await notificationManager.authorizationStatus()
    }

    func requestNotificationPermission() {
        Task {
            let granted = await notificationManager.requestAuthorization()
            await refreshNotificationAuth()
            showToast(granted ? "已开启 macOS 桌面通知" : "未获得系统通知权限，请在系统设置中允许 Alert 通知")
        }
    }

    func connectMqttFromStoredCredentials() {
        let pwd = keychain.get(.mqttPassword)
        let hmac = keychain.get(.deviceHmacSecret)
        if config.mqttBroker.isEmpty || config.deviceId.isEmpty || hmac.isEmpty {
            receiver.applyConfig(nil)
            return
        }
        receiver.applyConfig(
            NativeMqttReceiver.ConnectionConfig(
                brokerUrl: config.mqttBroker,
                username: config.mqttUsername,
                password: pwd,
                deviceId: config.deviceId,
                hmacSecret: hmac
            )
        )
    }

    func reconnectMqtt() {
        receiver.reconnectNow()
        showToast("正在重新连接 MQTT…")
    }

    func saveSettings(
        mqttBroker: String,
        mqttUsername: String,
        mqttPassword: String?,
        clearMqttPassword: Bool,
        deviceId: String,
        hmacSecret: String?,
        serverBaseUrl: String,
        notificationsEnabled: Bool,
        soundEnabled: Bool
    ) {
        config.mqttBroker = mqttBroker.trimmingCharacters(in: .whitespacesAndNewlines)
        config.mqttUsername = mqttUsername.trimmingCharacters(in: .whitespacesAndNewlines)
        config.deviceId = deviceId.trimmingCharacters(in: .whitespacesAndNewlines)
        config.serverBaseUrl = serverBaseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        config.notificationsEnabled = notificationsEnabled
        config.soundEnabled = soundEnabled
        configRepo.save(config)

        if clearMqttPassword {
            keychain.set(.mqttPassword, value: "")
        } else if let pwd = mqttPassword, !pwd.isEmpty {
            keychain.set(.mqttPassword, value: pwd)
        }
        if let secret = hmacSecret?.trimmingCharacters(in: .whitespacesAndNewlines), !secret.isEmpty {
            keychain.set(.deviceHmacSecret, value: secret)
        }

        connectMqttFromStoredCredentials()
        showToast("配置已保存并应用")
    }

    func saveTradeSettings(_ trade: TradeSettings) {
        config.trade = trade
        tradeAnalysisCache.removeAll()
        configRepo.save(config)
        showToast("交易与钱包配置已保存")
    }

    func openTradeSettings() {
        settingsInitialTab = .trading
        showSettingsSheet = true
    }

    func openConnectionSettings() {
        settingsInitialTab = .connection
        showSettingsSheet = true
    }

    func analyzeTrade(
        for alert: AlertHistoryItem,
        chain: TradeChain,
        route: TradeRouteMode,
        amountText: String,
        paymentToken: String = "",
        outerProvider: OuterDexProvider? = nil,
        slippage: SlippagePreset,
        gas: GasPreset,
        refresh: Bool = false
    ) async -> TradeAnalysisSnapshot {
        let configuredSettings = config.trade
        var settings = configuredSettings
        if let outerProvider { settings.defaultOuterProvider = outerProvider }
        settings.defaultSlippage = slippage
        settings.defaultGas = gas
        let input = TradeAnalysisInput(alert: alert, chain: chain, route: route, amount: amountText, paymentToken: paymentToken, settings: settings)
        if !refresh, let cached = tradeAnalysisCache[alert.id], cached.0 == input {
            return cached.1
        }
        if !refresh, let work = tradeAnalysisWork[alert.id], work.input == input {
            return await work.task.value
        }
        let engine = tradeEngine
        let work = TradeAnalysisWork(
            id: UUID(), input: input,
            task: Task.detached {
                await engine.analyze(alert: alert, chainOverride: chain, route: route, amountText: amountText, paymentToken: paymentToken, settings: settings)
            }
        )
        tradeAnalysisWork[alert.id] = work
        let result = await work.task.value
        if tradeAnalysisWork[alert.id]?.id == work.id {
            tradeAnalysisWork[alert.id] = nil
            if config.trade == configuredSettings {
                tradeAnalysisCache[alert.id] = (input, result)
            }
        }
        return result
    }

    func walletBalance(chain: TradeChain, chainId: Int?, paymentToken: String, paymentSymbol: String) async -> String {
        await tradeEngine.walletBalance(chain: chain, chainId: chainId, paymentToken: paymentToken,
                                        paymentSymbol: paymentSymbol, settings: config.trade)
    }

    func inspectUnresolved(chainId: Int, hash: String) async -> UnresolvedInspection {
        await tradeEngine.inspectUnresolved(chainId: chainId, hash: hash, settings: config.trade)
    }

    func releaseUnresolved(chainId: Int, hash: String) async -> String {
        await tradeEngine.releaseUnresolved(chainId: chainId, hash: hash, settings: config.trade)
    }

    func outerQuote(analysisId: String, side: TradeSide, amount: String, slippage: SlippagePreset) async -> OuterQuotePreview {
        await tradeEngine.outerQuote(analysisId:analysisId,side:side,amount:amount,slippage:slippage,settings:config.trade)
    }

    func holdingQuote(chainId: Int, token: String) async -> String {
        await tradeEngine.holdingQuote(chainId: chainId, token: token, settings: config.trade)
    }

    func executeTrade(_ request: TradeExecutionRequest, settings: TradeSettings) async -> TradeExecutionStatus {
        await tradeEngine.execute(request, settings: settings)
    }

    func tradeStatus(chainId: Int, txHash: String, settings: TradeSettings) async -> TradeExecutionStatus? {
        await tradeEngine.transactionStatus(chainId: chainId, txHash: txHash, settings: settings)
    }

    func tradeHistory(chainId: Int, token: String, settings: TradeSettings) async -> [TradeHistoryRecord] {
        await tradeEngine.transactionHistory(chainId: chainId, token: token, settings: settings)
    }

    func analyzeMint(chainId: Int, txHash: String, wallet: String) async -> MintAnalysisSnapshot {
        await tradeEngine.analyzeMint(chainId: chainId, txHash: txHash, wallet: wallet, settings: config.trade)
    }

    func executeMint(analysisId: String, chainId: Int, count: Int, gas: GasPreset) async -> MintBurstExecutionResult {
        await tradeEngine.executeMint(analysisId: analysisId, chainId: chainId, count: count, gas: gas, settings: config.trade)
    }

    private func enrichmentKey(for digest: AlertSummaryDigest, chainId: Int) -> String {
        let normalize: (String) -> String = { TradeChain.normalizedIdentifier($0, chainId: chainId) }
        return [String(chainId), normalize(digest.txHash), normalize(digest.payerWallet),
                normalize(digest.tokenAddress), String(digest.blockHeight ?? -1), normalize(digest.blockHash ?? ""),
                String(config.trade.customChain(id: chainId)?.nativeDecimals ?? -1)].joined(separator: ":")
    }

    private func hydrateCachedEnrichments() {
        for item in history.prefix(60) {
            let digest = AlertSummaryDigest.parse(item, customChains: config.trade.customChains)
            guard digest.canEnrichOnChain, let chainId = digest.chainId else { continue }
            let key = enrichmentKey(for: digest, chainId: chainId)
            if txEnrichments[key] == nil, let saved = txEnrichmentStore.entry(for: key) {
                cacheEnrichment(saved.summary, key: key, date: saved.savedAt)
            }
        }
    }

    func enrichment(for digest: AlertSummaryDigest) -> AlertTxEnrichment? {
        guard let chainId = digest.chainId, !digest.txHash.isEmpty else { return nil }
        let key = enrichmentKey(for: digest, chainId: chainId)
        guard let date = txEnrichmentTimes[key], let result = txEnrichments[key] else { return nil }
        return Date().timeIntervalSince(date) < 300 ? result : result.historicalSummary(showCachedStatus: true)
    }

    private func cacheEnrichment(_ result: AlertTxEnrichment, key: String, date: Date) {
        if txEnrichmentTimes[key] == nil, txEnrichmentTimes.count >= 128,
           let oldest = txEnrichmentTimes.min(by: { $0.value < $1.value })?.key {
            txEnrichmentTimes.removeValue(forKey: oldest)
            txEnrichments.removeValue(forKey: oldest)
        }
        txEnrichmentTimes[key] = date
        txEnrichments[key] = result
    }

    private func shouldRefreshDigest(_ key: String) -> Bool {
        guard let result = txEnrichments[key], let date = txEnrichmentTimes[key] else { return true }
        return !result.isFinalized && Date().timeIntervalSince(date) >= 300
    }

    func loadTxEnrichmentIfNeeded(for digest: AlertSummaryDigest, force: Bool = false, prefetch: Bool = false) async {
        guard digest.canEnrichOnChain, let chainId = digest.chainId else { return }
        let key = enrichmentKey(for: digest, chainId: chainId)
        if txEnrichments[key] == nil, let saved = txEnrichmentStore.entry(for: key) {
            cacheEnrichment(saved.summary, key: key, date: saved.savedAt)
        }
        if !force, !shouldRefreshDigest(key) { return }
        if prefetch && txEnrichmentInFlight.count >= 2 { return }
        guard !txEnrichmentInFlight.contains(key) else { return }
        while txEnrichmentInFlight.count >= 2 {
            do { try await Task.sleep(for: .milliseconds(80)) } catch { return }
            if !force, !shouldRefreshDigest(key) { return }
            if txEnrichmentInFlight.contains(key) { return }
        }
        guard !Task.isCancelled else { return }
        txEnrichmentInFlight.insert(key)
        defer { txEnrichmentInFlight.remove(key) }
        let settings = config.trade
        if let result = await tradeEngine.txDigest(
            chainId: chainId,
            txHash: digest.txHash,
            wallet: digest.payerWallet,
            token: digest.tokenAddress,
            blockHeight: digest.blockHeight,
            blockHash: digest.blockHash,
            settings: settings
        ) {
            let savedAt = Date()
            txEnrichmentStore.save(result, for: key, at: savedAt)
            cacheEnrichment(result, key: key, date: savedAt)
        }
    }

    func btcInspection(for txHash: String) -> BtcTxInspection? {
        let key = txHash.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return btcInspections[key]
    }

    func loadBtcInspectionIfNeeded(txHash: String, wallet: String = "", force: Bool = false) async {
        let key = txHash.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard key.count == 64 else { return }
        if !force, let existing = btcInspections[key], existing.confirmed { return }
        guard !btcInspectionInFlight.contains(key) else { return }
        btcInspectionInFlight.insert(key)
        btcInspectionErrors.removeValue(forKey: key)
        defer { btcInspectionInFlight.remove(key) }
        if let result = await tradeEngine.inspectBtc(txHash: key, wallet: wallet) {
            if btcInspections.count >= 120, let oldest = btcInspections.keys.first {
                btcInspections.removeValue(forKey: oldest)
            }
            btcInspections[key] = result
        } else {
            btcInspectionErrors[key] = "本地 Esplora 镜像解析超时或失败，点击刷新重试"
        }
    }

    func refreshWalletPortfolioIfNeeded() async {
        guard walletRefreshAttempt.map({ Date().timeIntervalSince($0) >= 90 }) ?? true else { return }
        await refreshPortfolio(discoverHoldings: true)
    }

    func refreshPortfolio(chainId: Int? = nil, discoverHoldings: Bool = false) async {
        guard !isLoadingPortfolio else {
            if !discoverHoldings { queuedPortfolioSync = true }
            return
        }
        isLoadingPortfolio = true
        if discoverHoldings { walletRefreshAttempt = Date() }
        let settings = config.trade
        let snap = await tradeEngine.portfolio(chainId: chainId, settings: settings, discoverHoldings: discoverHoldings)
        if config.trade == settings {
            if let error = snap.error {
                portfolio = TradePortfolioSnapshot(account: portfolio.account, holdings: portfolio.holdings, orders: portfolio.orders,
                    blocked: portfolio.blocked, error: error, walletCoverage: portfolio.walletCoverage)
            } else {
                if discoverHoldings { walletRefreshDate = Date() }
                let coverage = snap.walletCoverage.isEmpty && !discoverHoldings ? portfolio.walletCoverage : snap.walletCoverage
                portfolio = TradePortfolioSnapshot(account: snap.account, holdings: snap.holdings, orders: snap.orders,
                    blocked: snap.blocked, walletCoverage: coverage)
            }
        }
        isLoadingPortfolio = false
        if queuedPortfolioSync {
            queuedPortfolioSync = false
            await refreshPortfolio()
        }
    }

    func speedUpTransaction(chainId: Int, txHash: String, gasBumpBps: Int = 13000) async -> TxReplacementResult {
        let result = await tradeEngine.speedUp(chainId: chainId, txHash: txHash, gasBumpBps: gasBumpBps, settings: config.trade)
        showToast(result.message)
        await refreshPortfolio()
        return result
    }

    func cancelTransaction(chainId: Int, txHash: String, gasBumpBps: Int = 13500) async -> TxReplacementResult {
        let result = await tradeEngine.cancelTx(chainId: chainId, txHash: txHash, gasBumpBps: gasBumpBps, settings: config.trade)
        showToast(result.message)
        await refreshPortfolio()
        return result
    }

    func openTradeDesk(chainId: Int, route: TradeRouteMode, side: TradeSide, token: String, txHash: String = "") {
        let known = TradeChain.from(chainId: chainId)
        let chain: TradeChain = known ?? .custom
        let customId: Int? = known == nil ? chainId : nil
        tradeDeskSeed = TradeDeskSeed(chain: chain, customChainId: customId, route: route, side: side, token: token, txHash: txHash)
        activeWorkspace = .tradeDesk
    }

    func addWatchedHolding(chainId: Int, token: String, note: String = "") {
        var next = config.trade
        next.upsertWatchedHolding(chainId: chainId, token: token, note: note)
        config.trade = next
        configRepo.save(config)
        showToast("已添加到持仓关注列表")
    }

    func removeWatchedHolding(chainId: Int, token: String) {
        var next = config.trade
        next.removeWatchedHolding(chainId: chainId, token: token)
        config.trade = next
        configRepo.save(config)
        showToast("已移除自选持仓")
    }

    func updateQuickApprovalPolicy(mode: ApprovalMode, preApproveAfterBuy: Bool) {
        var next = config.trade
        next.approvalMode = mode
        next.preApproveAfterBuy = preApproveAfterBuy
        config.trade = next
        configRepo.save(config)
        showToast("已更新授权策略")
    }

    func setLaunchAtLogin(_ enabled: Bool) {
        guard Bundle.main.bundleURL.pathExtension == "app" else {
            showToast("请先从 Alert.app 启动后再开启登录自启")
            return
        }
        do {
            if enabled {
                try SMAppService.mainApp.register()
            } else {
                try SMAppService.mainApp.unregister()
            }
            launchAtLogin = SMAppService.mainApp.status == .enabled
            showToast(launchAtLogin ? "已开启登录时自动启动" : "已关闭登录自启")
        } catch {
            launchAtLogin = SMAppService.mainApp.status == .enabled
            showToast("设置登录自启失败：\(error.localizedDescription)")
        }
    }

    func setMuteNormal() {
        config.silentMode = false
        config.muteUntilMillis = 0
        configRepo.save(config)
        nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
        showToast("已恢复桌面通知")
    }

    func setMuteTemporary(minutes: Int) {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        config.silentMode = false
        config.muteUntilMillis = now + Int64(minutes) * 60_000
        configRepo.save(config)
        nowMillis = now
        showToast("已临时静音 \(AlertTextParser.formatRemainingMute(Int64(minutes) * 60_000))")
    }

    func setMutePermanent() {
        config.silentMode = true
        config.muteUntilMillis = 0
        configRepo.save(config)
        showToast("已开启持续静音")
    }

    func handleIncoming(_ event: SignedAlertEvent, localTest: Bool) {
        let priorHistory = history
        guard let item = historyStore.recordIfNew(event, localTest: localTest) else { return }
        history = historyStore.list()
        if selectedAlertId == nil {
            selectedAlertId = item.id
        }
        nowMillis = Int64(Date().timeIntervalSince1970 * 1000)

        if !localTest, config.trade.autoPrefetchOnAlert {
            let digest = AlertSummaryDigest.parse(item, customChains: config.trade.customChains)
            if digest.canEnrichOnChain { Task { await loadTxEnrichmentIfNeeded(for: digest, prefetch: true) } }
        }

        let suppressRepeat = AlertSummaryDigest.shouldSuppressSystemNotification(for: item, priorHistory: priorHistory)
        if !suppressRepeat && config.notificationsEnabled && !config.isEffectivelySilent(nowMillis: nowMillis) {
            notificationManager.post(item: item, playSound: config.soundEnabled)
        }
    }

    func sendLocalTest(level: AlertLevel) {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let sampleTx = "0x" + String(repeating: "a1b2c3d4", count: 8)
        let sampleCa = "0x1234567890abcdef1234567890abcdef12345678"
        let event = SignedAlertEvent(
            id: "mac-local-test-\(UUID().uuidString)",
            deviceId: config.deviceId.isEmpty ? "local" : config.deviceId,
            level: level,
            title: "Mac 本地测试（\(level.shortLabel)）",
            message: "本地模拟通知（不经过服务器，不发 ACK）。\nCA: \(sampleCa)\nhttps://bscscan.com/tx/\(sampleTx)",
            createdAt: now,
            signature: ""
        )
        handleIncoming(event, localTest: true)
        showToast("已发送本地 \(level.shortLabel) 测试通知")
    }

    func selectAlert(_ id: String) {
        selectedAlertId = id
        if historyStore.markRead(id) {
            history = historyStore.list()
        }
    }

    func selectFoldedEntry(_ entry: InboxDisplayEntry) {
        selectedAlertId = entry.primary.id
        var changed = false
        for item in entry.groupedItems where !item.read {
            if historyStore.markRead(item.id) { changed = true }
        }
        if changed {
            history = historyStore.list()
        }
    }

    func deleteFoldedGroup(_ items: [AlertHistoryItem]) {
        let ids = Set(items.map(\.id))
        let removed = historyStore.deleteMany(ids)
        history = historyStore.list()
        if let current = selectedAlertId, ids.contains(current) {
            selectedAlertId = filteredHistory.first?.id
        }
        if !removed.isEmpty {
            showToast("已删除整组 \(removed.count) 条 Mint 记录", undoItems: removed)
        }
    }

    func selectAndFocusAlert(_ id: String) {
        activeWorkspace = .alerts
        selectAlert(id)
        NSApp.activate(ignoringOtherApps: true)
        openMainWindowHandler?()
    }

    func markAllRead() {
        let count = historyStore.markAllRead()
        if count > 0 {
            history = historyStore.list()
            showToast("已将 \(count) 条通知标为已读")
        }
    }

    func deleteOne(_ item: AlertHistoryItem) {
        guard let removed = historyStore.deleteOne(item.id) else { return }
        history = historyStore.list()
        if selectedAlertId == item.id {
            selectedAlertId = filteredHistory.first?.id
        }
        showToast("已删除通知", undoItems: [removed])
    }

    func deleteSelected() {
        let removed = historyStore.deleteMany(selectedIds)
        selectionMode = false
        selectedIds.removeAll()
        history = historyStore.list()
        if let current = selectedAlertId, !history.contains(where: { $0.id == current }) {
            selectedAlertId = filteredHistory.first?.id
        }
        if !removed.isEmpty {
            showToast("已删除 \(removed.count) 条通知", undoItems: removed)
        }
    }

    func cleanup(preset: CleanupPreset) {
        let removed = historyStore.clearMatching(preset: preset, nowMillis: nowMillis)
        history = historyStore.list()
        if let current = selectedAlertId, !history.contains(where: { $0.id == current }) {
            selectedAlertId = filteredHistory.first?.id
        }
        if !removed.isEmpty {
            showToast("已清理 \(removed.count) 条记录", undoItems: removed)
        }
    }

    func undoDelete(_ items: [AlertHistoryItem]) {
        historyStore.restore(items)
        history = historyStore.list()
        toast = nil
        showToast("已恢复 \(items.count) 条通知")
    }

    func selectRelative(offset: Int) {
        let list = filteredHistory
        guard !list.isEmpty else { return }
        if let current = selectedAlertId, let idx = list.firstIndex(where: { $0.id == current }) {
            let nextIdx = min(max(0, idx + offset), list.count - 1)
            selectAlert(list[nextIdx].id)
        } else {
            selectAlert(list[0].id)
        }
    }

    func showToast(_ message: String, undoItems: [AlertHistoryItem]? = nil) {
        toastDismissTask?.cancel()
        toast = ToastBanner(message: message, undoItems: undoItems)
        let seconds: UInt64 = undoItems == nil ? 2_500_000_000 : 5_000_000_000
        toastDismissTask = Task {
            try? await Task.sleep(nanoseconds: seconds)
            if !Task.isCancelled {
                self.toast = nil
            }
        }
    }
}
