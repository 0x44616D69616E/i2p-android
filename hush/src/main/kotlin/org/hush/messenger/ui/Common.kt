package org.hush.messenger.ui

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hush.messenger.MainActivity
import org.hush.messenger.service.MessagingService
import org.hush.messenger.service.NetState
import org.hush.messenger.service.Phase
import org.hush.messenger.store.Vault
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

internal val Screen.app: MainActivity get() = host as MainActivity
internal val Screen.vault: Vault get() = app.vault!!
internal val net: NetState get() = MessagingService.states.value

/**
 * A screen whose content comes from the vault. [load] runs off the main thread whenever the vault
 * or the connection changes; [build] then renders [data].
 */
abstract class VaultScreen<T> : Screen() {
    protected var data: T? = null
    private var loaded = false

    abstract fun load(vault: Vault): T

    override fun onShown() {
        observe(vault.changes) { reload() }
        observe(MessagingService.states) { if (loaded) refresh() }
    }

    protected fun reload() {
        scope.launch {
            data = withContext(Dispatchers.IO) { runCatching { load(vault) }.getOrNull() }
            loaded = true
            refresh()
        }
    }

    /** Runs [work] off the main thread, then [then] on it. */
    protected fun io(work: (Vault) -> Unit, then: () -> Unit = {}) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { work(vault) }.isSuccess }
            if (ok) then() else host.notice("That didn't work. Try again.")
        }
    }
}

internal fun Screen.avatar(name: String, sizeDp: Int = 46, online: Boolean = false): View = FrameLayout(host).apply {
    val initials = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    addView(ui.text(initials, Type.Subhead, p.accent).apply {
        gravity = Gravity.CENTER
        textSize = sizeDp * 0.36f
        background = GlassDrawable(ui.dpf(sizeDp), Palette.alpha(p.accent, 0.45f), maxOf(1f, ui.dpf(1)), Palette.alpha(p.accent, 0.22f), Palette.alpha(p.accent2, 0.1f))
    }, FrameLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp)))
    if (online) {
        val d = (sizeDp * 0.3f).toInt()
        addView(View(host).apply {
            background = GlassDrawable(ui.dpf(d), p.background, ui.dpf(2), p.positive, p.positive, p.positive, ui.dpf(6))
            contentDescription = "Online"
        }, FrameLayout.LayoutParams(ui.dp(d), ui.dp(d), Gravity.BOTTOM or Gravity.END))
    }
    layoutParams = LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp))
}

internal fun Screen.connectionPill(state: NetState = net): View = when (state.phase) {
    Phase.ONLINE -> ui.pill("Online", Tone.Positive, dot = true)
    Phase.STARTING -> ui.pill("Connecting", Tone.Accent, dot = true)
    Phase.FAILED -> ui.pill("Offline", Tone.Caution)
    Phase.OFFLINE -> ui.pill("Offline", Tone.Neutral)
}

fun formatTime(at: Long): String {
    if (at <= 0) return ""
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = at }
    return if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) {
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    } else {
        DateFormat.getDateInstance(DateFormat.SHORT).format(Date(at))
    }
}

fun remaining(deadline: Long, now: Long): String {
    if (deadline <= 0) return ""
    val s = ((deadline - now) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m"
        s < 86_400 -> "${s / 3600}h"
        else -> "${s / 86_400}d"
    }
}
