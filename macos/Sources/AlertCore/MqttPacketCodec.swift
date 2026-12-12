import Foundation

public enum MqttInboundPacket: Equatable, Sendable {
    case connAck(sessionPresent: Bool, returnCode: UInt8)
    case subAck(packetId: UInt16, returnCodes: [UInt8])
    case publish(topic: String, payload: Data, qos: UInt8, packetId: UInt16?)
    case pingResp
    case other(type: UInt8)
}

public enum MqttCodecError: Error, Equatable, Sendable {
    case malformedRemainingLength
    case malformedPacket
}

public enum MqttPacketCodec {
    public static func encodeConnect(
        clientId: String,
        username: String? = nil,
        password: String? = nil,
        keepAliveSeconds: UInt16 = 60,
        cleanSession: Bool = true
    ) -> Data {
        var variable = Data()
        // Protocol Name "MQTT"
        variable.append(contentsOf: [0x00, 0x04, 0x4D, 0x51, 0x54, 0x54])
        // Protocol Level 4 (MQTT 3.1.1)
        variable.append(0x04)

        var flags: UInt8 = 0
        if cleanSession { flags |= 0x02 }
        let hasUser = !(username ?? "").isEmpty
        let hasPass = hasUser && !(password ?? "").isEmpty
        if hasUser { flags |= 0x80 }
        if hasPass { flags |= 0x40 }
        variable.append(flags)
        variable.appendUInt16(keepAliveSeconds)

        var payload = Data()
        payload.appendMqttString(clientId)
        if hasUser, let u = username {
            payload.appendMqttString(u)
            if hasPass, let p = password {
                payload.appendMqttString(p)
            }
        }

        return frame(header: 0x10, body: variable + payload)
    }

    public static func encodeSubscribe(packetId: UInt16, topic: String, qos: UInt8 = 1) -> Data {
        var body = Data()
        body.appendUInt16(packetId)
        body.appendMqttString(topic)
        body.append(qos & 0x03)
        return frame(header: 0x82, body: body)
    }

    public static func encodePubAck(packetId: UInt16) -> Data {
        var body = Data()
        body.appendUInt16(packetId)
        return frame(header: 0x40, body: body)
    }

    public static func encodePingReq() -> Data {
        Data([0xC0, 0x00])
    }

    public static func encodeDisconnect() -> Data {
        Data([0xE0, 0x00])
    }

    public static func encodeRemainingLength(_ length: Int) -> Data {
        var value = length
        var out = Data()
        repeat {
            var byte = UInt8(value % 128)
            value /= 128
            if value > 0 { byte |= 0x80 }
            out.append(byte)
        } while value > 0
        return out
    }

    private static func frame(header: UInt8, body: Data) -> Data {
        var out = Data([header])
        out.append(encodeRemainingLength(body.count))
        out.append(body)
        return out
    }

    /// Consumes complete packets from `buffer` and leaves any trailing incomplete bytes intact.
    public static func decodePackets(from buffer: inout Data) throws -> [MqttInboundPacket] {
        var packets: [MqttInboundPacket] = []

        while buffer.count >= 2 {
            let firstByte = buffer[buffer.startIndex]
            let packetType = firstByte >> 4
            let flags = firstByte & 0x0F

            // Decode variable-length Remaining Length starting at offset 1.
            var multiplier = 1
            var remainingLength = 0
            var lengthBytes = 0
            var finishedLength = false

            for i in 1..<min(buffer.count, 5) {
                let encoded = buffer[buffer.index(buffer.startIndex, offsetBy: i)]
                remainingLength += Int(encoded & 0x7F) * multiplier
                lengthBytes += 1
                if (encoded & 0x80) == 0 {
                    finishedLength = true
                    break
                }
                multiplier *= 128
                if multiplier > 128 * 128 * 128 {
                    throw MqttCodecError.malformedRemainingLength
                }
            }

            if !finishedLength {
                if buffer.count >= 5 {
                    throw MqttCodecError.malformedRemainingLength
                }
                break
            }

            let totalLength = 1 + lengthBytes + remainingLength
            guard buffer.count >= totalLength else {
                break
            }

            let bodyStart = buffer.index(buffer.startIndex, offsetBy: 1 + lengthBytes)
            let bodyEnd = buffer.index(bodyStart, offsetBy: remainingLength)
            let body = Data(buffer[bodyStart..<bodyEnd])
            buffer.removeFirst(totalLength)

            switch packetType {
            case 2: // CONNACK
                guard body.count == 2 else { throw MqttCodecError.malformedPacket }
                packets.append(.connAck(sessionPresent: (body[0] & 0x01) != 0, returnCode: body[1]))

            case 3: // PUBLISH
                let qos = (flags >> 1) & 0x03
                guard body.count >= 2 else { throw MqttCodecError.malformedPacket }
                let topicLen = Int(body[0]) << 8 | Int(body[1])
                var offset = 2
                guard body.count >= offset + topicLen else { throw MqttCodecError.malformedPacket }
                let topicData = body[offset..<(offset + topicLen)]
                guard let topic = String(data: topicData, encoding: .utf8) else {
                    throw MqttCodecError.malformedPacket
                }
                offset += topicLen

                var packetId: UInt16?
                if qos > 0 {
                    guard body.count >= offset + 2 else { throw MqttCodecError.malformedPacket }
                    packetId = UInt16(body[offset]) << 8 | UInt16(body[offset + 1])
                    offset += 2
                }
                let payload = Data(body[offset..<body.count])
                packets.append(.publish(topic: topic, payload: payload, qos: qos, packetId: packetId))

            case 9: // SUBACK
                guard body.count >= 3 else { throw MqttCodecError.malformedPacket }
                let packetId = UInt16(body[0]) << 8 | UInt16(body[1])
                let codes = Array(body[2..<body.count])
                packets.append(.subAck(packetId: packetId, returnCodes: codes))

            case 13: // PINGRESP
                packets.append(.pingResp)

            default:
                packets.append(.other(type: packetType))
            }
        }

        return packets
    }
}

private extension Data {
    mutating func appendUInt16(_ value: UInt16) {
        append(UInt8((value >> 8) & 0xFF))
        append(UInt8(value & 0xFF))
    }

    mutating func appendMqttString(_ string: String) {
        let utf8 = Data(string.utf8)
        appendUInt16(UInt16(clamping: utf8.count))
        append(utf8)
    }
}
