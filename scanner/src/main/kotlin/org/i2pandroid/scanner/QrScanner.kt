package org.i2pandroid.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Palette
import org.i2pandroid.design.SuiteActivity
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import java.util.concurrent.Executor

/**
 * Asks for the camera only now, when the user chose to scan, then shows a scanner.
 * [accept] returns null to accept a code and close, or a message explaining why it was rejected.
 */
fun SuiteActivity.scanQr(prompt: String, accept: (String) -> String?) {
    requestPermission(Manifest.permission.CAMERA) { granted ->
        if (!granted) {
            notice("Camera access was not granted. You can paste the invitation instead.")
            return@requestPermission
        }
        ScannerDialog(this, prompt, accept).show()
    }
}

private class ScannerDialog(private val activity: SuiteActivity, prompt: String, private val accept: (String) -> String?) {
    private val ui = activity.ui
    private val p = activity.palette
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    private val camera = CameraPreview(activity) { text -> activity.runOnUiThread { handle(text) } }
    private val status = ui.text(prompt, Type.Body, p.text, center = true)
    private var done = false

    init {
        val frame = FrameLayout(activity).apply {
            setBackgroundColor(p.background)
            addView(camera.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(Viewfinder(activity, p), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(ui.column(gap = 14) {
                setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(28))
                gravity = Gravity.CENTER_HORIZONTAL
                status.background = GlassDrawable(ui.dpf(16), Palette.alpha(p.accent, 0.3f), maxOf(1f, ui.dpf(1)), 0xCC000000.toInt(), 0xCC000000.toInt())
                status.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
                status.accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
                addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(ui.secondary("Close", Icons.Close, tone = Tone.Neutral) { dialog.dismiss() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        dialog.setContentView(frame)
        if (activity.blockScreenshots()) dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnDismissListener { camera.stop() }
    }

    fun show() {
        dialog.show()
        camera.start()
    }

    private fun handle(text: String) {
        if (done) return
        val problem = accept(text)
        if (problem == null) {
            done = true
            dialog.dismiss()
        } else {
            status.text = problem
            status.setTextColor(p.caution)
        }
    }
}

/** Square guide drawn over the preview. */
private class Viewfinder(context: Context, private val p: Palette) : android.view.View(context) {
    private val density = resources.displayMetrics.density
    private val shade = android.graphics.Paint().apply { color = 0x99000000.toInt() }
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 3 * density
        color = p.accent
        setShadowLayer(12 * density, 0f, 0f, p.accent)
    }
    private val rect = android.graphics.RectF()
    private val path = android.graphics.Path()

    override fun onDraw(canvas: android.graphics.Canvas) {
        val size = minOf(width, height) * 0.68f
        val left = (width - size) / 2f
        val top = height * 0.38f - size / 2f
        rect.set(left, top, left + size, top + size)
        path.reset()
        path.fillType = android.graphics.Path.FillType.EVEN_ODD
        path.addRect(0f, 0f, width.toFloat(), height.toFloat(), android.graphics.Path.Direction.CW)
        path.addRoundRect(rect, 24 * density, 24 * density, android.graphics.Path.Direction.CW)
        canvas.drawPath(path, shade)
        canvas.drawRoundRect(rect, 24 * density, 24 * density, line)
    }
}

/** Camera2 preview on a [TextureView] that decodes QR codes from the luminance plane. */
private class CameraPreview(private val context: Context, private val onCode: (String) -> Unit) {
    val view = TextureView(context)
    private val manager = context.getSystemService(CameraManager::class.java)
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var size = Size(1280, 720)
    @Volatile private var stopped = false
    private val decoder = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }

    fun start() {
        stopped = false
        thread = HandlerThread("qr-camera").also { it.start() }
        handler = Handler(thread!!.looper)
        if (view.isAvailable) open() else view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = open()
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = transform()
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
    }

    fun stop() {
        stopped = true
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        session = null
        device = null
        reader = null
        thread?.quitSafely()
        thread = null
        handler = null
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull() ?: return
        val map = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        size = map.getOutputSizes(ImageFormat.YUV_420_888)
            .filter { it.width <= 1920 && it.height <= 1080 }
            .maxByOrNull { it.width * it.height } ?: Size(1280, 720)
        transform()
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (stopped) { camera.close(); return }
                    device = camera
                    configure(camera)
                }
                override fun onDisconnected(camera: CameraDevice) = camera.close()
                override fun onError(camera: CameraDevice, error: Int) = camera.close()
            }, handler)
        } catch (_: Exception) {
        }
    }

    private fun configure(camera: CameraDevice) {
        val texture = view.surfaceTexture ?: return
        texture.setDefaultBufferSize(size.width, size.height)
        val previewSurface = Surface(texture)
        val imageReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = imageReader
        var busy = false
        imageReader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            if (busy || stopped) { image.close(); return@setOnImageAvailableListener }
            busy = true
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val stride = plane.rowStride
                val data = ByteArray(buffer.remaining())
                buffer.get(data)
                val source = PlanarYUVLuminanceSource(data, stride, image.height, 0, 0, image.width, image.height, false)
                val result = try {
                    decoder.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
                } catch (_: NotFoundException) {
                    null
                } finally {
                    decoder.reset()
                }
                result?.text?.let(onCode)
            } catch (_: Exception) {
            } finally {
                image.close()
                busy = false
            }
        }, handler)
        val outputs = listOf(OutputConfiguration(previewSurface), OutputConfiguration(imageReader.surface))
        val executor = Executor { r -> handler?.post(r) }
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (stopped) { s.close(); return }
                session = s
                val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(previewSurface)
                    addTarget(imageReader.surface)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }
                try { s.setRepeatingRequest(request.build(), null, handler) } catch (_: Exception) {}
            }
            override fun onConfigureFailed(s: CameraCaptureSession) = s.close()
        }))
    }

    /** Centre-crops the portrait preview so it is not stretched. */
    private fun transform() {
        view.post {
            val w = view.width.toFloat()
            val h = view.height.toFloat()
            if (w == 0f || h == 0f) return@post
            val contentW = minOf(size.width, size.height).toFloat()
            val contentH = maxOf(size.width, size.height).toFloat()
            val scale = maxOf(w / contentW, h / contentH)
            val m = Matrix()
            m.setScale(contentW * scale / w, contentH * scale / h, w / 2f, h / 2f)
            view.setTransform(m)
        }
    }
}
