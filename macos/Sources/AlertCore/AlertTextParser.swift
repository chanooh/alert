import Foundation

public enum ExtractedEntityKind: String, Equatable, Hashable, Sendable {
    case url
    case evmTx
    case evmAddress
    case solanaAddress
    case solanaTx

    public var label: String {
        switch self {
        case .url: return "链接"
        case .evmTx: return "EVM 交易"
        case .evmAddress: return "EVM 地址"
        case .solanaAddress: return "SOL 地址"
        case .solanaTx: return "SOL 交易"
        }
    }

    public var isMonospace: Bool {
        self != .url
    }
}

public struct ExtractedEntity: Identifiable, Equatable, Hashable, Sendable {
    public let kind: ExtractedEntityKind
    public let value: String
    public let displayLabel: String

    public var id: String { "\(kind.rawValue):\(value)" }

    public init(kind: ExtractedEntityKind, value: String, displayLabel: String) {
        self.kind = kind
        self.value = value
        self.displayLabel = displayLabel
    }
}

public struct UrlRangeMatch: Equatable, Sendable {
    public let range: Range<String.Index>
    public let url: String
}

public struct TradeInputCandidates: Equatable, Sendable {
    public let tokenAddresses: [String]
    public let transactionHashes: [String]
    public let preferredToken: String?
    public let preferredTransaction: String?

    public init(tokenAddresses: [String], transactionHashes: [String], preferredToken: String?, preferredTransaction: String?) {
        self.tokenAddresses = tokenAddresses
        self.transactionHashes = transactionHashes
        self.preferredToken = preferredToken
        self.preferredTransaction = preferredTransaction
    }
}

public enum AlertTextParser {
    private static let urlRegex = try! NSRegularExpression(
        pattern: #"https?://[^\s<>"'`\u3000-\u303F\uFF00-\uFFEF]+"#,
        options: [.caseInsensitive]
    )
    private static let evmTxRegex = try! NSRegularExpression(
        pattern: #"(?<![0-9a-fA-F])0x[0-9a-fA-F]{64}(?![0-9a-fA-F])"#
    )
    private static let evmAddressRegex = try! NSRegularExpression(
        pattern: #"(?<![0-9a-fA-F])0x[0-9a-fA-F]{40}(?![0-9a-fA-F])"#
    )
    private static let labeledTokenRegex = try! NSRegularExpression(
        pattern: #"(?:\bca\b|\btoken(?:\s*(?:address|ca|合约|地址))?\b|代币(?:合约|地址|CA)?|合约地址|资产)\s*[:：=#]?\s*(0x[0-9a-fA-F]{40})(?![0-9a-fA-F])|/token/(0x[0-9a-fA-F]{40})(?![0-9a-fA-F])"#,
        options: [.caseInsensitive]
    )
    private static let labeledTxRegex = try! NSRegularExpression(
        pattern: #"(?:\btx(?:\s*(?:hash|id))?\b|\btransaction(?:\s*hash)?\b|交易哈希|交易ID)\s*[:：=#]?\s*(0x[0-9a-fA-F]{64})(?![0-9a-fA-F])|/tx/(0x[0-9a-fA-F]{64})(?![0-9a-fA-F])"#,
        options: [.caseInsensitive]
    )
    private static let labeledWalletRegex = try! NSRegularExpression(
        pattern: #"(?:\b(?:wallet|trader|sender|recipient|owner)\b|钱包|玩家|交易者|发送者|接收者|持有者)\s*(?:地址)?\s*[:：=#]?\s*(0x[0-9a-fA-F]{40})(?![0-9a-fA-F])"#,
        options: [.caseInsensitive]
    )
    private static let base58Regex = try! NSRegularExpression(
        pattern: #"(?<![1-9A-HJ-NP-Za-km-z])[1-9A-HJ-NP-Za-km-z]{32,90}(?![1-9A-HJ-NP-Za-km-z])"#
    )
    private static let trailingPunct: Set<Character> = [".", ",", ";", ":", "!", "?", ")", "]", "}", "\"", "'"]

    public static func findUrls(in text: String) -> [UrlRangeMatch] {
        guard !text.isEmpty else { return [] }
        let nsRange = NSRange(text.startIndex..<text.endIndex, in: text)
        var results: [UrlRangeMatch] = []
        for match in urlRegex.matches(in: text, range: nsRange) {
            guard var range = Range(match.range, in: text) else { continue }
            while range.lowerBound < range.upperBound {
                let prev = text.index(before: range.upperBound)
                let ch = text[prev]
                guard trailingPunct.contains(ch) else { break }
                if ch == ")" {
                    let candidate = text[range]
                    let opens = candidate.filter { $0 == "(" }.count
                    let closes = candidate.filter { $0 == ")" }.count
                    if opens >= closes { break }
                }
                range = range.lowerBound..<prev
            }
            let cleaned = String(text[range])
            if cleaned.count > 8 {
                results.append(UrlRangeMatch(range: range, url: cleaned))
            }
        }
        return results
    }

    public static func extractEntities(from text: String) -> [ExtractedEntity] {
        guard !text.isEmpty else { return [] }
        var out: [ExtractedEntity] = []
        var seen = Set<String>()

        func appendUnique(_ kind: ExtractedEntityKind, _ value: String, _ display: String) {
            let key = "\(kind.rawValue):\(value)"
            if seen.insert(key).inserted {
                out.append(ExtractedEntity(kind: kind, value: value, displayLabel: display))
            }
        }

        for m in findUrls(in: text) {
            appendUnique(.url, m.url, displayUrl(m.url))
        }

        let fullRange = NSRange(text.startIndex..<text.endIndex, in: text)

        for match in evmTxRegex.matches(in: text, range: fullRange) {
            if let r = Range(match.range, in: text) {
                let value = String(text[r])
                appendUnique(.evmTx, value, abbreviate(value, head: 8, tail: 6))
            }
        }

        for match in evmAddressRegex.matches(in: text, range: fullRange) {
            if let r = Range(match.range, in: text) {
                let value = String(text[r])
                appendUnique(.evmAddress, value, abbreviate(value, head: 6, tail: 4))
            }
        }

        for match in base58Regex.matches(in: text, range: fullRange) {
            if let r = Range(match.range, in: text) {
                let value = String(text[r])
                if value.lowercased().hasPrefix("0x") { continue }
                guard looksLikeSolanaBase58(value) else { continue }
                let kind: ExtractedEntityKind = value.count >= 64 ? .solanaTx : .solanaAddress
                appendUnique(kind, value, abbreviate(value, head: 6, tail: 4))
            }
        }

        return out
    }

    public static func tradeInputCandidates(from text: String) -> TradeInputCandidates {
        func unique(_ values: [String]) -> [String] {
            var seen = Set<String>()
            return values.filter { seen.insert($0.lowercased()).inserted }
        }
        func labeled(_ regex: NSRegularExpression) -> [String] {
            let range = NSRange(text.startIndex..<text.endIndex, in: text)
            return unique(regex.matches(in: text, range: range).compactMap { match in
                for index in 1..<match.numberOfRanges {
                    if let range = Range(match.range(at: index), in: text) { return String(text[range]) }
                }
                return nil
            })
        }
        let entities = extractEntities(from: text)
        let tokens = unique(entities.filter { $0.kind == .evmAddress }.map(\.value))
        let transactions = unique(entities.filter { $0.kind == .evmTx }.map(\.value))
        let wallets = Set(labeled(labeledWalletRegex).map { $0.lowercased() })
        let unlabeledTokens = tokens.filter { !wallets.contains($0.lowercased()) }
        func preferred(_ matches: [String], _ all: [String]) -> String? {
            if matches.count == 1 { return matches[0] }
            if matches.isEmpty && all.count == 1 { return all[0] }
            return nil
        }
        return TradeInputCandidates(tokenAddresses: tokens, transactionHashes: transactions,
                                    preferredToken: preferred(labeled(labeledTokenRegex), unlabeledTokens),
                                    preferredTransaction: preferred(labeled(labeledTxRegex), transactions))
    }

    public static func solanaTradeInputCandidates(from text: String) -> TradeInputCandidates {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        var seen = Set<String>()
        let values = base58Regex.matches(in: text, range: range).compactMap { match -> String? in
            guard let r = Range(match.range, in: text) else { return nil }
            let value = String(text[r])
            return seen.insert(value).inserted ? value : nil
        }
        let tokens = values.filter { TradeManualInput.isBase58($0, bytes: 32) }
        let signatures = values.filter { TradeManualInput.isBase58($0, bytes: 64) }
        func preferred(_ labels: String, _ values: [String]) -> String? {
            let tagged = values.filter { value in
                let pattern = "(?i:\\b(?:\(labels))\\b|/(?:\(labels))/|代币(?:地址)?|交易签名)\\s*[:：=#]?\\s*" + value
                return text.range(of: pattern, options: .regularExpression) != nil
            }
            return tagged.count == 1 ? tagged[0] : tagged.isEmpty && values.count == 1 ? values[0] : nil
        }
        return TradeInputCandidates(tokenAddresses: tokens, transactionHashes: signatures,
            preferredToken: preferred("mint|token|ca", tokens), preferredTransaction: preferred("tx|signature|transaction", signatures))
    }

    private static func looksLikeSolanaBase58(_ value: String) -> Bool {
        guard (32...44).contains(value.count) || (64...90).contains(value.count) else { return false }
        var hasDigit = false
        var hasLower = false
        var hasUpper = false
        for ch in value {
            if ch >= "1" && ch <= "9" { hasDigit = true }
            else if ch >= "a" && ch <= "z" { hasLower = true }
            else if ch >= "A" && ch <= "Z" { hasUpper = true }
        }
        return hasDigit && hasLower && hasUpper
    }

    public static func abbreviate(_ value: String, head: Int = 6, tail: Int = 4) -> String {
        guard value.count > head + tail + 3 else { return value }
        return "\(value.prefix(head))…\(value.suffix(tail))"
    }

    public static func displayUrl(_ raw: String) -> String {
        guard let url = URL(string: raw), let host = url.host, !host.isEmpty else {
            return abbreviate(raw, head: 24, tail: 10)
        }
        let cleanHost = host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
        let path = url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if path.isEmpty { return cleanHost }
        let formattedPath = "/\(path)"
        if formattedPath.count <= 24 { return "\(cleanHost)\(formattedPath)" }
        return "\(cleanHost)\(formattedPath.prefix(12))…\(formattedPath.suffix(8))"
    }

    public static func filterHistory(
        _ items: [AlertHistoryItem],
        filter: InboxFilter,
        category: InboxCategoryFilter = .all,
        query: String
    ) -> [AlertHistoryItem] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return items.filter { item in
            let matchesFilter: Bool
            switch filter {
            case .all: matchesFilter = true
            case .unread: matchesFilter = !item.read
            case .critical: matchesFilter = item.level == .critical
            case .urgent: matchesFilter = item.level == .urgent
            case .warning: matchesFilter = item.level == .warning
            case .info: matchesFilter = item.level == .info
            }
            guard matchesFilter else { return false }
            if category != .all {
                let kind = AlertSummaryDigest.parse(item).actionKind
                guard category.matches(kind) else { return false }
            }
            guard !trimmed.isEmpty else { return true }
            return item.title.localizedCaseInsensitiveContains(trimmed)
                || item.message.localizedCaseInsensitiveContains(trimmed)
        }
    }

    public static func matchesCleanup(
        _ item: AlertHistoryItem,
        preset: CleanupPreset,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> Bool {
        switch preset {
        case .infoOnly:
            return item.level == .info
        case .infoAndWarning:
            return item.level == .info || item.level == .warning
        case .oldRead24h:
            return item.read && (nowMillis - item.createdAt) >= 24 * 60 * 60 * 1000
        case .allRead:
            return item.read
        case .all:
            return true
        }
    }

    public static func formatRelativeTime(
        _ timestampMillis: Int64,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> String {
        let diff = nowMillis - timestampMillis
        let date = Date(timeIntervalSince1970: Double(timestampMillis) / 1000.0)
        if diff < 0 {
            return shortDateFormatter.string(from: date)
        }
        let sec = diff / 1000
        let min = sec / 60
        let hr = min / 60
        if sec < 45 { return "刚刚" }
        if min < 60 { return "\(min) 分钟前" }
        if hr < 6 { return "\(hr) 小时前" }

        let nowDate = Date(timeIntervalSince1970: Double(nowMillis) / 1000.0)
        let cal = Calendar.current
        if cal.isDate(date, inSameDayAs: nowDate) {
            return "今天 \(timeOnlyFormatter.string(from: date))"
        }
        if let yesterday = cal.date(byAdding: .day, value: -1, to: nowDate),
           cal.isDate(date, inSameDayAs: yesterday) {
            return "昨天 \(timeOnlyFormatter.string(from: date))"
        }
        return shortDateFormatter.string(from: date)
    }

    public static func formatFullTime(_ timestampMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(timestampMillis) / 1000.0)
        return fullDateFormatter.string(from: date)
    }

    public static func formatRemainingMute(_ remainingMillis: Int64) -> String {
        guard remainingMillis > 0 else { return "已到期" }
        let totalMinutes = max(1, (remainingMillis + 59_999) / 60_000)
        let hours = totalMinutes / 60
        let minutes = totalMinutes % 60
        if hours > 0 && minutes > 0 { return "\(hours) 小时 \(minutes) 分钟" }
        if hours > 0 { return "\(hours) 小时" }
        return "\(minutes) 分钟"
    }

    private static let timeOnlyFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()

    private static let shortDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "MM-dd HH:mm"
        return f
    }()

    private static let fullDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f
    }()
}
