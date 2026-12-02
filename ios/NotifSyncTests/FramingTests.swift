import XCTest

final class FramingTests: XCTestCase {
    private func randomData(_ n: Int) -> Data {
        Data((0..<n).map { _ in UInt8.random(in: 0...255) })
    }

    func testSingleFrame() {
        let data = Data("merhaba".utf8)
        let frames = Framing.split(data, maxFrame: 100)
        XCTAssertEqual(frames.count, 1)
        XCTAssertEqual(Reassembler().feed(frames[0]), data)
    }

    func testMultiFrameOutOfOrderWithDuplicates() {
        let data = randomData(1000)
        var frames = Framing.split(data, maxFrame: 20)
        XCTAssertEqual(frames.count, 84)
        frames.shuffle()
        let r = Reassembler()
        XCTAssertNil(r.feed(frames[0]))
        XCTAssertNil(r.feed(frames[0]))
        var result: Data?
        for f in frames.dropFirst() { result = r.feed(f) ?? result }
        XCTAssertEqual(result, data)
        XCTAssertEqual(r.pendingCount, 0)
    }

    func testMissingFrameExpires() {
        var clock = Date(timeIntervalSince1970: 0)
        let r = Reassembler(ttl: 1, now: { clock })
        let frames = Framing.split(randomData(100), maxFrame: 30)
        frames.dropLast().forEach { _ = r.feed($0) }
        XCTAssertEqual(r.pendingCount, 1)
        clock = Date(timeIntervalSince1970: 2)
        _ = r.feed(Framing.split(Data([1]), maxFrame: 30, msgId: 99)[0])
        XCTAssertEqual(r.pendingCount, 0)
    }

    /// Android'in ürettiği çerçeve biçimiyle birebir uyum.
    func testWireFormatMatchesAndroid() {
        let frames = Framing.split(Data([0xAA, 0xBB, 0xCC]), maxFrame: 10, msgId: 0x01020304)
        XCTAssertEqual(frames.map { [UInt8]($0) }, [
            [1, 2, 3, 4, 0, 0, 0, 2, 0xAA, 0xBB],
            [1, 2, 3, 4, 0, 1, 0, 2, 0xCC],
        ])
    }

    func testMsgRoundTripAndOmitsNil() throws {
        let m = Msg(type: MsgType.notif, id: "abc", src: "0011223344556677", srcName: "Telefon",
                    key: "k", pkg: "com.whatsapp", appName: "WhatsApp", title: "Ayşe",
                    text: "Akşam? 🙂", ts: 1_733_140_000_000)
        XCTAssertEqual(Msg.parse(m.encoded()), m)
        let ack = String(data: Msg(type: MsgType.ack, id: "x").encoded(), encoding: .utf8)!
        XCTAssertFalse(ack.contains("title"))
        XCTAssertNil(Msg.parse(Data(#"{"v":2,"type":"ack"}"#.utf8)))
    }
}
