package org.i2pandroid.design

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.PersistableBundle
import android.view.View
import android.view.WindowManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Renders [content] as a QR code: dark modules on a white tile, as scanners expect. */
class QrView(context: Context, private val content: String) : View(context) {
    private val matrix = QRCodeWriter().encode(
        content, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0),
    )
    private val ink = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL; isAntiAlias = false }
    private val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val modules = Path()
    private val rect = RectF()
    private var tileRadius = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w)
    }

    /** Snaps every module to whole device pixels so the code stays sharp at any size. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val n = matrix.width
        val quiet = QUIET_ZONE
        val unit = maxOf(1, minOf(w, h) / (n + 2 * quiet))
        val origin = (minOf(w, h) - unit * n) / 2
        tileRadius = minOf(20 * resources.displayMetrics.density, (origin - unit).coerceAtLeast(0).toFloat())
        modules.reset()
        for (y in 0 until n) {
            var x = 0
            while (x < n) {
                if (!matrix.get(x, y)) { x++; continue }
                val start = x
                while (x < n && matrix.get(x, y)) x++
                modules.addRect(
                    (origin + start * unit).toFloat(), (origin + y * unit).toFloat(),
                    (origin + x * unit).toFloat(), (origin + (y + 1) * unit).toFloat(), Path.Direction.CW,
                )
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, tileRadius, tileRadius, tile)
        canvas.drawPath(modules, ink)
    }

    private companion object {
        const val QUIET_ZONE = 3
    }
}

/** Groups a long code in blocks of [size] characters to make it easier to compare. */
fun groupForReading(value: String, size: Int = 4): String = value.chunked(size).joinToString(" ")

/** Copies [value], marking it sensitive so keyboards and clipboard previews do not show it. */
fun copySensitive(context: Context, label: String, value: String) {
    val clip = ClipData.newPlainText(label, value)
    clip.description.extras = PersistableBundle().apply {
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** Reads plain text from the clipboard, at most [limit] characters. Empty if there is none. */
fun readClipboard(context: Context, limit: Int = 4096): String =
    context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.take(limit).orEmpty()

/** Blocks screenshots, screen recording and recent-apps previews when [block] is true. */
fun applyScreenSecurity(activity: Activity, block: Boolean) {
    if (block) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!block)
}
