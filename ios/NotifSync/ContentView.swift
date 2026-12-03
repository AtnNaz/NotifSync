import SwiftUI

struct ContentView: View {
    @ObservedObject var ble: BLECentral
    @ObservedObject var history: History
    @AppStorage("syncDismiss") private var syncDismiss = false
    @AppStorage("relayCalls") private var relayCalls = true
    @AppStorage("leftBehind") private var leftBehind = true
    @AppStorage("relayAlarms") private var relayAlarms = true
    @State private var showDial = false
    @State private var showSms = false
    @State private var showPassword = false
    @State private var copiedWhat: String?
    @AppStorage("deviceName") private var deviceName = ""
    @AppStorage("language") private var language = L10n.systemDefault

    private var s: Strings { L10n.of(language) }

    /// Panoya kopyala; şifre 2 dakika sonra panodan silinir.
    private func copy(_ text: String, what: String) {
        UIPasteboard.general.setItems([[UIPasteboard.typeAutomatic: text]],
                                      options: [.expirationDate: Date().addingTimeInterval(120)])
        copiedWhat = what
        DispatchQueue.main.asyncAfter(deadline: .now() + 2) { if copiedWhat == what { copiedWhat = nil } }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(s.bluetoothState(ble.state))
                    if ble.peers.isEmpty {
                        Text(s.devicesEmpty).font(.footnote).foregroundStyle(.secondary)
                    }
                    ForEach(ble.peers) { p in
                        HStack {
                            Circle().fill(p.connected ? .green : .gray).frame(width: 10, height: 10)
                            Text(p.name ?? s.androidDevice)
                            Spacer()
                            if let level = p.battery {
                                Label("%\(level)", systemImage: p.charging ? "battery.100.bolt" : batteryIcon(level))
                                    .labelStyle(.titleAndIcon)
                                    .font(.footnote)
                                    .foregroundStyle(level <= 15 && !p.charging ? .red : .secondary)
                            }
                            if p.connected {
                                Button { ble.ring(p.id) } label: { Image(systemName: "bell.and.waves.left.and.right") }
                                    .buttonStyle(.borderless)
                                    .accessibilityLabel(s.ring)
                            } else {
                                Text(s.waiting).foregroundStyle(.secondary)
                            }
                        }
                        .swipeActions {
                            Button(s.forget, role: .destructive) { ble.forget(p.id) }
                        }
                    }
                } header: {
                    Text(s.devices)
                } footer: {
                    Text(s.devicesFooter)
                }

                Section(s.wifiTitle) {
                    Button(s.wifiRequest) {
                        if let phone = ble.peers.first(where: \.connected) { _ = ble.requestWifi(phone.id) }
                    }
                    .disabled(!ble.peers.contains(where: \.connected))
                    if let w = ble.wifi, w.status == "ok", let ssid = w.ssid {
                        LabeledContent(s.wifiNetwork) {
                            Button(copiedWhat == "ssid" ? s.copied : ssid) { copy(ssid, what: "ssid") }
                        }
                        LabeledContent(s.wifiPassword) {
                            if let pw = w.password {
                                HStack {
                                    Text(showPassword ? pw : String(repeating: "•", count: min(pw.count, 12)))
                                        .font(.body.monospaced())
                                    Button { showPassword.toggle() } label: {
                                        Image(systemName: showPassword ? "eye.slash" : "eye")
                                    }.buttonStyle(.borderless)
                                    Button(copiedWhat == "pw" ? s.copied : s.copy) { copy(pw, what: "pw") }
                                        .buttonStyle(.borderless)
                                }
                            } else {
                                Text(s.wifiOpenNetwork).foregroundStyle(.secondary)
                            }
                        }
                    } else if let w = ble.wifi {
                        Text(String(format: w.status == "noroot" ? s.wifiNoRoot : s.wifiNotConnected, w.from))
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }

                Section(s.settings) {
                    TextField(s.deviceName, text: $deviceName)
                    Picker(s.language, selection: $language) {
                        Text("Türkçe").tag("tr")
                        Text("English").tag("en")
                    }
                    Toggle(isOn: $relayCalls) {
                        VStack(alignment: .leading) {
                            Text(s.relayCalls)
                            Text(s.relayCallsHint).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: $relayAlarms) {
                        VStack(alignment: .leading) {
                            Text(s.relayAlarms)
                            Text(s.relayAlarmsHint).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: $leftBehind) {
                        VStack(alignment: .leading) {
                            Text(s.leftBehind)
                            Text(s.leftBehindHint).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    Toggle(isOn: $syncDismiss) {
                        VStack(alignment: .leading) {
                            Text(s.syncDismiss)
                            Text(s.syncDismissHint).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                }

                Section {
                    if history.items.isEmpty {
                        Text(s.historyEmpty).foregroundStyle(.secondary)
                    }
                    ForEach(history.items) { item in
                        HStack(alignment: .top, spacing: 10) {
                            HistoryIcon(item: item)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack {
                                Text("\(item.srcName) · \(item.appName)")
                                    .font(.caption).foregroundStyle(.secondary)
                                Spacer()
                                Text(item.date, style: .time).font(.caption).foregroundStyle(.secondary)
                            }
                            if !item.title.isEmpty { Text(item.title).font(.headline) }
                            if !item.text.isEmpty { Text(item.text).font(.subheadline) }
                        }
                        }
                    }
                } header: {
                    HStack {
                        Text(s.history)
                        Spacer()
                        if !history.items.isEmpty {
                            Button(s.clear) { history.clear() }.font(.caption)
                        }
                    }
                }

                Section(s.about) {
                    AboutView(s: s)
                }
            }
            .navigationTitle("NotifSync")
            .toolbar {
                ToolbarItemGroup(placement: .primaryAction) {
                    Button { showSms = true } label: { Image(systemName: "message.fill") }
                        .accessibilityLabel(s.newSms)
                    Button { showDial = true } label: { Image(systemName: "phone.fill") }
                        .accessibilityLabel(s.callTitle)
                }
            }
            .sheet(isPresented: $showDial) { DialView(ble: ble, s: s) }
            .sheet(isPresented: $showSms) { SmsView(ble: ble, s: s) }
            .onChange(of: language) { _, _ in Notifier.shared.configure() } // bildirim düğme dilleri
            .alert(
                ble.approvals.first.map { String(format: s.newDeviceTitle, $0.name) } ?? "",
                isPresented: Binding(get: { !ble.approvals.isEmpty }, set: { _ in }),
                presenting: ble.approvals.first
            ) { pending in
                Button(s.approve) { ble.approve(pending.id) }
                Button(s.deny, role: .destructive) { ble.deny(pending.id) }
            } message: { _ in
                Text(s.newDeviceBody)
            }
        }
    }
}

private func batteryIcon(_ level: Int) -> String {
    switch level {
    case ..<13: return "battery.0"
    case ..<38: return "battery.25"
    case ..<63: return "battery.50"
    case ..<88: return "battery.75"
    default: return "battery.100"
    }
}

/// Geçmişte uygulama simgesi; cevapsız aramada telefon simgesi.
private struct HistoryIcon: View {
    let item: HistoryItem

    var body: some View {
        Group {
            if item.missed == true {
                Image(systemName: "phone.arrow.down.left.fill").foregroundStyle(.red)
                    .frame(width: 28, height: 28)
            } else if let img = IconStore.image(item.pkg) {
                Image(uiImage: img).resizable().scaledToFit()
                    .frame(width: 28, height: 28).clipShape(RoundedRectangle(cornerRadius: 6))
            } else {
                Image(systemName: "bell.fill").foregroundStyle(.secondary).frame(width: 28, height: 28)
            }
        }
    }
}
