package dev.notifsync.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MsgTest {
    @Test
    fun roundTrip() {
        val m = Msg(
            type = MsgType.NOTIF, id = "abc", src = "0011223344556677", srcName = "Telefon",
            key = "0|com.whatsapp|1|null|10", pkg = "com.whatsapp", appName = "WhatsApp",
            title = "Ayşe", text = "Akşam görüşelim mi? 🙂", ts = 1_733_140_000_000,
        )
        assertEquals(m, Msg.parse(m.toBytes()))
    }

    @Test
    fun nullFieldsAreOmitted() {
        val json = Msg(type = MsgType.ACK, id = "x").toJson()
        assertEquals(false, json.contains("title"))
    }

    @Test
    fun rejectsOtherVersionsAndGarbage() {
        assertNull(Msg.parse("""{"v":2,"type":"ack","id":"x"}""".toByteArray()))
        assertNull(Msg.parse("not json".toByteArray()))
    }
}
