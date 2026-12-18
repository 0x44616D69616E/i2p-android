package org.i2pandroid.design

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * One screen of an app. [build] creates its views from current state; [refresh] rebuilds them,
 * keeping the scroll position. Work started in [onShown] lives in [scope] until the screen is
 * hidden or the app goes to the background.
 */
abstract class Screen {
    lateinit var host: SuiteActivity
        internal set
    val ui: Ui get() = host.ui
    val p: Palette get() = host.palette

    /** Active while the screen is visible. */
    var scope: CoroutineScope = CoroutineScope(Job().apply { cancel() })
        private set

    internal val frame: FrameLayout by lazy { FrameLayout(host).apply { clipChildren = false } }
    private var scrollTag = 0

    abstract fun build(): View

    /** Called each time the screen becomes visible. */
    open fun onShown() = Unit

    /** Called when the screen stops being visible. */
    open fun onHidden() = Unit

    /** Return true to consume a back gesture. */
    open fun onBack(): Boolean = false

    /** Rebuilds the screen from current state. */
    fun refresh() {
        if (!::host.isInitialized) return
        val scrolls = HashMap<Int, Int>()
        collectScroll(frame, scrolls)
        frame.removeAllViews()
        frame.addView(build(), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (scrolls.isNotEmpty()) frame.post { restoreScroll(frame, scrolls) }
    }

    /** Rebuilds whenever [flow] emits, while visible. */
    fun <T> observe(flow: Flow<T>, action: (T) -> Unit = { refresh() }) {
        scope.launch { flow.collect { action(it) } }
    }

    /** Runs [action] every [periodMs] while visible. */
    fun every(periodMs: Long, action: () -> Unit) {
        scope.launch {
            while (true) {
                delay(periodMs)
                action()
            }
        }
    }

    internal fun show() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        onShown()
    }

    internal fun hide() {
        scope.cancel()
        onHidden()
    }

    private fun collectScroll(view: View, out: HashMap<Int, Int>) {
        if (view is ScrollView) {
            out[out.size] = view.scrollY
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) collectScroll(view.getChildAt(i), out)
    }

    private fun restoreScroll(view: View, values: HashMap<Int, Int>) {
        scrollTag = 0
        fun walk(v: View) {
            if (v is ScrollView) values[scrollTag++]?.let { v.scrollTo(0, it) }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(view)
    }

    // region Page building

    /**
     * Standard page: top bar, scrolling content and an optional pinned [bottom] area.
     * [onBackPressed] null hides the back button.
     */
    fun page(
        title: String,
        subtitle: String? = null,
        onBackPressed: (() -> Unit)? = { host.navigator.pop() },
        actions: List<View> = emptyList(),
        bottom: View? = null,
        scroll: Boolean = true,
        content: LinearLayout.() -> Unit,
    ): View = ui.column {
        addView(topBar(title, subtitle, onBackPressed, actions))
        val body = ui.column(gap = 12) { content() }
        if (scroll) {
            addView(ui.scroll(body), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16))
            addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        if (bottom != null) addView(bottom)
    }

    fun topBar(title: String, subtitle: String? = null, onBackPressed: (() -> Unit)? = null, actions: List<View> = emptyList()): View = ui.row(gap = 6) {
        setPadding(ui.dp(if (onBackPressed != null) 6 else 20), ui.dp(14), ui.dp(16), ui.dp(10))
        minimumHeight = ui.dp(68)
        if (onBackPressed != null) addView(ui.iconButton(Icons.Back, "Back", p.text, outlined = false, onClick = onBackPressed))
        addView(ui.column(gap = 2) {
            addView(ui.text(title, if (onBackPressed != null) Type.Heading else Type.Title, lines = 1).apply { isAccessibilityHeading = true })
            if (!subtitle.isNullOrEmpty()) addView(ui.text(subtitle, Type.Caption, p.muted, lines = 2))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        for (a in actions) addView(a)
    }

    /** Floating glass navigation bar. */
    fun <T> navBar(items: List<NavItem<T>>, selected: T, onSelect: (T) -> Unit): View = FrameLayout(host).apply {
        clipChildren = false
        clipToPadding = false
        setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(14))
        addView(ui.row {
            background = GlassDrawable(ui.dpf(22), Palette.alpha(p.accent, 0.2f), maxOf(1f, ui.dpf(1)), Palette.mix(p.background, p.tint, 0.35f), Palette.mix(p.background, p.tint, 0.2f))
            setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
            for (item in items) {
                val on = item.key == selected
                val color = if (on) p.accent else p.faint
                addView(ui.column(gap = 4) {
                    gravity = Gravity.CENTER
                    minimumHeight = ui.dp(52)
                    addView(ui.icon(item.icon, color, 22).apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL })
                    addView(ui.text(item.label, Type.Caption, color).apply {
                        gravity = Gravity.CENTER
                        typeface = ui.typeface(if (on) Type.Subhead else Type.Caption)
                    })
                    contentDescription = item.label + if (on) ", selected" else ""
                    isSelected = on
                    ui.clickable(this, { if (!on) onSelect(item.key) }, radius = 16)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // endregion
}

data class NavItem<T>(val key: T, val label: String, val icon: Icon)

/** Back stack of [Screen]s with short slide-and-fade transitions. */
class Navigator internal constructor(private val host: SuiteActivity, private val container: FrameLayout) {
    private val stack = ArrayList<Screen>()
    private var visible = false

    val current: Screen? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    fun push(screen: Screen) = transition(forward = true) { stack.add(screen) }

    fun pop(): Boolean {
        if (stack.size <= 1) {
            host.finish()
            return false
        }
        transition(forward = false) { stack.removeAt(stack.lastIndex) }
        return true
    }

    fun replace(screen: Screen) = transition(forward = true) {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        stack.add(screen)
    }

    fun reset(screen: Screen) = transition(forward = false) {
        stack.clear()
        stack.add(screen)
    }

    /** True if any screen on the stack satisfies [predicate]. */
    fun contains(predicate: (Screen) -> Boolean) = stack.any(predicate)

    internal fun back() {
        val top = current ?: return host.finish()
        if (!top.onBack()) pop()
    }

    internal fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        current?.let { if (value) it.show() else it.hide() }
    }

    private fun transition(forward: Boolean, change: () -> Unit) {
        val old = current
        if (old != null && visible) old.hide()
        change()
        val next = current ?: return
        next.host = host
        next.refresh()
        val incoming = next.frame
        (incoming.parent as? ViewGroup)?.removeView(incoming)
        container.addView(incoming, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val outgoing = old?.frame?.takeIf { it !== incoming && it.parent === container }
        val shift = host.ui.dpf(28) * if (forward) 1 else -1
        incoming.alpha = 0f
        incoming.translationX = shift
        incoming.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        outgoing?.animate()?.alpha(0f)?.translationX(-shift)?.setDuration(160)?.withEndAction { container.removeView(outgoing) }?.start()
        for (i in container.childCount - 1 downTo 0) {
            val child = container.getChildAt(i)
            if (child !== incoming && child !== outgoing) container.removeView(child)
        }
        if (visible) next.show()
        incoming.post { incoming.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) }
    }
}

/**
 * Base activity for suite apps: edge to edge on a neon backdrop, screen security,
 * a [Navigator] and in-app notices, using platform APIs only.
 */
abstract class SuiteActivity : Activity() {
    abstract val palette: Palette
    lateinit var ui: Ui
        private set
    lateinit var navigator: Navigator
        private set
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout

    /** The first screen. */
    abstract fun startScreen(): Screen

    /** Whether to block screenshots and hide the window from recent-apps previews. */
    abstract fun blockScreenshots(): Boolean

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this, palette)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        window.isNavigationBarContrastEnforced = false
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        applyScreenSecurity(this, blockScreenshots())
        root = FrameLayout(this).apply { background = BackdropDrawable(palette) }
        content = FrameLayout(this).apply { clipChildren = false }
        root.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            else @Suppress("DEPRECATION") android.graphics.Insets.of(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            content.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(root)
        navigator = Navigator(this, content)
        navigator.push(startScreen())
    }

    override fun onStart() {
        super.onStart()
        navigator.setVisible(true)
    }

    override fun onStop() {
        navigator.setVisible(false)
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        navigator.back()
    }

    fun setScreenshotsBlocked(block: Boolean) = applyScreenSecurity(this, block)

    /** Shows a short notice above the content. */
    fun notice(message: String) {
        val view = ui.text(message, Type.Small, palette.text).apply {
            background = GlassDrawable(ui.dpf(14), Palette.alpha(palette.accent, 0.35f), maxOf(1f, ui.dpf(1)), Palette.mix(palette.background, palette.tint, 0.6f), Palette.mix(palette.background, palette.tint, 0.4f))
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = content.paddingBottom + ui.dp(96)
            leftMargin = ui.dp(24)
            rightMargin = ui.dp(24)
        }
        root.addView(view, params)
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(150).start()
        view.postDelayed({ view.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(view) }.start() }, 2400)
    }

    /** A confirmation dialog in the suite style. */
    fun confirm(
        title: String,
        message: String,
        confirmLabel: String,
        destructive: Boolean = false,
        dismissLabel: String = "Cancel",
        onDismiss: () -> Unit = {},
        onConfirm: () -> Unit,
    ) = dialog { dialog ->
        addView(ui.text(title, Type.Heading).apply { isAccessibilityHeading = true })
        addView(ui.text(message, Type.Body, palette.muted))
        addView(ui.space(8))
        addView(ui.equalRow(10,
            ui.secondary(dismissLabel, tone = Tone.Neutral) { dialog.dismiss(); onDismiss() },
            if (destructive) ui.secondary(confirmLabel, tone = Tone.Critical) { dialog.dismiss(); onConfirm() }
            else ui.primary(confirmLabel) { dialog.dismiss(); onConfirm() },
        ))
    }

    /** A glass dialog whose content is built by [content]. */
    fun dialog(dismissable: Boolean = true, content: LinearLayout.(Dialog) -> Unit): Dialog {
        val d = Dialog(this)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setDimAmount(0.7f)
        if (blockScreenshots()) d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        d.setCancelable(dismissable)
        val body = ui.column(gap = 12) {
            background = GlassDrawable(ui.dpf(24), Palette.alpha(palette.accent, 0.35f), maxOf(1f, ui.dpf(1)), Palette.mix(palette.background, palette.tint, 0.7f), Palette.mix(palette.background, palette.tint, 0.35f))
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(16))
            content(d)
        }
        val wrap = FrameLayout(this).apply {
            setPadding(ui.dp(20), 0, ui.dp(20), 0)
            addView(body, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        d.setContentView(wrap)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        d.show()
        return d
    }

    private val permissionCallbacks = HashMap<Int, (Boolean) -> Unit>()
    private var nextPermissionRequest = 100

    /** Requests [permission] if needed, then calls [callback] with whether it is granted. */
    fun requestPermission(permission: String, callback: (Boolean) -> Unit) {
        if (checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) return callback(true)
        val code = nextPermissionRequest++
        permissionCallbacks[code] = callback
        requestPermissions(arrayOf(permission), code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        permissionCallbacks.remove(requestCode)?.invoke(grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
}
