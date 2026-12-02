package ru.waterlily.collector

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.util.concurrent.Executors

/**
 * Local-only screen OCR. It never saves screenshots and never clicks the game.
 * Captures are processed only while Accessibility reports the selected game as foreground.
 */
class ScreenCaptureOcrService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val ocrExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var lastFrameAt = 0L
    @Volatile private var lastText = ""
    @Volatile private var tess: TessBaseAPI? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (data == null || resultCode == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        startProjection(resultCode, data)
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Распознавание экрана", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Waterlily Collector")
                .setContentText("Локально распознаёт текст выбранной игры")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Waterlily Collector")
                .setContentText("Распознавание текста")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
        }
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = manager.getMediaProjection(resultCode, data)
            projection = mediaProjection
            mediaProjection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, Handler(mainLooper))

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi

            captureThread = HandlerThread("WaterlilyScreenCapture").also { it.start() }
            captureHandler = Handler(captureThread!!.looper)
            imageReader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener({ reader ->
                val now = System.currentTimeMillis()
                if (now - lastFrameAt < 1400L) {
                    reader.acquireLatestImage()?.close()
                } else {
                    val image = reader.acquireLatestImage()
                    if (image != null) {
                        lastFrameAt = now
                        processImage(image)
                    }
                }
            }, captureHandler)

            virtualDisplay = mediaProjection.createVirtualDisplay(
                "WaterlilyCollectorOCR",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader!!.surface,
                null,
                captureHandler
            )
        } catch (_: Throwable) {
            stopSelf()
        }
    }

    private fun processImage(image: Image) {
        val bitmap = try {
            imageToBitmap(image)
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        } ?: return

        val prefs = getSharedPreferences("collector_settings", MODE_PRIVATE)
        val target = prefs.getString("target_app_package", null)
        val active = prefs.getString("active_package", null)
        if (target.isNullOrBlank() || active != target) {
            bitmap.recycle()
            return
        }

        ocrExecutor.execute {
            try {
                val engine = getTesseract() ?: return@execute
                engine.setImage(bitmap)
                val recognized = engine.getUTF8Text()?.trim().orEmpty()
                if (recognized.length >= 3 && recognized != lastText) {
                    lastText = recognized
                    appendOcrText(recognized)
                }
            } catch (_: Throwable) {
                // Keep the capture service alive; the next frame may still be recognized.
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val result = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        if (result !== padded) padded.recycle()
        return result
    }

    @Synchronized
    private fun getTesseract(): TessBaseAPI? {
        tess?.let { return it }
        val root = File(filesDir, "tesseract")
        val data = File(root, "tessdata")
        val model = File(data, "rus.traineddata")
        if (!model.exists()) {
            data.mkdirs()
            assets.open("tessdata/rus.traineddata").use { input ->
                model.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val api = TessBaseAPI()
        if (!api.init(root.absolutePath, "rus")) {
            api.recycle()
            return null
        }
        tess = api
        return api
    }

    private fun appendOcrText(text: String) {
        val file = File(filesDir, "ocr_capture.log")
        synchronized(LOG_LOCK) {
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val tail = file.readLines().takeLast(30).joinToString("\n", postfix = "\n")
                file.writeText(tail)
            }
            file.appendText("\n--- ${System.currentTimeMillis()} ---\n$text\n")
        }
    }

    override fun onDestroy() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { imageReader?.close() }
        runCatching { projection?.stop() }
        runCatching { tess?.recycle() }
        tess = null
        ocrExecutor.shutdownNow()
        captureThread?.quitSafely()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "ru.waterlily.collector.STOP_OCR"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        private const val CHANNEL_ID = "waterlily_ocr"
        private const val NOTIFICATION_ID = 4207
        private const val MAX_LOG_BYTES = 512_000L
        private val LOG_LOCK = Any()
    }
}
