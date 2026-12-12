import Foundation

public enum AlertLevel: String, Codable, CaseIterable, Sendable {
    case info
    case warning
    case urgent
    case critical

    public var displayName: String {
        switch self {
        case .critical: return "Critical 严重"
        case .urgent: return "Urgent 紧急"
        case .warning: return "Warning 提醒"
        case .info: return "Info 通知"
        }
    }

    public var shortLabel: String {
        rawValue.uppercased()
    }
}

public struct AlertTradeContext: Codable, Equatable, Hashable, Sendable {
    public let version: Int
    public let chainId: Int
    public let txHash: String
    public let wallet: String
    public let token: String
    public let target: String
    public let kind: String

    public init(version: Int = 1, chainId: Int, txHash: String, wallet: String, token: String, target: String, kind: String) {
        self.version = version; self.chainId = chainId; self.txHash = txHash
        self.wallet = wallet; self.token = token; self.target = target; self.kind = kind
    }
}

public struct SignedAlertEvent: Codable, Equatable, Sendable {
    public let id: String
    public let deviceId: String
    public let level: AlertLevel
    public let title: String
    public let message: String
    public let createdAt: Int64
    public let signature: String
    public let trade: AlertTradeContext?
    let walletEvent: String?
    let walletEventSignature: String?
    public internal(set) var verifiedWalletEvent: WalletEvent? = nil

    private enum CodingKeys: String, CodingKey {
        case id, deviceId, level, title, message, createdAt, signature, trade, walletEvent, walletEventSignature
    }

    public init(
        id: String,
        deviceId: String,
        level: AlertLevel,
        title: String,
        message: String,
        createdAt: Int64,
        signature: String,
        trade: AlertTradeContext? = nil
    ) {
        self.id = id
        self.deviceId = deviceId
        self.level = level
        self.title = title
        self.message = message
        self.createdAt = createdAt
        self.signature = signature
        self.trade = trade
        self.walletEvent = nil
        self.walletEventSignature = nil
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        deviceId = try c.decode(String.self, forKey: .deviceId)
        level = try c.decode(AlertLevel.self, forKey: .level)
        title = try c.decode(String.self, forKey: .title)
        message = try c.decode(String.self, forKey: .message)
        createdAt = try c.decode(Int64.self, forKey: .createdAt)
        signature = try c.decode(String.self, forKey: .signature)
        trade = try c.decodeIfPresent(AlertTradeContext.self, forKey: .trade)
        walletEvent = try? c.decode(String.self, forKey: .walletEvent)
        walletEventSignature = try? c.decode(String.self, forKey: .walletEventSignature)
    }

    public var canonicalString: String {
        var fields = [id, deviceId, level.rawValue, String(createdAt), title, message]
        if let trade {
            fields += ["trade-v1", String(trade.version), String(trade.chainId), trade.txHash, trade.wallet, trade.token, trade.target, trade.kind]
        }
        return fields.joined(separator: "\n")
    }
}

public struct AlertHistoryItem: Codable, Identifiable, Equatable, Hashable, Sendable {
    public let id: String
    public let level: AlertLevel
    public let title: String
    public let message: String
    public let createdAt: Int64
    public let receivedAt: Int64
    public var read: Bool
    public let localTest: Bool
    public let trade: AlertTradeContext?
    public let walletEvent: WalletEvent?

    public init(
        id: String,
        level: AlertLevel,
        title: String,
        message: String,
        createdAt: Int64,
        receivedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        read: Bool = false,
        localTest: Bool = false,
        trade: AlertTradeContext? = nil,
        walletEvent: WalletEvent? = nil
    ) {
        self.id = id
        self.level = level
        self.title = title
        self.message = message
        self.createdAt = createdAt
        self.receivedAt = receivedAt
        self.read = read
        self.localTest = localTest
        self.trade = trade
        self.walletEvent = walletEvent
    }
}

public enum InboxFilter: String, CaseIterable, Identifiable, Sendable {
    case all
    case unread
    case critical
    case urgent
    case warning
    case info

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .all: return "全部"
        case .unread: return "未读"
        case .critical: return "Critical"
        case .urgent: return "Urgent"
        case .warning: return "Warning"
        case .info: return "Info"
        }
    }
}

public enum InboxCategoryFilter: String, CaseIterable, Identifiable, Sendable {
    case all
    case hideOuter
    case hideSells
    case innerAndMint
    case bridgeAndBatch
    case outerOnly

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .all: return "全部类型"
        case .hideOuter: return "隐藏外盘"
        case .hideSells: return "隐藏卖出"
        case .innerAndMint: return "内盘 / 打新"
        case .bridgeAndBatch: return "跨链 / 分发"
        case .outerOnly: return "仅看外盘"
        }
    }

    public func matches(_ kind: AlertActionBadgeKind) -> Bool {
        switch self {
        case .all:
            return true
        case .hideOuter:
            return kind != .outerBuy && kind != .outerSell && kind != .outerSwap
        case .hideSells:
            return kind != .outerSell && kind != .innerSell
        case .innerAndMint:
            switch kind {
            case .launchBuy, .innerBuy, .curveCandidate, .mint, .mintAssisted, .ido, .paidCluster:
                return true
            default:
                return false
            }
        case .bridgeAndBatch:
            return kind == .bridge || kind == .batchGas
        case .outerOnly:
            return kind == .outerBuy || kind == .outerSell || kind == .outerSwap
        }
    }
}

public enum CleanupPreset: String, CaseIterable, Identifiable, Sendable {
    case infoOnly
    case infoAndWarning
    case oldRead24h
    case allRead
    case all

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .infoOnly: return "清空 Info 通知"
        case .infoAndWarning: return "清空 Info 与 Warning"
        case .oldRead24h: return "清空 24 小时前已读"
        case .allRead: return "清空全部已读"
        case .all: return "清空全部本地记录"
        }
    }

    public var subtitle: String {
        switch self {
        case .infoOnly: return "移除所有普通信息类通知"
        case .infoAndWarning: return "保留 Urgent 与 Critical 重要告警"
        case .oldRead24h: return "移除超过 24 小时且已读的记录"
        case .allRead: return "仅保留未读记录"
        case .all: return "仅清除 Mac 本地历史，不影响手机与服务端"
        }
    }
}

public struct AppConfig: Codable, Equatable, Sendable {
    public var mqttBroker: String = ""
    public var mqttUsername: String = ""
    public var deviceId: String = ""
    public var serverBaseUrl: String = ""
    public var notificationsEnabled: Bool = true
    public var soundEnabled: Bool = true
    public var silentMode: Bool = false
    public var muteUntilMillis: Int64 = 0
    public var trade: TradeSettings = TradeSettings()

    public init(
        mqttBroker: String = "",
        mqttUsername: String = "",
        deviceId: String = "",
        serverBaseUrl: String = "",
        notificationsEnabled: Bool = true,
        soundEnabled: Bool = true,
        silentMode: Bool = false,
        muteUntilMillis: Int64 = 0,
        trade: TradeSettings = TradeSettings()
    ) {
        self.mqttBroker = mqttBroker
        self.mqttUsername = mqttUsername
        self.deviceId = deviceId
        self.serverBaseUrl = serverBaseUrl
        self.notificationsEnabled = notificationsEnabled
        self.soundEnabled = soundEnabled
        self.silentMode = silentMode
        self.muteUntilMillis = muteUntilMillis
        self.trade = trade
    }

    private enum CodingKeys: String, CodingKey {
        case mqttBroker
        case mqttUsername
        case deviceId
        case serverBaseUrl
        case notificationsEnabled
        case soundEnabled
        case silentMode
        case muteUntilMillis
        case trade
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        mqttBroker = try c.decodeIfPresent(String.self, forKey: .mqttBroker) ?? ""
        mqttUsername = try c.decodeIfPresent(String.self, forKey: .mqttUsername) ?? ""
        deviceId = try c.decodeIfPresent(String.self, forKey: .deviceId) ?? ""
        serverBaseUrl = try c.decodeIfPresent(String.self, forKey: .serverBaseUrl) ?? ""
        notificationsEnabled = try c.decodeIfPresent(Bool.self, forKey: .notificationsEnabled) ?? true
        soundEnabled = try c.decodeIfPresent(Bool.self, forKey: .soundEnabled) ?? true
        silentMode = try c.decodeIfPresent(Bool.self, forKey: .silentMode) ?? false
        muteUntilMillis = try c.decodeIfPresent(Int64.self, forKey: .muteUntilMillis) ?? 0
        trade = try c.decodeIfPresent(TradeSettings.self, forKey: .trade) ?? TradeSettings()
    }

    public func isEffectivelySilent(nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        silentMode || muteUntilMillis > nowMillis
    }

    public func remainingMuteMillis(nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Int64 {
        max(0, muteUntilMillis - nowMillis)
    }
}

public enum MqttConnectionPhase: String, Equatable, Sendable {
    case unconfigured
    case connecting
    case subscribed
    case reconnecting
    case error
}

public struct MqttRuntimeStatus: Equatable, Sendable {
    public var phase: MqttConnectionPhase = .unconfigured
    public var lastConnectedAt: Int64 = 0
    public var lastEventAt: Int64 = 0
    public var rejectedCount: Int = 0
    public var lastError: String = ""

    public init(
        phase: MqttConnectionPhase = .unconfigured,
        lastConnectedAt: Int64 = 0,
        lastEventAt: Int64 = 0,
        rejectedCount: Int = 0,
        lastError: String = ""
    ) {
        self.phase = phase
        self.lastConnectedAt = lastConnectedAt
        self.lastEventAt = lastEventAt
        self.rejectedCount = rejectedCount
        self.lastError = lastError
    }

    public var shortLabel: String {
        switch phase {
        case .subscribed: return "MQTT 已订阅"
        case .connecting: return "连接中…"
        case .reconnecting: return "重连中…"
        case .error: return lastError.isEmpty ? "连接异常" : "异常: \(lastError)"
        case .unconfigured: return "未配置"
        }
    }
}

public struct ServerHealthResult: Equatable, Sendable {
    public let reachable: Bool
    public let mqttConnected: Bool
    public let pendingAlerts: Int
    public let latencyMs: Int
    public let error: String

    public init(
        reachable: Bool,
        mqttConnected: Bool = false,
        pendingAlerts: Int = 0,
        latencyMs: Int = 0,
        error: String = ""
    ) {
        self.reachable = reachable
        self.mqttConnected = mqttConnected
        self.pendingAlerts = pendingAlerts
        self.latencyMs = latencyMs
        self.error = error
    }
}
