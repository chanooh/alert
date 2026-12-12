import Foundation

public struct TradeNoticeIntent: Equatable, Sendable {
    public let route: TradeRouteMode
    public let side: TradeSide?
    public let chainId: Int

    public var label: String {
        if route == .innerCurve { return "内盘买入" }
        switch side {
        case .buy: return "原交易：外盘买入"
        case .sell: return "原交易：外盘卖出"
        case nil: return "原交易：外盘兑换 · 方向未确认"
        }
    }

    private static let innerKinds: Set<String> = ["curve-buy", "launch-buy", "curve-candidate"]

    public static func resolve(_ item: AlertHistoryItem) -> Self? {
        guard !item.localTest else { return nil }
        if let trade = item.trade, trade.version == 1 {
            switch trade.kind {
            case "swap-buy": return .init(route: .outerDex, side: .buy, chainId: trade.chainId)
            case "swap-sell": return .init(route: .outerDex, side: .sell, chainId: trade.chainId)
            case "swap": return .init(route: .outerDex, side: nil, chainId: trade.chainId)
            case let kind where innerKinds.contains(kind):
                return .init(route: .innerCurve, side: .buy, chainId: trade.chainId)
            default: return nil
            }
        }
        // Solana and older WalletMonitor alerts may only have the signed message body.
        let lines = item.message.components(separatedBy: .newlines)
        let fields = lines.first?.components(separatedBy: " · ") ?? []
        guard fields.count >= 2, item.title == "WalletMonitor · \(fields[1])",
              let chainId = TradeChain(rawValue: fields[0])?.chainId else { return nil }
        if innerKinds.contains(fields[1]) { return .init(route: .innerCurve, side: .buy, chainId: chainId) }
        guard fields[1] == "swap" else { return nil }
        let side: TradeSide? = lines.dropFirst().first == "方向 买入" ? .buy :
            lines.dropFirst().first == "方向 卖出" ? .sell : nil
        return .init(route: .outerDex, side: side, chainId: chainId)
    }

    public func token(in item: AlertHistoryItem) -> String? {
        let raw = item.trade?.token ?? item.message.components(separatedBy: .newlines)
            .first(where: { $0.hasPrefix("资产 ") }).map { String($0.dropFirst("资产 ".count)) } ?? ""
        guard TradeManualInput.validToken(raw, chainId: chainId) else { return nil }
        let token = TradeChain.normalizedIdentifier(raw, chainId: chainId)
        // Old swap payloads only named the received asset, which can be the quote currency.
        if route == .outerDex, side == nil, Self.legacyQuoteTokens[chainId]?.contains(token) == true { return nil }
        return token
    }

    public func sourceHash(in item: AlertHistoryItem) -> String? {
        if let hash = item.trade?.txHash, TradeManualInput.validHash(hash, chainId: chainId) { return hash }
        let inputs = chainId == TradeChain.solanaTradeId
            ? AlertTextParser.solanaTradeInputCandidates(from: item.message)
            : AlertTextParser.tradeInputCandidates(from: item.message)
        return inputs.preferredTransaction
    }

    public func isReady(in item: AlertHistoryItem) -> Bool {
        route == .outerDex ? token(in: item) != nil : sourceHash(in: item) != nil
    }

    private static let legacyQuoteTokens: [Int: Set<String>] = [
        1: ["0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2", "0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48", "0xdac17f958d2ee523a2206206994597c13d831ec7"],
        56: ["0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c", "0x55d398326f99059ff775485246999027b3197955", "0x8ac76a51cc950d9822d68b83fe1ad97b32cd580d", "0x8d0d000ee44948fc98c9b98a4fa4921476f08b0d"],
        8453: ["0x4200000000000000000000000000000000000006", "0x833589fcd6edb6e08f4c7c32d4f71b54bda02913"],
        42161: ["0x82af49447d8a07e3bd95bd0d56f35241523fbab1", "0xaf88d065e77c8cc2239327c5edb3a432268e5831"],
        43114: ["0xb31f66aa3c1e785363f0875a1b74e27b85fd66c7", "0xb97ef9ef8734c71904d8002f8b6bc66dd9c48a6e"],
        TradeChain.solanaTradeId: ["So11111111111111111111111111111111111111112", "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"]
    ]
}
