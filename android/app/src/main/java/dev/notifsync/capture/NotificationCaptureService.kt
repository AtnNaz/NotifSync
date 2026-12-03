package dev.notifsync.capture

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.notifsync.ble.BleSyncService
import dev.notifsync.call.CallRelay
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.proto.REPLYABLE
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import dev.notifsync.sync.SyncEngine

/** Bu cihazdaki bildirimleri yakalar ve SyncEngine'e verir. */
class NotificationCaptureService : NotificationListenerService() {

    /** key -> son gönderilen içerik özeti; aynı içerik tekrar gönderilmez. */
    private val lastSent = HashMap<String, Int>()

    override fun onCreate() {
        super.onCreate()
        SyncEngine.init(this)
    }

    override fun onListenerConnected() {
        SyncEngine.cancelLocal = { key -> runCatching { cancelNotification(key) } }
        SyncEngine.activeNotifications = { runCatching { activeNotifications.toList() }.getOrDefault(emptyList()) }
        SyncEngine.replyLocal = { key, text -> reply(key, text) }
        SyncEngine.stopLocalAlarm = { key -> stopAlarm(key) }
        BleSyncService.start(this)
    }

    override fun onListenerDisconnected() {
        SyncEngine.cancelLocal = null
        SyncEngine.activeNotifications = null
        SyncEngine.replyLocal = null
        SyncEngine.stopLocalAlarm = null
    }

    /** Saat uygulamasının çalan alarm/sayaç bildirimindeki "Durdur" / "Kapat" düğmesine basar. */
    private fun stopAlarm(key: String): Boolean {
        val sbn = runCatching { activeNotifications.firstOrNull { it.key == key } }.getOrNull() ?: return false
        val words = listOf("durdur", "kapat", "sustur", "stop", "dismiss", "beenden", "arrêter", "detener")
        val action = sbn.notification.actions?.firstOrNull { a ->
            val t = a.title?.toString()?.lowercase() ?: return@firstOrNull false
            words.any { t.contains(it) }
        } ?: return false
        return runCatching { action.actionIntent.send() }.isSuccess
    }

    /** Bildirimin satır içi cevap düğmesi (RemoteInput); SMS, WhatsApp, Telegram vb. */
    private fun replyAction(n: Notification): Notification.Action? {
        val actions = n.actions ?: return null
        fun canType(a: Notification.Action) = a.remoteInputs?.any { it.allowFreeFormInput } == true
        val semantic = if (android.os.Build.VERSION.SDK_INT >= 28) {
            actions.firstOrNull { canType(it) && it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY }
        } else null
        return semantic ?: actions.firstOrNull { canType(it) }
    }

    /** Başka cihazdan gelen cevabı bu cihazdaki bildirimin cevap alanına yazıp gönderir. */
    private fun reply(key: String, text: String): Boolean {
        val sbn = runCatching { activeNotifications.firstOrNull { it.key == key } }.getOrNull() ?: return false
        val action = replyAction(sbn.notification) ?: return false
        val inputs = action.remoteInputs ?: return false
        val results = Bundle().apply {
            inputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, text) }
        }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, results)
        return runCatching { action.actionIntent.send(this, 0, intent) }.isSuccess
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Saat uygulamasında çalan alarm / sayaç: tam ekran bildirimiyle gelir.
        if (isFiringAlarm(sbn)) {
            if (SyncEngine.prefs.relayAlarms && activeAlarms.add(sbn.key)) sendAlarm(sbn, "start")
            return
        }
        // Arama uygulamasının gelen arama bildirimi: arayanın adını CallRelay'e ver.
        if (sbn.notification.category == Notification.CATEGORY_CALL && sbn.packageName != packageName) {
            CallRelay.onCallNotification(sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        }
        val msg = toMsg(sbn) ?: return
        val digest = (msg.title + "\u0000" + msg.text).hashCode()
        synchronized(lastSent) {
            if (lastSent[sbn.key] == digest) return
            lastSent[sbn.key] = digest
        }
        SyncEngine.publishLocal(msg)
    }

    private val activeAlarms = HashSet<String>()

    /**
     * Çalan alarm / sayaç: tam ekran bildirim. Saat uygulamaları türü (category) her zaman koymuyor
     * (ör. LineageOS saati sayaçta koymuyor), bu yüzden paket ve kanal adına da bakılır.
     */
    private fun isFiringAlarm(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (sbn.packageName == packageName || n.fullScreenIntent == null) return false
        if (n.category == Notification.CATEGORY_CALL) return false
        return n.category == Notification.CATEGORY_ALARM ||
            sbn.packageName in CLOCK_PACKAGES ||
            ALARM_CHANNEL.containsMatchIn(n.channelId.orEmpty())
    }

    private fun sendAlarm(sbn: StatusBarNotification, state: String) {
        android.util.Log.i("NotifCapture", "alarm iletiliyor: $state (${sbn.packageName})")
        val extras = sbn.notification.extras
        SyncEngine.broadcastLive(
            Msg(
                type = MsgType.ALARM, id = Msg.newId(), src = SyncEngine.deviceId,
                srcName = SyncEngine.prefs.deviceName, key = sbn.key, pkg = sbn.packageName,
                appName = appLabel(sbn.packageName),
                title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(100),
                text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.take(200),
                state = state, ts = System.currentTimeMillis(),
            )
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // Alarm / sayaç susturuldu: diğer cihazlarda da sustur.
        if (activeAlarms.remove(sbn.key)) {
            sendAlarm(sbn, "stop")
            return
        }
        val wasSent = synchronized(lastSent) { lastSent.remove(sbn.key) != null }
        if (!wasSent || !SyncEngine.prefs.syncDismiss) return
        SyncEngine.publishLocal(
            Msg(type = MsgType.REMOVE, id = Msg.newId(), src = SyncEngine.deviceId, key = sbn.key)
        )
    }

    private fun toMsg(sbn: StatusBarNotification): Msg? {
        val n = sbn.notification
        val pkg = sbn.packageName
        if (pkg == packageName || pkg in SYSTEM_PACKAGES) return null
        if (pkg in SyncEngine.prefs.excludedPackages) return null
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        if (n.category in SKIPPED_CATEGORIES) return null
        // Cevapsız aramaları CallRelay kendisi (Geri ara düğmesiyle) gönderir; arama uygulamasınınkini atla.
        if (n.category == "missed_call" && SyncEngine.prefs.relayCalls && CallRelay.granted(this)) return null

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim()
        if (title.isNullOrEmpty() && text.isNullOrEmpty()) return null

        return Msg(
            type = MsgType.NOTIF,
            id = Msg.newId(),
            src = SyncEngine.deviceId,
            srcName = SyncEngine.prefs.deviceName,
            key = sbn.key,
            pkg = pkg,
            appName = appLabel(pkg),
            title = title?.take(200),
            text = text?.take(MAX_TEXT),
            ts = sbn.postTime,
            action = if (replyAction(n) != null) REPLYABLE else null,
        )
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    companion object {
        private const val MAX_TEXT = 1000
        private val SYSTEM_PACKAGES = setOf("android", "com.android.systemui", "com.huawei.systemmanager")
        private val CLOCK_PACKAGES = setOf(
            "com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage",
            "com.huawei.deskclock", "com.android.alarmclock", "com.oneplus.deskclock", "com.coloros.alarmclock",
        )
        private val ALARM_CHANNEL = Regex("alarm|timer", RegexOption.IGNORE_CASE)
        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM,
        )
    }
}
