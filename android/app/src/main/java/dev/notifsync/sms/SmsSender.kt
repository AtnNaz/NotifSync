package dev.notifsync.sms

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.SyncEngine

/**
 * Başka cihazdan (iPhone) istenen SMS'i bu telefonun SIM'inden gönderir ve sonucu geri bildirir.
 * Varsayılan SMS uygulaması olmayan uygulamaların gönderdiği SMS'leri sistem "gönderilenler"e kendisi yazar.
 */
object SmsSender {
    private const val TAG = "SmsSender"
    private const val MAX_LEN = 2000

    private class Pending(val replyTo: String, val number: String, var remaining: Int, var failed: Boolean = false)

    private val pending = HashMap<String, Pending>()

    fun permissions() = arrayOf(Manifest.permission.SEND_SMS)

    fun granted(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    /** SyncEngine thread'inden çağrılır. */
    fun send(context: Context, msg: Msg) {
        val from = msg.src ?: return
        val id = msg.id ?: return
        val number = msg.title?.trim().orEmpty()
        val body = msg.text.orEmpty()
        // Başka cihazdan geldiği için doğrula.
        val validNumber = number.isNotEmpty() && number.length <= 32 && number.all { it.isDigit() || it in "+*# -()" }
        if (!validNumber || body.isEmpty() || body.length > MAX_LEN || !granted(context)) {
            Log.w(TAG, "SMS gönderilemedi: geçersiz istek ya da izin yok")
            report(from, id, number, ok = false)
            return
        }
        val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()
        val parts = sms.divideMessage(body)
        pending[id] = Pending(from, number, parts.size)
        val intents = ArrayList(parts.indices.map { i ->
            PendingIntent.getBroadcast(
                context, (id.hashCode() * 31) + i,
                Intent(context, SmsResultReceiver::class.java).putExtra("id", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
            )
        })
        runCatching { sms.sendMultipartTextMessage(number, null, parts, intents, null) }
            .onSuccess { Log.i(TAG, "SMS gönderiliyor (${parts.size} parça)") }
            .onFailure {
                Log.w(TAG, "SMS gönderilemedi", it)
                pending.remove(id)
                report(from, id, number, ok = false)
            }
    }

    /** Her parça için sistemden gelen sonuç. */
    fun onPartResult(id: String, ok: Boolean) = SyncEngine.handler.post {
        val p = pending[id] ?: return@post
        if (!ok) p.failed = true
        p.remaining--
        if (p.remaining > 0) return@post
        pending.remove(id)
        report(p.replyTo, id, p.number, ok = !p.failed)
    }

    private fun report(to: String, id: String, number: String, ok: Boolean) {
        SyncEngine.sendLive(
            to,
            Msg(
                type = MsgType.SMS_RESULT, id = Msg.newId(), src = SyncEngine.deviceId, key = id,
                title = number, state = if (ok) "sent" else "failed",
            ),
        )
    }
}

class SmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        SmsSender.onPartResult(id, resultCode == Activity.RESULT_OK)
    }
}
