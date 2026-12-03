package dev.notifsync.mirror

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Uygulama simgeleri. Kaynak cihaz simgeyi 96 px PNG olarak gönderir; alıcı paket adına göre diske yazar.
 */
object Icons {
    private const val TAG = "Icons"
    private const val SIZE = 96
    private const val MAX_BYTES = 64 * 1024

    private val encoded = HashMap<String, String?>()

    private fun dir(context: Context) = File(context.filesDir, "icons").apply { mkdirs() }

    /** Paket adı dosya adı olarak güvenli mi (başka cihazdan geliyor). */
    private fun safe(pkg: String) = pkg.length in 1..200 && pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }

    /** Bu cihazdaki uygulamanın simgesini gönderilecek mesaj olarak hazırlar. */
    @Synchronized
    fun messageFor(context: Context, pkg: String): Msg? {
        val data = encoded.getOrPut(pkg) {
            runCatching {
                val bmp = context.packageManager.getApplicationIcon(pkg).toBitmap(SIZE, SIZE)
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
        } ?: return null
        return Msg(type = MsgType.ICON, pkg = pkg, data = data)
    }

    /** Başka cihazdan gelen simgeyi kaydeder. */
    fun store(context: Context, msg: Msg) {
        val pkg = msg.pkg ?: return
        val data = msg.data ?: return
        if (!safe(pkg)) return
        val bytes = runCatching { Base64.decode(data, Base64.DEFAULT) }.getOrNull() ?: return
        if (bytes.size > MAX_BYTES) return
        // Gerçekten bir resim olduğunu doğrula.
        if (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) return
        runCatching { File(dir(context), "$pkg.png").writeBytes(bytes) }
            .onFailure { Log.w(TAG, "simge yazılamadı", it) }
    }

    fun bitmap(context: Context, pkg: String?): Bitmap? {
        if (pkg == null || !safe(pkg)) return null
        val f = File(dir(context), "$pkg.png")
        return if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }
}
