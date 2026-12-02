package dev.notifsync.mirror

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.notifsync.R
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.SyncEngine
import dev.notifsync.ui.MainActivity

/** Başka cihazdan gelen bildirimi bu cihazda gösterir. */
class MirrorNotifier(private val context: Context) {

    init {
        updateChannel()
    }

    /** Kanal adı seçili dile göre güncellenir (aynı id ile tekrar oluşturmak sadece adı değiştirir). */
    fun updateChannel() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, SyncEngine.prefs.strings.mirrorChannel, NotificationManager.IMPORTANCE_HIGH)
        )
    }

    fun show(msg: Msg) {
        val src = msg.src ?: return
        val key = msg.key ?: return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33
        ) return

        val tag = tag(src, key)
        val requestCode = tag.hashCode()

        // Dokununca: aynı uygulama bu cihazda da varsa onu aç, yoksa NotifSync'i aç.
        val launch = msg.pkg?.let { context.packageManager.getLaunchIntentForPackage(it) }
            ?: Intent(context, MainActivity::class.java)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val content = PendingIntent.getActivity(
            context, requestCode, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val delete = PendingIntent.getBroadcast(
            context, requestCode,
            Intent(context, DismissReceiver::class.java).putExtra("src", src).putExtra("key", key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val header = listOfNotNull(msg.srcName, msg.appName).joinToString(" · ")
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setSubText(header)
            .setContentTitle(msg.title ?: msg.appName)
            .setContentText(msg.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg.text))
            .setWhen(msg.ts ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setGroup("$src|${msg.pkg}")
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(content)
            .setDeleteIntent(delete)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(tag, ID, n)
        } catch (_: SecurityException) {
        }
    }

    fun cancel(src: String, key: String) {
        NotificationManagerCompat.from(context).cancel(tag(src, key), ID)
    }

    companion object {
        const val CHANNEL = "mirror"
        private const val ID = 1
        fun tag(src: String, key: String) = "$src|$key"
    }
}

/** Yansıtılan bildirim kaydırılıp kapatılınca kaynak cihaza haber verir (silme senkronu açıksa). */
class DismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SyncEngine.init(context)
        if (!SyncEngine.prefs.syncDismiss) return
        val src = intent.getStringExtra("src") ?: return
        val key = intent.getStringExtra("key") ?: return
        SyncEngine.sendTo(
            src,
            Msg(type = MsgType.DISMISS, id = Msg.newId(), src = SyncEngine.deviceId, key = key),
        )
    }
}
