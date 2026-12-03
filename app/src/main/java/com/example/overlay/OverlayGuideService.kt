package com.example.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.ai.DunkShotShapeDetector
import com.example.ai.VisionAimAnalyzer
import com.example.data.OverlayRuntimeState
import com.example.data.OverlaySettingsRepository
import com.example.physics.OverlaySettings
import com.example.physics.TrajectoryColorOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

private const val TAG = "OverlayGuideService"
private const val CHANNEL_ID = "dunkguide_overlay_channel"
private const val NOTIFICATION_ID = 4091

class OverlayGuideService : Service() {

    companion object {
        const val ACTION_START = "com.example.overlay.START"
        const val ACTION_ATTACH_PROJECTION = "com.example.overlay.ATTACH_PROJECTION"
        const val ACTION_STOP = "com.example.overlay.STOP"
        const val ACTION_TRIGGER_SCAN = "com.example.overlay.TRIGGER_SCAN"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA = "extra_data"
        const val EXTRA_SCAN_IMMEDIATELY = "extra_scan_immediately"

        fun startWithProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, OverlayGuideService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun attachProjection(
            context: Context,
            resultCode: Int,
            data: Intent,
            triggerScanImmediately: Boolean = false
        ) {
            val intent = Intent(context, OverlayGuideService::class.java).apply {
                action = ACTION_ATTACH_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
                putExtra(EXTRA_SCAN_IMMEDIATELY, triggerScanImmediately)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, OverlayGuideService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepository: OverlaySettingsRepository
    private val visionAnalyzer = VisionAimAnalyzer()
    private var captureController: ScreenCaptureController? = null

    private var trajectoryView: TrajectoryOverlayView? = null
    private var trajectoryLayoutParams: WindowManager.LayoutParams? = null
    private var controlView: FloatingControlView? = null
    private var controlLayoutParams: WindowManager.LayoutParams? = null

    private var currentSettings = OverlaySettings()
    private var autoScanJob: Job? = null
    private var activeScanJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settingsRepository = OverlaySettingsRepository(applicationContext)
        createNotificationChannel()
        observeStateAndSettings()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_SCAN -> {
                performSingleScan()
                return START_STICKY
            }
            ACTION_START, ACTION_ATTACH_PROJECTION -> {
                if (!Settings.canDrawOverlays(this)) {
                    OverlayRuntimeState.setError("يرجى منح صلاحية الظهور فوق التطبيقات أولاً.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                // MUST call startForeground with mediaProjection type BEFORE getMediaProjection on Android 14+
                val notification = buildNotification()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_DATA)
                }

                attachOverlayViews()

                var projectionStarted = false
                if (resultCode == Activity.RESULT_OK && dataIntent != null) {
                    captureController?.release()
                    val controller = ScreenCaptureController(this) {
                        OverlayRuntimeState.setProjectionActive(false)
                        OverlayRuntimeState.setError(
                            "توقف الالتقاط — اضغط (ربط) من الشريط واختر الشاشة بالكامل"
                        )
                    }
                    projectionStarted = controller.start(resultCode, dataIntent)
                    if (projectionStarted) {
                        captureController = controller
                    }
                }

                OverlayRuntimeState.setServiceRunning(
                    running = true,
                    hasProjection = projectionStarted
                )

                if (projectionStarted && intent.getBooleanExtra(EXTRA_SCAN_IMMEDIATELY, false)) {
                    serviceScope.launch {
                        delay(350)
                        performSingleScan()
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun observeStateAndSettings() {
        serviceScope.launch {
            combine(
                OverlayRuntimeState.state,
                settingsRepository.settingsFlow
            ) { snapshot, settings ->
                snapshot to settings
            }.collect { (snapshot, settings) ->
                val autoChanged = currentSettings.autoScanEnabled != settings.autoScanEnabled ||
                    currentSettings.autoScanIntervalMs != settings.autoScanIntervalMs
                currentSettings = settings

                trajectoryView?.updateState(snapshot, settings)
                controlView?.updateState(snapshot, settings)
                updateTrajectoryTouchability(snapshot.isManualEditMode)

                if (autoChanged) {
                    syncAutoScanLoop()
                }
            }
        }
    }

    private var lastCloudFallbackAtMs = 0L

    private fun syncAutoScanLoop() {
        autoScanJob?.cancel()
        if (!currentSettings.autoScanEnabled) return

        autoScanJob = serviceScope.launch {
            while (currentSettings.autoScanEnabled) {
                delay(currentSettings.autoScanIntervalMs)
                if (!OverlayRuntimeState.state.value.isScanning &&
                    !OverlayRuntimeState.state.value.isManualEditMode &&
                    OverlayRuntimeState.state.value.hasMediaProjection
                ) {
                    val allowAiFallback = (System.currentTimeMillis() - lastCloudFallbackAtMs) >= 2400L
                    performSingleScan(isAutoMode = true, allowAiFallback = allowAiFallback)
                }
            }
        }
    }

    private fun attachOverlayViews() {
        if (trajectoryView == null) {
            val tView = TrajectoryOverlayView(this) { ball, hoop ->
                OverlayRuntimeState.updateManualMarkers(ball, hoop)
            }
            val tParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            windowManager.addView(tView, tParams)
            trajectoryView = tView
            trajectoryLayoutParams = tParams
        }

        if (controlView == null) {
            val cView = FloatingControlView(
                context = this,
                onScanClick = {
                    if (!OverlayRuntimeState.state.value.hasMediaProjection) {
                        launchInGameProjectionPrompt()
                    } else {
                        performSingleScan()
                    }
                },
                onToggleAutoClick = {
                    serviceScope.launch {
                        settingsRepository.updateAutoScanEnabled(!currentSettings.autoScanEnabled)
                    }
                },
                onToggleEditClick = { OverlayRuntimeState.toggleManualEditMode() },
                onToggleVisibilityClick = { OverlayRuntimeState.toggleLineVisible() },
                onCloseClick = { stopSelf() },
                onDragMoved = { dx, dy ->
                    val params = controlLayoutParams ?: return@FloatingControlView
                    val view = controlView ?: return@FloatingControlView
                    params.x += dx
                    params.y += dy
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
                }
            )
            val cParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (16 * resources.displayMetrics.density).toInt()
                y = (160 * resources.displayMetrics.density).toInt()
            }
            windowManager.addView(cView, cParams)
            controlView = cView
            controlLayoutParams = cParams
        }
    }

    private fun launchInGameProjectionPrompt() {
        try {
            val promptIntent = Intent(this, ProjectionPromptActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(promptIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch ProjectionPromptActivity", e)
            OverlayRuntimeState.setError("تعذر فتح نافذة إذن الشاشة — افتح DunkGuide وأعد التشغيل")
        }
    }

    private fun updateTrajectoryTouchability(editable: Boolean) {
        val view = trajectoryView ?: return
        val params = trajectoryLayoutParams ?: return
        val currentlyTouchable = (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
        if (editable != currentlyTouchable) {
            params.flags = if (editable) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            try {
                windowManager.updateViewLayout(view, params)
            } catch (e: Exception) {
                Log.w(TAG, "Failed updating overlay flags", e)
            }
        }
    }

    private fun performSingleScan(
        isAutoMode: Boolean = false,
        allowAiFallback: Boolean = true
    ) {
        val controller = captureController
        if (controller == null || !OverlayRuntimeState.state.value.hasMediaProjection) {
            if (!isAutoMode) {
                launchInGameProjectionPrompt()
            }
            return
        }
        if (activeScanJob?.isActive == true) return

        activeScanJob = serviceScope.launch {
            if (!isAutoMode) {
                OverlayRuntimeState.setScanning(true)
            }
            val startedAt = System.currentTimeMillis()
            try {
                // Only hide overlay before capture when manually scanning or using orange line color
                // so fast auto-tracking with cyan/green/white stays completely flicker-free.
                val needsHide = !isAutoMode || currentSettings.colorOption == TrajectoryColorOption.ORANGE
                if (needsHide) {
                    trajectoryView?.visibility = View.INVISIBLE
                    delay(90)
                }
                val bitmap = controller.captureLatestBitmap()
                if (needsHide) {
                    trajectoryView?.visibility = View.VISIBLE
                }

                if (bitmap == null) {
                    if (!isAutoMode) {
                        OverlayRuntimeState.setError("لم تصل صورة من الشاشة بعد، حاول مرة أخرى")
                    }
                    return@launch
                }

                try {
                    // 1. Instant on-device Dunk Shot shape & rim detector (<15ms)
                    val fastShapeResult = kotlinx.coroutines.withContext(Dispatchers.Default) {
                        DunkShotShapeDetector.detect(bitmap)
                    }
                    if (fastShapeResult != null) {
                        val elapsed = System.currentTimeMillis() - startedAt
                        OverlayRuntimeState.applyDetection(fastShapeResult, elapsed)
                        return@launch
                    }

                    // 2. Fallback to Gemini Vision AI (custom skins, fire trails, or complex scenes)
                    if (!allowAiFallback) {
                        return@launch
                    }
                    lastCloudFallbackAtMs = System.currentTimeMillis()
                    if (isAutoMode) {
                        OverlayRuntimeState.setScanning(true)
                    }
                    val aiResult = visionAnalyzer.analyzeScreenshot(bitmap)
                    val elapsed = System.currentTimeMillis() - startedAt
                    OverlayRuntimeState.applyDetection(aiResult, elapsed)
                } finally {
                    if (!bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                }
            } catch (e: CancellationException) {
                trajectoryView?.visibility = View.VISIBLE
                throw e
            } catch (e: Exception) {
                trajectoryView?.visibility = View.VISIBLE
                Log.e(TAG, "Screen scan failed", e)
                OverlayRuntimeState.setError(
                    e.localizedMessage ?: "فشل تحليل الشاشة بالذكاء الاصطناعي"
                )
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, OverlayGuideService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_body))
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notif_action_stop),
                stopPending
            )
            .build()
    }

    override fun onDestroy() {
        autoScanJob?.cancel()
        activeScanJob?.cancel()
        serviceScope.cancel()
        captureController?.release()
        captureController = null

        trajectoryView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        trajectoryView = null

        controlView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        controlView = null

        OverlayRuntimeState.setServiceRunning(running = false, hasProjection = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
