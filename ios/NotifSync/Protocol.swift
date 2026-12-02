import Foundation
import CoreBluetooth

/// GATT kimlikleri. docs/protocol.md ve Android tarafıyla aynı olmalı.
enum GattIDs {
    static let service = CBUUID(string: "7a1e0001-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    static let tx = CBUUID(string: "7a1e0002-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    static let rx = CBUUID(string: "7a1e0003-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    static let info = CBUUID(string: "7a1e0004-5c3b-4f8e-9d2a-6b1c0e4f9a10")
}

enum MsgType {
    static let hello = "hello"
    static let notif = "notif"
    static let remove = "remove"
    static let dismiss = "dismiss"
    static let ack = "ack"
}

/// Kablodaki mesaj. Boş alanlar JSON'a yazılmaz.
struct Msg: Codable, Equatable {
    var v: Int = 1
    var type: String
    var id: String?
    var src: String?
    var srcName: String?
    var key: String?
    var pkg: String?
    var appName: String?
    var title: String?
    var text: String?
    var ts: Int64?
    var name: String?
    var platform: String?

    static func parse(_ data: Data) -> Msg? {
        guard let m = try? JSONDecoder().decode(Msg.self, from: data), m.v == 1 else { return nil }
        return m
    }

    func encoded() -> Data {
        (try? JSONEncoder().encode(self)) ?? Data()
    }

    static func newId() -> String {
        String(UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased().prefix(16))
    }
}

/// Android'in INFO karakteristiğindeki içerik.
struct PeerInfo: Codable {
    var id: String
    var name: String
    var platform: String
}
