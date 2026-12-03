import SwiftUI
import ContactsUI

/// iPhone'dan Android telefon üzerinden arama başlatır (telefon arar ve hoparlöre alır).
struct DialView: View {
    @ObservedObject var ble: BLECentral
    let s: Strings
    @Environment(\.dismiss) private var dismiss

    @State private var number = ""
    @State private var contactName: String?
    @State private var target: UUID?
    @State private var showPicker = false
    @State private var failed = false
    @AppStorage("recentDials") private var recentData = Data()

    private struct Recent: Codable, Hashable {
        var name: String?
        var number: String
    }

    private var recents: [Recent] { (try? JSONDecoder().decode([Recent].self, from: recentData)) ?? [] }
    private var phones: [PeerState] { ble.peers.filter(\.connected) }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        TextField(s.phoneNumber, text: $number)
                            .keyboardType(.phonePad)
                            .textContentType(.telephoneNumber)
                            .font(.title3)
                            .onChange(of: number) { _, _ in contactName = nil }
                        Button { showPicker = true } label: { Image(systemName: "person.crop.circle") }
                            .accessibilityLabel(s.pickContact)
                    }
                    if let contactName { Text(contactName).foregroundStyle(.secondary) }
                }
                if phones.count > 1 {
                    Picker(s.callVia, selection: $target) {
                        ForEach(phones) { Text($0.name ?? s.androidDevice).tag(Optional($0.id)) }
                    }
                }
                Section {
                    Button {
                        call(Recent(name: contactName, number: number))
                    } label: {
                        Label(s.callFromPhone, systemImage: "phone.fill").frame(maxWidth: .infinity)
                    }
                    .disabled(cleaned(number).isEmpty || phones.isEmpty)
                } footer: {
                    Text(phones.isEmpty ? s.noPhoneConnected : s.callFromPhoneHint)
                }
                if !recents.isEmpty {
                    Section(s.recent) {
                        ForEach(recents, id: \.self) { r in
                            Button { call(r) } label: {
                                VStack(alignment: .leading) {
                                    Text(r.name ?? r.number)
                                    if r.name != nil { Text(r.number).font(.footnote).foregroundStyle(.secondary) }
                                }
                            }
                            .disabled(phones.isEmpty)
                        }
                    }
                }
            }
            .navigationTitle(s.callTitle)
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

    private func cleaned(_ n: String) -> String {
        n.filter { $0.isNumber || "+*#".contains($0) }
    }

    private func call(_ r: Recent) {
        let n = cleaned(r.number)
        guard let id = target ?? phones.first?.id, !n.isEmpty else { return }
        if ble.dial(id, number: n) {
            var list = recents.filter { cleaned($0.number) != n }
            list.insert(Recent(name: r.name, number: n), at: 0)
            recentData = (try? JSONEncoder().encode(Array(list.prefix(5)))) ?? Data()
            dismiss()
        } else {
            failed = true
        }
    }
}

/// Sistem rehber seçicisi: izin gerektirmez, sadece seçilen numarayı verir.
struct ContactPicker: UIViewControllerRepresentable {
    let onPick: (String?, String) -> Void

    func makeUIViewController(context: Context) -> CNContactPickerViewController {
        let picker = CNContactPickerViewController()
        picker.delegate = context.coordinator
        picker.displayedPropertyKeys = [CNContactPhoneNumbersKey]
        picker.predicateForEnablingContact = NSPredicate(format: "phoneNumbers.@count > 0")
        picker.predicateForSelectionOfContact = NSPredicate(format: "phoneNumbers.@count == 1")
        return picker
    }

    func updateUIViewController(_ vc: CNContactPickerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onPick: onPick) }

    final class Coordinator: NSObject, CNContactPickerDelegate {
        let onPick: (String?, String) -> Void
        init(onPick: @escaping (String?, String) -> Void) { self.onPick = onPick }

        private func name(_ c: CNContact) -> String? {
            let n = CNContactFormatter.string(from: c, style: .fullName)
            return (n?.isEmpty == false) ? n : nil
        }

        // Tek numaralı kişi doğrudan seçilir.
        func contactPicker(_ picker: CNContactPickerViewController, didSelect contact: CNContact) {
            if let phone = contact.phoneNumbers.first?.value.stringValue { onPick(name(contact), phone) }
        }

        // Birden çok numarası olan kişide numara seçilir.
        func contactPicker(_ picker: CNContactPickerViewController, didSelect property: CNContactProperty) {
            if let phone = (property.value as? CNPhoneNumber)?.stringValue { onPick(name(property.contact), phone) }
        }
    }
}
