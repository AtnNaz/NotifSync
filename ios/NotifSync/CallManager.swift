import Foundation
import CallKit
import os

/// Android telefona gelen GSM aramasını iPhone'da CallKit ile gerçek bir gelen arama gibi çaldırır.
/// "Kabul et" / "Reddet" Android'e iletilir; iPhone'daki arama ekranı hemen kapanır, konuşma telefonda
/// (hoparlörden) yapılır.
final class CallManager: NSObject, CXProviderDelegate {
    static let shared = CallManager()

    /// (kaynak cihaz, arama anahtarı, komut) → BLECentral bunu Android'e gönderir.
    var sendAction: ((String, String, String) -> Void)?

    private let log = Logger(subsystem: "notifsync", category: "call")
    private let provider: CXProvider

    private struct Active {
        let uuid: UUID
        let src: String
        let key: String
    }

    private var calls: [String: Active] = [:]   // "src|key" → arama

    override init() {
        let config = CXProviderConfiguration()
        config.supportsVideo = false
        config.maximumCallGroups = 1
        config.maximumCallsPerCallGroup = 1
        config.supportedHandleTypes = [.phoneNumber, .generic]
        config.includesCallsInRecents = false
        provider = CXProvider(configuration: config)
        super.init()
        provider.setDelegate(self, queue: nil) // ana kuyruk
    }

    private var enabled: Bool { UserDefaults.standard.object(forKey: "relayCalls") as? Bool ?? true }
    private var strings: Strings { L10n.of(UserDefaults.standard.string(forKey: "language") ?? L10n.systemDefault) }

    func handle(_ msg: Msg) {
        guard let src = msg.src, let key = msg.key else { return }
        let id = "\(src)|\(key)"
        switch msg.state {
        case CallState.ringing:
            guard enabled else { return }
            let update = makeUpdate(msg)
            if let active = calls[id] {
                provider.reportCall(with: active.uuid, updated: update) // isim/numara sonradan geldi
                return
            }
            let call = Active(uuid: UUID(), src: src, key: key)
            calls[id] = call
            provider.reportNewIncomingCall(with: call.uuid, update: update) { [weak self] error in
                if let error {
                    self?.log.error("arama gösterilemedi: \(error.localizedDescription)")
                    self?.calls[id] = nil
                }
            }
        case CallState.answered:
            end(id, reason: .answeredElsewhere)
        case CallState.ended:
            end(id, reason: .remoteEnded)
        default:
            break
        }
    }

    private func makeUpdate(_ msg: Msg) -> CXCallUpdate {
        let update = CXCallUpdate()
        let name = msg.title.flatMap { $0.isEmpty ? nil : $0 }
        let number = msg.text.flatMap { $0.isEmpty ? nil : $0 }
        let caller = name ?? number ?? strings.unknownCaller
        update.remoteHandle = number.map { CXHandle(type: .phoneNumber, value: $0) }
            ?? CXHandle(type: .generic, value: caller)
        update.localizedCallerName = msg.srcName.map { "\(caller) · \($0)" } ?? caller
        update.hasVideo = false
        update.supportsHolding = false
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsDTMF = false
        return update
    }

    private func end(_ id: String, reason: CXCallEndedReason) {
        guard let call = calls.removeValue(forKey: id) else { return }
        provider.reportCall(with: call.uuid, endedAt: nil, reason: reason)
    }

    private func find(_ uuid: UUID) -> (String, Active)? {
        calls.first { $0.value.uuid == uuid }.map { ($0.key, $0.value) }
    }

    // MARK: - CXProviderDelegate

    func providerDidReset(_ provider: CXProvider) {
        calls.removeAll()
    }

    func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {
        guard let (id, call) = find(action.callUUID) else {
            action.fail()
            return
        }
        log.info("arama kabul edildi")
        sendAction?(call.src, call.key, CallCommand.answer)
        action.fulfill()
        // Konuşma Android telefonda; iPhone'daki arama ekranını kapat.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            self?.end(id, reason: .answeredElsewhere)
        }
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        if let (id, call) = find(action.callUUID) {
            log.info("arama reddedildi")
            sendAction?(call.src, call.key, CallCommand.reject)
            calls[id] = nil
        }
        action.fulfill()
    }
}
