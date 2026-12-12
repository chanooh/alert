import Foundation
import XCTest
@testable import AlertCore

final class DurableHistoryTests: XCTestCase {
    private struct Legacy: Codable {
        let items: [AlertHistoryItem]
        let seenIds: [String]
    }

    func testMigrationKeepsUnlimitedHistoryAndOldDedupAcrossRestart() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let legacyURL = dir.appendingPathComponent("history.json")
        let legacyItems = (0..<620).map {
            AlertHistoryItem(id: "event-\($0)", level: .info, title: "old", message: "body", createdAt: Int64($0), read: $0 == 10)
        }
        let legacy = Legacy(items: legacyItems, seenIds: (0..<2200).map { "seen-\($0)" })
        let data = try JSONEncoder().encode(legacy)
        try data.write(to: legacyURL)
        let store = HistoryStore(fileUrl: legacyURL)
        XCTAssertEqual(store.list().count, 620)
        XCTAssertEqual(store.list().first?.id, "event-619")
        XCTAssertTrue(store.list().first { $0.id == "event-10" }?.read == true)
        XCTAssertEqual(store.deleteOne("event-0")?.id, "event-0")
        func event(_ id: String, at: Int64 = 1000) -> SignedAlertEvent {
            AlertVerifier.sign(id: id, deviceId: "d", level: .info, title: "new", message: "body", createdAt: at, secret: "s")
        }
        XCTAssertNil(store.recordIfNew(event("event-0")))
        XCTAssertNil(store.recordIfNew(event("seen-2199")))
        for i in 0..<21 {
            XCTAssertNotNil(store.recordIfNew(event("new-\(i)", at: 1000 + Int64(i))))
        }
        XCTAssertTrue(store.markRead("new-0"))

        let reopened = HistoryStore(fileUrl: legacyURL)
        XCTAssertEqual(reopened.list().count, 640)
        XCTAssertEqual(reopened.list().last?.id, "event-1")
        XCTAssertTrue(reopened.list().first { $0.id == "new-0" }?.read == true)
        XCTAssertNil(reopened.recordIfNew(event("event-0")))
        XCTAssertEqual(try Data(contentsOf: legacyURL), data)
    }

    func testTransactionCachePersistsPrecisionButNotBalancesAndIsVersioned() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let file = dir.appendingPathComponent("parsed.sqlite3")
        let hash = "0x" + String(repeating: "1", count: 64)
        let blockHash = "0x" + String(repeating: "a", count: 64)
        let amount = "0.003498291234567891"
        let result = AlertTxEnrichment(chainId: 56, txHash: hash, methodSelector: "0x12345678",
                                       outLeg: AlertFlowLeg(amountText: "0.0035", symbol: "BNB", rawAmount: amount),
                                       walletTokenBalance: "999", myTokenBalance: "2", blockHeight: 100, blockHash: blockHash,
                                       isFinalized: true)
        let tentative = AlertTxEnrichment(chainId: 56, txHash: hash, blockHeight: 100, blockHash: blockHash)
        let savedAt = Date(timeIntervalSince1970: 10_000)
        do {
            let store = TxEnrichmentStore(fileUrl: file)
            for i in 0..<150 { store.save(result, for: "key-\(i)", at: savedAt) }
            store.save(tentative, for: "tentative", at: savedAt)
        }
        let reopened = TxEnrichmentStore(fileUrl: file)
        let cached = try XCTUnwrap(reopened.entry(for: "key-0"))
        XCTAssertEqual(cached.summary.blockHash, blockHash)
        XCTAssertEqual(cached.summary.methodSelector, "0x12345678")
        XCTAssertEqual(cached.summary.outLeg?.rawAmount, amount)
        XCTAssertNil(cached.summary.walletTokenBalance)
        XCTAssertNil(cached.summary.myTokenBalance)
        XCTAssertFalse(cached.needsRefresh(at: savedAt.addingTimeInterval(100_000)))
        let pending = try XCTUnwrap(reopened.entry(for: "tentative"))
        XCTAssertFalse(pending.needsRefresh(at: savedAt.addingTimeInterval(299)))
        XCTAssertTrue(pending.needsRefresh(at: savedAt.addingTimeInterval(300)))
        XCTAssertNil(TxEnrichmentStore(fileUrl: file, parserVersion: 2).entry(for: "key-0"))
    }
}
