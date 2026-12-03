package com.example.physics

import kotlin.math.abs
import kotlin.math.hypot

enum class ShotOutcome {
    NONE,
    SCORED,
    MISSED_SHORT,
    MISSED_LONG,
    MISSED_UNKNOWN
}

data class CalibrationUpdate(
    val outcome: ShotOutcome,
    val newPowerMultiplier: Float,
    val streak: Int
)

/**
 * Closed-loop shot-outcome calibrator that tracks whether each auto-throw scored or missed
 * (fell short vs overshot) on the current device and automatically tunes session power
 * so throws stay dialed-in across varying screen densities and Dunk Shot updates.
 */
class ShotFeedbackCalibrator {

    private data class ActiveShot(
        val ball: NormalizedPoint,
        val hoop: NormalizedPoint,
        val dispatchedAtMs: Long
    )

    private var activeShot: ActiveShot? = null
    private val flightSamples = mutableListOf<NormalizedPoint>()

    var sessionPowerMultiplier: Float = 1.0f
        private set

    var consecutiveScores: Int = 0
        private set

    fun onShotDispatched(ball: NormalizedPoint, hoop: NormalizedPoint, nowMs: Long = System.currentTimeMillis()) {
        activeShot = ActiveShot(ball = ball, hoop = hoop, dispatchedAtMs = nowMs)
        flightSamples.clear()
    }

    fun recordFlightSample(point: NormalizedPoint) {
        if (activeShot == null) return
        if (flightSamples.size < 12) {
            flightSamples.add(point)
        }
    }

    fun resetSession() {
        activeShot = null
        flightSamples.clear()
        sessionPowerMultiplier = 1.0f
        consecutiveScores = 0
    }

    fun onNextBallSettled(newBall: NormalizedPoint): CalibrationUpdate {
        val shot = activeShot ?: return CalibrationUpdate(
            outcome = ShotOutcome.NONE,
            newPowerMultiplier = sessionPowerMultiplier,
            streak = consecutiveScores
        )
        activeShot = null

        val distFromOldBall = hypot(
            (newBall.x - shot.ball.x).toDouble(),
            (newBall.y - shot.ball.y).toDouble()
        ).toFloat()

        // In Dunk Shot, the source hoop only shifts when the ball scores and the camera pans.
        // If the settled ball is right back in the original source hoop, the shot missed.
        if (distFromOldBall >= 0.068f) {
            consecutiveScores++
            flightSamples.clear()
            return CalibrationUpdate(
                outcome = ShotOutcome.SCORED,
                newPowerMultiplier = sessionPowerMultiplier,
                streak = consecutiveScores
            )
        }

        consecutiveScores = 0
        val dxTarget = shot.hoop.x - shot.ball.x
        var outcome = ShotOutcome.MISSED_UNKNOWN

        if (flightSamples.isNotEmpty() && abs(dxTarget) >= 0.06f) {
            val goingRight = dxTarget > 0f
            // Measure maximum horizontal progress toward (and potentially past) target hoop center
            val maxProgress = flightSamples.maxOf { sample ->
                (sample.x - shot.ball.x) / dxTarget
            }
            val overshotSide = flightSamples.any { sample ->
                if (goingRight) sample.x > shot.hoop.x + 0.035f
                else sample.x < shot.hoop.x - 0.035f
            }

            if (overshotSide || maxProgress > 1.12f) {
                outcome = ShotOutcome.MISSED_LONG
                sessionPowerMultiplier = (sessionPowerMultiplier * 0.92f).coerceIn(0.72f, 1.38f)
            } else if (maxProgress < 0.88f) {
                outcome = ShotOutcome.MISSED_SHORT
                sessionPowerMultiplier = (sessionPowerMultiplier * 1.09f).coerceIn(0.72f, 1.38f)
            }
        } else if (flightSamples.isNotEmpty()) {
            // Nearly vertical shot (small dx): inspect highest point reached vs hoop.y
            val minYReached = flightSamples.minOf { it.y }
            if (minYReached > shot.hoop.y + 0.02f) {
                outcome = ShotOutcome.MISSED_SHORT
                sessionPowerMultiplier = (sessionPowerMultiplier * 1.09f).coerceIn(0.72f, 1.38f)
            }
        }

        flightSamples.clear()
        return CalibrationUpdate(
            outcome = outcome,
            newPowerMultiplier = sessionPowerMultiplier,
            streak = consecutiveScores
        )
    }
}
