import Foundation
import OSLog

public final class HistoryStore {
    private struct Snapshot: Codable {
        let items: [AlertHistoryItem]
        let seenIds: [String]
    }

    private let log = Logger(subsystem: "dev.chanooh.alert.mac", category: "history")
    private var database: LocalAlertDatabase?
    private var items: [AlertHistoryItem] = []
    private var seenInSession = Set<String>()

    public init(fileUrl: URL) {
        do {
            let db = try LocalAlertDatabase(url: fileUrl.deletingPathExtension().appendingPathExtension("sqlite3"))
            try db.exec("""
                CREATE TABLE IF NOT EXISTS alerts (id TEXT PRIMARY KEY, created_at INTEGER NOT NULL, payload BLOB NOT NULL);
                CREATE INDEX IF NOT EXISTS alerts_by_time ON alerts(created_at DESC, id);
                CREATE TABLE IF NOT EXISTS seen (id TEXT PRIMARY KEY) WITHOUT ROWID;
                CREATE TABLE IF NOT EXISTS migrations (id TEXT PRIMARY KEY) WITHOUT ROWID;
                """)
            try db.transaction {
                if try db.rows("SELECT 1 FROM migrations WHERE id='json-v1'", [], { _ in true }).isEmpty {
                    if let previous = try Self.legacySnapshot(fileUrl) {
                        for item in previous.items { try Self.upsert(item, db) }
                        for id in previous.seenIds {
                            try db.write("INSERT OR IGNORE INTO seen VALUES (?)", [.text(id)])
                        }
                    }
                    try db.write("INSERT INTO migrations VALUES ('json-v1')")
                }
            }
            let decoder = JSONDecoder()
            items = try db.rows("SELECT payload FROM alerts ORDER BY created_at DESC, id") {
                try decoder.decode(AlertHistoryItem.self, from: LocalAlertDatabase.blob($0))
            }
            database = db
        } catch {
            log.error("Unable to open or migrate alert history; keeping the source file unchanged")
            if let previous = try? Self.legacySnapshot(fileUrl) {
                items = previous.items.sorted(by: Self.newer)
                seenInSession = Set(previous.seenIds).union(items.map(\.id))
            }
        }
    }

    public func list() -> [AlertHistoryItem] { items }

    /// Keep deleted IDs so broker retries cannot bring a cleared notification back.
    @discardableResult
    public func recordIfNew(_ event: SignedAlertEvent, localTest: Bool = false) -> AlertHistoryItem? {
        guard !seenInSession.contains(event.id) else { return nil }
        let item = AlertHistoryItem(
            id: event.id, level: event.level, title: event.title, message: event.message, createdAt: event.createdAt,
            localTest: localTest, trade: event.trade, walletEvent: localTest ? nil : event.verifiedWalletEvent
        )
        if let db = database {
            do {
                let inserted = try db.transaction {
                    guard try db.write("INSERT OR IGNORE INTO seen VALUES (?)", [.text(item.id)]) == 1 else { return false }
                    try Self.upsert(item, db)
                    return true
                }
                guard inserted else { return nil }
            } catch {
                log.error("Unable to persist an alert; displaying this occurrence in memory")
                seenInSession.insert(item.id)
            }
        } else {
            seenInSession.insert(item.id)
        }
        var left = 0, right = items.count
        while left < right {
            let mid = left + (right - left) / 2
            if Self.newer(items[mid], item) { left = mid + 1 } else { right = mid }
        }
        items.insert(item, at: left)
        return item
    }

    @discardableResult
    public func markRead(_ id: String) -> Bool {
        guard let index = items.firstIndex(where: { $0.id == id }), !items[index].read else { return false }
        var updated = items[index]
        updated.read = true
        guard change(upserts: [updated]) else { return false }
        items[index] = updated
        return true
    }

    @discardableResult
    public func markAllRead() -> Int {
        let indices = items.indices.filter { !items[$0].read }
        let updated = indices.map { index -> AlertHistoryItem in
            var item = items[index]
            item.read = true
            return item
        }
        guard change(upserts: updated) else { return 0 }
        for (index, item) in zip(indices, updated) { items[index] = item }
        return updated.count
    }

    @discardableResult
    public func deleteOne(_ id: String) -> AlertHistoryItem? {
        deleteMany([id]).first
    }

    @discardableResult
    public func deleteMany(_ ids: Set<String>) -> [AlertHistoryItem] {
        guard !ids.isEmpty else { return [] }
        let removed = items.filter { ids.contains($0.id) }
        guard !removed.isEmpty, change(deletes: removed.map(\.id)) else { return [] }
        items.removeAll { ids.contains($0.id) }
        return removed
    }

    @discardableResult
    public func clearMatching(
        preset: CleanupPreset,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [AlertHistoryItem] {
        deleteMany(Set(items.lazy.filter { AlertTextParser.matchesCleanup($0, preset: preset, nowMillis: nowMillis) }.map(\.id)))
    }

    public func restore(_ restored: [AlertHistoryItem]) {
        guard !restored.isEmpty, change(upserts: restored) else { return }
        let ids = Set(restored.map(\.id))
        items.removeAll { ids.contains($0.id) }
        items.append(contentsOf: restored)
        items.sort(by: Self.newer)
        if database == nil { seenInSession.formUnion(ids) }
    }

    private func change(upserts: [AlertHistoryItem] = [], deletes: [String] = []) -> Bool {
        guard let db = database, !upserts.isEmpty || !deletes.isEmpty else { return true }
        do {
            try db.transaction {
                for item in upserts { try Self.upsert(item, db) }
                for id in deletes { try db.write("DELETE FROM alerts WHERE id=?", [.text(id)]) }
            }
            return true
        } catch {
            log.error("Unable to update alert history")
            return false
        }
    }

    private static func upsert(_ item: AlertHistoryItem, _ db: LocalAlertDatabase) throws {
        try db.write("INSERT INTO alerts VALUES (?,?,?) ON CONFLICT(id) DO UPDATE SET created_at=excluded.created_at,payload=excluded.payload",
                     [.text(item.id), .int(item.createdAt), .data(try JSONEncoder().encode(item))])
        try db.write("INSERT OR IGNORE INTO seen VALUES (?)", [.text(item.id)])
    }

    private static func newer(_ a: AlertHistoryItem, _ b: AlertHistoryItem) -> Bool {
        a.createdAt != b.createdAt ? a.createdAt > b.createdAt : a.id < b.id
    }

    private static func legacySnapshot(_ url: URL) throws -> Snapshot? {
        do {
            return try JSONDecoder().decode(Snapshot.self, from: Data(contentsOf: url))
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile || error.code == .fileNoSuchFile {
            return nil
        }
    }
}
