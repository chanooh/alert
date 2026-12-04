import Foundation

public final class HistoryStore {
    private struct Snapshot: Codable {
        let items: [AlertHistoryItem]
        let seenIds: [String]
    }

    private let fileUrl: URL
    private let maxItems = 500
    private let maxSeenIds = 2000

    private var items: [AlertHistoryItem] = []
    private var seenIds: [String] = []
    private var seenSet = Set<String>()

    public init(fileUrl: URL) {
        self.fileUrl = fileUrl
        load()
    }

    public func list() -> [AlertHistoryItem] {
        items
    }

    /// Inserts an alert if its ID has never been observed before.
    /// Critical for Mac read-only mirror mode where the server retries un-ACKed events.
    @discardableResult
    public func recordIfNew(_ event: SignedAlertEvent, localTest: Bool = false) -> AlertHistoryItem? {
        guard !seenSet.contains(event.id) else { return nil }
        seenSet.insert(event.id)
        seenIds.insert(event.id, at: 0)
        if seenIds.count > maxSeenIds {
            let overflow = seenIds[maxSeenIds...]
            for old in overflow { seenSet.remove(old) }
            seenIds = Array(seenIds.prefix(maxSeenIds))
        }

        let item = AlertHistoryItem(
            id: event.id,
            level: event.level,
            title: event.title,
            message: event.message,
            createdAt: event.createdAt,
            receivedAt: Int64(Date().timeIntervalSince1970 * 1000),
            read: false,
            localTest: localTest,
            trade: event.trade,
            walletEvent: localTest ? nil : event.verifiedWalletEvent
        )
        items.removeAll { $0.id == item.id }
        items.insert(item, at: 0)
        items.sort { $0.createdAt > $1.createdAt }
        if items.count > maxItems {
            items = Array(items.prefix(maxItems))
        }
        persist()
        return item
    }

    @discardableResult
    public func markRead(_ id: String) -> Bool {
        guard let idx = items.firstIndex(where: { $0.id == id }), !items[idx].read else {
            return false
        }
        items[idx].read = true
        persist()
        return true
    }

    @discardableResult
    public func markAllRead() -> Int {
        var count = 0
        for idx in items.indices where !items[idx].read {
            items[idx].read = true
            count += 1
        }
        if count > 0 { persist() }
        return count
    }

    @discardableResult
    public func deleteOne(_ id: String) -> AlertHistoryItem? {
        guard let idx = items.firstIndex(where: { $0.id == id }) else { return nil }
        let removed = items.remove(at: idx)
        persist()
        return removed
    }

    @discardableResult
    public func deleteMany(_ ids: Set<String>) -> [AlertHistoryItem] {
        guard !ids.isEmpty else { return [] }
        let removed = items.filter { ids.contains($0.id) }
        guard !removed.isEmpty else { return [] }
        items.removeAll { ids.contains($0.id) }
        persist()
        return removed
    }

    @discardableResult
    public func clearMatching(
        preset: CleanupPreset,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [AlertHistoryItem] {
        let removed = items.filter { AlertTextParser.matchesCleanup($0, preset: preset, nowMillis: nowMillis) }
        guard !removed.isEmpty else { return [] }
        let removeIds = Set(removed.map(\.id))
        items.removeAll { removeIds.contains($0.id) }
        persist()
        return removed
    }

    public func restore(_ restored: [AlertHistoryItem]) {
        guard !restored.isEmpty else { return }
        let restoredIds = Set(restored.map(\.id))
        items.removeAll { restoredIds.contains($0.id) }
        items.append(contentsOf: restored)
        items.sort { $0.createdAt > $1.createdAt }
        if items.count > maxItems {
            items = Array(items.prefix(maxItems))
        }
        persist()
    }

    private func load() {
        guard let data = try? Data(contentsOf: fileUrl),
              let snapshot = try? JSONDecoder().decode(Snapshot.self, from: data)
        else { return }
        items = snapshot.items.sorted { $0.createdAt > $1.createdAt }.prefix(maxItems).map { $0 }
        seenIds = Array(snapshot.seenIds.prefix(maxSeenIds))
        seenSet = Set(seenIds)
    }

    private func persist() {
        let dir = fileUrl.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let snapshot = Snapshot(items: items, seenIds: seenIds)
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        let tmp = fileUrl.appendingPathExtension("tmp")
        try? data.write(to: tmp, options: .atomic)
        try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: tmp.path)
        _ = try? FileManager.default.replaceItemAt(fileUrl, withItemAt: tmp)
    }
}
