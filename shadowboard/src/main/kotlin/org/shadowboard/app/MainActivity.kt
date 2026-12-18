package org.shadowboard.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.SuiteActivity
import org.shadowboard.app.match.Invitation
import org.shadowboard.app.match.Match
import org.shadowboard.app.match.Mode
import org.shadowboard.app.ui.ConfirmJoinScreen
import org.shadowboard.app.ui.GameScreen
import org.shadowboard.app.ui.HomeScreen

class MainActivity : SuiteActivity() {
    override val palette: Palette = Palette.Shadowboard
    lateinit var settings: Settings
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = Settings(this)
        super.onCreate(savedInstanceState)
        if (Match.mode != Mode.NONE) navigator.push(GameScreen())
        if (savedInstanceState == null) accept(intent)
    }

    override fun startScreen(): Screen = HomeScreen()

    override fun blockScreenshots(): Boolean = settings.blockScreenshots

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    /** Opens an invitation received through a link, after the user confirms it. */
    private fun accept(intent: Intent?) {
        val data = intent?.dataString ?: return
        if (intent.action != Intent.ACTION_VIEW || !data.startsWith(Invitation.PREFIX) || data.length > 256) return
        navigator.reset(HomeScreen())
        navigator.push(ConfirmJoinScreen(data))
    }

    /** Asks once for notification access so an active match stays visible in the shade. */
    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) requestPermission(android.Manifest.permission.POST_NOTIFICATIONS) {}
    }
}
