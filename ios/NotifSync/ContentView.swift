import SwiftUI

struct ContentView: View {
    @ObservedObject var ble: BLECentral
    @ObservedObject var history: History
    @AppStorage("syncDismiss") private var syncDismiss = false
    @AppStorage("deviceName") private var deviceName = ""

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(ble.stateText)
                    if ble.peers.isEmpty {
                        Text("Android cihazda NotifSync açıkken yakına getirin. İlk bağlantıda eşleştirme isteğini onaylayın.")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                    ForEach(ble.peers) { p in
                        HStack {
                            Circle().fill(p.connected ? .green : .gray).frame(width: 10, height: 10)
                            Text(p.name)
                            Spacer()
                            Text(p.connected ? "Bağlı" : "Bekleniyor").foregroundStyle(.secondary)
                        }
                        .swipeActions {
                            Button("Unut", role: .destructive) { ble.forget(p.id) }
                        }
                    }
                } header: {
                    Text("Cihazlar")
                } footer: {
                    Text("Bir cihazı tamamen kaldırmak için Ayarlar › Bluetooth'tan da unutun.")
                }

                Section("Ayarlar") {
                    TextField("Bu iPhone'un adı", text: $deviceName)
                    Toggle(isOn: $syncDismiss) {
                        VStack(alignment: .leading) {
                            Text("Silme senkronu")
                            Text("Burada kaydırıp kapattığın bildirim Android'de de kalkar.")
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                }

                Section {
                    if history.items.isEmpty {
                        Text("Henüz bildirim gelmedi.").foregroundStyle(.secondary)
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
                        Text("Geçmiş")
                        Spacer()
                        if !history.items.isEmpty {
                            Button("Temizle") { history.clear() }.font(.caption)
                        }
                    }
                }
            }
            .navigationTitle("NotifSync")
        }
    }
}
