package org.hush.messenger.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.hush.messenger.R
import org.hush.messenger.store.Provider
import org.i2pandroid.core.suite.UmbraClient
import org.i2pandroid.design.FeatheredImageView
import org.i2pandroid.design.Icon
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Type

class OnboardingScreen : Screen() {
    private var provider: Provider? = null

    override fun build(): View {
        val chosen = provider ?: (if (UmbraClient(host).installed) Provider.UMBRA else Provider.EMBEDDED).also { provider = it }
        return ui.scroll(ui.column(gap = 12) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(FeatheredImageView(host, R.drawable.brand_art), LinearLayout.LayoutParams(ui.dp(190), ui.dp(190)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(ui.text("Hush", Type.Display, center = true))
            addView(ui.text("Private conversations with no accounts, no phone numbers and no servers.", Type.Body, p.muted, center = true))
            addView(ui.space(12))
            addView(feature(Icons.Lattice, "Post-quantum encryption", "Hybrid ML-KEM-768 and X25519 inside pinned TLS 1.3, end to end."))
            addView(feature(Icons.Network, "Peer to peer over I2P", "Messages travel directly between devices through encrypted tunnels."))
            addView(feature(Icons.Timer, "Messages that disappear", "Each conversation deletes messages on its own schedule."))
            addView(ui.section("Router").apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
            addView(ui.choices(listOf(Provider.UMBRA, Provider.EMBEDDED), chosen, { it.title }) { provider = it; refresh() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(ui.text(chosen.summary, Type.Small, p.muted).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
            addView(ui.space(12))
            addView(ui.primary("Get started", Icons.Arrow) {
                app.settings.provider = chosen
                app.settings.onboarded = true
                app.requestNotificationPermission()
                host.navigator.reset(HomeScreen())
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }, padH = 24, padTop = 8)
    }

    private fun feature(icon: Icon, title: String, detail: String): View = ui.row(gap = 16) {
        gravity = Gravity.TOP
        setPadding(0, ui.dp(6), 0, ui.dp(6))
        addView(ui.iconBadge(icon, sizeDp = 40))
        addView(ui.column(gap = 3) {
            addView(ui.text(title, Type.Subhead))
            addView(ui.text(detail, Type.Small, p.muted))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}

class StorageErrorScreen(private val detail: String) : Screen() {
    override fun build(): View = ui.column {
        gravity = Gravity.CENTER
        setPadding(ui.dp(16), 0, ui.dp(16), 0)
        addView(ui.empty(
            Icons.ShieldAlert,
            "Encrypted storage is unavailable",
            "Hush could not open its protected storage. Your data has not been changed. Restart the device and try again.",
            if (detail.isNotEmpty()) ui.mono(detail) else null,
        ))
    }
}
