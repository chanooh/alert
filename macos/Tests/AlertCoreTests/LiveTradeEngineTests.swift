import Foundation
import XCTest
@testable import AlertCore

final class LiveTradeEngineTests: XCTestCase {
    func testSolanaUsesIndependentWorkerAndPreservesBase58Case() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let script = dir.appendingPathComponent("worker.sh")
        let mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        let signature = String(repeating: "1", count: 64)
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"solana:init"'*) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
            *'"solana:analyze"'*) printf '{"id":"%s","ok":true,"result":{"analysisId":"fixture","token":"MINT","sourceTxHash":"","canExecute":true,"payment":{"kind":"native","symbol":"SOL"}}}\n' "$id" ;;
            *'"solana:quote"'*) printf '{"id":"%s","ok":true,"result":{"output":"1.2","symbol":"USDC","dexes":["Jupiter"]}}\n' "$id" ;;
            *'"solana:execute"'*) printf '{"id":"%s","ok":true,"result":{"status":"confirmed","txHash":"SIGNATURE","assetReceived":{"status":"received"}}}\n' "$id" ;;
            *) exit 1 ;;
          esac
        done
        """#.replacingOccurrences(of: "MINT", with: mint).replacingOccurrences(of: "SIGNATURE", with: signature)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: dir)
        let id = TradeChain.solanaTradeId
        let settings = TradeSettings(walletVaultDirectory: dir.path)
        let trade = try XCTUnwrap(TradeManualInput.context(chainId: id, route: .outerDex, token: mint, txHash: ""))
        let item = AlertHistoryItem(id: "solana", level: .info, title: "SOL", message: "", createdAt: 1, trade: trade)
        let analyzed = await engine.analyze(alert: item, chainOverride: .solana, route: .outerDex, amountText: "0.1", settings: settings)
        XCTAssertEqual(analyzed.tokenAddress, mint)
        let quote = await engine.outerQuote(analysisId: analyzed.analysisId, side: .buy, amount: "0.1", slippage: .fastZero, settings: settings)
        XCTAssertTrue(quote.display.contains("1.2 USDC"))
        let request = TradeExecutionRequest(alertId: item.id, chain: .solana, route: .outerDex, side: .buy, amountOrPercent: "0.1", slippage: .fastZero, gas: .fast,
            sourceTxHash: "", tokenAddress: mint, analysisId: analyzed.analysisId)
        let result = await engine.execute(request, settings: settings)
        XCTAssertEqual(result, .confirmed(txHash: signature, explorerUrl: "https://solscan.io/tx/" + signature))
        XCTAssertEqual(TradeQuickPasteParser.parse("https://solscan.io/token/" + mint).token, mint)
        XCTAssertEqual(TradeQuickPasteParser.parse(signature).txHash, signature)
        var watched = settings
        watched.upsertWatchedHolding(chainId: id, token: mint)
        XCTAssertEqual(watched.watchedHoldings?.first?.token, mint)
    }

    func testSelectedOuterProviderAndQuoteCandidatesReachApp() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let capture = dir.appendingPathComponent("analyze.json"), script = dir.appendingPathComponent("worker.sh")
        let token = "0x" + String(repeating: "c", count: 40)
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"outerAnalyze"'*) printf '%s' "$line" > 'CAPTURE'; printf '{"id":"%s","ok":true,"result":{"analysisId":"fixture","token":"TOKEN","canExecute":true,"payment":{"kind":"native"}}}\n' "$id" ;;
            *'"outerQuote"'*) printf '{"id":"%s","ok":true,"result":{"output":"1.234567","symbol":"USDC","source":"kyberSwap","candidates":[{"source":"nativeDex","output":"1.22"},{"source":"kyberSwap","output":"1.234567","symbol":"USDC"},{"source":"okx","error":"DEX_UNAVAILABLE"}]}}\n' "$id" ;;
            *) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
          esac
        done
        """#.replacingOccurrences(of: "CAPTURE", with: capture.path).replacingOccurrences(of: "TOKEN", with: token)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let registry = dir.appendingPathComponent("registry.json")
        try "{\"chains\":[]}".write(to: registry, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: registry)
        var settings = TradeSettings(walletVaultDirectory: dir.path)
        settings.setProfile(ChainTradeProfile(rpcUrl: "https://example.invalid", quickAmounts: ["1"]), for: .bsc)
        settings.defaultOuterProvider = .nativeDex
        settings.kyberSwapEnabled = false
        settings.nativeDexToleranceBps = 50
        let trade = AlertTradeContext(chainId: 56, txHash: "", wallet: "", token: token, target: "", kind: "manual")
        let alert = AlertHistoryItem(id: "native", level: .info, title: "test", message: "", createdAt: 1, trade: trade)
        let result = await engine.analyze(alert: alert, chainOverride: .bsc, route: .outerDex, amountText: "1", settings: settings)
        XCTAssertTrue(result.canExecute)
        let payload = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: capture)) as? [String: Any])
        let params = try XCTUnwrap(payload["params"] as? [String: Any])
        XCTAssertEqual(params["provider"] as? String, "nativeDex")
        XCTAssertEqual(params["kyberSwapEnabled"] as? Bool, false)
        XCTAssertEqual(params["nativeDexToleranceBps"] as? Int, 50)
        let preview = await engine.outerQuote(analysisId: "fixture", side: .buy, amount: "1", slippage: .fastZero, settings: settings)
        XCTAssertEqual(preview.display, "预计 1.234567 USDC")
        XCTAssertEqual(preview.candidates.first(where: \.isRecommended)?.provider, .kyberSwap)
        XCTAssertEqual(preview.candidates.first(where: { $0.provider == .okx })?.isAvailable, false)
    }

    func testApprovalSettingsAndPostApprovalStatusReachApp() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let capture = dir.appendingPathComponent("execute.json"), script = dir.appendingPathComponent("worker.sh")
        let token = "0x" + String(repeating: "c", count: 40), hash = "0x" + String(repeating: "a", count: 64)
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"analyze"'*) printf '{"id":"%s","ok":true,"result":{"analysisId":"fixture","token":"TOKEN","sourceTxHash":"HASH","canExecute":true,"payment":{"kind":"native"}}}\n' "$id" ;;
            *'"execute"'*) printf '%s' "$line" > 'CAPTURE'; printf '{"id":"%s","ok":true,"result":{"status":"confirmed","stage":"buy","assetReceived":{"status":"received"},"postApproval":{"status":"failed","reason":"approval failed"},"txHash":"HASH"}}\n' "$id" ;;
            *) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
          esac
        done
        """#.replacingOccurrences(of: "CAPTURE", with: capture.path).replacingOccurrences(of: "TOKEN", with: token).replacingOccurrences(of: "HASH", with: hash)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let registry = dir.appendingPathComponent("registry.json")
        try "{\"chains\":[]}".write(to: registry, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: registry)
        var settings = TradeSettings(walletVaultDirectory: dir.path)
        settings.setProfile(ChainTradeProfile(rpcUrl: "https://example.invalid", quickAmounts: ["1"]), for: .bsc)
        settings.approvalMode = .unlimited
        settings.preApproveAfterBuy = true
        let trade = AlertTradeContext(chainId: 56, txHash: hash, wallet: "0x" + String(repeating: "b", count: 40), token: token, target: "", kind: "curve-buy")
        let alert = AlertHistoryItem(id: "approval", level: .warning, title: "test", message: "", createdAt: 1, trade: trade)
        let analysis = await engine.analyze(alert: alert, chainOverride: .bsc, route: .innerCurve, amountText: "1", settings: settings)
        let request = TradeExecutionRequest(alertId: alert.id, chain: .bsc, route: .innerCurve, side: .buy, amountOrPercent: "1", slippage: .fastZero, gas: .fast, sourceTxHash: hash, tokenAddress: token, analysisId: analysis.analysisId)
        let result = await engine.execute(request, settings: settings)
        if case .confirmedWithNotice(let tx, _, let notice) = result {
            XCTAssertEqual(tx, hash); XCTAssertTrue(notice.contains("预授权未完成"))
        } else { XCTFail("Confirmed buy with failed approval must remain confirmed") }
        let payload = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: capture)) as? [String: Any])
        let params = try XCTUnwrap(payload["params"] as? [String: Any])
        XCTAssertEqual(params["approvalMode"] as? String, "unlimited")
        XCTAssertEqual(params["preApproveAfterBuy"] as? Bool, true)
    }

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

    func testPortfolioSpeedUpAndCancelBridge() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let script = dir.appendingPathComponent("worker.sh")
        let token = "0x" + String(repeating: "c", count: 40)
        let hash = "0x" + String(repeating: "a", count: 64)
        let newHash = "0x" + String(repeating: "f", count: 64)
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"portfolio"'*) printf '{"id":"%s","ok":true,"result":{"account":"0x0000000000000000000000000000000000000001","holdings":[{"chainId":56,"token":"TOKEN","symbol":"MEME","balance":"123.45","balanceRaw":"123450000000000000000","decimals":18,"buyCount":2,"sellCount":0,"pendingCount":1,"lastActivityAt":"2026-12-01T12:00:00Z","lastRoute":"inner","lastSourceTxHash":"HASH"}],"orders":[{"chainId":56,"nonce":7,"txHash":"HASH","status":"pending","kind":"buy","token":"TOKEN","amount":"0.1","createdAt":"2026-12-01T12:00:00Z"}],"blocked":[{"chainId":56,"txHash":"HASH","kind":"approval"}]}}\n' "$id" ;;
            *'"speedUp"'*) printf '{"id":"%s","ok":true,"result":{"status":"confirmed","txHash":"NEWHASH","chainId":56,"kind":"buy"}}\n' "$id" ;;
            *'"cancelTx"'*) printf '{"id":"%s","ok":true,"result":{"status":"confirmed","txHash":"NEWHASH","chainId":56,"kind":"cancel"}}\n' "$id" ;;
            *) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
          esac
        done
        """#.replacingOccurrences(of: "TOKEN", with: token)
            .replacingOccurrences(of: "NEWHASH", with: newHash)
            .replacingOccurrences(of: "HASH", with: hash)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let registry = dir.appendingPathComponent("registry.json")
        try "{\"chains\":[]}".write(to: registry, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: registry)
        var settings = TradeSettings(walletVaultDirectory: dir.path)
        settings.setProfile(ChainTradeProfile(rpcUrl: "https://example.invalid", quickAmounts: ["0.1"]), for: .bsc)

        let portfolio = await engine.portfolio(chainId: nil, settings: settings)
        XCTAssertNil(portfolio.error)
        XCTAssertEqual(portfolio.holdings.count, 1)
        XCTAssertEqual(portfolio.holdings[0].symbol, "MEME")
        XCTAssertTrue(portfolio.holdings[0].hasPositiveBalance)
        XCTAssertEqual(portfolio.orders.count, 1)
        XCTAssertTrue(portfolio.orders[0].canSpeedUpOrCancel)
        XCTAssertEqual(portfolio.blocked.count, 1)

        let sped = await engine.speedUp(chainId: 56, txHash: hash, gasBumpBps: 13000, settings: settings)
        XCTAssertTrue(sped.success)
        XCTAssertEqual(sped.txHash, newHash)

        let cancelled = await engine.cancelTx(chainId: 56, txHash: hash, gasBumpBps: 13500, settings: settings)
        XCTAssertTrue(cancelled.success)
        XCTAssertEqual(cancelled.status, "confirmed")
    }

    func testWalletPortfolioCombinesExternalAssetsAndCoverageAcrossChains() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let script = dir.appendingPathComponent("worker.sh")
        let mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        let source = #"""
        while IFS= read -r line; do
          id=$(printf '%s' "$line" | sed -E 's/.*"id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/')
          case "$line" in
            *'"solana:portfolio"'*discoverHoldings*true*|*discoverHoldings*true*'"solana:portfolio"'*) printf '{"id":"%s","ok":true,"result":{"holdings":[{"chainId":-101,"token":"MINT","balance":"2","balanceRaw":"2000000","sellableBalance":"0","sellableRaw":"0"}],"walletCoverage":[{"chainId":-101,"status":"ready","source":"Solana RPC"}]}}\n' "$id" ;;
            *'"portfolio"'*discoverHoldings*true*|*discoverHoldings*true*'"portfolio"'*) printf '{"id":"%s","ok":true,"result":{"holdings":[{"chainId":56,"token":"0x000000000000000000000000000000000000000a","balance":"0.000001","inventorySource":"OKX","valueUsdCents":"10","priceSource":"OKX"}],"walletCoverage":[{"chainId":56,"status":"partial","source":"OKX"}]}}\n' "$id" ;;
            *) printf '{"id":"%s","ok":true,"result":{}}\n' "$id" ;;
          esac
        done
        """#.replacingOccurrences(of: "MINT", with: mint)
        try source.write(to: script, atomically: true, encoding: .utf8)
        let engine = LiveTradeEngine(executable: URL(fileURLWithPath: "/bin/sh"), script: script, registryURL: dir)
        var settings = TradeSettings(walletVaultDirectory: dir.path)
        settings.setProfile(ChainTradeProfile(rpcUrl: "https://example.invalid", quickAmounts: ["0.1"]), for: .bsc)
        let snapshot = await engine.portfolio(chainId: nil, settings: settings, discoverHoldings: true)
        let bsc = try XCTUnwrap(snapshot.holdings.first { $0.chainId == 56 })
        XCTAssertTrue(bsc.hasPositiveBalance)
        XCTAssertTrue(bsc.meetsWalletValueFloor)
        XCTAssertEqual(bsc.estimatedUSDDisplay, "$0.10")
        XCTAssertEqual(bsc.priceSource, "OKX")
        XCTAssertEqual(bsc.buyCount, 0)
        let sol = try XCTUnwrap(snapshot.holdings.first { $0.chainId == TradeChain.solanaTradeId })
        XCTAssertEqual(sol.token, mint)
        XCTAssertFalse(sol.canSellFromWallet)
        XCTAssertNil(sol.estimatedUSDDisplay)
        XCTAssertFalse(sol.meetsWalletValueFloor)
        XCTAssertEqual(snapshot.walletCoverage.map(\.status), ["partial", "ready"])
        XCTAssertTrue(snapshot.orders.isEmpty)
    }

    func testValuationFloorDoesNotShowDustOrTreatUnknownAsZero() {
        let dust = PortfolioHolding(chainId: 56, token: "A", balance: "2000", valueUsdCents: "9")
        XCTAssertTrue(dust.hasPositiveBalance)
        XCTAssertFalse(dust.meetsWalletValueFloor)
        XCTAssertEqual(dust.estimatedUSDDisplay, "$0.09")
        XCTAssertFalse(PortfolioHolding(chainId: 56, token: "A", balance: "2000", valueUsdCents: "09").meetsWalletValueFloor)
        XCTAssertEqual(PortfolioHolding(chainId: 56, token: "A", balance: "1", valueUsdCents: "101").estimatedUSDDisplay, "$1.01")
    }

    func testQuickPasteParserAndPaymentAssetAmountsManagement() throws {
        let token = "0x1234567890abcdef1234567890abcdef12345678"
        let tx = "0x" + String(repeating: "a1b2c3d4", count: 8)

        let parsedToken = TradeQuickPasteParser.parse("https://basescan.org/token/\(token)")
        XCTAssertEqual(parsedToken.chain, .base)
        XCTAssertEqual(parsedToken.token?.lowercased(), token)
        XCTAssertEqual(parsedToken.suggestedRoute, .outerDex)

        let parsedTx = TradeQuickPasteParser.parse("https://bscscan.com/tx/\(tx)")
        XCTAssertEqual(parsedTx.chain, .bsc)
        XCTAssertEqual(parsedTx.txHash?.lowercased(), tx)
        XCTAssertEqual(parsedTx.suggestedRoute, .innerCurve)

        var settings = TradeSettings()
        settings.setProfile(ChainTradeProfile(rpcUrl: "", quickAmounts: ["0.1"], assetQuickAmounts: [token: ["10", "50"]]), for: .bsc)
        XCTAssertEqual(settings.savedPaymentAssetAmounts.count, 1)
        XCTAssertEqual(settings.savedPaymentAssetAmounts[0].amounts, ["10", "50"])
        settings.removePaymentAssetAmounts(chainId: 56, tokenAddress: token)
        XCTAssertTrue(settings.savedPaymentAssetAmounts.isEmpty)

        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let envFile = dir.appendingPathComponent(".env")
        try "OKX_API_KEY=k\nOKX_SECRET_KEY=s\nOKX_PASSPHRASE=p\n".write(to: envFile, atomically: true, encoding: .utf8)
        XCTAssertTrue(OkxCredentialsStatus.inspect(file: envFile.path).isReady)

        // New outer DEX routing, approval mode, and watched holdings remain backward-compatible
        let legacyJSON = #"{"enabled":true,"walletSource":"walletVault","walletVaultDirectory":"","oneClickInstantSend":false,"autoPrefetchOnAlert":true,"defaultSlippage":"fastZero","defaultGas":"fast","chainProfiles":{}}"#
        var decoded = try JSONDecoder().decode(TradeSettings.self, from: Data(legacyJSON.utf8))
        XCTAssertEqual(decoded.resolvedOuterProvider, .autoBest)
        XCTAssertEqual(decoded.resolvedApprovalMode, .exact)
        XCTAssertEqual(decoded.resolvedNativeDexToleranceBps, 30)
        XCTAssertFalse(decoded.resolvedPreApproveAfterBuy)
        decoded.upsertWatchedHolding(chainId: 56, token: token, note: "tttbot")
        XCTAssertEqual(decoded.watchedHoldings?.count, 1)
        decoded.removeWatchedHolding(chainId: 56, token: token)
        XCTAssertNil(decoded.watchedHoldings)
    }

    func testAlertSummaryDigestAndAmountFormatter() {
        XCTAssertEqual(AlertAmountFormatter.compactDecimal("0.500000000000000000"), "0.5")
        XCTAssertEqual(AlertAmountFormatter.compactDecimal("12829500.123"), "12.83M")
        XCTAssertEqual(AlertAmountFormatter.compactDecimal("162.51000"), "162.51")
        XCTAssertEqual(AlertAmountFormatter.compactDecimal("0.00349829"), "0.0035")

        let token = "0x2142162f97af0800521478722c650450d7507777"
        let wallet = "0x1111111111111111111111111111111111111111"
        let router = "0x5994814f2c4040b863a0125a45de152a8c2a4dec"
        let hash = "0x" + String(repeating: "e", count: 64)
        let trade = AlertTradeContext(chainId: 56, txHash: hash, wallet: wallet, token: token, target: router, kind: "swap-buy")
        let item = AlertHistoryItem(
            id: "wm-1",
            level: .info,
            title: "WalletMonitor · swap",
            message: """
            bsc · swap · tentative
            方向 买入
            资产 \(token)
            smart-money-A / whale-1
            OKX DEX
            收到 12829500000000000000000000 原子单位
            https://bscscan.com/tx/\(hash)
            """,
            createdAt: 1_700_000_000_000,
            trade: trade
        )
        let base = AlertSummaryDigest.parse(item)
        XCTAssertTrue(base.isWalletMonitorAlert)
        XCTAssertEqual(base.actionKind, .outerBuy)
        XCTAssertEqual(base.groups, ["smart-money-A", "whale-1"])
        XCTAssertEqual(base.protocolLabel, "OKX DEX")
        XCTAssertEqual(base.tokenAddress.lowercased(), token)
        XCTAssertEqual(base.payerWallet.lowercased(), wallet)
        XCTAssertEqual(base.targetContract.lowercased(), router)
        XCTAssertTrue(base.hasRawAtomicUnits)

        let merged = base.merged(with: AlertTxEnrichment(
            chainId: 56,
            txHash: hash,
            tokenAddress: token,
            tokenSymbol: "GUGU",
            tokenName: "咕咕嘎嘎",
            outLeg: AlertFlowLeg(amountText: "0.5", symbol: "BNB"),
            inLeg: AlertFlowLeg(amountText: "12.83M", symbol: "GUGU", assetAddress: token),
            walletTokenBalance: "12.83M",
            myTokenBalance: "0"
        ))
        XCTAssertEqual(merged.tokenSymbol, "GUGU")
        XCTAssertEqual(merged.outLeg?.displayText, "0.5 BNB")
        XCTAssertEqual(merged.inLeg?.displayText, "12.83M GUGU")
        XCTAssertEqual(merged.walletTokenBalance, "12.83M")
        XCTAssertFalse(merged.hasRawAtomicUnits)
    }

    func testNftMintFoldsPerWalletAndNotifiesDistinctWalletsFirstTime() {
        let nft = "0x9999999999999999999999999999999999999999"
        let w1 = "0x1111111111111111111111111111111111111111"
        let w2 = "0x2222222222222222222222222222222222222222"
        func makeMint(id: String, wallet: String, tokenId: String, createdAt: Int64) -> AlertHistoryItem {
            AlertHistoryItem(
                id: id,
                level: .warning,
                title: "WalletMonitor · nft-mint",
                message: """
                bsc · nft-mint · tentative
                资产 \(nft)
                group-alpha
                NFT #\(tokenId)
                付款钱包 \(wallet)
                """,
                createdAt: createdAt
            )
        }
        let m1 = makeMint(id: "m1", wallet: w1, tokenId: "1", createdAt: 1000)
        let m2 = makeMint(id: "m2", wallet: w1, tokenId: "2", createdAt: 2000)
        let m3 = makeMint(id: "m3", wallet: w2, tokenId: "3", createdAt: 3000)

        // First mint by w1 -> notifies; second mint by w1 -> suppressed; first mint by w2 -> notifies!
        XCTAssertFalse(AlertSummaryDigest.shouldSuppressSystemNotification(for: m1, priorHistory: []))
        XCTAssertTrue(AlertSummaryDigest.shouldSuppressSystemNotification(for: m2, priorHistory: [m1]))
        XCTAssertFalse(AlertSummaryDigest.shouldSuppressSystemNotification(for: m3, priorHistory: [m2, m1]))

        // Folding: w2 (1 item) + w1 (2 items folded into 1 card)
        let folded = AlertSummaryDigest.foldInboxItems([m3, m2, m1])
        XCTAssertEqual(folded.count, 2)
        XCTAssertEqual(folded[0].primary.id, "m3")
        XCTAssertFalse(folded[0].isFolded)
        XCTAssertEqual(folded[1].primary.id, "m2")
        XCTAssertTrue(folded[1].isFolded)
        XCTAssertEqual(folded[1].count, 2)
        XCTAssertEqual(folded[1].unreadCount, 2)
    }

    func testPaidContractSameWalletFoldingAndImmediateReadableServerFlows() {
        let w1 = "0x1111111111111111111111111111111111111111"
        let w2 = "0x2222222222222222222222222222222222222222"
        let contract = "0x8c1e23bc90f88ddc8cba7256798acbd745072524"
        func makePaid(id: String, wallet: String, createdAt: Int64) -> AlertHistoryItem {
            AlertHistoryItem(
                id: id,
                level: .info,
                title: "WalletMonitor · 未知合约付费交互",
                message: """
                robinhood · paid-contract · 未最终确认
                group-a
                付款钱包 \(wallet)
                交互合约 \(contract) · 0xa445fdf7
                随交易发送 0.35 ETH（不扣退款）
                """,
                createdAt: createdAt
            )
        }
        let p1 = makePaid(id: "p1", wallet: w1, createdAt: 1000)
        let p2 = makePaid(id: "p2", wallet: w1, createdAt: 2000)
        let p3 = makePaid(id: "p3", wallet: w2, createdAt: 3000)
        XCTAssertFalse(AlertSummaryDigest.shouldSuppressSystemNotification(for: p1, priorHistory: []))
        XCTAssertTrue(AlertSummaryDigest.shouldSuppressSystemNotification(for: p2, priorHistory: [p1]))
        XCTAssertFalse(AlertSummaryDigest.shouldSuppressSystemNotification(for: p3, priorHistory: [p2, p1]))
        let folded = AlertSummaryDigest.foldInboxItems([p3, p2, p1])
        XCTAssertEqual(folded.count, 2)
        XCTAssertEqual(folded[1].count, 2)

        let swapItem = AlertHistoryItem(
            id: "s1",
            level: .info,
            title: "WalletMonitor · swap",
            message: """
            bsc · swap · 未最终确认
            方向 计价币互换
            花费 0.15 BNB
            实收 90.5 USDT
            group-a
            """,
            createdAt: 4000
        )
        let digest = AlertSummaryDigest.parse(swapItem)
        XCTAssertEqual(digest.outLeg?.displayText, "0.15 BNB")
        XCTAssertEqual(digest.inLeg?.displayText, "90.5 USDT")
        XCTAssertEqual(digest.reasonNote, "计价币互换")
    }
}
