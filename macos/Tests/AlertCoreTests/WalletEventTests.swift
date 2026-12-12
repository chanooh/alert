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

    func testInboxCategoryFilterHidesOuterAndMatchesInnerMint() {
        let now: Int64 = 1_710_000_000_000
        let outerBuy = AlertHistoryItem(
            id: "1", level: .info, title: "WalletMonitor · swap",
            message: "base · swap · tentative\n方向 买入\n花费 0.02 ETH",
            createdAt: now,
            trade: AlertTradeContext(version: 1, chainId: 8453, txHash: "0x" + String(repeating: "1", count: 64), wallet: "0x" + String(repeating: "2", count: 40), token: "0x" + String(repeating: "3", count: 40), target: "", kind: "swap-buy")
        )
        let outerSell = AlertHistoryItem(
            id: "2", level: .info, title: "WalletMonitor · swap",
            message: "base · swap · tentative\n方向 卖出\n实收 0.05 ETH",
            createdAt: now,
            trade: AlertTradeContext(version: 1, chainId: 8453, txHash: "0x" + String(repeating: "4", count: 64), wallet: "0x" + String(repeating: "2", count: 40), token: "0x" + String(repeating: "3", count: 40), target: "", kind: "swap-sell")
        )
        let curveBuy = AlertHistoryItem(
            id: "3", level: .warning, title: "WalletMonitor · curve-buy",
            message: "bsc · curve-buy · tentative\n花费 0.1 BNB",
            createdAt: now,
            trade: AlertTradeContext(version: 1, chainId: 56, txHash: "0x" + String(repeating: "5", count: 64), wallet: "0x" + String(repeating: "2", count: 40), token: "0x" + String(repeating: "6", count: 40), target: "", kind: "curve-buy")
        )
        let batch = AlertHistoryItem(
            id: "4", level: .warning, title: "WalletMonitor · 疑似合约批量分发",
            message: "ethereum · batch-distribution · tentative",
            createdAt: now
        )
        let items = [outerBuy, outerSell, curveBuy, batch]
        XCTAssertEqual(AlertTextParser.filterHistory(items, filter: .all, category: .hideOuter, query: "").map(\.id), ["3", "4"])
        XCTAssertEqual(AlertTextParser.filterHistory(items, filter: .all, category: .hideSells, query: "").map(\.id), ["1", "3", "4"])
        XCTAssertEqual(AlertTextParser.filterHistory(items, filter: .all, category: .innerAndMint, query: "").map(\.id), ["3"])
        XCTAssertEqual(AlertTextParser.filterHistory(items, filter: .all, category: .bridgeAndBatch, query: "").map(\.id), ["4"])
        XCTAssertEqual(AlertTextParser.filterHistory(items, filter: .all, category: .outerOnly, query: "").map(\.id), ["1", "2"])
    }

    func testBtcStructuredEventDisplaysChainExplorerAndKinds() throws {
        let now: Int64 = 1_710_000_000_000
        let txid = String(repeating: "ab", count: 32)
        let wallet = "bc1p" + String(repeating: "q", count: 58)
        let json = """
        {
          "version": 1, "eventId": "btc:\(txid):btc-mint-commit", "family": "btc", "chain": "btc",
          "txId": "\(txid)", "blockHeight": 979743, "observedAt": \(now),
          "wallet": "\(wallet)",
          "groups": ["alpha"], "asset": "commit:split-0fee",
          "kind": "btc-mint-commit", "direction": "unknown", "state": "tentative",
          "protocol": "Ordinals Split", "reason": "Synthetic BTC batch commit test",
          "flows": [{"direction": "out", "asset": "native", "atoms": "500000", "symbol": "BTC", "decimals": 8}]
        }
        """
        let event = try JSONDecoder().decode(WalletEvent.self, from: Data(json.utf8))
        let item = AlertHistoryItem(id: "btc-1", level: .warning, title: "WalletMonitor · BTC 铸造 Commit",
                                    message: "btc · btc-mint-commit · mempool", createdAt: now, walletEvent: event)
        let digest = AlertSummaryDigest.parse(item)
        XCTAssertTrue(digest.isBtc)
        XCTAssertEqual(digest.chainDisplayName, "BTC")
        XCTAssertEqual(digest.actionKind, .mint)
        XCTAssertEqual(digest.txExplorerUrl, "https://mempool.space/tx/\(txid)")
        XCTAssertEqual(digest.walletExplorerUrl, "https://mempool.space/address/\(wallet)")
        XCTAssertEqual(digest.dexScreenerUrl, "")
        XCTAssertEqual(digest.outLeg?.displayText, "0.005 BTC")
        XCTAssertEqual(AlertTextParser.filterHistory([item], filter: .all, category: .innerAndMint, query: "").map(\.id), ["btc-1"])
    }
}
