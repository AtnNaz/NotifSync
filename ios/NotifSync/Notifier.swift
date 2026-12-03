import Foundation
import UserNotifications

/// Android'den gelen bildirimi iPhone'da yerel bildirim olarak gösterir.
final class Notifier: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Notifier()
    private let center = UNUserNotificationCenter.current()

    private enum Category {
        static let mirror = "mirror"
        static let reply = "mirror.reply"
        static let missed = "missedcall"
    }

    private enum Action {
        static let reply = "reply"
        static let callBack = "callback"
    }

    /// Kullanıcı bildirimi kaydırıp kapatınca (src, key).
    var onDismiss: ((String, String) -> Void)?
    /// Bildirimden cevap yazıldı (src, key, metin) → gönderildi mi.
    var onReply: ((String, String, String) -> Bool)?
    /// Cevapsız aramada "Geri ara" (src, key, numara) → gönderildi mi.
    var onCallBack: ((String, String, String) -> Bool)?

    private var strings: Strings { L10n.of(UserDefaults.standard.string(forKey: "language") ?? L10n.systemDefault) }

    /// Uygulama her açıldığında ve dil değişince: delegate ve kategoriler. İzin istemez.
    func configure() {
        center.delegate = self
        let s = strings
        let reply = UNTextInputNotificationAction(identifier: Action.reply, title: s.reply, options: [],
                                                  textInputButtonTitle: s.send, textInputPlaceholder: s.replyPlaceholder)
        let callBack = UNNotificationAction(identifier: Action.callBack, title: s.callBack, options: [])
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Category.mirror, actions: [], intentIdentifiers: [],
                                   options: [.customDismissAction]),
            UNNotificationCategory(identifier: Category.reply, actions: [reply], intentIdentifiers: [],
                                   options: [.customDismissAction]),
            UNNotificationCategory(identifier: Category.missed, actions: [callBack], intentIdentifiers: [],
                                   options: []),
        ])
    }

    func requestPermission(_ done: @escaping (Bool) -> Void = { _ in }) {
        center.requestAuthorization(options: [.alert, .sound, .badge]) { ok, _ in
            DispatchQueue.main.async { done(ok) }
        }
    }

    func isAuthorized(_ done: @escaping (Bool) -> Void) {
        center.getNotificationSettings { settings in
            let ok = settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional
            DispatchQueue.main.async { done(ok) }
        }
    }

    static func identifier(src: String, key: String) -> String { "\(src)|\(key)" }

    func show(_ msg: Msg) {
        guard let src = msg.src, let key = msg.key else { return }
        let content = UNMutableNotificationContent()
        content.title = msg.title ?? msg.appName ?? ""
        content.subtitle = [msg.srcName, msg.appName].compactMap { $0 }.joined(separator: " · ")
        content.body = msg.text ?? ""
        content.sound = .default
        content.threadIdentifier = "\(src)|\(msg.pkg ?? "")"
        content.categoryIdentifier = msg.action == replyable ? Category.reply : Category.mirror
        content.userInfo = ["src": src, "key": key]
        if let icon = IconStore.attachment(msg.pkg) { content.attachments = [icon] }
        // Aynı kimlik eskisinin yerine geçer (güncelleme).
        center.add(UNNotificationRequest(identifier: Self.identifier(src: src, key: key), content: content, trigger: nil))
    }

    func showMissed(_ msg: Msg) {
        guard let src = msg.src, let key = msg.key else { return }
        let s = strings
        let content = UNMutableNotificationContent()
        content.title = msg.title ?? msg.text ?? s.unknownCaller
        content.subtitle = [msg.srcName, s.missedCall].compactMap { $0 }.joined(separator: " · ")
        content.body = msg.title != nil ? (msg.text ?? "") : ""
        content.sound = .default
        content.threadIdentifier = "\(src)|missedcall"
        var info: [String: String] = ["src": src, "key": key]
        if let number = msg.text, !number.isEmpty {
            info["number"] = number
            content.categoryIdentifier = Category.missed // "Geri ara" sadece numara varsa
        }
        content.userInfo = info
        center.add(UNNotificationRequest(identifier: Self.identifier(src: src, key: key), content: content, trigger: nil))
    }

    // MARK: Geride kaldı

    private static let leftBehindDelay: TimeInterval = 90
    private static func leftBehindId(_ peerId: String) -> String { "left|\(peerId)" }

    /// Bağlantı koptu: cihaz 90 sn içinde geri gelmezse uyar. Zamanlı bildirim, uygulama uyusa da çıkar.
    func scheduleLeftBehind(peerId: String, name: String?) {
        guard UserDefaults.standard.object(forKey: "leftBehind") as? Bool ?? true else { return }
        let s = strings
        let content = UNMutableNotificationContent()
        content.title = String(format: s.leftBehindTitle, name ?? s.androidDevice)
        content.body = s.leftBehindBody
        content.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: Self.leftBehindDelay, repeats: false)
        center.add(UNNotificationRequest(identifier: Self.leftBehindId(peerId), content: content, trigger: trigger))
    }

    /// Cihaz geri bağlandı: bekleyen uyarıyı iptal et.
    func cancelLeftBehind(peerId: String) {
        center.removePendingNotificationRequests(withIdentifiers: [Self.leftBehindId(peerId)])
    }

    func cancelAllLeftBehind() {
        center.getPendingNotificationRequests { requests in
            let ids = requests.map(\.identifier).filter { $0.hasPrefix("left|") }
            self.center.removePendingNotificationRequests(withIdentifiers: ids)
        }
    }

    /// Yeni bir Android cihaz onay bekliyor (uygulama arka plandayken haber ver).
    func showApproval(name: String) {
        let s = strings
        let content = UNMutableNotificationContent()
        content.title = String(format: s.newDeviceTitle, name)
        content.body = s.newDeviceNotif
        content.sound = .default
        center.add(UNNotificationRequest(identifier: "approval|\(name)", content: content, trigger: nil))
    }

    /// Bağlanan cihaz doğrulanamadı ya da yanıt vermedi.
    func showAuthProblem(title: String, body: String, id: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        center.add(UNNotificationRequest(identifier: "auth|\(id)", content: content, trigger: nil))
    }

    /// Telefondan gelen Wi‑Fi bilgisi: şifre bildirimde gösterilmez, uygulamada kopyalanır.
    func showWifi(_ msg: Msg) {
        let s = strings
        let content = UNMutableNotificationContent()
        let from = msg.srcName ?? "?"
        switch msg.state {
        case "ok": content.title = String(format: s.wifiReceived, msg.title ?? ""); content.body = s.wifiOpenApp
        case "noroot": content.title = String(format: s.wifiNoRoot, from)
        default: content.title = String(format: s.wifiNotConnected, from)
        }
        center.add(UNNotificationRequest(identifier: "wifi", content: content, trigger: nil))
    }

    /// Telefonda çalan alarm / sayaç: sesli bildirim; telefonda susunca kaldırılır.
    func handleAlarm(_ msg: Msg) {
        guard let src = msg.src, let key = msg.key else { return }
        let id = "alarm|\(src)|\(key)"
        if msg.state == "stop" {
            center.removeDeliveredNotifications(withIdentifiers: [id])
            return
        }
        let content = UNMutableNotificationContent()
        content.title = [msg.srcName, msg.title ?? msg.appName].compactMap { $0 }.joined(separator: ": ")
        content.body = msg.text ?? ""
        content.sound = .default
        if let icon = IconStore.attachment(msg.pkg) { content.attachments = [icon] }
        center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
    }

    /// iPhone'dan istenen SMS'in telefondan gönderilip gönderilmediği.
    func showSmsResult(ok: Bool, to: String) {
        let s = strings
        let content = UNMutableNotificationContent()
        content.title = String(format: ok ? s.smsSent : s.smsFailed, to)
        content.sound = ok ? nil : .default
        center.add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
    }

    /// Başka cihazdan "pil azaldı" / "şarj doldu".
    func showBattery(_ msg: Msg) {
        guard let src = msg.src else { return }
        let s = strings
        let name = msg.srcName ?? "?"
        let content = UNMutableNotificationContent()
        switch msg.action {
        case BatteryState.alertLow: content.title = String(format: s.batteryLow, name, msg.level ?? 0)
        case BatteryState.alertFull: content.title = String(format: s.batteryFull, name)
        default: return
        }
        content.sound = .default
        center.add(UNNotificationRequest(identifier: "battery|\(src)", content: content, trigger: nil))
    }

    /// Cevap ya da geri arama telefona ulaştırılamadıysa haber ver.
    private func showFailure() {
        let content = UNMutableNotificationContent()
        content.title = "NotifSync"
        content.body = strings.sendFailed
        center.add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
    }

    func remove(src: String, key: String) {
        let id = Self.identifier(src: src, key: key)
        center.removeDeliveredNotifications(withIdentifiers: [id])
        center.removePendingNotificationRequests(withIdentifiers: [id])
    }

    // Uygulama açıkken de banner göster.
    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        let info = response.notification.request.content.userInfo
        guard let src = info["src"] as? String, let key = info["key"] as? String else {
            completionHandler()
            return
        }
        DispatchQueue.main.async {
            switch response.actionIdentifier {
            case UNNotificationDismissActionIdentifier:
                self.onDismiss?(src, key)
            case Action.reply:
                let text = (response as? UNTextInputNotificationResponse)?.userText
                    .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if !text.isEmpty, self.onReply?(src, key, text) != true { self.showFailure() }
            case Action.callBack:
                if let number = info["number"] as? String, self.onCallBack?(src, key, number) != true {
                    self.showFailure()
                }
            default:
                break
            }
            // Bluetooth yazmasının bitmesi için arka planda biraz zaman bırak.
            DispatchQueue.main.asyncAfter(deadline: .now() + 2) { completionHandler() }
        }
    }
}
