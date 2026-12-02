package dev.notifsync.proto

import org.json.JSONObject
import java.util.UUID

/** GATT kimlikleri. docs/protocol.md ile aynı olmalı. */
object Gatt {
    val SERVICE: UUID = UUID.fromString("7a1e0001-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    val TX: UUID = UUID.fromString("7a1e0002-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    val RX: UUID = UUID.fromString("7a1e0003-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    val INFO: UUID = UUID.fromString("7a1e0004-5c3b-4f8e-9d2a-6b1c0e4f9a10")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

object MsgType {
    const val HELLO = "hello"
    const val NOTIF = "notif"
    const val REMOVE = "remove"
    const val DISMISS = "dismiss"
    const val ACK = "ack"
}

/** Kablodaki tek mesaj tipi; kullanılmayan alanlar null kalır ve JSON'a yazılmaz. */
data class Msg(
    val type: String,
    val id: String? = null,
    val src: String? = null,
    val srcName: String? = null,
    val key: String? = null,
    val pkg: String? = null,
    val appName: String? = null,
    val title: String? = null,
    val text: String? = null,
    val ts: Long? = null,
    val name: String? = null,
    val platform: String? = null,
) {
    fun toJson(): String {
        val o = JSONObject()
        o.put("v", VERSION)
        o.put("type", type)
        id?.let { o.put("id", it) }
        src?.let { o.put("src", it) }
        srcName?.let { o.put("srcName", it) }
        key?.let { o.put("key", it) }
        pkg?.let { o.put("pkg", it) }
        appName?.let { o.put("appName", it) }
        title?.let { o.put("title", it) }
        text?.let { o.put("text", it) }
        ts?.let { o.put("ts", it) }
        name?.let { o.put("name", it) }
        platform?.let { o.put("platform", it) }
        return o.toString()
    }

    fun toBytes(): ByteArray = toJson().toByteArray(Charsets.UTF_8)

    companion object {
        const val VERSION = 1

        /** Geçersiz ya da farklı sürüm mesajlar için null döner. */
        fun parse(bytes: ByteArray): Msg? = try {
            val o = JSONObject(String(bytes, Charsets.UTF_8))
            if (o.optInt("v", -1) != VERSION) null
            else Msg(
                type = o.getString("type"),
                id = o.str("id"),
                src = o.str("src"),
                srcName = o.str("srcName"),
                key = o.str("key"),
                pkg = o.str("pkg"),
                appName = o.str("appName"),
                title = o.str("title"),
                text = o.str("text"),
                ts = if (o.has("ts")) o.getLong("ts") else null,
                name = o.str("name"),
                platform = o.str("platform"),
            )
        } catch (e: Exception) {
            null
        }

        private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null

        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
    }
}
