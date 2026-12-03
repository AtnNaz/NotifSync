package dev.notifsync.call

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.notifsync.proto.CallCommand
import dev.notifsync.proto.CallState
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.SyncEngine

/**
 * Bu cihaza gelen GSM aramasını diğer cihazlara iletir; oradan gelen "kabul et / reddet" komutunu uygular.
 * Kabul edilen arama hoparlöre alınır. Tüm durum SyncEngine thread'inde değişir.
 */
@SuppressLint("MissingPermission")
object CallRelay {
    private const val TAG = "CallRelay"
    private lateinit var app: Context
    private val handler get() = SyncEngine.handler

    private var callId: String? = null
    private var number: String? = null
    private var callerName: String? = null
    private var ringing = false
    private var speakerRequested = false
    private var registered = false
    private var speakerSet = false
    /** Uzaktan reddettiğimiz arama cevapsız sayılmasın. */
    private var rejectedRemotely = false
    /** "Geri ara" ile başlattığımız giden arama açılınca hoparlöre alınacak. */
    private var outgoingSpeaker = false
    /** Her arama bitişinde artar; eski aramadan kalan gecikmeli hoparlör denemeleri yeni aramaya karışmaz. */
    private var callGeneration = 0

    fun permissions(): Array<String> = arrayOf(
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.CALL_PHONE,
    )

    fun hasTelephony(context: Context) =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun granted(context: Context) = permissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /** BleSyncService açılınca çağrılır. READ_PHONE_STATE yoksa arama iletimi kapalı kalır. */
    fun start(context: Context) {
        app = context.applicationContext
        if (registered || !hasTelephony(app)) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        ContextCompat.registerReceiver(
            app, phoneStateReceiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        registered = true
        Log.i(TAG, "arama izleme açık")
    }

    fun stop() {
        if (!registered) return
        runCatching { app.unregisterReceiver(phoneStateReceiver) }
        registered = false
    }

    private val phoneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            @Suppress("DEPRECATION")
            val num = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            handler.post { onPhoneState(state, num) }
        }
    }

    private fun onPhoneState(state: String, num: String?) {
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                if (!SyncEngine.prefs.relayCalls) return
                val isNew = callId == null
                if (isNew) {
                    callId = Msg.newId()
                    callerName = null
                    speakerRequested = false
                }
                ringing = true
                val changed = !num.isNullOrBlank() && num != number
                if (!num.isNullOrBlank()) number = num
                // READ_CALL_LOG varsa yayın iki kez gelir (ikincisinde numara): ikincisini güncelleme olarak gönder.
                if (isNew || changed) broadcast(CallState.RINGING)
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (callId != null && ringing) {
                    ringing = false
                    broadcast(CallState.ANSWERED)
                    if (speakerRequested) scheduleSpeaker()
                } else if (outgoingSpeaker) {
                    outgoingSpeaker = false
                    scheduleSpeaker()
                }
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                if (callId != null) broadcast(CallState.ENDED)
                // Çaldı ama açılmadan bitti: cevapsız mı yoksa telefonda reddedildi mi, arama kaydından anla.
                if (callId != null && ringing && !rejectedRemotely) {
                    val name = callerName
                    val num = number
                    handler.postDelayed({ reportMissed(name, num) }, 1500)
                }
                rejectedRemotely = false
                outgoingSpeaker = false
                callGeneration++
                restoreAudio()
                callId = null
                number = null
                callerName = null
                ringing = false
                speakerRequested = false
            }
        }
    }

    /** Arayan kişinin adı, arama uygulamasının bildiriminden (NotificationCaptureService) gelir. */
    fun onCallNotification(title: String?) = handler.post {
        if (!ringing || title.isNullOrBlank() || title == callerName) return@post
        callerName = title
        broadcast(CallState.RINGING)
    }

    private fun scheduleSpeaker() {
        // Arama ses yolunun kurulmasını bekle, sonra hoparlöre al.
        handler.postDelayed({ enableSpeaker() }, 800)
        handler.postDelayed({ if (!speakerOn()) speakerViaNotificationAction() }, 2000)
        // Giden aramada karşı taraf açınca ses yolu yeniden kurulabilir: bir kez daha kontrol et.
        val gen = callGeneration
        handler.postDelayed({ ensureSpeaker(gen) }, 6000)
        handler.postDelayed({ ensureSpeaker(gen) }, 15000)
    }

    private fun ensureSpeaker(gen: Int) {
        if (gen != callGeneration || !offhook() || speakerOn()) return
        Log.i(TAG, "hoparlör kapanmış, yeniden açılıyor")
        enableSpeaker()
        handler.postDelayed({ if (offhook() && !speakerOn()) speakerViaNotificationAction() }, 1000)
    }

    private fun offhook(): Boolean = runCatching {
        app.getSystemService(TelecomManager::class.java).isInCall
    }.getOrDefault(false)

    /** Cevapsız aramayı kuyruğa alınan bir mesajla gönder (iPhone uzaktaysa sonra ulaşır). */
    private fun reportMissed(name: String?, num: String?) {
        var callerName = name
        var callerNumber = num
        val canReadLog = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED
        if (canReadLog) {
            val last = runCatching {
                app.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls.TYPE, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
                    null, null, "${CallLog.Calls.DATE} DESC",
                )?.use { c ->
                    if (c.moveToFirst()) Triple(c.getInt(0), c.getString(1), c.getString(2)) to c.getLong(3) else null
                }
            }.getOrNull()
            if (last != null) {
                val (entry, date) = last
                val (type, logNumber, logName) = entry
                val recent = System.currentTimeMillis() - date < 5 * 60_000
                // Reddedilen ya da engellenen arama cevapsız sayılmaz.
                if (recent && type != CallLog.Calls.MISSED_TYPE) return
                if (recent) {
                    if (callerNumber.isNullOrBlank()) callerNumber = logNumber
                    if (callerName.isNullOrBlank()) callerName = logName
                }
            }
        }
        Log.i(TAG, "cevapsız arama iletiliyor")
        SyncEngine.publishLocal(
            Msg(
                type = MsgType.MISSED, id = Msg.newId(), src = SyncEngine.deviceId,
                srcName = SyncEngine.prefs.deviceName, key = Msg.newId(),
                title = callerName?.takeIf { it.isNotBlank() }, text = callerNumber?.takeIf { it.isNotBlank() },
                ts = System.currentTimeMillis(),
            )
        )
    }

    /** "Geri ara": numarayı bu telefondan ara ve açılınca hoparlöre al. */
    private fun dial(number: String?) {
        val num = number?.trim().orEmpty()
        // Başka cihazdan geldiği için sadece telefon numarası karakterlerine izin ver.
        if (num.isEmpty() || num.length > 32 || !num.all { it.isDigit() || it in "+*#() -" }) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "CALL_PHONE izni yok")
            return
        }
        Log.i(TAG, "geri aranıyor")
        outgoingSpeaker = true
        // Hoparlörü Telecom'un kendisine açtır: arama başlarken ses yolu doğrudan hoparlör olur.
        val extras = Bundle().apply { putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true) }
        runCatching {
            app.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", num, null), extras)
        }.onFailure {
            outgoingSpeaker = false
            Log.w(TAG, "aranamadı", it)
        }
    }

    /** Başka cihazdan gelen komut. */
    fun onAction(msg: Msg) {
        if (!::app.isInitialized) return
        if (msg.action == CallCommand.DIAL) return dial(msg.text)
        if (msg.key == null || msg.key != callId || !ringing) return
        val telecom = app.getSystemService(TelecomManager::class.java)
        val allowed = ContextCompat.checkSelfPermission(app, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED
        if (!allowed) {
            Log.w(TAG, "ANSWER_PHONE_CALLS izni yok")
            return
        }
        when (msg.action) {
            CallCommand.ANSWER -> {
                Log.i(TAG, "arama uzaktan kabul edildi")
                speakerRequested = true
                @Suppress("DEPRECATION")
                runCatching { telecom.acceptRingingCall() }.onFailure { Log.w(TAG, "kabul edilemedi", it) }
            }
            CallCommand.REJECT -> {
                Log.i(TAG, "arama uzaktan reddedildi")
                rejectedRemotely = true
                if (Build.VERSION.SDK_INT >= 28) {
                    @Suppress("DEPRECATION")
                    runCatching { telecom.endCall() }.onFailure { Log.w(TAG, "reddedilemedi", it) }
                }
            }
        }
    }

    private fun broadcast(state: String) {
        val id = callId ?: return
        SyncEngine.broadcastLive(
            Msg(
                type = MsgType.CALL, id = Msg.newId(), src = SyncEngine.deviceId,
                srcName = SyncEngine.prefs.deviceName, key = id, title = callerName, text = number,
                state = state, ts = System.currentTimeMillis(),
            )
        )
    }

    // ---- Hoparlör ----

    private fun enableSpeaker() {
        val am = app.getSystemService(AudioManager::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                am.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?.let { speakerSet = am.setCommunicationDevice(it) }
            }
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = true
        }.onFailure { Log.w(TAG, "hoparlör açılamadı", it) }
        Log.i(TAG, "hoparlör: ${speakerOn()}")
    }

    /** Arama bitince ses yolunu sisteme geri bırak. */
    private fun restoreAudio() {
        if (!speakerSet) return
        speakerSet = false
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching { app.getSystemService(AudioManager::class.java).clearCommunicationDevice() }
        }
    }

    private fun speakerOn(): Boolean {
        val am = app.getSystemService(AudioManager::class.java)
        return if (Build.VERSION.SDK_INT >= 31) {
            am.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn
        }
    }

    /** Yedek yol: arama uygulamasının süren-arama bildirimindeki "Hoparlör" düğmesine bas. */
    private fun speakerViaNotificationAction() {
        val words = listOf("speaker", "hoparlör", "hoparlor", "lautsprecher", "haut-parleur", "altavoz")
        val active = SyncEngine.activeNotifications?.invoke().orEmpty()
        val action = active
            .filter { it.notification.category == Notification.CATEGORY_CALL }
            .flatMap { it.notification.actions?.toList().orEmpty() }
            .firstOrNull { a -> words.any { a.title?.toString()?.lowercase()?.contains(it) == true } }
        if (action == null) {
            Log.w(TAG, "hoparlör düğmesi bulunamadı")
            return
        }
        runCatching { action.actionIntent.send() }
            .onSuccess { Log.i(TAG, "hoparlör bildirim düğmesiyle açıldı") }
            .onFailure { Log.w(TAG, "hoparlör düğmesi çalışmadı", it) }
    }
}
