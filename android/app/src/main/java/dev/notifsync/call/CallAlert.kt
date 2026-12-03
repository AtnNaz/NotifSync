package dev.notifsync.call

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.notifsync.R
import dev.notifsync.proto.CallCommand
import dev.notifsync.proto.CallState
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.SyncEngine
import dev.notifsync.ui.MainActivity

/** Başka Android'e gelen aramayı bu cihazda çalan bir bildirimle gösterir (ör. tablet). */
object CallAlert {
    private const val CHANNEL = "calls"
    private const val ID = 2001

    fun updateChannel(context: Context) {
        val s = SyncEngine.prefs.strings
        val channel = NotificationChannel(CHANNEL, s.callsChannel, NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600, 800)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun onCall(context: Context, msg: Msg) {
        val src = msg.src ?: return
        val callId = msg.key ?: return
        if (msg.state != CallState.RINGING) {
            NotificationManagerCompat.from(context).cancel(tag(src), ID)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        updateChannel(context)
        val s = SyncEngine.prefs.strings
        val caller = msg.title?.takeIf { it.isNotBlank() } ?: msg.text?.takeIf { it.isNotBlank() } ?: s.unknownCaller

        fun action(cmd: String, req: Int) = PendingIntent.getBroadcast(
            context, req,
            Intent(context, CallActionReceiver::class.java)
                .putExtra("src", src).putExtra("key", callId).putExtra("action", cmd),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(caller)
            .setContentText(s.callFrom.format(msg.srcName ?: "?"))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(0, s.reject, action(CallCommand.REJECT, 1))
            .addAction(0, s.answerSpeaker, action(CallCommand.ANSWER, 2))
            .build()
        n.flags = n.flags or android.app.Notification.FLAG_INSISTENT // zil, kapatılana kadar çalsın
        try {
            NotificationManagerCompat.from(context).notify(tag(src), ID, n)
        } catch (_: SecurityException) {
        }
    }

    fun cancel(context: Context, src: String) = NotificationManagerCompat.from(context).cancel(tag(src), ID)

    private fun tag(src: String) = "call|$src"
}

/** Çalan bildirimdeki "Kabul et" / "Reddet" düğmeleri. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SyncEngine.init(context)
        val src = intent.getStringExtra("src") ?: return
        val key = intent.getStringExtra("key") ?: return
        val action = intent.getStringExtra("action") ?: return
        CallAlert.cancel(context, src)
        intent.getStringExtra("tag")?.let { SyncEngine.cancelMirrorTag(it) }
        SyncEngine.sendLive(
            src,
            Msg(
                type = MsgType.CALL_ACTION, id = Msg.newId(), src = SyncEngine.deviceId, key = key,
                action = action, text = intent.getStringExtra("number"),
            ),
        )
    }
}
