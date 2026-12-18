package org.veil.browser

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import org.i2pandroid.design.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.veil.browser.ui.NetworkScreen
import org.veil.browser.ui.SettingsScreen
import org.veil.browser.ui.TabsScreen
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi", application = Application::class)
class Screenshots {
    private fun shoot(name: String, screen: (() -> Screen)?) {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        screen?.let { activity.navigator.push(it()) }
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
        val root = activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val out = File(System.getProperty("user.dir"), "build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun start() = shoot("veil-start", null)
    @Test fun privacy() = shoot("veil-privacy") { SettingsScreen() }
    @Test fun network() = shoot("veil-network") { NetworkScreen() }
    @Test fun tabs() = shoot("veil-tabs") { TabsScreen() }
}
