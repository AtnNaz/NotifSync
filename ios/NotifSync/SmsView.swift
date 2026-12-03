import SwiftUI

/// iPhone'dan yazılan SMS'i Android telefonun SIM'inden gönderir.
struct SmsView: View {
    @ObservedObject var ble: BLECentral
    let s: Strings
    @Environment(\.dismiss) private var dismiss

    @State private var number = ""
    @State private var contactName: String?
    @State private var text = ""
    @State private var target: UUID?
    @State private var showPicker = false
    @State private var failed = false

    private var phones: [PeerState] { ble.peers.filter(\.connected) }
    private var cleanedNumber: String { number.filter { $0.isNumber || $0 == "+" } }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        TextField(s.phoneNumber, text: $number)
                            .keyboardType(.phonePad)
                            .onChange(of: number) { _, _ in contactName = nil }
                        Button { showPicker = true } label: { Image(systemName: "person.crop.circle") }
                            .accessibilityLabel(s.pickContact)
                    }
                    if let contactName { Text(contactName).foregroundStyle(.secondary) }
                }
                Section {
                    TextEditor(text: $text).frame(minHeight: 120)
                } header: {
                    Text(s.smsMessage)
                } footer: {
                    Text("\(text.count)")
                }
                if phones.count > 1 {
                    Picker(s.sendVia, selection: $target) {
                        ForEach(phones) { Text($0.name ?? s.androidDevice).tag(Optional($0.id)) }
                    }
                }
                Section {
                    Button(action: send) {
                        Label(s.sendSms, systemImage: "paperplane.fill").frame(maxWidth: .infinity)
                    }
                    .disabled(cleanedNumber.isEmpty || text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                              || phones.isEmpty)
                } footer: {
                    Text(phones.isEmpty ? s.noPhoneConnected : s.sendSmsHint)
                }
            }
            .navigationTitle(s.newSms)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(s.close) { dismiss() } } }
            .sheet(isPresented: $showPicker) {
                ContactPicker { name, phone in
                    number = phone
                    DispatchQueue.main.async { contactName = name }
                }
                .ignoresSafeArea()
            }
            .alert(s.sendFailed, isPresented: $failed) { Button("OK") {} }
            .onAppear { target = target ?? phones.first?.id }
        }
    }

    private func send() {
        guard let id = target ?? phones.first?.id else { return }
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if ble.sendSms(id, number: cleanedNumber, text: body, displayName: contactName) {
            dismiss()
        } else {
            failed = true
        }
    }
}
