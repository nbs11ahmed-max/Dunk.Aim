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

enum class DetectionEngineMode(
    val id: String,
    val labelAr: String
) {
    HYBRID("hybrid", "ذكي هجين (أوفلاين + AI)"),
    SHAPE_ONLY("shape", "وحش الأوفلاين (بدون نت ⚡)"),
    AI_ONLY("ai", "ذكاء اصطناعي دائماً");

    companion object {
        fun fromId(id: String?): DetectionEngineMode =
            entries.firstOrNull { it.id == id } ?: HYBRID
    }
}

enum class FreestyleTrickMode(
    val id: String,
    val shortLabelAr: String,
    val labelAr: String
) {
    OFF("off", "عادي 🎯", "تصويب طبيعي (أدق وأسرع 🎯)"),
    DOUBLE_WALL("double_wall", "جدارين ⚡", "استعراض جدارين (يصقع بالجدارين ثم يدخل ⚡)"),
    SINGLE_WALL("single_wall", "جدار 🧱", "ارتداد جدار قوي نحو السلة 🧱"),
    SKY_MOON("sky_moon", "رمية السماء 🌙", "قوس عملاق يلامس السقف ثم يغطس عمودياً 🌙"),
    RANDOM_SHOW("random_show", "عشوائي 🎲", "تشكيلة استعراضية متنوعة كل رمية 🎲");

    companion object {
        fun fromId(id: String?): FreestyleTrickMode =
            entries.firstOrNull { it.id == id } ?: OFF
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

enum class RuleCondition(
    val id: String,
    val labelAr: String
) {
    ALL("all", "كل الرميات"),
    NEAR("near", "مسافة قريبة"),
    MID("mid", "مسافة متوسطة"),
    FAR("far", "مسافة بعيدة"),
    HIGH_HOOP("high_hoop", "سلة مرتفعة"),
    LOW_HOOP("low_hoop", "سلة منخفضة"),
    TILTED_ANY("tilted_any", "سلة مائلة"),
    TILTED_AWAY("tilted_away", "مائلة بعيداً"),
    BLOCKED_BACKBOARD("blocked", "سلة مسدودة بلوحة");

    companion object {
        fun fromId(id: String?): RuleCondition =
            entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: ALL
    }
}

data class TacticalRule(
    val id: String,
    val condition: RuleCondition,
    val titleAr: String,
    val powerMultiplier: Float = 1.0f,
    val arcMultiplier: Float = 1.0f,
    val aimXOffset: Float = 0f,
    val forceWallBank: Boolean? = null
)

data class LearnedCalibrationProfile(
    val nearPowerScale: Float = 1.0f,
    val midPowerScale: Float = 1.0f,
    val farPowerScale: Float = 1.0f,
    val learnedArcScale: Float = 1.0f,
    val hardAngleArcScale: Float = 1.0f,
    val preferBankOnBlockedHoop: Boolean = false,
    val learningLocked: Boolean = false,
    val customRules: List<TacticalRule> = emptyList(),
    val bankShotsObserved: Int = 0,
    val videoShotsLearned: Int = 0,
    val lastVideoSummaryAr: String = "",
    val totalAutoScores: Int = 0,
    val totalAutoCorrections: Int = 0,
    val humanShotsLearned: Int = 0
) {
    fun powerForDistance(isoDist: Float): Float = when {
        isoDist < 0.36f -> nearPowerScale
        isoDist <= 0.54f -> midPowerScale
        else -> farPowerScale
    }.coerceIn(0.68f, 1.42f)

    fun arcForShot(hoopAngleDeg: Float, recommendedArcHeight: Float): Float {
        val isHardShot = kotlin.math.abs(hoopAngleDeg) >= 10f || recommendedArcHeight >= 1.08f
        return if (isHardShot) {
            (learnedArcScale * 0.35f + hardAngleArcScale * 0.65f).coerceIn(0.70f, 1.50f)
        } else {
            learnedArcScale.coerceIn(0.65f, 1.50f)
        }
    }

    fun averagePowerScale(): Float =
        ((nearPowerScale + midPowerScale + farPowerScale) / 3f).coerceIn(0.68f, 1.42f)
}

data class OverlaySettings(
    val gravityScale: Float = 1.0f,
    val pullBackMultiplier: Float = 1.0f,
    val lineOpacity: Float = 0.72f,
    val strokeWidthDp: Float = 4.5f,
    val colorOption: TrajectoryColorOption = TrajectoryColorOption.CYAN,
    val autoScanEnabled: Boolean = false,
    val autoScanIntervalMs: Long = 650L,
    val autoScanMaxCount: Int = 2, // 0 = continuous, 1..10 = exact scan passes before locking
    val detectionEngineMode: DetectionEngineMode = DetectionEngineMode.HYBRID,
    val freestyleMode: FreestyleTrickMode = FreestyleTrickMode.OFF,
    val autoThrowEnabled: Boolean = false,
    val learningModeEnabled: Boolean = false,
    val throwPowerScale: Float = 1.0f,
    val showPullBackGuide: Boolean = false,
    val showLandingReticle: Boolean = true
)

data class TrajectorySolution(
    val points: List<NormalizedPoint>,
    val pullBackPoint: NormalizedPoint,
    val entryPoint: NormalizedPoint,
    val apexPoint: NormalizedPoint,
    val launchAngleDeg: Float,
    val entryAngleDeg: Float,
    val swipeDragNormX: Float,
    val swipeDragNormY: Float
)
