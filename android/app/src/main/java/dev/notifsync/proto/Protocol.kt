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
    /** Arama durumu (kaynak → herkes, kuyruğa alınmaz): state = ringing / answered / ended. */
    const val CALL = "call"
    /** Arama komutu (alıcı → kaynak, kuyruğa alınmaz): action = answer / reject. */
    const val CALL_ACTION = "callaction"
    /** Uygulama simgesi (kaynak → alıcı, bağlantı başına bir kez, kuyruğa alınmaz): pkg, data (base64 PNG). */
    const val ICON = "icon"
    /** Cevapsız arama (kuyruğa alınır, ack'lenir): title = ad, text = numara. */
    const val MISSED = "missed"
    /** Bildirime cevap (alıcı → kaynak, kuyruğa alınır, ack'lenir): key = kaynaktaki bildirim, text = cevap. */
    const val REPLY = "reply"
    /** Pil durumu (kaynak → bağlı herkes, kuyruğa alınmaz): level, state = charging/discharging/full, action = low/full. */
    const val BATTERY = "battery"
    /** Telefonumu bul (alıcı → hedef, kuyruğa alınmaz): action = start / stop. */
    const val RING = "ring"
    /** Yeni SMS gönder (iPhone → telefon, kuyruğa alınmaz): title = numara, text = mesaj. */
    const val SMS = "sms"
    /** SMS sonucu (telefon → gönderen): key = sms id, state = sent / failed, title = numara. */
    const val SMS_RESULT = "smsresult"
    /** Alarm / sayaç çalıyor (kaynak → bağlı herkes, kuyruğa alınmaz): key, title, text, state = start / stop. */
    const val ALARM = "alarm"
    /** Wi‑Fi bilgisi isteği (alıcı → telefon, kuyruğa alınmaz). */
    const val WIFI_REQ = "wifireq"
    /** Wi‑Fi bilgisi (telefon → isteyen/herkes): title = SSID, text = şifre, state = ok / noroot / nowifi. */
    const val WIFI = "wifi"
    /**
     * Doğrulama (bkz. PeerAuth). central → server: data = nonce. server → central: key = central id,
     * data = kanıt, state = ok / nokey. Doğrulama bitmeden central başka mesaj göndermez ve almaz.
     */
    const val AUTH = "auth"
    /** İlk eşleşmede ortak anahtar (central → server, şifreli RX): data = 64 hex. */
    const val PAIR = "pair"
}

object BatteryState {
    const val CHARGING = "charging"
    const val DISCHARGING = "discharging"
    const val FULL = "full"
    /** action: bu mesaj bir uyarı da taşıyor. */
    const val ALERT_LOW = "low"
    const val ALERT_FULL = "full"
}

/** notif mesajında action = REPLYABLE ise bildirime cevap yazılabilir. */
const val REPLYABLE = "reply"

object CallState {
    const val RINGING = "ringing"
    const val ANSWERED = "answered"
    const val ENDED = "ended"
}

object CallCommand {
    const val ANSWER = "answer"
    const val REJECT = "reject"
    /** Cevapsız aramayı geri ara: text = numara. */
    const val DIAL = "dial"
    /** Telefonda çalan alarmı/sayacı sustur: key = alarm bildiriminin anahtarı. */
    const val STOP_ALARM = "stopalarm"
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
    val state: String? = null,
    val action: String? = null,
    val data: String? = null,
    val level: Int? = null,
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
        state?.let { o.put("state", it) }
        action?.let { o.put("action", it) }
        data?.let { o.put("data", it) }
        level?.let { o.put("level", it) }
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
                state = o.str("state"),
                action = o.str("action"),
                data = o.str("data"),
                level = if (o.has("level")) o.getInt("level") else null,
            )
        } catch (e: Exception) {
            null
        }

        private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null

        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
    }
}
