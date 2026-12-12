import XCTest
@testable import AlertCore

final class TradeNoticeIntentTests: XCTestCase {
    private let ca = "0x" + String(repeating: "a", count: 40)
    private let txHash = "0x" + String(repeating: "b", count: 64)
    private let usdt = "0x55d398326f99059ff775485246999027b3197955"

    private func notice(_ kind: String, token: String, chainId: Int = 56) -> AlertHistoryItem {
        let trade = AlertTradeContext(chainId: chainId, txHash: txHash, wallet: "", token: token, target: "", kind: kind)
        return AlertHistoryItem(id: "fixture", level: .info, title: "WalletMonitor · swap", message: "", createdAt: 0, trade: trade)
    }

    func testDirectionalOuterNoticeKeepsTheSourceAndEntersRightSide() throws {
        let buy = notice("swap-buy", token: ca, chainId: 99901)
        let buyIntent = try XCTUnwrap(TradeNoticeIntent.resolve(buy))
        XCTAssertEqual(buyIntent.chainId, 99901)
        XCTAssertEqual(buyIntent.route, .outerDex)
        XCTAssertEqual(buyIntent.side, .buy)
        XCTAssertEqual(buyIntent.token(in: buy), ca)
        XCTAssertEqual(buyIntent.sourceHash(in: buy), txHash)
        let sell = notice("swap-sell", token: ca)
        let sellIntent = try XCTUnwrap(TradeNoticeIntent.resolve(sell))
        XCTAssertEqual(sellIntent.route, .outerDex)
        XCTAssertEqual(sellIntent.side, .sell)
        XCTAssertTrue(sellIntent.isReady(in: sell))
    }

    func testLegacySwapDoesNotGuessSideOrUseQuoteAsTarget() throws {
        let legacy = notice("swap", token: usdt)
        let intent = try XCTUnwrap(TradeNoticeIntent.resolve(legacy))
        XCTAssertEqual(intent.route, .outerDex)
        XCTAssertNil(intent.side)
        XCTAssertFalse(intent.isReady(in: legacy))
        XCTAssertNil(intent.token(in: legacy))
        XCTAssertEqual(intent.token(in: notice("swap", token: ca)), ca)
        XCTAssertFalse(intent.isReady(in: notice("swap", token: "")))
    }

    func testKnownCurveStillUsesInnerAndCanDeriveTokenFromTheTransaction() throws {
        for kind in ["curve-buy", "launch-buy", "curve-candidate"] {
            let item = notice(kind, token: "")
            let intent = try XCTUnwrap(TradeNoticeIntent.resolve(item))
            XCTAssertEqual(intent.route, .innerCurve)
            XCTAssertTrue(intent.isReady(in: item))
        }
    }

    func testSolanaSignedBodyPreservesMintAndUsesSell() throws {
        let mint = "FpcscyAqBJEhzmEJQ2dSgaGnmK8UVyJfNc8E8hxupump"
        let item = AlertHistoryItem(id: "fixture", level: .info, title: "WalletMonitor · swap",
            message: "solana · swap · 未最终确认\n方向 卖出\n资产 \(mint)\nJupiter", createdAt: 0)
        let intent = try XCTUnwrap(TradeNoticeIntent.resolve(item))
        XCTAssertEqual(intent.chainId, TradeChain.solanaTradeId)
        XCTAssertEqual(intent.route, .outerDex)
        XCTAssertEqual(intent.side, .sell)
        XCTAssertEqual(intent.token(in: item), mint)
        XCTAssertTrue(intent.isReady(in: item))
    }

    func testFreeTextAndLocalTestCannotPickAnAutomaticVenue() {
        let free = AlertHistoryItem(id: "a", level: .info, title: "Swap news",
            message: "bsc · swap · 未最终确认\n资产 \(ca)", createdAt: 0)
        XCTAssertNil(TradeNoticeIntent.resolve(free))
        let local = AlertHistoryItem(id: "b", level: .info, title: "WalletMonitor · swap",
            message: "bsc · swap · 未最终确认\n方向 买入\n资产 \(ca)", createdAt: 0, localTest: true)
        XCTAssertNil(TradeNoticeIntent.resolve(local))
    }
}
