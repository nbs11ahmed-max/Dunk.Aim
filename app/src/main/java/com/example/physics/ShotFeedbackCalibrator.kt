package com.example.physics

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

enum class ShotOutcome {
    NONE,
    SCORED,
    MISSED_SHORT,
    MISSED_LONG,
    MISSED_RIM_BOUNCE,
    MISSED_FALL_LOST,
    MISSED_UNKNOWN
}

data class CalibrationUpdate(
    val outcome: ShotOutcome,
    val newPowerMultiplier: Float,
    val newArcScale: Float,
    val streak: Int,
    val updatedProfile: LearnedCalibrationProfile,
    val noteAr: String = ""
)

data class HumanLearningUpdate(
    val learned: Boolean,
    val updatedProfile: LearnedCalibrationProfile,
    val noteAr: String
)

/**
 * Persistent closed-loop shot calibrator and offline human-play learner:
 * 1. Tracks thrown shots in real time—including rapid downward falls off-screen when a shot misses
 *    and triggers Game Over—to diagnose whether the shot was short, long, or rim-bounced.
 * 2. Adjusts near / mid / far distance-band power multipliers and arc clearance persistently.
 * 3. Analyzes successful human shots in Learn Mode to adopt the player's own winning arc height.
 */
class ShotFeedbackCalibrator {

    private data class ActiveShot(
        val ball: NormalizedPoint,
        val hoop: NormalizedPoint,
        val isoDist: Float,
        val expectedApexY: Float,
        val dispatchedAtMs: Long
    )

    private var activeShot: ActiveShot? = null
    private val flightSamples = mutableListOf<NormalizedPoint>()
    private var lastAdjustmentBandPower = 1.0f

    var currentProfile: LearnedCalibrationProfile = LearnedCalibrationProfile()
        private set

    val sessionPowerMultiplier: Float
        get() = lastAdjustmentBandPower

    var consecutiveScores: Int = 0
        private set

    fun hasActiveShot(): Boolean = activeShot != null

    fun activeShotAgeMs(nowMs: Long = System.currentTimeMillis()): Long =
        activeShot?.let { nowMs - it.dispatchedAtMs } ?: 0L

    fun syncFromStorage(profile: LearnedCalibrationProfile) {
        currentProfile = profile
        lastAdjustmentBandPower = profile.midPowerScale
    }

    fun onShotDispatched(
        ball: NormalizedPoint,
        hoop: NormalizedPoint,
        nowMs: Long = System.currentTimeMillis(),
        aspectRatio: Float = 9f / 16f,
        expectedApexY: Float = (minOf(ball.y, hoop.y) - 0.18f).coerceAtLeast(0.085f)
    ) {
        val isoDx = (hoop.x - ball.x) * aspectRatio.coerceIn(0.35f, 2.5f)
        val isoDy = hoop.y - ball.y
        val isoDist = sqrt(isoDx * isoDx + isoDy * isoDy).coerceAtLeast(0.05f)
        activeShot = ActiveShot(
            ball = ball,
            hoop = hoop,
            isoDist = isoDist,
            expectedApexY = expectedApexY,
            dispatchedAtMs = nowMs
        )
        lastAdjustmentBandPower = currentProfile.powerForDistance(isoDist)
        flightSamples.clear()
    }

    fun recordFlightSample(point: NormalizedPoint) {
        if (activeShot == null) return
        if (flightSamples.size < 18) {
            flightSamples.add(point)
        }
    }

    /**
     * Detects when the ball drops fast downward past both hoops toward the bottom of the screen,
     * which in Dunk Shot immediately precedes the ball disappearing into Game Over.
     */
    fun isRapidDownwardFall(): Boolean {
        val shot = activeShot ?: return false
        if (flightSamples.size < 2) return false
        val latest = flightSamples.last()
        val prev = flightSamples[flightSamples.size - 2]
        val dy = latest.y - prev.y
        val lowFloor = max(shot.ball.y, shot.hoop.y) + 0.085f
        return (latest.y >= lowFloor || latest.y >= 0.80f) && dy > 0.015f
    }

    fun resetSession() {
        // Preserve long-term learned profile; clear only transient in-flight state and current streak
        activeShot = null
        flightSamples.clear()
        consecutiveScores = 0
    }

    /**
     * Called as soon as the thrown ball drops fast downward and disappears off-screen (Game Over).
     * Diagnoses short vs long vs rim bounce from pre-fall flight samples and updates the matching band.
     */
    fun onBallLostFalling(): CalibrationUpdate {
        val shot = activeShot ?: return CalibrationUpdate(
            outcome = ShotOutcome.NONE,
            newPowerMultiplier = lastAdjustmentBandPower,
            newArcScale = currentProfile.learnedArcScale,
            streak = consecutiveScores,
            updatedProfile = currentProfile
        )
        activeShot = null
        consecutiveScores = 0
        return applyMissDiagnostics(shot, preferFallFallback = true)
    }

    fun onNextBallSettled(
        newBall: NormalizedPoint,
        nowMs: Long = System.currentTimeMillis()
    ): CalibrationUpdate {
        val shot = activeShot ?: return CalibrationUpdate(
            outcome = ShotOutcome.NONE,
            newPowerMultiplier = lastAdjustmentBandPower,
            newArcScale = currentProfile.learnedArcScale,
            streak = consecutiveScores,
            updatedProfile = currentProfile
        )
        activeShot = null

        val distFromOldBall = hypot(
            (newBall.x - shot.ball.x).toDouble(),
            (newBall.y - shot.ball.y).toDouble()
        ).toFloat()

        val elapsedMs = nowMs - shot.dispatchedAtMs

        // If the ball took > 4.2s to settle (e.g. player restarted manually after a menu screen),
        // don't falsely treat the new round's ball location as a score.
        if (elapsedMs > 4200L) {
            consecutiveScores = 0
            flightSamples.clear()
            return CalibrationUpdate(
                outcome = ShotOutcome.MISSED_UNKNOWN,
                newPowerMultiplier = currentProfile.powerForDistance(shot.isoDist),
                newArcScale = currentProfile.learnedArcScale,
                streak = 0,
                updatedProfile = currentProfile
            )
        }

        // In Dunk Shot, the settled ball shifts cleanly >= 0.068f only when the ball scored & camera panned
        if (distFromOldBall >= 0.068f) {
            consecutiveScores++
            currentProfile = currentProfile.copy(
                totalAutoScores = currentProfile.totalAutoScores + 1
            )
            lastAdjustmentBandPower = currentProfile.powerForDistance(shot.isoDist)
            flightSamples.clear()
            return CalibrationUpdate(
                outcome = ShotOutcome.SCORED,
                newPowerMultiplier = lastAdjustmentBandPower,
                newArcScale = currentProfile.learnedArcScale,
                streak = consecutiveScores,
                updatedProfile = currentProfile,
                noteAr = if (consecutiveScores >= 2) "سلسلة ناجحة: $consecutiveScores ⚡" else "رمية ناجحة ✓"
            )
        }

        consecutiveScores = 0
        return applyMissDiagnostics(shot, preferFallFallback = false)
    }

    /**
     * Learning from Human Play (works Offline, Hybrid, and Online):
     * Inspects a ball trajectory that actually SCORED when thrown manually by the player,
     * extracts both the player's winning peak arc height AND horizontal/flight-time power bias
     * relative to baseline physics, and adapts learnedArcScale + distance-band power persistently.
     */
    fun learnFromHumanShot(
        startBall: NormalizedPoint,
        targetHoop: NormalizedPoint,
        hoopAngleDeg: Float,
        recommendedArcHeight: Float,
        humanSamples: List<NormalizedPoint>,
        settings: OverlaySettings,
        aspectRatio: Float,
        flightDurationMs: Long = 0L
    ): HumanLearningUpdate {
        if (humanSamples.size < 2) {
            return HumanLearningUpdate(
                learned = false,
                updatedProfile = currentProfile,
                noteAr = "نقاط المسار غير كافية للتعلّم — العب الرمية التالية"
            )
        }

        // Reject wild multi-wall trick bounces (x touching screen margins)
        val touchedExtremeWall = humanSamples.any { it.x <= 0.045f || it.x >= 0.955f }
        if (touchedExtremeWall) {
            return HumanLearningUpdate(
                learned = false,
                updatedProfile = currentProfile,
                noteAr = "رمية ارتداد جانبي — لن تغيّر القوس الأساسي"
            )
        }

        val baseline = TrajectorySolver.solve(
            ball = startBall,
            hoop = targetHoop,
            hoopAngleDeg = hoopAngleDeg,
            settings = settings,
            recommendedArcHeight = recommendedArcHeight,
            aspectRatio = aspectRatio,
            sampleCount = 24,
            learnedProfile = LearnedCalibrationProfile() // uncalibrated baseline
        )

        val observedMinY = minOf(startBall.y, humanSamples.minOf { it.y })
        val observedRise = (startBall.y - observedMinY).coerceAtLeast(0.03f)
        val baselineRise = (startBall.y - baseline.apexPoint.y).coerceAtLeast(0.03f)

        val arcRatio = (observedRise / baselineRise).coerceIn(0.65f, 1.50f)
        // Faster adaptation on the first 12 learned shots so improvement is felt right away
        val blendAlpha = if (currentProfile.humanShotsLearned < 12) 0.42f else 0.25f
        val blendedArc = (currentProfile.learnedArcScale * (1f - blendAlpha) + arcRatio * blendAlpha)
            .coerceIn(0.65f, 1.50f)

        val isoDx = (targetHoop.x - startBall.x) * aspectRatio.coerceIn(0.35f, 2.5f)
        val isoDy = targetHoop.y - startBall.y
        val isoDist = sqrt(isoDx * isoDx + isoDy * isoDy).coerceAtLeast(0.05f)

        // If we observed clean flight duration (0.45s..1.45s), nudge matching distance-band power slightly
        // toward stabilizing around the player's natural tempo (softly nudged toward clean center)
        val existingBandPower = currentProfile.powerForDistance(isoDist)
        val adjustedBandPower = if (flightDurationMs in 450L..1450L) {
            val expectedDurationSec = (0.58f + isoDist * 0.56f) * sqrt(arcRatio)
            val observedSec = flightDurationMs / 1000f
            val tempoRatio = (expectedDurationSec / observedSec).coerceIn(0.86f, 1.16f)
            (existingBandPower * 0.85f + (existingBandPower * tempoRatio) * 0.15f)
                .coerceIn(0.68f, 1.42f)
        } else {
            existingBandPower
        }

        currentProfile = withBandPower(isoDist, adjustedBandPower).copy(
            learnedArcScale = blendedArc,
            humanShotsLearned = currentProfile.humanShotsLearned + 1
        )
        lastAdjustmentBandPower = currentProfile.powerForDistance(isoDist)
        return HumanLearningUpdate(
            learned = true,
            updatedProfile = currentProfile,
            noteAr = "تعلّم من رميتك 🎓 (#${currentProfile.humanShotsLearned}) • قوس ${String.format("%.2f", blendedArc)}x"
        )
    }

    private fun applyMissDiagnostics(
        shot: ActiveShot,
        preferFallFallback: Boolean
    ): CalibrationUpdate {
        val dxTarget = shot.hoop.x - shot.ball.x
        var outcome = if (preferFallFallback) ShotOutcome.MISSED_FALL_LOST else ShotOutcome.MISSED_UNKNOWN
        var powerFactor = 1.0f
        var arcFactor = 1.0f

        if (flightSamples.isNotEmpty() && abs(dxTarget) >= 0.06f) {
            val goingRight = dxTarget > 0f
            val maxProgress = flightSamples.maxOf { sample ->
                (sample.x - shot.ball.x) / dxTarget
            }
            val overshotSide = flightSamples.any { sample ->
                if (goingRight) sample.x > shot.hoop.x + 0.035f
                else sample.x < shot.hoop.x - 0.035f
            }

            if (overshotSide || maxProgress > 1.10f) {
                outcome = ShotOutcome.MISSED_LONG
                powerFactor = 0.92f
            } else if (maxProgress < 0.90f) {
                outcome = ShotOutcome.MISSED_SHORT
                powerFactor = 1.09f
            } else {
                // Reached rim horizontal zone (~0.90..1.10) then bounced off and dropped!
                outcome = ShotOutcome.MISSED_RIM_BOUNCE
                val minYReached = flightSamples.minOf { it.y }
                if (minYReached > shot.expectedApexY + 0.035f) {
                    // Too flat into front rim -> lift arc and slight power boost
                    arcFactor = 1.06f
                    powerFactor = 1.03f
                } else {
                    // Struck back rim slightly hard -> trim power gently
                    powerFactor = 0.96f
                }
            }
        } else if (flightSamples.isNotEmpty()) {
            val minYReached = flightSamples.minOf { it.y }
            if (minYReached > shot.hoop.y + 0.02f) {
                outcome = ShotOutcome.MISSED_SHORT
                powerFactor = 1.09f
            } else if (preferFallFallback) {
                outcome = ShotOutcome.MISSED_FALL_LOST
                powerFactor = 1.06f
            }
        } else if (preferFallFallback) {
            // Disappeared immediately before flight samples caught up -> usually short/steep
            outcome = ShotOutcome.MISSED_FALL_LOST
            powerFactor = 1.06f
        }

        val updatedBandPower = updateBandPower(shot.isoDist, powerFactor)
        val updatedArc = (currentProfile.learnedArcScale * arcFactor).coerceIn(0.72f, 1.38f)

        if (powerFactor != 1.0f || arcFactor != 1.0f) {
            currentProfile = withBandPower(shot.isoDist, updatedBandPower).copy(
                learnedArcScale = updatedArc,
                totalAutoCorrections = currentProfile.totalAutoCorrections + 1
            )
        }
        lastAdjustmentBandPower = updatedBandPower
        flightSamples.clear()

        val note = when (outcome) {
            ShotOutcome.MISSED_SHORT -> "قصيرة ❌ — رفع القوة وحفظها (${String.format("%.2f", updatedBandPower)}x)"
            ShotOutcome.MISSED_LONG -> "طويلة ❌ — خفض القوة وحفظها (${String.format("%.2f", updatedBandPower)}x)"
            ShotOutcome.MISSED_RIM_BOUNCE -> "ارتدت من الحلقة ❌ — تعديل القوس والقوة تلقائياً"
            ShotOutcome.MISSED_FALL_LOST -> "سقوط الكرة ❌ — تصحيح تلقائي (${String.format("%.2f", updatedBandPower)}x)"
            else -> "تم رصد الإخفاق وإعادة الضبط"
        }

        return CalibrationUpdate(
            outcome = outcome,
            newPowerMultiplier = updatedBandPower,
            newArcScale = updatedArc,
            streak = 0,
            updatedProfile = currentProfile,
            noteAr = note
        )
    }

    private fun updateBandPower(isoDist: Float, factor: Float): Float {
        val prev = currentProfile.powerForDistance(isoDist)
        return (prev * factor).coerceIn(0.68f, 1.42f)
    }

    private fun withBandPower(isoDist: Float, newValue: Float): LearnedCalibrationProfile = when {
        isoDist < 0.36f -> currentProfile.copy(nearPowerScale = newValue)
        isoDist <= 0.54f -> currentProfile.copy(midPowerScale = newValue)
        else -> currentProfile.copy(farPowerScale = newValue)
    }
}
