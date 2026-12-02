package dev.notifsync.sync

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import dev.notifsync.Prefs
import dev.notifsync.ble.Link
import dev.notifsync.data.Peer
import dev.notifsync.data.Store
import dev.notifsync.mirror.MirrorNotifier
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PeerStatus(val peer: Peer, val connected: Boolean, val pending: Int)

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

    private val links = HashMap<String, Link>()
    private val inFlight = HashMap<String, MutableSet<String>>()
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

    fun forgetPeer(peerId: String) = handler.post {
        links.remove(peerId)?.close()
        inFlight.remove(peerId)
        store.forgetPeer(peerId)
        publishStatus()
    }

    // ---- Bağlantı olayları (BLE katmanından) ----

    fun linkUp(peerId: String, name: String, platform: String, link: Link) = handler.post {
        Log.i(TAG, "bağlandı: $name ($platform) $peerId")
        val old = links.put(peerId, link)
        if (old != null && old !== link) old.close()
        inFlight[peerId] = mutableSetOf()
        store.upsertPeer(peerId, name, platform)
        flush(peerId)
        publishStatus()
    }

    fun linkDown(link: Link) = handler.post {
        val gone = links.filterValues { it === link }.keys
        gone.forEach {
            Log.i(TAG, "bağlantı koptu: $it")
            links.remove(it)
            inFlight.remove(it)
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
        for (p in store.pending(peerId)) {
            if (sent.add(p.msgId)) link.send(p.json.toByteArray(Charsets.UTF_8))
        }
    }

    private fun publishStatus() {
        _status.value = store.peers().map {
            PeerStatus(it, links.containsKey(it.id), store.pendingCount(it.id))
        }
    }
}
