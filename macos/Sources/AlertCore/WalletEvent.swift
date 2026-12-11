import Foundation

public struct WalletEvent: Codable, Equatable, Hashable, Sendable {
    public struct Flow: Codable, Equatable, Hashable, Sendable {
        public let direction: String
        public let asset: String
        public let atoms: String
        public let symbol: String?
        public let decimals: Int?

        var display: AlertFlowLeg {
            let address = asset == "native" ? "" : asset
            let label = symbol ?? (address.isEmpty ? "" : AlertTextParser.abbreviate(address, head: 6, tail: 4))
            guard let decimals, (0...255).contains(decimals), atoms.utf8.allSatisfy({ (48...57).contains($0) }) else {
                if !label.isEmpty {
                    return .init(amountText: "", symbol: label, assetAddress: address, rawAmount: atoms)
                }
                return .init(amountText: atoms, symbol: "原子单位", assetAddress: address, rawAmount: atoms)
            }
            let digits = String(repeating: "0", count: max(0, decimals + 1 - atoms.count)) + atoms
            let p = digits.index(digits.endIndex, offsetBy: -decimals)
            let value = decimals == 0 ? digits : "\(digits[..<p]).\(digits[p...])"
            return .init(amountText: AlertAmountFormatter.compactDecimal(value), symbol: label, assetAddress: address, rawAmount: atoms)
        }
    }

    public let version: Int
    public let eventId: String
    public let family: String
    public let chain: String
    public let chainId: Int?
    public let txId: String
    public let blockHeight: Int
    public let blockHash: String?
    public let observedAt: Int64
    public let wallet: String?
    public let groups: [String]
    public let target: String?
    public let selector: String?
    public let asset: String?
    public let kind: String
    public let direction: String
    public let state: String
    public let `protocol`: String?
    public let confidence: String?
    public let destination: String?
    public let sourceChain: String?
    public let sourceTx: String?
    public let tokenId: String?
    public let reason: String?
    public let flows: [Flow]
}
