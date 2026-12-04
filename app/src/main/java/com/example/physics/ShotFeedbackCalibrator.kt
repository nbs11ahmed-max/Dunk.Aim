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
 * Persistent closed-loop shot calibrator and offline/online human-play learner:
 * 1. Tracks thrown shots safely without mistaking scoring camera pans for misses.
 * 2. Detects true rapid downward misses outside the target hoop or confirmed Game Over losses,
 *    diagnoses short vs long vs rim bounce, and adapts near / mid / far power & arc smoothly (±6-7%).
 * 3. Analyzes verified human scoring parabolas to learn the player's natural arc height cleanly.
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
     * Detects when the ball has clearly missed the target hoop pocket AND is plummeting rapidly
     * below the hoops toward the bottom edge of the screen.
     * Guards against false positives while a scoring ball settles inside the target net.
     */
    fun isRapidDownwardFall(): Boolean {
        val shot = activeShot ?: return false
        if (flightSamples.size < 2) return false
        val latest = flightSamples.last()
        val prev = flightSamples[flightSamples.size - 2]
        val dy = latest.y - prev.y
        val distFromTargetHoop = hypot(
            (latest.x - shot.hoop.x).toDouble(),
            (latest.y - shot.hoop.y).toDouble()
        ).toFloat()
        val lowFloor = max(shot.ball.y, shot.hoop.y) + 0.135f
        return distFromTargetHoop >= 0.12f && (latest.y >= lowFloor || latest.y >= 0.85f) && dy > 0.022f
    }

    fun resetSession() {
        activeShot = null
        flightSamples.clear()
        consecutiveScores = 0
    }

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

        // In Dunk Shot, settled ball shifts cleanly >= 0.068f only when the shot scored & camera panned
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
     * Learning from Human Play (Offline + Hybrid + Online):
     * - Clean open shots calibrate learnedArcScale.
     * - Difficult tilted / backboard-guarded shots calibrate hardAngleArcScale.
     * - Successful wall-bank shots enable preferBankOnBlockedHoop without skewing normal open arcs.
     */
    fun learnFromHumanShot(
        startBall: NormalizedPoint,
        targetHoop: NormalizedPoint,
        hoopAngleDeg: Float,
        recommendedArcHeight: Float,
        humanSamples: List<NormalizedPoint>,
        settings: OverlaySettings,
        aspectRatio: Float
    ): HumanLearningUpdate {
        if (currentProfile.learningLocked) {
            return HumanLearningUpdate(
                learned = false,
                updatedProfile = currentProfile,
                noteAr = "التعلّم مثبّت 🔒 — الإعدادات محمية من التغيير"
            )
        }
        if (humanSamples.size < 2) {
            return HumanLearningUpdate(
                learned = false,
                updatedProfile = currentProfile,
                noteAr = "نقاط المسار غير كافية للتعلّم — العب الرمية التالية"
            )
        }

        val touchedWall = humanSamples.any { it.x <= 0.055f || it.x >= 0.945f }
        if (touchedWall) {
            val newBanks = currentProfile.bankShotsObserved + 1
            val enableBank = recommendedArcHeight >= 1.12f || newBanks >= 2
            currentProfile = currentProfile.copy(
                bankShotsObserved = newBanks,
                preferBankOnBlockedHoop = currentProfile.preferBankOnBlockedHoop || enableBank,
                humanShotsLearned = currentProfile.humanShotsLearned + 1
            )
            return HumanLearningUpdate(
                learned = true,
                updatedProfile = currentProfile,
                noteAr = if (currentProfile.preferBankOnBlockedHoop) {
                    "تم تعلّم رمية الجدار 🧱 (مفعّل للسلات المغلقة)"
                } else {
                    "رصد ارتداد جدار ناجح 🧱 (#$newBanks)"
                }
            )
        }

        val observedMinY = minOf(startBall.y, humanSamples.minOf { it.y })
        val observedRise = (startBall.y - observedMinY).coerceAtLeast(0.03f)
        // Require a genuine upward arc above startBall before adjusting arc geometry
        if (observedRise < 0.055f) {
            return HumanLearningUpdate(
                learned = false,
                updatedProfile = currentProfile,
                noteAr = "مسار مسطح جداً — لم يُعدّل القوس"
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
            learnedProfile = LearnedCalibrationProfile()
        )
        val baselineRise = (startBall.y - baseline.apexPoint.y).coerceAtLeast(0.03f)
        val arcRatio = (observedRise / baselineRise).coerceIn(0.72f, 1.40f)
        val isHardShot = abs(hoopAngleDeg) >= 10f || recommendedArcHeight >= 1.08f
        val blendAlpha = if (currentProfile.humanShotsLearned < 10) 0.34f else 0.22f

        currentProfile = if (isHardShot) {
            val blendedHard = (currentProfile.hardAngleArcScale * (1f - blendAlpha) + arcRatio * blendAlpha)
                .coerceIn(0.75f, 1.45f)
            currentProfile.copy(
                hardAngleArcScale = blendedHard,
                humanShotsLearned = currentProfile.humanShotsLearned + 1
            )
        } else {
            val blendedArc = (currentProfile.learnedArcScale * (1f - blendAlpha) + arcRatio * blendAlpha)
                .coerceIn(0.70f, 1.42f)
            currentProfile.copy(
                learnedArcScale = blendedArc,
                humanShotsLearned = currentProfile.humanShotsLearned + 1
            )
        }

        return HumanLearningUpdate(
            learned = true,
            updatedProfile = currentProfile,
            noteAr = if (isHardShot) {
                "تعلّم زاوية صعبة 🎯 (#${currentProfile.humanShotsLearned}) • ${String.format("%.2f", currentProfile.hardAngleArcScale)}x"
            } else {
                "تعلّم من رميتك 🎓 (#${currentProfile.humanShotsLearned}) • قوس ${String.format("%.2f", currentProfile.learnedArcScale)}x"
            }
        )
    }

    /**
     * Merges frame-accurate physics extracted from a gameplay video together with optional
     * Gemini multimodal coaching adjustments into the persistent LearnedCalibrationProfile.
     */
    fun applyVideoLearningBatch(
        normalArcRatios: List<Float>,
        hardAngleArcRatios: List<Float>,
        nearPowerFactors: List<Float>,
        midPowerFactors: List<Float>,
        farPowerFactors: List<Float>,
        bankShotsCount: Int,
        totalScoredShots: Int,
        aiArcScale: Float? = null,
        aiHardAngleArcScale: Float? = null,
        aiNearPowerAdjust: Float? = null,
        aiMidPowerAdjust: Float? = null,
        aiFarPowerAdjust: Float? = null,
        aiPreferBankOnBlocked: Boolean? = null,
        summaryAr: String
    ): LearnedCalibrationProfile {
        val cvArc = if (normalArcRatios.isNotEmpty()) {
            normalArcRatios.average().toFloat().coerceIn(0.72f, 1.38f)
        } else {
            currentProfile.learnedArcScale
        }
        val targetArc = if (aiArcScale != null && normalArcRatios.isNotEmpty()) {
            cvArc * 0.65f + aiArcScale.coerceIn(0.75f, 1.38f) * 0.35f
        } else {
            aiArcScale?.coerceIn(0.75f, 1.38f) ?: cvArc
        }
        val newArc = if (normalArcRatios.isNotEmpty() || aiArcScale != null) {
            (currentProfile.learnedArcScale * 0.40f + targetArc * 0.60f).coerceIn(0.70f, 1.42f)
        } else {
            currentProfile.learnedArcScale
        }

        val cvHardArc = if (hardAngleArcRatios.isNotEmpty()) {
            hardAngleArcRatios.average().toFloat().coerceIn(0.80f, 1.44f)
        } else {
            currentProfile.hardAngleArcScale
        }
        val targetHardArc = if (aiHardAngleArcScale != null && hardAngleArcRatios.isNotEmpty()) {
            cvHardArc * 0.60f + aiHardAngleArcScale.coerceIn(0.80f, 1.44f) * 0.40f
        } else {
            aiHardAngleArcScale?.coerceIn(0.80f, 1.44f) ?: cvHardArc
        }
        val newHardArc = if (hardAngleArcRatios.isNotEmpty() || aiHardAngleArcScale != null) {
            (currentProfile.hardAngleArcScale * 0.35f + targetHardArc * 0.65f).coerceIn(0.75f, 1.45f)
        } else {
            currentProfile.hardAngleArcScale
        }

        fun mergePower(current: Float, cvSamples: List<Float>, aiAdjust: Float?): Float {
            val cvFactor = if (cvSamples.isNotEmpty()) cvSamples.average().toFloat().coerceIn(0.84f, 1.18f) else 1.0f
            val aiFactor = aiAdjust?.coerceIn(0.85f, 1.18f) ?: 1.0f
            val combinedFactor = when {
                cvSamples.isNotEmpty() && aiAdjust != null -> cvFactor * 0.60f + aiFactor * 0.40f
                cvSamples.isNotEmpty() -> cvFactor
                aiAdjust != null -> aiFactor
                else -> 1.0f
            }
            return (current * combinedFactor).coerceIn(0.72f, 1.38f)
        }

        val newNear = mergePower(currentProfile.nearPowerScale, nearPowerFactors, aiNearPowerAdjust)
        val newMid = mergePower(currentProfile.midPowerScale, midPowerFactors, aiMidPowerAdjust)
        val newFar = mergePower(currentProfile.farPowerScale, farPowerFactors, aiFarPowerAdjust)

        val totalBanks = currentProfile.bankShotsObserved + bankShotsCount.coerceAtLeast(0)
        val enableBank = (aiPreferBankOnBlocked == true) || bankShotsCount >= 1 || totalBanks >= 2

        currentProfile = currentProfile.copy(
            nearPowerScale = newNear,
            midPowerScale = newMid,
            farPowerScale = newFar,
            learnedArcScale = newArc,
            hardAngleArcScale = newHardArc,
            preferBankOnBlockedHoop = currentProfile.preferBankOnBlockedHoop || enableBank,
            bankShotsObserved = totalBanks,
            videoShotsLearned = currentProfile.videoShotsLearned + totalScoredShots.coerceAtLeast(0),
            humanShotsLearned = currentProfile.humanShotsLearned + totalScoredShots.coerceAtLeast(0),
            lastVideoSummaryAr = summaryAr
        )
        return currentProfile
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
                if (goingRight) sample.x > shot.hoop.x + 0.045f
                else sample.x < shot.hoop.x - 0.045f
            }

            if (overshotSide || maxProgress > 1.14f) {
                outcome = ShotOutcome.MISSED_LONG
                powerFactor = 0.93f
            } else if (maxProgress < 0.88f) {
                outcome = ShotOutcome.MISSED_SHORT
                powerFactor = 1.07f
            } else {
                // Reached rim zone (0.88..1.14) and bounced out
                outcome = ShotOutcome.MISSED_RIM_BOUNCE
                val minYReached = flightSamples.minOf { it.y }
                if (minYReached > shot.expectedApexY + 0.035f) {
                    arcFactor = 1.05f
                    powerFactor = 1.02f
                } else {
                    powerFactor = 0.97f
                }
            }
        } else if (flightSamples.isNotEmpty()) {
            val minYReached = flightSamples.minOf { it.y }
            if (minYReached > shot.hoop.y + 0.025f) {
                outcome = ShotOutcome.MISSED_SHORT
                powerFactor = 1.07f
            } else if (preferFallFallback) {
                outcome = ShotOutcome.MISSED_FALL_LOST
                powerFactor = 1.05f
            }
        } else if (preferFallFallback) {
            outcome = ShotOutcome.MISSED_FALL_LOST
            powerFactor = 1.05f
        }

        if (currentProfile.learningLocked) {
            lastAdjustmentBandPower = currentProfile.powerForDistance(shot.isoDist)
            flightSamples.clear()
            val lockedNote = when (outcome) {
                ShotOutcome.MISSED_SHORT -> "قصيرة — التعلّم مثبّت 🔒 (لم تتغير القوة)"
                ShotOutcome.MISSED_LONG -> "طويلة — التعلّم مثبّت 🔒 (لم تتغير القوة)"
                ShotOutcome.MISSED_RIM_BOUNCE -> "ارتدت من الحلقة — التعلّم مثبّت 🔒"
                ShotOutcome.MISSED_FALL_LOST -> "سقوط الكرة — التعلّم مثبّت 🔒"
                else -> "التعلّم مثبّت 🔒"
            }
            return CalibrationUpdate(
                outcome = outcome,
                newPowerMultiplier = lastAdjustmentBandPower,
                newArcScale = currentProfile.learnedArcScale,
                streak = 0,
                updatedProfile = currentProfile,
                noteAr = lockedNote
            )
        }

        val updatedBandPower = updateBandPower(shot.isoDist, powerFactor)
        val updatedArc = (currentProfile.learnedArcScale * arcFactor).coerceIn(0.70f, 1.42f)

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
        return (prev * factor).coerceIn(0.72f, 1.38f)
    }

    private fun withBandPower(isoDist: Float, newValue: Float): LearnedCalibrationProfile = when {
        isoDist < 0.36f -> currentProfile.copy(nearPowerScale = newValue)
        isoDist <= 0.54f -> currentProfile.copy(midPowerScale = newValue)
        else -> currentProfile.copy(farPowerScale = newValue)
    }
}
