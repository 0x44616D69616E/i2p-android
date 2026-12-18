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
    /** Renders an invitation code at phone size and checks that it decodes back to the same invitation. */
    @Test fun invitationCode() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val block = ByteArray(32) { (it * 7 + 3).toByte() }
        val dest = ByteArray(0).let { var d = it; repeat(11) { d += block }; d + ByteArray(32) { (it * 13).toByte() } + byteArrayOf(5, 0, 4, 0, 7, 0, 4) }
        val invitation = org.hush.messenger.model.Invitation("cd".repeat(32), org.i2pandroid.core.Encoding.i2pBase64Encode(dest))
        val code = invitation.encode()
        val view = org.i2pandroid.design.QrView(activity, code)
        val size = 588
        view.measure(android.view.View.MeasureSpec.makeMeasureSpec(size, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(size, android.view.View.MeasureSpec.EXACTLY))
        view.layout(0, 0, size, size)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(System.getProperty("user.dir"), "build/screenshots/hush-invitation-code.png").apply { parentFile!!.mkdirs() }
            .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val pixels = IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
        val source = com.google.zxing.RGBLuminanceSource(size, size, pixels)
        val result = com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source)))
        org.junit.Assert.assertEquals(code, result.text)
        org.junit.Assert.assertEquals(invitation, org.hush.messenger.model.Invitation.parse(result.text))
    }

    @Test fun about() = shoot("hush-about") { AboutScreen() }
}
