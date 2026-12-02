package dev.notifsync.capture

import android.app.Notification
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.notifsync.ble.BleSyncService
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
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
        BleSyncService.start(this)
    }

    override fun onListenerDisconnected() {
        SyncEngine.cancelLocal = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val msg = toMsg(sbn) ?: return
        val digest = (msg.title + "\u0000" + msg.text).hashCode()
        synchronized(lastSent) {
            if (lastSent[sbn.key] == digest) return
            lastSent[sbn.key] = digest
        }
        SyncEngine.publishLocal(msg)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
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
        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SYSTEM,
        )
    }
}
