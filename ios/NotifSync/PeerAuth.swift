import Foundation
import CryptoKit
import Security

/// Android cihazın gerçekten eşleştirilmiş cihaz olduğunu doğrular (docs/protocol.md, "Doğrulama").
/// iPhone her bağlantıda rastgele bir sayı gönderir; Android bunu ortak anahtarla imzalar.
/// Anahtar ilk eşleşmede kullanıcı onayıyla üretilir ve Keychain'de (sadece bu cihazda) tutulur.
enum PeerAuth {
    static let ok = "ok"
    static let noKey = "nokey"
    private static let label = "notifsync-auth-v1"
    private static let service = "notifsync.peerkey"

    static func newNonce() -> String { randomHex(16) }
    static func newKey() -> String { randomHex(32) }

    /// HMAC-SHA256(anahtar, "notifsync-auth-v1|nonce|serverId|centralId"), hex.
    static func proof(key: String, nonce: String, serverId: String, centralId: String) -> String? {
        guard let k = unhex(key) else { return nil }
        let mac = HMAC<SHA256>.authenticationCode(for: Data("\(label)|\(nonce)|\(serverId)|\(centralId)".utf8),
                                                  using: SymmetricKey(data: k))
        return Data(mac).map { String(format: "%02x", $0) }.joined()
    }

    static func verify(key: String, nonce: String, serverId: String, centralId: String, proof given: String?) -> Bool {
        guard let given, let expected = proof(key: key, nonce: nonce, serverId: serverId, centralId: centralId),
              let a = unhex(expected), let b = unhex(given.lowercased()), a.count == b.count else { return false }
        // Sabit süreli karşılaştırma.
        return zip(a, b).reduce(0) { $0 | ($1.0 ^ $1.1) } == 0
    }

    // MARK: - Keychain

    /// Hesap adı bu iPhone'un kimliğini de içerir: uygulama silinip kurulursa eski anahtar kullanılmaz.
    private static func account(_ peerId: String, _ deviceId: String) -> String { "\(deviceId)|\(peerId)" }

    static func key(peerId: String, deviceId: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account(peerId, deviceId),
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var out: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func save(_ key: String, peerId: String, deviceId: String) {
        delete(peerId: peerId, deviceId: deviceId)
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account(peerId, deviceId),
            kSecValueData as String: Data(key.utf8),
            // Telefon kilitliyken de (ilk açılıştan sonra) arka planda bağlanabilmek için.
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        SecItemAdd(item as CFDictionary, nil)
    }

    static func delete(peerId: String, deviceId: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account(peerId, deviceId),
        ]
        SecItemDelete(query as CFDictionary)
    }

    // MARK: - Yardımcılar

    private static func randomHex(_ count: Int) -> String {
        var bytes = [UInt8](repeating: 0, count: count)
        _ = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    static func unhex(_ s: String) -> Data? {
        guard s.count % 2 == 0 else { return nil }
        var data = Data(capacity: s.count / 2)
        var i = s.startIndex
        while i < s.endIndex {
            let j = s.index(i, offsetBy: 2)
            guard let b = UInt8(s[i..<j], radix: 16) else { return nil }
            data.append(b)
            i = j
        }
        return data
    }
}
