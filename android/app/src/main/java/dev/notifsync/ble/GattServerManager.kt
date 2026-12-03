package dev.notifsync.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import dev.notifsync.proto.Framing
import dev.notifsync.proto.Gatt
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.proto.Reassembler
import dev.notifsync.sync.PeerAuth
import dev.notifsync.sync.SyncEngine
import org.json.JSONObject

/**
 * Peripheral tarafı: GATT servisini açar ve reklam yapar.
 * iPhone ve (deviceId'si küçük olan) diğer Android buraya bağlanır.
 * İzinler BleSyncService'te kontrol edilir.
 */
@SuppressLint("MissingPermission")
class GattServerManager(private val context: Context) {
    private val handler = SyncEngine.handler
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private lateinit var tx: BluetoothGattCharacteristic
    private val links = HashMap<String, ServerLink>() // adres -> bağlantı
    private var advertising = false

    fun start() = handler.post {
        if (server != null) return@post
        val s = manager.openGattServer(context, callback) ?: run {
            Log.w(TAG, "GATT server açılamadı")
            return@post
        }
        server = s
        s.addService(buildService())
    }

    fun stop() = handler.post {
        stopAdvertising()
        links.values.forEach {
            it.alive = false
            SyncEngine.linkDown(it)
        }
        links.clear()
        server?.close()
        server = null
    }

    private fun buildService(): BluetoothGattService {
        val service = BluetoothGattService(Gatt.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        tx = BluetoothGattCharacteristic(
            Gatt.TX,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
        )
        // CCCD şifreli: ilk abonelikte eşleştirme zorunlu olur.
        tx.addDescriptor(
            BluetoothGattDescriptor(
                Gatt.CCCD,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED,
            )
        )
        val rx = BluetoothGattCharacteristic(
            Gatt.RX,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
        )
        val info = BluetoothGattCharacteristic(
            Gatt.INFO,
            BluetoothGattCharacteristic.PROPERTY_READ,
            // Cihaz adı eşleşmemiş cihazlara gösterilmez.
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED,
        )
        service.addCharacteristic(tx)
        service.addCharacteristic(rx)
        service.addCharacteristic(info)
        return service
    }

    private fun infoBytes(): ByteArray = JSONObject()
        .put("id", SyncEngine.deviceId)
        .put("name", SyncEngine.prefs.deviceName)
        .put("platform", "android")
        .toString().toByteArray(Charsets.UTF_8)

    // ---- Reklam ----

    private fun startAdvertising() {
        val adv = manager.adapter?.bluetoothLeAdvertiser ?: return
        if (advertising) return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(Gatt.SERVICE))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(ParcelUuid(Gatt.SERVICE), hexToBytes(SyncEngine.deviceId))
            .build()
        try {
            adv.startAdvertising(settings, data, scanResponse, advertiseCallback)
            advertising = true
        } catch (e: Exception) {
            Log.w(TAG, "reklam başlatılamadı", e)
        }
    }

    private fun stopAdvertising() {
        if (!advertising) return
        advertising = false
        runCatching { manager.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
    }

    /** Bazı cihazlar bağlantı kurulunca reklamı durdurur; her bağlantı değişiminde yeniden başlat. */
    private fun restartAdvertising() {
        stopAdvertising()
        handler.postDelayed({ if (server != null) startAdvertising() }, 300)
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            Log.i(TAG, "reklam başladı")
        }

        override fun onStartFailure(errorCode: Int) {
            Log.w(TAG, "reklam hatası: $errorCode")
            handler.post {
                advertising = false
                if (errorCode != ADVERTISE_FAILED_ALREADY_STARTED) {
                    handler.postDelayed({ if (server != null) startAdvertising() }, 10_000)
                } else {
                    advertising = true
                }
            }
        }
    }

    // ---- GATT callback'leri (binder thread'den gelir, handler'a aktarılır) ----

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            handler.post {
                if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising()
                else Log.w(TAG, "servis eklenemedi: $status")
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            handler.post {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    Log.i(TAG, "central bağlandı: ${device.address}")
                    links.getOrPut(device.address) { ServerLink(device) }
                    // Reklam yeniden başlatılmaz: yeni adres, iPhone'un aynı cihaza ikinci kez bağlanmasına yol açar.
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    // Bazı yığınlar, reddedilen ikinci bir bağlantının kopuşunu asıl bağlantıya bildirir.
                    // Bir saniye sonra bağlantı listesinden doğrula.
                    handler.postDelayed({ confirmDisconnect(device) }, 1000)
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            handler.post { links[device.address]?.mtu = mtu }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            handler.post {
                val value = if (characteristic.uuid == Gatt.INFO) infoBytes() else ByteArray(0)
                respondRead(device, requestId, offset, value)
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
        ) {
            handler.post {
                val subscribed = links[device.address]?.subscribed == true
                val value = if (subscribed) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                respondRead(device, requestId, offset, value)
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            handler.post {
                val link = links.getOrPut(device.address) { ServerLink(device) }
                if (descriptor.uuid == Gatt.CCCD) {
                    link.subscribed = value != null &&
                        (value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
                            value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE))
                    link.kick()
                }
                if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            handler.post {
                if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                if (characteristic.uuid != Gatt.RX || value == null) return@post
                links.getOrPut(device.address) { ServerLink(device) }.onFrame(value)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            handler.post { links[device.address]?.onSent() }
        }
    }

    private fun confirmDisconnect(device: BluetoothDevice) {
        val stillConnected = runCatching {
            manager.getConnectedDevices(BluetoothProfile.GATT_SERVER).any { it.address == device.address }
        }.getOrDefault(false)
        if (stillConnected) {
            Log.w(TAG, "kopma bildirildi ama bağlantı sürüyor: ${device.address}")
            return
        }
        Log.i(TAG, "central ayrıldı: ${device.address}")
        links.remove(device.address)?.let {
            it.alive = false
            SyncEngine.linkDown(it)
        }
        // Bağlı kimse kalmadıysa reklamın açık olduğundan emin ol.
        if (links.isEmpty()) restartAdvertising()
    }

    private fun respondRead(device: BluetoothDevice, requestId: Int, offset: Int, value: ByteArray) {
        if (offset > value.size) {
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
        } else {
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value.copyOfRange(offset, value.size))
        }
    }

    /** Bize bağlanan bir central (iPhone ya da diğer Android). */
    private inner class ServerLink(val device: BluetoothDevice) : Link {
        var mtu = 23
        var subscribed = false
        var peerId: String? = null
        var alive = true
        private var retries = 0
        private val reassembler = Reassembler()
        private val queue = ArrayDeque<ByteArray>()
        private var busy = false

        fun onFrame(frame: ByteArray) {
            val payload = reassembler.feed(frame) ?: return
            val msg = Msg.parse(payload) ?: return
            // RX şifreli: buraya sadece kullanıcının eşleştirdiği cihazlar yazabilir.
            if (msg.type == MsgType.AUTH) return answerAuth(msg)
            if (msg.type == MsgType.PAIR) {
                val central = msg.src ?: return
                if (!PeerAuth.isKey(msg.data)) return
                PeerAuth.save(context, central, msg.data!!)
                Log.i(TAG, "eş anahtarı kaydedildi: $central")
                return
            }
            if (msg.type == MsgType.HELLO) {
                val id = msg.src ?: return
                // Hello ancak abonelikten sonra gelir; Android durumu kaybetmiş olsa bile bağlantıyı yeniden kurar.
                subscribed = true
                kick()
                if (peerId == id) return // periyodik hello: bağlantı zaten kayıtlı
                peerId = id
                SyncEngine.linkUp(id, msg.name ?: "?", msg.platform ?: "?", this)
            } else {
                SyncEngine.onMessage(this, peerId, msg)
            }
        }

        /** Central'ın gönderdiği sayıyı ortak anahtarla imzala: gerçek cihaz olduğumuzu kanıtlar. */
        private fun answerAuth(msg: Msg) {
            val central = msg.src ?: return
            val nonce = msg.data?.takeIf { PeerAuth.isNonce(it) } ?: return
            val key = PeerAuth.key(context, central)
            val proof = key?.let { PeerAuth.proof(it, nonce, SyncEngine.deviceId, central) }
            Log.i(TAG, "doğrulama isteği: $central (${if (key == null) "anahtar yok" else "anahtar var"})")
            send(
                Msg(
                    type = MsgType.AUTH, src = SyncEngine.deviceId, key = central, data = proof,
                    state = if (proof == null) PeerAuth.NO_KEY else PeerAuth.OK,
                ).toBytes()
            )
        }

        override fun send(payload: ByteArray) {
            handler.post {
                queue.addAll(Framing.split(payload, mtu - 3))
                pump()
            }
        }

        fun kick() = pump()

        fun onSent() {
            busy = false
            pump()
        }

        private fun pump() {
            val s = server ?: return
            if (!alive || busy || !subscribed) return
            val frame = queue.removeFirstOrNull() ?: return
            busy = true
            val ok = if (Build.VERSION.SDK_INT >= 33) {
                s.notifyCharacteristicChanged(device, tx, false, frame) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                tx.value = frame
                @Suppress("DEPRECATION")
                s.notifyCharacteristicChanged(device, tx, false)
            }
            if (ok) {
                retries = 0
            } else if (++retries > 100) {
                Log.w(TAG, "gönderilemiyor, bağlantı kapatılıyor: ${device.address}")
                queue.clear()
                busy = false
                close()
            } else {
                // Yığın meşgul: kısa bir süre sonra tekrar dene.
                queue.addFirst(frame)
                busy = false
                handler.postDelayed({ pump() }, 50)
            }
        }

        override fun close() {
            handler.post { server?.cancelConnection(device) }
        }
    }

    companion object {
        private const val TAG = "GattServer"

        fun hexToBytes(hex: String): ByteArray =
            ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
