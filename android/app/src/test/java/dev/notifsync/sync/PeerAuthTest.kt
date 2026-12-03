package dev.notifsync.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerAuthTest {
    private val key = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
    private val nonce = "000102030405060708090a0b0c0d0e0f"
    // iOS tarafındaki PeerAuthTests ile aynı değer (Python hmac ile hesaplandı).
    private val expected = "b8e2ebf6d00a081f06059527cde869e118d8b735fa847070f047aed9c43ff809"

    @Test
    fun proofMatchesReferenceVector() {
        assertEquals(expected, PeerAuth.proof(key, nonce, "a1b2c3d4e5f60718", "0102030405060708"))
    }

    @Test
    fun verifyRejectsWrongProofOrIds() {
        assertTrue(PeerAuth.verify(key, nonce, "a1b2c3d4e5f60718", "0102030405060708", expected))
        assertFalse(PeerAuth.verify(key, nonce, "a1b2c3d4e5f60718", "0102030405060709", expected))
        assertFalse(PeerAuth.verify(key, nonce, "ffffffffffffffff", "0102030405060708", expected))
        assertFalse(PeerAuth.verify(key, nonce, "a1b2c3d4e5f60718", "0102030405060708", null))
        assertFalse(PeerAuth.verify(key, nonce, "a1b2c3d4e5f60718", "0102030405060708", "00"))
    }

    @Test
    fun formatChecks() {
        assertTrue(PeerAuth.isNonce(PeerAuth.newNonce()))
        assertTrue(PeerAuth.isKey(PeerAuth.newKey()))
        assertFalse(PeerAuth.isKey("zz"))
        assertFalse(PeerAuth.isNonce(null))
    }
}
