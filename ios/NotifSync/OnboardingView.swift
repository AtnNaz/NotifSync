import SwiftUI
import CoreBluetooth
import UIKit

/// İlk açılış kurulumu: dil → tanıtım ve cihaz adı → izinler → hazır.
struct OnboardingView: View {
    @ObservedObject var ble: BLECentral
    let onFinish: () -> Void

    @AppStorage("language") private var language = L10n.systemDefault
    @AppStorage("deviceName") private var deviceName = ""
    @Environment(\.scenePhase) private var scenePhase
    @State private var step = 0
    @State private var notificationsOK = false

    private let steps = 4
    private var s: Strings { L10n.of(language) }
    private var bluetoothOK: Bool { CBManager.authorization == .allowedAlways }

    var body: some View {
        VStack(spacing: 16) {
            ProgressView(value: Double(step + 1), total: Double(steps))
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    switch step {
                    case 0: languageStep
                    case 1: welcomeStep
                    case 2: permissionsStep
                    default: doneStep
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            HStack(spacing: 12) {
                if step > 0 {
                    Button { step -= 1 } label: { Text(s.back).frame(maxWidth: .infinity) }
                        .buttonStyle(.bordered)
                }
                Button {
                    if step < steps - 1 { step += 1 } else { finish() }
                } label: {
                    Text(step < steps - 1 ? s.next : s.start).frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
            }
            .controlSize(.large)
        }
        .padding(24)
        .onAppear(perform: refresh)
        .onChange(of: scenePhase) { _, phase in if phase == .active { refresh() } }
        .onChange(of: ble.state) { _, _ in refresh() }
    }

    // MARK: Adımlar

    private var languageStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Spacer(minLength: 24)
            Text("NotifSync").font(.largeTitle.bold())
            Text(s.chooseLanguage).font(.headline)
            languageButton("Türkçe", code: "tr")
            languageButton("English", code: "en")
        }
    }

    private func languageButton(_ label: String, code: String) -> some View {
        Button {
            language = code
        } label: {
            HStack {
                Text(label)
                Spacer()
                if language == code { Image(systemName: "checkmark.circle.fill") }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
        }
        .buttonStyle(.bordered)
        .tint(language == code ? .accentColor : .secondary)
    }

    private var welcomeStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(s.welcomeTitle).font(.title2.bold())
            Text(s.welcomeBody)
            ForEach(s.welcomeBullets, id: \.self) { Text("•  \($0)") }
            TextField(s.deviceName, text: $deviceName)
                .textFieldStyle(.roundedBorder)
            Text(s.deviceNameHint).font(.footnote).foregroundStyle(.secondary)
        }
    }

    private var permissionsStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(s.permsTitle).font(.title2.bold())
            Text(s.permsBody)
            permissionRow(s.permBluetooth, ok: bluetoothOK) { ble.start() }
            permissionRow(s.permNotifications, ok: notificationsOK) {
                Notifier.shared.requestPermission { notificationsOK = $0 }
            }
            if !(bluetoothOK && notificationsOK) {
                Text(s.permsMissing).font(.footnote).foregroundStyle(.red)
                Button(s.openSettings) {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
                .font(.footnote)
            }
        }
    }

    private func permissionRow(_ label: String, ok: Bool, action: @escaping () -> Void) -> some View {
        HStack {
            Image(systemName: ok ? "checkmark.circle.fill" : "circle").foregroundStyle(ok ? .green : .secondary)
            Text(label)
            Spacer()
            if ok {
                Text(s.granted).foregroundStyle(.secondary)
            } else {
                Button(s.grant, action: action).buttonStyle(.bordered)
            }
        }
    }

    private var doneStep: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(s.doneTitle).font(.title2.bold())
            Text(s.doneBody)
            Text(s.keepOpen).font(.footnote).foregroundStyle(.secondary)
            Divider()
            AboutView(s: s)
        }
    }

    // MARK: -

    private func refresh() {
        Notifier.shared.isAuthorized { notificationsOK = $0 }
    }

    private func finish() {
        UserDefaults.standard.set(language, forKey: "language")
        ble.start()
        onFinish()
    }
}

/// Geliştirici bilgisi; kurulumun son adımında ve ana ekranda gösterilir.
struct AboutView: View {
    let s: Strings

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("NotifSync \(s.version) \(L10n.appVersion)")
            Text("\(s.developer): \(L10n.developer)")
            Link("github.com/AtnNaz", destination: L10n.github)
        }
    }
}
