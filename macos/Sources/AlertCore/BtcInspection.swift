import Foundation

public struct BtcTxInspection: Codable, Equatable, Sendable {
    public struct AlkaneEdict: Codable, Equatable, Sendable, Hashable {
        public let id: String
        public let label: String
        public let amount: String
        public let output: Int
    }

    public struct AlkaneStep: Codable, Equatable, Sendable, Identifiable {
        public var id: Int { index }
        public let index: Int
        public let protocolTag: String
        public let pointer: Int?
        public let refund: Int?
        public let edicts: [AlkaneEdict]
        public let cellpack: [String]
        public let contract: String
        public let opcode: String
        public let action: String
        public let summary: String
        public let path: [String]
        public let amountIn: String?
        public let minOut: String?
        public let deadline: String?
    }

    public struct RunestoneMint: Codable, Equatable, Sendable {
        public let id: String
        public let name: String
        public let symbol: String
        public let defaultAmount: String?
    }

    public struct RunestoneEtching: Codable, Equatable, Sendable {
        public let name: String
        public let symbol: String
        public let terms: Bool
        public let divisibility: Int
        public let premine: String?
        public let amount: String?
        public let cap: String?
    }

    public struct RunestoneEdict: Codable, Equatable, Sendable, Hashable {
        public let id: String
        public let name: String
        public let symbol: String
        public let amount: String
        public let output: Int
    }

    public struct Runestone: Codable, Equatable, Sendable {
        public let action: String
        public let mint: RunestoneMint?
        public let etching: RunestoneEtching?
        public let edicts: [RunestoneEdict]
    }

    public struct Inscription: Codable, Equatable, Sendable, Identifiable {
        public var id: Int { index }
        public let index: Int
        public let contentType: String
        public let contentTypeShort: String
        public let contentEncoding: String?
        public let metaprotocol: String?
        public let parent: String?
        public let delegate: String?
        public let bodySize: Int
        public let bodyHash: String?
        public let pngSize: String?
        public let textPreview: String?
        public let jsonPretty: String?
        public let jsonProtocol: String?
        public let jsonOp: String?
        public let jsonTick: String?
        public let jsonAmt: String?
        public let imageBase64: String?
    }

    public struct TransferredAsset: Codable, Equatable, Sendable, Identifiable {
        public var id: String { inscriptionId ?? "\(originTxid):\(voutIndex)" }
        public let assetType: String
        public let inscriptionId: String?
        public let originTxid: String
        public let originBlockHeight: Int?
        public let hops: Int
        public let voutIndex: Int
        public let recipient: String
        public let sats: Int
        public let summary: String
        public let inscription: Inscription?
    }

    public struct OpReturn: Codable, Equatable, Sendable, Hashable {
        public let protocolName: String
        public let summary: String
        public let rawHex: String
        public let jsonPretty: String?

        enum CodingKeys: String, CodingKey {
            case protocolName = "protocol"
            case summary, rawHex, jsonPretty
        }
    }

    public struct WitnessInfo: Codable, Equatable, Sendable {
        public let maxStackItems: Int
        public let totalWitnessBytes: Int
        public let leafScriptBytes: Int
        public let deepScript: Bool
    }

    public struct Lineage: Codable, Equatable, Sendable {
        public let role: String
        public let parentTxid: String?
        public let funderAddress: String?
        public let zeroPlatformFee: Bool
        public let platformFeeLabel: String
        public let splitCount: Int
        public let commitFeeRate: Double?
        public let commitFeeSats: Int
        public let revealedCount: Int
        public let trackedOutputsCount: Int
        public let sampleRevealTxids: [String]
        public let firstRevealSummary: String?
        public let firstRevealImageBase64: String?
    }

    public struct UtxoInput: Codable, Equatable, Sendable, Identifiable {
        public var id: Int { index }
        public let index: Int
        public let prevTxid: String
        public let prevVout: Int
        public let address: String
        public let scriptType: String
        public let sats: Int
        public let btc: String
        public let isActor: Bool
    }

    public struct UtxoOutput: Codable, Equatable, Sendable, Identifiable {
        public var id: Int { vout }
        public let vout: Int
        public let address: String
        public let scriptType: String
        public let sats: Int
        public let btc: String
        public let roleTag: String
        public let isActor: Bool
    }

    public struct WalletSummary: Codable, Equatable, Sendable {
        public let address: String
        public let netSats: String
        public let netBtc: String
        public let balanceSats: Int?
        public let balanceBtc: String?
        public let txCount: Int?
        public let mempoolTxCount: Int?
    }

    public let txid: String
    public let `protocol`: String
    public let headline: String
    public let tags: [String]
    public let confirmed: Bool
    public let blockHeight: Int?
    public let blockTime: Int64?
    public let confirmations: Int
    public let size: Int
    public let vsize: Int
    public let weight: Int
    public let feeSats: Int
    public let feeBtc: String
    public let feeRateSatVb: Double?
    public let rbfEnabled: Bool
    public let alkanesSteps: [AlkaneStep]
    public let runestone: Runestone?
    public let inscriptions: [Inscription]
    public let transferredAssets: [TransferredAsset]?
    public let opReturns: [OpReturn]
    public let witnessInfo: WitnessInfo
    public let lineage: Lineage?
    public let totalInputs: Int
    public let totalOutputs: Int
    public let inputs: [UtxoInput]
    public let outputs: [UtxoOutput]
    public let walletSummary: WalletSummary
    public let sourceMirror: String
}
