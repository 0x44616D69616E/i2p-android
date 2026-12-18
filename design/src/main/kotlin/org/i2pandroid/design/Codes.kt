package org.i2pandroid.design

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2),
    )
    private val module = Paint().apply { color = Color.BLACK }
    private val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var bitmap: Bitmap? = null
    private val rect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = 20 * resources.displayMetrics.density
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, tile)
        val b = bitmap ?: Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).also { bm ->
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) bm.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
            bitmap = bm
        }
        val inset = width * 0.04f
        canvas.drawBitmap(b, null, RectF(inset, inset, width - inset, height - inset), module)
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
