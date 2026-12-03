import Foundation

/// Bu iPhone'un diğer cihazlarda görünen adı (iOS 16+ gerçek cihaz adını vermez).
enum UIDeviceName {
    static var current: String {
        let n = UserDefaults.standard.string(forKey: "deviceName")?.trimmingCharacters(in: .whitespaces) ?? ""
        return n.isEmpty ? "iPhone" : n
    }
}

struct HistoryItem: Codable, Identifiable {
    var id: String
    var srcName: String
    var appName: String
    var title: String
    var text: String
    var date: Date
    var pkg: String?
    var missed: Bool?
}

/// Son 200 bildirimin geçmişi; Application Support altında JSON olarak saklanır.
final class History: ObservableObject {
    static let shared = History()
    private static let limit = 200

    @Published private(set) var items: [HistoryItem] = []

    private let url: URL = {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("history.json")
    }()

    init() {
        if let data = try? Data(contentsOf: url),
           let saved = try? JSONDecoder().decode([HistoryItem].self, from: data) {
            items = saved
        }
    }

    func add(_ msg: Msg) {
        let item = HistoryItem(
            id: Notifier.identifier(src: msg.src ?? "", key: msg.key ?? ""),
            srcName: msg.srcName ?? "?",
            appName: msg.appName ?? msg.pkg ?? "",
            title: msg.title ?? "",
            text: msg.text ?? "",
            date: msg.ts.map { Date(timeIntervalSince1970: TimeInterval($0) / 1000) } ?? Date(),
            pkg: msg.pkg
        )
        insert(item)
    }

    func addMissed(_ msg: Msg) {
        let s = L10n.of(UserDefaults.standard.string(forKey: "language") ?? L10n.systemDefault)
        insert(HistoryItem(
            id: Notifier.identifier(src: msg.src ?? "", key: msg.key ?? ""),
            srcName: msg.srcName ?? "?",
            appName: s.missedCall,
            title: msg.title ?? msg.text ?? s.unknownCaller,
            text: msg.title != nil ? (msg.text ?? "") : "",
            date: msg.ts.map { Date(timeIntervalSince1970: TimeInterval($0) / 1000) } ?? Date(),
            missed: true
        ))
    }

    private func insert(_ item: HistoryItem) {
        items.removeAll { $0.id == item.id }
        items.insert(item, at: 0)
        if items.count > Self.limit { items.removeLast(items.count - Self.limit) }
        save()
    }

    func clear() {
        items.removeAll()
        save()
    }

    private func save() {
        if let data = try? JSONEncoder().encode(items) {
            try? data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
    }
}
