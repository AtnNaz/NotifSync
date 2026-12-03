import Foundation
import UIKit
import UserNotifications

/// Android'den gelen uygulama simgeleri (paket adına göre PNG).
enum IconStore {
    private static let dir: URL = {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("icons", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()

    /// Paket adı başka cihazdan geliyor: dosya adı olarak güvenli mi.
    private static func safe(_ pkg: String) -> Bool {
        !pkg.isEmpty && pkg.count <= 200 && pkg.allSatisfy { $0.isLetter || $0.isNumber || $0 == "." || $0 == "_" }
    }

    static func url(_ pkg: String?) -> URL? {
        guard let pkg, safe(pkg) else { return nil }
        let u = dir.appendingPathComponent("\(pkg).png")
        return FileManager.default.fileExists(atPath: u.path) ? u : nil
    }

    static func save(_ msg: Msg) {
        guard let pkg = msg.pkg, safe(pkg), let b64 = msg.data,
              let data = Data(base64Encoded: b64), data.count <= 64 * 1024,
              UIImage(data: data) != nil else { return }
        try? data.write(to: dir.appendingPathComponent("\(pkg).png"), options: .atomic)
    }

    static func image(_ pkg: String?) -> UIImage? {
        url(pkg).flatMap { UIImage(contentsOfFile: $0.path) }
    }

    /// Bildirime eklenecek küçük resim. iOS dosyayı taşıdığı için geçici bir kopya verilir.
    static func attachment(_ pkg: String?) -> UNNotificationAttachment? {
        guard let src = url(pkg) else { return nil }
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).png")
        guard (try? FileManager.default.copyItem(at: src, to: tmp)) != nil else { return nil }
        return try? UNNotificationAttachment(identifier: "icon", url: tmp, options: nil)
    }
}
