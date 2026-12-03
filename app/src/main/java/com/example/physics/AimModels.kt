package com.example.physics

import androidx.compose.ui.graphics.Color

enum class TrajectoryColorOption(
    val id: String,
    val labelAr: String,
    val argb: Int,
    val composeColor: Color
) {
    CYAN("cyan", "سماوي نيون", 0xFF00E5FF.toInt(), Color(0xFF00E5FF)),
    ORANGE("orange", "برتقالي سلة", 0xFFFF6B1A.toInt(), Color(0xFFFF6B1A)),
    GREEN("green", "أخضر ليزر", 0xFF00E676.toInt(), Color(0xFF00E676)),
    WHITE("white", "أبيض شفاف", 0xFFFFFFFF.toInt(), Color(0xFFFFFFFF));

    companion object {
        fun fromId(id: String?): TrajectoryColorOption =
            entries.firstOrNull { it.id == id } ?: CYAN
    }
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
)

data class AimDetectionResult(
    val gameDetected: Boolean,
    val ballX: Float,
    val ballY: Float,
    val hoopX: Float,
    val hoopY: Float,
    val hoopAngleDeg: Float,
    val recommendedArcHeight: Float,
    val confidence: Float,
    val shotNote: String
)

data class OverlaySettings(
    val gravityScale: Float = 1.0f,
    val pullBackMultiplier: Float = 1.0f,
    val lineOpacity: Float = 0.72f,
    val strokeWidthDp: Float = 4.5f,
    val colorOption: TrajectoryColorOption = TrajectoryColorOption.CYAN,
    val autoScanEnabled: Boolean = false,
    val autoScanIntervalMs: Long = 2200L,
    val showPullBackGuide: Boolean = true,
    val showLandingReticle: Boolean = true
)

data class TrajectorySolution(
    val points: List<NormalizedPoint>,
    val pullBackPoint: NormalizedPoint,
    val entryPoint: NormalizedPoint,
    val apexPoint: NormalizedPoint,
    val launchAngleDeg: Float,
    val entryAngleDeg: Float
)
