package dev.notifsync.sync

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import dev.notifsync.Prefs
import android.service.notification.StatusBarNotification
import dev.notifsync.ble.Link
import dev.notifsync.call.CallAlert
import dev.notifsync.call.CallRelay
import dev.notifsync.data.Peer
import dev.notifsync.data.Store
import dev.notifsync.device.BatteryAlert
import dev.notifsync.device.BatteryMonitor
import dev.notifsync.device.Ringer
import dev.notifsync.mirror.Icons
import dev.notifsync.sms.SmsSender
import dev.notifsync.wifi.WifiAlert
import dev.notifsync.wifi.WifiShare
import dev.notifsync.proto.BatteryState
import dev.notifsync.proto.CallCommand
import dev.notifsync.mirror.MirrorNotifier
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PeerStatus(
    val peer: Peer,
    val connected: Boolean,
    val pending: Int,
    /** Son bilinen pil yüzdesi ve şarj durumu (sadece bağlıyken güncel). */
    val battery: Int? = null,
    val charging: Boolean = false,
)

/**
 * Uygulamanın merkezi: yerel bildirimleri kuyruğa alır, bağlı eşlere gönderir,
 * gelen mesajları işler. Tüm durum tek bir thread'de ([handler]) değişir.
 */
object SyncEngine {
    private const val TAG = "SyncEngine"

    val handler: Handler = Handler(HandlerThread("notifsync").apply { start() }.looper)

    lateinit var prefs: Prefs
        private set
    private lateinit var store: Store
    private lateinit var mirror: MirrorNotifier

    /** Yerel bildirimi iptal etmek için (silme senkronu). NotificationListenerService kaydeder. */
    @Volatile
    var cancelLocal: ((key: String) -> Unit)? = null

    /** Bu cihazdaki etkin bildirimler (arama hoparlör düğmesi için). NotificationListenerService kaydeder. */
    @Volatile
    var activeNotifications: (() -> List<StatusBarNotification>)? = null

    /** Bu cihazdaki bildirime cevap yazar (key, metin) → başarılı mı. NotificationListenerService kaydeder. */
    @Volatile
    var replyLocal: ((key: String, text: String) -> Boolean)? = null

    /** Bu cihazda çalan alarmı/sayacı saat uygulamasının "Durdur/Kapat" düğmesiyle susturur. */
    @Volatile
    var stopLocalAlarm: ((key: String) -> Boolean)? = null

    private lateinit var appContext: Context

    private val links = HashMap<String, Link>()
    private val inFlight = HashMap<String, MutableSet<String>>()
    /** Bu bağlantıda simgesi gönderilmiş paketler (eş başına). */
    private val iconSent = HashMap<String, MutableSet<String>>()
    private val batteries = HashMap<String, Msg>()
    private val seen = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 2000
    }

    private val _status = MutableStateFlow<List<PeerStatus>>(emptyList())
    val status: StateFlow<List<PeerStatus>> = _status

    private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        appContext = app
        prefs = Prefs(app)
        store = Store(app)
        mirror = MirrorNotifier(app)
        handler.post {
            store.prune()
            publishStatus()
        }
    }

    val deviceId: String get() = prefs.deviceId

    private val _language = MutableStateFlow("")
    /** Dil değişince artar; servis bildirimi bunu dinler. */
    val language: StateFlow<String> = _language

    fun setLanguage(lang: String) {
        prefs.language = lang
        mirror.updateChannel()
        CallAlert.updateChannel(appContext)
        _language.value = lang
    }

    // ---- Yerel olaylar ----

    /** Bu cihazda yakalanan bildirim/silme: bilinen tüm eşlerin kuyruğuna. */
    fun publishLocal(msg: Msg) = handler.post {
        val peers = store.peers()
        for (p in peers) store.enqueue(p.id, msg, inFlight[p.id].orEmpty())
        store.prune()
        peers.forEach { flush(it.id) }
        publishStatus()
    }

    /** Sadece tek bir eşe giden mesaj (dismiss). */
    fun sendTo(peerId: String, msg: Msg) = handler.post {
        if (store.peers().none { it.id == peerId }) return@post
        store.enqueue(peerId, msg, inFlight[peerId].orEmpty())
        flush(peerId)
        publishStatus()
    }

    /** Kuyruğa alınmadan, o an bağlı tüm eşlere (arama durumu gibi bayatlayan mesajlar). */
    fun broadcastLive(msg: Msg) = handler.post {
        val bytes = msg.toBytes()
        links.values.forEach { it.send(bytes) }
    }

    /** Kuyruğa alınmadan tek bir eşe; bağlı değilse mesaj düşer. */
    fun sendLive(peerId: String, msg: Msg) = handler.post {
        links[peerId]?.send(msg.toBytes())
    }

    /** "Telefonumu bul": bağlı bir eşi çaldır ya da sustur. */
    fun ring(peerId: String, start: Boolean) = sendLive(
        peerId,
        Msg(
            type = MsgType.RING, id = Msg.newId(), src = deviceId, srcName = prefs.deviceName,
            action = if (start) "start" else "stop",
        ),
    )

    /** Bağlı telefondan Wi‑Fi adını ve şifresini iste. */
    fun requestWifi(peerId: String) = sendLive(peerId, Msg(type = MsgType.WIFI_REQ, id = Msg.newId(), src = deviceId))

    /** Bağlı Android telefon bu numarayı arar ve hoparlöre alır. */
    fun dial(peerId: String, number: String) = sendLive(
        peerId,
        Msg(
            type = MsgType.CALL_ACTION, id = Msg.newId(), src = deviceId, key = Msg.newId(),
            action = CallCommand.DIAL, text = number,
        ),
    )

    fun cancelMirror(src: String, key: String) = mirror.cancel(src, key)

    fun cancelMirrorTag(tag: String) = mirror.cancelTag(tag)

    fun forgetPeer(peerId: String) = handler.post {
        links.remove(peerId)?.close()
        inFlight.remove(peerId)
        store.forgetPeer(peerId)
        PeerAuth.forget(appContext, peerId)
        publishStatus()
    }

    // ---- Bağlantı olayları (BLE katmanından) ----

    fun linkUp(peerId: String, name: String, platform: String, link: Link) = handler.post {
        Log.i(TAG, "bağlandı: $name ($platform) $peerId")
        val old = links.put(peerId, link)
        if (old != null && old !== link) old.close()
        inFlight[peerId] = mutableSetOf()
        iconSent[peerId] = mutableSetOf()
        store.upsertPeer(peerId, name, platform)
        BatteryMonitor.snapshot()?.let { link.send(it.toBytes()) }
        flush(peerId)
        publishStatus()
    }

    fun linkDown(link: Link) = handler.post {
        val gone = links.filterValues { it === link }.keys
        gone.forEach {
            Log.i(TAG, "bağlantı koptu: $it")
            links.remove(it)
            inFlight.remove(it)
            iconSent.remove(it)
        }
        if (gone.isNotEmpty()) publishStatus()
    }

    /** [peerId] null ise bağlantı henüz hello göndermedi demektir. */
    fun onMessage(link: Link, peerId: String?, msg: Msg) = handler.post {
        when (msg.type) {
            MsgType.NOTIF -> {
                if (firstTime(msg)) mirror.show(msg)
                ack(link, msg)
            }
            MsgType.REMOVE -> {
                if (firstTime(msg) && msg.src != null && msg.key != null) mirror.cancel(msg.src, msg.key)
                ack(link, msg)
            }
            MsgType.DISMISS -> {
                if (firstTime(msg) && msg.key != null && prefs.syncDismiss) cancelLocal?.invoke(msg.key)
                ack(link, msg)
            }
            MsgType.ICON -> Icons.store(appContext, msg)
            MsgType.BATTERY -> {
                val peer = peerId ?: msg.src ?: return@post
                batteries[peer] = msg
                if (msg.action != null) BatteryAlert.show(appContext, msg)
                publishStatus()
            }
            MsgType.WIFI_REQ -> {
                if (firstTime(msg)) WifiShare.onRequest(msg)
            }
            MsgType.WIFI -> {
                if (firstTime(msg)) WifiAlert.show(appContext, msg)
            }
            MsgType.ALARM -> {
                if (!firstTime(msg) || !prefs.relayAlarms) return@post
                if (msg.state == "stop") Ringer.stop(appContext)
                else Ringer.startAlarm(
                    appContext,
                    listOfNotNull(msg.srcName, msg.title ?: msg.appName).joinToString(": "),
                    msg.text,
                )
            }
            MsgType.SMS -> {
                if (firstTime(msg)) SmsSender.send(appContext, msg)
            }
            MsgType.RING -> {
                if (!firstTime(msg)) return@post
                if (msg.action == "stop") Ringer.stop(appContext) else Ringer.start(appContext, msg.srcName)
            }
            MsgType.MISSED -> {
                if (firstTime(msg) && prefs.relayCalls) mirror.showMissed(msg)
                ack(link, msg)
            }
            MsgType.REPLY -> {
                if (firstTime(msg) && msg.key != null && !msg.text.isNullOrBlank()) {
                    val ok = replyLocal?.invoke(msg.key, msg.text) ?: false
                    Log.i(TAG, if (ok) "cevap gönderildi" else "cevap gönderilemedi: bildirim bulunamadı")
                }
                ack(link, msg)
            }
            MsgType.CALL -> {
                if (firstTime(msg) && prefs.relayCalls) CallAlert.onCall(appContext, msg)
            }
            MsgType.CALL_ACTION -> {
                if (!firstTime(msg)) return@post
                if (msg.action == CallCommand.STOP_ALARM) {
                    val ok = msg.key?.let { stopLocalAlarm?.invoke(it) } ?: false
                    Log.i(TAG, if (ok) "alarm uzaktan susturuldu" else "alarm susturulamadı")
                } else {
                    CallRelay.onAction(msg)
                }
            }
            MsgType.ACK -> {
                val id = msg.id ?: return@post
                val peer = peerId ?: return@post
                store.ack(peer, id)
                inFlight[peer]?.remove(id)
                publishStatus()
            }
        }
    }

    // ---- İç ----

    private fun firstTime(msg: Msg): Boolean {
        val k = "${msg.src}|${msg.id}"
        if (seen.containsKey(k)) return false
        seen[k] = Unit
        return true
    }

    private fun ack(link: Link, msg: Msg) {
        val id = msg.id ?: return
        link.send(Msg(type = MsgType.ACK, id = id).toBytes())
    }

    private fun flush(peerId: String) {
        val link = links[peerId] ?: return
        val sent = inFlight.getOrPut(peerId) { mutableSetOf() }
        val icons = iconSent.getOrPut(peerId) { mutableSetOf() }
        for (p in store.pending(peerId)) {
            if (!sent.add(p.msgId)) continue
            val bytes = p.json.toByteArray(Charsets.UTF_8)
            // Simge, aynı bağlantıda bildirimden önce gider (sıra korunur).
            val pkg = Msg.parse(bytes)?.takeIf { it.type == MsgType.NOTIF }?.pkg
            if (pkg != null && icons.add(pkg)) Icons.messageFor(appContext, pkg)?.let { link.send(it.toBytes()) }
            link.send(bytes)
        }
    }

    private fun publishStatus() {
        _status.value = store.peers().map {
            val connected = links.containsKey(it.id)
            val b = batteries[it.id]?.takeIf { connected }
            PeerStatus(
                it, connected, store.pendingCount(it.id),
                battery = b?.level, charging = b?.state == BatteryState.CHARGING || b?.state == BatteryState.FULL,
            )
        }
    }
}
