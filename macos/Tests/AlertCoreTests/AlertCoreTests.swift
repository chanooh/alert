import Foundation
import XCTest
@testable import AlertCore

final class AlertCoreTests: XCTestCase {
    func testMacMqttClientIdentifiersAreUniqueAndPortable() {
        let ids = Set((0..<100).map { _ in NativeMqttReceiver.makeClientId() })
        XCTAssertEqual(ids.count, 100)
        XCTAssertTrue(ids.allSatisfy { $0.hasPrefix("alertmac-") && $0.utf8.count <= 23 })
    }
    func testTradeInputCandidatesPreferLabeledTokenAndTransaction() {
        let wallet = "0x" + String(repeating: "1", count: 40)
        let token = "0x" + String(repeating: "a", count: 40)
        let hash = "0x" + String(repeating: "b", count: 64)
        let otherHash = "0x" + String(repeating: "c", count: 64)
        let text = "BSC\n钱包: \(wallet)\nCA: \(token)\n历史: \(otherHash)\n交易哈希: \(hash)\n\(token.uppercased().replacingOccurrences(of: "0X", with: "0x"))"
        let candidates = AlertTextParser.tradeInputCandidates(from: text)
        XCTAssertEqual(candidates.preferredToken, token)
        XCTAssertEqual(candidates.preferredTransaction, hash)
        XCTAssertEqual(candidates.tokenAddresses.count, 2)
        XCTAssertEqual(candidates.transactionHashes.count, 2)
        let fromLinks = AlertTextParser.tradeInputCandidates(from: "https://example.test/token/\(token) https://example.test/tx/\(hash)")
        XCTAssertEqual(fromLinks.preferredToken, token)
        XCTAssertEqual(fromLinks.preferredTransaction, hash)
    }

    func testTradeInputCandidatesDoNotGuessAmbiguousOrWalletOnlyAddress() {
        let wallet = "0x" + String(repeating: "1", count: 40)
        let token = "0x" + String(repeating: "a", count: 40)
        let hash = "0x" + String(repeating: "b", count: 64)
        let walletOnly = AlertTextParser.tradeInputCandidates(from: "wallet: \(wallet)\ntx: \(hash)")
        XCTAssertNil(walletOnly.preferredToken)
        XCTAssertEqual(walletOnly.preferredTransaction, hash)
        let ambiguous = AlertTextParser.tradeInputCandidates(from: "\(wallet) \(token)")
        XCTAssertNil(ambiguous.preferredToken)
        XCTAssertEqual(ambiguous.tokenAddresses.count, 2)
        let unique = AlertTextParser.tradeInputCandidates(from: "\(token) \(hash)")
        XCTAssertEqual(unique.preferredToken, token)
        XCTAssertEqual(unique.preferredTransaction, hash)
    }

    func testManualInnerTradeAcceptsOnlyTransactionHash() throws {
        let token = "0x" + String(repeating: "a", count: 40)
        let hash = "0x" + String(repeating: "b", count: 64)
        let inner = try XCTUnwrap(TradeManualInput.context(chainId: 56, route: .innerCurve, token: "", txHash: hash))
        XCTAssertEqual(inner.txHash, hash)
        XCTAssertEqual(inner.token, "")
        XCTAssertNil(TradeManualInput.context(chainId: 56, route: .innerCurve, token: "invalid", txHash: hash))
        XCTAssertNil(TradeManualInput.context(chainId: 56, route: .innerCurve, token: token, txHash: ""))
        XCTAssertNil(TradeManualInput.context(chainId: 56, route: .outerDex, token: "", txHash: hash))
        XCTAssertNotNil(TradeManualInput.context(chainId: 56, route: .outerDex, token: token, txHash: ""))
    }

    func testServerTradeSignatureAndHistory() throws {
        let trade = AlertTradeContext(chainId: 33002, txHash: "0x" + String(repeating: "a", count: 64),
            wallet: "0x" + String(repeating: "b", count: 40), token: "0x" + String(repeating: "c", count: 40), target: "", kind: "curve-candidate")
        let signature = "3b0baa563069d161883ee2e207511a88dd5b091843d5b938b0ec6eab62910c8b"
        let event = SignedAlertEvent(id: "id", deviceId: "device", level: .warning, title: "title",
            message: "message", createdAt: 1, signature: signature, trade: trade)
        let wire = try JSONEncoder().encode(event)
        let decoded = try XCTUnwrap(AlertVerifier.decodeAndVerify(payload: wire, expectedDeviceId: "device", secret: "secret", nowMillis: 1))
        XCTAssertEqual(decoded.trade, trade)
        let changed = AlertTradeContext(chainId: 56, txHash: trade.txHash, wallet: trade.wallet, token: trade.token, target: trade.target, kind: trade.kind)
        let altered = SignedAlertEvent(id: "id", deviceId: "device", level: .warning, title: "title",
            message: "message", createdAt: 1, signature: signature, trade: changed)
        XCTAssertFalse(AlertVerifier.verify(altered, expectedDeviceId: "device", secret: "secret", nowMillis: 1))
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let path = dir.appendingPathComponent("history.json")
        XCTAssertEqual(HistoryStore(fileUrl: path).recordIfNew(event)?.trade, trade)
        XCTAssertEqual(HistoryStore(fileUrl: path).list().first?.trade, trade)
        XCTAssertEqual(TradeChain.from(chainId: 33002), .zero)
    }
    func testHmacSignAndVerifyWithWindow() {
        let now: Int64 = 1_750_000_000_000
        let secret = "test-hmac-secret"
        let signed = AlertVerifier.sign(
            id: "evt-1",
            deviceId: "dev-mac",
            level: .urgent,
            title: "Launch",
            message: "Token live",
            createdAt: now - 30_000,
            secret: secret
        )

        XCTAssertTrue(AlertVerifier.verify(signed, expectedDeviceId: "dev-mac", secret: secret, nowMillis: now))
        XCTAssertFalse(AlertVerifier.verify(signed, expectedDeviceId: "other-dev", secret: secret, nowMillis: now))
        XCTAssertFalse(AlertVerifier.verify(signed, expectedDeviceId: "dev-mac", secret: "wrong", nowMillis: now))

        let expired = AlertVerifier.sign(
            id: "evt-2",
            deviceId: "dev-mac",
            level: .info,
            title: "Old",
            message: "Expired",
            createdAt: now - AlertVerifier.maxDeliveryAgeMs - 1,
            secret: secret
        )
        XCTAssertFalse(AlertVerifier.verify(expired, expectedDeviceId: "dev-mac", secret: secret, nowMillis: now))

        let future = AlertVerifier.sign(
            id: "evt-3",
            deviceId: "dev-mac",
            level: .info,
            title: "Future",
            message: "Skew",
            createdAt: now + AlertVerifier.maxFutureSkewMs + 1,
            secret: secret
        )
        XCTAssertFalse(AlertVerifier.verify(future, expectedDeviceId: "dev-mac", secret: secret, nowMillis: now))
    }

    func testMqttPacketCodecStreamAndRemainingLength() throws {
        // Test CONNECT / SUBSCRIBE / PUBACK encoding shape
        let connect = MqttPacketCodec.encodeConnect(
            clientId: "alert-mac-1",
            username: "u",
            password: "p",
            keepAliveSeconds: 60,
            cleanSession: true
        )
        XCTAssertEqual(connect.first, 0x10)

        let sub = MqttPacketCodec.encodeSubscribe(packetId: 7, topic: "alert/dev1/events", qos: 1)
        XCTAssertEqual(sub.first, 0x82)

        let puback = MqttPacketCodec.encodePubAck(packetId: 42)
        XCTAssertEqual(Array(puback), [0x40, 0x02, 0x00, 0x2A])

        // Build a stream with CONNACK + SUBACK + QoS1 PUBLISH (>127 bytes to test multi-byte remaining length) + PINGRESP
        let payload = Data(repeating: 0x41, count: 160) // "AAA..."
        let topic = Data("alert/dev1/events".utf8)
        var publishBody = Data()
        publishBody.append(contentsOf: [UInt8(topic.count >> 8), UInt8(topic.count & 0xFF)])
        publishBody.append(topic)
        publishBody.append(contentsOf: [0x00, 0x09]) // packetId = 9
        publishBody.append(payload)

        var publishPacket = Data([0x32]) // PUBLISH, QoS 1
        publishPacket.append(MqttPacketCodec.encodeRemainingLength(publishBody.count))
        publishPacket.append(publishBody)

        let stream = Data([0x20, 0x02, 0x00, 0x00]) // CONNACK ok
            + Data([0x90, 0x03, 0x00, 0x07, 0x01])  // SUBACK id=7 qos=1
            + publishPacket
            + Data([0xD0, 0x00])                    // PINGRESP

        // Feed byte-by-byte to verify partial packet handling
        var buffer = Data()
        var decoded: [MqttInboundPacket] = []
        for byte in stream {
            buffer.append(byte)
            let batch = try MqttPacketCodec.decodePackets(from: &buffer)
            decoded.append(contentsOf: batch)
        }

        XCTAssertTrue(buffer.isEmpty)
        XCTAssertEqual(decoded.count, 4)
        XCTAssertEqual(decoded[0], .connAck(sessionPresent: false, returnCode: 0))
        XCTAssertEqual(decoded[1], .subAck(packetId: 7, returnCodes: [1]))
        XCTAssertEqual(decoded[2], .publish(topic: "alert/dev1/events", payload: payload, qos: 1, packetId: 9))
        XCTAssertEqual(decoded[3], .pingResp)
    }

    func testEntityExtractionAndFiltering() {
        let tx = "0x" + String(repeating: "1234abcd", count: 8)
        let addr = "0x" + String(repeating: "deadbeef", count: 5)
        let sol = "So11111111111111111111111111111111111111112"
        let plainHash = String(repeating: "abcdef0123456789", count: 4)
        let text = "买入成功：https://bscscan.com/tx/\(tx)。\nCA: \(addr)\nSOL: \(sol)\nHash: \(plainHash)"

        let entities = AlertTextParser.extractEntities(from: text)
        XCTAssertTrue(entities.contains { $0.kind == .url && $0.value == "https://bscscan.com/tx/\(tx)" })
        XCTAssertTrue(entities.contains { $0.kind == .evmTx && $0.value == tx })
        XCTAssertTrue(entities.contains { $0.kind == .evmAddress && $0.value == addr })
        XCTAssertTrue(entities.contains { $0.kind == .solanaAddress && $0.value == sol })
        XCTAssertFalse(entities.contains { $0.value == plainHash })
    }

    func testHistoryStoreDedupCleanupAndRestore() {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("alert-mac-test-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let file = tempDir.appendingPathComponent("history.json")
        let store = HistoryStore(fileUrl: file)
        let now: Int64 = 1_750_000_000_000

        let e1 = AlertVerifier.sign(id: "e1", deviceId: "d", level: .info, title: "Info", message: "m1", createdAt: now - 1000, secret: "s")
        let e2 = AlertVerifier.sign(id: "e2", deviceId: "d", level: .urgent, title: "Urgent", message: "m2", createdAt: now, secret: "s")

        XCTAssertNotNil(store.recordIfNew(e1))
        XCTAssertNil(store.recordIfNew(e1)) // Retry must be deduplicated
        XCTAssertNotNil(store.recordIfNew(e2))

        let removed = store.clearMatching(preset: .infoOnly, nowMillis: now)
        XCTAssertEqual(removed.count, 1)
        XCTAssertEqual(store.list().count, 1)

        store.restore(removed)
        XCTAssertEqual(store.list().count, 2)

        // Reload from disk keeps dedup state
        let reloaded = HistoryStore(fileUrl: file)
        XCTAssertNil(reloaded.recordIfNew(e1))
        XCTAssertEqual(reloaded.list().count, 2)
    }

    func testTemporaryMuteExpiration() {
        let now: Int64 = 10_000_000
        let active = AppConfig(silentMode: false, muteUntilMillis: now + 30 * 60_000)
        XCTAssertTrue(active.isEffectivelySilent(nowMillis: now))
        XCTAssertEqual(AlertTextParser.formatRemainingMute(active.remainingMuteMillis(nowMillis: now)), "30 分钟")
        XCTAssertFalse(active.isEffectivelySilent(nowMillis: now + 30 * 60_000 + 1))
    }

    func testCustomChainNativeDecimalsRemainBackwardCompatible() throws {
        let old = Data(#"{"chainId":12345,"name":"Example","nativeSymbol":"ETH","rpcUrl":"https://example.test","quickAmounts":["0.1"]}"#.utf8)
        let decoded = try JSONDecoder().decode(CustomChainProfile.self, from: old)
        XCTAssertNil(decoded.nativeDecimals)
        let custom = CustomChainProfile(chainId: 12345, name: "Example", nativeSymbol: "ETH", rpcUrl: "https://example.test", quickAmounts: ["0.1"], nativeDecimals: 6)
        let roundTrip = try JSONDecoder().decode(CustomChainProfile.self, from: JSONEncoder().encode(custom))
        XCTAssertEqual(roundTrip.nativeDecimals, 6)
    }

    func testAmountValidationDoesNotRoundTinyDecimals() {
        XCTAssertTrue(TradeAmountInput.isPositiveDecimal("0." + String(repeating: "0", count: 254) + "1"))
        XCTAssertTrue(TradeAmountInput.isPositiveDecimal("200.123456"))
        for bad in ["0", "0.000", "-1", ".1", "1.", "1e-8", "1,5", ""] {
            XCTAssertFalse(TradeAmountInput.isPositiveDecimal(bad), bad)
        }
    }

    func testTradeChainInferenceAndStubAnalysis() async {
        let tx = "0x" + String(repeating: "1234abcd", count: 8)
        let ca = "0x" + String(repeating: "deadbeef", count: 5)
        let item = AlertHistoryItem(
            id: "wm-1",
            level: .warning,
            title: "WalletMonitor · curve-buy",
            message: "bsc · curve-buy · 未最终确认\nFour.meme V2\n资产 \(ca)\nhttps://bscscan.com/tx/\(tx)",
            createdAt: 1_750_000_000_000
        )

        XCTAssertEqual(TradeChain.infer(from: item.message), .bsc)
        let engine = StubTradeEngine()
        let snapshot = await engine.analyze(
            alert: item,
            chainOverride: nil,
            route: .innerCurve,
            amountText: "0.2",
            settings: TradeSettings()
        )
        XCTAssertEqual(snapshot.chain, .bsc)
        XCTAssertEqual(snapshot.sourceTxHash, tx)
        XCTAssertEqual(snapshot.tokenAddress, ca)
        XCTAssertTrue(snapshot.methodLabel.contains("Four.meme"))
    }

    func testLocalEncryptedSecretStoreRoundTrip() {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("alert-secret-test-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let file = tempDir.appendingPathComponent("secrets.enc.json")
        let key = tempDir.appendingPathComponent(".secrets.key")

        let store = KeychainStore(fileUrl: file, keyUrl: key)
        store.set(.mqttPassword, value: "pwd-123")
        store.set(.deviceHmacSecret, value: "hmac-xyz")

        let reloaded = KeychainStore(fileUrl: file, keyUrl: key)
        XCTAssertEqual(reloaded.get(.mqttPassword), "pwd-123")
        XCTAssertEqual(reloaded.get(.deviceHmacSecret), "hmac-xyz")

        let rawFile = (try? String(contentsOf: file, encoding: .utf8)) ?? ""
        XCTAssertFalse(rawFile.contains("pwd-123"))
        XCTAssertFalse(rawFile.contains("hmac-xyz"))
    }

    func testVaultCustodyMintAndV150DigestParsing() {
        let tx = "0x" + String(repeating: "ab12cd34", count: 8)
        let vault = "0x" + String(repeating: "aa", count: 20)
        let wallet = "0x" + String(repeating: "11", count: 20)
        let mintItem = AlertHistoryItem(
            id: "wm-nft-1",
            level: .info,
            title: "WalletMonitor · nft-mint",
            message: """
                bsc · nft-mint · 未最终确认
                Alpha
                资产 \(vault)
                付款钱包 \(wallet)
                交互合约 \(vault) · 0xfdb4489d
                NFT 铸入合约金库 \(vault)
                https://bscscan.com/tx/\(tx)
                """,
            createdAt: 1_750_000_000_000
        )

        let digest = AlertSummaryDigest.parse(mintItem)
        XCTAssertEqual(digest.actionKind, .mint)
        XCTAssertEqual(digest.groups, ["Alpha"])
        XCTAssertEqual(digest.protocolLabel, "金库托管")
        XCTAssertFalse(digest.protocolLabel.contains("0x"))

        let enriched = digest.merged(with: AlertTxEnrichment(
            chainId: 56,
            txHash: tx,
            tokenAddress: vault,
            tokenSymbol: "DEMO",
            tokenName: "Demo NFT",
            walletAddress: wallet,
            targetContract: vault,
            methodSelector: "0xfdb4489d"
        ))
        XCTAssertEqual(enriched.tokenSymbol, "DEMO")
        XCTAssertEqual(enriched.tokenName, "Demo NFT")
        XCTAssertEqual(enriched.tokenDisplayLabel, "DEMO (Demo NFT)")

        let gasItem = AlertHistoryItem(
            id: "wm-gas-1",
            level: .warning,
            title: "WalletMonitor · 母钱包批量发油",
            message: """
                ethereum · batch-gas-funding · 未最终确认
                Beta
                付款钱包 \(wallet)
                首批接收地址 0x0000000000000000000000000000000000009001
                5 分钟内向 5 个不同地址批量分发小额 Gas；疑似启动脚本矩阵打新
                https://etherscan.io/tx/\(tx)
                """,
            createdAt: 1_750_000_001_000
        )
        let gasDigest = AlertSummaryDigest.parse(gasItem)
        XCTAssertEqual(gasDigest.actionKind, .batchGas)
        XCTAssertEqual(gasDigest.groups, ["Beta"])
        XCTAssertTrue(gasDigest.protocolLabel.isEmpty)
        XCTAssertTrue(gasDigest.reasonNote.contains("批量分发"))

        let batchItem = AlertHistoryItem(
            id: "wm-batch-1", level: .warning, title: "WalletMonitor · 疑似合约批量分发",
            message: """
                ethereum · batch-distribution · 未最终确认
                Beta
                接收地址 19 个
                参数中每笔 0.003 ETH
                成功调用批量分发方法，参数包含 19 个接收地址；实际逐笔到账待核实
                https://etherscan.io/tx/\(tx)
                """, createdAt: 1_750_000_001_000
        )
        let batchDigest = AlertSummaryDigest.parse(batchItem)
        XCTAssertEqual(batchDigest.actionKind, .batchGas)
        XCTAssertEqual(batchDigest.actionKind.label, "批量分发")
        XCTAssertEqual(batchDigest.groups, ["Beta"])
        XCTAssertTrue(batchDigest.reasonNote.contains("19 个"))

        let assistedItem = AlertHistoryItem(
            id: "wm-assisted-1", level: .warning, title: "WalletMonitor · 协助其他预留地址铸造 NFT",
            message: """
                bsc · nft-mint-assisted · 未最终确认
                Beta
                付款钱包 \(wallet)
                NFT #8835
                受监控钱包为其他预留地址执行铸造；预留发起者不一定是最终持有人
                https://bscscan.com/tx/\(tx)
                """, createdAt: 1_750_000_001_000
        )
        let assistedDigest = AlertSummaryDigest.parse(assistedItem)
        XCTAssertEqual(assistedDigest.actionKind, .mintAssisted)
        XCTAssertFalse(assistedDigest.isNftMint)

        let estimatedItem = AlertHistoryItem(
            id: "wm-estimate-1", level: .info, title: "WalletMonitor · swap",
            message: """
                ethereum · swap · 未最终确认
                Beta
                花费 100 USDT
                估计流入 0.068 ETH
                https://etherscan.io/tx/\(tx)
                """, createdAt: 1_750_000_001_000
        )
        let estimatedDigest = AlertSummaryDigest.parse(estimatedItem)
        XCTAssertEqual(estimatedDigest.inLeg?.isEstimated, true)
        XCTAssertEqual(estimatedDigest.groups, ["Beta"])

        let freeClusterItem = AlertHistoryItem(
            id: "wm-free-1",
            level: .warning,
            title: "WalletMonitor · 多组钱包撞车新合约",
            message: """
                ethereum · free-contract-cluster · 未最终确认
                Alpha / Gamma
                付款钱包 \(wallet)
                交互合约 \(vault) · 0xfdb4489d
                30 分钟内多个监控组交互同一免费新合约；疑似打新/抢白/免费 Mint
                https://etherscan.io/tx/\(tx)
                """,
            createdAt: 1_750_000_002_000
        )
        let freeDigest = AlertSummaryDigest.parse(freeClusterItem)
        XCTAssertEqual(freeDigest.actionKind, .paidCluster)
        XCTAssertEqual(freeDigest.groups, ["Alpha", "Gamma"])
        XCTAssertTrue(freeDigest.protocolLabel.isEmpty)
        XCTAssertTrue(freeDigest.reasonNote.contains("免费新合约"))
    }
}
