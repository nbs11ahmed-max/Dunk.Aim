package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.physics.AimDetectionResult
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.roundToInt

private const val TAG = "VisionAimAnalyzer"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val LIVE_PRIMARY_TIMEOUT_MS = 6_500L
private const val LIVE_FALLBACK_TIMEOUT_MS = 5_500L
private const val MAX_ANALYSIS_WIDTH = 640
private const val MAX_VIDEO_FRAME_WIDTH = 400

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class VideoCoachingResult(
    val recommendedArcScale: Float,
    val hardAngleArcScale: Float,
    val nearPowerAdjust: Float,
    val midPowerAdjust: Float,
    val farPowerAdjust: Float,
    val preferBankOnBlockedHoop: Boolean,
    val tacticalSummaryAr: String
)

class VisionAimAnalyzer {

    private val aimSchema = Schema.obj(
        properties = mapOf(
            "gameDetected" to Schema.boolean(
                description = "True if a basketball slingshot / Dunk Shot style game with a ball and hoop is visible on screen."
            ),
            "ballX" to Schema.double(
                description = "Normalized horizontal X center of the basketball (0.0 left edge to 1.0 right edge)."
            ),
            "ballY" to Schema.double(
                description = "Normalized vertical Y center of the basketball (0.0 top edge to 1.0 bottom edge)."
            ),
            "hoopX" to Schema.double(
                description = "Normalized horizontal X center of the NEXT EMPTY TARGET hoop rim opening (not the hoop currently holding the ball)."
            ),
            "hoopY" to Schema.double(
                description = "Normalized vertical Y center of the NEXT EMPTY TARGET hoop rim opening."
            ),
            "hoopAngleDeg" to Schema.double(
                description = "Estimated tilt angle of the target hoop rim in degrees (-40 to +40, 0 if horizontal)."
            ),
            "recommendedArcHeight" to Schema.double(
                description = "Recommended arc lift multiplier between 0.5 and 1.4 (use higher values around 1.0-1.3 if the hoop is angled, guarded, or elevated)."
            ),
            "confidence" to Schema.double(
                description = "Detection confidence from 0.0 to 1.0."
            ),
            "shotNote" to Schema.string(
                description = "Short tactical Arabic tip (max 8 words) describing the shot angle or height."
            )
        )
    )

    private val videoCoachSchema = Schema.obj(
        properties = mapOf(
            "recommendedArcScale" to Schema.double(
                description = "Preferred arc height multiplier (0.75 to 1.38, 1.0 is default) matching the player's clean scoring arcs."
            ),
            "hardAngleArcScale" to Schema.double(
                description = "Arc height multiplier (0.85 to 1.45) specifically for steeply tilted hoops or hoops guarded by a backboard."
            ),
            "nearPowerAdjust" to Schema.double(
                description = "Relative swipe power adjustment factor (0.85 to 1.18, 1.0 = no change) for short-range hoops."
            ),
            "midPowerAdjust" to Schema.double(
                description = "Relative swipe power adjustment factor (0.85 to 1.18, 1.0 = no change) for medium-range hoops."
            ),
            "farPowerAdjust" to Schema.double(
                description = "Relative swipe power adjustment factor (0.85 to 1.18, 1.0 = no change) for long-range / high hoops."
            ),
            "preferBankOnBlockedHoop" to Schema.boolean(
                description = "True if the player demonstrates wall-bank bounce shots when a backboard or tight angle blocks direct entry."
            ),
            "tacticalSummaryAr" to Schema.string(
                description = "Concise Arabic coaching summary (1-2 sentences) explaining what was learned about power, hard angles, and wall bounces."
            )
        )
    )

    private fun aimConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = aimSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun videoCoachConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = videoCoachSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val systemPrompt = content {
        text(
            """
            You are a precision computer-vision detector for the mobile game "Dunk Shot".
            In Dunk Shot, two basketball hoops are visible on screen:
            - The OCCUPIED SOURCE HOOP holds the basketball sitting inside its white net (often deep inside the net partially covered by white mesh strings; its rim is usually gray, or red-orange at score 0).
            - The EMPTY TARGET HOOP has NO ball inside its net, features a BRIGHT RED-ORANGE oval rim and an empty white net (it may have a floating yellow star above it or a vertical red backboard bar beside it).
            Locate carefully:
            1. ballX, ballY: exact normalized [0.0..1.0] center of the basketball inside the occupied source hoop (look closely behind white net strings if tucked deep in the basket).
            2. hoopX, hoopY: exact normalized [0.0..1.0] center of the COMPLETELY EMPTY TARGET HOOP's red-orange oval rim opening (NEVER pick the hoop holding the ball, NEVER pick the net bottom, star, or backboard).
            3. Ignore any floating assistant pill menu or circular eye button on the side/edge of the screen (DunkAim overlay), ignore top HUD elements (pause icon, score number, top-right star counter), and ignore aiming dots.
            4. Estimate hoopAngleDeg (-40 to +40 degrees) where 0 is flat horizontal.
            5. Provide a concise Arabic tactical note in shotNote (max 8 words).
            If no Dunk Shot / basketball hoop game scene is visible, set gameDetected=false and confidence=0.0.
            """.trimIndent()
        )
    }

    private val videoCoachSystemPrompt = content {
        text(
            """
            You are an elite physics & tactics coach for the mobile game "Dunk Shot".
            You will receive sequential keyframe screenshots extracted from the user's real gameplay recording, plus exact frame-by-frame physics telemetry.
            Study:
            1. How high the player lifts normal open arcs (recommendedArcScale).
            2. How the player clears difficult tilted hoops or hoops guarded by a vertical backboard (hardAngleArcScale).
            3. Whether the player uses wall-bounce / bank shots against the side walls when boxed in by a backboard or tight angle (preferBankOnBlockedHoop).
            4. Whether the player uses firmer/stronger or softer throws on near, medium, and far shots (nearPowerAdjust, midPowerAdjust, farPowerAdjust).
            Calibrate conservatively (avoid extreme swings) so DunkAim genuinely improves its trajectory & auto-throw precision to match the player's winning style.
            Respond strictly matching the JSON schema with concise Arabic in tacticalSummaryAr.
            """.trimIndent()
        )
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = aimConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = aimConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private val primaryVideoCoachModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = videoCoachConfig(ThinkingLevel.LOW),
            systemInstruction = videoCoachSystemPrompt
        )
    }

    private val fallbackVideoCoachModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = videoCoachConfig(ThinkingLevel.MINIMAL),
            systemInstruction = videoCoachSystemPrompt
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary vision model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary vision model hit transient error; falling back", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    suspend fun analyzeScreenshot(
        sourceBitmap: Bitmap,
        liveScan: Boolean = false
    ): AimDetectionResult = withContext(Dispatchers.Default) {
        val resized = downscaleForVision(sourceBitmap, MAX_ANALYSIS_WIDTH)
        try {
            val prompt = content {
                image(resized)
                text(
                    "Locate the basketball center (ballX, ballY) and the empty target hoop rim center (hoopX, hoopY) in normalized [0..1] coordinates."
                )
            }

            val pTimeout = if (liveScan) LIVE_PRIMARY_TIMEOUT_MS else PRIMARY_TIMEOUT_MS
            val fTimeout = if (liveScan) LIVE_FALLBACK_TIMEOUT_MS else FALLBACK_TIMEOUT_MS

            val jsonString = runWithFallback(
                primary = primaryModel,
                fallback = fallbackModel,
                primaryTimeoutMs = pTimeout,
                fallbackTimeoutMs = fTimeout
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                throw IllegalStateException("أرجع نموذج الرؤية استجابة فارغة.")
            }

            val json = JSONObject(jsonString)
            val detected = json.optBoolean("gameDetected", false)
            val ballX = json.optDouble("ballX", 0.28).toFloat()
            val ballY = json.optDouble("ballY", 0.68).toFloat()
            val hoopX = json.optDouble("hoopX", 0.72).toFloat()
            val hoopY = json.optDouble("hoopY", 0.38).toFloat()
            val hoopAngleDeg = json.optDouble("hoopAngleDeg", 0.0).toFloat()
            val arc = json.optDouble("recommendedArcHeight", 0.85).toFloat()
            val conf = json.optDouble("confidence", 0.0).toFloat()
            val note = json.optString("shotNote", "")

            val validCoords = detected &&
                !ballX.isNaN() && !ballY.isNaN() && !hoopX.isNaN() && !hoopY.isNaN() &&
                ballX in 0.02f..0.98f && ballY in 0.04f..0.96f &&
                hoopX in 0.02f..0.98f && hoopY in 0.04f..0.94f &&
                kotlin.math.hypot((hoopX - ballX).toDouble(), (hoopY - ballY).toDouble()) >= 0.10

            AimDetectionResult(
                gameDetected = validCoords,
                ballX = if (validCoords) ballX else 0.28f,
                ballY = if (validCoords) ballY else 0.68f,
                hoopX = if (validCoords) hoopX else 0.72f,
                hoopY = if (validCoords) hoopY else 0.38f,
                hoopAngleDeg = if (hoopAngleDeg.isNaN()) 0f else hoopAngleDeg.coerceIn(-40f, 40f),
                recommendedArcHeight = if (arc.isNaN()) 0.85f else arc.coerceIn(0.45f, 1.45f),
                confidence = if (validCoords && !conf.isNaN()) conf.coerceIn(0f, 1f) else 0f,
                shotNote = note
            )
        } finally {
            if (resized !== sourceBitmap && !resized.isRecycled) {
                resized.recycle()
            }
        }
    }

    suspend fun analyzeGameplayVideoFrames(
        keyFrames: List<Bitmap>,
        cvTelemetrySummary: String
    ): VideoCoachingResult = withContext(Dispatchers.Default) {
        val scaledFrames = keyFrames.take(8).map { downscaleForVision(it, MAX_VIDEO_FRAME_WIDTH) }
        try {
            val prompt = content {
                scaledFrames.forEach { frame ->
                    image(frame)
                }
                text(
                    """
                    Analyze the player's Dunk Shot gameplay keyframes above and combine with the measured CV physics summary:
                    $cvTelemetrySummary
                    Return exact calibration multipliers for arc height, difficult/guarded angles, distance-band swipe power, and whether wall-banking is preferred on blocked hoops.
                    """.trimIndent()
                )
            }

            val jsonString = runWithFallback(
                primary = primaryVideoCoachModel,
                fallback = fallbackVideoCoachModel,
                primaryTimeoutMs = PRIMARY_TIMEOUT_MS,
                fallbackTimeoutMs = FALLBACK_TIMEOUT_MS
            ) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                throw IllegalStateException("أرجع تحليل الفيديو استجابة فارغة.")
            }

            val json = JSONObject(jsonString)
            fun optSafeFloat(key: String, default: Double, min: Float, max: Float): Float {
                val v = json.optDouble(key, default).toFloat()
                return if (v.isNaN()) default.toFloat() else v.coerceIn(min, max)
            }

            VideoCoachingResult(
                recommendedArcScale = optSafeFloat("recommendedArcScale", 1.0, 0.75f, 1.38f),
                hardAngleArcScale = optSafeFloat("hardAngleArcScale", 1.05, 0.80f, 1.45f),
                nearPowerAdjust = optSafeFloat("nearPowerAdjust", 1.0, 0.85f, 1.18f),
                midPowerAdjust = optSafeFloat("midPowerAdjust", 1.0, 0.85f, 1.18f),
                farPowerAdjust = optSafeFloat("farPowerAdjust", 1.0, 0.85f, 1.18f),
                preferBankOnBlockedHoop = json.optBoolean("preferBankOnBlockedHoop", false),
                tacticalSummaryAr = json.optString(
                    "tacticalSummaryAr",
                    "تم تحليل أسلوبك وضبط ارتفاع القوس وتوزيع القوة والزوايا الصعبة."
                )
            )
        } finally {
            scaledFrames.forEachIndexed { idx, bmp ->
                val src = keyFrames.getOrNull(idx)
                if (bmp !== src && !bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
    }

    private fun downscaleForVision(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val ratio = maxWidth.toFloat() / bitmap.width.toFloat()
        val targetHeight = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, targetHeight, true)
    }
}
