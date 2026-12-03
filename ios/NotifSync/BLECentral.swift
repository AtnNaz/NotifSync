import Foundation
import CoreBluetooth
import os

/// Telefondan gelen Wi‑Fi bilgisi.
struct WifiInfo: Equatable {
    var from: String
    var ssid: String?
    var password: String?
    var status: String
}

/// Arayüzde gösterilen eş durumu.
struct PeerState: Identifiable, Equatable {
    let id: UUID          // iOS'un çevre birimi kimliği
    var name: String?
    var connected: Bool
    var battery: Int? = nil
    var charging = false
}

/// Android cihazlara central olarak bağlanır, bildirimleri alır ve yerel bildirim olarak gösterir.
/// Tüm CoreBluetooth olayları ana kuyrukta işlenir.
final class BLECentral: NSObject, ObservableObject {
    static let shared = BLECentral()

    @Published private(set) var peers: [PeerState] = []
    @Published private(set) var state: CBManagerState = .unknown
    /// Telefondan gelen son Wi‑Fi bilgisi (sadece bellekte tutulur).
    @Published var wifi: WifiInfo?
    var started: Bool { central != nil }

    private let log = Logger(subsystem: "notifsync", category: "ble")
    private var central: CBCentralManager!
    private var conns: [UUID: Conn] = [:]
    private var seen: [String] = []   // son görülen "src|id" (tekrarları ayıklamak için)
    private var pingTimer: Timer?
    private var batteries: [String: Msg] = [:]   // peerId → son pil durumu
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
        var connectStarted = Date.distantPast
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
        CallManager.shared.sendAction = { [weak self] src, key, action in
            self?.sendCallAction(src: src, key: key, action: action)
        }
        Notifier.shared.onReply = { [weak self] src, key, text in
            self?.sendTo(src, Msg(type: MsgType.reply, id: Msg.newId(), src: self?.deviceId, key: key, text: text)) ?? false
        }
        Notifier.shared.onCallBack = { [weak self] src, key, number in
            self?.sendTo(src, Msg(type: MsgType.callAction, id: Msg.newId(), src: self?.deviceId, key: key,
                                  text: number, action: CallCommand.dial)) ?? false
        }
        // Bağlantının iki tarafta da canlı olduğunu teyit eder; Android durumu kaybettiyse hello onu yeniden kurar.
        pingTimer = Timer.scheduledTimer(withTimeInterval: 30, repeats: true) { [weak self] _ in self?.ping() }
    }

    private func ping() {
        for c in conns.values where c.ready { sendHello(c) }
    }

    private func sendHello(_ c: Conn) {
        send(Msg(type: MsgType.hello, src: deviceId, name: UIDeviceName.current, platform: "ios"), to: c)
    }

    /// Android reklamındaki servis verisinden cihaz kimliği (16 hex). Yalnızca ön planda taramada gelir.
    private static func advertisedPeerId(_ adv: [String: Any]) -> String? {
        guard let data = (adv[CBAdvertisementDataServiceDataKey] as? [CBUUID: Data])?[GattIDs.service],
              data.count == 8 else { return nil }
        return data.map { String(format: "%02x", $0) }.joined()
    }

    /// Aynı Android'e ikinci bir bağlantıyı önler. Android reklam adresini değiştirdiğinde iOS onu yeni
    /// bir cihaz sanar; ikinci bağlantı Android'deki ilk bağlantıyı da düşürür.
    private func dropDuplicate(of c: Conn) {
        guard let id = c.peerId else { return }
        for other in conns.values where other !== c && other.peerId == id {
            let keep = other.ready ? other : c
            let drop = keep === other ? c : other
            log.info("çift bağlantı kapatılıyor: \(drop.peripheral.identifier)")
            conns[drop.peripheral.identifier] = nil
            knownIds.removeAll { $0 == drop.peripheral.identifier.uuidString }
            central.cancelPeripheralConnection(drop.peripheral)
            if drop === c { break }
        }
        publish()
    }

    func forget(_ id: UUID) {
        if let c = conns.removeValue(forKey: id) {
            central.cancelPeripheralConnection(c.peripheral)
            if let peerId = c.peerId { Notifier.shared.cancelLeftBehind(peerId: peerId) }
        }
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
            c.connectStarted = Date()
            central.connect(p, options: nil)
        } else if p.state == .connected, !c.ready {
            p.discoverServices([GattIDs.service])
        }
        publish()
    }

    private func publish() {
        let n = names
        peers = conns.values.map {
            let b = $0.ready ? $0.peerId.flatMap { batteries[$0] } : nil
            return PeerState(id: $0.peripheral.identifier,
                             name: n[$0.peripheral.identifier.uuidString],
                             connected: $0.ready,
                             battery: b?.level,
                             charging: b?.state == BatteryState.charging || b?.state == BatteryState.full)
        }.sorted { ($0.name ?? "") < ($1.name ?? "") }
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

    /// "Telefonumu bul": cihazı sessizdeyken bile çaldırır.
    func ring(_ id: UUID) {
        guard let c = conns[id], c.ready else { return }
        send(Msg(type: MsgType.ring, id: Msg.newId(), src: deviceId, srcName: UIDeviceName.current, action: "start"), to: c)
    }

    /// Android telefon bu numarayı arar ve hoparlöre alır.
    func dial(_ id: UUID, number: String) -> Bool {
        guard let c = conns[id], c.ready else { return false }
        send(Msg(type: MsgType.callAction, id: Msg.newId(), src: deviceId, key: Msg.newId(),
                 text: number, action: CallCommand.dial), to: c)
        return true
    }

    /// Bağlı Android telefondan Wi‑Fi adını ve şifresini iste.
    func requestWifi(_ id: UUID) -> Bool {
        guard let c = conns[id], c.ready else { return false }
        send(Msg(type: MsgType.wifiReq, id: Msg.newId(), src: deviceId), to: c)
        return true
    }

    /// Gönderilen SMS'lerin alıcı adı (sonuç bildiriminde göstermek için).
    private var smsNames: [String: String] = [:]

    /// Android telefon bu SMS'i kendi SIM'inden gönderir; sonuç smsresult ile gelir.
    func sendSms(_ id: UUID, number: String, text: String, displayName: String?) -> Bool {
        guard let c = conns[id], c.ready else { return false }
        let msgId = Msg.newId()
        smsNames[msgId] = displayName ?? number
        send(Msg(type: MsgType.sms, id: msgId, src: deviceId, title: number, text: text), to: c)
        return true
    }

    /// Bağlıysa tek bir Android'e gönderir; bağlı değilse false.
    @discardableResult
    private func sendTo(_ src: String, _ msg: Msg) -> Bool {
        guard let c = conns.values.first(where: { $0.peerId == src && $0.ready }) else { return false }
        send(msg, to: c)
        return true
    }

    private func sendCallAction(src: String, key: String, action: String) {
        guard let c = conns.values.first(where: { $0.peerId == src && $0.ready }) else {
            log.error("arama komutu gönderilemedi: \(src) bağlı değil")
            return
        }
        send(Msg(type: MsgType.callAction, id: Msg.newId(), src: deviceId, key: key, action: action), to: c)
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
        case MsgType.call:
            if firstTime(msg) { CallManager.shared.handle(msg) }
        case MsgType.icon:
            IconStore.save(msg)
        case MsgType.wifi:
            if firstTime(msg) {
                wifi = WifiInfo(from: msg.srcName ?? "?", ssid: msg.title, password: msg.text, status: msg.state ?? "")
                Notifier.shared.showWifi(msg)
            }
        case MsgType.alarm:
            if firstTime(msg), UserDefaults.standard.object(forKey: "relayAlarms") as? Bool ?? true {
                CallManager.shared.handleAlarm(msg)
            }
        case MsgType.smsResult:
            let who = msg.key.flatMap { smsNames.removeValue(forKey: $0) } ?? msg.title ?? ""
            Notifier.shared.showSmsResult(ok: msg.state == "sent", to: who)
        case MsgType.battery:
            if let id = c.peerId ?? msg.src {
                batteries[id] = msg
                if msg.action != nil { Notifier.shared.showBattery(msg) }
                publish()
            }
        case MsgType.missed:
            if firstTime(msg), UserDefaults.standard.object(forKey: "relayCalls") as? Bool ?? true {
                Notifier.shared.showMissed(msg)
                History.shared.addMissed(msg)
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
        state = central.state
        if central.state == .poweredOn {
            reconnectKnown()
        } else {
            conns.values.forEach { $0.reset() }
            Notifier.shared.cancelAllLeftBehind() // Bluetooth kapatıldı: cihaz geride kalmış sayılmaz
            publish()
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        if let c = conns[peripheral.identifier], c.peripheral.state != .disconnected { return }
        let advId = Self.advertisedPeerId(advertisementData)
        if let advId {
            for other in conns.values where other.peerId == advId && other.peripheral !== peripheral {
                switch other.peripheral.state {
                case .connected:
                    return // bu Android'e zaten bağlıyız
                case .connecting where Date().timeIntervalSince(other.connectStarted) < 10:
                    return // az önce bağlanmaya başladık
                default:
                    // Eski adrese bekleyen bağlantı: Android adresini değiştirdi, yenisine geç.
                    conns[other.peripheral.identifier] = nil
                    knownIds.removeAll { $0 == other.peripheral.identifier.uuidString }
                    central.cancelPeripheralConnection(other.peripheral)
                }
            }
        }
        log.info("bulundu: \(peripheral.identifier) \(advId ?? "-")")
        connect(peripheral)
        if let advId { conns[peripheral.identifier]?.peerId = advId }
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
        let wasReady = c.ready
        c.reset()
        publish()
        // Bağlıyken koptu: cihaz menzilden çıkmış olabilir. Geri gelmezse "geride kaldı" uyarısı.
        if wasReady, let peerId = c.peerId, central.state == .poweredOn {
            Notifier.shared.scheduleLeftBehind(peerId: peerId, name: names[peripheral.identifier.uuidString])
        }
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
        guard let c = conns[peripheral.identifier] else { return }
        if characteristic.uuid == GattIDs.info, let error {
            // INFO şifreli: eşleştirme reddedildi ya da başarısız oldu.
            log.error("cihaz bilgisi okunamadı: \(error.localizedDescription)")
            central.cancelPeripheralConnection(peripheral)
            return
        }
        guard let value = characteristic.value else { return }
        if characteristic.uuid == GattIDs.info {
            if let info = try? JSONDecoder().decode(PeerInfo.self, from: value) {
                c.peerId = info.id
                names[peripheral.identifier.uuidString] = info.name
                dropDuplicate(of: c)
                guard conns[peripheral.identifier] != nil else { return }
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
        if let peerId = c.peerId { Notifier.shared.cancelLeftBehind(peerId: peerId) }
        let id = peripheral.identifier.uuidString
        if !knownIds.contains(id) { knownIds = Array((knownIds + [id]).suffix(10)) }
        sendHello(c)
        publish()
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let c = conns[peripheral.identifier] else { return }
        if let error { log.error("yazma hatası: \(error.localizedDescription)") }
        c.busy = false
        pump(c)
    }
}
