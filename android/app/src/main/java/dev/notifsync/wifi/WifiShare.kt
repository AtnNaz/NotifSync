package dev.notifsync.wifi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.notifsync.R
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.SyncEngine
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Bu telefonun bağlı olduğu Wi‑Fi'ın adını ve şifresini root ile okuyup eşleşmiş cihazlara gönderir.
 * Şifre hiçbir zaman log'a yazılmaz.
 */
object WifiShare {
    private const val TAG = "WifiShare"

    const val OK = "ok"
    const val NO_ROOT = "noroot"
    const val NO_WIFI = "nowifi"

    private data class Result(val ssid: String?, val password: String?, val status: String)

    /** Başka cihaz şifreyi istedi. Root izni Magisk'te kullanıcı onayı bekleyebilir: ayrı thread. */
    fun onRequest(msg: Msg) {
        val to = msg.src ?: return
        thread(name = "wifi-share") { SyncEngine.sendLive(to, reply(read())) }
    }

    /** Telefondaki "Wi‑Fi'ı paylaş" düğmesi: bağlı tüm cihazlara. */
    fun shareToAll() {
        thread(name = "wifi-share") { SyncEngine.broadcastLive(reply(read())) }
    }

    private fun reply(r: Result) = Msg(
        type = MsgType.WIFI, id = Msg.newId(), src = SyncEngine.deviceId, srcName = SyncEngine.prefs.deviceName,
        title = r.ssid, text = r.password, state = r.status,
    )

    private fun su(command: String): String? = runCatching {
        val p = ProcessBuilder("su", "-c", command).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        // Magisk ilk seferde kullanıcıya sorar; 30 sn bekle.
        if (!p.waitFor(30, TimeUnit.SECONDS)) {
            p.destroy()
            null
        } else if (p.exitValue() != 0) null else out
    }.getOrNull()

    private fun read(): Result {
        val status = su("cmd wifi status") ?: return Result(null, null, NO_ROOT).also { Log.w(TAG, "root yok") }
        val ssid = Regex("""connected to "(.+?)"""").find(status)?.groupValues?.get(1)
            ?: Regex("""SSID: "(.+?)"""").find(status)?.groupValues?.get(1)
            ?: return Result(null, null, NO_WIFI)
        val xml = su(
            "cat /data/misc/apexdata/com.android.wifi/WifiConfigStore.xml 2>/dev/null || " +
                "cat /data/misc/wifi/WifiConfigStore.xml"
        ) ?: return Result(ssid, null, NO_ROOT)
        val password = passwordFor(xml, ssid)
        Log.i(TAG, "Wi‑Fi bilgisi okundu (şifre ${if (password == null) "yok/açık ağ" else "var"})")
        return Result(ssid, password, OK)
    }

    /** WifiConfigStore.xml içinden bu SSID'nin PreSharedKey değeri (açık ağda null). */
    internal fun passwordFor(xml: String, ssid: String): String? {
        for (block in xml.split("<Network>").drop(1)) {
            val blockSsid = Regex("""<string name="SSID">(.*?)</string>""").find(block)?.groupValues?.get(1)
                ?.let(::unescape)?.removeSurrounding("\"") ?: continue
            if (blockSsid != ssid) continue
            val psk = Regex("""<string name="PreSharedKey">(.*?)</string>""").find(block)?.groupValues?.get(1)
                ?: return null
            return unescape(psk).removeSurrounding("\"")
        }
        return null
    }

    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
}

/** Başka cihazdan gelen Wi‑Fi bilgisini bildirimle gösterir: kaydet/bağlan ve şifreyi kopyala. */
object WifiAlert {
    private const val CHANNEL = "wifi"
    private const val ID = 5001

    @android.annotation.SuppressLint("MissingPermission") // POST_NOTIFICATIONS yoksa runCatching yutar
    fun show(context: Context, msg: Msg) {
        val s = SyncEngine.prefs.strings
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, s.wifiChannel, NotificationManager.IMPORTANCE_HIGH)
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        val ssid = msg.title
        when {
            msg.state == WifiShare.NO_ROOT -> builder.setContentTitle(s.wifiNoRoot.format(msg.srcName ?: "?"))
            msg.state == WifiShare.NO_WIFI || ssid == null -> builder.setContentTitle(s.wifiNotConnected.format(msg.srcName ?: "?"))
            else -> {
                val password = msg.text
                builder.setContentTitle(s.wifiFrom.format(ssid)).setContentText(msg.srcName)
                if (Build.VERSION.SDK_INT >= 30) {
                    val suggestion = WifiNetworkSuggestion.Builder().setSsid(ssid).apply {
                        if (password != null) setWpa2Passphrase(password)
                    }.build()
                    val add = Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                        .putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(suggestion))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    builder.addAction(
                        0, s.wifiSave,
                        PendingIntent.getActivity(context, 1, add, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                    )
                }
                if (password != null) {
                    val copy = Intent(context, WifiCopyReceiver::class.java).putExtra("password", password)
                    builder.addAction(
                        0, s.wifiCopy,
                        PendingIntent.getBroadcast(context, 2, copy, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                    )
                }
            }
        }
        runCatching { NotificationManagerCompat.from(context).notify(ID, builder.build()) }
    }
}

/** "Şifreyi kopyala": panoya hassas veri olarak koyar (önizlemede gizlenir). */
class WifiCopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val password = intent.getStringExtra("password") ?: return
        val clip = ClipData.newPlainText("Wi‑Fi", password)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        NotificationManagerCompat.from(context).cancel(5001)
    }
}
