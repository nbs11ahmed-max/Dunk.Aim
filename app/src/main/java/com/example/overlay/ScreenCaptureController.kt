package com.example.overlay

import android.app.Activity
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
import kotlin.math.roundToInt

private const val TAG = "ScreenCaptureController"
private const val MAX_CAPTURE_WIDTH = 720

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
    private val releasedByClient = AtomicBoolean(false)

    private var captureWidth: Int = 720
    private var captureHeight: Int = 1280
    private var captureDensity: Int = DisplayMetrics.DENSITY_DEFAULT

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            val wasClientRelease = releasedByClient.get()
            Log.i(TAG, "MediaProjection.onStop() called (wasClientRelease=$wasClientRelease)")
            releaseInternal(fromSystemStop = true)
            if (!wasClientRelease) {
                mainHandler.post { onProjectionStopped() }
            }
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0) {
                val scaled = scaleMetrics(width, height, captureDensity)
                if (scaled.first != captureWidth || scaled.second != captureHeight) {
                    Log.d(TAG, "Captured content resized to ${scaled.first}x${scaled.second}")
                    resizeVirtualDisplay(scaled.first, scaled.second)
                }
            }
        }
    }

    fun start(resultCode: Int, data: Intent): Boolean {
        if (resultCode != Activity.RESULT_OK) return false
        release()
        releasedByClient.set(false)

        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            manager.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            Log.e(TAG, "getMediaProjection failed", e)
            return false
        } ?: return false

        val bounds = resolveScreenMetrics()
        val scaled = scaleMetrics(bounds.first, bounds.second, bounds.third)
        captureWidth = scaled.first
        captureHeight = scaled.second
        captureDensity = scaled.third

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

    private fun scaleMetrics(rawWidth: Int, rawHeight: Int, rawDensity: Int): Triple<Int, Int, Int> {
        if (rawWidth <= MAX_CAPTURE_WIDTH) {
            return Triple(rawWidth, rawHeight, rawDensity)
        }
        val ratio = MAX_CAPTURE_WIDTH.toFloat() / rawWidth.toFloat()
        val scaledHeight = (rawHeight * ratio).roundToInt().coerceAtLeast(320)
        val scaledDensity = (rawDensity * ratio).roundToInt().coerceAtLeast(120)
        return Triple(MAX_CAPTURE_WIDTH, scaledHeight, scaledDensity)
    }

    private fun attachImageReaderListener(reader: ImageReader, handler: Handler) {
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
    }

    private fun setupImageReaderAndDisplay(
        projection: MediaProjection,
        width: Int,
        height: Int,
        density: Int,
        handler: Handler
    ) {
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        attachImageReaderListener(reader, handler)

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
        val display = virtualDisplay ?: return
        val handler = captureHandler ?: return
        try {
            val newReader = ImageReader.newInstance(newWidth, newHeight, PixelFormat.RGBA_8888, 2)
            attachImageReaderListener(newReader, handler)

            display.resize(newWidth, newHeight, captureDensity)
            display.surface = newReader.surface

            val oldReader = imageReader
            imageReader = newReader
            captureWidth = newWidth
            captureHeight = newHeight

            oldReader?.setOnImageAvailableListener(null, null)
            oldReader?.close()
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
        releasedByClient.set(true)
        releaseInternal(fromSystemStop = false)
    }

    private fun releaseInternal(fromSystemStop: Boolean) {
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
            if (!fromSystemStop) {
                mediaProjection?.stop()
            }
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
