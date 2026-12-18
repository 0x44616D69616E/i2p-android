package org.veil.router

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
import org.veil.router.ui.DiagnosticsScreen
import org.veil.router.ui.HelpScreen
import org.veil.router.ui.HomeScreen
import org.veil.router.ui.ProfileScreen
import org.veil.router.ui.Tab
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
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

    @Test fun status() = shoot("umbra-status", null)
    @Test fun apps() = shoot("umbra-apps") { HomeScreen(Tab.APPS) }
    @Test fun settings() = shoot("umbra-settings") { HomeScreen(Tab.SETTINGS) }
    @Test fun profile() = shoot("umbra-profile") { ProfileScreen() }
    @Test fun help() = shoot("umbra-help") { HelpScreen() }
    @Test fun diagnostics() = shoot("umbra-diagnostics") { DiagnosticsScreen() }
}
