package com.example.data

import com.example.physics.AimDetectionResult
import com.example.physics.NormalizedPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OverlayRuntimeSnapshot(
    val isOverlayRunning: Boolean = false,
    val hasMediaProjection: Boolean = false,
    val isScanning: Boolean = false,
    val isManualEditMode: Boolean = false,
    val isLineVisible: Boolean = true,
    val ballPoint: NormalizedPoint = NormalizedPoint(0.28f, 0.68f),
    val hoopPoint: NormalizedPoint = NormalizedPoint(0.72f, 0.38f),
    val hoopAngleDeg: Float = 0f,
    val recommendedArcHeight: Float = 0.8f,
    val confidence: Float = 0f,
    val shotNote: String = "جاهز — اضغط مسح فوق اللعبة لتحديد الكرة والسلة تلقائياً",
    val lastError: String? = null,
    val lastScanDurationMs: Long? = null,
    val scanCount: Int = 0,
    val gameDetected: Boolean = false
)

object OverlayRuntimeState {
    private val _state = MutableStateFlow(OverlayRuntimeSnapshot())
    val state: StateFlow<OverlayRuntimeSnapshot> = _state.asStateFlow()

    fun setServiceRunning(running: Boolean, hasProjection: Boolean) {
        _state.update {
            it.copy(
                isOverlayRunning = running,
                hasMediaProjection = hasProjection,
                isScanning = if (!running) false else it.isScanning,
                isManualEditMode = if (!running) false else it.isManualEditMode,
                lastError = if (!running) null else it.lastError
            )
        }
    }

    fun setProjectionActive(active: Boolean) {
        _state.update { it.copy(hasMediaProjection = active) }
    }

    fun setScanning(scanning: Boolean) {
        _state.update {
            it.copy(
                isScanning = scanning,
                lastError = if (scanning) null else it.lastError
            )
        }
    }

    fun toggleLineVisible() {
        _state.update { it.copy(isLineVisible = !it.isLineVisible) }
    }

    fun toggleManualEditMode() {
        _state.update {
            it.copy(
                isManualEditMode = !it.isManualEditMode,
                isLineVisible = true
            )
        }
    }

    fun setManualEditMode(enabled: Boolean) {
        _state.update { it.copy(isManualEditMode = enabled) }
    }

    fun updateManualMarkers(ball: NormalizedPoint? = null, hoop: NormalizedPoint? = null) {
        _state.update { current ->
            current.copy(
                ballPoint = ball ?: current.ballPoint,
                hoopPoint = hoop ?: current.hoopPoint,
                shotNote = "وضع الضبط اليدوي — اسحب النقاط فوق السلة والكرة",
                gameDetected = true,
                lastError = null
            )
        }
    }

    fun applyDetection(result: AimDetectionResult, durationMs: Long) {
        _state.update { current ->
            if (result.gameDetected) {
                current.copy(
                    isScanning = false,
                    gameDetected = true,
                    ballPoint = NormalizedPoint(
                        result.ballX.coerceIn(0.03f, 0.97f),
                        result.ballY.coerceIn(0.05f, 0.95f)
                    ),
                    hoopPoint = NormalizedPoint(
                        result.hoopX.coerceIn(0.03f, 0.97f),
                        result.hoopY.coerceIn(0.05f, 0.95f)
                    ),
                    hoopAngleDeg = result.hoopAngleDeg.coerceIn(-40f, 40f),
                    recommendedArcHeight = result.recommendedArcHeight.coerceIn(0.45f, 1.45f),
                    confidence = result.confidence.coerceIn(0f, 1f),
                    shotNote = result.shotNote.ifBlank { "تم تحديد السلة بنجاح" },
                    lastError = null,
                    lastScanDurationMs = durationMs,
                    scanCount = current.scanCount + 1
                )
            } else {
                current.copy(
                    isScanning = false,
                    gameDetected = false,
                    confidence = result.confidence.coerceIn(0f, 1f),
                    shotNote = result.shotNote.ifBlank { "لم يتم رصد لعبة Dunk Shot في الشاشة" },
                    lastError = null,
                    lastScanDurationMs = durationMs,
                    scanCount = current.scanCount + 1
                )
            }
        }
    }

    fun setError(message: String) {
        _state.update {
            it.copy(
                isScanning = false,
                lastError = message
            )
        }
    }
}
