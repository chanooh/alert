import CryptoKit
import Foundation

public enum AlertVerifier {
    public static let maxDeliveryAgeMs: Int64 = 24 * 60 * 60 * 1000
    public static let maxFutureSkewMs: Int64 = 5 * 60 * 1000

    public static func sign(
        id: String,
        deviceId: String,
        level: AlertLevel,
        title: String,
        message: String,
        createdAt: Int64,
        secret: String
    ) -> SignedAlertEvent {
        let unsigned = SignedAlertEvent(
            id: id,
            deviceId: deviceId,
            level: level,
            title: title,
            message: message,
            createdAt: createdAt,
            signature: ""
        )
        let key = SymmetricKey(data: Data(secret.utf8))
        let mac = HMAC<SHA256>.authenticationCode(for: Data(unsigned.canonicalString.utf8), using: key)
        let hex = mac.map { String(format: "%02x", $0) }.joined()
        return SignedAlertEvent(
            id: id,
            deviceId: deviceId,
            level: level,
            title: title,
            message: message,
            createdAt: createdAt,
            signature: hex
        )
    }

    public static func verify(
        _ event: SignedAlertEvent,
        expectedDeviceId: String,
        secret: String,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> Bool {
        let trimmedDevice = expectedDeviceId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSecret = secret.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedDevice.isEmpty, !trimmedSecret.isEmpty else { return false }
        guard !event.id.isEmpty, event.deviceId == trimmedDevice else { return false }
        guard !event.title.isEmpty, !event.message.isEmpty else { return false }

        let age = nowMillis - event.createdAt
        guard age <= maxDeliveryAgeMs, age >= -maxFutureSkewMs else { return false }

        let providedHex = event.signature.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard providedHex.count == 64, let providedBytes = hexToData(providedHex) else {
            return false
        }

        let key = SymmetricKey(data: Data(trimmedSecret.utf8))
        return HMAC<SHA256>.isValidAuthenticationCode(
            providedBytes,
            authenticating: Data(event.canonicalString.utf8),
            using: key
        )
    }

    public static func decodeAndVerify(
        payload: Data,
        expectedDeviceId: String,
        secret: String,
        nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> SignedAlertEvent? {
        guard payload.count > 0, payload.count <= 64 * 1024 else { return nil }
        guard var event = try? JSONDecoder().decode(SignedAlertEvent.self, from: payload),
              verify(event, expectedDeviceId: expectedDeviceId, secret: secret, nowMillis: nowMillis) else {
            return nil
        }
        if let blob = event.walletEvent, blob.utf8.count <= 10923,
           let mac = event.walletEventSignature, mac.utf8.count == 64, let bytes = hexToData(mac) {
            let base = event.signature.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let message = Data("wm-event-v1\n\(base)\n\(blob)".utf8)
            let key = SymmetricKey(data: Data(secret.trimmingCharacters(in: .whitespacesAndNewlines).utf8))
            if HMAC<SHA256>.isValidAuthenticationCode(bytes, authenticating: message, using: key) {
                let base64 = blob.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
                let padded = base64 + String(repeating: "=", count: (4 - base64.count % 4) % 4)
                if let raw = Data(base64Encoded: padded), raw.count <= 8192,
                   let details = try? JSONDecoder().decode(WalletEvent.self, from: raw), details.version == 1 {
                    event.verifiedWalletEvent = details
                }
            }
        }
        return event
    }

    private static func hexToData(_ hex: String) -> Data? {
        guard hex.count % 2 == 0 else { return nil }
        var data = Data(capacity: hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            guard let byte = UInt8(hex[index..<next], radix: 16) else { return nil }
            data.append(byte)
            index = next
        }
        return data
    }
}
