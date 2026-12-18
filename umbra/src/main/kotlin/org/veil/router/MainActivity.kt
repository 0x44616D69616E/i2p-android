package org.veil.router

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.SuiteActivity
import org.veil.router.config.ConfigStore
import org.veil.router.runtime.GuardService
import org.veil.router.ui.HomeScreen
import org.veil.router.ui.startWithProfile

class MainActivity : SuiteActivity() {
    override val palette: Palette = Palette.Umbra
    lateinit var store: ConfigStore
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        store = ConfigStore(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
    }

    override fun startScreen(): Screen = HomeScreen()

    override fun blockScreenshots(): Boolean = store.blockScreenshots

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_COMMAND)) {
            COMMAND_START -> {
                navigator.reset(HomeScreen())
                if (!GuardService.snapshots.value.requested) startWithProfile(this)
            }
            COMMAND_DISCONNECT_HELP -> disconnectHelp()
        }
    }

    /** Requests VPN consent when needed, then starts the guard and router. */
    fun connect() {
        val consent = VpnService.prepare(this)
        @Suppress("DEPRECATION")
        if (consent != null) startActivityForResult(consent, REQUEST_VPN) else GuardService.connect(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VPN && resultCode == Activity.RESULT_OK && VpnService.prepare(this) == null) GuardService.connect(this)
    }

    fun openVpnSettings() {
        try {
            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    /** Explains how to give other apps their internet back after an always-on disconnect. */
    fun disconnectHelp() {
        confirm(
            "Restore ordinary internet",
            "Android keeps Umbra's VPN active while Always-on is turned on. Open VPN settings, tap the gear next to Umbra, then turn off " +
                "Block connections without VPN and Always-on VPN. Protected apps stay blocked until you connect again.",
            "Open VPN settings",
            dismissLabel = "Close",
        ) { openVpnSettings() }
    }

    companion object {
        const val EXTRA_COMMAND = "command"
        const val COMMAND_START = "start"
        const val COMMAND_DISCONNECT_HELP = "disconnectHelp"
        private const val REQUEST_VPN = 7
    }
}

/** Entry point for suite clients; requires the suite permission and forwards to the main screen. */
class StartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val command = if (intent?.action == org.i2pandroid.core.suite.GuardContract.ACTION_DISCONNECT_HELP) {
            MainActivity.COMMAND_DISCONNECT_HELP
        } else {
            MainActivity.COMMAND_START
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_COMMAND, command)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        finish()
    }
}
