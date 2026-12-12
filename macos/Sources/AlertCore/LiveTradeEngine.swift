import Foundation

/// Bridges the verified notification and the local EVM worker. Private keys
/// never cross this boundary.
public actor LiveTradeEngine: TradeEngine {
    private struct ChainConfig: Equatable, Sendable {
        let chainId: Int
        let urls: [String]
        let nativeDecimals: Int
    }
    private struct Config: Equatable, Sendable {
        let vaultDirectory: String
        let chains: [ChainConfig]
    }
    private struct Analysis: Sendable {
        let id: String
        let alertId: String
        let sourceTx: String
        let chainId: Int
        let token: String
        let canExecute: Bool
        let route: TradeRouteMode
    }

    private let worker: TradeProcess
    private let registryURL: URL
    private var initializedConfig: Config?
    private var initTask: Task<Void, Error>?
    private var initConfig: Config?
    private var initID: UUID?
    private var analyses: [String: Analysis] = [:]

    public init(executable: URL? = nil, script: URL? = nil, registryURL: URL? = nil) {
        let home = FileManager.default.homeDirectoryForCurrentUser
        let resource = Bundle.main.resourceURL?.appendingPathComponent("TradeRuntime", isDirectory: true)
        let runtimeScript = resource?.appendingPathComponent("index.mjs")
        let runtimeNode = resource?.appendingPathComponent("node")
        let sourceScript = home.appendingPathComponent("Documents/ChatGPT/alert/macos/TradeRuntime/index.mjs")
        let fm = FileManager.default
        let nvmDir = home.appendingPathComponent(".nvm/versions/node", isDirectory: true)
        let versions = (try? fm.contentsOfDirectory(atPath: nvmDir.path)) ?? []
        let nvmNodes = versions.sorted { $0.localizedStandardCompare($1) == .orderedDescending }
            .map { nvmDir.appendingPathComponent("\($0)/bin/node") }
        let sourceNodes = [URL(fileURLWithPath: "/opt/homebrew/bin/node"), URL(fileURLWithPath: "/usr/local/bin/node")] + nvmNodes
        self.registryURL = registryURL ?? home.appendingPathComponent("projects/tttbot/WalletMonitor/runtime.json")
        let resolvedScript = script ?? (runtimeScript.flatMap { fm.isReadableFile(atPath: $0.path) ? $0 : nil } ?? sourceScript)
        let resolvedNode = executable ?? (runtimeNode.flatMap { fm.isExecutableFile(atPath: $0.path) ? $0 : nil }
                                         ?? sourceNodes.first { fm.isExecutableFile(atPath: $0.path) }
                                         ?? URL(fileURLWithPath: "/usr/bin/false"))
        worker = TradeProcess(executable: resolvedNode, script: resolvedScript)
    }

    public func prepare(settings: TradeSettings) async {
        try? await ensureInitialized(settings)
        try? await ensureChain(TradeChain.solanaTradeId, settings)
    }

    public func holdingQuote(chainId: Int, token: String, settings: TradeSettings) async -> String {
        do {
            try await ensureChain(chainId, settings)
            let data = try await worker.call(method: method("holdingQuote", chainId), params: ["chainId": chainId, "token": token,
                "credentialsFile": settings.outerCredentialsFile ?? "", "proxy": settings.outerProxyURL ?? "", "provider": settings.resolvedOuterProvider.rawValue,
                "nativeDexToleranceBps": settings.resolvedNativeDexToleranceBps,
                "kyberSwapEnabled": settings.resolvedKyberSwapEnabled], timeout: .seconds(30))
            guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let output = result["output"] as? String else { throw TradeProcess.WorkerError.invalidResponse }
            let symbol = settings.chainNativeSymbol(chainId: chainId)
            let venue = (result["dexes"] as? [String] ?? []).joined(separator: ", ")
            return "约 \(output) \(symbol) · \(venue.isEmpty ? "参考报价" : venue)，成交可能不同"
        } catch { return "估值不可用（余额、网络或报价失败）" }
    }

    public func outerQuote(analysisId: String, side: TradeSide, amount: String, slippage: SlippagePreset, settings: TradeSettings) async -> OuterQuotePreview {
        do {
            let chainId = analyses[analysisId]?.chainId ?? 0
            try await ensureChain(chainId, settings)
            let bps: Int
            switch slippage { case .fastZero: bps = 10_000; case .pct10: bps = 1_000; case .pct20: bps = 2_000; case .pct35: bps = 3_500 }
            let data = try await worker.call(method: chainId == TradeChain.solanaTradeId ? "solana:quote" : "outerQuote", params: ["analysisId":analysisId,"side":side == .buy ? "buy" : "sell","amount":amount,"slippageBps":bps])
            guard let row = try JSONSerialization.jsonObject(with:data) as? [String:Any], let display = Self.formatOuterQuote(row) else { throw TradeProcess.WorkerError.invalidResponse }
            let selected = row["source"] as? String
            let candidates = (row["candidates"] as? [[String: Any]] ?? []).compactMap { candidate -> OuterQuoteCandidate? in
                guard let source = candidate["source"] as? String, let provider = OuterDexProvider(rawValue: source) else { return nil }
                let quote = Self.formatOuterQuote(candidate)
                let status = candidate["error"] as? String == "DEX_UNSUPPORTED_CHAIN" ? "未支持此链" : "暂无报价"
                return OuterQuoteCandidate(id: source, provider: provider, venueLabel: provider.shortLabel,
                    outputDisplay: quote ?? status, feeTag: provider.feeBadge, statusText: quote == nil ? status : "已报价",
                    isAvailable: quote != nil, isRecommended: selected == source && quote != nil)
            }
            return OuterQuotePreview(display, candidates: candidates)
        } catch { return OuterQuotePreview("报价不可用：\(error.localizedDescription)") }
    }

    private static func formatOuterQuote(_ row: [String: Any]) -> String? {
        guard let output = row["output"] as? String else { return nil }
        let symbol = row["symbol"] as? String ?? ""
        let impact = row["priceImpact"] as? String ?? ""
        let dexes = (row["dexes"] as? [String] ?? []).joined(separator: ", ")
        var parts = ["预计 \(output)" + (symbol.isEmpty ? "" : " \(symbol)")]
        if !impact.isEmpty { parts.append("冲击 \(impact)%") }
        if !dexes.isEmpty { parts.append(dexes) }
        return parts.joined(separator: " · ")
    }

    public func inspectUnresolved(chainId: Int, hash: String, settings: TradeSettings) async -> UnresolvedInspection {
        do {
            try await ensureInitialized(settings)
            let data = try await worker.call(method: "inspectUnresolved", params: ["chainId": chainId, "txHash": hash])
            guard let row = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let nonce = row["nonce"] as? Int, let latest = row["latestNonce"] as? Int,
                  let pending = row["pendingNonce"] as? Int else { throw TradeProcess.WorkerError.invalidResponse }
            let allowed = row["canRelease"] as? Bool == true
            return .init(summary: "交易 nonce \(nonce)，链上 latest \(latest)，pending \(pending)。" + (allowed ? "当前节点未发现交易。" : "交易或 nonce 已可见，不能解除。"), canRelease: allowed)
        } catch { return .init(summary: error.localizedDescription, canRelease: false) }
    }

    public func releaseUnresolved(chainId: Int, hash: String, settings: TradeSettings) async -> String {
        do {
            try await ensureInitialized(settings)
            _ = try await worker.call(method: "releaseUnresolved", params: ["chainId": chainId, "txHash": hash, "confirmed": true])
            return "已解除本地阻塞，原交易记录仍保留。"
        } catch { return "解除失败：\(error.localizedDescription)" }
    }

    public func walletBalance(chain: TradeChain, chainId: Int?, paymentToken: String, paymentSymbol: String, settings: TradeSettings) async -> String {
        guard let id = chain == .custom ? chainId : chain.chainId else { return "请先选择链" }
        let nativeSymbol = chain == .custom ? (settings.customChain(id: id)?.nativeSymbol ?? "原生币") : chain.nativeSymbol
        do {
            try await ensureChain(id, settings)
            var params: [String: Any] = ["chainId": id]
            if !paymentToken.isEmpty { params["token"] = paymentToken }
            let data = try await worker.call(method: method("balance", id), params: params)
            guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let native = result["native"] as? [String: Any] else { return "余额查询失败" }
            let nativeDisplay = (native["amount"] as? String).map { "\($0) \(nativeSymbol)" } ?? "原生币查询失败"
            guard !paymentToken.isEmpty else { return nativeDisplay }
            let payment = result["payment"] as? [String: Any]
            let assetSymbol = paymentSymbol.isEmpty ? AlertTextParser.abbreviate(paymentToken) : paymentSymbol
            let paymentDisplay = (payment?["amount"] as? String).map { "\($0) \(assetSymbol)" } ?? "付款币查询失败"
            return "\(paymentDisplay) · Gas \(nativeDisplay)"
        } catch {
            return "余额查询失败（检查钱包与 RPC）"
        }
    }

    public func analyze(alert: AlertHistoryItem, chainOverride: TradeChain?, route: TradeRouteMode,
                        amountText: String, paymentToken: String = "", settings: TradeSettings) async -> TradeAnalysisSnapshot {
        guard let trade = alert.trade else {
            return unavailable(alert: alert, chain: chainOverride ?? .custom, route: route,
                               reason: "此通知没有可用的结构化交易信息")
        }
        let knownChain = TradeChain.from(chainId: trade.chainId)
        let selectedChain = knownChain ?? (settings.customChain(id: trade.chainId) == nil ? nil : .custom)
        guard let chain = selectedChain else {
            return unavailable(alert: alert, chain: .custom, route: route,
                               reason: "链 \(trade.chainId) 尚未配置，请先添加链和 RPC")
        }
        guard chainOverride == nil || chainOverride == chain else {
            return unavailable(alert: alert, chain: chain, route: route, reason: "通知的链 ID 与当前选择不一致")
        }
        do {
            try await ensureChain(trade.chainId, settings)
            var params: [String: Any] = ["chainId": trade.chainId]
            let inputToken = trade.token.trimmingCharacters(in: .whitespacesAndNewlines)
            if !inputToken.isEmpty { params["token"] = inputToken }
            if route == .innerCurve {
                params["txHash"] = trade.txHash
                let wallet = trade.wallet.trimmingCharacters(in: .whitespacesAndNewlines)
                if !wallet.isEmpty { params["wallet"] = wallet }
            }
            if route == .outerDex && !paymentToken.isEmpty { params["paymentToken"] = paymentToken }
            if route == .outerDex {
                params["credentialsFile"] = (settings.outerCredentialsFile ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                params["proxy"] = (settings.outerProxyURL ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                params["provider"] = settings.resolvedOuterProvider.rawValue
                params["nativeDexToleranceBps"] = settings.resolvedNativeDexToleranceBps
                params["kyberSwapEnabled"] = settings.resolvedKyberSwapEnabled
            }
            let action: String
            if chain == .solana {
                params["outer"] = route == .outerDex
                action = "solana:analyze"
            } else { action = route == .outerDex ? "outerAnalyze" : "analyze" }
            let data = try await worker.call(method: action, params: params)
            guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let analysisID = result["analysisId"] as? String else { throw TradeProcess.WorkerError.invalidResponse }
            let token = result["token"] as? String ?? ""
            let executable = result["canExecute"] as? Bool == true
            let reasons = (result["reasons"] as? [String] ?? []).joined(separator: "; ")
            let payment = result["payment"] as? [String: Any]
            let paymentKind = payment?["kind"] as? String
            let paymentToken = payment?["token"] as? String ?? ""
            let customSymbol = settings.customChain(id: trade.chainId)?.nativeSymbol
            let symbol = payment?["symbol"] as? String ?? (paymentKind == "erc20" ? paymentToken : (customSymbol ?? chain.nativeSymbol))
            let sourceTx = result["sourceTxHash"] as? String ?? trade.txHash
            let normalize = { TradeChain.normalizedIdentifier($0, chainId: trade.chainId) }
            analyses[analysisID] = Analysis(id: analysisID, alertId: alert.id, sourceTx: normalize(sourceTx), chainId: trade.chainId,
                                           token: normalize(token), canExecute: executable, route: route)
            let evidence = (result["evidence"] as? [String] ?? []).joined(separator: " · ")
            let inferredRoles = result["inferredRoles"] as? [String: [Int]]
            let inferredNested = result["inferredNested"] as? Bool == true
            let inferredFee = result["inferredFeeRatio"] as? [String: String]
            let catalog = (result["catalogMatches"] as? [[String: Any]] ?? []).flatMap { match -> [TradeParamDiff] in
                let signature = match["signature"] as? String ?? ""
                return (match["args"] as? [[String: Any]] ?? []).enumerated().map { index, argument in
                    let name = argument["name"] as? String ?? "arg\(index)"
                    let type = argument["type"] as? String ?? ""
                    let replacement: String
                    if inferredNested { replacement = "结构内参数按推断替换" }
                    else if inferredRoles?["recipient"]?.contains(index) == true { replacement = "替换为主钱包" }
                    else if inferredRoles?["amount"]?.contains(index) == true { replacement = inferredFee == nil ? "替换为买入金额" : "按原交易金额与总付款的比例估算" }
                    else if inferredRoles?["minimum"]?.contains(index) == true { replacement = "按滑点设置最小接收量" }
                    else if inferredRoles?["deadline"]?.contains(index) == true { replacement = "交易时更新为当前时间 + 300 秒" }
                    else if inferredRoles?["token"]?.contains(index) == true { replacement = "目标代币" }
                    else { replacement = inferredRoles == nil ? "仅解码，未推断替换值" : "保留原参数" }
                    return TradeParamDiff(name: "\(name) (\(type))", original: String(describing: argument["value"] ?? "—"), replaced: "\(replacement) · \(signature)")
                }
            }
            let assetChanges = (result["assetChanges"] as? [[String: Any]] ?? []).map { change in
                TradeParamDiff(name: "发送者代币净变化", original: "\(change["asset"] as? String ?? "—"): \(change["amount"] as? String ?? "—")（原始单位）", replaced: "收据 Transfer 统计")
            }
            let referenceLabel = result["sourceReference"] as? String == "ordinary-buy" ? "参考买入" : "原交易"
            return TradeAnalysisSnapshot(alertId: alert.id, analysisId: analysisID, chain: chain, route: route, sourceTxHash: sourceTx,
                tokenAddress: token, paymentSymbol: symbol, paymentToken: paymentToken,
                targetContract: result["entry"] as? String ?? trade.target,
                methodLabel: result["method"] as? String ?? result["protocol"] as? String ?? "未识别",
                selector: result["selector"] as? String ?? "—",
                originalSpendDisplay: (result["sourceSpend"] as? String).map { "\(referenceLabel) \($0) \(symbol)" } ?? "—",
                walletBalanceDisplay: result["walletBalance"] as? String ?? "待查询",
                walletAddressDisplay: result["account"] as? String ?? "主钱包已加载",
                simulationState: executable ? .ready(note: route == .outerDex ? "点击后获取实时路由并模拟交易" : "预解析完成，点击后将模拟实际买入") : .warning(note: reasons.isEmpty ? "当前交易无法构造买入" : reasons),
                paramDiffs: catalog + assetChanges + (evidence.isEmpty ? [] : [TradeParamDiff(name: "解析依据", original: evidence, replaced: "结合实际交易核对")]),
                calldataPreview: (result["sourceCalldata"] as? String).map { "\(referenceLabel) Calldata（非买入预览）：\($0)" } ?? "", canExecute: executable,
                canSell: route == .outerDex ? executable : result["canSell"] as? Bool == true)
        } catch {
            return unavailable(alert: alert, chain: chain, route: route, reason: error.localizedDescription)
        }
    }

    public func execute(_ request: TradeExecutionRequest, settings: TradeSettings) async -> TradeExecutionStatus {
        do {
            guard let chainId = request.chainId ?? request.chain.chainId else { return .failed(reason: "请选择交易网络") }
            try await ensureChain(chainId, settings)
            let normalize = { TradeChain.normalizedIdentifier($0, chainId: chainId) }
            guard let analysis = analyses[request.analysisId], analysis.alertId == request.alertId, analysis.canExecute,
                  analysis.sourceTx == normalize(request.sourceTxHash),
                  analysis.token == normalize(request.tokenAddress), analysis.route == request.route,
                  analysis.chainId == (request.chainId ?? request.chain.chainId) else {
                return .failed(reason: "交易信息已变化，请重新解析后再买入")
            }
            let slippage: Int
            switch request.slippage {
            case .fastZero: slippage = 10_000
            case .pct10: slippage = 1_000
            case .pct20: slippage = 2_000
            case .pct35: slippage = 3_500
            }
            let multiplier: Int
            switch request.gas {
            case .standard: multiplier = 10_000
            case .fast: multiplier = 13_000
            case .turbo: multiplier = 18_000
            }
            let data = try await worker.call(method: method("execute", chainId), params: ["analysisId": analysis.id,
                "amount": request.amountOrPercent, "side": request.side == .buy ? "buy" : "sell", "slippageBps": slippage, "gasMultiplierBps": multiplier,
                "approvalMode": settings.resolvedApprovalMode.rawValue, "preApproveAfterBuy": settings.resolvedPreApproveAfterBuy], timeout: .seconds(1500))
            guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let status = result["status"] as? String, let hash = result["txHash"] as? String else {
                throw TradeProcess.WorkerError.invalidResponse
            }
            let link = request.chain.explorerTxPrefix.isEmpty ? "" : request.chain.explorerTxPrefix + hash
            if result["stage"] as? String == "approval" {
                return .failed(reason: "授权交易\(status == "pending" ? "等待确认" : status == "reverted" ? "已回滚" : "状态未知")，尚未广播买入：\(hash)")
            }
            switch status {
            case "confirmed":
                let asset = result["assetReceived"] as? [String: Any]
                guard request.side == .sell || asset?["status"] as? String == "received" else {
                    return .failed(reason: "交易已确认，但目标代币\(asset?["status"] as? String == "zero" ? "到账为零" : "到账未核实")：\(hash)")
                }
                if let post = result["postApproval"] as? [String: Any], let postStatus = post["status"] as? String {
                    let message: String
                    switch postStatus {
                    case "confirmed": message = "买后预授权已确认"
                    case "already_approved": message = "已有足够的卖出授权"
                    case "pending", "broadcast_unknown": message = "预授权状态待确认：\(post["txHash"] as? String ?? "")"
                    default: message = "预授权未完成：\(post["reason"] as? String ?? postStatus)"
                    }
                    return .confirmedWithNotice(txHash: hash, explorerUrl: link, notice: message)
                }
                return .confirmed(txHash: hash, explorerUrl: link)
            case "pending": return .submitted(txHash: hash, explorerUrl: link)
            case "broadcast_unknown": return .failed(reason: "广播结果未知，请先查询交易 \(hash)")
            case "reverted": return .failed(reason: "交易已回滚：\(hash)")
            case "expired": return .failed(reason: "Solana 交易已过期，未重新广播：\(hash)")
            default: return .failed(reason: "交易状态未确认：\(hash)")
            }
        } catch { return .failed(reason: error.localizedDescription) }
    }

    public func transactionStatus(chainId: Int, txHash: String, settings: TradeSettings) async -> TradeExecutionStatus? {
        do {
            try await ensureChain(chainId, settings)
            let data = try await worker.call(method: method("status", chainId), params: ["chainId": chainId, "txHash": txHash])
            guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let status = result["status"] as? String else { return nil }
            let prefix = TradeChain.from(chainId: chainId)?.explorerTxPrefix ?? ""
            let link = prefix.isEmpty ? "" : prefix + txHash
            switch status {
            case "pending": return .submitted(txHash: txHash, explorerUrl: link)
            case "confirmed":
                let asset = result["assetReceived"] as? [String: Any]
                guard result["kind"] as? String == "sell" || asset?["status"] as? String == "received" else {
                    return .failed(reason: "交易已确认，但目标代币到账未核实：\(txHash)")
                }
                return .confirmed(txHash: txHash, explorerUrl: link)
            case "reverted": return .failed(reason: "交易已回滚：\(txHash)")
            case "expired": return .failed(reason: "Solana 交易已过期：\(txHash)")
            default: return nil
            }
        } catch { return nil }
    }

    public func transactionHistory(chainId: Int, token: String, settings: TradeSettings) async -> [TradeHistoryRecord] {
        do {
            try await ensureChain(chainId, settings)
            let data = try await worker.call(method: method("intents", chainId), params: ["chainId": chainId])
            let normalize = { TradeChain.normalizedIdentifier($0, chainId: chainId) }
            guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let entries = result["intents"] as? [[String: Any]] else { return [] }
            return entries.reversed().compactMap { entry in
                guard let hash = entry["txHash"] as? String, let asset = entry["token"] as? String,
                      normalize(asset) == normalize(token), let status = entry["status"] as? String,
                      let kind = entry["kind"] as? String else { return nil }
                let prefix = TradeChain.from(chainId: chainId)?.explorerTxPrefix ?? ""
                let url = prefix.isEmpty ? "" : prefix + hash
                let state: TradeExecutionStatus
                switch status {
                case "confirmed":
                    if kind == "approval" || kind == "sell" || (entry["assetReceived"] as? [String: Any])?["status"] as? String == "received" {
                        state = .confirmed(txHash: hash, explorerUrl: url)
                    } else { state = .failed(reason: "交易已确认，但目标代币到账未核实：\(hash)") }
                case "pending": state = .submitted(txHash: hash, explorerUrl: url)
                case "reverted": state = .failed(reason: "交易已回滚：\(hash)")
                case "expired": state = .failed(reason: "Solana 交易已过期：\(hash)")
                default: state = .failed(reason: "广播结果未知，请先查询：\(hash)")
                }
                return TradeHistoryRecord(txHash: hash, kind: kind, amount: entry["amount"] as? String ?? "", status: state)
            }
        } catch { return [] }
    }

    public func portfolio(chainId: Int?, settings: TradeSettings, discoverHoldings: Bool = false) async -> TradePortfolioSnapshot {
        do {
            var params: [String: Any] = ["discoverHoldings": discoverHoldings]
            if discoverHoldings {
                params["credentialsFile"] = (settings.outerCredentialsFile ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                params["proxy"] = (settings.outerProxyURL ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            }
            if let chainId { params["chainId"] = chainId }
            func readPortfolio(_ id: Int) async throws -> [String: Any] {
                try await ensureChain(id, settings)
                let data = try await worker.call(method: method("portfolio", id), params: params, timeout: .seconds(30))
                guard let row = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw TradeProcess.WorkerError.invalidResponse }
                return row
            }
            let row: [String: Any]
            if let chainId { row = try await readPortfolio(chainId) }
            else {
                let evm = try? await readPortfolio(0)
                let sol = try? await readPortfolio(TradeChain.solanaTradeId)
                guard evm != nil || sol != nil else { throw TradeProcess.WorkerError.unavailable("无法读取钱包交易记录") }
                var combined = evm ?? sol ?? [:]
                if let evm, let sol {
                    for key in ["orders", "holdings"] {
                        let items = (evm[key] as? [[String: Any]] ?? []) + (sol[key] as? [[String: Any]] ?? [])
                        let date = key == "orders" ? "createdAt" : "lastActivityAt"
                        combined[key] = items.sorted { ($0[date] as? String ?? "") > ($1[date] as? String ?? "") }
                    }
                    combined["walletCoverage"] = (evm["walletCoverage"] as? [[String: Any]] ?? []) + (sol["walletCoverage"] as? [[String: Any]] ?? [])
                } else if discoverHoldings {
                    let missingIds = sol == nil ? [TradeChain.solanaTradeId] : ((try? configuration(settings))?.chains.map(\.chainId) ?? [])
                    combined["walletCoverage"] = (combined["walletCoverage"] as? [[String: Any]] ?? []) +
                        missingIds.map { ["chainId": $0, "status": "unavailable", "source": ""] }
                }
                row = combined
            }
            let account = row["account"] as? String ?? ""
            let holdingRows = row["holdings"] as? [[String: Any]] ?? []
            let holdings: [PortfolioHolding] = holdingRows.compactMap { item in
                guard let cid = item["chainId"] as? Int, let token = item["token"] as? String else { return nil }
                return PortfolioHolding(
                    chainId: cid,
                    token: token,
                    symbol: item["symbol"] as? String ?? "",
                    balance: item["balance"] as? String,
                    balanceRaw: item["balanceRaw"] as? String,
                    decimals: item["decimals"] as? Int,
                    balanceError: item["balanceError"] as? String,
                    buyCount: item["buyCount"] as? Int ?? 0,
                    sellCount: item["sellCount"] as? Int ?? 0,
                    pendingCount: item["pendingCount"] as? Int ?? 0,
                    lastActivityAt: item["lastActivityAt"] as? String ?? "",
                    lastEntry: item["lastEntry"] as? String ?? "",
                    lastRoute: item["lastRoute"] as? String ?? "",
                    lastSourceTxHash: item["lastSourceTxHash"] as? String ?? "",
                    inventorySource: item["inventorySource"] as? String ?? "",
                    inventoryStale: item["inventoryStale"] as? Bool ?? false,
                    risky: item["risky"] as? Bool ?? false,
                    sellableRaw: item["sellableRaw"] as? String,
                    sellableBalance: item["sellableBalance"] as? String,
                    valueUsdCents: item["valueUsdCents"] as? String,
                    priceSource: item["priceSource"] as? String ?? "",
                    priceStale: item["priceStale"] as? Bool ?? false
                )
            }
            let orderRows = row["orders"] as? [[String: Any]] ?? []
            let orders: [PortfolioOrder] = orderRows.compactMap { item in
                guard let cid = item["chainId"] as? Int,
                      let hash = item["txHash"] as? String,
                      let status = item["status"] as? String,
                      let kind = item["kind"] as? String else { return nil }
                let prefix = TradeChain.from(chainId: cid)?.explorerTxPrefix ?? ""
                let url = prefix.isEmpty ? "" : prefix + hash
                let receivedStatus = (item["assetReceived"] as? [String: Any])?["status"] as? String
                return PortfolioOrder(
                    chainId: cid,
                    nonce: item["nonce"] as? Int ?? 0,
                    txHash: hash,
                    status: status,
                    kind: kind,
                    token: item["token"] as? String ?? "",
                    amount: item["amount"] as? String ?? "",
                    entry: item["entry"] as? String ?? "",
                    createdAt: item["createdAt"] as? String ?? "",
                    sourceTxHash: item["sourceTxHash"] as? String ?? "",
                    route: item["route"] as? String ?? "",
                    replacesTxHash: item["replacesTxHash"] as? String ?? "",
                    replacedBy: item["replacedBy"] as? String ?? "",
                    explorerUrl: url,
                    assetReceivedStatus: receivedStatus
                )
            }
            let blockedRows = row["blocked"] as? [[String: Any]] ?? []
            let blocked: [BlockedChainEntry] = blockedRows.compactMap { item in
                guard let cid = item["chainId"] as? Int,
                      let hash = item["txHash"] as? String,
                      let kind = item["kind"] as? String else { return nil }
                return BlockedChainEntry(chainId: cid, txHash: hash, kind: kind)
            }
            let coverage = (row["walletCoverage"] as? [[String: Any]] ?? []).compactMap { result -> WalletCoverage? in
                guard let id = result["chainId"] as? Int, let status = result["status"] as? String else { return nil }
                return WalletCoverage(chainId: id, status: status, source: result["source"] as? String ?? "")
            }
            return TradePortfolioSnapshot(account: account, holdings: holdings, orders: orders, blocked: blocked, walletCoverage: coverage)
        } catch {
            return TradePortfolioSnapshot(error: error.localizedDescription)
        }
    }

    public func speedUp(chainId: Int, txHash: String, gasBumpBps: Int, settings: TradeSettings) async -> TxReplacementResult {
        await replaceTransaction(method: "speedUp", chainId: chainId, txHash: txHash, gasBumpBps: gasBumpBps, label: "加速", settings: settings)
    }

    public func inspectBtc(txHash: String, wallet: String) async -> BtcTxInspection? {
        do {
            var params: [String: Any] = ["txHash": txHash]
            if !wallet.isEmpty { params["wallet"] = wallet }
            let data = try await worker.call(method: "btc:inspect", params: params, timeout: .seconds(16))
            return try JSONDecoder().decode(BtcTxInspection.self, from: data)
        } catch {
            return nil
        }
    }

    public func txDigest(chainId: Int, txHash: String, wallet: String, token: String, blockHeight: Int?, blockHash: String?, settings: TradeSettings) async -> AlertTxEnrichment? {
        do {
            var params: [String: Any] = ["chainId": chainId, "txHash": txHash]
            if !wallet.isEmpty { params["wallet"] = wallet }
            if !token.isEmpty { params["token"] = token }
            if let blockHeight { params["blockHeight"] = blockHeight }
            if let blockHash { params["blockHash"] = blockHash }
            if chainId == TradeChain.solanaTradeId {
                let urls = solanaURLs(settings)
                if !urls.isEmpty { params["rpcUrls"] = Array(urls.prefix(3)) }
            } else {
                let config = try configuration(settings)
                guard let chain = config.chains.first(where: { $0.chainId == chainId }) else { return nil }
                params["rpcUrls"] = Array(chain.urls.prefix(3))
                params["nativeDecimals"] = chain.nativeDecimals
            }
            let data = try await worker.call(method: method("txDigest", chainId), params: params, timeout: .seconds(12))
            guard let row = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
            func parseLeg(_ obj: Any?) -> AlertFlowLeg? {
                guard let dict = obj as? [String: Any],
                      let rawAmount = dict["amount"] as? String else { return nil }
                return AlertFlowLeg(
                    amountText: dict["atomic"] as? Bool == true ? rawAmount : AlertAmountFormatter.compactDecimal(rawAmount),
                    symbol: dict["symbol"] as? String ?? "",
                    assetAddress: dict["asset"] as? String ?? "",
                    isEstimated: dict["estimated"] as? Bool == true,
                    rawAmount: rawAmount
                )
            }
            let wBal = (row["walletTokenBalance"] as? String).map { AlertAmountFormatter.compactDecimal($0) }
            let mBal = (row["myTokenBalance"] as? String).map { AlertAmountFormatter.compactDecimal($0) }
            guard let sourceHash = row["txHash"] as? String,
                  TradeChain.normalizedIdentifier(sourceHash, chainId: chainId) == TradeChain.normalizedIdentifier(txHash, chainId: chainId) else { return nil }
            return AlertTxEnrichment(
                chainId: chainId,
                txHash: sourceHash,
                tokenAddress: row["token"] as? String ?? token,
                tokenSymbol: row["tokenSymbol"] as? String ?? "",
                tokenName: row["tokenName"] as? String ?? "",
                walletAddress: row["wallet"] as? String ?? wallet,
                targetContract: row["target"] as? String ?? "",
                methodSelector: row["selector"] as? String ?? "",
                methodSignature: row["methodSignature"] as? String ?? "",
                methodArgsSummary: row["methodArgsSummary"] as? String ?? "",
                outLeg: parseLeg(row["outLeg"]),
                inLeg: parseLeg(row["inLeg"]),
                walletTokenBalance: wBal,
                myTokenBalance: mBal,
                note: (row["note"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                blockHeight: row["blockHeight"] as? Int,
                blockHash: row["blockHash"] as? String,
                isFinalized: row["finalized"] as? Bool == true
            )
        } catch {
            return nil
        }
    }

    public func analyzeMint(chainId: Int, txHash: String, wallet: String, settings: TradeSettings) async -> MintAnalysisSnapshot {
        do {
            try await ensureInitialized(settings)
            var params: [String: Any] = ["chainId": chainId, "txHash": txHash]
            if !wallet.isEmpty { params["wallet"] = wallet }
            let data = try await worker.call(method: "analyzeMint", params: params, timeout: .seconds(15))
            guard let row = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw TradeProcess.WorkerError.invalidResponse
            }
            return MintAnalysisSnapshot(
                analysisId: row["analysisId"] as? String ?? "",
                chainId: chainId,
                txHash: row["txHash"] as? String ?? txHash,
                to: row["to"] as? String ?? "",
                selector: row["selector"] as? String ?? "",
                methodSignature: row["methodSignature"] as? String ?? "",
                methodArgsSummary: row["methodArgsSummary"] as? String ?? "",
                tokenSymbol: row["tokenSymbol"] as? String ?? "",
                tokenName: row["tokenName"] as? String ?? "",
                valueWei: row["valueWei"] as? String ?? "0",
                valueFormatted: row["valueFormatted"] as? String ?? "0",
                nativeSymbol: row["nativeSymbol"] as? String ?? settings.chainNativeSymbol(chainId: chainId),
                replayable: row["replayable"] as? Bool == true,
                mode: row["mode"] as? String ?? "",
                replacedWalletCount: row["replacedWalletCount"] as? Int ?? 0,
                simOk: row["simOk"] as? Bool == true,
                simError: row["simError"] as? String ?? "",
                estimatedGas: row["estimatedGas"] as? String ?? "",
                myAddress: row["myAddress"] as? String ?? "",
                myNativeBalance: (row["myNativeBalance"] as? String).map { AlertAmountFormatter.compactDecimal($0) },
                reason: row["reason"] as? String ?? ""
            )
        } catch {
            return MintAnalysisSnapshot(chainId: chainId, txHash: txHash, reason: error.localizedDescription)
        }
    }

    public func executeMint(analysisId: String, chainId: Int, count: Int, gas: GasPreset, settings: TradeSettings) async -> MintBurstExecutionResult {
        do {
            try await ensureInitialized(settings)
            let multiplier: Int
            switch gas {
            case .standard: multiplier = 10_000
            case .fast: multiplier = 13_000
            case .turbo: multiplier = 18_000
            }
            let data = try await worker.call(
                method: "executeMint",
                params: ["analysisId": analysisId, "count": count, "gasMultiplierBps": multiplier],
                timeout: .seconds(60)
            )
            guard let row = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw TradeProcess.WorkerError.invalidResponse
            }
            let prefix = TradeChain.from(chainId: chainId)?.explorerTxPrefix ?? ""
            let rows = (row["results"] as? [[String: Any]] ?? []).map { item -> MintBurstTxResult in
                let hash = item["txHash"] as? String ?? ""
                return MintBurstTxResult(
                    index: item["index"] as? Int ?? 0,
                    nonce: item["nonce"] as? Int ?? 0,
                    txHash: hash,
                    status: item["status"] as? String ?? "unknown",
                    error: item["error"] as? String ?? "",
                    explorerUrl: (prefix.isEmpty || hash.isEmpty) ? "" : prefix + hash
                )
            }
            return MintBurstExecutionResult(
                chainId: chainId,
                to: row["to"] as? String ?? "",
                count: row["count"] as? Int ?? count,
                valueFormatted: row["valueFormatted"] as? String ?? "0",
                nativeSymbol: row["nativeSymbol"] as? String ?? settings.chainNativeSymbol(chainId: chainId),
                results: rows,
                error: nil
            )
        } catch {
            return MintBurstExecutionResult(chainId: chainId, error: error.localizedDescription)
        }
    }

    public func cancelTx(chainId: Int, txHash: String, gasBumpBps: Int, settings: TradeSettings) async -> TxReplacementResult {
        await replaceTransaction(method: "cancelTx", chainId: chainId, txHash: txHash, gasBumpBps: gasBumpBps, label: "取消", settings: settings)
    }

    private func replaceTransaction(method: String, chainId: Int, txHash: String, gasBumpBps: Int, label: String, settings: TradeSettings) async -> TxReplacementResult {
        do {
            try await ensureInitialized(settings)
            let data = try await worker.call(
                method: method,
                params: ["chainId": chainId, "txHash": txHash, "gasBumpBps": gasBumpBps],
                timeout: .seconds(60)
            )
            guard let row = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let status = row["status"] as? String,
                  let hash = row["txHash"] as? String else {
                throw TradeProcess.WorkerError.invalidResponse
            }
            let prefix = TradeChain.from(chainId: chainId)?.explorerTxPrefix ?? ""
            let url = prefix.isEmpty ? "" : prefix + hash
            let msg: String
            switch status {
            case "confirmed": msg = "\(label)交易已上链确认：\(AlertTextParser.abbreviate(hash, head: 10, tail: 8))"
            case "pending": msg = "\(label)交易已广播等待打包：\(AlertTextParser.abbreviate(hash, head: 10, tail: 8))"
            case "replaced": msg = "原交易已先一步上链确认，无需继续\(label)"
            case "reverted": msg = "\(label)交易已回滚：\(AlertTextParser.abbreviate(hash, head: 10, tail: 8))"
            default: msg = "\(label)交易已提交（\(status)）：\(AlertTextParser.abbreviate(hash, head: 10, tail: 8))"
            }
            return TxReplacementResult(success: status != "reverted", status: status, txHash: hash, explorerUrl: url, message: msg)
        } catch {
            return TxReplacementResult(success: false, status: "failed", message: "\(label)失败：\(error.localizedDescription)")
        }
    }

    private func unavailable(alert: AlertHistoryItem, chain: TradeChain, route: TradeRouteMode, reason: String) -> TradeAnalysisSnapshot {
        TradeAnalysisSnapshot(alertId: alert.id, chain: chain, route: route,
                              sourceTxHash: alert.trade?.txHash ?? "", tokenAddress: alert.trade?.token ?? "",
                              simulationState: .warning(note: reason), canExecute: false)
    }

    private func method(_ action: String, _ chainId: Int) -> String {
        chainId == TradeChain.solanaTradeId ? "solana:" + action : action
    }

    private func ensureChain(_ chainId: Int, _ settings: TradeSettings) async throws {
        guard chainId == TradeChain.solanaTradeId else { return try await ensureInitialized(settings) }
        let supplied = settings.walletVaultDirectory.trimmingCharacters(in: .whitespacesAndNewlines)
        let defaultVault = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("projects/tttbot/WalletVault/private").path
        let vault = supplied.isEmpty ? defaultVault : (supplied as NSString).expandingTildeInPath
        let endpoints = solanaURLs(settings)
        var args: [String: Any] = ["vaultDirectory": vault]
        if !endpoints.isEmpty { args["rpcUrls"] = Array(endpoints.prefix(12)) }
        _ = try await worker.call(method: "solana:init", params: args, timeout: .seconds(20))
    }

    private func solanaURLs(_ settings: TradeSettings) -> [String] {
        let urls = settings.profile(for: .solana).rpcUrl.split(whereSeparator: { $0 == "," || $0.isNewline })
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let registryURLs = registryChains().first { $0["name"] as? String == "solana" }
            .flatMap { $0["endpoints"] as? [[String: Any]] }?.compactMap { $0["url"] as? String } ?? []
        var seen = Set<String>()
        return (urls + registryURLs).filter { raw in
            guard let url = URL(string: raw), url.scheme == "https" || url.scheme == "http", url.host != nil else { return false }
            return seen.insert(raw).inserted
        }
    }

    private func registryChains() -> [[String: Any]] {
        guard let data = try? Data(contentsOf: registryURL),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [] }
        return object["chains"] as? [[String: Any]] ?? []
    }

    private func ensureInitialized(_ settings: TradeSettings) async throws {
        let config = try configuration(settings)
        if initializedConfig == config, await worker.isRunning() { return }
        if let task = initTask, let inFlightConfig = initConfig, let inFlightID = initID {
            do {
                try await task.value
                finishInitialization(id: inFlightID, config: inFlightConfig, succeeded: true)
            } catch {
                finishInitialization(id: inFlightID, config: inFlightConfig, succeeded: false)
                if inFlightConfig == config { throw error }
            }
            if inFlightConfig == config { return }
            return try await ensureInitialized(settings)
        }
        let chainData: [[String: Any]] = config.chains.map { ["chainId": $0.chainId, "rpcUrls": $0.urls, "nativeDecimals": $0.nativeDecimals] }
        let task = Task { [worker] in
            _ = try await worker.call(method: "init", params: ["chains": chainData, "vaultDirectory": config.vaultDirectory], timeout: .seconds(30))
        }
        let id = UUID()
        initID = id
        initTask = task
        initConfig = config
        do {
            try await task.value
            finishInitialization(id: id, config: config, succeeded: true)
        } catch {
            finishInitialization(id: id, config: config, succeeded: false)
            throw error
        }
    }

    private func finishInitialization(id: UUID, config: Config, succeeded: Bool) {
        guard initID == id else { return }
        initializedConfig = succeeded ? config : nil
        analyses = analyses.filter { $0.value.chainId == TradeChain.solanaTradeId }
        initTask = nil
        initConfig = nil
        initID = nil
    }

    private func configuration(_ settings: TradeSettings) throws -> Config {
        let home = FileManager.default.homeDirectoryForCurrentUser
        let defaultVault = home.appendingPathComponent("projects/tttbot/WalletVault/private").path
        let supplied = settings.walletVaultDirectory.trimmingCharacters(in: .whitespacesAndNewlines)
        let vault = supplied.isEmpty ? defaultVault : (supplied as NSString).expandingTildeInPath
        var urlsByID: [Int: [String]] = [:]
        var decimalsByID: [Int: Int] = [:]
        for row in registryChains() {
            guard let id = row["chainId"] as? Int, let nodes = row["endpoints"] as? [[String: Any]] else { continue }
            urlsByID[id] = nodes.compactMap { $0["url"] as? String }
        }
        func splitURLs(_ value: String) -> [String] {
            value.split(whereSeparator: { $0 == "," || $0 == "\n" }).map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        }
        for chain in TradeChain.allCases where chain.isEvm {
            guard let id = chain.chainId else { continue }
            let preferred = splitURLs(settings.profile(for: chain).rpcUrl)
            let all = preferred + (urlsByID[id] ?? [])
            urlsByID[id] = Array(NSOrderedSet(array: all)) as? [String] ?? all
        }
        for custom in settings.customChains ?? [] where custom.chainId > 0 && TradeChain.from(chainId: custom.chainId) == nil {
            let decimals = custom.nativeDecimals ?? 18
            guard (0...255).contains(decimals) else { throw TradeProcess.WorkerError.unavailable("自定义链原生币精度必须在 0–255 之间") }
            urlsByID[custom.chainId] = splitURLs(custom.rpcUrl)
            decimalsByID[custom.chainId] = decimals
        }
        let chains = urlsByID.keys.sorted().compactMap { id -> ChainConfig? in
            guard id > 0, let urls = urlsByID[id], !urls.isEmpty else { return nil }
            return ChainConfig(chainId: id, urls: urls, nativeDecimals: decimalsByID[id] ?? 18)
        }
        guard !chains.isEmpty else { throw TradeProcess.WorkerError.unavailable("没有配置任何 EVM RPC") }
        return Config(vaultDirectory: vault, chains: chains)
    }
}
