import Foundation
import UserNotifications

/// Android'den gelen bildirimi iPhone'da yerel bildirim olarak gösterir.
final class Notifier: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Notifier()
    private let center = UNUserNotificationCenter.current()
    private static let category = "mirror"

    /// Kullanıcı bildirimi kaydırıp kapatınca çağrılır (src, key).
    var onDismiss: ((String, String) -> Void)?

    /// Uygulama her açıldığında: delegate ve kategori. İzin istemez.
    func configure() {
        center.delegate = self
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Self.category, actions: [], intentIdentifiers: [],
                                   options: [.customDismissAction])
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
        content.categoryIdentifier = Self.category
        content.userInfo = ["src": src, "key": key]
        // Aynı kimlik eskisinin yerine geçer (güncelleme).
        let request = UNNotificationRequest(identifier: Self.identifier(src: src, key: key),
                                            content: content, trigger: nil)
        center.add(request)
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
        if response.actionIdentifier == UNNotificationDismissActionIdentifier,
           let src = info["src"] as? String, let key = info["key"] as? String {
            DispatchQueue.main.async { self.onDismiss?(src, key) }
        }
        completionHandler()
    }
}
