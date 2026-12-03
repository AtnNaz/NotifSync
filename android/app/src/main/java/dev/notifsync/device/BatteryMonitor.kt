package dev.notifsync.device

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.notifsync.R
import dev.notifsync.proto.BatteryState
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.SyncEngine

/**
 * Bu cihazın pil durumunu bağlı cihazlara gönderir: her %5 değişimde ve şarja takılıp çıkarılınca.
 * %15'e düşünce ve şarj dolunca, döngü başına bir kez uyarı taşır.
 */
object BatteryMonitor {
    private const val STEP = 5
    private const val LOW = 15
    private const val LOW_RESET = 20

    private var registered = false
    private var lastSent: Msg? = null
    private var lowAlerted = false
    private var fullAlerted = false

    fun start(context: Context) {
        if (registered) return
        registered = true
        ContextCompat.registerReceiver(
            context.applicationContext, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun stop(context: Context) {
        if (!registered) return
        registered = false
        runCatching { context.applicationContext.unregisterReceiver(receiver) }
    }

    /** Yeni bağlanan cihaza gönderilecek son durum (uyarısız). */
    fun snapshot(): Msg? = lastSent?.copy(id = Msg.newId(), action = null)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val percent = level * 100 / scale
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val state = when {
                plugged && (status == BatteryManager.BATTERY_STATUS_FULL || percent >= 100) -> BatteryState.FULL
                plugged -> BatteryState.CHARGING
                else -> BatteryState.DISCHARGING
            }
            SyncEngine.handler.post { onBattery(percent, state) }
        }
    }

    private fun onBattery(percent: Int, state: String) {
        var alert: String? = null
        if (state == BatteryState.DISCHARGING) {
            fullAlerted = false
            if (percent <= LOW && !lowAlerted) {
                lowAlerted = true
                alert = BatteryState.ALERT_LOW
            }
        } else {
            if (percent >= LOW_RESET) lowAlerted = false
            if (state == BatteryState.FULL && !fullAlerted) {
                fullAlerted = true
                alert = BatteryState.ALERT_FULL
            }
        }
        val last = lastSent
        val changed = last == null || last.state != state || kotlin.math.abs((last.level ?: 0) - percent) >= STEP
        if (!changed && alert == null) return
        val msg = Msg(
            type = MsgType.BATTERY, id = Msg.newId(), src = SyncEngine.deviceId,
            srcName = SyncEngine.prefs.deviceName, level = percent, state = state, action = alert,
        )
        lastSent = msg
        SyncEngine.broadcastLive(msg)
    }
}

/** Başka cihazdan gelen "pil azaldı" / "şarj doldu" uyarısını gösterir. */
object BatteryAlert {
    private const val CHANNEL = "battery"

    // POST_NOTIFICATIONS yoksa notify SecurityException atar; runCatching ile yutulur.
    @android.annotation.SuppressLint("MissingPermission")
    fun show(context: Context, msg: Msg) {
        val src = msg.src ?: return
        val s = SyncEngine.prefs.strings
        val name = msg.srcName ?: "?"
        val text = when (msg.action) {
            BatteryState.ALERT_LOW -> s.batteryLow.format(name, msg.level ?: 0)
            BatteryState.ALERT_FULL -> s.batteryFull.format(name)
            else -> return
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, s.batteryChannel, NotificationManager.IMPORTANCE_DEFAULT)
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(text)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify("battery|$src", 3001, n) }
    }
}
