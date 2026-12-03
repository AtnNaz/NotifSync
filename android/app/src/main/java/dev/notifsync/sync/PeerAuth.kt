package dev.notifsync.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.notifsync.R
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Cihaz çiftine özel anahtar ile bağlantı doğrulaması (docs/protocol.md, "Doğrulama").
 *
 * Bağlanan taraf (central) her bağlantıda rastgele bir sayı gönderir; bağlanılan taraf (Android
 * GATT server) bunu ortak anahtarla imzalayarak gerçek cihaz olduğunu kanıtlar. Sahte bir cihaz
 * reklamdaki kimliği kopyalasa bile anahtarı bilmediği için doğrulamayı geçemez.
 *
 * Anahtar ilk eşleşmede central tarafından üretilip şifreli RX karakteristiğine yazılır; RX'e sadece
 * sistem eşleştirmesi (kullanıcı onayı) yapılmış cihazlar yazabilir.
 */
object PeerAuth {
    private const val PREFS = "peer_keys"
    private const val LABEL = "notifsync-auth-v1"
    private val random = SecureRandom()
    private val HEX32 = Regex("^[0-9a-f]{32}$")
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    const val OK = "ok"
    const val NO_KEY = "nokey"

    private fun sp(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun key(context: Context, peerId: String): String? = sp(context).getString(peerId, null)

    fun save(context: Context, peerId: String, key: String) {
        if (isKey(key)) sp(context).edit().putString(peerId, key).apply()
    }

    fun forget(context: Context, peerId: String) = sp(context).edit().remove(peerId).apply()

    fun newNonce(): String = hex(ByteArray(16).also(random::nextBytes))

    fun newKey(): String = hex(ByteArray(32).also(random::nextBytes))

    fun isNonce(s: String?) = s != null && HEX32.matches(s)

    fun isKey(s: String?) = s != null && HEX64.matches(s)

    /** Server'ın kanıtı: HMAC-SHA256(anahtar, "notifsync-auth-v1|nonce|serverId|centralId"), hex. */
    fun proof(key: String, nonce: String, serverId: String, centralId: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(unhex(key), "HmacSHA256"))
        return hex(mac.doFinal("$LABEL|$nonce|$serverId|$centralId".toByteArray(Charsets.UTF_8)))
    }

    fun verify(key: String, nonce: String, serverId: String, centralId: String, proof: String?): Boolean {
        if (proof == null) return false
        val expected = proof(key, nonce, serverId, centralId)
        return MessageDigest.isEqual(expected.toByteArray(), proof.lowercase().toByteArray())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Doğrulama başarısız: kullanıcıya bir kez haber ver. */
    @android.annotation.SuppressLint("MissingPermission")
    fun showFailure(context: Context, peerId: String, name: String) {
        val s = SyncEngine.prefs.strings
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("security", s.securityChannel, NotificationManager.IMPORTANCE_HIGH)
        )
        val n = NotificationCompat.Builder(context, "security")
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(s.authFailedTitle.format(name))
            .setStyle(NotificationCompat.BigTextStyle().bigText(s.authFailedBody))
            .setContentText(s.authFailedBody)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify("auth|$peerId", 6001, n) }
    }
}
