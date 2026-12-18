package org.i2pandroid.design

import android.graphics.Color

/** Emphasis of a message, pill or button. */
enum class Tone { Neutral, Accent, Positive, Caution, Critical }

/**
 * Colours of one application. Every app is neon glass on black; only the accent family,
 * taken from the app's launcher icon, differs.
 */
class Palette(
    val accent: Int,
    val accent2: Int,
    val tint: Int,
    val text: Int,
    val muted: Int,
    val faint: Int,
) {
    val background: Int = Color.BLACK
    val onAccent: Int = mix(Color.BLACK, accent, 0.06f)
    val glassTop: Int = Color.argb(18, 255, 255, 255)
    val glassBottom: Int = Color.argb(6, 255, 255, 255)
    val hairline: Int = alpha(accent, 0.22f)
    val surface: Int = mix(Color.BLACK, tint, 0.55f)
    val positive: Int = 0xFF3DDC97.toInt()
    val caution: Int = 0xFFFFC453.toInt()
    val critical: Int = 0xFFFF5C6C.toInt()

    fun tone(tone: Tone): Int = when (tone) {
        Tone.Neutral -> muted
        Tone.Accent -> accent
        Tone.Positive -> positive
        Tone.Caution -> caution
        Tone.Critical -> critical
    }

    companion object {
        val Umbra = Palette(0xFF22F0DC.toInt(), 0xFF00A8A0.toInt(), 0xFF04302C.toInt(), 0xFFF2FFFD.toInt(), 0xFF9FD9D3.toInt(), 0xFF5E8F8A.toInt())
        val Hush = Palette(0xFFA855FF.toInt(), 0xFFFF3D9A.toInt(), 0xFF2A0B4A.toInt(), 0xFFF7F2FF.toInt(), 0xFFBBA8D6.toInt(), 0xFF7E6C9A.toInt())
        val Veil = Palette(0xFF4CC3FF.toInt(), 0xFF9BE3FF.toInt(), 0xFF06233F.toInt(), 0xFFEEF8FF.toInt(), 0xFF9CC6E4.toInt(), 0xFF5E7F96.toInt())
        val Shadowboard = Palette(0xFF39FF6A.toInt(), 0xFF0F8A35.toInt(), 0xFF062B12.toInt(), 0xFFEFFFF2.toInt(), 0xFF8FC99C.toInt(), 0xFF5F8E69.toInt())

        /** [color] with its alpha scaled to [fraction]. */
        fun alpha(color: Int, fraction: Float): Int =
            Color.argb((Color.alpha(color) * fraction).toInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        /** Linear mix from [a] to [b]. */
        fun mix(a: Int, b: Int, t: Float): Int = Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).toInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
        )
    }
}
