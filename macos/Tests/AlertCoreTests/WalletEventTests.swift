import Foundation
import XCTest
@testable import AlertCore

final class WalletEventTests: XCTestCase {
    func testCompactFlowDisplayPreservesSignedAmountAndUnknownPrecision() {
        let amount = WalletEvent.Flow(direction: "out", asset: "native", atoms: "3498291234567891", symbol: "BNB", decimals: 18)
        let large = WalletEvent.Flow(direction: "in", asset: "native", atoms: "12829500123456789", symbol: "TKN", decimals: 9)
        let unknown = WalletEvent.Flow(direction: "in", asset: "native", atoms: "9007199254740993", symbol: nil, decimals: nil)
        let unknownToken = WalletEvent.Flow(direction: "out", asset: "0x3bcb111122223333444455556666777788883a40", atoms: "26955867627646126914783608", symbol: nil, decimals: nil)
        XCTAssertEqual(amount.display.displayText, "0.0035 BNB")
        XCTAssertEqual(amount.atoms, "3498291234567891")
        XCTAssertEqual(large.display.displayText, "12.83M TKN")
        XCTAssertEqual(unknown.display.displayText, "9007199254740993 原子单位")
        XCTAssertEqual(unknownToken.display.displayText, "0x3bcb…3a40")
        XCTAssertEqual(unknownToken.display.rawAmount, "26955867627646126914783608")
    }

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
        var assistedObject = try XCTUnwrap(JSONSerialization.jsonObject(with: JSONEncoder().encode(wallet)) as? [String: Any])
        assistedObject["kind"] = "nft-mint-assisted"
        assistedObject["reason"] = "受监控钱包为其他预留地址执行铸造"
        let assistedEvent = try JSONDecoder().decode(WalletEvent.self, from: JSONSerialization.data(withJSONObject: assistedObject))
        let assisted = AlertHistoryItem(id: valid.id, level: valid.level, title: valid.title, message: valid.message,
                                        createdAt: now, walletEvent: assistedEvent)
        let assistedDigest = AlertSummaryDigest.parse(assisted)
        XCTAssertEqual(assistedDigest.actionKind, .mintAssisted)
        XCTAssertFalse(assistedDigest.isNftMint)
        XCTAssertTrue(assistedDigest.reasonNote.contains("其他预留地址"))
        assistedObject["kind"] = "swap"
        assistedObject["confidence"] = "okx-v3-receiver+swap+token-flow+unwrap"
        let estimatedEvent = try JSONDecoder().decode(WalletEvent.self, from: JSONSerialization.data(withJSONObject: assistedObject))
        let estimated = AlertHistoryItem(id: valid.id, level: valid.level, title: valid.title, message: valid.message,
                                         createdAt: now, walletEvent: estimatedEvent)
        XCTAssertEqual(AlertSummaryDigest.parse(estimated).inLeg?.isEstimated, true)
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
