package org.shadowboard.app

import android.content.Context
import org.shadowboard.app.match.Provider

class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var provider: Provider
        get() = Provider.entries.firstOrNull { it.name == prefs.getString("provider", null) } ?: Provider.UMBRA
        set(v) = prefs.edit().putString("provider", v.name).apply()

    var externalPort: Int
        get() = prefs.getInt("externalPort", 7656)
        set(v) = prefs.edit().putInt("externalPort", v).apply()

    var showHints: Boolean
        get() = prefs.getBoolean("hints", true)
        set(v) = prefs.edit().putBoolean("hints", v).apply()

    var boardTheme: Int
        get() = prefs.getInt("boardTheme", 0)
        set(v) = prefs.edit().putInt("boardTheme", v).apply()

    var blockScreenshots: Boolean
        get() = prefs.getBoolean("blockScreenshots", true)
        set(v) = prefs.edit().putBoolean("blockScreenshots", v).apply()
}
