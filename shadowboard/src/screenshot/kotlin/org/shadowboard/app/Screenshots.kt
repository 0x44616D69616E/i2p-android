package org.shadowboard.app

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
import org.shadowboard.app.chess.Chess
import org.shadowboard.app.match.Match
import org.shadowboard.app.match.MatchConfig
import org.shadowboard.app.ui.GameScreen
import org.shadowboard.app.ui.HostScreen
import org.shadowboard.app.ui.JoinScreen
import org.shadowboard.app.ui.SettingsScreen
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class Screenshots {
    private fun shoot(name: String, setup: (MainActivity) -> Screen?) {
        Match.leave()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        setup(activity)?.let { activity.navigator.push(it) }
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
        val root = activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val out = File(System.getProperty("user.dir"), "build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun home() = shoot("shadowboard-home") { null }
    @Test fun join() = shoot("shadowboard-join") { JoinScreen() }
    @Test fun invite() = shoot("shadowboard-invite") { HostScreen() }
    @Test fun settings() = shoot("shadowboard-settings") { SettingsScreen() }

    @Test fun game() = shoot("shadowboard-game") {
        val g = Chess()
        listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1b5").forEach { g.play(it) }
        Match.startLocal(MatchConfig(5, 3, true), g)
        GameScreen()
    }
}
