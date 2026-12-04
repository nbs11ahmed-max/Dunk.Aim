package com.example.physics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Computes a physically accurate 2D parabolic aiming arc from the basketball center
 * into the target hoop rim opening, along with the opposite pull-back target point
 * and calibrated normalized finger-swipe vector for auto-throwing.
 */
object TrajectorySolver {

    fun solve(
        ball: NormalizedPoint,
        hoop: NormalizedPoint,
        hoopAngleDeg: Float,
        settings: OverlaySettings,
        recommendedArcHeight: Float = 0.85f,
        aspectRatio: Float = 9f / 16f,
        sampleCount: Int = 36,
        sessionPowerMultiplier: Float = 1.0f,
        learnedProfile: LearnedCalibrationProfile = LearnedCalibrationProfile()
    ): TrajectorySolution {
        val safeAspect = aspectRatio.coerceIn(0.35f, 2.5f)
        val clampedBallX = ball.x.coerceIn(0.03f, 0.97f)
        val clampedBallY = ball.y.coerceIn(0.05f, 0.95f)

        // Offset slightly above the tilted hoop rim along its outward normal so the ball drops cleanly inside
        val tiltRad = (hoopAngleDeg.coerceIn(-40f, 40f) * PI / 180.0).toFloat()
        val normalOffset = 0.019f
        val baseEntryX = (hoop.x + sin(tiltRad) * normalOffset).coerceIn(0.05f, 0.95f)
        val baseEntryY = (hoop.y - cos(tiltRad) * normalOffset).coerceIn(0.05f, 0.94f)

        // Work in aspect-corrected isotropic space (X scaled by aspectRatio, Y in [0..1])
        val bx = clampedBallX * safeAspect
        val by = clampedBallY
        val baseDx = baseEntryX * safeAspect - bx
        val baseDy = baseEntryY - by
        val dist = sqrt(baseDx * baseDx + baseDy * baseDy).coerceAtLeast(0.05f)

        // If the hoop mouth tilts away from the ball, give extra vertical clearance so we drop over the near rim
        val tiltsAwayFromBall = (baseDx > 0.02f && sin(tiltRad) > 0.06f) ||
            (baseDx < -0.02f && sin(tiltRad) < -0.06f)
        val tiltBoost = if (tiltsAwayFromBall) 1.16f else 1.0f

        val isBlockedByBackboard = recommendedArcHeight >= 1.18f && abs(baseEntryX - clampedBallX) >= 0.16f

        // Evaluate custom tactical rules taught by the player via Coaching Chat
        var rulePowerFactor = 1.0f
        var ruleArcFactor = 1.0f
        var ruleAimXOffset = 0f
        var ruleBankOverride: Boolean? = null

        for (rule in learnedProfile.customRules) {
            val matches = when (rule.condition) {
                RuleCondition.ALL -> true
                RuleCondition.NEAR -> dist < 0.36f
                RuleCondition.MID -> dist in 0.36f..0.54f
                RuleCondition.FAR -> dist > 0.54f
                RuleCondition.HIGH_HOOP -> baseEntryY < by - 0.20f
                RuleCondition.LOW_HOOP -> baseEntryY > by + 0.06f
                RuleCondition.TILTED_ANY -> abs(hoopAngleDeg) >= 10f
                RuleCondition.TILTED_AWAY -> tiltsAwayFromBall
                RuleCondition.BLOCKED_BACKBOARD -> isBlockedByBackboard
            }
            if (matches) {
                rulePowerFactor *= rule.powerMultiplier.coerceIn(0.75f, 1.32f)
                ruleArcFactor *= rule.arcMultiplier.coerceIn(0.75f, 1.40f)
                ruleAimXOffset += rule.aimXOffset.coerceIn(-0.05f, 0.05f)
                if (rule.forceWallBank != null) {
                    ruleBankOverride = rule.forceWallBank
                }
            }
        }
        rulePowerFactor = rulePowerFactor.coerceIn(0.72f, 1.38f)
        ruleArcFactor = ruleArcFactor.coerceIn(0.72f, 1.45f)
        val entryX = (baseEntryX + ruleAimXOffset.coerceIn(-0.06f, 0.06f)).coerceIn(0.04f, 0.96f)
        val entryY = baseEntryY
        val hx = entryX * safeAspect
        val hy = entryY
        val dx = hx - bx

        // Steep clean-swish arc clearance: combines geometric context, user setting, learned style, and chat rules
        val effectiveArcScale = learnedProfile.arcForShot(hoopAngleDeg, recommendedArcHeight)
        val rawArcLift = (0.122f + dist * 0.34f) *
            recommendedArcHeight.coerceIn(0.45f, 1.45f) *
            settings.gravityScale.coerceIn(0.55f, 1.85f) *
            effectiveArcScale *
            ruleArcFactor *
            tiltBoost

        // Keep apex safely inside visible playfield (below top HUD bar at ~0.08f)
        val minAllowedApexY = 0.085f
        val desiredApexY = min(by, hy) - rawArcLift
        val apexY = desiredApexY.coerceAtLeast(minAllowedApexY)
        val rise = (by - apexY).coerceAtLeast(0.03f)
        val drop = (hy - apexY).coerceAtLeast(0.03f)

        // Normalized gravity constant g = 2.0 in isotropic units
        val g = 2.0f * settings.gravityScale.coerceIn(0.55f, 1.85f)
        val tUp = sqrt(2f * rise / g)
        val tDown = sqrt(2f * drop / g)
        val totalTime = (tUp + tDown).coerceAtLeast(0.08f)

        // Wall-bank decision: explicit matching chat rule overrides default learned setting
        val useWallBank = when {
            ruleBankOverride == true && abs(entryX - clampedBallX) >= 0.14f -> true
            ruleBankOverride == false -> false
            else -> learnedProfile.preferBankOnBlockedHoop && isBlockedByBackboard
        }

        val vy0 = -sqrt(2f * g * rise)
        val vx0: Float
        val bankWallIsoX: Float
        val bankRightWall: Boolean

        if (useWallBank) {
            // If hoop is right of ball (backboard blocks left side), bounce off right wall (0.965f) and vice-versa
            bankRightWall = entryX > clampedBallX
            val wallNormX = if (bankRightWall) 0.965f else 0.035f
            bankWallIsoX = wallNormX * safeAspect
            val wallRestitution = 0.90f
            val virtualHx = if (bankRightWall) {
                bankWallIsoX + (bankWallIsoX - hx) / wallRestitution
            } else {
                bankWallIsoX - (hx - bankWallIsoX) / wallRestitution
            }
            vx0 = (virtualHx - bx) / totalTime
        } else {
            bankRightWall = false
            bankWallIsoX = 0f
            vx0 = dx / totalTime
        }

        val points = ArrayList<NormalizedPoint>(sampleCount + 1)
        var peakPoint = NormalizedPoint(clampedBallX, clampedBallY)
        var minNormY = Float.MAX_VALUE

        for (i in 0..sampleCount) {
            val t = totalTime * (i.toFloat() / sampleCount.toFloat())
            var px = bx + vx0 * t
            if (useWallBank) {
                if (bankRightWall && px > bankWallIsoX) {
                    px = bankWallIsoX - (px - bankWallIsoX) * 0.90f
                } else if (!bankRightWall && px < bankWallIsoX) {
                    px = bankWallIsoX + (bankWallIsoX - px) * 0.90f
                }
            }
            val py = by + vy0 * t + 0.5f * g * t * t
            val normPt = NormalizedPoint(
                x = (px / safeAspect).coerceIn(0.01f, 0.99f),
                y = py.coerceIn(0.01f, 0.99f)
            )
            points.add(normPt)
            if (normPt.y < minNormY) {
                minNormY = normPt.y
                peakPoint = normPt
            }
        }

        // Launch angle relative to horizontal
        val launchAngleDeg = (-atan2(vy0.toDouble(), vx0.toDouble()) * 180.0 / PI).toFloat()

        // Entry velocity at t = totalTime
        val vyEnd = vy0 + g * totalTime
        val entryAngleDeg = (atan2(vyEnd.toDouble(), abs(vx0).toDouble()) * 180.0 / PI).toFloat()

        // Pull-back guide point directly opposite the initial launch direction (vx0, vy0)
        val vMag = sqrt(vx0 * vx0 + vy0 * vy0).coerceAtLeast(0.001f)
        val pullLength = (0.105f + dist * 0.21f).coerceIn(0.08f, 0.23f) *
            settings.pullBackMultiplier.coerceIn(0.55f, 1.65f)
        val pullIsoX = bx - (vx0 / vMag) * pullLength
        val pullIsoY = by - (vy0 / vMag) * pullLength

        val pullBackPoint = NormalizedPoint(
            x = (pullIsoX / safeAspect).coerceIn(0.03f, 0.97f),
            y = pullIsoY.coerceIn(0.05f, 0.96f)
        )

        // Calibrated finger-swipe vector in screen-normalized coordinates (opposite to launch velocity):
        // Combines distance-band learned power and matching chat tactical rule power adjustment.
        val bandScale = if (sessionPowerMultiplier != 1.0f) {
            sessionPowerMultiplier
        } else {
            learnedProfile.powerForDistance(dist)
        }
        val combinedPowerScale = (settings.throwPowerScale * bandScale * rulePowerFactor).coerceIn(0.55f, 1.85f)
        val swipeDistanceIso = (0.012f + vMag * 0.123f * combinedPowerScale)
            .coerceIn(0.072f, 0.255f)
        val swipeDragNormX = -((vx0 / vMag) * swipeDistanceIso) / safeAspect
        val swipeDragNormY = -((vy0 / vMag) * swipeDistanceIso)

        return TrajectorySolution(
            points = points,
            pullBackPoint = pullBackPoint,
            entryPoint = NormalizedPoint(entryX, entryY),
            apexPoint = peakPoint,
            launchAngleDeg = launchAngleDeg,
            entryAngleDeg = entryAngleDeg,
            swipeDragNormX = swipeDragNormX,
            swipeDragNormY = swipeDragNormY
        )
    }
}
