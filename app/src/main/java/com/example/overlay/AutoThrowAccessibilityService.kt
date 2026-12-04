package com.example.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.example.data.OverlayRuntimeState
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.OverlaySettings
import com.example.physics.TrajectorySolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AutoThrowService"

class AutoThrowAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var instance: AutoThrowAccessibilityService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isAvailable(): Boolean = instance != null

        fun performCalculatedThrow(
            context: Context,
            settings: OverlaySettings,
            sessionPowerMultiplier: Float = 1.0f,
            learnedProfile: LearnedCalibrationProfile = OverlayRuntimeState.state.value.learnedProfile,
            onCompleted: (Boolean) -> Unit
        ): Boolean {
            val service = instance ?: return false
            val snapshot = OverlayRuntimeState.state.value
            if (!snapshot.gameDetected) {
                OverlayRuntimeState.setError("حدد السلة أولاً قبل الرمي التلقائي")
                return false
            }
            return service.dispatchThrowGesture(
                settings = settings,
                sessionPowerMultiplier = sessionPowerMultiplier,
                learnedProfile = learnedProfile,
                onCompleted = onCompleted
            )
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        Log.i(TAG, "AutoThrowAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No event inspection required; gesture-only service
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    private fun resolveScreenSize(): Pair<Float, Float> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rect = wm.maximumWindowMetrics.bounds
            rect.width().toFloat().coerceAtLeast(360f) to rect.height().toFloat().coerceAtLeast(640f)
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat().coerceAtLeast(360f) to dm.heightPixels.toFloat().coerceAtLeast(640f)
        }
    }

    private fun dispatchThrowGesture(
        settings: OverlaySettings,
        sessionPowerMultiplier: Float,
        learnedProfile: LearnedCalibrationProfile,
        onCompleted: (Boolean) -> Unit
    ): Boolean {
        val snapshot = OverlayRuntimeState.state.value
        val (screenW, screenH) = resolveScreenSize()

        val solution = TrajectorySolver.solve(
            ball = snapshot.ballPoint,
            hoop = snapshot.hoopPoint,
            hoopAngleDeg = snapshot.hoopAngleDeg,
            settings = settings,
            recommendedArcHeight = snapshot.recommendedArcHeight,
            aspectRatio = screenW / screenH,
            sampleCount = 24,
            sessionPowerMultiplier = sessionPowerMultiplier,
            learnedProfile = learnedProfile
        )

        val rawDx = solution.swipeDragNormX * screenW
        val rawDy = solution.swipeDragNormY * screenH

        // Choose a safe starting anchor away from top HUD & screen edges with full drag headroom
        val startX = (if (rawDx < 0f) screenW * 0.72f else screenW * 0.28f)
            .coerceIn(screenW * 0.16f, screenW * 0.84f)
        val startY = (if (rawDy > 0f) screenH * 0.39f else screenH * 0.62f)
            .coerceIn(screenH * 0.22f, screenH * 0.74f)

        val minSafeX = screenW * 0.08f
        val maxSafeX = screenW * 0.92f
        val minSafeY = screenH * 0.16f
        val maxSafeY = screenH * 0.88f

        // Proportionally scale (rawDx, rawDy) ONLY if necessary so the exact throw angle is NEVER skewed!
        var scale = 1f
        if (rawDx > 0.001f && startX + rawDx > maxSafeX) {
            scale = kotlin.math.min(scale, (maxSafeX - startX) / rawDx)
        } else if (rawDx < -0.001f && startX + rawDx < minSafeX) {
            scale = kotlin.math.min(scale, (minSafeX - startX) / rawDx)
        }
        if (rawDy > 0.001f && startY + rawDy > maxSafeY) {
            scale = kotlin.math.min(scale, (maxSafeY - startY) / rawDy)
        } else if (rawDy < -0.001f && startY + rawDy < minSafeY) {
            scale = kotlin.math.min(scale, (minSafeY - startY) / rawDy)
        }
        val clampedScale = scale.coerceIn(0.25f, 1.0f)

        val endX = startX + rawDx * clampedScale
        val endY = startY + rawDy * clampedScale

        val callback = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                OverlayRuntimeState.setThrowInProgress(false)
                onCompleted(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                OverlayRuntimeState.setThrowInProgress(false)
                onCompleted(false)
            }
        }

        OverlayRuntimeState.setThrowInProgress(true)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Stage 1 (45ms): stationary anchor press at (startX, startY) so Dunk Shot registers P0 cleanly
            val anchorPath = Path().apply {
                moveTo(startX, startY)
                lineTo(startX, startY)
            }
            val anchorStroke = GestureDescription.StrokeDescription(anchorPath, 0L, 45L, true)
            dispatchGesture(
                GestureDescription.Builder().addStroke(anchorStroke).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        // Stage 2 (220ms): smooth pull along exact trajectory vector
                        val dragPath = Path().apply {
                            moveTo(startX, startY)
                            lineTo(endX, endY)
                        }
                        val dragStroke = anchorStroke.continueStroke(dragPath, 0L, 220L, true)
                        dispatchGesture(
                            GestureDescription.Builder().addStroke(dragStroke).build(),
                            object : GestureResultCallback() {
                                override fun onCompleted(gestureDescription: GestureDescription?) {
                                    // Stage 3 (90ms): zero-velocity settle hold then clean release
                                    val holdPath = Path().apply {
                                        moveTo(endX, endY)
                                        lineTo(endX, endY)
                                    }
                                    val releaseStroke = dragStroke.continueStroke(holdPath, 0L, 90L, false)
                                    val ok = dispatchGesture(
                                        GestureDescription.Builder().addStroke(releaseStroke).build(),
                                        callback,
                                        null
                                    )
                                    if (!ok) {
                                        OverlayRuntimeState.setThrowInProgress(false)
                                        onCompleted(false)
                                    }
                                }

                                override fun onCancelled(gestureDescription: GestureDescription?) {
                                    OverlayRuntimeState.setThrowInProgress(false)
                                    onCompleted(false)
                                }
                            },
                            null
                        )
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        OverlayRuntimeState.setThrowInProgress(false)
                        onCompleted(false)
                    }
                },
                null
            )
        } else {
            val dragPath = Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
            val stroke = GestureDescription.StrokeDescription(dragPath, 0L, 320L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(gesture, callback, null)
            if (!ok) {
                OverlayRuntimeState.setThrowInProgress(false)
                onCompleted(false)
            }
            ok
        }
    }
}
