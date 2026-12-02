import SwiftUI

struct ContentView: View {
    @ObservedObject var ble: BLECentral
    @ObservedObject var history: History
    @AppStorage("syncDismiss") private var syncDismiss = false
    @AppStorage("deviceName") private var deviceName = ""
    @AppStorage("language") private var language = L10n.systemDefault

    private var s: Strings { L10n.of(language) }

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
                            Text(p.connected ? s.connected : s.waiting).foregroundStyle(.secondary)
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

                Section(s.settings) {
                    TextField(s.deviceName, text: $deviceName)
                    Picker(s.language, selection: $language) {
                        Text("Türkçe").tag("tr")
                        Text("English").tag("en")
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
        }
    }
}
