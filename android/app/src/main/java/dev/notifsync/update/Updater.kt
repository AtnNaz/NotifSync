package dev.notifsync.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Release(val version: String, val notes: String, val apkUrl: String, val apkSize: Long)

/** GitHub Releases üzerinden uygulama içi güncelleme. */
object Updater {
    const val REPO = "AtnNaz/NotifSync"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    /** En son sürüm bu sürümden yeniyse onu döner, değilse null. Ağ hatasında exception fırlatır. */
    suspend fun check(currentVersion: String): Release? = withContext(Dispatchers.IO) {
        val conn = (URL(LATEST).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "NotifSync-Android")
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            if (conn.responseCode == 404) return@withContext null // henüz sürüm yok
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val version = json.getString("tag_name").removePrefix("v")
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return@withContext null
            if (compareVersions(version, currentVersion) <= 0) return@withContext null
            Release(
                version = version,
                notes = json.optString("body").trim(),
                apkUrl = apk.getString("browser_download_url"),
                apkSize = apk.optLong("size", -1),
            )
        } finally {
            conn.disconnect()
        }
    }

    /** APK'yı önbelleğe indirir; [progress] 0..100 arası çağrılır. */
    suspend fun download(context: Context, release: Release, progress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "NotifSync-${release.version}.apk")
            var url = URL(release.apkUrl)
            var conn: HttpURLConnection
            // GitHub indirme bağlantısı başka bir sunucuya yönlendirir.
            var redirects = 0
            while (true) {
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "NotifSync-Android")
                    connectTimeout = 15_000
                    readTimeout = 30_000
                }
                val code = conn.responseCode
                if (code in 300..399 && redirects++ < 5) {
                    url = URL(url, conn.getHeaderField("Location"))
                    conn.disconnect()
                    continue
                }
                if (code != 200) error("HTTP $code")
                break
            }
            try {
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val p = (done * 100 / total).toInt()
                                if (p != last) {
                                    last = p
                                    withContext(Dispatchers.Main) { progress(p) }
                                }
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            file
        }

    /** Bilinmeyen kaynaklardan yükleme izni verilmiş mi. */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        )
    }

    /** Sistem yükleyicisini açar; kullanıcı onaylayınca uygulama güncellenir. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /**
     * Sürüm notlarında "**Türkçe**" / "**English**" başlıkları varsa sadece seçili dilin bölümünü döner.
     * Markdown kalın işaretleri kaldırılır.
     */
    fun localizedNotes(body: String, language: String): String {
        val heading = if (language == "en") "**English**" else "**Türkçe**"
        val start = body.indexOf(heading)
        val text = if (start < 0) body else {
            val rest = body.substring(start + heading.length)
            val next = Regex("""\n\*\*[^*\n]+\*\*""").find(rest)
            if (next == null) rest else rest.substring(0, next.range.first)
        }
        return text.replace("**", "").trim()
    }

    /** "1.10.0" > "1.9.2". Sayı olmayan ekler (ör. "-debug") yok sayılır. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }
}
