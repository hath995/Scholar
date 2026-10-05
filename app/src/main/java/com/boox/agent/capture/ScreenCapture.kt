package com.boox.agent.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * Holds a MediaProjection screen session. The user grants consent from the UI
 * (Capture button); while active the latest screen frame is kept so a tool can
 * OCR whatever is on screen (e.g. a note the user opened in the native app).
 */
object ScreenCapture {
    @Volatile
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var width = 0
    private var height = 0

    @Volatile
    private var latest: Bitmap? = null

    val active: Boolean get() = projection != null

    fun intentFor(ctx: Context): Intent =
        manager(ctx).createScreenCaptureIntent()

    fun start(ctx: Context, resultCode: Int, data: Intent) {
        stop()
        val mp = manager(ctx).getMediaProjection(resultCode, data) ?: return
        val metrics = DisplayMetrics().also {
            @Suppress("DEPRECATION")
            (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getMetrics(it)
        }
        width = metrics.widthPixels
        height = metrics.heightPixels
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                latest = toBitmap(image)
            } finally {
                image.close()
            }
        }, Handler(Looper.getMainLooper()))
        display = mp.createVirtualDisplay(
            "boox-agent", width, height, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null,
        )
        this.reader = reader
        mp.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() = stop()
            },
            Handler(Looper.getMainLooper()),
        )
        projection = mp
    }

    fun capture(): Bitmap? = latest

    fun stop() {
        display?.release()
        reader?.close()
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
        latest?.recycle()
        latest = null
    }

    private fun manager(ctx: Context) =
        ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

    private fun toBitmap(image: android.media.Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val bmp = Bitmap.createBitmap(
            width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888,
        )
        bmp.copyPixelsFromBuffer(buffer)
        return if (rowPadding == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, width, height)
    }
}
