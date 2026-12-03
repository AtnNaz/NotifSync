import XCTest

final class PeerAuthTests: XCTestCase {
    private let key = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
    private let nonce = "000102030405060708090a0b0c0d0e0f"
    // Android tarafındaki PeerAuthTest ile aynı değer.
    private let expected = "b8e2ebf6d00a081f06059527cde869e118d8b735fa847070f047aed9c43ff809"

    func testProofMatchesAndroid() {
        XCTAssertEqual(PeerAuth.proof(key: key, nonce: nonce, serverId: "a1b2c3d4e5f60718", centralId: "0102030405060708"),
                       expected)
    }

    func testVerify() {
        XCTAssertTrue(PeerAuth.verify(key: key, nonce: nonce, serverId: "a1b2c3d4e5f60718",
                                      centralId: "0102030405060708", proof: expected))
        XCTAssertFalse(PeerAuth.verify(key: key, nonce: nonce, serverId: "ffffffffffffffff",
                                       centralId: "0102030405060708", proof: expected))
        XCTAssertFalse(PeerAuth.verify(key: key, nonce: nonce, serverId: "a1b2c3d4e5f60718",
                                       centralId: "0102030405060708", proof: nil))
        XCTAssertFalse(PeerAuth.verify(key: key, nonce: nonce, serverId: "a1b2c3d4e5f60718",
                                       centralId: "0102030405060708", proof: "00"))
    }

    func testRandomFormats() {
        XCTAssertEqual(PeerAuth.newNonce().count, 32)
        XCTAssertEqual(PeerAuth.newKey().count, 64)
        XCTAssertNil(PeerAuth.unhex("zz"))
    }
}
