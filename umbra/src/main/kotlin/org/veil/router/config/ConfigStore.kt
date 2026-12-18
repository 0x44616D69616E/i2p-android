package org.veil.router.config

import android.content.Context

/**
 * Persists the advanced configuration and the committed launch selection separately,
 * so that a service restart always uses exactly the policy the user started with.
 */
class ConfigStore(context: Context) {
    private val app = context.applicationContext
    private val advanced = app.getSharedPreferences("advanced", Context.MODE_PRIVATE)
    private val launch = app.getSharedPreferences("launch", Context.MODE_PRIVATE)
    private val prefs = app.getSharedPreferences("router", Context.MODE_PRIVATE)

    fun custom(): RouterConfig = try {
        RouterConfig(advanced.all.mapValues { it.value as String })
    } catch (e: Exception) {
        RouterConfig.defaults()
    }

    fun saveCustom(config: RouterConfig): Boolean =
        advanced.edit().clear().apply { config.values.forEach { (k, v) -> putString(k, v) } }.commit()

    var profile: Profile
        get() = Profile.entries.firstOrNull { it.name == launch.getString("profile", null) } ?: Profile.UNIFIED
        set(value) {
            launch.edit().putString("profile", value.name).apply()
        }

    var protection: Protection
        get() = Protection.entries.firstOrNull { it.name == launch.getString("protection", null) } ?: Protection.STRICT
        set(value) {
            launch.edit().putString("protection", value.name).apply()
        }

    /** The configuration committed by the last Connect, or null when none is committed. */
    fun committed(): RouterConfig? = try {
        val stored = launch.getString("committed", null) ?: return null
        val values = stored.lines().filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }
        RouterConfig(values + ("i2pcontrol.password" to custom()["i2pcontrol.password"]))
    } catch (e: Exception) {
        null
    }

    fun commit(config: RouterConfig): Boolean = launch.edit().putString("committed", config.export()).commit()

    var requested: Boolean
        get() = prefs.getBoolean("requested", false)
        set(value) {
            prefs.edit().putBoolean("requested", value).commit()
        }

    var autoCheck: Boolean
        get() = prefs.getBoolean("autoCheck", true)
        set(value) {
            prefs.edit().putBoolean("autoCheck", value).apply()
        }

    var blockScreenshots: Boolean
        get() = prefs.getBoolean("blockScreenshots", true)
        set(value) {
            prefs.edit().putBoolean("blockScreenshots", value).apply()
        }
}
