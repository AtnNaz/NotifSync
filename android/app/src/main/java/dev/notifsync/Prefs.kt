package dev.notifsync

import android.content.Context
import android.os.Build
import java.util.Locale
import kotlin.random.Random

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("notifsync", Context.MODE_PRIVATE)

    /** 16 karakter hex; ilk açılışta bir kez üretilir. */
    val deviceId: String = sp.getString("deviceId", null) ?: Random.nextBytes(8)
        .joinToString("") { "%02x".format(it) }
        .also { sp.edit().putString("deviceId", it).apply() }

    var deviceName: String
        get() = sp.getString("deviceName", null) ?: Build.MODEL
        set(v) = sp.edit().putString("deviceName", v.trim().ifEmpty { Build.MODEL }).apply()

    /** Bir cihazda kapatılan bildirim diğerlerinden de kalksın mı. Varsayılan kapalı. */
    var syncDismiss: Boolean
        get() = sp.getBoolean("syncDismiss", false)
        set(v) = sp.edit().putBoolean("syncDismiss", v).apply()

    /** "tr" ya da "en". İlk açılışta sistem diline göre önerilir. */
    var language: String
        get() = sp.getString("language", null) ?: if (Locale.getDefault().language == "tr") "tr" else "en"
        set(v) = sp.edit().putString("language", v).apply()

    val strings: Strings get() = L10n.of(language)

    /** Kurulum ekranı tamamlandı mı. */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    /** Gelen aramaları diğer cihazlara ilet / diğer cihazlardan gelen aramaları göster. */
    var relayCalls: Boolean
        get() = sp.getBoolean("relayCalls", true)
        set(v) = sp.edit().putBoolean("relayCalls", v).apply()

    /** Telefonda çalan alarm ve sayaçları diğer cihazlarda da çal. */
    var relayAlarms: Boolean
        get() = sp.getBoolean("relayAlarms", true)
        set(v) = sp.edit().putBoolean("relayAlarms", v).apply()

    var excludedPackages: Set<String>
        get() = sp.getStringSet("excluded", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("excluded", v).apply()
}
