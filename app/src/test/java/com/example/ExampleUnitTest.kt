package com.example

import com.example.ai.DunkShotShapeDetector
import com.example.physics.FreestyleTrickMode
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.RuleCondition
import com.example.physics.ShotFeedbackCalibrator
import com.example.physics.ShotOutcome
import com.example.physics.TacticalRule
import com.example.physics.TrajectorySolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun trajectorySolver_hitsTargetHoopAndPeaksAboveBoth() {
        val ball = NormalizedPoint(0.25f, 0.72f)
        val hoop = NormalizedPoint(0.75f, 0.38f)
        val solution = TrajectorySolver.solve(
            ball = ball,
            hoop = hoop,
            hoopAngleDeg = 0f,
            settings = OverlaySettings(),
            sampleCount = 32
        )

        assertEquals(33, solution.points.size)
        val start = solution.points.first()
        val end = solution.points.last()
        assertEquals(ball.x, start.x, 0.01f)
        assertEquals(ball.y, start.y, 0.01f)
        assertEquals(hoop.x, end.x, 0.02f)
        assertTrue(solution.apexPoint.y < hoop.y)
        assertTrue(solution.pullBackPoint.x < ball.x)
        assertTrue(solution.pullBackPoint.y > ball.y)
        // To shoot up-right, finger swipe pulls down-left
        assertTrue(solution.swipeDragNormX < 0f)
        assertTrue(solution.swipeDragNormY > 0f)

        val stronger = TrajectorySolver.solve(
            ball = ball,
            hoop = hoop,
            hoopAngleDeg = 0f,
            settings = OverlaySettings(throwPowerScale = 1.4f),
            sampleCount = 32
        )
        assertTrue(stronger.swipeDragNormX < solution.swipeDragNormX)
        assertTrue(stronger.swipeDragNormY > solution.swipeDragNormY)
    }

    @Test
    fun shotFeedbackCalibrator_tracksScoresAndAdjustsShortOrLongMisses() {
        val calibrator = ShotFeedbackCalibrator()
        val startBall = NormalizedPoint(0.26f, 0.68f)
        val targetHoop = NormalizedPoint(0.76f, 0.44f)

        // 1. Score shifts the settled ball position significantly
        calibrator.onShotDispatched(startBall, targetHoop, nowMs = 1000L)
        val scoredUpdate = calibrator.onNextBallSettled(NormalizedPoint(0.24f, 0.56f), nowMs = 2100L)
        assertEquals(ShotOutcome.SCORED, scoredUpdate.outcome)
        assertEquals(1, scoredUpdate.streak)
        assertEquals(1, calibrator.currentProfile.totalAutoScores)
        assertEquals(1.0f, calibrator.sessionPowerMultiplier, 0.001f)

        // 2. Short miss: flight samples fall short of targetHoop.x, ball stays near startBall
        calibrator.onShotDispatched(startBall, targetHoop, nowMs = 2000L)
        calibrator.recordFlightSample(NormalizedPoint(0.62f, 0.48f))
        val shortUpdate = calibrator.onNextBallSettled(NormalizedPoint(0.263f, 0.682f), nowMs = 3100L)
        assertEquals(ShotOutcome.MISSED_SHORT, shortUpdate.outcome)
        assertEquals(0, shortUpdate.streak)
        assertTrue(calibrator.sessionPowerMultiplier > 1.05f)

        // 3. Long miss: flight samples overshoot beyond targetHoop.x
        val beforeLong = calibrator.sessionPowerMultiplier
        calibrator.onShotDispatched(startBall, targetHoop, nowMs = 3000L)
        calibrator.recordFlightSample(NormalizedPoint(0.86f, 0.42f))
        val longUpdate = calibrator.onNextBallSettled(NormalizedPoint(0.258f, 0.679f), nowMs = 4100L)
        assertEquals(ShotOutcome.MISSED_LONG, longUpdate.outcome)
        assertTrue(calibrator.sessionPowerMultiplier < beforeLong)
    }

    @Test
    fun shotFeedbackCalibrator_detectsRapidFallAndDisappearanceMissAndPreservesMemory() {
        val calibrator = ShotFeedbackCalibrator()
        val nearBall = NormalizedPoint(0.30f, 0.64f)
        val nearHoop = NormalizedPoint(0.62f, 0.50f) // near band (< 0.36 isoDist)

        calibrator.onShotDispatched(nearBall, nearHoop, nowMs = 1000L, aspectRatio = 9f / 16f)
        // Ball settling inside targetHoop must NEVER trigger rapid downward fall even with downward dy
        calibrator.recordFlightSample(NormalizedPoint(0.60f, 0.48f))
        calibrator.recordFlightSample(NormalizedPoint(0.61f, 0.53f))
        assertEquals(false, calibrator.isRapidDownwardFall())

        // Reset samples and simulate ball falling short outside target hoop toward bottom
        calibrator.onShotDispatched(nearBall, nearHoop, nowMs = 1200L, aspectRatio = 9f / 16f)
        calibrator.recordFlightSample(NormalizedPoint(0.46f, 0.44f))
        calibrator.recordFlightSample(NormalizedPoint(0.52f, 0.62f))
        calibrator.recordFlightSample(NormalizedPoint(0.54f, 0.83f))

        assertTrue(calibrator.isRapidDownwardFall())
        val fallUpdate = calibrator.onBallLostFalling()
        assertEquals(ShotOutcome.MISSED_SHORT, fallUpdate.outcome)
        assertTrue(fallUpdate.updatedProfile.nearPowerScale > 1.05f)
        assertEquals(1.0f, fallUpdate.updatedProfile.farPowerScale, 0.001f)
        assertEquals(1, fallUpdate.updatedProfile.totalAutoCorrections)

        // Resetting session streak must preserve learned long-term profile
        calibrator.resetSession()
        assertTrue(calibrator.currentProfile.nearPowerScale > 1.05f)
        assertEquals(0, calibrator.consecutiveScores)
    }

    @Test
    fun shotFeedbackCalibrator_learnsHumanWinningArcWithoutCorruptingOnWallTrick() {
        val calibrator = ShotFeedbackCalibrator()
        val startBall = NormalizedPoint(0.25f, 0.72f)
        val targetHoop = NormalizedPoint(0.75f, 0.42f)
        val settings = OverlaySettings()

        // Baseline apex for this shot
        val baselineApexY = TrajectorySolver.solve(
            ball = startBall,
            hoop = targetHoop,
            hoopAngleDeg = 0f,
            settings = settings,
            aspectRatio = 9f / 16f
        ).apexPoint.y

        // Player scores with a significantly higher/steeper arc (lower normalized Y)
        val higherArcSamples = listOf(
            NormalizedPoint(0.35f, 0.48f),
            NormalizedPoint(0.50f, (baselineApexY - 0.08f).coerceAtLeast(0.09f)),
            NormalizedPoint(0.65f, 0.34f),
            NormalizedPoint(0.73f, 0.40f)
        )
        val learnUpdate = calibrator.learnFromHumanShot(
            startBall = startBall,
            targetHoop = targetHoop,
            hoopAngleDeg = 0f,
            recommendedArcHeight = 0.88f,
            humanSamples = higherArcSamples,
            settings = settings,
            aspectRatio = 9f / 16f
        )
        assertTrue(learnUpdate.learned)
        assertEquals(1, learnUpdate.updatedProfile.humanShotsLearned)
        assertTrue(learnUpdate.updatedProfile.learnedArcScale > 1.02f)

        // Side-wall trick shot tracks wall-bank mastery without corrupting open-shot learnedArcScale
        val beforeTrickArc = calibrator.currentProfile.learnedArcScale
        val wallTrick = listOf(
            NormalizedPoint(0.12f, 0.50f),
            NormalizedPoint(0.02f, 0.36f),
            NormalizedPoint(0.45f, 0.32f),
            NormalizedPoint(0.72f, 0.41f)
        )
        val trickUpdate = calibrator.learnFromHumanShot(
            startBall = startBall,
            targetHoop = targetHoop,
            hoopAngleDeg = 0f,
            recommendedArcHeight = 1.22f,
            humanSamples = wallTrick,
            settings = settings,
            aspectRatio = 9f / 16f
        )
        assertTrue(trickUpdate.learned)
        assertEquals(beforeTrickArc, calibrator.currentProfile.learnedArcScale, 0.0001f)
        assertEquals(1, calibrator.currentProfile.bankShotsObserved)
        assertTrue(calibrator.currentProfile.preferBankOnBlockedHoop)

        // Clean 2-sample human shot learns arc cleanly while keeping midPowerScale untouched
        val quickTwoSamples = listOf(
            NormalizedPoint(0.45f, (baselineApexY - 0.05f).coerceAtLeast(0.09f)),
            NormalizedPoint(0.68f, 0.41f)
        )
        val quickUpdate = calibrator.learnFromHumanShot(
            startBall = startBall,
            targetHoop = targetHoop,
            hoopAngleDeg = 0f,
            recommendedArcHeight = 0.88f,
            humanSamples = quickTwoSamples,
            settings = settings,
            aspectRatio = 9f / 16f
        )
        assertTrue(quickUpdate.learned)
        assertEquals(3, quickUpdate.updatedProfile.humanShotsLearned)
        assertEquals(1.0f, quickUpdate.updatedProfile.midPowerScale, 0.001f)
    }

    @Test
    fun trajectorySolver_and_videoLearningBatch_adaptHardAnglesAndWallBanks() {
        val calibrator = ShotFeedbackCalibrator()
        val updated = calibrator.applyVideoLearningBatch(
            normalArcRatios = listOf(1.04f, 1.06f),
            hardAngleArcRatios = listOf(1.22f, 1.26f),
            nearPowerFactors = listOf(1.05f),
            midPowerFactors = listOf(0.96f),
            farPowerFactors = listOf(1.04f),
            bankShotsCount = 2,
            totalScoredShots = 6,
            aiArcScale = 1.05f,
            aiHardAngleArcScale = 1.24f,
            aiNearPowerAdjust = 1.04f,
            aiMidPowerAdjust = 0.97f,
            aiFarPowerAdjust = 1.05f,
            aiPreferBankOnBlocked = true,
            summaryAr = "أسلوب قوس مرتفع للزوايا الصعبة مع ارتداد جدار متقن"
        )
        assertTrue(updated.hardAngleArcScale > 1.10f)
        assertTrue(updated.preferBankOnBlockedHoop)
        assertEquals(2, updated.bankShotsObserved)
        assertEquals(6, updated.videoShotsLearned)

        // Blocked hoop with preferBankOnBlockedHoop enabled should bank off the right wall cleanly into the hoop
        val ball = NormalizedPoint(0.28f, 0.66f)
        val blockedHoop = NormalizedPoint(0.72f, 0.44f)
        val bankSolution = TrajectorySolver.solve(
            ball = ball,
            hoop = blockedHoop,
            hoopAngleDeg = -10f,
            settings = OverlaySettings(),
            recommendedArcHeight = 1.22f,
            aspectRatio = 9f / 16f,
            sampleCount = 36,
            learnedProfile = updated
        )
        // Trajectory reaches the right wall (> 0.90f) before folding back into blockedHoop.x (~0.72f)
        assertTrue(bankSolution.points.maxOf { it.x } >= 0.90f)
        assertEquals(blockedHoop.x, bankSolution.points.last().x, 0.04f)
    }

    @Test
    fun shapeDetector_locatesBallWithNetStripesAndRedOrangeHoop() {
        val gw = 260
        val gh = 520
        val bg = (0xFF shl 24) or (236 shl 16) or (236 shl 8) or 236
        val pixels = IntArray(gw * gh) { bg }

        fun paintDisc(cx: Float, cy: Float, rx: Float, ry: Float, argb: Int) {
            for (y in 0 until gh) {
                for (x in 0 until gw) {
                    val dx = (x - cx) / rx
                    val dy = (y - cy) / ry
                    if (dx * dx + dy * dy <= 1f) {
                        pixels[y * gw + x] = argb
                    }
                }
            }
        }

        // Source gray rim + orange basketball at (0.28, 0.65)
        val gray = (0xFF shl 24) or (155 shl 16) or (155 shl 8) or 155
        val ballOrange = (0xFF shl 24) or (245 shl 16) or (130 shl 8) or 22
        val whiteNet = (0xFF shl 24) or (248 shl 16) or (248 shl 8) or 248
        paintDisc(gw * 0.28f, gh * 0.65f, 22f, 8f, gray)
        paintDisc(gw * 0.28f, gh * 0.65f, 13f, 13f, ballOrange)
        // Overlay crisp white net stripes across the lower half of the basketball
        for (y in (gh * 0.64f).toInt()..(gh * 0.68f).toInt()) {
            val row = y * gw
            for (dx in -12..12 step 4) {
                val x = (gw * 0.28f).toInt() + dx
                if (x in 0 until gw) {
                    pixels[row + x] = whiteNet
                }
            }
        }

        // Target red-orange oval rim at (0.74, 0.45)
        val redRim = (0xFF shl 24) or (235 shl 16) or (78 shl 8) or 46
        paintDisc(gw * 0.74f, gh * 0.45f, 24f, 7f, redRim)

        val result = DunkShotShapeDetector.detectFromGrid(pixels, gw, gh)
        assertNotNull(result)
        assertTrue(result!!.gameDetected)
        assertEquals(0.28f, result.ballX, 0.04f)
        assertEquals(0.65f, result.ballY, 0.04f)
        assertEquals(0.74f, result.hoopX, 0.04f)
        assertEquals(0.45f, result.hoopY, 0.04f)
    }

    @Test
    fun shapeDetector_grayRimFallbackHandlesCustomBallSkinOffline() {
        val gw = 260
        val gh = 520
        val bg = (0xFF shl 24) or (236 shl 16) or (236 shl 8) or 236
        val pixels = IntArray(gw * gh) { bg }

        fun paintDisc(cx: Float, cy: Float, rx: Float, ry: Float, argb: Int) {
            for (y in 0 until gh) {
                for (x in 0 until gw) {
                    val dx = (x - cx) / rx
                    val dy = (y - cy) / ry
                    if (dx * dx + dy * dy <= 1f) {
                        pixels[y * gw + x] = argb
                    }
                }
            }
        }

        // Source gray rim with a blue custom ball skin tucked inside at (0.26, 0.68)
        val grayRim = (0xFF shl 24) or (155 shl 16) or (155 shl 8) or 155
        val blueBall = (0xFF shl 24) or (40 shl 16) or (140 shl 8) or 235
        paintDisc(gw * 0.26f, gh * 0.66f, 12f, 12f, blueBall)
        paintDisc(gw * 0.26f, gh * 0.68f, 24f, 6f, grayRim)

        // Target red-orange oval rim at (0.72, 0.42)
        val redRim = (0xFF shl 24) or (235 shl 16) or (78 shl 8) or 46
        paintDisc(gw * 0.72f, gh * 0.42f, 24f, 7f, redRim)

        val result = DunkShotShapeDetector.detectFromGrid(pixels, gw, gh)
        assertNotNull(result)
        assertTrue(result!!.gameDetected)
        assertEquals(0.26f, result.ballX, 0.05f)
        assertEquals(0.68f, result.ballY, 0.05f)
        assertEquals(0.72f, result.hoopX, 0.04f)
        assertEquals(0.42f, result.hoopY, 0.04f)
    }

    @Test
    fun shapeDetector_ignoresFloatingMenuBoundsAndTargetsEmptyHoop() {
        val gw = 260
        val gh = 520
        val bg = (0xFF shl 24) or (236 shl 16) or (236 shl 8) or 236
        val pixels = IntArray(gw * gh) { bg }

        fun paintDisc(cx: Float, cy: Float, rx: Float, ry: Float, argb: Int) {
            for (y in 0 until gh) {
                for (x in 0 until gw) {
                    val dx = (x - cx) / rx
                    val dy = (y - cy) / ry
                    if (dx * dx + dy * dy <= 1f) {
                        pixels[y * gw + x] = argb
                    }
                }
            }
        }

        // Paint a large bright orange pill inside the floating menu area (left side)
        val ballOrange = (0xFF shl 24) or (245 shl 16) or (130 shl 8) or 22
        paintDisc(gw * 0.10f, gh * 0.35f, 18f, 16f, ballOrange)

        // Score-0 scene: BOTH rims are red-orange; left rim holds the real deep-in-net ball, right rim is EMPTY!
        val redRim = (0xFF shl 24) or (235 shl 16) or (78 shl 8) or 46
        val whiteNet = (0xFF shl 24) or (248 shl 16) or (248 shl 8) or 248

        // Occupied source hoop at (0.30, 0.66) with deep net-covered orange ball
        paintDisc(gw * 0.30f, gh * 0.67f, 12f, 12f, ballOrange)
        for (y in (gh * 0.65f).toInt()..(gh * 0.70f).toInt()) {
            val row = y * gw
            for (dx in -10..10 step 3) {
                val x = (gw * 0.30f).toInt() + dx
                if (x in 0 until gw) pixels[row + x] = whiteNet
            }
        }
        paintDisc(gw * 0.30f, gh * 0.66f, 24f, 6f, redRim)

        // Completely EMPTY target hoop at (0.74, 0.44)
        paintDisc(gw * 0.74f, gh * 0.44f, 24f, 6f, redRim)

        val result = DunkShotShapeDetector.detectFromGrid(
            pixels = pixels,
            gw = gw,
            gh = gh,
            ignoreLeft = 0.02f,
            ignoreTop = 0.28f,
            ignoreRight = 0.19f,
            ignoreBottom = 0.44f
        )
        assertNotNull(result)
        assertTrue(result!!.gameDetected)
        assertEquals(0.30f, result.ballX, 0.05f)
        assertEquals(0.67f, result.ballY, 0.05f)
        assertEquals(0.74f, result.hoopX, 0.04f)
        assertEquals(0.44f, result.hoopY, 0.04f)
    }

    @Test
    fun shapeDetector_darkThemeAndNearBackboardCenteringAndArcBoost() {
        val gw = 260
        val gh = 520
        // Dark navy high-score theme background
        val darkBg = (0xFF shl 24) or (30 shl 16) or (46 shl 8) or 70
        val pixels = IntArray(gw * gh) { darkBg }

        fun paintDisc(cx: Float, cy: Float, rx: Float, ry: Float, argb: Int) {
            for (y in 0 until gh) {
                for (x in 0 until gw) {
                    val dx = (x - cx) / rx
                    val dy = (y - cy) / ry
                    if (dx * dx + dy * dy <= 1f) {
                        pixels[y * gw + x] = argb
                    }
                }
            }
        }

        // Source gray rim + orange basketball at (0.28, 0.66)
        val grayRim = (0xFF shl 24) or (155 shl 16) or (155 shl 8) or 155
        val ballOrange = (0xFF shl 24) or (245 shl 16) or (130 shl 8) or 22
        paintDisc(gw * 0.28f, gh * 0.66f, 22f, 7f, grayRim)
        paintDisc(gw * 0.28f, gh * 0.65f, 13f, 13f, ballOrange)

        // Target red-orange rim at (0.72, 0.45) WITH a tall vertical red backboard on its LEFT (ball) side
        val redRim = (0xFF shl 24) or (235 shl 16) or (78 shl 8) or 46
        val rimCx = (gw * 0.72f).toInt()
        val rimCy = (gh * 0.45f).toInt()
        paintDisc(rimCx.toFloat(), rimCy.toFloat(), 24f, 6f, redRim)
        // Paint vertical backboard just left of the rim oval (connected component)
        val boardXStart = rimCx - 24
        val boardXEnd = rimCx - 19
        for (y in (rimCy - 38)..(rimCy + 10)) {
            if (y in 0 until gh) {
                for (x in boardXStart..boardXEnd) {
                    if (x in 0 until gw) {
                        pixels[y * gw + x] = redRim
                    }
                }
            }
        }

        val result = DunkShotShapeDetector.detectFromGrid(pixels, gw, gh)
        assertNotNull(result)
        assertTrue(result!!.gameDetected)
        assertEquals(0.28f, result.ballX, 0.05f)
        assertEquals(0.72f, result.hoopX, 0.04f)
        assertEquals(0.45f, result.hoopY, 0.04f)
        // Must detect the near-side backboard and lift the recommended arc above 1.15f to clear it
        assertTrue(result.recommendedArcHeight >= 1.15f)
    }

    @Test
    fun learningLock_freezesAllAutoAndHumanCalibrationMutations() {
        val lockedProfile = LearnedCalibrationProfile(
            nearPowerScale = 1.07f,
            midPowerScale = 0.96f,
            farPowerScale = 1.11f,
            learnedArcScale = 1.08f,
            hardAngleArcScale = 1.22f,
            learningLocked = true,
            humanShotsLearned = 12
        )
        val calibrator = ShotFeedbackCalibrator().apply { syncFromStorage(lockedProfile) }
        val ball = NormalizedPoint(0.28f, 0.66f)
        val hoop = NormalizedPoint(0.75f, 0.42f)

        // 1. Human shot while locked must NOT change scales or increment humanShotsLearned
        val humanUpdate = calibrator.learnFromHumanShot(
            startBall = ball,
            targetHoop = hoop,
            hoopAngleDeg = 0f,
            recommendedArcHeight = 0.90f,
            humanSamples = listOf(NormalizedPoint(0.45f, 0.20f), NormalizedPoint(0.70f, 0.39f)),
            settings = OverlaySettings(),
            aspectRatio = 9f / 16f
        )
        assertFalse(humanUpdate.learned)
        assertEquals(12, calibrator.currentProfile.humanShotsLearned)
        assertEquals(1.08f, calibrator.currentProfile.learnedArcScale, 0.0001f)

        // 2. Miss while locked must NOT mutate near/mid/far power or learnedArcScale
        calibrator.onShotDispatched(ball, hoop, nowMs = 1000L, aspectRatio = 9f / 16f)
        calibrator.recordFlightSample(NormalizedPoint(0.55f, 0.50f))
        calibrator.recordFlightSample(NormalizedPoint(0.56f, 0.80f))
        val missUpdate = calibrator.onBallLostFalling()
        assertEquals(1.07f, missUpdate.updatedProfile.nearPowerScale, 0.0001f)
        assertEquals(0.96f, missUpdate.updatedProfile.midPowerScale, 0.0001f)
        assertEquals(1.11f, missUpdate.updatedProfile.farPowerScale, 0.0001f)
        assertEquals(1.08f, missUpdate.updatedProfile.learnedArcScale, 0.0001f)
    }

    @Test
    fun trajectorySolver_appliesMatchingTacticalRulesAndIgnoresNonMatching() {
        val ball = NormalizedPoint(0.26f, 0.78f)
        val highHoop = NormalizedPoint(0.76f, 0.54f) // baseEntryY (0.521) < ballY - 0.20 (0.58) -> HIGH_HOOP & leaves apex headroom
        val settings = OverlaySettings()

        val base = TrajectorySolver.solve(
            ball = ball,
            hoop = highHoop,
            hoopAngleDeg = 0f,
            settings = settings,
            aspectRatio = 9f / 16f
        )

        val ruledProfile = LearnedCalibrationProfile(
            customRules = listOf(
                TacticalRule(
                    id = "r1",
                    condition = RuleCondition.HIGH_HOOP,
                    titleAr = "قوس أعلى وقوة للسلة العالية",
                    powerMultiplier = 1.15f,
                    arcMultiplier = 1.25f,
                    aimXOffset = -0.025f
                ),
                TacticalRule(
                    id = "r2",
                    condition = RuleCondition.NEAR, // Does NOT match high/far shot
                    titleAr = "تخفيف القريب فقط",
                    powerMultiplier = 0.65f,
                    arcMultiplier = 0.70f
                )
            )
        )

        val ruled = TrajectorySolver.solve(
            ball = ball,
            hoop = highHoop,
            hoopAngleDeg = 0f,
            settings = settings,
            aspectRatio = 9f / 16f,
            learnedProfile = ruledProfile
        )

        // HIGH_HOOP rule must raise apex (smaller Y), shift entry left, and boost total swipe drag power;
        // NEAR rule must NOT reduce power.
        assertTrue(ruled.apexPoint.y < base.apexPoint.y - 0.01f)
        assertTrue(ruled.entryPoint.x < base.entryPoint.x - 0.015f)
        val baseDrag = kotlin.math.hypot(base.swipeDragNormX.toDouble(), base.swipeDragNormY.toDouble())
        val ruledDrag = kotlin.math.hypot(ruled.swipeDragNormX.toDouble(), ruled.swipeDragNormY.toDouble())
        assertTrue(ruledDrag > baseDrag + 0.01)

        // Rule with forceWallBank=true on BLOCKED_BACKBOARD triggers wall bank even if global preferBank is false
        val bankRuleProfile = LearnedCalibrationProfile(
            preferBankOnBlockedHoop = false,
            customRules = listOf(
                TacticalRule(
                    id = "r3",
                    condition = RuleCondition.BLOCKED_BACKBOARD,
                    titleAr = "ارتداد الجدار عند الانسداد",
                    forceWallBank = true
                )
            )
        )
        val forcedBank = TrajectorySolver.solve(
            ball = ball,
            hoop = NormalizedPoint(0.72f, 0.44f),
            hoopAngleDeg = -8f,
            settings = settings,
            recommendedArcHeight = 1.22f,
            aspectRatio = 9f / 16f,
            learnedProfile = bankRuleProfile
        )
        assertTrue(forcedBank.points.maxOf { it.x } >= 0.90f)
    }

    @Test
    fun trajectorySolver_freestyleDoubleWallSkyMoonAndRandomShowWorkCleanly() {
        val leftBall = NormalizedPoint(0.25f, 0.72f)
        val rightHoop = NormalizedPoint(0.74f, 0.42f)

        // 1. Double-Wall from left side bounces off Left Wall (<=0.06), crosses to Right Wall (>=0.94), and drops into hoop
        val doubleWallLeft = TrajectorySolver.solve(
            ball = leftBall,
            hoop = rightHoop,
            hoopAngleDeg = 0f,
            settings = OverlaySettings(freestyleMode = FreestyleTrickMode.DOUBLE_WALL),
            aspectRatio = 9f / 16f,
            sampleCount = 36
        )
        assertTrue(doubleWallLeft.points.size >= 55)
        assertTrue(doubleWallLeft.points.minOf { it.x } <= 0.06f)
        assertTrue(doubleWallLeft.points.maxOf { it.x } >= 0.94f)
        assertTrue(doubleWallLeft.apexPoint.y < rightHoop.y)
        assertEquals(rightHoop.x, doubleWallLeft.points.last().x, 0.04f)
        assertTrue(doubleWallLeft.points.all { it.x in 0.01f..0.99f && it.y in 0.01f..0.99f })

        // 2. Double-Wall from right side bounces off Right Wall (>=0.94) then Left Wall (<=0.06) into left hoop
        val rightBall = NormalizedPoint(0.78f, 0.72f)
        val leftHoop = NormalizedPoint(0.26f, 0.42f)
        val doubleWallRight = TrajectorySolver.solve(
            ball = rightBall,
            hoop = leftHoop,
            hoopAngleDeg = 0f,
            settings = OverlaySettings(freestyleMode = FreestyleTrickMode.DOUBLE_WALL),
            aspectRatio = 9f / 16f,
            sampleCount = 36
        )
        assertTrue(doubleWallRight.points.maxOf { it.x } >= 0.94f)
        assertTrue(doubleWallRight.points.minOf { it.x } <= 0.06f)
        assertEquals(leftHoop.x, doubleWallRight.points.last().x, 0.04f)

        // 3. Sky Moon raises ultra-high apex and steep vertical drop
        val skyMoon = TrajectorySolver.solve(
            ball = leftBall,
            hoop = rightHoop,
            hoopAngleDeg = 0f,
            settings = OverlaySettings(freestyleMode = FreestyleTrickMode.SKY_MOON),
            aspectRatio = 9f / 16f,
            sampleCount = 36
        )
        assertTrue(skyMoon.apexPoint.y <= 0.14f)
        assertTrue(skyMoon.entryAngleDeg >= 65f)
        assertEquals(rightHoop.x, skyMoon.points.last().x, 0.03f)

        // 4. Random Show is deterministic for identical coordinates and varies across different targets
        val randSettings = OverlaySettings(freestyleMode = FreestyleTrickMode.RANDOM_SHOW)
        val r1 = TrajectorySolver.solve(leftBall, rightHoop, 0f, randSettings, aspectRatio = 9f / 16f)
        val r1Repeat = TrajectorySolver.solve(leftBall, rightHoop, 0f, randSettings, aspectRatio = 9f / 16f)
        assertEquals(r1.points, r1Repeat.points)

        val uniqueSignatures = listOf(
            NormalizedPoint(0.70f, 0.40f),
            NormalizedPoint(0.74f, 0.40f),
            NormalizedPoint(0.78f, 0.40f),
            NormalizedPoint(0.82f, 0.44f),
            NormalizedPoint(0.66f, 0.46f)
        ).map { h ->
            val sol = TrajectorySolver.solve(leftBall, h, 0f, randSettings, aspectRatio = 9f / 16f)
            (sol.points.minOf { it.x } <= 0.06f) to (sol.apexPoint.y <= 0.14f)
        }.toSet()
        assertTrue(uniqueSignatures.size >= 2)
    }
}
