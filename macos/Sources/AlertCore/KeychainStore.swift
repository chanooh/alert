import CryptoKit
import Foundation

public enum AppStoragePaths {
    public static var appSupportDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent(".alert-mac")
        let dir = base.appendingPathComponent("AlertMac", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    public static var configFileUrl: URL {
        appSupportDirectory.appendingPathComponent("config.json")
    }

    public static var historyFileUrl: URL {
        appSupportDirectory.appendingPathComponent("history.json")
    }

    public static var txEnrichmentFileUrl: URL {
        appSupportDirectory.appendingPathComponent("tx-enrichment.sqlite3")
    }

    public static var secretsFileUrl: URL {
        appSupportDirectory.appendingPathComponent("secrets.enc.json")
    }

    public static var secretsKeyUrl: URL {
        appSupportDirectory.appendingPathComponent(".secrets.key")
    }
}

public final class ConfigRepository {
    private let fileUrl: URL

    public init(fileUrl: URL = AppStoragePaths.configFileUrl) {
        self.fileUrl = fileUrl
    }

    public func load() -> AppConfig {
        guard let data = try? Data(contentsOf: fileUrl),
              let config = try? JSONDecoder().decode(AppConfig.self, from: data)
        else {
            return AppConfig()
        }
        return config
    }

    public func save(_ config: AppConfig) {
        let dir = fileUrl.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        guard let data = try? JSONEncoder().encode(config) else { return }
        let tmp = fileUrl.appendingPathExtension("tmp")
        try? data.write(to: tmp, options: .atomic)
        try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: tmp.path)
        _ = try? FileManager.default.replaceItemAt(fileUrl, withItemAt: tmp)
    }
}

public enum KeychainSecretKey: String {
    case mqttPassword = "mqtt_password"
    case deviceHmacSecret = "device_hmac_secret"
}

/// Simple local 0600 file-backed store (zero macOS Keychain interaction).
public final class KeychainStore {
    private struct Envelope: Codable {
        let version: Int
        let iv: String
        let tag: String
        let data: String
    }

    private let fileUrl: URL
    private let keyUrl: URL
    private let aad = Data("alert-mac-secrets-v1".utf8)
    private var cache: [String: String] = [:]

    public init(
        fileUrl: URL = AppStoragePaths.secretsFileUrl,
        keyUrl: URL = AppStoragePaths.secretsKeyUrl
    ) {
        self.fileUrl = fileUrl
        self.keyUrl = keyUrl
        self.cache = loadEncrypted()
    }

    public func get(_ key: KeychainSecretKey) -> String {
        cache[key.rawValue] ?? ""
    }

    public func set(_ key: KeychainSecretKey, value: String) {
        if value.isEmpty {
            cache.removeValue(forKey: key.rawValue)
        } else {
            cache[key.rawValue] = value
        }
        saveEncrypted(cache)
    }

    private func loadOrCreateKey() -> SymmetricKey {
        if let raw = try? Data(contentsOf: keyUrl), raw.count == 32 {
            return SymmetricKey(data: raw)
        }
        let dir = keyUrl.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let key = SymmetricKey(size: .bits256)
        let data = key.withUnsafeBytes { Data($0) }
        try? data.write(to: keyUrl, options: .atomic)
        try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: keyUrl.path)
        return key
    }

    private func loadEncrypted() -> [String: String] {
        guard let keyRaw = try? Data(contentsOf: keyUrl), keyRaw.count == 32,
              let raw = try? Data(contentsOf: fileUrl),
              let envelope = try? JSONDecoder().decode(Envelope.self, from: raw),
              envelope.version == 1,
              let iv = Data(base64Encoded: envelope.iv),
              let tag = Data(base64Encoded: envelope.tag),
              let ciphertext = Data(base64Encoded: envelope.data),
              let nonce = try? AES.GCM.Nonce(data: iv),
              let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag),
              let plaintext = try? AES.GCM.open(box, using: SymmetricKey(data: keyRaw), authenticating: aad),
              let decoded = try? JSONDecoder().decode([String: String].self, from: plaintext)
        else {
            return [:]
        }
        return decoded
    }

    private func saveEncrypted(_ dict: [String: String]) {
        let key = loadOrCreateKey()
        guard let plaintext = try? JSONEncoder().encode(dict),
              let sealed = try? AES.GCM.seal(plaintext, using: key, authenticating: aad)
        else { return }
        let envelope = Envelope(
            version: 1,
            iv: Data(sealed.nonce).base64EncodedString(),
            tag: sealed.tag.base64EncodedString(),
            data: sealed.ciphertext.base64EncodedString()
        )
        guard let encoded = try? JSONEncoder().encode(envelope) else { return }
        let tmp = fileUrl.appendingPathExtension("tmp")
        try? encoded.write(to: tmp, options: .atomic)
        try? FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: tmp.path)
        _ = try? FileManager.default.replaceItemAt(fileUrl, withItemAt: tmp)
    }
}
