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
    static let call = "call"
    static let callAction = "callaction"
    static let icon = "icon"
    static let missed = "missed"
    static let reply = "reply"
    static let battery = "battery"
    static let ring = "ring"
    static let sms = "sms"
    static let smsResult = "smsresult"
    static let alarm = "alarm"
    static let wifiReq = "wifireq"
    static let wifi = "wifi"
    /// Doğrulama: iPhone → Android data = nonce; Android → iPhone data = kanıt, state = ok / nokey.
    static let auth = "auth"
    /// İlk eşleşmede ortak anahtar (iPhone → Android, şifreli RX): data = 64 hex.
    static let pair = "pair"
}

enum BatteryState {
    static let charging = "charging"
    static let full = "full"
    static let alertLow = "low"
    static let alertFull = "full"
}

/// notif mesajında action == replyable ise bildirime cevap yazılabilir.
let replyable = "reply"

enum CallState {
    static let ringing = "ringing"
    static let answered = "answered"
    static let ended = "ended"
}

enum CallCommand {
    static let answer = "answer"
    static let reject = "reject"
    static let dial = "dial"
    static let stopAlarm = "stopalarm"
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
    var state: String?
    var action: String?
    var data: String?
    var level: Int?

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
