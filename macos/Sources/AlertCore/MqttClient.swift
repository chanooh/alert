import CryptoKit
import Foundation
import Network

/// Read-only native MQTT 3.1.1 subscriber built directly on Apple Network.framework.
/// Supports mqtt:// and mqtts://, verifies signed alerts locally, and NEVER publishes
/// or ACKs anything to the Alert server.
public final class NativeMqttReceiver: @unchecked Sendable {
    public struct ConnectionConfig: Equatable, Sendable {
        public let brokerUrl: String
        public let username: String
        public let password: String
        public let deviceId: String
        public let hmacSecret: String

        public init(
            brokerUrl: String,
            username: String,
            password: String,
            deviceId: String,
            hmacSecret: String
        ) {
            self.brokerUrl = brokerUrl
            self.username = username
            self.password = password
            self.deviceId = deviceId
            self.hmacSecret = hmacSecret
        }
    }

    private let queue = DispatchQueue(label: "dev.chanooh.alert.mac.mqtt")
    private let onAlert: @Sendable (SignedAlertEvent) -> Void
    private let onStatus: @Sendable (MqttRuntimeStatus) -> Void

    private var activeConfig: ConnectionConfig?
    private var generation: UInt64 = 0
    private var connection: NWConnection?
    private var receiveBuffer = Data()
    private var status = MqttRuntimeStatus()
    private var pingTimer: DispatchSourceTimer?
    private var pingDeadlineWork: DispatchWorkItem?
    private var reconnectWork: DispatchWorkItem?
    private var backoffSeconds: TimeInterval = 3
    private var nextPacketId: UInt16 = 1

    public init(
        onAlert: @escaping @Sendable (SignedAlertEvent) -> Void,
        onStatus: @escaping @Sendable (MqttRuntimeStatus) -> Void
    ) {
        self.onAlert = onAlert
        self.onStatus = onStatus
    }

    public func applyConfig(_ config: ConnectionConfig?) {
        queue.async { [weak self] in
            guard let self else { return }
            self.generation &+= 1
            self.teardownConnection()
            self.activeConfig = config
            self.backoffSeconds = 3

            guard let config,
                  !config.brokerUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  !config.deviceId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  !config.hmacSecret.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            else {
                self.updateStatus(phase: .unconfigured, error: "")
                return
            }

            self.startConnect(config: config, gen: self.generation)
        }
    }

    public func reconnectNow() {
        queue.async { [weak self] in
            guard let self, let config = self.activeConfig else { return }
            self.generation &+= 1
            self.teardownConnection()
            self.backoffSeconds = 3
            self.startConnect(config: config, gen: self.generation)
        }
    }

    public func stop() {
        queue.async { [weak self] in
            guard let self else { return }
            self.generation &+= 1
            self.teardownConnection()
            self.activeConfig = nil
        }
    }

    private func startConnect(config: ConnectionConfig, gen: UInt64) {
        guard gen == generation else { return }
        guard let parsed = URL(string: config.brokerUrl.trimmingCharacters(in: .whitespacesAndNewlines)),
              let scheme = parsed.scheme?.lowercased(),
              (scheme == "mqtt" || scheme == "mqtts"),
              let host = parsed.host,
              !host.isEmpty
        else {
            updateStatus(phase: .error, error: "MQTT 地址需以 mqtt:// 或 mqtts:// 开头")
            return
        }

        let isTls = scheme == "mqtts"
        let portNumber = parsed.port ?? (isTls ? 8883 : 1883)
        guard let nwPort = NWEndpoint.Port(rawValue: UInt16(clamping: portNumber)) else {
            updateStatus(phase: .error, error: "无效端口")
            return
        }

        updateStatus(phase: status.phase == .reconnecting ? .reconnecting : .connecting, error: "")
        receiveBuffer.removeAll(keepingCapacity: true)

        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.connectionTimeout = 10
        let parameters: NWParameters = isTls
            ? NWParameters(tls: NWProtocolTLS.Options(), tcp: tcpOptions)
            : NWParameters(tls: nil, tcp: tcpOptions)

        let conn = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: parameters)
        self.connection = conn

        conn.stateUpdateHandler = { [weak self] state in
            guard let self, gen == self.generation else { return }
            switch state {
            case .ready:
                self.sendConnectPacket(conn: conn, config: config, gen: gen)
                self.receiveLoop(conn: conn, config: config, gen: gen)
            case .failed(let error):
                self.handleFailure(error.localizedDescription, config: config, gen: gen)
            case .waiting(let error):
                self.updateStatus(phase: .reconnecting, error: self.redact(error.localizedDescription, config: config))
            default:
                break
            }
        }

        conn.start(queue: queue)
    }

    private func sendConnectPacket(conn: NWConnection, config: ConnectionConfig, gen: UInt64) {
        let digest = SHA256.hash(data: Data(config.deviceId.utf8))
        let suffix = digest.prefix(3).map { String(format: "%02x", $0) }.joined()
        let clientId = "alert-mac-\(config.deviceId.prefix(14))-\(suffix)"
        let packet = MqttPacketCodec.encodeConnect(
            clientId: clientId,
            username: config.username.isEmpty ? nil : config.username,
            password: config.password.isEmpty ? nil : config.password,
            keepAliveSeconds: 60,
            cleanSession: true
        )
        sendData(packet, on: conn, config: config, gen: gen)
    }

    private func receiveLoop(conn: NWConnection, config: ConnectionConfig, gen: UInt64) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] content, _, isComplete, error in
            guard let self, gen == self.generation else { return }
            if let error {
                self.handleFailure(error.localizedDescription, config: config, gen: gen)
                return
            }
            if let data = content, !data.isEmpty {
                self.receiveBuffer.append(data)
                do {
                    let packets = try MqttPacketCodec.decodePackets(from: &self.receiveBuffer)
                    for packet in packets {
                        self.handlePacket(packet, conn: conn, config: config, gen: gen)
                    }
                } catch {
                    self.handleFailure("MQTT 协议解析错误", config: config, gen: gen)
                    return
                }
            }
            if isComplete {
                self.handleFailure("连接被对端关闭", config: config, gen: gen)
                return
            }
            self.receiveLoop(conn: conn, config: config, gen: gen)
        }
    }

    private func handlePacket(
        _ packet: MqttInboundPacket,
        conn: NWConnection,
        config: ConnectionConfig,
        gen: UInt64
    ) {
        switch packet {
        case .connAck(_, let returnCode):
            guard returnCode == 0 else {
                handleFailure("Broker 拒绝连接 (code \(returnCode))", config: config, gen: gen)
                return
            }
            let pid = allocatePacketId()
            let topic = "alert/\(config.deviceId)/events"
            let sub = MqttPacketCodec.encodeSubscribe(packetId: pid, topic: topic, qos: 1)
            sendData(sub, on: conn, config: config, gen: gen)

        case .subAck(_, let codes):
            if codes.contains(0x80) {
                handleFailure("主题订阅被拒绝", config: config, gen: gen)
                return
            }
            backoffSeconds = 3
            status.lastConnectedAt = Int64(Date().timeIntervalSince1970 * 1000)
            updateStatus(phase: .subscribed, error: "")
            startPingTimer(conn: conn, config: config, gen: gen)

        case .publish(let topic, let payload, let qos, let packetId):
            if qos == 1, let pid = packetId {
                // MQTT transport-level PUBACK only; never ACKs Alert server HTTP/MQTT ack topic.
                sendData(MqttPacketCodec.encodePubAck(packetId: pid), on: conn, config: config, gen: gen)
            }
            let expectedTopic = "alert/\(config.deviceId)/events"
            guard topic == expectedTopic else { return }
            if let verified = AlertVerifier.decodeAndVerify(
                payload: payload,
                expectedDeviceId: config.deviceId,
                secret: config.hmacSecret
            ) {
                status.lastEventAt = Int64(Date().timeIntervalSince1970 * 1000)
                onStatus(status)
                onAlert(verified)
            } else {
                status.rejectedCount += 1
                onStatus(status)
            }

        case .pingResp:
            pingDeadlineWork?.cancel()
            pingDeadlineWork = nil

        case .other:
            break
        }
    }

    private func startPingTimer(conn: NWConnection, config: ConnectionConfig, gen: UInt64) {
        pingTimer?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 45, repeating: 45)
        timer.setEventHandler { [weak self] in
            guard let self, gen == self.generation else { return }
            self.sendData(MqttPacketCodec.encodePingReq(), on: conn, config: config, gen: gen)
            self.pingDeadlineWork?.cancel()
            let deadline = DispatchWorkItem { [weak self] in
                guard let self, gen == self.generation else { return }
                self.handleFailure("心跳超时", config: config, gen: gen)
            }
            self.pingDeadlineWork = deadline
            self.queue.asyncAfter(deadline: .now() + 15, execute: deadline)
        }
        timer.resume()
        pingTimer = timer
    }

    private func sendData(_ data: Data, on conn: NWConnection, config: ConnectionConfig, gen: UInt64) {
        conn.send(content: data, completion: .contentProcessed { [weak self] error in
            guard let self, gen == self.generation, let error else { return }
            self.handleFailure(error.localizedDescription, config: config, gen: gen)
        })
    }

    private func handleFailure(_ reason: String, config: ConnectionConfig, gen: UInt64) {
        guard gen == generation else { return }
        teardownConnection()
        updateStatus(phase: .reconnecting, error: redact(reason, config: config))

        let delay = backoffSeconds
        backoffSeconds = min(60, backoffSeconds * 2)

        let work = DispatchWorkItem { [weak self] in
            guard let self, gen == self.generation else { return }
            self.startConnect(config: config, gen: gen)
        }
        reconnectWork = work
        queue.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func teardownConnection() {
        pingTimer?.cancel()
        pingTimer = nil
        pingDeadlineWork?.cancel()
        pingDeadlineWork = nil
        reconnectWork?.cancel()
        reconnectWork = nil
        if let conn = connection {
            connection = nil
            conn.stateUpdateHandler = nil
            conn.cancel()
        }
        receiveBuffer.removeAll(keepingCapacity: false)
    }

    private func allocatePacketId() -> UInt16 {
        let id = nextPacketId
        nextPacketId = nextPacketId == UInt16.max ? 1 : nextPacketId + 1
        return id
    }

    private func updateStatus(phase: MqttConnectionPhase, error: String) {
        status.phase = phase
        status.lastError = error
        onStatus(status)
    }

    private func redact(_ raw: String, config: ConnectionConfig) -> String {
        var text = raw.replacingOccurrences(of: "\n", with: " ")
        if !config.password.isEmpty { text = text.replacingOccurrences(of: config.password, with: "[redacted]") }
        if !config.hmacSecret.isEmpty { text = text.replacingOccurrences(of: config.hmacSecret, with: "[redacted]") }
        if !config.username.isEmpty { text = text.replacingOccurrences(of: config.username, with: "[redacted]") }
        return String(text.prefix(90))
    }
}
