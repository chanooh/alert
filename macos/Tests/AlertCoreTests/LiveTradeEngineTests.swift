import Foundation
import XCTest
@testable import AlertCore

final class LiveTradeEngineTests: XCTestCase {
    func testCustomNativeDecimalsReachWorkerConfiguration() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let capture = dir.appendingPathComponent("init.json")
        let script = dir.appendingPathComponent("worker.sh")
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"init"'*) printf '%s' "$line" > 'CAPTURE'; printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
            *'"balance"'*) printf '{"id":"%s","ok":true,"result":{"native":{"amount":"1"}}}\n' "$id" ;;
            *) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
          esac
        done
        """#.replacingOccurrences(of: "CAPTURE", with: capture.path)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let registry = dir.appendingPathComponent("registry.json")
        try "{\"chains\":[]}".write(to: registry, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: registry)
        var settings = TradeSettings(walletVaultDirectory: dir.path)
        settings.customChains = [CustomChainProfile(chainId: 70000, name: "Custom", nativeSymbol: "COIN", rpcUrl: "https://example.invalid", quickAmounts: ["1"], nativeDecimals: 6)]
        let balance = await engine.walletBalance(chain: .custom, chainId: 70000, paymentToken: "", paymentSymbol: "COIN", settings: settings)
        XCTAssertEqual(balance, "1 COIN")
        let payload = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: capture)) as? [String: Any])
        let params = try XCTUnwrap(payload["params"] as? [String: Any])
        let chains = try XCTUnwrap(params["chains"] as? [[String: Any]])
        let chain = try XCTUnwrap(chains.first { $0["chainId"] as? Int == 70000 })
        XCTAssertEqual(chain["nativeDecimals"] as? Int, 6)
    }

    func testStructuredNotificationAnalysisAndExecutionUseSameIdentity() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let script = dir.appendingPathComponent("worker.sh")
        let token = "0x" + String(repeating: "c", count: 40)
        let hash = "0x" + String(repeating: "a", count: 64)
        let tx = "0x" + String(repeating: "d", count: 64)
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"analyze"'*) printf '{"id":"%s","ok":true,"result":{"analysisId":"fixture","token":"TOKEN","sourceTxHash":"SOURCE","protocol":"test","method":"buy","canExecute":true,"payment":{"kind":"native","symbol":"BNB"}}}\n' "$id" ;;
            *'"outerAnalyze"'*) printf '{"id":"%s","ok":true,"result":{"analysisId":"outer","token":"TOKEN","canExecute":true,"payment":{"kind":"native","symbol":"BNB"}}}\n' "$id" ;;
            *'"balance"'*) printf '{"id":"%s","ok":true,"result":{"native":{"amount":"1.25"},"payment":{"amount":"7.5"}}}\n' "$id" ;;
            *'"execute"'*) printf '{"id":"%s","ok":true,"result":{"status":"confirmed","stage":"buy","assetReceived":{"status":"received","amountRaw":"1"},"txHash":"TX"}}\n' "$id" ;;
            *) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
          esac
        done
        """#.replacingOccurrences(of: "TOKEN", with: token)
            .replacingOccurrences(of: "SOURCE", with: hash).replacingOccurrences(of: "TX", with: tx)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let registry = dir.appendingPathComponent("registry.json")
        try "{\"chains\":[]}".write(to: registry, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: registry)
        var settings = TradeSettings(walletVaultDirectory: dir.path)
        settings.setProfile(ChainTradeProfile(rpcUrl: "https://example.invalid", quickAmounts: ["1"]), for: .bsc)
        let nativeBalance = await engine.walletBalance(chain: .bsc, chainId: 56, paymentToken: "", paymentSymbol: "BNB", settings: settings)
        XCTAssertEqual(nativeBalance, "1.25 BNB")
        let tokenBalance = await engine.walletBalance(chain: .bsc, chainId: 56, paymentToken: token, paymentSymbol: "USDC", settings: settings)
        XCTAssertEqual(tokenBalance, "7.5 USDC · Gas 1.25 BNB")
        let trade = AlertTradeContext(chainId: 56, txHash: hash, wallet: "0x" + String(repeating: "b", count: 40),
                                      token: token, target: "0x" + String(repeating: "e", count: 40), kind: "curve-buy")
        let alert = AlertHistoryItem(id: "fixture", level: .warning, title: "test", message: "test", createdAt: 1, trade: trade)
        let analysis = await engine.analyze(alert: alert, chainOverride: .bsc, route: .innerCurve, amountText: "1", settings: settings)
        XCTAssertTrue(analysis.canExecute)
        XCTAssertEqual(analysis.tokenAddress, token)
        XCTAssertEqual(analysis.paymentSymbol, "BNB")
        let request = TradeExecutionRequest(alertId: alert.id, chain: .bsc, route: .innerCurve, side: .buy,
            amountOrPercent: "1", slippage: .fastZero, gas: .fast, sourceTxHash: hash, tokenAddress: token, analysisId: analysis.analysisId)
        let execution = await engine.execute(request, settings: settings)
        XCTAssertEqual(execution, .confirmed(txHash: tx, explorerUrl: "https://bscscan.com/tx/" + tx))
        let mismatch = TradeExecutionRequest(alertId: alert.id, chain: .base, route: .innerCurve, side: .buy,
            amountOrPercent: "1", slippage: .fastZero, gas: .fast, sourceTxHash: hash, tokenAddress: token, analysisId: analysis.analysisId)
        if case .failed = await engine.execute(mismatch, settings: settings) { } else { XCTFail("chain mismatch must not execute") }
        let outer = await engine.analyze(alert: alert, chainOverride: .bsc, route: .outerDex, amountText: "1", settings: settings)
        XCTAssertTrue(outer.canExecute)
        let sell = TradeExecutionRequest(alertId: alert.id, chain: .bsc, route: .outerDex, side: .sell,
            amountOrPercent: "50%", slippage: .fastZero, gas: .fast, sourceTxHash: hash, tokenAddress: token, analysisId: outer.analysisId)
        let sellResult = await engine.execute(sell, settings: settings)
        XCTAssertEqual(sellResult, .confirmed(txHash: tx, explorerUrl: "https://bscscan.com/tx/" + tx))
        let manualTrade = AlertTradeContext(chainId:56, txHash:"", wallet:"", token:token, target:"", kind:"manual")
        let manualAlert = AlertHistoryItem(id:"manual",level:.info,title:"manual",message:"",createdAt:1,trade:manualTrade)
        let manual = await engine.analyze(alert:manualAlert,chainOverride:.bsc,route:.outerDex,amountText:"1",settings:settings)
        XCTAssertTrue(manual.canExecute)
        let txOnlyTrade = try XCTUnwrap(TradeManualInput.context(chainId: 56, route: .innerCurve, token: "", txHash: hash))
        let txOnlyAlert = AlertHistoryItem(id:"tx-only",level:.info,title:"manual",message:"",createdAt:1,trade:txOnlyTrade)
        let txOnly = await engine.analyze(alert:txOnlyAlert,chainOverride:.bsc,route:.innerCurve,amountText:"1",settings:settings)
        XCTAssertTrue(txOnly.canExecute)
        XCTAssertEqual(txOnly.tokenAddress,token)
    }
}
