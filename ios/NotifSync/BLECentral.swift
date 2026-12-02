import Foundation
import CoreBluetooth
import os

/// Arayüzde gösterilen eş durumu.
struct PeerState: Identifiable, Equatable {
    let id: UUID          // iOS'un çevre birimi kimliği
    var name: String
    var connected: Bool
}

/// Android cihazlara central olarak bağlanır, bildirimleri alır ve yerel bildirim olarak gösterir.
/// Tüm CoreBluetooth olayları ana kuyrukta işlenir.
final class BLECentral: NSObject, ObservableObject {
    static let shared = BLECentral()

    @Published private(set) var peers: [PeerState] = []
    @Published private(set) var stateText = "Başlatılıyor…"

    private let log = Logger(subsystem: "notifsync", category: "ble")
    private var central: CBCentralManager!
    private var conns: [UUID: Conn] = [:]
    private var seen: [String] = []   // son görülen "src|id" (tekrarları ayıklamak için)
    private let defaults = UserDefaults.standard

    /// Bir Android bağlantısının durumu.
    private final class Conn {
        let peripheral: CBPeripheral
        var tx: CBCharacteristic?
        var rx: CBCharacteristic?
        var info: CBCharacteristic?
        var peerId: String?
        var reassembler = Reassembler()
        var queue: [Data] = []
        var busy = false
        var ready = false
        init(_ p: CBPeripheral) { peripheral = p }

        func reset() {
            tx = nil; rx = nil; info = nil
            reassembler = Reassembler()
            queue.removeAll()
            busy = false
            ready = false
        }
    }

    /// Bu iPhone'un kalıcı kimliği (16 karakter hex).
    let deviceId: String = {
        if let id = UserDefaults.standard.string(forKey: "deviceId") { return id }
        let id = Msg.newId()
        UserDefaults.standard.set(id, forKey: "deviceId")
        return id
    }()

    private var knownIds: [String] {
        get { defaults.stringArray(forKey: "knownPeripherals") ?? [] }
        set { defaults.set(newValue, forKey: "knownPeripherals") }
    }

    private var names: [String: String] {
        get { defaults.dictionary(forKey: "peerNames") as? [String: String] ?? [:] }
        set { defaults.set(newValue, forKey: "peerNames") }
    }

    func start() {
        guard central == nil else { return }
        central = CBCentralManager(delegate: self, queue: nil, options: [
            CBCentralManagerOptionRestoreIdentifierKey: "notifsync.central",
            CBCentralManagerOptionShowPowerAlertKey: true,
        ])
        Notifier.shared.onDismiss = { [weak self] src, key in self?.sendDismiss(src: src, key: key) }
    }

    func forget(_ id: UUID) {
        if let c = conns.removeValue(forKey: id) { central.cancelPeripheralConnection(c.peripheral) }
        knownIds.removeAll { $0 == id.uuidString }
        names[id.uuidString] = nil
        publish()
    }

    // MARK: - Bağlantı yönetimi

    private func reconnectKnown() {
        let ids = knownIds.compactMap(UUID.init(uuidString:))
        for p in central.retrievePeripherals(withIdentifiers: ids) { connect(p) }
        for p in central.retrieveConnectedPeripherals(withServices: [GattIDs.service]) { connect(p) }
        // Yeni cihazları bulmak için tarama. Arka planda iOS bunu yavaşlatır ama kesmez.
        central.scanForPeripherals(withServices: [GattIDs.service], options: nil)
    }

    private func connect(_ p: CBPeripheral) {
        let c = conns[p.identifier] ?? Conn(p)
        conns[p.identifier] = c
        p.delegate = self
        if p.state == .disconnected {
            // Zaman aşımı olmayan bekleyen bağlantı: cihaz menzile girince iOS otomatik bağlar.
            central.connect(p, options: nil)
        } else if p.state == .connected, !c.ready {
            p.discoverServices([GattIDs.service])
        }
        publish()
    }

    private func publish() {
        let n = names
        peers = conns.values.map {
            PeerState(id: $0.peripheral.identifier,
                      name: n[$0.peripheral.identifier.uuidString] ?? "Android cihaz",
                      connected: $0.ready)
        }.sorted { $0.name < $1.name }
    }

    // MARK: - Gönderme

    private func send(_ msg: Msg, to c: Conn) {
        guard c.rx != nil else { return }
        // .withoutResponse uzunluğu MTU-3'tür; böylece Android tarafında uzun (prepared) yazma gerekmez.
        let maxFrame = c.peripheral.maximumWriteValueLength(for: .withoutResponse)
        guard maxFrame > Framing.header else { return }
        c.queue.append(contentsOf: Framing.split(msg.encoded(), maxFrame: maxFrame))
        pump(c)
    }

    private func pump(_ c: Conn) {
        guard !c.busy, let rx = c.rx, !c.queue.isEmpty else { return }
        c.busy = true
        c.peripheral.writeValue(c.queue.removeFirst(), for: rx, type: .withResponse)
    }

    private func sendDismiss(src: String, key: String) {
        guard defaults.bool(forKey: "syncDismiss"),
              let c = conns.values.first(where: { $0.peerId == src && $0.ready }) else { return }
        send(Msg(type: MsgType.dismiss, id: Msg.newId(), src: deviceId, key: key), to: c)
    }

    // MARK: - Alma

    private func handle(_ msg: Msg, from c: Conn) {
        switch msg.type {
        case MsgType.notif:
            if firstTime(msg) {
                Notifier.shared.show(msg)
                History.shared.add(msg)
            }
            ack(msg, c)
        case MsgType.remove:
            if firstTime(msg), let src = msg.src, let key = msg.key {
                Notifier.shared.remove(src: src, key: key)
            }
            ack(msg, c)
        default:
            break
        }
    }

    private func firstTime(_ msg: Msg) -> Bool {
        let k = "\(msg.src ?? "")|\(msg.id ?? "")"
        if seen.contains(k) { return false }
        seen.append(k)
        if seen.count > 2000 { seen.removeFirst(500) }
        return true
    }

    private func ack(_ msg: Msg, _ c: Conn) {
        guard let id = msg.id else { return }
        send(Msg(type: MsgType.ack, id: id), to: c)
    }
}

// MARK: - CBCentralManagerDelegate

extension BLECentral: CBCentralManagerDelegate {
    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral] ?? []
        log.info("durum geri yüklendi: \(restored.count) cihaz")
        for p in restored {
            let c = conns[p.identifier] ?? Conn(p)
            conns[p.identifier] = c
            p.delegate = self
        }
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            stateText = "Bluetooth açık"
            reconnectKnown()
        case .poweredOff: stateText = "Bluetooth kapalı"
        case .unauthorized: stateText = "Bluetooth izni verilmedi (Ayarlar › NotifSync)"
        case .unsupported: stateText = "Bu cihaz BLE desteklemiyor"
        default: stateText = "Bluetooth hazırlanıyor…"
        }
        if central.state != .poweredOn {
            conns.values.forEach { $0.reset() }
            publish()
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        if let c = conns[peripheral.identifier], c.peripheral.state != .disconnected { return }
        log.info("bulundu: \(peripheral.identifier)")
        connect(peripheral)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        log.info("bağlandı: \(peripheral.identifier)")
        conns[peripheral.identifier]?.reset()
        peripheral.discoverServices([GattIDs.service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        log.error("bağlanamadı: \(error?.localizedDescription ?? "-")")
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in
            guard let self, self.conns[peripheral.identifier] != nil else { return }
            central.connect(peripheral, options: nil)
        }
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        log.info("ayrıldı: \(peripheral.identifier)")
        guard let c = conns[peripheral.identifier] else { return }
        c.reset()
        publish()
        central.connect(peripheral, options: nil)
    }
}

// MARK: - CBPeripheralDelegate

extension BLECentral: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let s = peripheral.services?.first(where: { $0.uuid == GattIDs.service }) else {
            central.cancelPeripheralConnection(peripheral)
            return
        }
        peripheral.discoverCharacteristics([GattIDs.tx, GattIDs.rx, GattIDs.info], for: s)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let c = conns[peripheral.identifier] else { return }
        for ch in service.characteristics ?? [] {
            switch ch.uuid {
            case GattIDs.tx: c.tx = ch
            case GattIDs.rx: c.rx = ch
            case GattIDs.info: c.info = ch
            default: break
            }
        }
        guard let info = c.info, c.tx != nil, c.rx != nil else {
            central.cancelPeripheralConnection(peripheral)
            return
        }
        peripheral.readValue(for: info)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let c = conns[peripheral.identifier], let value = characteristic.value else { return }
        if characteristic.uuid == GattIDs.info {
            if let info = try? JSONDecoder().decode(PeerInfo.self, from: value) {
                c.peerId = info.id
                names[peripheral.identifier.uuidString] = info.name
            }
            // TX'in CCCD'si şifreli: ilk seferde iOS eşleştirme penceresini gösterir.
            if let tx = c.tx { peripheral.setNotifyValue(true, for: tx) }
        } else if characteristic.uuid == GattIDs.tx, error == nil {
            if let payload = c.reassembler.feed(value), let msg = Msg.parse(payload) {
                handle(msg, from: c)
            }
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic,
                    error: Error?) {
        guard let c = conns[peripheral.identifier], characteristic.uuid == GattIDs.tx else { return }
        if let error {
            log.error("abonelik hatası: \(error.localizedDescription)")
            central.cancelPeripheralConnection(peripheral)
            return
        }
        guard characteristic.isNotifying else { return }
        c.ready = true
        let id = peripheral.identifier.uuidString
        if !knownIds.contains(id) { knownIds.append(id) }
        let name = UIDeviceName.current
        send(Msg(type: MsgType.hello, src: deviceId, name: name, platform: "ios"), to: c)
        publish()
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let c = conns[peripheral.identifier] else { return }
        if let error { log.error("yazma hatası: \(error.localizedDescription)") }
        c.busy = false
        pump(c)
    }
}
