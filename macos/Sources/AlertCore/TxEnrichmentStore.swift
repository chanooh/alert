import Foundation
import OSLog

public final class TxEnrichmentStore {
    public struct Entry: Codable {
        public let summary: AlertTxEnrichment
        public let savedAt: Date

        public func needsRefresh(at now: Date = Date()) -> Bool {
            !summary.isFinalized && now.timeIntervalSince(savedAt) >= 300
        }
    }

    private let database: LocalAlertDatabase?
    private let parserVersion: Int
    private let log = Logger(subsystem: "dev.chanooh.alert.mac", category: "tx-enrichment")

    public init(fileUrl: URL, parserVersion: Int = 1) {
        self.parserVersion = parserVersion
        do {
            let db = try LocalAlertDatabase(url: fileUrl)
            try db.exec("""
                CREATE TABLE IF NOT EXISTS summaries (
                    key TEXT PRIMARY KEY, parser_version INTEGER NOT NULL, payload BLOB NOT NULL
                ) WITHOUT ROWID
                """)
            self.database = db
        } catch {
            self.database = nil
            log.error("Unable to open transaction summary cache")
        }
    }

    public func entry(for key: String) -> Entry? {
        guard let database else { return nil }
        do {
            return try database.rows("SELECT payload FROM summaries WHERE key=? AND parser_version=?",
                                     [.text(key), .int(Int64(parserVersion))]) {
                try JSONDecoder().decode(Entry.self, from: LocalAlertDatabase.blob($0))
            }.first
        } catch {
            log.error("Unable to read cached transaction summary")
            return nil
        }
    }

    public func save(_ result: AlertTxEnrichment, for key: String, at date: Date = Date()) {
        guard let database else { return }
        do {
            let entry = Entry(summary: result.historicalSummary(), savedAt: date)
            try database.write("""
                INSERT INTO summaries VALUES (?,?,?) ON CONFLICT(key) DO UPDATE
                SET parser_version=excluded.parser_version,payload=excluded.payload
                """, [.text(key), .int(Int64(parserVersion)), .data(try JSONEncoder().encode(entry))])
        } catch {
            log.error("Unable to persist transaction summary")
        }
    }
}
