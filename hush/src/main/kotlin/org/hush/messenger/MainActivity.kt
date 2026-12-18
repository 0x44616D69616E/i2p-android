package org.hush.messenger

import android.content.Intent
import android.os.Build
import android.os.Bundle
import org.hush.messenger.store.Settings
import org.hush.messenger.store.Vault
import org.hush.messenger.ui.ConversationScreen
import org.hush.messenger.ui.HomeScreen
import org.hush.messenger.ui.OnboardingScreen
import org.hush.messenger.ui.StorageErrorScreen
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.SuiteActivity

class MainActivity : SuiteActivity() {
    override val palette: Palette = Palette.Hush
    lateinit var settings: Settings
        private set

    /** The open vault, or null if encrypted storage could not be opened. */
    var vault: Vault? = null
        private set
    private var failure = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        settings = Settings(this)
        vault = try {
            Vault.open(this)
        } catch (e: Exception) {
            failure = "${e.javaClass.simpleName}: ${e.message ?: "no details"}"
            null
        }
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openChat(intent)
    }

    override fun startScreen(): Screen = when {
        vault == null -> StorageErrorScreen(failure)
        !settings.onboarded -> OnboardingScreen()
        else -> HomeScreen()
    }

    override fun blockScreenshots(): Boolean = settings.blockScreenshots

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openChat(intent)
    }

    /** Opens the conversation a notification points to. */
    private fun openChat(intent: Intent?) {
        val chat = intent?.getStringExtra(EXTRA_CHAT) ?: return
        if (vault == null || !settings.onboarded) return
        navigator.reset(HomeScreen())
        navigator.push(ConversationScreen(chat))
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) requestPermission(android.Manifest.permission.POST_NOTIFICATIONS) {}
    }

    companion object {
        const val EXTRA_CHAT = "chat"
    }
}
