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
import com.example.physics.FreestyleTrickMode
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.ShotFeedbackCalibrator
import com.example.physics.ShotOutcome
import com.example.physics.TrajectoryColorOption
import com.example.physics.TrajectorySolver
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
import kotlin.math.hypot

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

    private data class HumanShotSetup(
        val ball: NormalizedPoint,
        val hoop: NormalizedPoint,
        val hoopAngleDeg: Float,
        val recommendedArcHeight: Float
    )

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
    private var learnJob: Job? = null
    private var activeScanJob: Job? = null
    private var activeScanStartedAtMs = 0L
    private var lastCloudFallbackAtMs = 0L

    // Post-throw tracking (detects rapid downward falls + Game Over disappearance for auto self-correction)
    private var postThrowWaitUntilMs = 0L
    private var throwDispatchedAtMs = 0L
    private var lastThrowAttemptAtMs = 0L
    private var consecutiveFallFrames = 0
    private var consecutiveDisappearedFrames = 0
    private var autoFreezeWatchdogCount = 0
    private var throwAfterNextScan = false

    // Offline + Online Human-Play Learning tracking
    private var humanSetup: HumanShotSetup? = null
    private var humanCandidateSetup: HumanShotSetup? = null
    private var humanInFlight = false
    private var humanLaunchAtMs = 0L
    private var humanMissedFrames = 0
    private var lastLearnAiAtMs = 0L
    private val humanFlightSamples = mutableListOf<NormalizedPoint>()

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
            settingsRepository.learnedProfileFlow.collect { storedProfile ->
                val wasLocked = calibrator.currentProfile.learningLocked
                calibrator.syncFromStorage(storedProfile)
                OverlayRuntimeState.updateLearnedProfile(storedProfile)
                if (wasLocked != storedProfile.learningLocked) {
                    controlView?.updateState(OverlayRuntimeState.state.value, currentSettings)
                    trajectoryView?.updateState(OverlayRuntimeState.state.value, currentSettings)
                    if (storedProfile.learningLocked) {
                        if (currentSettings.learningModeEnabled) {
                            settingsRepository.updateLearningModeEnabled(false)
                        }
                        syncHumanLearnLoop()
                    }
                }
            }
        }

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
                val learnChanged = currentSettings.learningModeEnabled != settings.learningModeEnabled
                currentSettings = settings

                trajectoryView?.updateState(snapshot, settings)
                controlView?.updateState(snapshot, settings)
                updateTrajectoryTouchability(snapshot.isManualEditMode)

                if (autoChanged) {
                    syncAutoScanLoop()
                }
                if (learnChanged) {
                    syncHumanLearnLoop()
                }
            }
        }
    }

    private fun resolveAspectRatio(): Float {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rect = windowManager.maximumWindowMetrics.bounds
            rect.width().toFloat().coerceAtLeast(360f) / rect.height().toFloat().coerceAtLeast(640f)
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(360f) / dm.heightPixels.toFloat().coerceAtLeast(640f)
        }
    }

    private fun syncAutoScanLoop() {
        autoScanJob?.cancel()
        if (!currentSettings.autoScanEnabled || currentSettings.learningModeEnabled) return

        recentAutoSamples.clear()
        recentSampleTimesMs.clear()
        autoFreezeWatchdogCount = 0
        OverlayRuntimeState.resetAutoCycleState()

        autoScanJob = serviceScope.launch {
            while (currentSettings.autoScanEnabled && !currentSettings.learningModeEnabled) {
                val isBeastContinuous = currentSettings.autoThrowEnabled && currentSettings.autoScanEnabled
                val loopDelayMs = if (isBeastContinuous) 130L else currentSettings.autoScanIntervalMs
                delay(loopDelayMs)

                val now = System.currentTimeMillis()
                val preSnap = OverlayRuntimeState.state.value
                // Safety watchdog: never let isThrowInProgress lock the loop if a gesture callback was dropped
                if (preSnap.isThrowInProgress && lastThrowAttemptAtMs > 0L && (now - lastThrowAttemptAtMs) > 2200L) {
                    OverlayRuntimeState.setThrowInProgress(false)
                    postThrowWaitUntilMs = 0L
                }

                if (now < postThrowWaitUntilMs) {
                    // Watch mid-flight ball only for genuine rapid downward falls outside the hoop
                    val elapsedSinceThrow = now - throwDispatchedAtMs
                    if (calibrator.hasActiveShot() && elapsedSinceThrow >= 200L) {
                        val lost = inspectThrownBallFlight(elapsedSinceThrow)
                        if (lost) {
                            postThrowWaitUntilMs = 0L
                        }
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
                        DetectionEngineMode.AI_ONLY -> (System.currentTimeMillis() - lastCloudFallbackAtMs) >= 1150L
                        DetectionEngineMode.HYBRID -> {
                            val cooldown = if (isBeastContinuous) 3800L else 2200L
                            (System.currentTimeMillis() - lastCloudFallbackAtMs) >= cooldown
                        }
                    }
                    performSingleScan(isAutoMode = true, allowAiFallback = allowAi)
                }
            }
        }
    }

    private suspend fun analyzeCloudSafe(
        bitmap: android.graphics.Bitmap,
        liveScan: Boolean
    ): AimDetectionResult? {
        return try {
            if (liveScan) {
                kotlinx.coroutines.withTimeoutOrNull(13_000L) {
                    visionAnalyzer.analyzeScreenshot(bitmap, liveScan = true)
                }
            } else {
                visionAnalyzer.analyzeScreenshot(bitmap, liveScan = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cloud vision fallback error (non-fatal): ${e.message}")
            null
        }
    }

    private suspend fun detectForHumanLearn(
        bitmap: android.graphics.Bitmap,
        ignoreBounds: FloatArray
    ): AimDetectionResult? {
        return when (currentSettings.detectionEngineMode) {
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
                val now = System.currentTimeMillis()
                if (now - lastLearnAiAtMs >= 1600L) {
                    lastLearnAiAtMs = now
                    analyzeCloudSafe(bitmap, liveScan = true)
                } else {
                    null
                }
            }
            DetectionEngineMode.HYBRID -> {
                val offline = withContext(Dispatchers.Default) {
                    DunkShotShapeDetector.detect(
                        bitmap = bitmap,
                        ignoreLeft = ignoreBounds[0],
                        ignoreTop = ignoreBounds[1],
                        ignoreRight = ignoreBounds[2],
                        ignoreBottom = ignoreBounds[3]
                    )
                }
                if (offline != null) {
                    offline
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastLearnAiAtMs >= 2200L) {
                        lastLearnAiAtMs = now
                        analyzeCloudSafe(bitmap, liveScan = true)
                    } else {
                        null
                    }
                }
            }
        }
    }

    /**
     * Offline + Online Human-Play Coaching Loop:
     * 1. Requires 2 settled frames before locking humanSetup so camera pans never confuse it.
     * 2. Tracks any ball skin (orange OR custom) during flight via detectFlightBall(..., allowAnyColorFallback = true).
     * 3. Waits until ball lands cleanly in the NEXT hoop (>= 680ms) and learns both winning arc & shot tempo.
     */
    private fun syncHumanLearnLoop() {
        learnJob?.cancel()
        humanSetup = null
        humanCandidateSetup = null
        humanInFlight = false
        humanMissedFrames = 0
        humanFlightSamples.clear()

        if (!currentSettings.learningModeEnabled || calibrator.currentProfile.learningLocked) return

        learnJob = serviceScope.launch {
            while (currentSettings.learningModeEnabled && !calibrator.currentProfile.learningLocked) {
                delay(if (humanInFlight) 95L else 120L)
                val snap = OverlayRuntimeState.state.value
                if (!snap.hasMediaProjection || snap.isManualEditMode) continue

                val controller = captureController ?: continue
                val bitmap = controller.captureLatestBitmap() ?: continue
                try {
                    val ignoreBounds = getControlViewIgnoreBounds()
                    val flightPt = withContext(Dispatchers.Default) {
                        DunkShotShapeDetector.detectFlightBall(
                            bitmap = bitmap,
                            ignoreLeft = ignoreBounds[0],
                            ignoreTop = ignoreBounds[1],
                            ignoreRight = ignoreBounds[2],
                            ignoreBottom = ignoreBounds[3],
                            allowAnyColorFallback = true
                        )
                    }

                    if (!humanInFlight) {
                        val activeSetup = humanSetup
                        if (activeSetup != null && flightPt != null) {
                            val movedFromRest = hypot(
                                (flightPt.x - activeSetup.ball.x).toDouble(),
                                (flightPt.y - activeSetup.ball.y).toDouble()
                            ).toFloat()
                            // Ball launched clearly above/toward hoop -> begin capturing flight parabola
                            if (movedFromRest > 0.048f && flightPt.y < activeSetup.ball.y + 0.04f) {
                                humanInFlight = true
                                humanLaunchAtMs = System.currentTimeMillis()
                                humanMissedFrames = 0
                                humanFlightSamples.clear()
                                humanFlightSamples.add(flightPt)
                                OverlayRuntimeState.updateShotNote("🎓 جاري تحليل رميتك أثناء الطيران...")
                                continue
                            }
                        }

                        val detected = detectForHumanLearn(bitmap, ignoreBounds)
                        if (detected != null && detected.gameDetected) {
                            val cand = HumanShotSetup(
                                ball = NormalizedPoint(detected.ballX, detected.ballY),
                                hoop = NormalizedPoint(detected.hoopX, detected.hoopY),
                                hoopAngleDeg = detected.hoopAngleDeg,
                                recommendedArcHeight = detected.recommendedArcHeight
                            )
                            val prevCand = humanCandidateSetup
                            if (prevCand != null) {
                                val candMoved = hypot(
                                    (cand.ball.x - prevCand.ball.x).toDouble(),
                                    (cand.ball.y - prevCand.ball.y).toDouble()
                                ).toFloat()
                                if (candMoved <= 0.032f) {
                                    humanSetup = cand
                                }
                            }
                            humanCandidateSetup = cand
                            if (humanSetup == null && currentSettings.detectionEngineMode == DetectionEngineMode.AI_ONLY) {
                                // Online AI scans every ~2s; lock setup immediately on high-confidence online detection
                                humanSetup = cand
                            }
                            OverlayRuntimeState.applyDetection(
                                result = detected.copy(
                                    shotNote = "🎓 وضع التعلّم نشط (${calibrator.currentProfile.humanShotsLearned} رمية) — العب بطريقتك"
                                ),
                                durationMs = 15L,
                                incrementAutoPass = false
                            )
                        }
                    } else {
                        val setup = humanSetup
                        if (setup == null) {
                            humanInFlight = false
                            continue
                        }
                        val now = System.currentTimeMillis()
                        val flightAge = now - humanLaunchAtMs

                        if (flightPt != null) {
                            humanFlightSamples.add(flightPt)
                            if (humanFlightSamples.size > 24) {
                                humanFlightSamples.removeAt(0)
                            }
                            humanMissedFrames = 0
                            if (flightPt.y >= 0.85f && flightAge >= 450L) {
                                humanInFlight = false
                                humanFlightSamples.clear()
                                OverlayRuntimeState.updateShotNote("🎓 رمية ضائعة — بانتظار الرمية الناجحة التالية")
                                continue
                            }
                        } else {
                            humanMissedFrames++
                        }

                        if (flightAge >= 680L) {
                            val settledCheck = detectForHumanLearn(bitmap, ignoreBounds)
                            if (settledCheck != null && settledCheck.gameDetected) {
                                val distFromStart = hypot(
                                    (settledCheck.ballX - setup.ball.x).toDouble(),
                                    (settledCheck.ballY - setup.ball.y).toDouble()
                                ).toFloat()
                                if (distFromStart >= 0.068f) {
                                    val learnUpdate = calibrator.learnFromHumanShot(
                                        startBall = setup.ball,
                                        targetHoop = setup.hoop,
                                        hoopAngleDeg = setup.hoopAngleDeg,
                                        recommendedArcHeight = setup.recommendedArcHeight,
                                        humanSamples = humanFlightSamples.toList(),
                                        settings = currentSettings,
                                        aspectRatio = resolveAspectRatio()
                                    )
                                    if (learnUpdate.learned) {
                                        settingsRepository.saveLearnedProfile(learnUpdate.updatedProfile)
                                    }
                                    OverlayRuntimeState.updateLearnedProfile(
                                        learnUpdate.updatedProfile,
                                        learnUpdate.noteAr
                                    )
                                    humanInFlight = false
                                    humanFlightSamples.clear()
                                    // Force fresh post-pan 2-frame settle before next shot
                                    humanSetup = null
                                    humanCandidateSetup = null
                                } else if (flightAge >= 1250L) {
                                    humanInFlight = false
                                    humanFlightSamples.clear()
                                }
                            } else if (humanMissedFrames >= 5 || flightAge >= 2600L) {
                                humanInFlight = false
                                humanFlightSamples.clear()
                                humanSetup = null
                                humanCandidateSetup = null
                                OverlayRuntimeState.updateShotNote("🎓 انتهت الجولة — جاهز للتعلّم في الجولة القادمة")
                            }
                        }
                    }
                } finally {
                    if (!bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    /**
     * Watches the thrown ball during flight. Only triggers immediate miss correction when the ball
     * is clearly falling rapidly outside the target hoop pocket. Does NOT mistake post-score camera
     * pans (where only 1 hoop is temporarily visible) for disappearance misses.
     */
    private suspend fun inspectThrownBallFlight(
        elapsedSinceThrowMs: Long
    ): Boolean {
        val controller = captureController ?: return false
        val bitmap = controller.captureLatestBitmap() ?: return false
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
                consecutiveDisappearedFrames = 0
                if (calibrator.isRapidDownwardFall() && elapsedSinceThrowMs >= 480L) {
                    consecutiveFallFrames++
                } else {
                    consecutiveFallFrames = 0
                }
                if (consecutiveFallFrames >= 2) {
                    val missUpdate = calibrator.onBallLostFalling()
                    settingsRepository.saveLearnedProfile(missUpdate.updatedProfile)
                    OverlayRuntimeState.updateLearnedProfile(missUpdate.updatedProfile, missUpdate.noteAr)
                    consecutiveFallFrames = 0
                    consecutiveDisappearedFrames = 0
                    return true
                }
            } else if (elapsedSinceThrowMs >= 850L) {
                // Check if the next shot already settled early so we don't wait unnecessarily
                val settled = withContext(Dispatchers.Default) {
                    DunkShotShapeDetector.detect(
                        bitmap = bitmap,
                        ignoreLeft = ignoreBounds[0],
                        ignoreTop = ignoreBounds[1],
                        ignoreRight = ignoreBounds[2],
                        ignoreBottom = ignoreBounds[3]
                    )
                }
                if (settled != null && settled.gameDetected) {
                    postThrowWaitUntilMs = 0L
                }
            }
            return false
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
                        if (currentSettings.learningModeEnabled) {
                            settingsRepository.updateLearningModeEnabled(false)
                        }
                        settingsRepository.updateAutoScanEnabled(!currentSettings.autoScanEnabled)
                    }
                },
                onThrowClick = { triggerThrowOrOpenSettings() },
                onThrowLongClick = { toggleContinuousBeastMode() },
                onCycleFreestyleClick = {
                    val modes = FreestyleTrickMode.entries
                    val nextIndex = (modes.indexOf(currentSettings.freestyleMode) + 1) % modes.size
                    val nextMode = modes[nextIndex]
                    serviceScope.launch {
                        settingsRepository.updateFreestyleMode(nextMode)
                        OverlayRuntimeState.updateShotNote("استعراض: ${nextMode.labelAr}")
                    }
                },
                onToggleLearnClick = {
                    serviceScope.launch {
                        if (calibrator.currentProfile.learningLocked) {
                            if (currentSettings.learningModeEnabled) {
                                settingsRepository.updateLearningModeEnabled(false)
                            }
                            OverlayRuntimeState.setError(
                                "التعلّم مثبّت 🔒 — فك التثبيت من لوحة التحكم لتفعيل التعلّم"
                            )
                            return@launch
                        }
                        val turningOn = !currentSettings.learningModeEnabled
                        if (turningOn) {
                            settingsRepository.updateAutoScanEnabled(false)
                        }
                        settingsRepository.updateLearningModeEnabled(turningOn)
                    }
                },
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
        consecutiveFallFrames = 0
        consecutiveDisappearedFrames = 0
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
            OverlayRuntimeState.setError("فعّل (DunkAim — الرمي التلقائي) من إمكانية الوصول")
        } catch (_: Exception) {
            OverlayRuntimeState.setError("افتح إعدادات إمكانية الوصول لتفعيل الرمي التلقائي")
        }
    }

    private fun recordDispatchedThrow(
        ball: NormalizedPoint,
        hoop: NormalizedPoint,
        hoopAngleDeg: Float,
        recommendedArcHeight: Float,
        waitMs: Long
    ) {
        val tNow = System.currentTimeMillis()
        val aspect = resolveAspectRatio()
        val expectedApex = TrajectorySolver.solve(
            ball = ball,
            hoop = hoop,
            hoopAngleDeg = hoopAngleDeg,
            settings = currentSettings,
            recommendedArcHeight = recommendedArcHeight,
            aspectRatio = aspect,
            sampleCount = 12,
            learnedProfile = calibrator.currentProfile
        ).apexPoint.y

        throwDispatchedAtMs = tNow
        lastThrowAttemptAtMs = tNow
        postThrowWaitUntilMs = tNow + waitMs
        consecutiveFallFrames = 0
        consecutiveDisappearedFrames = 0
        autoFreezeWatchdogCount = 0
        calibrator.onShotDispatched(
            ball = ball,
            hoop = hoop,
            nowMs = tNow,
            aspectRatio = aspect,
            expectedApexY = expectedApex
        )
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
            learnedProfile = calibrator.currentProfile
        ) { ok ->
            if (!ok) {
                OverlayRuntimeState.setError("تعذر تنفيذ حركة السحب")
            } else {
                recordDispatchedThrow(
                    ball = ballAtThrow,
                    hoop = hoopAtThrow,
                    hoopAngleDeg = snap.hoopAngleDeg,
                    recommendedArcHeight = snap.recommendedArcHeight,
                    waitMs = 1000L
                )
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
            OverlayRuntimeState.setError("تعذر فتح نافذة إذن الشاشة — افتح DunkAim وأعد التشغيل")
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
        if (activeScanJob?.isActive == true) {
            if (isAutoMode) {
                // Watchdog: if an auto scan job somehow stalled > 14s, cancel it so loop never freezes
                if (activeScanStartedAtMs > 0L && (System.currentTimeMillis() - activeScanStartedAtMs) > 14_000L) {
                    activeScanJob?.cancel()
                    OverlayRuntimeState.setScanning(false)
                } else {
                    return
                }
            } else {
                // User manually tapped Scan -> preempt any slow background scan immediately
                activeScanJob?.cancel()
                OverlayRuntimeState.setScanning(false)
            }
        }

        activeScanStartedAtMs = System.currentTimeMillis()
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
                                if (isAutoMode) {
                                    analyzeCloudSafe(bitmap, liveScan = true)
                                } else {
                                    visionAnalyzer.analyzeScreenshot(bitmap, liveScan = false)
                                }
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
                                analyzeCloudSafe(bitmap, liveScan = isAutoMode)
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
                    if (isAutoMode && calibrator.hasActiveShot()) {
                        val ageMs = calibrator.activeShotAgeMs(System.currentTimeMillis())
                        if (ageMs >= 1950L) {
                            consecutiveDisappearedFrames++
                            if (consecutiveDisappearedFrames >= 2) {
                                val missUpdate = calibrator.onBallLostFalling()
                                settingsRepository.saveLearnedProfile(missUpdate.updatedProfile)
                                OverlayRuntimeState.updateLearnedProfile(missUpdate.updatedProfile, missUpdate.noteAr)
                                consecutiveDisappearedFrames = 0
                                consecutiveFallFrames = 0
                            }
                        }
                    }
                    OverlayRuntimeState.setScanning(false)
                    return@launch
                }

                consecutiveDisappearedFrames = 0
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
                            learnedProfile = calibrator.currentProfile
                        ) { ok ->
                            if (ok) {
                                recordDispatchedThrow(
                                    ball = ballAtThrow,
                                    hoop = hoopAtThrow,
                                    hoopAngleDeg = detection.hoopAngleDeg,
                                    recommendedArcHeight = detection.recommendedArcHeight,
                                    waitMs = 1000L
                                )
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
                }
            } finally {
                if (OverlayRuntimeState.state.value.isScanning) {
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
        val stillThreshold = if (currentSettings.detectionEngineMode == DetectionEngineMode.AI_ONLY) 0.036f else 0.015f
        var settledThisStep = true

        if (prev != null) {
            val ballMoved = hypot(
                (detection.ballX - prev.ballX).toDouble(),
                (detection.ballY - prev.ballY).toDouble()
            ).toFloat()

            if (ballMoved > 0.062f) {
                // Genuine camera pan or airborne launch -> reset accumulation
                recentAutoSamples.clear()
                recentSampleTimesMs.clear()
                autoFreezeWatchdogCount = 0
                settledThisStep = false
            } else if (ballMoved > stillThreshold) {
                // Minor net sway or ball-vs-mesh flicker: DO NOT wipe history (prevents infinite freeze!)
                settledThisStep = false
                autoFreezeWatchdogCount++
            } else {
                autoFreezeWatchdogCount++
            }
        } else {
            autoFreezeWatchdogCount = 1
        }

        recentAutoSamples.add(detection)
        recentSampleTimesMs.add(now)
        if (recentAutoSamples.size > 4) {
            recentAutoSamples.removeAt(0)
            recentSampleTimesMs.removeAt(0)
        }

        val stabilizedRaw = stabilizeSamples(recentAutoSamples, recentSampleTimesMs)
        val watchdogTriggered = autoFreezeWatchdogCount >= 8 && recentAutoSamples.size >= 2
        val isBallSettled = (recentAutoSamples.size >= 2 && settledThisStep) || watchdogTriggered

        val stabilized = if (isBallSettled) {
            val outcomeUpdate = calibrator.onNextBallSettled(
                newBall = NormalizedPoint(stabilizedRaw.ballX, stabilizedRaw.ballY),
                nowMs = now
            )
            if (outcomeUpdate.outcome != ShotOutcome.NONE) {
                settingsRepository.saveLearnedProfile(outcomeUpdate.updatedProfile)
                OverlayRuntimeState.updateLearnedProfile(outcomeUpdate.updatedProfile)
            }
            val statusNote = outcomeUpdate.noteAr.ifBlank { stabilizedRaw.shotNote }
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
            val readyToFire = (recentAutoSamples.size >= requiredSamples && settledThisStep) || watchdogTriggered
            if (readyToFire) {
                OverlayRuntimeState.markAutoLocked(recentAutoSamples.size)
                delay(75)
                val ballAtThrow = NormalizedPoint(stabilized.ballX, stabilized.ballY)
                val hoopAtThrow = NormalizedPoint(stabilized.hoopX, stabilized.hoopY)
                lastThrowAttemptAtMs = System.currentTimeMillis()
                val dispatched = AutoThrowAccessibilityService.performCalculatedThrow(
                    context = this,
                    settings = currentSettings,
                    learnedProfile = calibrator.currentProfile
                ) { ok ->
                    if (ok) {
                        recordDispatchedThrow(
                            ball = ballAtThrow,
                            hoop = hoopAtThrow,
                            hoopAngleDeg = stabilized.hoopAngleDeg,
                            recommendedArcHeight = stabilized.recommendedArcHeight,
                            waitMs = 1000L
                        )
                    }
                    recentAutoSamples.clear()
                    recentSampleTimesMs.clear()
                    autoFreezeWatchdogCount = 0
                    OverlayRuntimeState.resetAutoCycleState()
                }
                if (!dispatched) {
                    recentAutoSamples.clear()
                    recentSampleTimesMs.clear()
                    autoFreezeWatchdogCount = 0
                    OverlayRuntimeState.setThrowInProgress(false)
                }
            }
        } else if (maxPasses > 0 && completedPasses >= maxPasses) {
            OverlayRuntimeState.markAutoLocked(completedPasses)
            if (currentSettings.autoThrowEnabled && AutoThrowAccessibilityService.isAvailable() && isBallSettled) {
                delay(90)
                val ballAtThrow = NormalizedPoint(stabilized.ballX, stabilized.ballY)
                val hoopAtThrow = NormalizedPoint(stabilized.hoopX, stabilized.hoopY)
                lastThrowAttemptAtMs = System.currentTimeMillis()
                AutoThrowAccessibilityService.performCalculatedThrow(
                    context = this,
                    settings = currentSettings,
                    learnedProfile = calibrator.currentProfile
                ) { ok ->
                    if (ok) {
                        recordDispatchedThrow(
                            ball = ballAtThrow,
                            hoop = hoopAtThrow,
                            hoopAngleDeg = stabilized.hoopAngleDeg,
                            recommendedArcHeight = stabilized.recommendedArcHeight,
                            waitMs = 1000L
                        )
                    }
                    recentAutoSamples.clear()
                    recentSampleTimesMs.clear()
                    autoFreezeWatchdogCount = 0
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

    private fun medianFloat(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5f
    }

    private fun stabilizeSamples(
        samples: List<AimDetectionResult>,
        timestampsMs: List<Long>
    ): AimDetectionResult {
        if (samples.size <= 1) return samples.last()
        val latest = samples.last()
        val prev = samples[samples.size - 2]
        val n = samples.size.toFloat()

        // Median ball center rejects 1-frame net-thread / mesh flicker cleanly
        val stableBallX = medianFloat(samples.map { it.ballX })
        val stableBallY = medianFloat(samples.map { it.ballY })
        var targetHoopX = medianFloat(samples.map { it.hoopX })
        var targetHoopY = medianFloat(samples.map { it.hoopY })

        // Detect oscillating/moving hoops and predict exact position at ball-arrival time (~0.75..1.08s ahead)
        if (timestampsMs.size >= 2) {
            val dtSec = ((timestampsMs.last() - timestampsMs[timestampsMs.size - 2]) / 1000f)
                .coerceIn(0.08f, 0.8f)
            val dx = latest.hoopX - prev.hoopX
            val dy = latest.hoopY - prev.hoopY
            val hoopShift = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (hoopShift in 0.010f..0.085f) {
                val shotDist = hypot(
                    (latest.hoopX - stableBallX).toDouble(),
                    (latest.hoopY - stableBallY).toDouble()
                ).toFloat()
                val leadSec = (0.74f + shotDist * 0.45f).coerceIn(0.75f, 1.08f)
                targetHoopX = bounceClamp(latest.hoopX + (dx / dtSec) * leadSec, 0.13f, 0.87f)
                targetHoopY = bounceClamp(latest.hoopY + (dy / dtSec) * leadSec, 0.14f, 0.82f)
            }
        }

        return latest.copy(
            ballX = stableBallX,
            ballY = stableBallY,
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
        learnJob?.cancel()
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
