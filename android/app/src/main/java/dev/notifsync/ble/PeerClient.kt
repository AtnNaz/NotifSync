package dev.notifsync.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import dev.notifsync.proto.Framing
import dev.notifsync.proto.Gatt
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.proto.Reassembler
import dev.notifsync.sync.PeerAuth
import dev.notifsync.sync.SyncEngine
import org.json.JSONObject

/**
 * Central tarafı (sadece Android ⇄ Android): deviceId'si bizden büyük olan Android'i bulur ve bağlanır.
 * Böylece iki Android arasında tek bir bağlantı olur.
 */
@SuppressLint("MissingPermission")
class PeerClient(private val context: Context) {
    private val handler = SyncEngine.handler
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var running = false
    private var scanning = false
    private var conn: Connection? = null
    /** Doğrulamayı geçemeyen eşler: bir süre yeniden bağlanılmaz (peerId → zaman). */
    private val blockedUntil = HashMap<String, Long>()
    private val warned = HashSet<String>()

    fun start() = handler.post {
        if (running) return@post
        running = true
        ContextCompat.registerReceiver(
            context, bondReceiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        startScan()
    }

    fun stop() = handler.post {
        if (!running) return@post
        running = false
        runCatching { context.unregisterReceiver(bondReceiver) }
        stopScan()
        conn?.teardown()
        conn = null
    }

    // ---- Tarama ----

    private fun startScan() {
        if (!running || scanning || conn != null) return
        val scanner = manager.adapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(Gatt.SERVICE)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        try {
            scanner.startScan(listOf(filter), settings, scanCallback)
            scanning = true
            Log.i(TAG, "tarama başladı")
        } catch (e: Exception) {
            Log.w(TAG, "tarama başlatılamadı", e)
            scheduleScan(30_000)
        }
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        runCatching { manager.adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
    }

    /** Android 30 saniyede 5'ten fazla tarama başlatmaya izin vermez; aralıklı dene. */
    private fun scheduleScan(delayMs: Long) {
        handler.postDelayed({ startScan() }, delayMs)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { onFound(result) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "tarama hatası: $errorCode")
            handler.post {
                scanning = false
                scheduleScan(30_000)
            }
        }
    }

    private fun onFound(result: ScanResult) {
        if (!running || conn != null) return
        val data = result.scanRecord?.getServiceData(ParcelUuid(Gatt.SERVICE)) ?: return
        val peerId = data.joinToString("") { "%02x".format(it) }
        // Sadece küçük deviceId bağlanır; diğer taraf bize bağlanmayı bekler.
        if (peerId <= SyncEngine.deviceId) return
        if ((blockedUntil[peerId] ?: 0) > System.currentTimeMillis()) return
        Log.i(TAG, "eş bulundu: $peerId ${result.device.address}")
        stopScan()
        conn = Connection(result.device, peerId).also { it.connect() }
    }

    private fun onConnectionEnded(c: Connection) {
        if (conn !== c) return
        conn = null
        scheduleScan(5_000)
    }

    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
            val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            handler.post {
                val c = conn ?: return@post
                if (device?.address == c.device.address && state == BluetoothDevice.BOND_BONDED) c.onBonded()
            }
        }
    }

    // ---- Tek bağlantı ----

    private inner class Connection(val device: BluetoothDevice, val peerId: String) : Link {
        private var gatt: BluetoothGatt? = null
        private var rx: BluetoothGattCharacteristic? = null
        private var tx: BluetoothGattCharacteristic? = null
        private var mtu = 23
        private var peerName = "?"
        private var up = false
        private var ended = false
        private var waitingBond = false
        private var authNonce: String? = null
        private val reassembler = Reassembler()
        private val queue = ArrayDeque<ByteArray>()
        private var busy = false
        private var retries = 0

        fun connect() {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            // Bağlantı 20 saniyede kurulamazsa vazgeç.
            handler.postDelayed({ if (!up && !waitingBond) teardown() }, 20_000)
        }

        fun teardown() {
            if (ended) return
            ended = true
            if (up) SyncEngine.linkDown(this)
            up = false
            gatt?.let {
                runCatching { it.disconnect() }
                runCatching { it.close() }
            }
            gatt = null
            onConnectionEnded(this)
        }

        fun onBonded() {
            if (!waitingBond) return
            waitingBond = false
            subscribe()
        }

        private fun subscribe() {
            val g = gatt ?: return
            val t = tx ?: return
            g.setCharacteristicNotification(t, true)
            val cccd = t.getDescriptor(Gatt.CCCD) ?: return teardown()
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }

        private fun onInfo(value: ByteArray) {
            runCatching { peerName = JSONObject(String(value, Charsets.UTF_8)).optString("name", "?") }
            subscribe()
        }

        private fun onSubscribed() {
            // Sahte bir cihaz şifreleme istemeyip eşleşmeden abone olmamıza izin verebilir.
            // Eşleşmemiş (kullanıcının onaylamadığı) cihaza hiçbir şey gönderme, ondan hiçbir şey alma.
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                Log.i(TAG, "eş eşleşmemiş, eşleştirme isteniyor: ${device.address}")
                waitingBond = true
                if (device.bondState == BluetoothDevice.BOND_NONE && !device.createBond()) return teardown()
                handler.postDelayed({ if (waitingBond) teardown() }, 60_000)
                return
            }
            if (authNonce != null) return // CCCD yeniden yazıldı; doğrulama zaten sürüyor
            // Karşı taraf gerçekten eşleştirdiğimiz cihaz mı: ortak anahtarla imzalamasını iste.
            val nonce = PeerAuth.newNonce()
            authNonce = nonce
            send(Msg(type = MsgType.AUTH, src = SyncEngine.deviceId, data = nonce).toBytes())
            handler.postDelayed({
                if (!up && !ended) {
                    Log.w(TAG, "doğrulama yanıtı gelmedi: $peerId")
                    teardown()
                }
            }, 15_000)
        }

        private fun onAuth(msg: Msg) {
            val nonce = authNonce ?: return
            val key = PeerAuth.key(context, peerId)
            when {
                msg.state == PeerAuth.OK && key != null && msg.src == peerId &&
                    PeerAuth.verify(key, nonce, peerId, SyncEngine.deviceId, msg.data) -> {
                    Log.i(TAG, "eş doğrulandı: $peerId")
                    goUp()
                }
                msg.state == PeerAuth.NO_KEY && key == null -> {
                    // İlk eşleşme: sistem eşleştirmesi (kullanıcı onayı) yapıldı; ortak anahtarı oluştur.
                    val newKey = PeerAuth.newKey()
                    PeerAuth.save(context, peerId, newKey)
                    send(Msg(type = MsgType.PAIR, src = SyncEngine.deviceId, data = newKey).toBytes())
                    Log.i(TAG, "eş anahtarı oluşturuldu: $peerId")
                    goUp()
                }
                else -> {
                    Log.w(TAG, "eş doğrulanamadı: $peerId (${msg.state})")
                    blockedUntil[peerId] = System.currentTimeMillis() + 10 * 60_000
                    if (warned.add(peerId)) PeerAuth.showFailure(context, peerId, peerName)
                    teardown()
                }
            }
        }

        private fun goUp() {
            up = true
            val hello = Msg(
                type = MsgType.HELLO, src = SyncEngine.deviceId,
                name = SyncEngine.prefs.deviceName, platform = "android",
            )
            send(hello.toBytes())
            SyncEngine.linkUp(peerId, peerName, "android", this)
        }

        private fun onFrame(frame: ByteArray) {
            val payload = reassembler.feed(frame) ?: return
            val msg = Msg.parse(payload) ?: return
            if (!up) {
                // Eşleşme ve doğrulama bitmeden sadece doğrulama yanıtı işlenir.
                if (msg.type == MsgType.AUTH) onAuth(msg)
                return
            }
            SyncEngine.onMessage(this, peerId, msg)
        }

        override fun send(payload: ByteArray) {
            handler.post {
                queue.addAll(Framing.split(payload, mtu - 3))
                pump()
            }
        }

        private fun pump() {
            if (ended || busy) return
            val g = gatt ?: return
            val c = rx ?: return
            val frame = queue.removeFirstOrNull() ?: return
            busy = true
            val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val ok = if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, frame, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.value = frame
                c.writeType = type
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
            if (ok) {
                retries = 0
            } else if (++retries > 100) {
                Log.w(TAG, "yazılamıyor, bağlantı kapatılıyor")
                teardown()
            } else {
                queue.addFirst(frame)
                busy = false
                handler.postDelayed({ pump() }, 50)
            }
        }

        override fun close() {
            handler.post { teardown() }
        }

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                handler.post {
                    if (ended) return@post
                    if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                        Log.i(TAG, "bağlandı: ${device.address}")
                        g.requestMtu(517)
                    } else {
                        Log.i(TAG, "ayrıldı: ${device.address} status=$status")
                        teardown()
                    }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
                handler.post {
                    if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
                    g.discoverServices()
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                handler.post {
                    val service = g.getService(Gatt.SERVICE)
                    if (status != BluetoothGatt.GATT_SUCCESS || service == null) return@post teardown()
                    tx = service.getCharacteristic(Gatt.TX)
                    rx = service.getCharacteristic(Gatt.RX)
                    val info = service.getCharacteristic(Gatt.INFO)
                    if (tx == null || rx == null || info == null) return@post teardown()
                    if (!g.readCharacteristic(info)) subscribe()
                }
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int,
            ) {
                handler.post { if (status == BluetoothGatt.GATT_SUCCESS) onInfo(value) else subscribe() }
            }

            @Deprecated("API < 33")
            override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (Build.VERSION.SDK_INT >= 33) return
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: ByteArray(0)
                handler.post { if (status == BluetoothGatt.GATT_SUCCESS) onInfo(value) else subscribe() }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                handler.post {
                    when (status) {
                        BluetoothGatt.GATT_SUCCESS -> onSubscribed()
                        BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION,
                        BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION, 137 -> {
                            // Eşleşme gerekiyor: sistem eşleştirme penceresini açar, bitince tekrar abone olunur.
                            Log.i(TAG, "eşleştirme isteniyor")
                            waitingBond = true
                            if (device.bondState == BluetoothDevice.BOND_BONDED) onBonded()
                            else if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond()
                            handler.postDelayed({ if (waitingBond) teardown() }, 60_000)
                        }
                        else -> teardown()
                    }
                }
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray,
            ) {
                handler.post { onFrame(value) }
            }

            @Deprecated("API < 33")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT >= 33) return
                @Suppress("DEPRECATION")
                val value = characteristic.value?.copyOf() ?: return
                handler.post { onFrame(value) }
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                handler.post {
                    busy = false
                    pump()
                }
            }
        }
    }

    companion object {
        private const val TAG = "PeerClient"
    }
}
