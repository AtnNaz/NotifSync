package dev.notifsync.device

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.notifsync.R
import dev.notifsync.sync.SyncEngine

/**
 * "Telefonumu bul": cihazı sessizdeyken bile alarm sesiyle en yüksek seste 30 saniye çaldırır.
 * Alarm ses akışı kullanılır; çoğu cihazda sessiz mod ve Rahatsız Etmeyin alarmları engellemez.
 */
object Ringer {
    private const val TAG = "Ringer"
    private const val CHANNEL = "find"
    private const val NOTIF_ID = 4001
    private const val DURATION_MS = 30_000L
    private const val ALARM_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var savedVolume: Int? = null

    /** Telefonumu bul. */
    fun start(context: Context, fromName: String?) =
        start(context, SyncEngine.prefs.strings.findTitle, fromName?.let { SyncEngine.prefs.strings.findFrom.format(it) }, DURATION_MS)

    /** Başka cihazda çalan alarm / sayaç. */
    fun startAlarm(context: Context, title: String, text: String?) = start(context, title, text, ALARM_MS)

    private fun start(context: Context, title: String, text: String?, durationMs: Long) = main.post {
        val app = context.applicationContext
        if (player != null) return@post
        val am = app.getSystemService(AudioManager::class.java)
        savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }

        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                setDataSource(app, uri)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { Log.w(TAG, "çalınamadı", it) }.getOrNull()

        vibrator(app)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400), 0))
        showNotification(app, title, text)
        main.postDelayed({ stop(app) }, durationMs)
        Log.i(TAG, "çalıyor")
    }

    fun stop(context: Context) = main.post {
        val app = context.applicationContext
        main.removeCallbacksAndMessages(null)
        player?.let { runCatching { it.stop(); it.release() } }
        player = null
        vibrator(app)?.cancel()
        savedVolume?.let { v ->
            runCatching { app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, v, 0) }
        }
        savedVolume = null
        NotificationManagerCompat.from(app).cancel(NOTIF_ID)
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    // POST_NOTIFICATIONS yoksa notify SecurityException atar; runCatching ile yutulur.
    @android.annotation.SuppressLint("MissingPermission")
    private fun showNotification(context: Context, title: String, text: String?) {
        val s = SyncEngine.prefs.strings
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, s.findChannel, NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) }
        )
        val stop = PendingIntent.getBroadcast(
            context, 0, Intent(context, RingStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .addAction(0, s.stop, stop)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID, n) }
    }
}

class RingStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Ringer.stop(context).let { }
}
