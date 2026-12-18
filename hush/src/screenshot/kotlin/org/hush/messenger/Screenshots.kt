package org.hush.messenger

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import org.hush.messenger.ui.AboutScreen
import org.hush.messenger.ui.AddContactScreen
import org.hush.messenger.ui.OnboardingScreen
import org.i2pandroid.design.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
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

    @Test fun storageError() = shoot("hush-storage-error", null)
    @Test fun onboarding() = shoot("hush-onboarding") { OnboardingScreen() }
    @Test fun addContact() = shoot("hush-add-contact") { AddContactScreen() }
    @Test fun about() = shoot("hush-about") { AboutScreen() }
}
