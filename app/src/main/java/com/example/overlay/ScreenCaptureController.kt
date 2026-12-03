package com.example.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "ScreenCaptureController"

class ScreenCaptureController(
    private val context: Context,
    private val onProjectionStopped: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val lock = Any()
    private var cachedBitmap: Bitmap? = null
    private val isActive = AtomicBoolean(false)

    private var captureWidth: Int = 720
    private var captureHeight: Int = 1280
    private var captureDensity: Int = DisplayMetrics.DENSITY_DEFAULT

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by user or system.")
            release()
            mainHandler.post { onProjectionStopped() }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0 && (width != captureWidth || height != captureHeight)) {
                Log.d(TAG, "Captured content resized to ${width}x$height")
                resizeVirtualDisplay(width, height)
            }
        }
    }

    fun start(resultCode: Int, data: Intent): Boolean {
        release()
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, data) ?: return false

        val bounds = resolveScreenMetrics()
        captureWidth = bounds.first
        captureHeight = bounds.second
        captureDensity = bounds.third

        val thread = HandlerThread("DunkGuideCapture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection

        setupImageReaderAndDisplay(projection, captureWidth, captureHeight, captureDensity, handler)
        isActive.set(true)
        return true
    }

    private fun resolveScreenMetrics(): Triple<Int, Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = context.resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rect = wm.maximumWindowMetrics.bounds
            Triple(rect.width().coerceAtLeast(360), rect.height().coerceAtLeast(640), density)
        } else {
            val dm = context.resources.displayMetrics
            Triple(dm.widthPixels.coerceAtLeast(360), dm.heightPixels.coerceAtLeast(640), density)
        }
    }

    private fun setupImageReaderAndDisplay(
        projection: MediaProjection,
        width: Int,
        height: Int,
        density: Int,
        handler: Handler
    ) {
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (e: Exception) {
                Log.w(TAG, "acquireLatestImage error", e)
                null
            }
            if (image != null) {
                try {
                    val bmp = imageToBitmap(image)
                    if (bmp != null) {
                        synchronized(lock) {
                            cachedBitmap?.recycle()
                            cachedBitmap = bmp
                        }
                    }
                } finally {
                    image.close()
                }
            }
        }, handler)

        imageReader = reader
        virtualDisplay = projection.createVirtualDisplay(
            "DunkGuideScreenCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun resizeVirtualDisplay(newWidth: Int, newHeight: Int) {
        val projection = mediaProjection ?: return
        val handler = captureHandler ?: return
        try {
            virtualDisplay?.release()
            imageReader?.close()
            captureWidth = newWidth
            captureHeight = newHeight
            setupImageReaderAndDisplay(projection, newWidth, newHeight, captureDensity, handler)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resize virtual display", e)
        }
    }

    suspend fun captureLatestBitmap(): Bitmap? = withContext(Dispatchers.Default) {
        if (!isActive.get()) return@withContext null

        val freshImage = try {
            imageReader?.acquireLatestImage()
        } catch (e: Exception) {
            null
        }

        if (freshImage != null) {
            try {
                val bmp = imageToBitmap(freshImage)
                if (bmp != null) {
                    synchronized(lock) {
                        cachedBitmap?.recycle()
                        cachedBitmap = bmp
                        return@withContext bmp.copy(Bitmap.Config.ARGB_8888, false)
                    }
                }
            } finally {
                freshImage.close()
            }
        }

        synchronized(lock) {
            val cached = cachedBitmap
            if (cached != null && !cached.isRecycled) {
                return@withContext cached.copy(Bitmap.Config.ARGB_8888, false)
            }
        }
        null
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride

        val paddedBitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        paddedBitmap.copyPixelsFromBuffer(buffer)
        return if (paddedWidth == image.width) {
            paddedBitmap
        } else {
            val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height)
            paddedBitmap.recycle()
            cropped
        }
    }

    fun release() {
        isActive.set(false)
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        synchronized(lock) {
            cachedBitmap?.recycle()
            cachedBitmap = null
        }

        try {
            captureThread?.quitSafely()
        } catch (_: Exception) {
        }
        captureThread = null
        captureHandler = null
    }
}
