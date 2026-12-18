package org.hush.messenger.store

import android.content.Context
import org.hush.messenger.model.Retention

enum class Provider(val title: String, val summary: String) {
    UMBRA("Umbra", "Shared router with Umbra's network guard. Recommended."),
    EMBEDDED("Built-in router", "A private router inside Hush, without Umbra's network guard."),
    EXTERNAL("External SAM", "A router you run yourself on this device. Advanced."),
}

/** Non-sensitive preferences. Conversation data lives only in the encrypted [Vault]. */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(v) = prefs.edit().putBoolean("onboarded", v).apply()

    var provider: Provider
        get() = Provider.entries.firstOrNull { it.name == prefs.getString("provider", null) } ?: Provider.UMBRA
        set(v) = prefs.edit().putString("provider", v.name).apply()

    var externalPort: Int
        get() = prefs.getInt("externalPort", 7656)
        set(v) = prefs.edit().putInt("externalPort", v).apply()

    var hops: Int
        get() = prefs.getInt("hops", 3).coerceIn(1, 4)
        set(v) = prefs.edit().putInt("hops", v).apply()

    var reconnect: Boolean
        get() = prefs.getBoolean("reconnect", true)
        set(v) = prefs.edit().putBoolean("reconnect", v).apply()

    var notifications: Boolean
        get() = prefs.getBoolean("notifications", true)
        set(v) = prefs.edit().putBoolean("notifications", v).apply()

    var blockScreenshots: Boolean
        get() = prefs.getBoolean("blockScreenshots", true)
        set(v) = prefs.edit().putBoolean("blockScreenshots", v).apply()

    var defaultRetention: Retention
        get() = try {
            Retention(prefs.getLong("ttl", Retention.DEFAULT.seconds), prefs.getBoolean("onRead", false), false)
        } catch (e: IllegalArgumentException) {
            Retention.DEFAULT
        }
        set(v) = prefs.edit().putLong("ttl", v.seconds).putBoolean("onRead", v.onRead).apply()
}
