import Foundation
import XCTest
@testable import AlertCore

final class WalletEventTests: XCTestCase {
    func testServerFixtureAndTamperedExtension() throws {
        let root = (0..<4).reduce(URL(fileURLWithPath: #filePath)) { url, _ in url.deletingLastPathComponent() }
        let wire = try Data(contentsOf: root.appendingPathComponent("protocol-fixtures/wallet-event-v1.json"))
        let now: Int64 = 1_710_000_000_000
        func verify(_ data: Data) -> SignedAlertEvent? {
            AlertVerifier.decodeAndVerify(payload: data, expectedDeviceId: "device-1", secret: "test-secret", nowMillis: now)
        }
        let valid = try XCTUnwrap(verify(wire))
        let wallet = try XCTUnwrap(valid.verifiedWalletEvent)
        let item = AlertHistoryItem(id: valid.id, level: valid.level, title: valid.title, message: valid.message,
                                    createdAt: now, walletEvent: wallet)
        let digest = AlertSummaryDigest.parse(item)
        XCTAssertEqual(digest.actionKind, .outerSell)
        XCTAssertEqual(digest.inLeg?.displayText, "1.23 BNB")
        XCTAssertEqual(digest.groups, ["known"])
        XCTAssertEqual(digest.blockHeight, 58)
        var object = try XCTUnwrap(JSONSerialization.jsonObject(with: wire) as? [String: Any])
        for tampered in ["bad", 5] as [Any] {
            object["walletEvent"] = tampered
            let base = try XCTUnwrap(verify(JSONSerialization.data(withJSONObject: object)))
            XCTAssertNil(base.verifiedWalletEvent)
            XCTAssertEqual(base.message, "legacy body")
        }
        object["message"] = "modified"
        XCTAssertNil(verify(try JSONSerialization.data(withJSONObject: object)))
    }
}
