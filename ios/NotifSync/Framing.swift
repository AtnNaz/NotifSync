import Foundation

/// Çerçeve: [msgId u32][seq u16][total u16][payload], big-endian. Android'deki Framing.kt ile aynı.
enum Framing {
    static let header = 8

    static func split(_ payload: Data, maxFrame: Int, msgId: UInt32 = .random(in: .min ... .max)) -> [Data] {
        let chunk = maxFrame - header
        precondition(chunk > 0, "maxFrame çok küçük")
        let total = max(1, (payload.count + chunk - 1) / chunk)
        precondition(total <= 0xFFFF, "mesaj çok büyük")
        let bytes = [UInt8](payload)
        return (0..<total).map { seq in
            let start = seq * chunk
            let end = min(bytes.count, start + chunk)
            var frame = Data(capacity: header + end - start)
            frame.append(contentsOf: withUnsafeBytes(of: msgId.bigEndian, Array.init))
            frame.append(contentsOf: withUnsafeBytes(of: UInt16(seq).bigEndian, Array.init))
            frame.append(contentsOf: withUnsafeBytes(of: UInt16(total).bigEndian, Array.init))
            if start < end { frame.append(contentsOf: bytes[start..<end]) }
            return frame
        }
    }
}

/// Tek bir bağlantıdan gelen çerçeveleri birleştirir. Thread-safe değildir.
final class Reassembler {
    private struct Partial {
        let total: Int
        let created: Date
        var parts: [Data?]
        var count = 0
    }

    private var partials: [UInt32: Partial] = [:]
    private let ttl: TimeInterval
    private let now: () -> Date

    init(ttl: TimeInterval = 60, now: @escaping () -> Date = Date.init) {
        self.ttl = ttl
        self.now = now
    }

    var pendingCount: Int { partials.count }

    /// Mesaj tamamlandıysa payload'ı döner.
    func feed(_ frame: Data) -> Data? {
        let b = [UInt8](frame)
        guard b.count >= Framing.header else { return nil }
        let t = now()
        partials = partials.filter { t.timeIntervalSince($0.value.created) <= ttl }

        let id = UInt32(b[0]) << 24 | UInt32(b[1]) << 16 | UInt32(b[2]) << 8 | UInt32(b[3])
        let seq = Int(b[4]) << 8 | Int(b[5])
        let total = Int(b[6]) << 8 | Int(b[7])
        guard total > 0, seq < total else { return nil }
        let body = Data(b[Framing.header...])
        if total == 1 { return body }

        var p = partials[id] ?? Partial(total: total, created: t, parts: Array(repeating: nil, count: total))
        guard p.total == total else {
            partials[id] = nil
            return nil
        }
        if p.parts[seq] == nil {
            p.parts[seq] = body
            p.count += 1
        }
        if p.count < total {
            partials[id] = p
            return nil
        }
        partials[id] = nil
        return p.parts.reduce(into: Data()) { $0.append($1!) }
    }
}
