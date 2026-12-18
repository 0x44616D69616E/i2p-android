package org.i2pandroid.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View

/**
 * Rounded glass surface: a faint vertical gradient, a hairline in the accent colour and,
 * optionally, a neon glow drawn outside the bounds (parents must not clip children).
 */
class GlassDrawable(
    private val radius: Float,
    private val stroke: Int,
    private val strokeWidth: Float,
    private val top: Int,
    private val bottom: Int,
    private val glow: Int = 0,
    private val glowRadius: Float = 0f,
    private val gradientEnd: Int? = null,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        rect.set(bounds)
        fill.shader = if (gradientEnd != null) {
            LinearGradient(rect.left, 0f, rect.right, 0f, top, gradientEnd, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(0f, rect.top, 0f, rect.bottom, top, bottom, Shader.TileMode.CLAMP)
        }
    }

    override fun draw(canvas: Canvas) {
        if (glowRadius > 0f && glow != 0) {
            halo.color = Palette.alpha(glow, 0.02f)
            halo.setShadowLayer(glowRadius, 0f, 0f, glow)
            canvas.drawRoundRect(rect, radius, radius, halo)
        }
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (strokeWidth > 0f && stroke != 0) {
            line.color = stroke
            line.strokeWidth = strokeWidth
            val inset = strokeWidth / 2f
            canvas.drawRoundRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset, radius, radius, line)
        }
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        line.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Black screen with a soft glow of the app's tint near the top. */
class BackdropDrawable(private val palette: Palette) : Drawable() {
    private val paint = Paint()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val r = maxOf(bounds.width(), bounds.height()) * 0.75f
        paint.shader = RadialGradient(
            bounds.exactCenterX(), bounds.top + bounds.height() * 0.12f, r,
            intArrayOf(palette.tint, Palette.mix(palette.tint, palette.background, 0.65f), palette.background),
            floatArrayOf(0f, 0.38f, 1f), Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(palette.background)
        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/**
 * Draws an image, typically the launcher icon, feathered into the background:
 * its alpha falls off smoothly from the centre so no edge is visible.
 */
class FeatheredImageView(context: Context, resource: Int) : View(context) {
    private val bitmap: Bitmap = BitmapFactory.decodeResource(resources, resource) ?: run {
        val d = context.getDrawable(resource)!!
        Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).also { b ->
            d.setBounds(0, 0, 512, 512)
            d.draw(Canvas(b))
        }
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val dst = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = minOf(w, h) / 2f
        val stops = floatArrayOf(0f, 0.28f, 0.47f, 0.62f, 0.77f, 0.89f, 1f)
        val alphas = floatArrayOf(1f, 0.92f, 0.7f, 0.42f, 0.2f, 0.07f, 0f)
        mask.shader = RadialGradient(
            w / 2f, h * 0.47f, r, IntArray(alphas.size) { android.graphics.Color.argb((alphas[it] * 255).toInt(), 0, 0, 0) },
            stops, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        dst.set((width - size) / 2f, (height - size) / 2f, (width + size) / 2f, (height + size) / 2f)
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        canvas.drawBitmap(bitmap, null, dst, paint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), mask)
        canvas.restoreToCount(layer)
    }
}
