package dev.notifsync.proto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class FramingTest {
    @Test
    fun singleFrameRoundTrip() {
        val data = "merhaba".toByteArray()
        val frames = Framing.split(data, maxFrame = 100)
        assertEquals(1, frames.size)
        assertArrayEquals(data, Reassembler().feed(frames[0]))
    }

    @Test
    fun emptyPayloadIsOneFrame() {
        val frames = Framing.split(ByteArray(0), maxFrame = 20)
        assertEquals(1, frames.size)
        assertArrayEquals(ByteArray(0), Reassembler().feed(frames[0]))
    }

    @Test
    fun multiFrameInOrder() {
        val data = Random(1).nextBytes(1000)
        val frames = Framing.split(data, maxFrame = 20) // 12 bayt/parça
        assertEquals(84, frames.size)
        val r = Reassembler()
        frames.dropLast(1).forEach { assertNull(r.feed(it)) }
        assertArrayEquals(data, r.feed(frames.last()))
        assertEquals(0, r.pendingCount)
    }

    @Test
    fun outOfOrderAndDuplicates() {
        val data = Random(2).nextBytes(300)
        val frames = Framing.split(data, maxFrame = 50).shuffled(Random(3))
        val r = Reassembler()
        assertNull(r.feed(frames[0]))
        assertNull(r.feed(frames[0])) // tekrar gelen parça sayılmaz
        var result: ByteArray? = null
        for (f in frames.drop(1)) result = r.feed(f) ?: result
        assertArrayEquals(data, result)
    }

    @Test
    fun interleavedMessages() {
        val a = Random(4).nextBytes(100)
        val b = Random(5).nextBytes(100)
        val fa = Framing.split(a, 30, msgId = 1)
        val fb = Framing.split(b, 30, msgId = 2)
        val r = Reassembler()
        val out = mutableListOf<ByteArray>()
        for (i in fa.indices) {
            r.feed(fa[i])?.let(out::add)
            r.feed(fb[i])?.let(out::add)
        }
        assertEquals(2, out.size)
        assertArrayEquals(a, out[0])
        assertArrayEquals(b, out[1])
    }

    @Test
    fun missingFrameExpires() {
        var clock = 0L
        val r = Reassembler(ttlMs = 1000, now = { clock })
        val frames = Framing.split(Random(6).nextBytes(100), 30)
        frames.dropLast(1).forEach { r.feed(it) }
        assertEquals(1, r.pendingCount)
        clock = 2000
        r.feed(Framing.split(byteArrayOf(1), 30, msgId = 99)[0])
        assertEquals(0, r.pendingCount)
    }

    /** iOS'taki testWireFormatMatchesAndroid ile aynı beklenen baytlar. */
    @Test
    fun wireFormatMatchesIos() {
        val frames = Framing.split(byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte()), 10, msgId = 0x01020304)
        assertEquals(
            listOf(
                listOf(1, 2, 3, 4, 0, 0, 0, 2, 0xAA, 0xBB),
                listOf(1, 2, 3, 4, 0, 1, 0, 2, 0xCC),
            ),
            frames.map { f -> f.map { it.toInt() and 0xFF } },
        )
    }

    @Test
    fun garbageIsIgnored() {
        val r = Reassembler()
        assertNull(r.feed(byteArrayOf(1, 2, 3)))
        // seq >= total
        assertNull(r.feed(byteArrayOf(0, 0, 0, 1, 0, 5, 0, 2, 9)))
    }
}
