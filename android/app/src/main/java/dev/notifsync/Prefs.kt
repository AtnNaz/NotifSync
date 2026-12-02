package dev.notifsync

import android.content.Context
import android.os.Build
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

    var excludedPackages: Set<String>
        get() = sp.getStringSet("excluded", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("excluded", v).apply()
}
