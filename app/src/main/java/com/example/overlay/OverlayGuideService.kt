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
import com.example.physics.AimDetectionResult
import com.example.physics.DetectionEngineMode
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.ShotFeedbackCalibrator
import com.example.physics.ShotOutcome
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
import kotlinx.coroutines.withContext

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
    private var lastCloudFallbackAtMs = 0L
    private var postThrowWaitUntilMs = 0L
    private var throwDispatchedAtMs = 0L
    private var throwAfterNextScan = false

    private val calibrator = ShotFeedbackCalibrator()
    private val recentAutoSamples = mutableListOf<AimDetectionResult>()
    private val recentSampleTimesMs = mutableListOf<Long>()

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
                performSingleScan(isAutoMode = false, allowAiFallback = true)
                return START_STICKY
            }
            ACTION_START, ACTION_ATTACH_PROJECTION -> {
                if (!Settings.canDrawOverlays(this)) {
                    OverlayRuntimeState.setError("يرجى منح صلاحية الظهور فوق التطبيقات أولاً.")
                    stopSelf()
                    return START_NOT_STICKY
                }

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
                        performSingleScan(isAutoMode = false, allowAiFallback = true)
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
                settingsRepository.settingsFlow,
                AutoThrowAccessibilityService.isConnected
            ) { snapshot, settings, _ ->
                snapshot to settings
            }.collect { (snapshot, settings) ->
                val autoChanged = currentSettings.autoScanEnabled != settings.autoScanEnabled ||
                    currentSettings.autoScanIntervalMs != settings.autoScanIntervalMs ||
                    currentSettings.autoScanMaxCount != settings.autoScanMaxCount ||
                    currentSettings.autoThrowEnabled != settings.autoThrowEnabled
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

    private fun syncAutoScanLoop() {
        autoScanJob?.cancel()
        if (!currentSettings.autoScanEnabled) return

        recentAutoSamples.clear()
        recentSampleTimesMs.clear()
        OverlayRuntimeState.resetAutoCycleState()

        autoScanJob = serviceScope.launch {
            while (currentSettings.autoScanEnabled) {
                val isBeastContinuous = currentSettings.autoThrowEnabled && currentSettings.autoScanEnabled
                val loopDelayMs = if (isBeastContinuous) {
                    150L
                } else {
                    currentSettings.autoScanIntervalMs
                }
                delay(loopDelayMs)

                val now = System.currentTimeMillis()
                if (now < postThrowWaitUntilMs) {
                    // Sample mid-flight ball position cleanly (~250..850ms after throw) for adaptive power tuning
                    if (isBeastContinuous && (now - throwDispatchedAtMs) in 250L..850L) {
                        sampleMidFlightBall()
                    }
                    continue
                }

                val snap = OverlayRuntimeState.state.value
                if (!snap.isScanning &&
                    !snap.isManualEditMode &&
                    !snap.isThrowInProgress &&
                    snap.hasMediaProjection
                ) {
                    val allowAi = when (currentSettings.detectionEngineMode) {
                        DetectionEngineMode.SHAPE_ONLY -> false
                        DetectionEngineMode.AI_ONLY -> (System.currentTimeMillis() - lastCloudFallbackAtMs) >= 1800L
                        DetectionEngineMode.HYBRID -> {
                            val cooldown = if (isBeastContinuous) 4500L else 2400L
                            (System.currentTimeMillis() - lastCloudFallbackAtMs) >= cooldown
                        }
                    }
                    performSingleScan(isAutoMode = true, allowAiFallback = allowAi)
                }
            }
        }
    }

    private suspend fun sampleMidFlightBall() {
        val controller = captureController ?: return
        val bitmap = controller.captureLatestBitmap() ?: return
        try {
            val ignoreBounds = getControlViewIgnoreBounds()
            val pos = withContext(Dispatchers.Default) {
                DunkShotShapeDetector.detectFlightBall(
                    bitmap = bitmap,
                    ignoreLeft = ignoreBounds[0],
                    ignoreTop = ignoreBounds[1],
                    ignoreRight = ignoreBounds[2],
                    ignoreBottom = ignoreBounds[3]
                )
            }
            if (pos != null) {
                calibrator.recordFlightSample(pos)
            }
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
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
                        OverlayRuntimeState.resetAutoCycleState()
                        performSingleScan(isAutoMode = false, allowAiFallback = true)
                    }
                },
                onToggleAutoClick = {
                    serviceScope.launch {
                        settingsRepository.updateAutoScanEnabled(!currentSettings.autoScanEnabled)
                    }
                },
                onThrowClick = { triggerThrowOrOpenSettings() },
                onThrowLongClick = { toggleContinuousBeastMode() },
                onToggleEditClick = { OverlayRuntimeState.toggleManualEditMode() },
                onToggleCollapseClick = { OverlayRuntimeState.toggleMenuCollapsed() },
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

    private fun toggleContinuousBeastMode() {
        if (!AutoThrowAccessibilityService.isAvailable()) {
            openAccessibilitySettingsWithHint()
            return
        }
        val turningOn = !(currentSettings.autoThrowEnabled && currentSettings.autoScanEnabled)
        recentAutoSamples.clear()
        recentSampleTimesMs.clear()
        postThrowWaitUntilMs = 0L
        if (!turningOn) {
            calibrator.resetSession()
        }
        OverlayRuntimeState.resetAutoCycleState()
        serviceScope.launch {
            settingsRepository.updateAutoThrowEnabled(turningOn)
            settingsRepository.updateAutoScanEnabled(turningOn)
        }
    }

    private fun openAccessibilitySettingsWithHint() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            OverlayRuntimeState.setError("فعّل (DunkGuide — الرمي التلقائي) من إمكانية الوصول")
        } catch (_: Exception) {
            OverlayRuntimeState.setError("افتح إعدادات إمكانية الوصول لتفعيل الرمي التلقائي")
        }
    }

    private fun triggerThrowOrOpenSettings() {
        if (!AutoThrowAccessibilityService.isAvailable()) {
            openAccessibilitySettingsWithHint()
            return
        }

        val snap = OverlayRuntimeState.state.value
        if (!snap.gameDetected) {
            if (snap.hasMediaProjection) {
                throwAfterNextScan = true
                performSingleScan(
                    isAutoMode = false,
                    allowAiFallback = currentSettings.detectionEngineMode != DetectionEngineMode.SHAPE_ONLY
                )
            } else {
                launchInGameProjectionPrompt()
            }
            return
        }

        val ballAtThrow = snap.ballPoint
        val hoopAtThrow = snap.hoopPoint
        AutoThrowAccessibilityService.performCalculatedThrow(
            context = this,
            settings = currentSettings,
            sessionPowerMultiplier = calibrator.sessionPowerMultiplier
        ) { ok ->
            if (!ok) {
                OverlayRuntimeState.setError("تعذر تنفيذ حركة السحب")
            } else {
                val tNow = System.currentTimeMillis()
                throwDispatchedAtMs = tNow
                postThrowWaitUntilMs = tNow + 920L
                calibrator.onShotDispatched(ballAtThrow, hoopAtThrow, tNow)
            }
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

                val ignoreBounds = getControlViewIgnoreBounds()
                val detection: AimDetectionResult? = try {
                    when (currentSettings.detectionEngineMode) {
                        DetectionEngineMode.SHAPE_ONLY -> withContext(Dispatchers.Default) {
                            DunkShotShapeDetector.detect(
                                bitmap = bitmap,
                                ignoreLeft = ignoreBounds[0],
                                ignoreTop = ignoreBounds[1],
                                ignoreRight = ignoreBounds[2],
                                ignoreBottom = ignoreBounds[3]
                            )
                        }
                        DetectionEngineMode.AI_ONLY -> {
                            if (!allowAiFallback && isAutoMode) {
                                null
                            } else {
                                lastCloudFallbackAtMs = System.currentTimeMillis()
                                if (isAutoMode) OverlayRuntimeState.setScanning(true)
                                visionAnalyzer.analyzeScreenshot(bitmap)
                            }
                        }
                        DetectionEngineMode.HYBRID -> {
                            val fastShape = withContext(Dispatchers.Default) {
                                DunkShotShapeDetector.detect(
                                    bitmap = bitmap,
                                    ignoreLeft = ignoreBounds[0],
                                    ignoreTop = ignoreBounds[1],
                                    ignoreRight = ignoreBounds[2],
                                    ignoreBottom = ignoreBounds[3]
                                )
                            }
                            if (fastShape != null) {
                                fastShape
                            } else if (allowAiFallback || !isAutoMode) {
                                lastCloudFallbackAtMs = System.currentTimeMillis()
                                if (isAutoMode) OverlayRuntimeState.setScanning(true)
                                runCatching { visionAnalyzer.analyzeScreenshot(bitmap) }.getOrNull()
                            } else {
                                null
                            }
                        }
                    }
                } finally {
                    if (!bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                }

                if (detection == null) {
                    throwAfterNextScan = false
                    OverlayRuntimeState.setScanning(false)
                    return@launch
                }

                val elapsed = System.currentTimeMillis() - startedAt
                if (!isAutoMode) {
                    val shouldThrowNow = throwAfterNextScan
                    throwAfterNextScan = false
                    OverlayRuntimeState.applyDetection(detection, elapsed, incrementAutoPass = false)
                    if (shouldThrowNow && detection.gameDetected && AutoThrowAccessibilityService.isAvailable()) {
                        delay(80)
                        val ballAtThrow = NormalizedPoint(detection.ballX, detection.ballY)
                        val hoopAtThrow = NormalizedPoint(detection.hoopX, detection.hoopY)
                        AutoThrowAccessibilityService.performCalculatedThrow(
                            context = this@OverlayGuideService,
                            settings = currentSettings,
                            sessionPowerMultiplier = calibrator.sessionPowerMultiplier
                        ) { ok ->
                            if (ok) {
                                val tNow = System.currentTimeMillis()
                                throwDispatchedAtMs = tNow
                                postThrowWaitUntilMs = tNow + 920L
                                calibrator.onShotDispatched(ballAtThrow, hoopAtThrow, tNow)
                            }
                        }
                    }
                    return@launch
                }

                handleAutoScanDetection(detection, elapsed)
            } catch (e: CancellationException) {
                throwAfterNextScan = false
                trajectoryView?.visibility = View.VISIBLE
                throw e
            } catch (e: Exception) {
                throwAfterNextScan = false
                trajectoryView?.visibility = View.VISIBLE
                Log.e(TAG, "Screen scan failed", e)
                if (!isAutoMode) {
                    OverlayRuntimeState.setError(
                        e.localizedMessage ?: "فشل تحليل الشاشة"
                    )
                } else {
                    OverlayRuntimeState.setScanning(false)
                }
            }
        }
    }

    private suspend fun handleAutoScanDetection(detection: AimDetectionResult, elapsedMs: Long) {
        if (!detection.gameDetected) {
            OverlayRuntimeState.applyDetection(detection, elapsedMs, incrementAutoPass = false)
            return
        }

        val now = System.currentTimeMillis()
        val prev = recentAutoSamples.lastOrNull()
        if (prev != null) {
            val ballMoved = kotlin.math.hypot(
                (detection.ballX - prev.ballX).toDouble(),
                (detection.ballY - prev.ballY).toDouble()
            ).toFloat()
            // Wait until ball settles 100% motionless and camera pan has completely finished
            if (ballMoved > 0.011f) {
                recentAutoSamples.clear()
                recentSampleTimesMs.clear()
            }
        }

        recentAutoSamples.add(detection)
        recentSampleTimesMs.add(now)
        if (recentAutoSamples.size > 5) {
            recentAutoSamples.removeAt(0)
            recentSampleTimesMs.removeAt(0)
        }

        val stabilizedRaw = stabilizeSamples(recentAutoSamples, recentSampleTimesMs)
        val isBallSettled = recentAutoSamples.size >= 2

        val stabilized = if (isBallSettled) {
            val outcomeUpdate = calibrator.onNextBallSettled(
                NormalizedPoint(stabilizedRaw.ballX, stabilizedRaw.ballY)
            )
            val statusNote = when (outcomeUpdate.outcome) {
                ShotOutcome.MISSED_SHORT -> "تصحيح تلقائي (+قوة ${String.format("%.2f", outcomeUpdate.newPowerMultiplier)}x)"
                ShotOutcome.MISSED_LONG -> "تصحيح تلقائي (-قوة ${String.format("%.2f", outcomeUpdate.newPowerMultiplier)}x)"
                ShotOutcome.SCORED -> if (outcomeUpdate.streak >= 2) "سلسلة ناجحة: ${outcomeUpdate.streak} ⚡" else stabilizedRaw.shotNote
                else -> stabilizedRaw.shotNote
            }
            stabilizedRaw.copy(shotNote = statusNote)
        } else {
            stabilizedRaw
        }

        OverlayRuntimeState.applyDetection(stabilized, elapsedMs, incrementAutoPass = true)

        val isBeastContinuous = currentSettings.autoThrowEnabled && currentSettings.autoScanEnabled
        val maxPasses = currentSettings.autoScanMaxCount
        val completedPasses = OverlayRuntimeState.state.value.currentAutoRunPasses

        if (isBeastContinuous && AutoThrowAccessibilityService.isAvailable()) {
            val requiredSamples = if (maxPasses in 1..2) maxPasses.coerceAtLeast(2) else 2
            if (recentAutoSamples.size >= requiredSamples && isBallSettled) {
                OverlayRuntimeState.markAutoLocked(recentAutoSamples.size)
                delay(90)
                val ballAtThrow = NormalizedPoint(stabilized.ballX, stabilized.ballY)
                val hoopAtThrow = NormalizedPoint(stabilized.hoopX, stabilized.hoopY)
                AutoThrowAccessibilityService.performCalculatedThrow(
                    context = this,
                    settings = currentSettings,
                    sessionPowerMultiplier = calibrator.sessionPowerMultiplier
                ) { ok ->
                    if (ok) {
                        val tNow = System.currentTimeMillis()
                        throwDispatchedAtMs = tNow
                        postThrowWaitUntilMs = tNow + 940L
                        calibrator.onShotDispatched(ballAtThrow, hoopAtThrow, tNow)
                    }
                    recentAutoSamples.clear()
                    recentSampleTimesMs.clear()
                    OverlayRuntimeState.resetAutoCycleState()
                }
            }
        } else if (maxPasses > 0 && completedPasses >= maxPasses) {
            OverlayRuntimeState.markAutoLocked(completedPasses)
            if (currentSettings.autoThrowEnabled && AutoThrowAccessibilityService.isAvailable() && isBallSettled) {
                delay(100)
                val ballAtThrow = NormalizedPoint(stabilized.ballX, stabilized.ballY)
                val hoopAtThrow = NormalizedPoint(stabilized.hoopX, stabilized.hoopY)
                AutoThrowAccessibilityService.performCalculatedThrow(
                    context = this,
                    settings = currentSettings,
                    sessionPowerMultiplier = calibrator.sessionPowerMultiplier
                ) { ok ->
                    if (ok) {
                        val tNow = System.currentTimeMillis()
                        throwDispatchedAtMs = tNow
                        postThrowWaitUntilMs = tNow + 950L
                        calibrator.onShotDispatched(ballAtThrow, hoopAtThrow, tNow)
                    }
                    recentAutoSamples.clear()
                    recentSampleTimesMs.clear()
                    OverlayRuntimeState.resetAutoCycleState()
                }
            } else if (!currentSettings.autoThrowEnabled) {
                settingsRepository.updateAutoScanEnabled(false)
            }
        }
    }

    private fun bounceClamp(value: Float, minVal: Float, maxVal: Float): Float {
        var v = value
        if (v < minVal) v = minVal + (minVal - v)
        if (v > maxVal) v = maxVal - (v - maxVal)
        return v.coerceIn(minVal, maxVal)
    }

    private fun stabilizeSamples(
        samples: List<AimDetectionResult>,
        timestampsMs: List<Long>
    ): AimDetectionResult {
        if (samples.size <= 1) return samples.last()
        val latest = samples.last()
        val prev = samples[samples.size - 2]
        val n = samples.size.toFloat()

        val avgBallX = samples.sumOf { it.ballX.toDouble() }.toFloat() / n
        val avgBallY = samples.sumOf { it.ballY.toDouble() }.toFloat() / n
        var targetHoopX = samples.sumOf { it.hoopX.toDouble() }.toFloat() / n
        var targetHoopY = samples.sumOf { it.hoopY.toDouble() }.toFloat() / n

        // Detect oscillating/moving hoops and predict exact position at ball-arrival time (~0.75..1.05s ahead)
        if (timestampsMs.size >= 2) {
            val dtSec = ((timestampsMs.last() - timestampsMs[timestampsMs.size - 2]) / 1000f)
                .coerceIn(0.08f, 0.8f)
            val dx = latest.hoopX - prev.hoopX
            val dy = latest.hoopY - prev.hoopY
            val hoopShift = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (hoopShift in 0.010f..0.085f) {
                val shotDist = kotlin.math.hypot(
                    (latest.hoopX - avgBallX).toDouble(),
                    (latest.hoopY - avgBallY).toDouble()
                ).toFloat()
                // Delay + 3-stage gesture (~0.45s) + mid-flight arrival (~0.45..0.68s)
                val leadSec = (0.74f + shotDist * 0.45f).coerceIn(0.75f, 1.08f)
                targetHoopX = bounceClamp(latest.hoopX + (dx / dtSec) * leadSec, 0.13f, 0.87f)
                targetHoopY = bounceClamp(latest.hoopY + (dy / dtSec) * leadSec, 0.14f, 0.82f)
            }
        }

        return latest.copy(
            ballX = avgBallX,
            ballY = avgBallY,
            hoopX = targetHoopX,
            hoopY = targetHoopY,
            hoopAngleDeg = samples.sumOf { it.hoopAngleDeg.toDouble() }.toFloat() / n
        )
    }

    private fun getControlViewIgnoreBounds(): FloatArray {
        val view = controlView ?: return floatArrayOf(-1f, -1f, -1f, -1f)
        if (view.width <= 0 || view.height <= 0 || view.visibility != View.VISIBLE) {
            return floatArrayOf(-1f, -1f, -1f, -1f)
        }
        val (screenW, screenH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rect = windowManager.maximumWindowMetrics.bounds
            rect.width().toFloat().coerceAtLeast(1f) to rect.height().toFloat().coerceAtLeast(1f)
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(1f) to dm.heightPixels.toFloat().coerceAtLeast(1f)
        }
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val left = (loc[0] / screenW).coerceIn(0f, 1f)
        val top = (loc[1] / screenH).coerceIn(0f, 1f)
        val right = ((loc[0] + view.width) / screenW).coerceIn(0f, 1f)
        val bottom = ((loc[1] + view.height) / screenH).coerceIn(0f, 1f)
        return floatArrayOf(left, top, right, bottom)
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
        calibrator.resetSession()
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
