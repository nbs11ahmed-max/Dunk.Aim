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
            onCompleted: (Boolean) -> Unit
        ): Boolean {
            val service = instance ?: return false
            val snapshot = OverlayRuntimeState.state.value
            if (!snapshot.gameDetected) {
                OverlayRuntimeState.setError("حدد السلة أولاً قبل الرمي التلقائي")
                return false
            }
            return service.dispatchThrowGesture(settings, onCompleted)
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
            sampleCount = 24
        )

        val dragDx = solution.swipeDragNormX * screenW
        val dragDy = solution.swipeDragNormY * screenH

        // Choose a safe starting anchor in the central play zone so dragging never hits screen edges
        val startX = (if (dragDx < 0f) screenW * 0.64f else screenW * 0.36f)
            .coerceIn(screenW * 0.18f, screenW * 0.82f)
        val startY = (screenH * 0.48f)

        val endX = (startX + dragDx).coerceIn(screenW * 0.09f, screenW * 0.91f)
        val endY = (startY + dragDy).coerceIn(screenH * 0.18f, screenH * 0.86f)

        val dragPath = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }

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
            // Stage 1: smooth drag to pull-back point (260ms), holding finger down
            val dragStroke = GestureDescription.StrokeDescription(dragPath, 0L, 260L, true)
            val dragBuilder = GestureDescription.Builder().addStroke(dragStroke)
            dispatchGesture(dragBuilder.build(), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    // Stage 2: tiny 80ms settle hold at exact release point, then release!
                    val holdPath = Path().apply {
                        moveTo(endX, endY)
                        lineTo(endX, endY)
                    }
                    val releaseStroke = dragStroke.continueStroke(holdPath, 0L, 80L, false)
                    val releaseBuilder = GestureDescription.Builder().addStroke(releaseStroke)
                    val ok = dispatchGesture(releaseBuilder.build(), callback, null)
                    if (!ok) {
                        OverlayRuntimeState.setThrowInProgress(false)
                        onCompleted(false)
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    OverlayRuntimeState.setThrowInProgress(false)
                    onCompleted(false)
                }
            }, null)
        } else {
            val stroke = GestureDescription.StrokeDescription(dragPath, 0L, 340L)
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
