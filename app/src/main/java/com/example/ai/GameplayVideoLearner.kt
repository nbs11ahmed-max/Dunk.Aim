package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import com.example.physics.LearnedCalibrationProfile
import com.example.physics.NormalizedPoint
import com.example.physics.OverlaySettings
import com.example.physics.ShotFeedbackCalibrator
import com.example.physics.TrajectorySolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val TAG = "GameplayVideoLearner"

data class VideoLearningResult(
    val updatedProfile: LearnedCalibrationProfile,
    val framesAnalyzed: Int,
    val shotsExtracted: Int,
    val hardAngleShots: Int,
    val bankShotsFound: Int,
    val usedCloudAi: Boolean,
    val summaryAr: String
)

class GameplayVideoLearner(
    private val context: Context,
    private val visionAnalyzer: VisionAimAnalyzer = VisionAimAnalyzer()
) {
    private data class TimedFlightPoint(
        val point: NormalizedPoint,
        val timeMs: Long
    )

    private data class VideoShotSetup(
        val ball: NormalizedPoint,
        val hoop: NormalizedPoint,
        val hoopAngleDeg: Float,
        val recommendedArcHeight: Float
    )

    suspend fun analyzeVideo(
        uri: Uri,
        settings: OverlaySettings,
        currentProfile: LearnedCalibrationProfile,
        onProgress: (progress: Float, stageLabelAr: String) -> Unit
    ): VideoLearningResult = withContext(Dispatchers.Default) {
        val retriever = MediaMetadataRetriever()
        val keyFrames = mutableListOf<Bitmap>()

        try {
            onProgress(0.05f, "جاري قراءة ملف الفيديو وتجهيز الإطارات...")
            withContext(Dispatchers.IO) {
                retriever.setDataSource(context, uri)
            }

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val videoW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toFloatOrNull()?.coerceAtLeast(360f) ?: 720f
            val videoH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toFloatOrNull()?.coerceAtLeast(640f) ?: 1280f
            val aspectRatio = (videoW / videoH).coerceIn(0.35f, 2.5f)
            val scaledW = if (videoW >= videoH) 560 else 360
            val scaledH = ((scaledW.toFloat() / videoW) * videoH).toInt().coerceIn(240, 720)

            if (durationMs < 800L) {
                throw IllegalArgumentException("الفيديو قصير جداً — اختر مقطع لعب يحتوي على رمية واحدة على الأقل.")
            }

            // Sample up to ~68 seconds densely (145-210ms step) so flight parabolas stay continuous
            val windowMs = min(durationMs, 68_000L)
            val stepMs = max(145L, windowMs / 320L)
            val totalSteps = ((windowMs / stepMs).toInt()).coerceAtLeast(1)

            val normalArcRatios = mutableListOf<Float>()
            val hardAngleArcRatios = mutableListOf<Float>()
            val nearPowerFactors = mutableListOf<Float>()
            val midPowerFactors = mutableListOf<Float>()
            val farPowerFactors = mutableListOf<Float>()
            var bankShotsFound = 0
            var hardAngleShots = 0
            var totalScoredShots = 0
            var framesAnalyzed = 0

            var activeSetup: VideoShotSetup? = null
            var candidateSetup: VideoShotSetup? = null
            var inFlight = false
            var launchTimeMs = 0L
            var missedFrames = 0
            var preShotKeyframe: Bitmap? = null
            var midFlightKeyframe: Bitmap? = null
            val flightSamples = mutableListOf<TimedFlightPoint>()

            fun maybeKeepKeyframe(bitmap: Bitmap, asPreShot: Boolean) {
                if (keyFrames.size >= 8) return
                val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                if (asPreShot) {
                    preShotKeyframe?.recycle()
                    preShotKeyframe = copy
                } else {
                    if (midFlightKeyframe == null) {
                        midFlightKeyframe = copy
                    } else {
                        copy.recycle()
                    }
                }
            }

            fun commitPairToKeyframes(priorityHigh: Boolean) {
                if (priorityHigh || keyFrames.size < 6) {
                    preShotKeyframe?.let { bmp ->
                        if (keyFrames.size < 8) keyFrames.add(bmp) else bmp.recycle()
                    }
                    midFlightKeyframe?.let { bmp ->
                        if (keyFrames.size < 8) keyFrames.add(bmp) else bmp.recycle()
                    }
                } else {
                    preShotKeyframe?.recycle()
                    midFlightKeyframe?.recycle()
                }
                preShotKeyframe = null
                midFlightKeyframe = null
            }

            var tMs = 0L
            var stepIdx = 0
            while (tMs < windowMs) {
                currentCoroutineContext().ensureActive()

                val frame = extractScaledFrame(retriever, tMs, scaledW, scaledH)
                if (frame != null) {
                    framesAnalyzed++
                    var frameKeptByRef = false
                    try {
                        val flightPt = DunkShotShapeDetector.detectFlightBall(
                            bitmap = frame,
                            allowAnyColorFallback = true
                        )

                        if (!inFlight) {
                            val setup = activeSetup
                            if (setup != null && flightPt != null) {
                                val moved = hypot(
                                    (flightPt.x - setup.ball.x).toDouble(),
                                    (flightPt.y - setup.ball.y).toDouble()
                                ).toFloat()
                                if (moved > 0.048f && flightPt.y < setup.ball.y + 0.04f) {
                                    inFlight = true
                                    launchTimeMs = tMs
                                    missedFrames = 0
                                    flightSamples.clear()
                                    flightSamples.add(TimedFlightPoint(flightPt, tMs))
                                    tMs += stepMs
                                    stepIdx++
                                    continue
                                }
                            }

                            val detected = DunkShotShapeDetector.detect(frame)
                            if (detected != null && detected.gameDetected) {
                                val cand = VideoShotSetup(
                                    ball = NormalizedPoint(detected.ballX, detected.ballY),
                                    hoop = NormalizedPoint(detected.hoopX, detected.hoopY),
                                    hoopAngleDeg = detected.hoopAngleDeg,
                                    recommendedArcHeight = detected.recommendedArcHeight
                                )
                                val prev = candidateSetup
                                if (prev != null) {
                                    val moved = hypot(
                                        (cand.ball.x - prev.ball.x).toDouble(),
                                        (cand.ball.y - prev.ball.y).toDouble()
                                    ).toFloat()
                                    if (moved <= 0.036f) {
                                        activeSetup = cand
                                        maybeKeepKeyframe(frame, asPreShot = true)
                                    }
                                } else if (activeSetup == null && detected.confidence >= 0.92f) {
                                    activeSetup = cand
                                    maybeKeepKeyframe(frame, asPreShot = true)
                                }
                                candidateSetup = cand
                            }
                        } else {
                            val setup = activeSetup
                            if (setup == null) {
                                inFlight = false
                                flightSamples.clear()
                            } else {
                                val flightAge = tMs - launchTimeMs
                                if (flightPt != null) {
                                    flightSamples.add(TimedFlightPoint(flightPt, tMs))
                                    if (flightSamples.size > 32) {
                                        flightSamples.removeAt(0)
                                    }
                                    missedFrames = 0
                                    if (flightAge in 220L..650L && midFlightKeyframe == null) {
                                        maybeKeepKeyframe(frame, asPreShot = false)
                                    }
                                    if (flightPt.y >= 0.86f && flightAge >= 450L) {
                                        inFlight = false
                                        flightSamples.clear()
                                        preShotKeyframe?.recycle(); preShotKeyframe = null
                                        midFlightKeyframe?.recycle(); midFlightKeyframe = null
                                    }
                                } else {
                                    missedFrames++
                                }

                                if (inFlight && flightAge >= 650L) {
                                    val settled = DunkShotShapeDetector.detect(frame)
                                    if (settled != null && settled.gameDetected) {
                                        val distFromStart = hypot(
                                            (settled.ballX - setup.ball.x).toDouble(),
                                            (settled.ballY - setup.ball.y).toDouble()
                                        ).toFloat()
                                        if (distFromStart >= 0.068f && flightSamples.size >= 2) {
                                            // Verified winning shot! Extract physics & tactics
                                            totalScoredShots++
                                            val pts = flightSamples.map { it.point }
                                            val touchedWall = pts.any { it.x <= 0.055f || it.x >= 0.945f }
                                            val isHardAngle = abs(setup.hoopAngleDeg) >= 10f ||
                                                setup.recommendedArcHeight >= 1.08f

                                            if (touchedWall) {
                                                bankShotsFound++
                                            }
                                            if (isHardAngle) {
                                                hardAngleShots++
                                            }

                                            if (!touchedWall) {
                                                val observedMinY = minOf(setup.ball.y, pts.minOf { it.y })
                                                val observedRise = (setup.ball.y - observedMinY).coerceAtLeast(0.03f)
                                                if (observedRise >= 0.055f) {
                                                    val baseline = TrajectorySolver.solve(
                                                        ball = setup.ball,
                                                        hoop = setup.hoop,
                                                        hoopAngleDeg = setup.hoopAngleDeg,
                                                        settings = settings,
                                                        recommendedArcHeight = setup.recommendedArcHeight,
                                                        aspectRatio = aspectRatio,
                                                        sampleCount = 24,
                                                        learnedProfile = LearnedCalibrationProfile()
                                                    )
                                                    val baselineRise = (setup.ball.y - baseline.apexPoint.y)
                                                        .coerceAtLeast(0.03f)
                                                    val arcRatio = (observedRise / baselineRise).coerceIn(0.72f, 1.40f)
                                                    if (isHardAngle) {
                                                        hardAngleArcRatios.add(arcRatio)
                                                    } else {
                                                        normalArcRatios.add(arcRatio)
                                                    }

                                                    // Estimate gentle distance-band power bias from entry alignment
                                                    val isoDx = (setup.hoop.x - setup.ball.x) * aspectRatio
                                                    val isoDy = setup.hoop.y - setup.ball.y
                                                    val isoDist = sqrt(isoDx * isoDx + isoDy * isoDy)
                                                    val goingRight = setup.hoop.x >= setup.ball.x
                                                    val nearEntry = flightSamples.lastOrNull { p ->
                                                        hypot((p.point.x - setup.hoop.x).toDouble(), (p.point.y - setup.hoop.y).toDouble()) <= 0.14
                                                    }
                                                    if (nearEntry != null) {
                                                        val errX = nearEntry.point.x - setup.hoop.x
                                                        val orientedErr = if (goingRight) errX else -errX
                                                        // Subtle adjustment without overshooting: slightly firmer if entering cleanly past center
                                                        val powerDelta = (1.0f - orientedErr * 0.65f).coerceIn(0.93f, 1.07f)
                                                        when {
                                                            isoDist < 0.36f -> nearPowerFactors.add(powerDelta)
                                                            isoDist <= 0.54f -> midPowerFactors.add(powerDelta)
                                                            else -> farPowerFactors.add(powerDelta)
                                                        }
                                                    }
                                                }
                                            }

                                            commitPairToKeyframes(priorityHigh = touchedWall || isHardAngle)

                                            inFlight = false
                                            flightSamples.clear()
                                            activeSetup = VideoShotSetup(
                                                ball = NormalizedPoint(settled.ballX, settled.ballY),
                                                hoop = NormalizedPoint(settled.hoopX, settled.hoopY),
                                                hoopAngleDeg = settled.hoopAngleDeg,
                                                recommendedArcHeight = settled.recommendedArcHeight
                                            )
                                            candidateSetup = activeSetup
                                            maybeKeepKeyframe(frame, asPreShot = true)
                                        } else if (flightAge >= 1250L) {
                                            inFlight = false
                                            flightSamples.clear()
                                            preShotKeyframe?.recycle(); preShotKeyframe = null
                                            midFlightKeyframe?.recycle(); midFlightKeyframe = null
                                        }
                                    } else if (missedFrames >= 6 || flightAge >= 2600L) {
                                        inFlight = false
                                        flightSamples.clear()
                                        activeSetup = null
                                        candidateSetup = null
                                        preShotKeyframe?.recycle(); preShotKeyframe = null
                                        midFlightKeyframe?.recycle(); midFlightKeyframe = null
                                    }
                                }
                            }
                        }
                    } finally {
                        if (!frameKeptByRef && !frame.isRecycled) {
                            frame.recycle()
                        }
                    }
                }

                if (stepIdx % 12 == 0) {
                    val pct = 0.08f + 0.64f * (stepIdx.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
                    onProgress(
                        pct,
                        "جاري تحليل الفيديو frame-by-frame ($totalScoredShots رمية ناجحة مرصودة)..."
                    )
                }

                tMs += stepMs
                stepIdx++
            }

            // Fallback: if no full scored pairs saved keyframes, sample up to 6 uniform gameplay frames for AI
            if (keyFrames.isEmpty()) {
                val sampleTimes = (1..6).map { idx -> (windowMs * idx) / 7L }
                for (st in sampleTimes) {
                    extractScaledFrame(retriever, st, scaledW, scaledH)?.let { bmp ->
                        keyFrames.add(bmp)
                    }
                }
            }

            preShotKeyframe?.recycle(); preShotKeyframe = null
            midFlightKeyframe?.recycle(); midFlightKeyframe = null

            val avgNormalArc = if (normalArcRatios.isNotEmpty()) normalArcRatios.average().toFloat() else 1.0f
            val avgHardArc = if (hardAngleArcRatios.isNotEmpty()) hardAngleArcRatios.average().toFloat() else 1.0f

            val cvSummary = buildString {
                append("framesAnalyzed=").append(framesAnalyzed)
                append(", scoredShots=").append(totalScoredShots)
                append(", hardAngleShots=").append(hardAngleShots)
                append(", wallBankShots=").append(bankShotsFound)
                append(", measuredNormalArcRatio=").append(String.format("%.2f", avgNormalArc))
                append(", measuredHardAngleArcRatio=").append(String.format("%.2f", avgHardArc))
            }

            var cloudCoaching: VideoCoachingResult? = null
            if (keyFrames.isNotEmpty()) {
                onProgress(0.80f, "الذكاء الاصطناعي يدرس الزوايا الصعبة والارتداد من الجدار...")
                cloudCoaching = try {
                    visionAnalyzer.analyzeGameplayVideoFrames(keyFrames, cvSummary)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Cloud AI video coaching unavailable, applying CV-only telemetry: ${e.message}")
                    null
                }
            }

            onProgress(0.95f, "جاري حفظ أسلوبك وتحديث التصويب والرمي التلقائي...")

            if (totalScoredShots == 0 && cloudCoaching == null) {
                throw IllegalStateException("لم يتم رصد رميات واضحة في الفيديو — جرّب فيديو أوضح داخل اللعب الفعلي.")
            }

            val summaryAr = buildString {
                append(
                    cloudCoaching?.tacticalSummaryAr?.takeIf { it.isNotBlank() }
                        ?: "تم استخراج قياسات اللعب من $framesAnalyzed إطار بنجاح."
                )
                if (totalScoredShots > 0) {
                    append(" (رصد $totalScoredShots رمية ناجحة")
                    if (hardAngleShots > 0) append(" • $hardAngleShots زاوية صعبة")
                    if (bankShotsFound > 0) append(" • $bankShotsFound ارتداد جدار 🧱")
                    append(")")
                }
            }

            val calibrator = ShotFeedbackCalibrator().apply {
                syncFromStorage(currentProfile)
            }
            val updated = calibrator.applyVideoLearningBatch(
                normalArcRatios = normalArcRatios,
                hardAngleArcRatios = hardAngleArcRatios,
                nearPowerFactors = nearPowerFactors,
                midPowerFactors = midPowerFactors,
                farPowerFactors = farPowerFactors,
                bankShotsCount = bankShotsFound,
                totalScoredShots = totalScoredShots.coerceAtLeast(if (cloudCoaching != null) 1 else 0),
                aiArcScale = cloudCoaching?.recommendedArcScale,
                aiHardAngleArcScale = cloudCoaching?.hardAngleArcScale,
                aiNearPowerAdjust = cloudCoaching?.nearPowerAdjust,
                aiMidPowerAdjust = cloudCoaching?.midPowerAdjust,
                aiFarPowerAdjust = cloudCoaching?.farPowerAdjust,
                aiPreferBankOnBlocked = cloudCoaching?.preferBankOnBlockedHoop,
                summaryAr = summaryAr
            )

            onProgress(1.0f, "تم تحديث الذكاء والرمي التلقائي بأسلوبك ✓")

            VideoLearningResult(
                updatedProfile = updated,
                framesAnalyzed = framesAnalyzed,
                shotsExtracted = totalScoredShots,
                hardAngleShots = hardAngleShots,
                bankShotsFound = bankShotsFound,
                usedCloudAi = cloudCoaching != null,
                summaryAr = summaryAr
            )
        } finally {
            keyFrames.forEach { if (!it.isRecycled) it.recycle() }
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun extractScaledFrame(
        retriever: MediaMetadataRetriever,
        timeMs: Long,
        scaledW: Int,
        scaledH: Int
    ): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    scaledW,
                    scaledH
                )
            } else {
                retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract frame at ${timeMs}ms: ${e.message}")
            null
        }
    }
}
