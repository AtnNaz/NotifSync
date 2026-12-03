package dev.notifsync.ble

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.notifsync.R
import dev.notifsync.call.CallRelay
import dev.notifsync.device.BatteryMonitor
import dev.notifsync.sync.SyncEngine
import dev.notifsync.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** BLE'yi arka planda ayakta tutan ön plan servisi. */
class BleSyncService : Service() {
    private var server: GattServerManager? = null
    private var client: PeerClient? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SyncEngine.init(this)
        createChannel()
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildStatus(0),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
        )
        ContextCompat.registerReceiver(
            this, btStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        scope.launch {
            SyncEngine.status.combine(SyncEngine.language) { list, _ -> list }.collectLatest { list ->
                createChannel()
                val connected = list.count { it.connected }
                getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildStatus(connected))
            }
        }
        startBle()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startBle()
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(btStateReceiver) }
        CallRelay.stop()
        BatteryMonitor.stop(this)
        stopBle()
        super.onDestroy()
    }

    private fun startBle() {
        if (!hasBlePermissions(this)) {
            Log.w(TAG, "Bluetooth izinleri yok")
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        if (adapter == null || !adapter.isEnabled) return
        CallRelay.start(this)
        BatteryMonitor.start(this)
        if (server == null) server = GattServerManager(this).also { it.start() }
        if (client == null) client = PeerClient(this).also { it.start() }
    }

    private fun stopBle() {
        server?.stop(); server = null
        client?.stop(); client = null
    }

    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> startBle()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> stopBle()
            }
        }
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, SyncEngine.prefs.strings.serviceChannel, NotificationManager.IMPORTANCE_MIN)
        )
    }

    private fun buildStatus(connected: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val s = SyncEngine.prefs.strings
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(s.serviceRunning)
            .setContentText(if (connected == 0) s.noneConnected else s.nConnected.format(connected))
            .setOngoing(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    companion object {
        private const val TAG = "BleSyncService"
        private const val CHANNEL = "service"
        private const val NOTIF_ID = 1001

        fun blePermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        fun hasBlePermissions(context: Context) = blePermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        fun start(context: Context) {
            if (!hasBlePermissions(context)) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, BleSyncService::class.java))
            } catch (e: Exception) {
                // Android 12+ arka plandan başlatmayı engelleyebilir; uygulama açılınca tekrar denenir.
                Log.w(TAG, "servis başlatılamadı", e)
            }
        }
    }
}

/** Açılışta ve güncellemeden sonra servisi başlatır. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> BleSyncService.start(context)
        }
    }
}
