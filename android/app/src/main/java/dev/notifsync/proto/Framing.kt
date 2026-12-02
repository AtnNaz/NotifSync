package dev.notifsync.proto

import java.nio.ByteBuffer
import kotlin.random.Random

/**
 * Mesajları BLE değer boyutuna göre parçalar.
 * Çerçeve: [msgId u32][seq u16][total u16][payload], big-endian.
 */
object Framing {
    const val HEADER = 8

    fun split(payload: ByteArray, maxFrame: Int, msgId: Int = Random.nextInt()): List<ByteArray> {
        val chunk = maxFrame - HEADER
        require(chunk > 0) { "maxFrame çok küçük: $maxFrame" }
        val total = maxOf(1, (payload.size + chunk - 1) / chunk)
        require(total <= 0xFFFF) { "mesaj çok büyük" }
        return (0 until total).map { seq ->
            val start = seq * chunk
            val end = minOf(payload.size, start + chunk)
            ByteBuffer.allocate(HEADER + (end - start))
                .putInt(msgId)
                .putShort(seq.toShort())
                .putShort(total.toShort())
                .put(payload, start, end - start)
                .array()
        }
    }
}

/** Bir bağlantıdan gelen çerçeveleri birleştirir. Thread-safe değildir. */
class Reassembler(
    private val ttlMs: Long = 60_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Partial(val total: Int, val created: Long) {
        val parts = arrayOfNulls<ByteArray>(total)
        var count = 0
    }

    private val partials = HashMap<Int, Partial>()

    val pendingCount: Int get() = partials.size

    /** Mesaj tamamlandıysa payload'ı döner, yoksa null. */
    fun feed(frame: ByteArray): ByteArray? {
        if (frame.size < Framing.HEADER) return null
        val t = now()
        partials.entries.removeAll { t - it.value.created > ttlMs }

        val bb = ByteBuffer.wrap(frame)
        val id = bb.int
        val seq = bb.short.toInt() and 0xFFFF
        val total = bb.short.toInt() and 0xFFFF
        if (total == 0 || seq >= total) return null
        val body = frame.copyOfRange(Framing.HEADER, frame.size)
        if (total == 1) return body

        val p = partials.getOrPut(id) { Partial(total, t) }
        if (p.total != total) {
            partials.remove(id)
            return null
        }
        if (p.parts[seq] == null) {
            p.parts[seq] = body
            p.count++
        }
        if (p.count < total) return null
        partials.remove(id)
        val out = ByteArray(p.parts.sumOf { it!!.size })
        var off = 0
        for (part in p.parts) {
            part!!.copyInto(out, off)
            off += part.size
        }
        return out
    }
}
